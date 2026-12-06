package com.kinetix3d.platform.project

import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.InMemoryWalJournal
import com.kinetix3d.model.ProjectMutationCodec
import com.kinetix3d.model.ProjectReducer
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TrackType
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectStoreTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun state(outUs: Long = 2_000_000L): ProjectState {
        val clip =
            ClipNode(
                clipId = "clip-1",
                trackId = "V1",
                timelineInUs = 0L,
                timelineOutUs = outUs,
            )
        val composition =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips = persistentMapOf(clip.clipId to clip),
                tracks = persistentListOf(TrackNode("V1", TrackType.VIDEO)),
            )
        return ProjectState(
            projectId = "demo",
            settings = settings,
            compositions = persistentMapOf("main" to composition),
            activeCompId = "main",
        )
    }

    private fun withTempDir(block: suspend (File) -> Unit) =
        runBlocking {
            val directory = Files.createTempDirectory("kproj-test").toFile()
            try {
                block(directory)
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun saveThenLoadRoundTrips() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            val saved = state()
            store.save(saved)
            assertEquals(saved, store.load())
            assertTrue(File(directory, "demo.kproj").isFile)
        }

    @Test
    fun loadReturnsNullWithoutSnapshot() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            assertNull(store.load())
        }

    @Test
    fun saveReplacesAnExistingSnapshot() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            store.save(state(outUs = 2_000_000L))
            store.save(state(outUs = 1_500_000L))
            assertEquals(
                1_500_000L,
                store
                    .load()
                    ?.activeComposition()
                    ?.clips
                    ?.getValue("clip-1")
                    ?.timelineOutUs,
            )
        }

    @Test
    fun recordClipUpdateAppendsWalAndSaves() =
        withTempDir { directory ->
            val wal = InMemoryWalJournal()
            val store = ProjectStore(directory, wal, "demo")
            val base = state()
            store.save(base)
            val updatedClip =
                base
                    .activeComposition()
                    .clips
                    .getValue("clip-1")
                    .copy(timelineOutUs = 1_500_000L)
            val updatedState = ProjectReducer.apply(base, ProjectMutationCodec.updateClip("main", updatedClip))
            val seq = store.recordClipUpdate(updatedState, updatedClip)
            assertEquals(1L, seq)
            assertEquals(1, wal.readRecordsFrom(0).size)
            assertEquals(updatedState, store.load())
        }

    @Test
    fun recordSnapshotAppendsAndSaves() =
        withTempDir { directory ->
            val wal = InMemoryWalJournal()
            val store = ProjectStore(directory, wal, "demo")
            val base = state()
            store.save(base)
            val replacement = state(outUs = 1_500_000L)
            val seq = store.recordSnapshot(replacement)
            assertEquals(1L, seq)
            assertEquals(1, wal.readRecordsFrom(0).size)
            assertEquals(replacement, store.load())
        }

    @Test
    fun recoverReplaysWalOnTopOfSnapshot() =
        withTempDir { directory ->
            val wal = InMemoryWalJournal()
            val store = ProjectStore(directory, wal, "demo")
            val base = state()
            store.save(base)
            val updatedClip =
                base
                    .activeComposition()
                    .clips
                    .getValue("clip-1")
                    .copy(timelineOutUs = 1_500_000L)
            val updatedState = ProjectReducer.apply(base, ProjectMutationCodec.updateClip("main", updatedClip))
            wal.append(ProjectMutationCodec.updateClip("main", updatedClip))

            val recovered = store.recover(base)
            assertEquals(updatedState, recovered)
            assertEquals(updatedState, store.load())
            assertEquals(1L, wal.lastAppliedSeq())
            assertTrue(wal.readRecordsFrom(wal.lastAppliedSeq()).isEmpty())
        }

    @Test
    fun recoverWithoutWalReturnsTheBaseState() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            val base = state()
            assertEquals(base, store.recover(base))
        }

    // ------------------------------------------------------------------
    // loadResult(): NotFound / Loaded / Corrupt + .kproj.corrupt backup
    // ------------------------------------------------------------------
    @Test
    fun `loadResult returns NotFound when no snapshot`() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            assertEquals(LoadResult.NotFound, store.loadResult())
        }

    @Test
    fun `loadResult returns Loaded when snapshot valid`() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            val saved = state()
            store.save(saved)
            val result = store.loadResult()
            assertTrue(result is LoadResult.Loaded, "Loaded: $result")
            assertEquals(saved, (result as LoadResult.Loaded).state)
        }

    @Test
    fun `loadResult returns Corrupt and creates kproj_corrupt backup`() =
        withTempDir { directory ->
            val store = ProjectStore(directory, InMemoryWalJournal(), "demo")
            val kproj = File(directory, "demo.kproj")
            kproj.parentFile?.mkdirs()
            kproj.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04, 0x05)) // not a project

            val result = store.loadResult()
            assertTrue(result is LoadResult.Corrupt, "Corrupt: $result")
            result as LoadResult.Corrupt
            // backup name <name>.kproj.corrupt
            assertEquals(File(directory, "demo.kproj.corrupt").absolutePath, result.backupFile.absolutePath)
            assertTrue(result.backupFile.isFile, ".kproj.corrupt backup created")
            // original corrupt .kproj renamed aside (no silent overwrite)
            assertTrue(!kproj.exists() || kproj.readBytes().isEmpty(), "corrupt kproj renamed")
            assertTrue(
                result.cause.message
                    .orEmpty()
                    .isNotEmpty() ||
                    result.cause.javaClass.simpleName
                        .isNotEmpty(),
            )
        }

    // ------------------------------------------------------------------
    // WAL checkpoint truncation after recordSnapshot / recordClipSplit / recordClipDelete
    // ------------------------------------------------------------------
    private suspend fun seedApplied(
        wal: InMemoryWalJournal,
        count: Int,
    ) {
        repeat(count) { wal.append(ProjectMutationCodec.replaceState(state())) }
        wal.markApplied(count.toLong())
    }

    @Test
    fun `recordSnapshot marks applied and checkpoints WAL truncation`() =
        withTempDir { directory ->
            val wal = InMemoryWalJournal()
            seedApplied(wal, 100)
            val store = ProjectStore(directory, wal, "demo")
            val seq = store.recordSnapshot(state(outUs = 1_500_000L))
            assertEquals(wal.lastAppliedSeq(), seq, "markApplied(seq) after save")
            assertTrue(wal.readRecordsFrom(wal.lastAppliedSeq()).isEmpty(), "no unapplied after checkpoint")
            // checkpoint truncation: retention bounded
            assertTrue(wal.readRecordsFrom(0).size <= 65, "WAL truncated to KEEP_LAST: ${wal.readRecordsFrom(0).size}")
        }

    @Test
    fun `recordClipSplit marks applied and checkpoints WAL truncation`() =
        withTempDir { directory ->
            val wal = InMemoryWalJournal()
            seedApplied(wal, 100)
            val store = ProjectStore(directory, wal, "demo")
            val base = state()
            val clip = base.activeComposition().clips.getValue("clip-1")
            val seq =
                store.recordClipSplit(
                    base,
                    clip.copy(timelineOutUs = 1_000_000L),
                    clip.copy(clipId = "clip-2", timelineInUs = 1_000_000L, timelineOutUs = 2_000_000L),
                )
            assertEquals(wal.lastAppliedSeq(), seq, "markApplied(seq) after save")
            assertTrue(wal.readRecordsFrom(wal.lastAppliedSeq()).isEmpty())
            assertTrue(wal.readRecordsFrom(0).size <= 65, "WAL truncated: ${wal.readRecordsFrom(0).size}")
        }

    @Test
    fun `recordClipDelete marks applied and checkpoints WAL truncation`() =
        withTempDir { directory ->
            val wal = InMemoryWalJournal()
            seedApplied(wal, 100)
            val store = ProjectStore(directory, wal, "demo")
            val seq = store.recordClipDelete(state(), "clip-1")
            assertEquals(wal.lastAppliedSeq(), seq, "markApplied(seq) after save")
            assertTrue(wal.readRecordsFrom(wal.lastAppliedSeq()).isEmpty())
            assertTrue(wal.readRecordsFrom(0).size <= 65, "WAL truncated: ${wal.readRecordsFrom(0).size}")
        }
}
