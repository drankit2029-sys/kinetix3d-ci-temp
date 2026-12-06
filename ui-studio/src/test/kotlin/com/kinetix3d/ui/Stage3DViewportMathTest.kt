package com.kinetix3d.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage3DViewportMathTest {
    @Test
    fun `orbit delta maps horizontal drag to yaw and vertical drag to pitch`() {
        val horizontal = Stage3DViewportMath.orbitDelta(Offset(10f, 0f))
        assertEquals(4.5f, horizontal.yawDeltaDeg, 0.001f)
        assertEquals(0f, horizontal.pitchDeltaDeg, 0.001f)

        val downward = Stage3DViewportMath.orbitDelta(Offset(0f, 10f))
        assertEquals(0f, downward.yawDeltaDeg, 0.001f)
        assertEquals(-4.5f, downward.pitchDeltaDeg, 0.001f)

        val custom = Stage3DViewportMath.orbitDelta(Offset(2f, -2f), sensitivity = 1f)
        assertEquals(2f, custom.yawDeltaDeg, 0.001f)
        assertEquals(2f, custom.pitchDeltaDeg, 0.001f)
    }

    @Test
    fun `orbit delta rejects non-finite drag`() {
        val delta = Stage3DViewportMath.orbitDelta(Offset(Float.NaN, 0f))
        assertEquals(Stage3DCameraDelta(), delta)
    }

    @Test
    fun `applyOrbit accumulates yaw and clamps pitch`() {
        val camera = Stage3DCamera(pitchDeg = 88f)
        val orbited = Stage3DViewportMath.applyOrbit(camera, Offset(100f, -100f))
        assertEquals(Stage3DViewportMath.MAX_PITCH_DEG, orbited.pitchDeg, 0.001f)
        assertEquals(45f, orbited.yawDeg, 0.001f)

        val lower = Stage3DViewportMath.applyOrbit(Stage3DCamera(pitchDeg = -88f), Offset(0f, 100f))
        assertEquals(Stage3DViewportMath.MIN_PITCH_DEG, lower.pitchDeg, 0.001f)
    }

    @Test
    fun `pitch clamps to plus minus 89`() {
        assertEquals(-89f, Stage3DViewportMath.clampPitch(-100f), 0.001f)
        assertEquals(89f, Stage3DViewportMath.clampPitch(100f), 0.001f)
        assertEquals(12f, Stage3DViewportMath.clampPitch(12f), 0.001f)
        assertEquals(0f, Stage3DViewportMath.clampPitch(Float.NaN), 0.001f)
    }

    @Test
    fun `yaw wraps into minus 180 to 180`() {
        assertEquals(10f, Stage3DViewportMath.normalizeYaw(370f), 0.001f)
        assertEquals(170f, Stage3DViewportMath.normalizeYaw(-190f), 0.001f)
        assertEquals(180f, Stage3DViewportMath.normalizeYaw(180f), 0.001f)
        assertEquals(180f, Stage3DViewportMath.normalizeYaw(-180f), 0.001f)
        assertEquals(0f, Stage3DViewportMath.normalizeYaw(Float.NaN), 0.001f)
    }

    @Test
    fun `pan delta is scaled inversely by dolly`() {
        assertEquals(Offset(10f, 20f), Stage3DViewportMath.panDelta(Offset(20f, 40f), 2f))
        assertEquals(Offset(40f, 80f), Stage3DViewportMath.panDelta(Offset(20f, 40f), 0.5f))
        assertEquals(Offset.Zero, Stage3DViewportMath.panDelta(Offset(Float.NaN, 0f), 1f))
        val applied = Stage3DViewportMath.applyPan(Stage3DCamera(dolly = 2f), Offset(20f, 40f))
        assertEquals(Offset(10f, 20f), applied.panOffset)
    }

    @Test
    fun `pinch dolly is clamped to zoom bounds`() {
        assertEquals(0.5f, Stage3DViewportMath.pinchDelta(2f).dollyFactor, 0.001f)
        assertEquals(2f, Stage3DViewportMath.pinchDelta(0.5f).dollyFactor, 0.001f)
        assertEquals(1f, Stage3DViewportMath.pinchDelta(1f).dollyFactor, 0.001f)
        assertEquals(Stage3DCameraDelta(), Stage3DViewportMath.pinchDelta(0f))

        assertEquals(0.25f, Stage3DViewportMath.applyPinch(Stage3DCamera(dolly = 1f), 100f).dolly, 0.001f)
        assertEquals(8f, Stage3DViewportMath.applyPinch(Stage3DCamera(dolly = 1f), 0.001f).dolly, 0.001f)
        assertEquals(1f, Stage3DViewportMath.applyPinch(Stage3DCamera(dolly = 1f), Float.NaN).dolly, 0.001f)
    }

    @Test
    fun `dolly and fov clamp to physical bounds`() {
        assertEquals(0.25f, Stage3DViewportMath.clampDolly(0.01f), 0.001f)
        assertEquals(8f, Stage3DViewportMath.clampDolly(100f), 0.001f)
        assertEquals(1f, Stage3DViewportMath.clampDolly(Float.NaN), 0.001f)
        assertEquals(10f, Stage3DViewportMath.clampFov(1f), 0.001f)
        assertEquals(120f, Stage3DViewportMath.clampFov(500f), 0.001f)
        assertEquals(45f, Stage3DViewportMath.clampFov(Float.NaN), 0.001f)
    }

    @Test
    fun `pinch can adjust fov instead of dolly`() {
        val delta = Stage3DViewportMath.pinchDelta(1.5f, adjustFov = true)
        assertEquals(15f, delta.fovDeltaDeg, 0.001f)
        assertEquals(1f, delta.dollyFactor, 0.001f)

        assertEquals(60f, Stage3DViewportMath.applyPinch(Stage3DCamera(fovDeg = 45f), 1.5f, true).fovDeg, 0.001f)
        assertEquals(120f, Stage3DViewportMath.applyPinch(Stage3DCamera(fovDeg = 119f), 2f, true).fovDeg, 0.001f)
    }

    @Test
    fun `touch target floors follow StudioWindowLayout metrics`() {
        val landscape = Stage3DViewportMath.touchTarget(StudioLayoutMode.COMPACT_LANDSCAPE, 360)
        val portrait = Stage3DViewportMath.touchTarget(StudioLayoutMode.COMPACT_PORTRAIT, 800)
        val foldable = Stage3DViewportMath.touchTarget(StudioLayoutMode.MEDIUM_FOLDABLE, 841)
        val desktop = Stage3DViewportMath.touchTarget(StudioLayoutMode.EXPANDED_DESKTOP, 800)

        assertEquals(32f, landscape.value, 0.01f)
        assertEquals(44f, portrait.value, 0.01f)
        assertEquals(44f, foldable.value, 0.01f)
        assertEquals(44f, desktop.value, 0.01f)
        listOf(landscape, portrait, foldable, desktop).forEach {
            assertTrue("$it must respect the 24.dp absolute floor", it >= 24.dp)
        }
    }

    @Test
    fun `touch target compliance rejects undersized controls`() {
        assertTrue(Stage3DViewportMath.isTouchTargetCompliant(44.dp, StudioLayoutMode.COMPACT_PORTRAIT, 800))
        assertFalse(Stage3DViewportMath.isTouchTargetCompliant(43.dp, StudioLayoutMode.COMPACT_PORTRAIT, 800))
        assertTrue(Stage3DViewportMath.isTouchTargetCompliant(32.dp, StudioLayoutMode.COMPACT_LANDSCAPE, 360))
        assertFalse(Stage3DViewportMath.isTouchTargetCompliant(31.dp, StudioLayoutMode.COMPACT_LANDSCAPE, 360))
        assertFalse(Stage3DViewportMath.isTouchTargetCompliant(24.dp, StudioLayoutMode.COMPACT_PORTRAIT, 800))
    }

    @Test
    fun `single tap requires one pointer small travel and short duration`() {
        assertTrue(Stage3DViewportMath.isSingleTap(1, 4f, 100L, 2f))
        assertFalse(Stage3DViewportMath.isSingleTap(2, 0f, 100L, 2f))
        assertFalse(Stage3DViewportMath.isSingleTap(1, 40f, 100L, 2f))
        assertFalse(Stage3DViewportMath.isSingleTap(1, 0f, 300L, 2f))
        assertFalse(Stage3DViewportMath.isSingleTap(1, Float.NaN, 100L, 2f))
    }

    @Test
    fun `span and zoom ratio are degenerate safe`() {
        assertEquals(5f, Stage3DViewportMath.span(Offset(0f, 0f), Offset(3f, 4f)), 0.001f)
        assertEquals(2f, Stage3DViewportMath.zoomRatio(10f, 20f), 0.001f)
        assertEquals(1f, Stage3DViewportMath.zoomRatio(0f, 20f), 0.001f)
        assertEquals(1f, Stage3DViewportMath.zoomRatio(10f, 0f), 0.001f)
        assertEquals(0.05f, Stage3DViewportMath.zoomRatio(1000f, 1f), 0.001f)
        assertEquals(20f, Stage3DViewportMath.zoomRatio(1f, 1000f), 0.001f)
    }

    @Test
    fun `centroid averages pressed pointers`() {
        assertEquals(
            Offset(5f, 10f),
            Stage3DViewportMath.centroid(listOf(Offset(0f, 0f), Offset(10f, 20f))),
        )
        assertEquals(Offset.Zero, Stage3DViewportMath.centroid(emptyList()))
    }

    @Test
    fun `gizmo axes project with yaw and pitch`() {
        val front = Stage3DViewportMath.projectAxis(Offset3D.X, yawDeg = 0f, pitchDeg = 0f)
        assertEquals(1f, front.x, 0.001f)
        assertEquals(0f, front.y, 0.001f)

        val up = Stage3DViewportMath.projectAxis(Offset3D.Y, yawDeg = 0f, pitchDeg = 0f)
        assertEquals(0f, up.x, 0.001f)
        assertEquals(-1f, up.y, 0.001f)

        val depth = Stage3DViewportMath.projectAxis(Offset3D.Z, yawDeg = 0f, pitchDeg = 0f)
        assertEquals(0f, depth.x, 0.001f)
        assertEquals(0f, depth.y, 0.001f)

        val quarterTurn = Stage3DViewportMath.projectAxis(Offset3D.Z, yawDeg = 90f, pitchDeg = 0f)
        assertEquals(1f, quarterTurn.x, 0.001f)
        assertEquals(0f, quarterTurn.y, 0.001f)
    }
}
