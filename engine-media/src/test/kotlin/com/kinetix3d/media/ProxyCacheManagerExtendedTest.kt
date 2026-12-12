package com.kinetix3d.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProxyCacheManagerExtendedTest {
    private fun tempDir(): File = Files.createTempDirectory("proxy-cache-ext-test").toFile()

    private fun write(
        dir: File,
        name: String,
        bytes: Int,
    ): File {
        val f = File(dir, name)
        f.writeBytes(ByteArray(bytes) { 1 })
        return f
    }

    // ---- detailed stats across dirs -------------------------------------------

    @Test
    fun `detailedStats splits mp4 ptsidx wf peaks across main and extra dirs`() {
        val main = tempDir()
        val extra = tempDir()
        try {
            write(main, "a.mp4", 1000)
            write(main, "a.ptsidx", 100)
            write(extra, "b.wf", 200)
            write(extra, "b.peaks", 300)
            write(extra, "c.mp4", 500)
            write(extra, "notes.txt", 999) // unmanaged

            val mgr =
                ProxyCacheManager(
                    cacheDir = main,
                    maxBytes = 123_456L,
                    clockMs = { 0L },
                    extraManagedDirs = listOf(extra),
                )
            mgr.pin("a")

            val detailed = mgr.detailedStats()
            assertEquals(2100L, detailed.totalBytes)
            assertEquals(5, detailed.fileCount)
            assertEquals(2, detailed.pinnedCount)
            assertEquals(1500L, detailed.proxyBytes)
            assertEquals(100L, detailed.ptsIdxBytes)
            assertEquals(500L, detailed.waveformBytes)
            assertEquals(123_456L, detailed.maxBytes)

            // legacy stats() agrees on totals
            assertEquals(CacheStats(totalBytes = 2100L, fileCount = 5, pinnedCount = 2), mgr.stats())
        } finally {
            main.deleteRecursively()
            extra.deleteRecursively()
        }
    }

    @Test
    fun `extraManagedDirs deduplicates repeated dirs by absolute path`() {
        val dir = tempDir()
        try {
            write(dir, "a.mp4", 100)
            val mgr =
                ProxyCacheManager(
                    cacheDir = dir,
                    maxBytes = Long.MAX_VALUE,
                    clockMs = { 0L },
                    extraManagedDirs = listOf(dir, File(dir.path)),
                )
            assertEquals(1, mgr.stats().fileCount)
            assertEquals(100L, mgr.stats().totalBytes)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- caps -----------------------------------------------------------------

    @Test
    fun `cap constants and defaultCapBytesFor`() {
        assertEquals(2L * 1024L * 1024L * 1024L, ProxyCacheManager.DEFAULT_MAX_BYTES)
        assertEquals(1_536L * 1024L * 1024L, ProxyCacheManager.BUDGET_DEFAULT_MAX_BYTES)
        assertEquals(500L * 1024L * 1024L, ProxyCacheManager.MIN_MAX_BYTES)
        assertEquals(8L * 1024L * 1024L * 1024L, ProxyCacheManager.MAX_MAX_BYTES)
        assertEquals(
            ProxyCacheManager.BUDGET_DEFAULT_MAX_BYTES,
            ProxyCacheManager.defaultCapBytesFor(isBudgetRam = true),
        )
        assertEquals(
            ProxyCacheManager.DEFAULT_MAX_BYTES,
            ProxyCacheManager.defaultCapBytesFor(isBudgetRam = false),
        )
    }

    @Test
    fun `setMaxBytes clamps to MIN and MAX and reports effective cap`() {
        val dir = tempDir()
        try {
            val mgr = ProxyCacheManager(dir, maxBytes = Long.MAX_VALUE, clockMs = { 0L })
            assertEquals(Long.MAX_VALUE, mgr.maxBytes(), "constructor cap stays unclamped (011B compat)")

            assertEquals(0, mgr.setMaxBytes(1L))
            assertEquals(ProxyCacheManager.MIN_MAX_BYTES, mgr.maxBytes())

            mgr.setMaxBytes(-5L)
            assertEquals(ProxyCacheManager.MIN_MAX_BYTES, mgr.maxBytes())

            mgr.setMaxBytes(Long.MAX_VALUE)
            assertEquals(ProxyCacheManager.MAX_MAX_BYTES, mgr.maxBytes())

            val sixHundredMb = 600L * 1024L * 1024L
            mgr.setMaxBytes(sixHundredMb)
            assertEquals(sixHundredMb, mgr.maxBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `single arg constructor keeps default budget compat`() {
        val dir = tempDir()
        try {
            val mgr = ProxyCacheManager(dir)
            assertEquals(ProxyCacheManager.defaultBudgetBytes(dir), mgr.maxBytes())
            assertTrue(mgr.maxBytes() in 1..ProxyCacheManager.DEFAULT_MAX_BYTES)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `setMaxBytes lowering cap evicts least recently used unpinned files`() {
        val dir = tempDir()
        try {
            var now = 1_000_000L
            val mib = 1024L * 1024L

            // Sparse files: logical length counts toward the cap without writing real data.
            fun sparse(name: String): File {
                val f = File(dir, name)
                RandomAccessFile(f, "rw").use { it.setLength(300L * mib) }
                return f
            }
            val old = sparse("old.mp4")
            val new = sparse("new.mp4")
            assertEquals(300L * mib, old.length())
            assertEquals(300L * mib, new.length())

            val mgr = ProxyCacheManager(dir, maxBytes = Long.MAX_VALUE, clockMs = { now })
            mgr.touch("old")
            now += 1_000
            mgr.touch("new")
            now += 1_000

            // 600 MiB used; clamp cap to the 500 MiB floor -> LRU 'old' evicted, then under cap.
            val removed = mgr.setMaxBytes(1L)
            assertEquals(ProxyCacheManager.MIN_MAX_BYTES, mgr.maxBytes())
            assertEquals(1, removed)
            assertFalse(old.exists(), "LRU file evicted when cap lowered")
            assertTrue(new.exists(), "MRU file survives")
            assertEquals(300L * mib, mgr.detailedStats().totalBytes)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- prefix-aware pinning ---------------------------------------------------

    @Test
    fun `pin protects underscore prefixed keys but not mere string prefixes`() {
        val dir = tempDir()
        try {
            write(dir, "asset.mp4", 100)
            write(dir, "asset_1.mp4", 100)
            write(dir, "assetx.mp4", 100)
            val mgr = ProxyCacheManager(dir, maxBytes = 1L, clockMs = { 0L })

            mgr.pin("asset")
            assertEquals(2, mgr.stats().pinnedCount)
            mgr.evictIfNeeded()
            assertTrue(File(dir, "asset.mp4").exists())
            assertTrue(File(dir, "asset_1.mp4").exists(), "asset_1 protected by prefix pin on asset")
            assertFalse(File(dir, "assetx.mp4").exists(), "assetx has no underscore separator: not pinned")

            mgr.unpin("asset")
            mgr.evictIfNeeded()
            assertFalse(File(dir, "asset.mp4").exists())
            assertFalse(File(dir, "asset_1.mp4").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- touch across dirs -------------------------------------------------------

    @Test
    fun `touch updates wf and peaks mtimes in extra dirs`() {
        val main = tempDir()
        val extra = tempDir()
        try {
            val mp4 = write(main, "k.mp4", 10).apply { setLastModified(1L) }
            val wf = write(extra, "k.wf", 10).apply { setLastModified(1L) }
            val peaks = write(extra, "k.peaks", 10).apply { setLastModified(1L) }

            val mgr =
                ProxyCacheManager(
                    cacheDir = main,
                    maxBytes = Long.MAX_VALUE,
                    clockMs = { 999_999L },
                    extraManagedDirs = listOf(extra),
                )
            mgr.touch("k")
            assertEquals(999_999L, mp4.lastModified())
            assertEquals(999_999L, wf.lastModified())
            assertEquals(999_999L, peaks.lastModified())
        } finally {
            main.deleteRecursively()
            extra.deleteRecursively()
        }
    }

    // ---- clear APIs ----------------------------------------------------------------

    @Test
    fun `clearUnpinned deletes unpinned managed and tmp files across dirs but keeps pinned`() {
        val main = tempDir()
        val extra = tempDir()
        try {
            write(main, "keep.mp4", 100)
            write(extra, "keep_1.wf", 100) // prefix-pinned by "keep"
            write(main, "drop.mp4", 100)
            write(extra, "drop2.peaks", 100)
            write(main, "stale.mp4.tmp", 10)
            write(extra, "fresh.wf.tmp", 10)
            val txt = write(main, "notes.txt", 10)

            val mgr =
                ProxyCacheManager(
                    cacheDir = main,
                    maxBytes = Long.MAX_VALUE,
                    clockMs = { 0L },
                    extraManagedDirs = listOf(extra),
                )
            mgr.pin("keep")

            val removed = mgr.clearUnpinned()
            assertEquals(4, removed) // drop.mp4 + drop2.peaks + 2 tmp files
            assertTrue(File(main, "keep.mp4").exists())
            assertTrue(File(extra, "keep_1.wf").exists())
            assertFalse(File(main, "drop.mp4").exists())
            assertFalse(File(extra, "drop2.peaks").exists())
            assertFalse(File(main, "stale.mp4.tmp").exists())
            assertFalse(File(extra, "fresh.wf.tmp").exists())
            assertTrue(txt.exists(), "unmanaged files are never touched")
            assertEquals(200L, mgr.detailedStats().totalBytes)
        } finally {
            main.deleteRecursively()
            extra.deleteRecursively()
        }
    }

    @Test
    fun `clearAll deletes every managed and tmp file across dirs and keeps pin set`() {
        val main = tempDir()
        val extra = tempDir()
        try {
            write(main, "keep.mp4", 100)
            write(extra, "wave.wf", 100)
            write(main, "x.ptsidx.tmp", 10)
            val txt = write(extra, "notes.txt", 10)

            val mgr =
                ProxyCacheManager(
                    cacheDir = main,
                    maxBytes = 1L,
                    clockMs = { 0L },
                    extraManagedDirs = listOf(extra),
                )
            mgr.pin("keep")

            val removed = mgr.clearAll()
            assertEquals(3, removed) // keep.mp4 + wave.wf + tmp
            assertFalse(File(main, "keep.mp4").exists())
            assertFalse(File(extra, "wave.wf").exists())
            assertFalse(File(main, "x.ptsidx.tmp").exists())
            assertTrue(txt.exists())
            assertEquals(0L, mgr.detailedStats().totalBytes)
            assertEquals(0, mgr.detailedStats().fileCount)

            // pin set survives clearAll: a recreated pinned file is protected from eviction.
            write(main, "keep.mp4", 100)
            mgr.evictIfNeeded()
            assertTrue(File(main, "keep.mp4").exists(), "pin retained after clearAll")
        } finally {
            main.deleteRecursively()
            extra.deleteRecursively()
        }
    }
}
