package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OmniTrackpadLayoutTest {
    @Test
    fun allSixOmniTrackpadModesPresent() {
        val names = OmniTrackpadMode.entries.map { it.name }
        assertEquals(6, OmniTrackpadMode.entries.size)
        listOf("MOVE", "PIVOT", "ROTATE", "SCALE", "CAMERA", "PEN").forEach { assertTrue(it in names, "$it missing") }
        assertEquals(
            listOf("MOVE", "PIVOT", "ROTATE", "SCALE", "CAMERA", "PEN"),
            OmniTrackpadMode.entries.map { it.name },
        )
    }

    @Test
    fun thirdAxisMappingPerMode() {
        assertEquals("Z-Position", thirdAxisLabel(OmniTrackpadMode.MOVE))
        assertEquals("Z-Anchor", thirdAxisLabel(OmniTrackpadMode.PIVOT))
        assertEquals("Z-Roll°", thirdAxisLabel(OmniTrackpadMode.ROTATE))
        assertEquals("Z-Scale", thirdAxisLabel(OmniTrackpadMode.SCALE))
        assertEquals("Camera FOV/Dolly", thirdAxisLabel(OmniTrackpadMode.CAMERA))
        assertEquals("Vertex Feather", thirdAxisLabel(OmniTrackpadMode.PEN))
    }

    @Test
    fun primaryTouchTarget44dp() {
        assertEquals(44f, OmniTrackpadTouchTargets.PRIMARY.value, 0.01f)
        // COMPACT_PORTRAIT / MEDIUM_FOLDABLE / EXPANDED_DESKTOP -> 44.dp (StudioWindowLayout.kt:59)
        for (mode in listOf(
            StudioLayoutMode.COMPACT_PORTRAIT,
            StudioLayoutMode.MEDIUM_FOLDABLE,
            StudioLayoutMode.EXPANDED_DESKTOP,
        )) {
            val m = studioLayoutMetrics(mode, 800)
            assertTrue(m.minTouchTarget.value >= 44f, "$mode min=${m.minTouchTarget.value}")
        }
    }

    @Test
    fun compactLandscapeTouchTarget32dp() {
        assertEquals(32f, OmniTrackpadTouchTargets.COMPACT_LANDSCAPE.value, 0.01f)
        val m = studioLayoutMetrics(StudioLayoutMode.COMPACT_LANDSCAPE, 360)
        assertTrue(m.minTouchTarget.value >= 32f, "min=${m.minTouchTarget.value}")
        assertEquals(32f, m.minTouchTarget.value, 0.01f) // StudioWindowLayout.kt:59
    }

    @Test
    fun absoluteFloor24dp() {
        assertEquals(24f, OmniTrackpadTouchTargets.ABSOLUTE_FLOOR.value, 0.01f)
        assertTrue(OmniTrackpadTouchTargets.PRIMARY.value >= OmniTrackpadTouchTargets.ABSOLUTE_FLOOR.value)
        assertTrue(OmniTrackpadTouchTargets.COMPACT_LANDSCAPE.value >= OmniTrackpadTouchTargets.ABSOLUTE_FLOOR.value)
    }

    @Test
    fun drumAndPenTouchTargets48dp() {
        assertEquals(48f, OmniTrackpadTouchTargets.DRUM_MIN.value, 0.01f)
        assertEquals(48f, OmniTrackpadTouchTargets.PEN_ACTION_PAD_MIN.value, 0.01f)
        assertEquals(48f, VERNIER_DRUM_MIN_TOUCH_TARGET.value, 0.01f)
        assertEquals(48f, PEN_ACTION_PAD_MIN_TOUCH_TARGET.value, 0.01f)
        assertTrue(VERNIER_DRUM_MIN_TOUCH_TARGET.value >= 48f)
        assertTrue(PEN_ACTION_PAD_MIN_TOUCH_TARGET.value >= 48f)
    }

    @Test
    fun vertexAndGraphHandleHitRadius28dp() {
        assertEquals(28f, OmniTrackpadTouchTargets.VERTEX_HIT_RADIUS.value, 0.01f)
        assertEquals(28f, OmniTrackpadTouchTargets.GRAPH_HANDLE_HIT_RADIUS.value, 0.01f)
        assertEquals(28f, PEN_VERTEX_HIT_RADIUS.value, 0.01f)
    }

    @Test
    fun precisionPillMinTouchTarget() {
        assertTrue(PRECISION_PILL_MIN_TOUCH_TARGET.value >= 44f)
    }
}
