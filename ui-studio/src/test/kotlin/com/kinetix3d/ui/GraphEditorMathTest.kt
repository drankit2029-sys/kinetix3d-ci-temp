package com.kinetix3d.ui

import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GraphEditorMathTest {
    private val eps = 1e-3f

    // ---------------- value & velocity evaluation ----------------

    @Test
    fun linearValueAndVelocity() {
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.Linear),
                    Keyframe(1_000_000L, 1f, Easing.Linear),
                ),
            )
        assertEquals(0.5f, GraphEditorMath.sampleValueCurve(curve, 500_000L), eps)
        assertEquals(1.0f, GraphEditorMath.sampleVelocityCurve(curve, 500_000L), 1e-2f)
        // one-sided at boundaries
        assertEquals(1.0f, GraphEditorMath.sampleVelocityCurve(curve, 0L), 1e-2f)
        assertEquals(1.0f, GraphEditorMath.sampleVelocityCurve(curve, 1_000_000L), 1e-2f)
    }

    @Test
    fun holdValueAndZeroVelocity() {
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.Hold),
                    Keyframe(1_000_000L, 1f, Easing.Hold),
                ),
            )
        assertEquals(0f, GraphEditorMath.sampleValueCurve(curve, 500_000L), eps)
        // exact 0f on Easing.Hold
        assertEquals(0f, GraphEditorMath.sampleVelocityCurve(curve, 500_000L), 0f)
        assertEquals(0f, GraphEditorMath.sampleVelocityCurve(curve, 100_000L), 0f)
    }

    @Test
    fun cubicBezierValueAndVelocity() {
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)),
                    Keyframe(1_000_000L, 1f, Easing.Linear),
                ),
            )
        val vMid = GraphEditorMath.sampleValueCurve(curve, 500_000L)
        assertTrue(vMid in 0.3f..0.7f, "mid=$vMid")
        val vel = GraphEditorMath.sampleVelocityCurve(curve, 500_000L)
        assertTrue(vel.isFinite())
        // value endpoints land on keyframes
        assertEquals(0f, GraphEditorMath.sampleValueCurve(curve, 0L), eps)
        assertEquals(1f, GraphEditorMath.sampleValueCurve(curve, 1_000_000L), eps)
    }

    @Test
    fun springValueAndVelocity() {
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.Spring(stiffness = 170f, damping = 26f)),
                    Keyframe(1_000_000L, 1f, Easing.Linear),
                ),
            )
        // endpoint lands on target keyframe value
        assertEquals(1f, GraphEditorMath.sampleValueCurve(curve, 1_000_000L), eps)
        val vel = GraphEditorMath.sampleVelocityCurve(curve, 500_000L)
        assertTrue(vel.isFinite())
        // spring settles toward target -> velocity ~ small but finite
        assertTrue(abs(vel) < 100f)
    }

    @Test
    fun finiteDifferenceVelocityCentralAndOneSided() {
        // existing retained API
        assertEquals(2.0f, GraphEditorMath.finiteDifferenceVelocity(listOf(0f, 1f, 4f), listOf(0f, 1f, 2f), 1), eps)
        assertEquals(1.0f, GraphEditorMath.finiteDifferenceVelocity(listOf(0f, 1f, 4f), listOf(0f, 1f, 2f), 0), eps)
        assertEquals(3.0f, GraphEditorMath.finiteDifferenceVelocity(listOf(0f, 1f, 4f), listOf(0f, 1f, 2f), 2), eps)
    }

    // ---------------- >= 28.dp Bezier handle hit-testing ----------------

    @Test
    fun bezierHandleHitRadiusIs28Dp() {
        assertEquals(28f, GraphEditorMath.HANDLE_HIT_RADIUS_DP, eps)
        assertEquals(28f, GraphEditorMath.bezierHandleHitRadiusPx(density = 1f), eps)
        assertEquals(56f, GraphEditorMath.bezierHandleHitRadiusPx(density = 2f), eps)
    }

    @Test
    fun bezierHandleHitTesting() {
        // inside / on boundary -> hit
        assertTrue(GraphEditorMath.hitTestBezierHandle(0f, 0f, 27f, 0f, hitRadiusPx = 28f))
        assertTrue(GraphEditorMath.hitTestBezierHandle(0f, 0f, 28f, 0f, hitRadiusPx = 28f))
        assertTrue(GraphEditorMath.hitTestBezierHandleDp(0f, 0f, 28f, 0f, hitRadiusDp = 28f))
        // outside -> miss
        assertFalse(GraphEditorMath.hitTestBezierHandle(0f, 0f, 28.5f, 0f, hitRadiusPx = 28f))
        assertFalse(GraphEditorMath.hitTestBezierHandleDp(0f, 0f, 29f, 0f, hitRadiusDp = 28f))
        // diagonal
        assertTrue(GraphEditorMath.hitTestBezierHandleDp(0f, 0f, 18f, 18f, hitRadiusDp = 28f))
        assertFalse(GraphEditorMath.hitTestBezierHandleDp(0f, 0f, 25f, 25f, hitRadiusDp = 28f))
    }

    @Test
    fun snapToPresetTargets() {
        assertEquals(listOf(0f, 0.5f, 1f), GraphEditorMath.SNAP_VALUES)
        assertEquals(0f, GraphEditorMath.snapToPreset(0.02f), eps)
        assertEquals(0.5f, GraphEditorMath.snapToPreset(0.48f), eps)
        assertEquals(1f, GraphEditorMath.snapToPreset(0.99f), eps)
        assertEquals(0.3f, GraphEditorMath.snapToPreset(0.3f), eps)
        assertTrue(GraphEditorMath.isNearSnapTarget(0.51f))
        assertFalse(GraphEditorMath.isNearSnapTarget(0.3f))
    }

    // ---------------- Spring XY pad + dampingRatio <-> damping ----------------

    @Test
    fun springStiffnessXMaps50to1200() {
        assertEquals(50f, GraphEditorMath.SPRING_STIFFNESS_MIN, eps)
        assertEquals(1200f, GraphEditorMath.SPRING_STIFFNESS_MAX, eps)
        assertEquals(50f, GraphEditorMath.springStiffnessFromX(0f), eps)
        assertEquals(1200f, GraphEditorMath.springStiffnessFromX(1f), eps)
        assertEquals(625f, GraphEditorMath.springStiffnessFromX(0.5f), eps)
        // clamp
        assertEquals(50f, GraphEditorMath.springStiffnessFromX(-1f), eps)
        assertEquals(1200f, GraphEditorMath.springStiffnessFromX(2f), eps)
    }

    @Test
    fun springDampingRatioYMaps0_1to1_5() {
        assertEquals(0.1f, GraphEditorMath.SPRING_DAMPING_RATIO_MIN, eps)
        assertEquals(1.5f, GraphEditorMath.SPRING_DAMPING_RATIO_MAX, eps)
        assertEquals(0.1f, GraphEditorMath.springDampingRatioFromY(0f), eps)
        assertEquals(1.5f, GraphEditorMath.springDampingRatioFromY(1f), eps)
        assertEquals(0.8f, GraphEditorMath.springDampingRatioFromY(0.5f), eps)
    }

    @Test
    fun dampingRatioDampingMappingRoundTrip() {
        // damping c = 2 * zeta * sqrt(stiffness)
        assertEquals(20f, GraphEditorMath.dampingRatioToDamping(1.0f, 100f), eps)
        assertEquals(10f, GraphEditorMath.dampingRatioToDamping(0.5f, 100f), eps)
        // inverse
        assertEquals(1.0f, GraphEditorMath.dampingToDampingRatio(20f, 100f), eps)
        assertEquals(0.5f, GraphEditorMath.dampingToDampingRatio(10f, 100f), eps)
        // round trip
        val k = 250f
        val zeta = 0.7f
        val c = GraphEditorMath.dampingRatioToDamping(zeta, k)
        assertEquals(zeta, GraphEditorMath.dampingToDampingRatio(c, k), 1e-3f)
    }

    @Test
    fun springConfigFromXYAndSettleSeconds() {
        val cfg = GraphEditorMath.springConfigFromXY(0.5f, 0.5f)
        assertEquals(625f, cfg.stiffness, eps)
        assertTrue(cfg.damping > 0f)
        val easing = GraphEditorMath.easingSpringFromXY(0.5f, 0.5f)
        assertEquals(cfg.stiffness, easing.stiffness, eps)
        assertEquals(cfg.damping, easing.damping, eps)
        val settle = GraphEditorMath.settleSeconds(cfg)
        assertTrue(settle in 0.05f..8f)
    }
}
