/*
 * Kinetix3D Studio — :engine-media
 * Thread-safe LRU cache manager for All-Intra proxy `.mp4` files and `.ptsidx`
 * sidecars. 100% pure JVM: injectable budget + clock for deterministic tests.
 *
 * Managed files live directly in [cacheDir]; key = file nameWithoutExtension.
 * Pinned keys are never evicted. Orphan `*.tmp` files older than
 * [orphanTmpMaxAgeMs] are cleaned on [evictIfNeeded].
 */

package com.kinetix3d.media

import java.io.File

/** Snapshot of cache usage. */
data class CacheStats(
    val totalBytes: Long,
    val fileCount: Int,
    val pinnedCount: Int,
)

class ProxyCacheManager(
    private val cacheDir: File,
    private val maxBytes: Long = defaultBudgetBytes(cacheDir),
    private val orphanTmpMaxAgeMs: Long = DEFAULT_ORPHAN_TMP_MAX_AGE_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    /** In-memory LRU timestamps (ms), keyed by file nameWithoutExtension. */
    private val lastAccessMs = HashMap<String, Long>()

    /** Keys protected from eviction. */
    private val pinnedKeys = HashSet<String>()

    /** Protect [key]'s `.mp4` + `.ptsidx` files from ever being evicted. */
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
     * `<key>.mp4` and `<key>.ptsidx` when present.
     */
    fun touch(key: String) {
        synchronized(lock) {
            val now = clockMs()
            lastAccessMs[key] = now
            if (!cacheDir.isDirectory) return
            for (ext in MANAGED_EXTENSIONS) {
                val f = File(cacheDir, "$key.$ext")
                if (f.isFile) runCatching { f.setLastModified(now) }
            }
        }
    }

    /**
     * Clean orphaned `*.tmp` files older than [orphanTmpMaxAgeMs], then evict
     * least-recently-used unpinned managed files while totalBytes > maxBytes.
     * @return count of evicted/cleaned files.
     */
    fun evictIfNeeded(): Int {
        synchronized(lock) {
            var removed = cleanOrphanTmp()
            val files = managedFiles()
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes > maxBytes) {
                val candidates =
                    files
                        .filter { !isPinnedLocked(keyOf(it)) }
                        .sortedWith(compareBy<File> { lastAccessLocked(keyOf(it), it) }.thenBy { it.name })
                for (f in candidates) {
                    if (totalBytes <= maxBytes) break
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

    /** Current usage across managed `.mp4` + `.ptsidx` files. */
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

    // ---- internals (callers hold `lock`) ----------------------------------

    private fun cleanOrphanTmp(): Int {
        var removed = 0
        val dir = cacheDir
        if (!dir.isDirectory) return 0
        val now = clockMs()
        val tmps = dir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") } ?: return 0
        for (tmp in tmps) {
            if (now - tmp.lastModified() >= orphanTmpMaxAgeMs) {
                if (tmp.delete()) removed++
            }
        }
        return removed
    }

    private fun managedFiles(): List<File> {
        val dir = cacheDir
        if (!dir.isDirectory) return emptyList()
        return dir
            .listFiles { f -> f.isFile && MANAGED_EXTENSIONS.any { ext -> f.name.endsWith(".$ext") } }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    private fun keyOf(f: File): String = f.nameWithoutExtension

    private fun isPinnedLocked(key: String): Boolean = pinnedKeys.contains(key)

    private fun lastAccessLocked(
        key: String,
        f: File,
    ): Long = lastAccessMs[key] ?: f.lastModified()

    companion object {
        /** 2 GB default proxy budget. */
        const val DEFAULT_MAX_BYTES: Long = 2L * 1024L * 1024L * 1024L

        /** Orphan `*.tmp` cleanup threshold: 1 hour. */
        const val DEFAULT_ORPHAN_TMP_MAX_AGE_MS: Long = 3_600_000L

        private val MANAGED_EXTENSIONS = listOf("mp4", "ptsidx")

        /** `minOf(DEFAULT_MAX_BYTES, usableSpace/10)`, falling back to DEFAULT_MAX_BYTES when usableSpace <= 0. */
        fun defaultBudgetBytes(cacheDir: File): Long {
            val usable = runCatching { cacheDir.usableSpace }.getOrDefault(0L).coerceAtLeast(0L)
            if (usable <= 0L) return DEFAULT_MAX_BYTES
            return minOf(DEFAULT_MAX_BYTES, usable / 10L)
        }
    }
}
