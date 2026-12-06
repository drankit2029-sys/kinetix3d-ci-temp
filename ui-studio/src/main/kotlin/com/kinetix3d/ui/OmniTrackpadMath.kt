package com.kinetix3d.ui

import com.kinetix3d.model.OverrideKey
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/** Which magnetic axis, if any, the in-flight drag is snapped to. */
enum class AxisLock { NONE, LOCKED_X, LOCKED_Y }

/**
 * Pure math backing [OmniPlanarPad] / [OmniTrackpadDeck].
 *
 * Everything here is side-effect-free so it can be exhaustively unit tested on
 * the JVM; the Compose layer owns pointer plumbing and haptics.
 */
object OmniTrackpadMath {
    /** 2-finger fine-precision gear scales deltas by this factor (0.1x Vernier). */
    const val VERNIER_FACTOR = 0.1f

    /** Cumulative travel (dp) per Vernier detent on [com.kinetix3d.ui.VernierDrumRoller]. */
    const val DETENT_DP = 4f

    /** Magnetic axis lock: ±8° of X/Y once travel reaches 12.dp. */
    const val AXIS_LOCK_DEGREES = 8f
    const val AXIS_LOCK_ENGAGE_DP = 12f

    /** Magnetic axis lock breaks out when perpendicular excursion exceeds 28.dp. */
    const val AXIS_LOCK_BREAKOUT_DP = 28f

    /** 1-finger drag sensitivity floor: `1.0f / canvasZoom.coerceAtLeast(0.1f)`. */
    const val MIN_CANVAS_ZOOM = 0.1f

    /** Cyan axis guide color when locked (#22D3EE). */
    const val AXIS_GUIDE_COLOR_HEX = 0xFF22D3EEL

    private const val TRAVEL_EPSILON_PX = 1e-3f
    private const val ANGLE_EPSILON_DEG = 1e-3f

    /** Property paths for the 2-arg [OverrideKey] contract. */
    const val CLIP_TRANSFORM_POS_X = "transform.pos.x"
    const val CLIP_TRANSFORM_POS_Y = "transform.pos.y"
    const val VEC2_Y_SUFFIX = ".y"

    // ---------------------------------------------------------------------
    // Vernier 0.1x fine gear (zero anchor jump on 1 <-> 2 finger transitions)
    // ---------------------------------------------------------------------

    /** Base sensitivity: `1.0f / canvasZoom.coerceAtLeast(0.1f)`. */
    fun baseSensitivity(canvasZoom: Float): Float = 1.0f / canvasZoom.coerceAtLeast(MIN_CANVAS_ZOOM)

    /** Effective sensitivity including the 0.1x two-finger Vernier gear. */
    fun sensitivity(
        canvasZoom: Float,
        twoFinger: Boolean,
        factor: Float = VERNIER_FACTOR,
    ): Float = baseSensitivity(canvasZoom) * (if (twoFinger) factor else 1f)

    /** Scales [delta] by the Vernier factor when [twoFinger] is engaged. */
    fun vernierDelta(
        delta: Float,
        twoFinger: Boolean,
        factor: Float = VERNIER_FACTOR,
    ): Float = if (twoFinger) delta * factor else delta

    /**
     * 1↔2 finger transition re-anchoring.
     *
     * Returns the delta to emit for this event. On any pointer-count transition
     * the delta is `(0, 0)` **and** the caller must re-anchor to [currentX] /
     * [currentY]; the gear factor flips between `1.0` and `0.1`. This is what
     * guarantees **zero anchor jump** when adding or releasing a 2nd finger.
     */
    fun vernierTransitionDelta(
        previousCount: Int,
        currentCount: Int,
        previousAnchorX: Float,
        previousAnchorY: Float,
        currentX: Float,
        currentY: Float,
        canvasZoom: Float,
        factor: Float = VERNIER_FACTOR,
    ): VernierDelta {
        val countChanged = previousCount != currentCount
        val twoFinger = currentCount >= 2
        if (countChanged || previousCount <= 0) {
            // Re-anchor on transition; emit nothing this event.
            return VernierDelta(dx = 0f, dy = 0f, twoFinger = twoFinger, countChanged = countChanged, reanchor = true)
        }
        val s = sensitivity(canvasZoom, twoFinger, factor)
        return VernierDelta(
            dx = (currentX - previousAnchorX) * s,
            dy = (currentY - previousAnchorY) * s,
            twoFinger = twoFinger,
            countChanged = false,
            reanchor = false,
        )
    }

