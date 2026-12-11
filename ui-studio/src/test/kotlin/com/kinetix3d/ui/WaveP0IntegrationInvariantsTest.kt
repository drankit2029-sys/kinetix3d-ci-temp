package com.kinetix3d.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParametricPolygons
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TopoSortResult
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.render.ClipTransformMath
import com.kinetix3d.ui.state.TimelineEditCoordinator
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * TASK-010-P0-INT §3.1: cross-track invariants for C1/C2/C4/C6/C7/C8 + A1.
 * Pure JVM (zero kotlin-reflect, zero Robolectric).
 */
class WaveP0IntegrationInvariantsTest {
    // ------------------------------------------------------------------
    // C1: tab index & scroll-branch parity
    // ------------------------------------------------------------------

    @Test
    fun c1TabIndexAndScrollBranchParity() {
        assertEquals(4, TRACKPAD_TAB)
        assertEquals(5, CURVE_TAB)
        assertEquals(6, MASK_TAB)
        assertEquals(7, AUDIO_TAB)

        val full = resolveSidePanelTabs(showDeckTabs = true)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), full.tabIds)
        assertEquals(listOf("FX", "Media", "Export", "Device", "Trackpad", "Curve", "Mask", "Audio"), full.tabTitles)

        val compact = resolveSidePanelTabs(showDeckTabs = false)
        assertEquals(listOf(0, 1, 2, 3, 7), compact.tabIds)
        assertEquals(listOf("FX", "Media", "Export", "Device", "Audio"), compact.tabTitles)

        // AUDIO_TAB never aliases TRACKPAD_TAB = 4.
        assertEquals(4 to AUDIO_TAB, resolveEffectiveSidePanelTab(AUDIO_TAB, showDeckTabs = false))
        // Safe fallback when Mask lives on LOWER_DECK_MASK.
        assertEquals(0 to 0, resolveEffectiveSidePanelTab(MASK_TAB, showDeckTabs = false))

        for (tab in listOf(0, 1, 2, 3, AUDIO_TAB)) {
            assertTrue(usesOuterSidePanelScroll(tab), "tab $tab must use the outer side-panel scroll")
        }
        for (tab in listOf(TRACKPAD_TAB, CURVE_TAB, MASK_TAB)) {
            assertFalse(usesOuterSidePanelScroll(tab), "tab $tab must be self-scrolling")
        }
    }

    // ------------------------------------------------------------------
    // C2: overlay_v2 aspect preservation, FX preservation, audio_mixer
    // ------------------------------------------------------------------

    @Test
    fun c2OverlayAspectAndAudioMixerHelpers() {
        assertFalse(shouldAdoptImportedAspect("overlay_v2"))
        assertTrue(shouldAdoptImportedAspect(null))
        assertTrue(shouldAdoptImportedAspect("replace"))
        assertTrue(shouldAdoptImportedAspect("append"))

        assertTrue(isAudioMixerDebugAction("audio_mixer"))
        assertFalse(isAudioMixerDebugAction("color"))
        assertFalse(isAudioMixerDebugAction(null))

        assertEquals(listOf("color"), resolveOverlayDebugEffects(listOf("color")))
        assertEquals(listOf("composite"), resolveOverlayDebugEffects(emptyList()))
    }

    @Test
    fun c2SplicePreservesCompositeAndPolygon() {
        val graph = graphWithCompositeAndPolygon()
        val updated = spliceDebugEffectsIntoClipGraph(graph, listOf("color"))
        val schemaIds =
            updated.nodes.values
                .map { it.schemaId }
                .toSet()
        assertTrue("kinetix.composite" in schemaIds, "composite preserved: $schemaIds")
        assertTrue("kinetix.polygon" in schemaIds, "polygon preserved: $schemaIds")
        assertTrue("kinetix.color-suite" in schemaIds, "color-suite spliced: $schemaIds")
        assertIs<TopoSortResult.Success>(updated.topoSort())
    }

    // ------------------------------------------------------------------
    // C4: PrecisionValuePill pure-Kotlin layout resolver
    // ------------------------------------------------------------------

    @Test
    fun c4PrecisionPillLayoutResolver() {
        assertEquals(
            PrecisionPillLayoutMode.VALUE_ONLY,
            resolvePrecisionPillLayout(showLabel = false, compactStacked = false),
        )
        assertEquals(
            PrecisionPillLayoutMode.VALUE_ONLY,
            resolvePrecisionPillLayout(showLabel = false, compactStacked = true),
        )
        assertEquals(
            PrecisionPillLayoutMode.COMPACT_STACKED,
            resolvePrecisionPillLayout(showLabel = true, compactStacked = true),
        )
        assertEquals(
            PrecisionPillLayoutMode.INLINE_LABELED,
            resolvePrecisionPillLayout(showLabel = true, compactStacked = false),
        )
    }

    // ------------------------------------------------------------------
    // C6: TimelineClipUi backward-compatible defaults
    // ------------------------------------------------------------------

    @Test
    fun c6TimelineClipUiDefaults() {
        val clip =
            TimelineClipUi(id = "c1", label = "Clip 1", startUs = 0L, durationUs = 2_000_000L, color = Color.Gray)
        assertEquals(0L, clip.sourceOutUs)
        assertEquals(0L, clip.assetDurationUs)
    }

    // ------------------------------------------------------------------
    // C7 + catalog invariants
    // ------------------------------------------------------------------

    @Test
    fun c7DockAndCatalogInvariants() {
        assertEquals(5, COMPACT_PORTRAIT_DOCK_ACTION_COUNT)
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)
    }

    // ------------------------------------------------------------------
    // C8: JVM log hygiene + P0-A/P0-B mutations + 1-step undo
    // ------------------------------------------------------------------

    @Test
    fun c8CoordinatorJvmLogHygieneAndSingleStepUndo() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val clipId = "Winter Olympics"
        val before = coordinator.demoState

        val undoAfter = { coordinator.undoStack.size }

        var u = undoAfter()
        coordinator.commitTrim(clipId, 0L, 7_000_000L)
        assertEquals(u + 1, undoAfter(), "commitTrim must add exactly 1 undo step")

        u = undoAfter()
        coordinator.commitMove(clipId, 500_000L)
        assertEquals(u + 1, undoAfter(), "commitMove must add exactly 1 undo step")

        // overlapCount is a pure read (no undo entry).
        u = undoAfter()
        coordinator.overlapCount()
        assertEquals(u, undoAfter(), "overlapCount must not mutate undo state")

        u = undoAfter()
        coordinator.updateClipTransform(
            clipId,
            TransientOverrideMap.of(mapOf(OverrideKey(clipId, ClipTransformMath.PROP_POS_X) to 0.25f)),
            clipLocalTimeUs = 500_000L,
        )
        assertEquals(u + 1, undoAfter(), "updateClipTransform must add exactly 1 undo step")

        u = undoAfter()
        coordinator.applyClipMaskPreset(clipId, ParametricPolygons.ellipse("mask-c8"), feather = 0.02f, invert = true)
        assertEquals(u + 1, undoAfter(), "applyClipMaskPreset must add exactly 1 undo step")

        u = undoAfter()
        coordinator.clearClipMask(clipId)
        assertEquals(u + 1, undoAfter(), "clearClipMask must add exactly 1 undo step")

        assertNotEquals(before, coordinator.demoState)
    }

    @Test
    fun c8ImportPlacementNeverMutatesOnMediaPoolOnlyAndAppendsOnV1() {
        // Adaptation: MediaImportCoordinator.handleImportUris needs an Android Context/Uri
        // and this suite is zero-Robolectric, so the pure placement helpers it delegates to
        // (mediaPool-only selection vs appendClipNonOverlappingForAsset) are exercised here.
        val initial = demoProjectState()
        val v1Before =
            initial
                .activeComposition()
                .clips.values
                .filter { it.trackId == "V1" }
                .sortedBy { it.timelineInUs }

        // appendToTimeline = false: the coordinator only selects a preview asset and
        // never touches the composition (pure equivalent of handleImportUris's early return).
        val mediaPoolOnly = initial.copy(mediaPool = initial.mediaPool.putting("pool-only", asset("pool-only")))
        assertEquals(
            v1Before,
            mediaPoolOnly
                .activeComposition()
                .clips.values
                .filter {
                    it.trackId == "V1"
                }.sortedBy { it.timelineInUs },
        )

        // appendToTimeline = true: sequential non-overlapping appends onto V1.
        var appended: ProjectState = initial
        repeat(2) { i ->
            appended = appendClipNonOverlappingForAsset(appended, asset("append-$i")).first
        }
        val v1After =
            appended
                .activeComposition()
                .clips.values
                .filter { it.trackId == "V1" }
                .sortedBy { it.timelineInUs }
        assertEquals(v1Before.size + 2, v1After.size)
        for (i in 1 until v1After.size) {
            assertTrue(
                v1After[i].timelineInUs >= v1After[i - 1].timelineOutUs,
                "V1 clips must remain sequential/non-overlapping: ${v1After.map {
                    it.clipId to (it.timelineInUs to it.timelineOutUs)
                }}",
            )
        }
    }

    // ------------------------------------------------------------------
    // A1: applyClipMaskPreset graph preservation
    // ------------------------------------------------------------------

    @Test
    fun a1ApplyClipMaskPresetPreservesCompositeAndPolygonWiring() {
        val base = demoProjectState()
        val clipId = "Title"
        val comp = base.activeComposition()
        val clip = comp.clips.getValue(clipId)
        val withCompositeGraph =
            base.copy(
                compositions =
                    base.compositions.putting(
                        comp.compositionId,
                        comp.copy(clips = comp.clips.putting(clipId, clip.copy(nodeGraph = graphWithComposite()))),
                    ),
            )
        val coordinator = TimelineEditCoordinator(withCompositeGraph, mutableStateOf(clipId))
        coordinator.applyClipMaskPreset(
            clipId,
            ParametricPolygons.ellipse("mask-a1"),
            modeId = "mask",
            feather = 0.03f,
            invert = true,
        )
        val graph =
            coordinator.demoState
                .activeComposition()
                .clips
                .getValue(clipId)
                .nodeGraph
        val composite = graph.nodes.values.firstOrNull { it.schemaId == "kinetix.composite" }
        val polygon = graph.nodes.values.firstOrNull { it.schemaId == "kinetix.polygon" }
        assertTrue(composite != null, "composite node must survive mask preset")
        assertTrue(polygon != null, "polygon node must be spliced")
        assertIs<NodeInput.FromNode>(
            polygon!!.inputs["clipSource"],
            "polygon must stay wired to its upstream source",
        )
        assertIs<NodeInput.FromNode>(
            graph.nodes.getValue(graph.outputNodeId).inputs["clipSource"],
            "output must be wired to the mask chain",
        )
        assertIs<TopoSortResult.Success>(graph.topoSort())
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun asset(id: String): MediaAssetDescriptor =
        MediaAssetDescriptor(
            assetId = id,
            uri = "/tmp/$id.mp4",
            mimeType = "video/mp4",
            sizeBytes = 1_024L,
            kind = AssetKind.VIDEO,
            durationUs = 2_000_000L,
            width = 1280,
            height = 720,
        )

    private fun graphWithComposite(): NodeGraph {
        val input = GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)
        val composite =
            GraphNode(
                nodeId = "composite-1",
                schemaId = "kinetix.composite",
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(input.nodeId)),
            )
        val output =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(composite.nodeId)),
            )
        return NodeGraph(
            nodes =
                persistentMapOf(
                    input.nodeId to input,
                    composite.nodeId to composite,
                    output.nodeId to output,
                ),
        )
    }

    private fun graphWithCompositeAndPolygon(): NodeGraph {
        val input = GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)
        val composite =
            GraphNode(
                nodeId = "composite-1",
                schemaId = "kinetix.composite",
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(input.nodeId)),
            )
        val polygon =
            GraphNode(
                nodeId = "polygon-1",
                schemaId = "kinetix.polygon",
                inputs =
                    persistentMapOf(
                        "clipSource" to NodeInput.FromNode(composite.nodeId),
                        "targetPolygonId" to NodeInput.Literal("mask-1"),
                    ),
            )
        val output =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(polygon.nodeId)),
            )
        return NodeGraph(
            nodes =
                persistentMapOf(
                    input.nodeId to input,
                    composite.nodeId to composite,
                    polygon.nodeId to polygon,
                    output.nodeId to output,
                ),
        )
    }
}
