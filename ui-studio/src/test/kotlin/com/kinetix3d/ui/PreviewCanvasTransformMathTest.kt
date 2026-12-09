package com.kinetix3d.ui

import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewCanvasTransformMathTest {
    private fun approx(
        expected: Float,
        actual: Float,
    ) = assertTrue(abs(expected - actual) < 1e-4f, "expected $expected actual $actual")

    @Test
    fun normalizedPanDelta() {
        val result =
            PreviewCanvasTransformMath.applyGestureDelta(
                current = CanvasTransformState(),
                panDxPx = 100f,
                panDyPx = 50f,
                zoomFactor = 1f,
                rotationDeltaDeg = 0f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 500f,
            )
        approx(0.1f, result.state.posX)
        approx(0.1f, result.state.posY)
        assertEquals(AxisLock.NONE, result.axisLock)
    }

    @Test
    fun pinchScaleClampsToSafeRange() {
        val zoomedIn =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(scaleX = 8f, scaleY = 8f),
                0f,
                0f,
                4f,
                0f,
                1000f,
                1000f,
            )
        assertEquals(16.0f, zoomedIn.state.scaleX)
        assertEquals(16.0f, zoomedIn.state.scaleY)

        val zoomedOut =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(scaleX = 0.1f, scaleY = 0.1f),
                0f,
                0f,
                0.1f,
                0f,
                1000f,
                1000f,
            )
        assertEquals(0.05f, zoomedOut.state.scaleX)
        assertEquals(0.05f, zoomedOut.state.scaleY)
    }

    @Test
    fun rotationAccumulates() {
        val result =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(rotationZDeg = 10f),
                0f,
                0f,
                1f,
                15f,
                1000f,
                1000f,
            )
        assertEquals(25f, result.state.rotationZDeg)
    }

    @Test
    fun centerSnapLocksAxes() {
        val snapX =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(posX = 0.01f, posY = 0.5f),
                0f,
                0f,
                1f,
                0f,
                1000f,
                1000f,
            )
        assertEquals(0f, snapX.state.posX)
        assertEquals(AxisLock.LOCKED_Y, snapX.axisLock)

        val snapY =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(posX = 0.5f, posY = -0.01f),
                0f,
                0f,
                1f,
                0f,
                1000f,
                1000f,
            )
        assertEquals(0f, snapY.state.posY)
        assertEquals(AxisLock.LOCKED_X, snapY.axisLock)
    }

    @Test
    fun nanAndInvalidViewportGuards() {
        val nanPan =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(posX = Float.NaN, posY = Float.POSITIVE_INFINITY, scaleX = Float.NaN),
                Float.NaN,
                Float.NaN,
                Float.NaN,
                Float.NaN,
                1000f,
                1000f,
            )
        assertEquals(0f, nanPan.state.posX)
        assertEquals(0f, nanPan.state.posY)
        assertEquals(1f, nanPan.state.scaleX)

        val zeroViewport =
            PreviewCanvasTransformMath.applyGestureDelta(
                CanvasTransformState(posX = 0.2f, posY = 0.3f),
                100f,
                100f,
                2f,
                10f,
                0f,
                1000f,
            )
        assertEquals(0.2f, zeroViewport.state.posX)
        assertEquals(0.3f, zeroViewport.state.posY)
        assertEquals(AxisLock.NONE, zeroViewport.axisLock)
    }

    @Test
    fun overrideMapUsesExactKeysAndFromBlockRoundTrips() {
        val block =
            TransformBlock(
                position = Vec3(0.25f, -0.5f, 0f),
                scale = Vec3(2f, 3f, 1f),
            )
        val state = PreviewCanvasTransformMath.fromTransformBlock(block)
        approx(0.25f, state.posX)
        approx(-0.5f, state.posY)
        approx(2f, state.scaleX)
        approx(3f, state.scaleY)

        val map = PreviewCanvasTransformMath.toOverrideMap("clip-1", state)
        assertEquals(
            setOf(
                "transform.pos.x",
                "transform.pos.y",
                "transform.scale.x",
                "transform.scale.y",
                "transform.rotation.z",
            ),
            map.keys.map { it.propertyPath }.toSet(),
        )
        assertTrue(map.keys.all { it.targetId == "clip-1" })
        assertEquals(0.25f, map.getValue(OverrideKey("clip-1", "transform.pos.x")))
    }
}
