/*
 * Kinetix3D Studio — :engine-media
 * Non-blocking `.ptsidx` VFR keyframe repository. Wraps the existing
 * [PtsIndexCodec] / [PtsIndexLookup] / [AsyncPtsIndexBuilder] /
 * [ProxyCacheManager] stack with a bounded LRU memory cache and race-free
 * in-flight deduplication, so decode/seek paths can ask for a sync anchor
 * without ever blocking on MediaExtractor.
 */

package com.kinetix3d.media

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded-memory, non-blocking `.ptsidx` repository for one proxy cache dir.
 *
 * Lookups are pure memory/disk reads; an index miss schedules a lazy
 * background build and returns `null` immediately (callers fall back to plain
 * extractor seeking). Concurrent requests for the same fingerprint share one
 * in-flight build.
 */
class PtsIndexRepository(
    private val cacheDir: File,
    private val cacheManager: ProxyCacheManager = ProxyCacheManager(cacheDir),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxMemoryEntries: Int = DEFAULT_MEMORY_ENTRIES,
    private val fingerprintProvider: (File) -> String = MediaImportProbe::computeFastFingerprint,
    private val buildAction: suspend (sourcePath: String, cacheKey: String) -> File = { src, key ->
        AsyncPtsIndexBuilder(cacheDir, cacheManager, dispatcher).build(src, key)
    },
) : AutoCloseable {
    private data class CachedEntry(
        val length: Long,
        val lastModified: Long,
        val index: PtsIndex,
    )

    private val lock = Any()

    /** Access-ordered LRU validated against (length, lastModified). */
    private val memoryCache =
        object : LinkedHashMap<String, CachedEntry>(maxMemoryEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry>?): Boolean =
                size > maxMemoryEntries
        }

    /** One in-flight build per cache key (fingerprint). */
    private val inFlight = ConcurrentHashMap<String, Job>()

    private val scope =
        CoroutineScope(
            SupervisorJob() +
                dispatcher +
                CoroutineExceptionHandler { _, t ->
                    runCatching { Log.w(TAG, "PTS index scope error", t) }
                },
        )

    /**
     * Returns the cached/on-disk index for [sourcePath] immediately, or
     * schedules a lazy background build and returns `null` without blocking.
     * Missing/unreadable paths and fingerprint failures return `null` without
     * throwing.
     */
    fun lookupOrScheduleBuild(sourcePath: String): PtsIndex? {
        val file = File(sourcePath)
        if (!runCatching { file.isFile }.getOrDefault(false)) return null
        val cacheKey = runCatching { fingerprintProvider(file) }.getOrNull() ?: return null
        val stamp =
            runCatching { file.length() to file.lastModified() }.getOrNull() ?: return null
        synchronized(lock) {
            val cached = memoryCache[sourcePath]
            if (cached != null && cached.length == stamp.first && cached.lastModified == stamp.second) {
                return cached.index
            }
            if (cached != null) memoryCache.remove(sourcePath)
        }
        val diskIndex = PtsIndexCodec.readOrNull(File(cacheDir, "$cacheKey.ptsidx"))
        if (diskIndex != null) {
            synchronized(lock) {
                memoryCache[sourcePath] = CachedEntry(stamp.first, stamp.second, diskIndex)
            }
            return diskIndex
        }
        if (!scope.isActive) return null
        var jobRef: Job? = null
        // CoroutineStart.LAZY + putIfAbsent: never computeIfAbsent (which throws
        // "Recursive update" on Java 21 when the mapping function re-enters the
        // map under Dispatchers.Unconfined).
        val candidate =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val written = buildAction(sourcePath, cacheKey)
                    val parsed = PtsIndexCodec.readOrNull(written)
                    if (parsed != null) {
                        synchronized(lock) {
                            memoryCache[sourcePath] = CachedEntry(stamp.first, stamp.second, parsed)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    runCatching { Log.w(TAG, "PTS index build failed; falling back to extractor seek", t) }
                } finally {
                    jobRef?.let { inFlight.remove(cacheKey, it) }
                }
            }
        jobRef = candidate
        val existing = inFlight.putIfAbsent(cacheKey, candidate)
        if (existing == null) {
            candidate.start()
        } else {
            candidate.cancel()
        }
        return null
    }

    /**
     * Sync anchor for a seek: the nearest sync sample at or before
     * [targetUs], or the clamped target when no non-empty index is available.
     */
    fun resolveSeekSyncPtsUs(
        sourcePath: String,
        targetUs: Long,
    ): Long {
        val clamped = targetUs.coerceAtLeast(0L)
        val index = lookupOrScheduleBuild(sourcePath)
        return if (index != null && index.syncPtsUs.isNotEmpty()) {
            PtsIndexLookup.nearestSyncBefore(index, clamped)
        } else {
            clamped
        }
    }

    /** Test synchronization hook: joins the in-flight build for [sourcePath], if any. */
    internal suspend fun awaitInFlight(sourcePath: String) {
        val key = runCatching { fingerprintProvider(File(sourcePath)) }.getOrNull() ?: return
        inFlight[key]?.join()
    }

    override fun close() {
        scope.cancel()
        inFlight.clear()
    }

    companion object {
        private const val TAG = "KinetixPtsIndex"

        /** Default bounded LRU size (small LongArray indexes; ~a few MB worst case). */
        const val DEFAULT_MEMORY_ENTRIES: Int = 64
    }
}
