package com.kinetix3d.ui

import com.kinetix3d.evaluator.AnalyticalSpringSolver
import com.kinetix3d.evaluator.KeyframeEvaluator
import com.kinetix3d.evaluator.SpringConfig
import com.kinetix3d.model.Easing
import com.kinetix3d.model.KeyframeCurve
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Self-contained graph-editor math. Velocity is sampled **locally** in
 * `:ui-studio` with a central finite difference; value uses the existing
 * [KeyframeEvaluator.evaluateFloat]. **Zero compile dependency on `4A`**
 * (`4C` deduplicates onto `CurveVelocitySampler`).
 */
object GraphEditorMath {
    /** Bezier-handle hit radius (>= 28.dp). */
    const val HANDLE_HIT_RADIUS_DP = 28f

    /** Keyframe snap targets. */
    const val SNAP_MIN = 0f
    const val SNAP_MID = 0.5f
    const val SNAP_MAX = 1f
    val SNAP_VALUES = listOf(SNAP_MIN, SNAP_MID, SNAP_MAX)

    /** Spring XY pad ranges. */
    const val SPRING_STIFFNESS_MIN = 50f
    const val SPRING_STIFFNESS_MAX = 1200f
    const val SPRING_DAMPING_RATIO_MIN = 0.1f
    const val SPRING_DAMPING_RATIO_MAX = 1.5f

    /** Handle X clamp: `x1, x2 in [0f, 1f]`. */
    const val HANDLE_X_MIN = 0f
    const val HANDLE_X_MAX = 1f

    // ------------------------------------------------------------------
    // Value & velocity sampling
    // ------------------------------------------------------------------

    /** `sampleValueCurve(...)` via existing [KeyframeEvaluator.evaluateFloat]. */
    fun sampleValueCurve(
        curve: KeyframeCurve<Float>,
        timeUs: Long,
    ): Float = KeyframeEvaluator.evaluateFloat(curve, timeUs)

    /**
     * `sampleVelocityCurve(...)`: central finite difference
     * `(v(t + dt) - v(t - dt)) / (2 * dtSeconds)`, **one-sided at boundaries**,
     * exact `0f` on [Easing.Hold].
     */
    fun sampleVelocityCurve(
        curve: KeyframeCurve<Float>,
        timeUs: Long,
        dtSeconds: Float = 1f / 240f,
    ): Float {
        val keys = curve.keyframes
        if (keys.size < 2) return 0f
        if (activeSegmentEasing(curve, timeUs) == Easing.Hold) return 0f

        val dt = dtSeconds.coerceAtLeast(1e-6f)
        val dtUs = (dt * 1_000_000f).toLong().coerceAtLeast(1L)
        val startUs = curve.startTimeUs
        val endUs = curve.endTimeUs

        fun v(t: Long): Float = KeyframeEvaluator.evaluateFloat(curve, t)

        return when {
            timeUs <= startUs -> (v(timeUs + dtUs) - v(timeUs)) / dt

            // one-sided forward
            timeUs >= endUs -> (v(timeUs) - v(timeUs - dtUs)) / dt

            // one-sided backward
            else -> (v(timeUs + dtUs) - v(timeUs - dtUs)) / (2f * dt) // central
        }
    }

    /** Easing shaping the segment containing [timeUs], if any. */
    fun activeSegmentEasing(
        curve: KeyframeCurve<Float>,
        timeUs: Long,
    ): Easing? {
        val keys = curve.keyframes
        if (keys.size < 2) return null
        if (timeUs <= keys.first().timeUs) return curve.segmentEasing(0)
        if (timeUs >= keys.last().timeUs) return curve.segmentEasing(keys.size - 2)
        for (i in 0 until keys.size - 1) {
            if (timeUs >= keys[i].timeUs && timeUs < keys[i + 1].timeUs) return curve.segmentEasing(i)
        }
        return null
    }

    /**
     * Retained skeleton API: finite-difference velocity from sampled values.
     * Central difference `(v(t+dt)-v(t-dt))/(2dt)`, one-sided at boundaries.
     */
    fun finiteDifferenceVelocity(
        values: List<Float>,
        timesSec: List<Float>,
        index: Int,
    ): Float {
        if (values.size < 2 || index !in values.indices) return 0f
        val i0 = (index - 1).coerceAtLeast(0)
        val i1 = (index + 1).coerceAtMost(values.lastIndex)
        val dt = (timesSec.getOrElse(i1) { 0f } - timesSec.getOrElse(i0) { 0f })
        if (abs(dt) < 1e-6f) return 0f
        return (values[i1] - values[i0]) / dt
    }

    // ------------------------------------------------------------------
    // Bezier handle hit-testing (>= 28.dp)
    // ------------------------------------------------------------------

    /** Pixel hit radius for a [hitRadiusDp]-dp handle at [density]. */
    fun bezierHandleHitRadiusPx(
        density: Float,
        hitRadiusDp: Float = HANDLE_HIT_RADIUS_DP,
    ): Float = hitRadiusDp * (if (density.isFinite() && density > 0f) density else 1f)

