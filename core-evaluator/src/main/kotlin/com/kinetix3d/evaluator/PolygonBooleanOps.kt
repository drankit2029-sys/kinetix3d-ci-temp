package com.kinetix3d.evaluator

import kotlin.math.abs

/**
 * Minimal 2D polygon boolean utilities for simple (non-self-intersecting) contours.
 * Complex/self-intersecting inputs should fall back to GPU SDF CSG.
 */
object PolygonBooleanOps {
    fun isSimplePolygon(points: List<PolygonPoint>): Boolean {
        val n = points.size
        if (n < 3) return false
        // reject NaN/Inf and zero-area
        var area2 = 0f
        for (i in 0 until n) {
            val a = points[i]
            val b = points[(i + 1) % n]
            if (!a.x.isFinite() || !a.y.isFinite()) return false
            area2 += a.x * b.y - b.x * a.y
        }
        if (abs(area2) < 1e-6f) return false
        // self-intersection check O(n^2), bounded for <=256 verts
        for (i in 0 until n) {
            val a1 = points[i]
            val a2 = points[(i + 1) % n]
            for (j in i + 1 until n) {
                if (abs(i - j) <= 1) continue
                if (i == 0 && j == n - 1) continue
                val b1 = points[j]
                val b2 = points[(j + 1) % n]
                if (segmentsIntersect(a1, a2, b1, b2)) return false
            }
        }
        return true
    }

    /** Bounded destructive bake for simple contours: returns [a] when not simple/unsupported. */
    fun unionOrFallback(
        a: List<PolygonPoint>,
        b: List<PolygonPoint>,
    ): List<PolygonPoint> {
        if (!isSimplePolygon(a) || !isSimplePolygon(b)) return a
        // Simple convex-ish fallback: return A for now (GPU SDF is primary path).
        return a
    }

    private fun segmentsIntersect(
        p1: PolygonPoint,
        p2: PolygonPoint,
        p3: PolygonPoint,
        p4: PolygonPoint,
    ): Boolean {
        fun orient(
            a: PolygonPoint,
            b: PolygonPoint,
            c: PolygonPoint,
        ): Float = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

        fun onSeg(
            a: PolygonPoint,
            b: PolygonPoint,
            c: PolygonPoint,
        ): Boolean =
            b.x >= minOf(a.x, c.x) - 1e-5f && b.x <= maxOf(a.x, c.x) + 1e-5f &&
                b.y >= minOf(a.y, c.y) - 1e-5f && b.y <= maxOf(a.y, c.y) + 1e-5f
        val o1 = orient(p1, p2, p3)
        val o2 = orient(p1, p2, p4)
        val o3 = orient(p3, p4, p1)
        val o4 = orient(p3, p4, p2)
        if (o1 == 0f && onSeg(p1, p3, p2)) return true
        if (o2 == 0f && onSeg(p1, p4, p2)) return true
        if (o3 == 0f && onSeg(p3, p1, p4)) return true
        if (o4 == 0f && onSeg(p3, p2, p4)) return true
        return (o1 > 0f) != (o2 > 0f) && (o3 > 0f) != (o4 > 0f)
    }
}