    /** Result of one pointer event under the Vernier gear. */
    data class VernierDelta(
        val dx: Float,
        val dy: Float,
        val twoFinger: Boolean,
        val countChanged: Boolean,
        val reanchor: Boolean,
    )

    /**
     * Stateful convenience wrapper around [vernierTransitionDelta] that tracks
     * the anchor and pointer count across a gesture. Not thread-safe; intended
     * for a single gesture stream on the UI thread.
     */
    class VernierGearTracker(
        val factor: Float = VERNIER_FACTOR,
    ) {
        private var anchorX = Float.NaN
        private var anchorY = Float.NaN
        private var lastCount = 0

        /** Whether the 0.1x two-finger fine gear is currently engaged. */
        var twoFinger: Boolean = false
            private set

        /**
         * Feed one pointer event. [count] = number of active pointers, ([centroidX],
         * [centroidY]) = current centroid (or single-pointer position).
         */
        fun onPointers(
            count: Int,
            centroidX: Float,
            centroidY: Float,
            canvasZoom: Float,
        ): VernierDelta {
            if (count <= 0) {
                val changed = lastCount != 0
                reset()
                return VernierDelta(0f, 0f, twoFinger = false, countChanged = changed, reanchor = true)
            }
            val transition = count != lastCount
            val firstEvent = anchorX.isNaN() || anchorY.isNaN()
            val result =
                if (transition || firstEvent) {
                    VernierDelta(0f, 0f, count >= 2, transition, reanchor = true)
                } else {
                    val s = sensitivity(canvasZoom, count >= 2, factor)
                    VernierDelta(
                        dx = (centroidX - anchorX) * s,
                        dy = (centroidY - anchorY) * s,
                        twoFinger = count >= 2,
                        countChanged = false,
                        reanchor = false,
                    )
                }
            anchorX = centroidX
            anchorY = centroidY
            twoFinger = count >= 2
            lastCount = count
            return result
        }

        fun reset() {
            anchorX = Float.NaN
            anchorY = Float.NaN
            lastCount = 0
            twoFinger = false
        }
    }

    // ---------------------------------------------------------------------
    // 4.dp Vernier detent accumulator
    // ---------------------------------------------------------------------

    /** Accumulates travel (dp) and emits whole [detentDp] detents, retaining remainder. */
    class VernierDetentAccumulator(
        val detentDp: Float = DETENT_DP,
    ) {
        private var remainderDp = 0f

        /** Total retained sub-detent remainder (dp). */
        val remainder: Float get() = remainderDp

        /**
         * Add [travelDp] of motion. Returns the signed number of detents crossed
         * since the last call (positive = forward, negative = backward).
         */
        fun addTravel(travelDp: Float): Int {
            if (detentDp <= 0f || travelDp.isNaN()) return 0
            remainderDp += travelDp
            val detents = (remainderDp / detentDp).toInt() // truncate toward zero
            remainderDp -= detents * detentDp
            return detents
        }

        fun reset() {
            remainderDp = 0f
        }
    }

    /** `floor`-based count of complete [detentDp] detents in [travelDp]. */
    fun detentCount(
        travelDp: Float,
        detentDp: Float = DETENT_DP,
    ): Int = if (detentDp <= 0f) 0 else floor(abs(travelDp) / detentDp).toInt()

    /** Haptic intensity for a detent: `(speedDpPerSec / 600f).coerceIn(0.25f, 1.0f)`. */
    fun detentIntensity(speedDpPerSec: Float): Float = (speedDpPerSec / 600f).coerceIn(0.25f, 1.0f)

    // ---------------------------------------------------------------------
    // ±8° magnetic axis lock
    // ---------------------------------------------------------------------

