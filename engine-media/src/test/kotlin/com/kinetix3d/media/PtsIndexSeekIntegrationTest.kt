package com.kinetix3d.media

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PtsIndexSeekIntegrationTest {
    private fun tempDir(): File = Files.createTempDirectory("ptsidx-repo-test").toFile()

    private fun sourceFile(
        dir: File,
        name: String = "source.mp4",
    ): File = File(dir, name).apply { writeBytes(ByteArray(64) { it.toByte() }) }

    private fun writeIndex(
        cacheDir: File,
        key: String,
        syncPtsUs: LongArray,
    ): File =
        PtsIndexCodec.writeAtomic(
            File(cacheDir, "$key.ptsidx"),
            PtsIndex(durationUs = 10_000_000L, sampleCount = 300, syncPtsUs = syncPtsUs),
        )

    @Test
    fun nonBlockingFallbackWhileBuildSuspended() =
        runBlocking {
            val dir = tempDir()
            val cacheDir = File(dir, "cache").apply { mkdirs() }
            val source = sourceFile(dir)
            val gate = CompletableDeferred<Unit>()
            var builds = 0
            val repo =
                PtsIndexRepository(
                    cacheDir = cacheDir,
                    dispatcher = Dispatchers.Unconfined,
                    fingerprintProvider = { "fp" },
                    buildAction = { _, key ->
                        builds++
                        gate.await()
                        writeIndex(cacheDir, key, longArrayOf(0L, 1_000_000L))
                    },
                )
            try {
                assertNull(repo.lookupOrScheduleBuild(source.absolutePath))
                assertEquals(1, builds)
                // While the build is suspended the seek falls back to the clamped target.
                assertEquals(2_500_000L, repo.resolveSeekSyncPtsUs(source.absolutePath, 2_500_000L))
                assertEquals(1, builds) // deduplicated: no second build
                gate.complete(Unit)
                withTimeout(5_000L) { repo.awaitInFlight(source.absolutePath) }
                assertNotNull(repo.lookupOrScheduleBuild(source.absolutePath))
                assertEquals(1_000_000L, repo.resolveSeekSyncPtsUs(source.absolutePath, 2_500_000L))
            } finally {
                repo.close()
            }
        }

    @Test
    fun vfrKeyframeAccuracy() =
        runBlocking {
            val dir = tempDir()
            val cacheDir = File(dir, "cache").apply { mkdirs() }
            val source = sourceFile(dir)
            val syncPtsUs = longArrayOf(0L, 1_033_333L, 2_817_000L, 5_100_000L, 8_420_000L)
            writeIndex(cacheDir, "fp", syncPtsUs)
            val repo =
                PtsIndexRepository(
                    cacheDir = cacheDir,
                    dispatcher = Dispatchers.Unconfined,
                    fingerprintProvider = { "fp" },
                )
            try {
                assertEquals(0L, repo.resolveSeekSyncPtsUs(source.absolutePath, 0L))
                assertEquals(0L, repo.resolveSeekSyncPtsUs(source.absolutePath, 500_000L))
                assertEquals(1_033_333L, repo.resolveSeekSyncPtsUs(source.absolutePath, 1_500_000L))
                assertEquals(2_817_000L, repo.resolveSeekSyncPtsUs(source.absolutePath, 2_817_000L))
                assertEquals(5_100_000L, repo.resolveSeekSyncPtsUs(source.absolutePath, 6_000_000L))
                assertEquals(8_420_000L, repo.resolveSeekSyncPtsUs(source.absolutePath, 9_000_000L))
                // Negative targets clamp to 0 (nearest sync at/before 0).
                assertEquals(0L, repo.resolveSeekSyncPtsUs(source.absolutePath, -5L))
            } finally {
                repo.close()
            }
        }

    @Test
    fun deduplicatesConcurrentBuildsUnderUnconfined() =
        runBlocking {
            val dir = tempDir()
            val cacheDir = File(dir, "cache").apply { mkdirs() }
            val source = sourceFile(dir)
            val gate = CompletableDeferred<Unit>()
            var builds = 0
            val repo =
                PtsIndexRepository(
                    cacheDir = cacheDir,
                    dispatcher = Dispatchers.Unconfined,
                    fingerprintProvider = { "fp" },
                    buildAction = { _, key ->
                        builds++
                        gate.await()
                        writeIndex(cacheDir, key, longArrayOf(0L, 2_000_000L))
                    },
                )
            try {
                // Unconfined starts the lazy build inline; re-entrant lookups must hit
                // the inFlight map without triggering ConcurrentHashMap's "Recursive
                // update" IllegalStateException.
                val jobs =
                    List(20) {
                        launch(Dispatchers.Unconfined) {
                            assertNull(repo.lookupOrScheduleBuild(source.absolutePath))
                        }
                    }
                jobs.forEach { it.join() }
                assertEquals(1, builds)
                gate.complete(Unit)
                withTimeout(5_000L) { repo.awaitInFlight(source.absolutePath) }
                assertEquals(2_000_000L, repo.resolveSeekSyncPtsUs(source.absolutePath, 9_000_000L))
                assertEquals(1, builds)
            } finally {
                repo.close()
            }
        }

    @Test
    fun corruptIndexAndBuildFailureAreResilient() =
        runBlocking {
            val dir = tempDir()
            val cacheDir = File(dir, "cache").apply { mkdirs() }
            val source = sourceFile(dir)
            File(cacheDir, "fp.ptsidx").writeBytes(byteArrayOf(1, 2, 3))
            val repo =
                PtsIndexRepository(
                    cacheDir = cacheDir,
                    dispatcher = Dispatchers.Unconfined,
                    fingerprintProvider = { "fp" },
                    buildAction = { _, _ -> throw IllegalStateException("No video track in source") },
                )
            try {
                // Corrupt sidecar -> build scheduled -> audio-only-style failure swallowed.
                assertNull(repo.lookupOrScheduleBuild(source.absolutePath))
                withTimeout(5_000L) { repo.awaitInFlight(source.absolutePath) }
                // Still resilient on the next lookup (fresh build attempt, no throw).
                assertNull(repo.lookupOrScheduleBuild(source.absolutePath))
                withTimeout(5_000L) { repo.awaitInFlight(source.absolutePath) }
                // Missing path never throws and resolves to the clamped target.
                val missing = File(dir, "missing.mp4").absolutePath
                assertNull(repo.lookupOrScheduleBuild(missing))
                assertEquals(42L, repo.resolveSeekSyncPtsUs(missing, 42L))
            } finally {
                repo.close()
            }
        }

    @Test
    fun lruEvictsLeastRecentlyUsedEntries() =
        runBlocking {
            val dir = tempDir()
            val cacheDir = File(dir, "cache").apply { mkdirs() }
            val files = (1..4).map { i -> sourceFile(dir, "s$i.mp4") }
            files.forEachIndexed { i, f -> writeIndex(cacheDir, f.name, longArrayOf(0L, (i + 1) * 1_000_000L)) }
            val repo =
                PtsIndexRepository(
                    cacheDir = cacheDir,
                    dispatcher = Dispatchers.Unconfined,
                    maxMemoryEntries = 2,
                    fingerprintProvider = { it.name },
                    buildAction = { _, key -> writeIndex(cacheDir, key, longArrayOf(0L)) },
                )
            try {
                assertEquals(1_000_000L, repo.resolveSeekSyncPtsUs(files[0].absolutePath, 9_000_000L))
                assertEquals(2_000_000L, repo.resolveSeekSyncPtsUs(files[1].absolutePath, 9_000_000L))
                // Touch s1 again so s2 becomes the LRU entry.
                assertEquals(1_000_000L, repo.resolveSeekSyncPtsUs(files[0].absolutePath, 9_000_000L))
                assertEquals(3_000_000L, repo.resolveSeekSyncPtsUs(files[2].absolutePath, 9_000_000L))

                // s2 was evicted from memory -> deleting its disk index forces a rebuild.
                assertTrue(File(cacheDir, "${files[1].name}.ptsidx").delete())
                assertNull(repo.lookupOrScheduleBuild(files[1].absolutePath))
                withTimeout(5_000L) { repo.awaitInFlight(files[1].absolutePath) }
                assertEquals(0L, repo.resolveSeekSyncPtsUs(files[1].absolutePath, 9_000_000L))

                // s3 is still cached -> its memory copy survives disk deletion.
                assertTrue(File(cacheDir, "${files[2].name}.ptsidx").delete())
                assertEquals(3_000_000L, repo.resolveSeekSyncPtsUs(files[2].absolutePath, 9_000_000L))
            } finally {
                repo.close()
            }
        }

    @Test
    fun proxyCacheManagerTracksPtsidxStatsAndEviction() {
        val dir = tempDir()
        val cacheDir = File(dir, "cache").apply { mkdirs() }
        val a = writeIndex(cacheDir, "a", longArrayOf(0L))
        val b = writeIndex(cacheDir, "b", longArrayOf(0L, 500_000L))
        val total = a.length() + b.length()

        val manager = ProxyCacheManager(cacheDir, maxBytes = total)
        val stats = manager.stats()
        assertEquals(2, stats.fileCount)
        assertEquals(total, stats.totalBytes)
        assertEquals(0, manager.evictIfNeeded()) // exactly at budget

        // Below-budget manager evicts the unpinned .ptsidx, keeps pinned keys.
        val tight = ProxyCacheManager(cacheDir, maxBytes = 1L)
        tight.pin("a")
        assertTrue(tight.evictIfNeeded() >= 1)
        assertTrue(File(cacheDir, "a.ptsidx").isFile)
        assertFalse(File(cacheDir, "b.ptsidx").isFile)
        assertEquals(1, tight.stats().fileCount)
    }
}
