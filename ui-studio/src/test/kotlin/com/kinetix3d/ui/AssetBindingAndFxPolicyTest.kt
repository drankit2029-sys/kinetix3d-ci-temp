package com.kinetix3d.ui

import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.render.demoClipGraph
import com.kinetix3d.render.demoEffectsGraph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssetBindingAndFxPolicyTest {
    private fun asset(
        id: String,
        durationUs: Long,
        kind: AssetKind = AssetKind.VIDEO,
    ) = MediaAssetDescriptor(
        assetId = id,
        uri = "/media/$id.mp4",
        mimeType = "video/mp4",
        sizeBytes = 1L,
        kind = kind,
        durationUs = durationUs,
    )

    @Test
    fun rebindPutsAssetInPoolAndBindsActiveV1ClipAtPlayhead() {
        val state = demoProjectState()
        val selected = asset("a1", 6_000_000L)
        val (updated, playhead) = rebindV1ClipForAsset(state, selected, 3_000_000L)

        assertEquals(selected, updated.mediaPool["a1"])
        assertEquals(3_000_000L, playhead)
        // 3 s sits inside the first V1 clip (Winter Olympics, 0..8 s).
        assertEquals(
            "a1",
            updated
                .activeComposition()
                .clips
                .getValue("Winter Olympics")
                .assetId,
        )
        // Remaining unbound V1 placeholders are bound too (no empty source on scrub).
        val v1 =
            updated
                .activeComposition()
                .clips.values
                .filter { it.trackId == "V1" }
        assertTrue(v1.all { it.assetId == "a1" })
    }

    @Test
    fun secondVideoReplacementRebindsTheActiveClipCleanly() {
        val first = asset("a1", 6_000_000L)
        val second = asset("a2", 4_000_000L)
        val afterFirst = rebindV1ClipForAsset(demoProjectState(), first, 1_000_000L).first
        // 9 s sits inside B-Roll (8..14 s): the second selection must win there.
        val (afterSecond, playhead) = rebindV1ClipForAsset(afterFirst, second, 9_000_000L)

        assertEquals(second, afterSecond.mediaPool["a2"])
        assertEquals(9_000_000L, playhead)
        val active = afterSecond.activeComposition().clips.getValue("B-Roll")
        assertEquals("a2", active.assetId)
        // A 4 s asset can never leave a 6 s clip behind.
        assertTrue(active.durationUs in 1L..4_000_000L)
    }

    @Test
    fun imageWithZeroDurationNeverCollapsesBelowThreeSeconds() {
        val image =
            MediaAssetDescriptor(
                assetId = "img",
                uri = "/media/img.png",
                mimeType = "image/png",
                sizeBytes = 1L,
                kind = AssetKind.IMAGE,
                durationUs = 0L,
            )
        val (updated, _) = rebindV1ClipForAsset(demoProjectState(), image, 3_000_000L)
        val v1 =
            updated
                .activeComposition()
                .clips.values
                .filter { it.trackId == "V1" }
        assertTrue(v1.isNotEmpty())
        assertTrue(v1.all { it.assetId == "img" })
        assertTrue(v1.all { it.durationUs >= 3_000_000L })
    }

    @Test
    fun fxSelectionClearsNodeStudioGraphStateSoEffectiveGraphReflectsIt() {
        val demo = demoClipGraph()
        val nodeStudio = demoEffectsGraph()
        // While Node Studio overrides, the FX sheet is shadowed.
        assertEquals(nodeStudio, resolveEffectiveNodeGraph(nodeStudio, demo))

        val selection = applyFxSheetSelection(nodeStudio, listOf("glitch"))
        assertNull(selection.nodeStudioGraph)
        assertEquals(listOf("glitch"), selection.selectedEffects)
        // After selection the FX-sheet demo graph is effective again.
        assertEquals(demo, resolveEffectiveNodeGraph(selection.nodeStudioGraph, demo))
    }
}