    /** Hit-test a Bezier handle; `hitRadiusPx` defaults to >= 28.dp at density 1. */
    fun hitTestBezierHandle(
        touchXPx: Float,
        touchYPx: Float,
        handleXPx: Float,
        handleYPx: Float,
        hitRadiusPx: Float = HANDLE_HIT_RADIUS_DP,
    ): Boolean = hypot((touchXPx - handleXPx).toDouble(), (touchYPx - handleYPx).toDouble()).toFloat() <= hitRadiusPx

    /** Hit-test in dp. */
    fun hitTestBezierHandleDp(
        touchXDp: Float,
        touchYDp: Float,
        handleXDp: Float,
        handleYDp: Float,
        hitRadiusDp: Float = HANDLE_HIT_RADIUS_DP,
    ): Boolean = hypot((touchXDp - handleXDp).toDouble(), (touchYDp - handleYDp).toDouble()).toFloat() <= hitRadiusDp

    // ------------------------------------------------------------------
    // Snapping
    // ------------------------------------------------------------------

    /** Snap to nearest of [targets] within [threshold], else return [value]. */
    fun snapToPreset(
        value: Float,
        targets: List<Float> = SNAP_VALUES,
        threshold: Float = 0.05f,
    ): Float {
        var best = value
        var bestDist = threshold
        for (t in targets) {
            val d = abs(value - t)
            if (d <= bestDist) {
                bestDist = d
                best = t
            }
        }
        return best
    }

    /** Whether [value] is within snapping distance of a preset. */
    fun isNearSnapTarget(
        value: Float,
        targets: List<Float> = SNAP_VALUES,
        threshold: Float = 0.05f,
    ): Boolean = targets.any { abs(value - it) <= threshold }

    // ------------------------------------------------------------------
    // Spring XY pad + dampingRatio <-> damping
    // ------------------------------------------------------------------

    fun clamp(
        value: Float,
        min: Float,
        max: Float,
    ): Float = value.coerceIn(min, max)

    /** X -> stiffness 50..1200. */
    fun springStiffnessFromX(xNormalized: Float): Float =
        lerp(SPRING_STIFFNESS_MIN, SPRING_STIFFNESS_MAX, clamp01(xNormalized))

    /** Y -> dampingRatio zeta 0.1..1.5. */
    fun springDampingRatioFromY(yNormalized: Float): Float =
        lerp(SPRING_DAMPING_RATIO_MIN, SPRING_DAMPING_RATIO_MAX, clamp01(yNormalized))

    /** damping c = 2 * zeta * sqrt(stiffness) (mass = 1). */
    fun dampingRatioToDamping(
        dampingRatio: Float,
        stiffness: Float,
    ): Float =
        2f * dampingRatio.coerceIn(SPRING_DAMPING_RATIO_MIN, SPRING_DAMPING_RATIO_MAX) *
            sqrt(stiffness.coerceAtLeast(0f))

    /** inverse of [dampingRatioToDamping]: zeta = damping / (2 * sqrt(stiffness)). */
    fun dampingToDampingRatio(
        damping: Float,
        stiffness: Float,
    ): Float {
        val omega = sqrt(stiffness.coerceAtLeast(1e-4f))
        if (omega <= 0f) return SPRING_DAMPING_RATIO_MIN
        return (damping / (2f * omega)).coerceIn(SPRING_DAMPING_RATIO_MIN, SPRING_DAMPING_RATIO_MAX)
    }

    /** Spring XY pad -> [SpringConfig]. X -> stiffness 50..1200, Y -> zeta 0.1..1.5. */
    fun springConfigFromXY(
        xNormalized: Float,
        yNormalized: Float,
    ): SpringConfig {
        val stiffness = springStiffnessFromX(xNormalized)
        val zeta = springDampingRatioFromY(yNormalized)
        return SpringConfig(stiffness = stiffness, damping = dampingRatioToDamping(zeta, stiffness))
    }

    /** Spring XY pad -> [Easing.Spring]. */
    fun easingSpringFromXY(
        xNormalized: Float,
        yNormalized: Float,
    ): Easing.Spring {
        val cfg = springConfigFromXY(xNormalized, yNormalized)
        return Easing.Spring(stiffness = cfg.stiffness, damping = cfg.damping)
    }

    /** `settleSeconds` readout for a spring config. */
    fun settleSeconds(config: SpringConfig): Float = AnalyticalSpringSolver.settleSeconds(config)

    /** Closed-form decay sample via [AnalyticalSpringSolver.solve]. */
    fun springSample(
        config: SpringConfig,
        fromValue: Float,
        toValue: Float,
        initialVelocity: Float,
        timeSeconds: Float,
    ): Float = AnalyticalSpringSolver.solve(config, fromValue, toValue, initialVelocity, timeSeconds)

    private fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)

    private fun lerp(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t
}
