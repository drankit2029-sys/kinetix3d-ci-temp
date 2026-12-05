package com.kinetix3d.ui

import kotlin.math.abs

object GraphEditorMath {
    /** Finite-difference velocity from sampled values (self-contained per 4B spec). */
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

    fun clamp(
        value: Float,
        min: Float,
        max: Float,
    ): Float = value.coerceIn(min, max)
}
