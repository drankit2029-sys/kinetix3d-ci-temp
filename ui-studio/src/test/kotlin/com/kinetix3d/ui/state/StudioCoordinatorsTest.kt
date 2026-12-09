package com.kinetix3d.ui.state

import androidx.compose.runtime.mutableLongStateOf
import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.CopiedFxStack
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.render.demoClipGraph
import com.kinetix3d.render.demoKernelGraph
import com.kinetix3d.ui.demoProjectState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioCoordinatorsTest {
    // ---- TimelineEditCoordinator ----

    @Test
    fun `undo stack respects UNDO_LIMIT and redo round-trips`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        repeat(TimelineEditCoordinator.UNDO_LIMIT + 10) { i ->
            coordinator.applyEdit(coordinator.demoState.copy(projectId = "p$i"))
        }
        assertEquals(TimelineEditCoordinator.UNDO_LIMIT, coordinator.undoStack.size)
        repeat(TimelineEditCoordinator.UNDO_LIMIT) { coordinator.undo() }
        assertTrue(coordinator.undoStack.isEmpty())
        assertEquals(TimelineEditCoordinator.UNDO_LIMIT, coordinator.redoStack.size)
        repeat(TimelineEditCoordinator.UNDO_LIMIT) { coordinator.redo() }
        assertTrue(coordinator.redoStack.isEmpty())
        assertEquals("p59", coordinator.demoState.projectId)
    }

    @Test
    fun `identical edits are not recorded and redo is cleared by a new edit`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val base = coordinator.demoState
        coordinator.applyEdit(base)
        assertTrue(coordinator.undoStack.isEmpty())
        coordinator.applyEdit(base.copy(projectId = "a"))
        coordinator.undo()
        assertEquals(1, coordinator.redoStack.size)
        coordinator.applyEdit(coordinator.demoState.copy(projectId = "b"))
        assertTrue(coordinator.redoStack.isEmpty())
    }

    @Test
    fun `rebindV1ClipForAsset binds V1 clips to the asset`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val asset =
            MediaAssetDescriptor(
                assetId = "asset-x",
                uri = "/tmp/x.mp4",
                mimeType = "video/mp4",
                sizeBytes = 1024,
                kind = AssetKind.VIDEO,
                fastFingerprint = "fp",
                durationUs = 10_000_000L,
                width = 1920,
                height = 1080,
                name = "x.mp4",
            )
        val (updated, playhead) = coordinator.rebindV1ClipForAsset(asset, 500_000L)
        assertNotNull(updated.mediaPool[asset.assetId])
        val v1Track =
            updated
                .activeComposition()
                .tracks
                .first { it.trackId == "V1" }
        val v1Clips =
            updated
                .activeComposition()
                .clips.values
                .filter { it.trackId == v1Track.trackId }
        assertTrue(v1Clips.isNotEmpty())
        assertTrue(v1Clips.any { it.assetId == asset.assetId })
        assertTrue(playhead >= 0L)
    }

    @Test
    fun `undo redo retains selected clip id across both callbacks`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val clip2Id = "Winter Olympics"
        val captured = mutableListOf<String?>()
        coordinator.onUndoRedo = { _ ->
            captured.add(coordinator.lastUndoRedoSelectedClipId)
        }
        coordinator.selectedClipIdState.value = clip2Id
        val copied = CopiedFxStack(nodeGraph = demoKernelGraph(listOf("glitch")), transform = null, summary = "1 FX")
        assertTrue(coordinator.pasteFxToClip(clip2Id, copied))
        assertNull(coordinator.lastUndoRedoSelectedClipId, "a new edit resets the retention slot")
        coordinator.undo()
        // undo() clears the selection but captures it for the following redo.
        assertNull(coordinator.selectedClipIdState.value)
        assertEquals(clip2Id, coordinator.lastUndoRedoSelectedClipId)
        coordinator.redo()
        assertNull(coordinator.selectedClipIdState.value)
        assertEquals(clip2Id, coordinator.lastUndoRedoSelectedClipId)
        assertEquals(listOf<String?>(clip2Id, clip2Id), captured, "both callbacks restore Clip 2's FX")
    }

    // ---- NodeGraphCoordinator ----

    @Test
    fun `onSelectEffects clears node studio graph`() {
        val coordinator = NodeGraphCoordinator()
        coordinator.nodeStudioGraphState.value = demoClipGraph()
        assertNotNull(coordinator.resolveEffectiveGraph(demoClipGraph()))
        coordinator.onSelectEffects(listOf("blur"))
        assertNull(coordinator.nodeStudioGraphState.value)
        assertEquals(listOf("blur"), coordinator.selectedEffectsState.value)
        // Effective graph falls back to the demo graph.
        assertEquals(demoClipGraph().nodes.size, coordinator.resolveEffectiveGraph(demoClipGraph()).nodes.size)
    }

    @Test
    fun `node mutations add connect and delete`() {
        val coordinator = NodeGraphCoordinator()
        val base = demoClipGraph()
        coordinator.addNode(base, "kinetix.blur", null, com.kinetix3d.model.Vec2(10f, 20f))
        val graph = coordinator.nodeStudioGraphState.value!!
        val added = graph.nodes.values.first { it.schemaId == "kinetix.blur" }
        val input = graph.nodes.values.first { it.schemaId == "kinetix.group.input" }
        coordinator.connect(graph, input.nodeId, "out", added.nodeId, "clipSource")
        val connected = coordinator.nodeStudioGraphState.value!!
        assertEquals(
            com.kinetix3d.model.NodeInput
                .FromNode(input.nodeId, "out"),
            connected.nodes.getValue(added.nodeId).inputs["clipSource"],
        )
        coordinator.deleteNode(connected, added.nodeId)
        assertNull(coordinator.nodeStudioGraphState.value!!.nodes[added.nodeId])
    }

    // ---- PlaybackCoordinator ----

    @Test
    fun `120 hz wall clock advance is monotonic and never seeks`() {
        val playhead = mutableLongStateOf(0L)
        val coordinator = PlaybackCoordinator(playhead, durationUs = 10_000_000L, frameRate = 120.0)
        coordinator.updateTimeline(10_000_000L, 120.0)
        coordinator.play(0L)
        var last = -1L
        val frameNanos = 8_333_333L
        for (i in 1..120) {
            val pts = coordinator.advanceFrame(i * frameNanos, audioPositionUs = null)
            assertTrue(pts > last, "not monotonic at frame $i: $pts <= $last")
            last = pts
            assertEquals(pts, playhead.longValue)
        }
        // ~1s of wall-clock progress; a seekTo(frameNanos) reset would jump to the 10s duration.
        assertTrue(last in 990_000..1_010_000, "pts=$last")
    }

    @Test
    fun `audio master branch re-anchors the clock`() {
        val playhead = mutableLongStateOf(0L)
        val coordinator = PlaybackCoordinator(playhead, durationUs = 10_000_000L, frameRate = 60.0)
        coordinator.play(0L)
        val pts = coordinator.advanceFrame(2_000_000_000L, audioPositionUs = 500_000L)
        assertEquals(500_000L, pts)
        assertEquals(500_000L, playhead.longValue)
        // Wall clock continues from the audio anchor, not from the old one.
        val next = coordinator.advanceFrame(2_100_000_000L, audioPositionUs = null)
        assertTrue(next in 590_000..610_000, "next=$next")
    }
}
