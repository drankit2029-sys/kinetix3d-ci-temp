package com.kinetix3d.ui

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

object OmniTrackpadMath {
    /** 2-finger vernier gear: scales deltas by [factor] (default 0.1x) without anchor jump. */
    fun vernierDelta(
        delta: Float,
        twoFinger: Boolean,
        factor: Float = 0.1f,
    ): Float = if (twoFinger) delta * factor else delta

    /** Returns locked angle (radians) when within [lockDegrees] of an axis, else raw angle. */
    fun magneticAxisLockRadians(
        dx: Float,
        dy: Float,
        lockDegrees: Float = 8f,
        engageDistancePx: Float = 12f,
        breakOutDistancePx: Float = 28f,
        wasLocked: Boolean = false,
    ): Pair<Float, Boolean> {
        val dist = kotlin.math.hypot(dx, dy)
        val threshold = if (wasLocked) breakOutDistancePx else engageDistancePx
        if (dist < threshold) return atan2(dy, dx) to false
        val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val axes = listOf(-180f, -90f, 0f, 90f, 180f)
        val nearest = axes.minByOrNull { abs(angleDeg - it) } ?: 0f
        val diff = abs(angleDeg - nearest)
        return if (diff <= lockDegrees) {
            Math.toRadians(nearest.toDouble()).toFloat() to true
        } else {
            Math.toRadians(angleDeg.toDouble()).toFloat() to false
        }
    }

    fun rotateBy(
        x: Float,
        y: Float,
        radians: Float,
    ): Pair<Float, Float> {
        val c = cos(radians)
        val s = sin(radians)
        return (x * c - y * s) to (x * s + y * c)
    }
}
