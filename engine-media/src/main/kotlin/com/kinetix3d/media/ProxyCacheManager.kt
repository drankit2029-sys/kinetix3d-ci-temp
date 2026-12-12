/*
 * Kinetix3D Studio — :engine-media
 * Thread-safe LRU cache manager for All-Intra proxy `.mp4` files, `.ptsidx`
 * sidecars and `.wf`/`.peaks` waveform sidecars. 100% pure JVM: injectable
 * budget + clock for deterministic tests.
 *
 * Managed files live directly in [cacheDir] (plus any `extraManagedDirs`);
 * key = file nameWithoutExtension. Pinned keys — and keys extending a pinned
 * key with a `_` suffix (prefix pinning, e.g. pinning `asset` also protects
 * `asset_1`) — are never evicted. Orphan `*.tmp` files older than
 * [orphanTmpMaxAgeMs] are cleaned on [evictIfNeeded].
 *
 * TASK-011B compatibility: [DEFAULT_MAX_BYTES] (2 GB), [CacheStats] and the
 * single-arg `ProxyCacheManager(cacheDir)` constructor are preserved verbatim
 * for `PtsIndexRepository`; the constructor cap is never clamped (legacy
 * tests inject tiny caps). Only [setMaxBytes] clamps to
 * [MIN_MAX_BYTES]..[MAX_MAX_BYTES].
 */

package com.kinetix3d.media

import java.io.File

/** Snapshot of cache usage. */
data class CacheStats(
    val totalBytes: Long,
    val fileCount: Int,
    val pinnedCount: Int,
)

/** Detailed usage split by managed kind, plus the effective cap. */
data class DetailedCacheStats(
    val totalBytes: Long,
    val fileCount: Int,
    val pinnedCount: Int,
    /** `.mp4` proxy bytes. */
    val proxyBytes: Long,
    /** `.wf` pyramid + `.peaks` waveform bytes. */
    val waveformBytes: Long,
    val ptsIdxBytes: Long,
    val maxBytes: Long,
)

