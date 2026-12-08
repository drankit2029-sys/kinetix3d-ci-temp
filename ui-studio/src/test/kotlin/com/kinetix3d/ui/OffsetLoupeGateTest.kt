package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffsetLoupeGateTest {
    @Test
    fun loupeActivatesOnlyForPressedPolygonPen() {
        assertTrue(shouldActivateLoupe(ViewportOverlayMode.POLYGON_PEN, pressed = true))
    }

    @Test
    fun loupeNeverActivatesOutsidePolygonPen() {
        // The stray-circle bug: a plain preview tap in any other mode must
        // never activate the loupe.
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.NONE, pressed = true))
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.VIEWER_SPLIT, pressed = true))
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.STAGE_3D_CAMERA, pressed = true))
    }

    @Test
    fun loupeNeverActivatesWhenReleasedEvenInPolygonPen() {
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.POLYGON_PEN, pressed = false))
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.NONE, pressed = false))
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.VIEWER_SPLIT, pressed = false))
        assertFalse(shouldActivateLoupe(ViewportOverlayMode.STAGE_3D_CAMERA, pressed = false))
    }
}
