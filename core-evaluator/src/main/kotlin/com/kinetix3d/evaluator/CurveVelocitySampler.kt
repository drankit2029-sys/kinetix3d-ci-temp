package com.kinetix3d.evaluator

import kotlin.math.hypot

object CurveVelocitySampler {
    /** Finite-difference velocity magnitude along an arc-length table. */
    fun sampleVelocity(
        table: ArcLengthTable,
        progress: Float,
    ): Float {
        val total = table.totalLength
        if (total <= 1e-6f || table.points.size < 2) return 0f
        val d = (progress.coerceIn(0f, 1f)) * total
        val eps = (total * 0.01f).coerceAtLeast(0.001f)
        val a = PolygonEvaluator.sampleAtArcLength(table, (d - eps).coerceIn(0f, total))
        val b = PolygonEvaluator.sampleAtArcLength(table, (d + eps).coerceIn(0f, total))
        val dt = ((d + eps).coerceIn(0f, total) - (d - eps).coerceIn(0f, total)).coerceAtLeast(1e-6f)
        return hypot(b.x - a.x, b.y - a.y) / dt
    }

    /** Convenience: velocity from shape vertices (flattened). */
    fun sampleVelocity(
        points: List<PolygonPoint>,
        progress: Float,
    ): Float = sampleVelocity(PolygonEvaluator.toArcLengthTable(points), progress)
}