class ProxyCacheManager(
    private val cacheDir: File,
    maxBytes: Long = defaultBudgetBytes(cacheDir),
    private val orphanTmpMaxAgeMs: Long = DEFAULT_ORPHAN_TMP_MAX_AGE_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val extraManagedDirs: List<File> = emptyList(),
) {
    private val lock = Any()

    /** Effective cap, guarded by [lock]. Seeded from the constructor (unclamped). */
    private var currentMaxBytes: Long = maxBytes

    /** [cacheDir] plus [extraManagedDirs], de-duplicated by absolute path. */
    private val allManagedDirs: List<File> = (listOf(cacheDir) + extraManagedDirs).distinctBy { it.absolutePath }

    /** In-memory LRU timestamps (ms), keyed by file nameWithoutExtension. */
    private val lastAccessMs = HashMap<String, Long>()

    /** Keys protected from eviction. */
    private val pinnedKeys = HashSet<String>()

    /** Effective cap in bytes (constructor value until [setMaxBytes] clamps it). */
    fun maxBytes(): Long = synchronized(lock) { currentMaxBytes }

    /**
     * Clamp [newMaxBytes] to [MIN_MAX_BYTES]..[MAX_MAX_BYTES], store it, then
     * run [evictIfNeeded].
     * @return count of files evicted/cleaned by the resulting eviction pass.
     */
    fun setMaxBytes(newMaxBytes: Long): Int {
        val clamped = newMaxBytes.coerceIn(MIN_MAX_BYTES, MAX_MAX_BYTES)
        synchronized(lock) { currentMaxBytes = clamped }
        return evictIfNeeded()
    }

    /** Protect [key]'s files from ever being evicted (prefix-aware, see class doc). */
    fun pin(key: String) {
        synchronized(lock) { pinnedKeys.add(key) }
    }

    /** Remove [key] from the pinned set; subsequent eviction may remove its files. */
    fun unpin(key: String) {
        synchronized(lock) { pinnedKeys.remove(key) }
    }

    /** Replace the pinned set atomically. */
    fun setPinnedKeys(keys: Set<String>) {
        synchronized(lock) {
            pinnedKeys.clear()
            pinnedKeys.addAll(keys)
        }
    }

    /**
     * Record access to [key]: in-memory LRU timestamp (deterministic ordering
     * even on 1-second-mtime filesystems) + file.setLastModified(now) for
     * `<key>.mp4`, `<key>.ptsidx`, `<key>.wf` and `<key>.peaks` when present,
     * across [cacheDir] and every extra managed dir.
     */
    fun touch(key: String) {
        synchronized(lock) {
            val now = clockMs()
            lastAccessMs[key] = now
            for (dir in allManagedDirs) {
                if (!dir.isDirectory) continue
                for (ext in MANAGED_EXTENSIONS) {
                    val f = File(dir, "$key.$ext")
                    if (f.isFile) runCatching { f.setLastModified(now) }
                }
            }
        }
    }

    /**
     * Clean orphaned `*.tmp` files older than [orphanTmpMaxAgeMs], then evict
     * least-recently-used unpinned managed files while totalBytes > cap.
     * @return count of evicted/cleaned files.
     */
    fun evictIfNeeded(): Int {
        synchronized(lock) {
            var removed = cleanOrphanTmp()
            val files = managedFiles()
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes > currentMaxBytes) {
                val candidates =
                    files
                        .filter { !isPinnedLocked(keyOf(it)) }
                        .sortedWith(compareBy<File> { lastAccessLocked(keyOf(it), it) }.thenBy { it.name })
                for (f in candidates) {
                    if (totalBytes <= currentMaxBytes) break
                    val len = f.length()
                    if (f.delete()) {
                        totalBytes -= len
                        removed++
                        lastAccessMs.remove(keyOf(f))
                    }
                }
            }
            return removed
        }
    }

    /** Current usage across managed `.mp4` + `.ptsidx` + `.wf` + `.peaks` files. */
    fun stats(): CacheStats {
        synchronized(lock) {
            val files = managedFiles()
            val pinned = files.count { isPinnedLocked(keyOf(it)) }
            return CacheStats(
                totalBytes = files.sumOf { it.length() },
                fileCount = files.size,
                pinnedCount = pinned,
            )
        }
    }

    /** Per-kind usage split plus the effective cap, across all managed dirs. */
    fun detailedStats(): DetailedCacheStats {
        synchronized(lock) {
            val files = managedFiles()
            var proxyBytes = 0L
            var waveformBytes = 0L
            var ptsIdxBytes = 0L
            for (f in files) {
                when (f.extension) {
                    "mp4" -> proxyBytes += f.length()
                    "wf", "peaks" -> waveformBytes += f.length()
                    "ptsidx" -> ptsIdxBytes += f.length()
                }
            }
            return DetailedCacheStats(
                totalBytes = files.sumOf { it.length() },
                fileCount = files.size,
                pinnedCount = files.count { isPinnedLocked(keyOf(it)) },
                proxyBytes = proxyBytes,
                waveformBytes = waveformBytes,
                ptsIdxBytes = ptsIdxBytes,
                maxBytes = currentMaxBytes,
            )
        }
    }

    /**
     * Delete every unpinned managed file plus all `*.tmp` files (any age)
     * across all managed dirs. Pinned files (prefix-aware) survive.
     * @return count of deleted files.
     */
    fun clearUnpinned(): Int {
        synchronized(lock) {
            var removed = deleteAllTmpLocked()
            for (f in managedFiles()) {
                if (!isPinnedLocked(keyOf(f)) && f.delete()) {
                    removed++
                    lastAccessMs.remove(keyOf(f))
                }
            }
            return removed
        }
    }

    /**
     * Delete every managed file (pinned or not) plus all `*.tmp` files
     * (any age) across all managed dirs. The pinned set itself is kept, so
     * keys pinned before the clear stay pinned for future files.
     * @return count of deleted files.
     */
    fun clearAll(): Int {
        synchronized(lock) {
            var removed = deleteAllTmpLocked()
            for (f in managedFiles()) {
                if (f.delete()) removed++
            }
            lastAccessMs.clear()
            return removed
        }
    }

    // ---- internals (callers hold `lock`) ----------------------------------

    private fun cleanOrphanTmp(): Int {
        var removed = 0
        val now = clockMs()
        for (dir in allManagedDirs) {
            if (!dir.isDirectory) continue
            val tmps = dir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") } ?: continue
            for (tmp in tmps) {
                if (now - tmp.lastModified() >= orphanTmpMaxAgeMs) {
                    if (tmp.delete()) removed++
                }
            }
        }
        return removed
    }

    private fun deleteAllTmpLocked(): Int {
        var removed = 0
        for (dir in allManagedDirs) {
            if (!dir.isDirectory) continue
            val tmps = dir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") } ?: continue
            for (tmp in tmps) {
                if (tmp.delete()) removed++
            }
        }
        return removed
    }

    private fun managedFiles(): List<File> {
        val out = ArrayList<File>()
        for (dir in allManagedDirs) {
            if (!dir.isDirectory) continue
            val files =
                dir.listFiles { f -> f.isFile && MANAGED_EXTENSIONS.any { ext -> f.name.endsWith(".$ext") } }
                    ?: continue
            out.addAll(files)
        }
        return out.distinctBy { it.absolutePath }.sortedBy { it.name }
    }

    private fun keyOf(f: File): String = f.nameWithoutExtension

    private fun isPinnedLocked(key: String): Boolean =
        pinnedKeys.contains(key) || pinnedKeys.any { pin -> key.startsWith("${pin}_") }

    private fun lastAccessLocked(
        key: String,
        f: File,
    ): Long = lastAccessMs[key] ?: f.lastModified()

    companion object {
        /** 2 GB default proxy budget. */
        const val DEFAULT_MAX_BYTES: Long = 2L * 1024L * 1024L * 1024L

        /** 1.5 GB default cap for budget-RAM devices. */
        const val BUDGET_DEFAULT_MAX_BYTES: Long = 1_536L * 1024L * 1024L

        /** Smallest cap [setMaxBytes] will accept (500 MB). */
        const val MIN_MAX_BYTES: Long = 500L * 1024L * 1024L

        /** Largest cap [setMaxBytes] will accept (8 GB). */
        const val MAX_MAX_BYTES: Long = 8L * 1024L * 1024L * 1024L

        /** Orphan `*.tmp` cleanup threshold: 1 hour. */
        const val DEFAULT_ORPHAN_TMP_MAX_AGE_MS: Long = 3_600_000L

        private val MANAGED_EXTENSIONS = listOf("mp4", "ptsidx", "wf", "peaks")

        /** `minOf(DEFAULT_MAX_BYTES, usableSpace/10)`, falling back to DEFAULT_MAX_BYTES when usableSpace <= 0. */
        fun defaultBudgetBytes(cacheDir: File): Long {
            val usable = runCatching { cacheDir.usableSpace }.getOrDefault(0L).coerceAtLeast(0L)
            if (usable <= 0L) return DEFAULT_MAX_BYTES
            return minOf(DEFAULT_MAX_BYTES, usable / 10L)
        }

        /** Default cap for the device RAM class: 1.5 GB budget / 2 GB otherwise. */
        fun defaultCapBytesFor(isBudgetRam: Boolean): Long =
            if (isBudgetRam) BUDGET_DEFAULT_MAX_BYTES else DEFAULT_MAX_BYTES
    }
}