    /**
     * Resolve magnetic axis lock from accumulated drag displacement (pointer
     * down -> now), in px.
     *
     * Engages [AxisLock.LOCKED_X] / [AxisLock.LOCKED_Y] once travel reaches
     * [engageDistancePx] within ±[lockDegrees] of an axis. Once locked, breaks
     * out to [AxisLock.NONE] when perpendicular excursion exceeds
     * [breakOutDistancePx].
     */
    fun magneticAxisLock(
        accumulatedDxPx: Float,
        accumulatedDyPx: Float,
        engageDistancePx: Float = AXIS_LOCK_ENGAGE_DP,
        breakOutDistancePx: Float = AXIS_LOCK_BREAKOUT_DP,
        lockDegrees: Float = AXIS_LOCK_DEGREES,
        wasLocked: AxisLock = AxisLock.NONE,
    ): AxisLock {
        val travel = hypot(accumulatedDxPx.toDouble(), accumulatedDyPx.toDouble()).toFloat()

        // Perpendicular excursion breakout when already locked.
        if (wasLocked != AxisLock.NONE) {
            val perpendicular =
                when (wasLocked) {
                    AxisLock.LOCKED_X -> abs(accumulatedDyPx)
                    AxisLock.LOCKED_Y -> abs(accumulatedDxPx)
                    AxisLock.NONE -> 0f
                }
            if (perpendicular > breakOutDistancePx) return AxisLock.NONE
            // Stay locked unless we can re-resolve to the other axis cleanly.
            val resolved = resolveAxis(accumulatedDxPx, accumulatedDyPx, lockDegrees)
            return resolved ?: wasLocked
        }

        // Not locked: need enough travel AND within ±lockDegrees of an axis.
        // Small epsilon so "exactly at 12.dp / ±8°" reliably engages.
        if (travel < engageDistancePx - TRAVEL_EPSILON_PX) return AxisLock.NONE
        return resolveAxis(accumulatedDxPx, accumulatedDyPx, lockDegrees) ?: AxisLock.NONE
    }

    /** Which axis, if any, [dx]/[dy] points along within ±[lockDegrees]. */
    fun resolveAxis(
        dx: Float,
        dy: Float,
        lockDegrees: Float = AXIS_LOCK_DEGREES,
    ): AxisLock? {
        if (dx == 0f && dy == 0f) return null
        val angleDeg =
            Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        // Normalize to (-180, 180].
        val normalized = normalizeAngleDegrees(angleDeg)
        val absAngle = abs(normalized)
        val distToX = minOf(absAngle, 180f - absAngle) // 0/±180 -> X
        val distToY = abs(absAngle - 90f)
        return when {
            distToX <= lockDegrees + ANGLE_EPSILON_DEG && distToX <= distToY -> AxisLock.LOCKED_X
            distToY <= lockDegrees + ANGLE_EPSILON_DEG -> AxisLock.LOCKED_Y
            else -> null
        }
    }

    /** Normalize angle in degrees to (-180, 180]. */
    fun normalizeAngleDegrees(angleDeg: Float): Float {
        var a = angleDeg % 360f
        if (a <= -180f) a += 360f
        if (a > 180f) a -= 360f
        return a
    }

    /** Rotate a 2D vector by [radians]. */
    fun rotateBy(
        x: Float,
        y: Float,
        radians: Float,
    ): Pair<Float, Float> {
        val c = cos(radians)
        val s = sin(radians)
        return (x * c - y * s) to (x * s + y * c)
    }

    // ---------------------------------------------------------------------
    // 2-arg OverrideKey contract (NEVER 3 arguments)
    // ---------------------------------------------------------------------

    /** Vec2 Y-axis property path: `"$paramKey.y"`. */
    fun vec2YPropertyPath(paramKey: String): String = paramKey + VEC2_Y_SUFFIX

    /** Clip transform overrides: `transform.pos.x` / `transform.pos.y`. */
    fun clipTransformOverrides(
        clipId: String,
        posX: Float,
        posY: Float,
    ): Map<OverrideKey, Float> =
        mapOf(
            OverrideKey(clipId, CLIP_TRANSFORM_POS_X) to posX,
            OverrideKey(clipId, CLIP_TRANSFORM_POS_Y) to posY,
        )

    /** Single scalar node param override: `OverrideKey(nodeId, paramKey)`. */
    fun scalarOverride(
        targetId: String,
        propertyPath: String,
        value: Float,
    ): Map<OverrideKey, Float> = mapOf(OverrideKey(targetId, propertyPath) to value)

    /**
     * Vec2 node param overrides: `OverrideKey(nodeId, paramKey)` for X and
     * `OverrideKey(nodeId, "$paramKey.y")` for Y (matching `DagRenderExecutor.paramY`).
     */
    fun vec2Overrides(
        targetId: String,
        paramKey: String,
        x: Float,
        y: Float,
    ): Map<OverrideKey, Float> =
        mapOf(
            OverrideKey(targetId, paramKey) to x,
            OverrideKey(targetId, vec2YPropertyPath(paramKey)) to y,
        )

    /** 2-arg [OverrideKey] construction guard. */
    fun overrideKey(
        targetId: String,
        propertyPath: String,
    ): OverrideKey = OverrideKey(targetId, propertyPath)
}
