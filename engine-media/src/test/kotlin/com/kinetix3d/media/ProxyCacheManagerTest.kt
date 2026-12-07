package com.kinetix3d.media

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProxyCacheManagerTest {
    private fun tempDir(): File = Files.createTempDirectory("proxy-cache-test").toFile()

    private fun write(
        dir: File,
        name: String,
        bytes: Int,
    ): File {
        val f = File(dir, name)
        f.writeBytes(ByteArray(bytes) { 1 })
        return f
    }

    @Test
    fun `lru eviction order oldest unpinned mp4 and ptsidx evicted first`() {
        val dir = tempDir()
        try {
            var now = 1_000_000L
            // two keys, each with .mp4 + .ptsidx; sizes chosen so eviction count is checkable
            write(dir, "a.mp4", 100)
            write(dir, "a.ptsidx", 10)
            write(dir, "b.mp4", 100)
            write(dir, "b.ptsidx", 10)
            val mgr =
                ProxyCacheManager(cacheDir = dir, maxBytes = 150L, orphanTmpMaxAgeMs = 3_600_000L, clockMs = { now })

            // a accessed first (oldest), then b (newest)
            mgr.touch("a")
            now += 1_000
            mgr.touch("b")
            now += 1_000

            // total = 220 > 150; evict LRU unpinned per-file: 'a' files older than 'b'.
            // evicting a.mp4 (100) brings total to 120 <= 150, then stops.
            val evicted = mgr.evictIfNeeded()
            assertTrue(evicted >= 1)
            val stats = mgr.stats()
            assertTrue(stats.totalBytes <= 150L, "totalBytes=${stats.totalBytes}")
            // LRU 'a.mp4' evicted first; 'b' (MRU) untouched
            assertFalse(File(dir, "a.mp4").exists())
            assertTrue(File(dir, "a.ptsidx").exists())
            assertTrue(File(dir, "b.mp4").exists())
            assertTrue(File(dir, "b.ptsidx").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `lru uses in memory lastAccess ordering even with coarse mtime`() {
        val dir = tempDir()
        try {
            var now = 5_000_000L
            val a = write(dir, "a.mp4", 100)
            val b = write(dir, "b.mp4", 100)
            // force identical filesystem mtimes; only in-memory ordering can disambiguate
            a.setLastModified(12345L)
            b.setLastModified(12345L)
            val mgr = ProxyCacheManager(dir, maxBytes = 100L, clockMs = { now })
            mgr.touch("a") // accessed first
            now += 10_000
            mgr.touch("b") // accessed second -> b is MRU, a is LRU
            // reset mtimes again in case touch changed them; in-memory map must decide
            a.setLastModified(12345L)
            b.setLastModified(12345L)

            mgr.evictIfNeeded()
            assertFalse(a.exists(), "LRU 'a' should be evicted")
            assertTrue(b.exists(), "MRU 'b' should survive")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `pin protects mp4 and ptsidx from eviction even over budget and unpin allows eviction`() {
        val dir = tempDir()
        try {
            write(dir, "keep.mp4", 100)
            write(dir, "keep.ptsidx", 10)
            write(dir, "other.mp4", 100)
            val mgr = ProxyCacheManager(dir, maxBytes = 1L, clockMs = { 1_000L })

            mgr.pin("keep")
            mgr.evictIfNeeded()
            // pinned key's files survive even though total > maxBytes
            assertTrue(File(dir, "keep.mp4").exists())
            assertTrue(File(dir, "keep.ptsidx").exists())
            // unpinned evicted
            assertFalse(File(dir, "other.mp4").exists())
            // still over budget but only pinned files remain
            assertTrue(mgr.stats().totalBytes > 1L)

            // unpin -> subsequent eviction removes pinned files
            mgr.unpin("keep")
            mgr.evictIfNeeded()
            assertFalse(File(dir, "keep.mp4").exists())
            assertFalse(File(dir, "keep.ptsidx").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `setPinnedKeys replaces pinned set`() {
        val dir = tempDir()
        try {
            write(dir, "a.mp4", 100)
            write(dir, "b.mp4", 100)
            val mgr = ProxyCacheManager(dir, maxBytes = 1L, clockMs = { 0L })
            mgr.pin("a")
            mgr.setPinnedKeys(setOf("b"))
            mgr.evictIfNeeded()
            assertFalse(File(dir, "a.mp4").exists(), "a no longer pinned after setPinnedKeys")
            assertTrue(File(dir, "b.mp4").exists(), "b pinned after setPinnedKeys")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `orphaned tmp files older than threshold deleted and fresh tmp preserved`() {
        val dir = tempDir()
        try {
            var now = 10_000_000L
            val stale = write(dir, "a.mp4.tmp", 50)
            val fresh = write(dir, "b.mp4.tmp", 50)
            // also a stale tmp next to nothing
            val stale2 = write(dir, "orphan.ptsidx.tmp", 50)
            // managed file unaffected
            val managed = write(dir, "a.mp4", 50)

            stale.setLastModified(now - 3_600_001L) // older than 1h threshold
            stale2.setLastModified(now - 3_600_000L) // exactly at threshold -> deleted
            fresh.setLastModified(now - 100L) // fresh -> preserved
            managed.setLastModified(now)

            val mgr =
                ProxyCacheManager(dir, maxBytes = Long.MAX_VALUE, orphanTmpMaxAgeMs = 3_600_000L, clockMs = { now })
            val removed = mgr.evictIfNeeded()
            assertTrue(removed >= 2, "removed=$removed")
            assertFalse(stale.exists(), "stale tmp should be deleted")
            assertFalse(stale2.exists(), "stale orphan tmp should be deleted")
            assertTrue(fresh.exists(), "fresh tmp should be preserved")
            assertTrue(managed.exists(), "managed .mp4 untouched when under budget")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stats reports exact totalBytes fileCount pinnedCount across mp4 and ptsidx`() {
        val dir = tempDir()
        try {
            write(dir, "a.mp4", 100)
            write(dir, "a.ptsidx", 24)
            write(dir, "b.mp4", 200)
            write(dir, "b.ptsidx", 26)
            write(dir, "notes.txt", 999) // not managed
            write(dir, "a.mp4.tmp", 999) // not managed
            val mgr = ProxyCacheManager(dir, maxBytes = Long.MAX_VALUE, clockMs = { 0L })

            var s = mgr.stats()
            assertEquals(CacheStats(totalBytes = 350L, fileCount = 4, pinnedCount = 0), s)

            mgr.pin("a")
            s = mgr.stats()
            assertEquals(CacheStats(totalBytes = 350L, fileCount = 4, pinnedCount = 2), s)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `touch updates in-memory LRU and file lastModified for mp4 and ptsidx`() {
        val dir = tempDir()
        try {
            val mp4 = write(dir, "k.mp4", 10)
            val idx = write(dir, "k.ptsidx", 10)
            mp4.setLastModified(1L)
            idx.setLastModified(1L)
            val mgr = ProxyCacheManager(dir, clockMs = { 999_999L })
            mgr.touch("k")
            assertEquals(999_999L, mp4.lastModified())
            assertEquals(999_999L, idx.lastModified())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `default budget falls back to DEFAULT_MAX_BYTES for uncreated directory`() {
        val dir = Files.createTempDirectory("proxy-cache-test").toFile()
        val missing = File(dir, "does-not-exist")
        val budget = ProxyCacheManager.defaultBudgetBytes(missing)
        assertTrue(budget in 1..ProxyCacheManager.DEFAULT_MAX_BYTES)
        // explicit constants
        assertEquals(2L * 1024L * 1024L * 1024L, ProxyCacheManager.DEFAULT_MAX_BYTES)
        assertEquals(3_600_000L, ProxyCacheManager.DEFAULT_ORPHAN_TMP_MAX_AGE_MS)
        dir.deleteRecursively()
    }

    @Test
    fun `non mp4 non ptsidx files never managed or evicted`() {
        val dir = tempDir()
        try {
            val txt = write(dir, "a.txt", 10_000)
            val mgr = ProxyCacheManager(dir, maxBytes = 1L, clockMs = { 0L })
            mgr.evictIfNeeded()
            assertTrue(txt.exists())
            assertEquals(0, mgr.stats().fileCount)
            assertEquals(0L, mgr.stats().totalBytes)
        } finally {
            dir.deleteRecursively()
        }
    }
}
