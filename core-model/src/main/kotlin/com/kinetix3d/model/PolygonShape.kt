package com.kinetix3d.model

import kotlinx.serialization.Serializable

@Serializable
enum class PolygonBooleanOp {
    NONE,
    UNION,
    SUBTRACT,
    INTERSECT,
    XOR,
}

/** One 2D Bezier vertex in composition-normalized space ([0,1] roughly). */
@Serializable
data class PolygonVertex(
    val x: Float,
    val y: Float,
    /** Incoming handle offset from vertex (for cubic Bezier). */
    val inX: Float = 0f,
    val inY: Float = 0f,
    /** Outgoing handle offset from vertex (for cubic Bezier). */
    val outX: Float = 0f,
    val outY: Float = 0f,
    val cornerRadius: Float = 0f,
)

@Serializable
data class PolygonShape(
    val polygonId: String,
    val name: String = "Polygon",
    val vertices: List<PolygonVertex> = emptyList(),
    val closed: Boolean = true,
    val feather: Float = 0f,
    val opacity: Float = 1f,
    val booleanOp: PolygonBooleanOp = PolygonBooleanOp.NONE,
    /** Optional reference to another polygon for boolean operations. */
    val booleanOtherPolygonId: String? = null,
)

object ParametricPolygons {
    fun regularPolygon(
        polygonId: String,
        sides: Int = 6,
        centerX: Float = 0.5f,
        centerY: Float = 0.5f,
        radius: Float = 0.25f,
    ): PolygonShape {
        val n = sides.coerceIn(3, 64)
        val verts =
            (0 until n).map { i ->
                val a = (Math.PI * 2.0 * i / n - Math.PI / 2.0)
                PolygonVertex(
                    x = centerX + (radius * kotlin.math.cos(a)).toFloat(),
                    y = centerY + (radius * kotlin.math.sin(a)).toFloat(),
                )
            }
        return PolygonShape(polygonId = polygonId, name = "Polygon $n", vertices = verts)
    }

    fun star(
        polygonId: String,
        points: Int = 5,
        centerX: Float = 0.5f,
        centerY: Float = 0.5f,
        outerRadius: Float = 0.28f,
        innerRadius: Float = 0.12f,
    ): PolygonShape {
        val n = points.coerceIn(3, 32)
        val verts = ArrayList<PolygonVertex>(n * 2)
        for (i in 0 until n) {
            val ao = (Math.PI * 2.0 * i / n - Math.PI / 2.0)
            val ai = ao + Math.PI / n
            verts +=
                PolygonVertex(
                    x = centerX + (outerRadius * kotlin.math.cos(ao)).toFloat(),
                    y = centerY + (outerRadius * kotlin.math.sin(ao)).toFloat(),
                )
            verts +=
                PolygonVertex(
                    x = centerX + (innerRadius * kotlin.math.cos(ai)).toFloat(),
                    y = centerY + (innerRadius * kotlin.math.sin(ai)).toFloat(),
                )
        }
        return PolygonShape(polygonId = polygonId, name = "Star $n", vertices = verts)
    }

    fun roundedRect(
        polygonId: String,
        left: Float = 0.2f,
        top: Float = 0.2f,
        right: Float = 0.8f,
        bottom: Float = 0.8f,
        cornerRadius: Float = 0.05f,
    ): PolygonShape {
        val r = cornerRadius.coerceAtLeast(0f)
        // Simple axis-aligned rounded rect as 8 vertices (corner points) with radius metadata.
        val verts =
            listOf(
                PolygonVertex(left + r, top, cornerRadius = r),
                PolygonVertex(right - r, top, cornerRadius = r),
                PolygonVertex(right, top + r, cornerRadius = r),
                PolygonVertex(right, bottom - r, cornerRadius = r),
                PolygonVertex(right - r, bottom, cornerRadius = r),
                PolygonVertex(left + r, bottom, cornerRadius = r),
                PolygonVertex(left, bottom - r, cornerRadius = r),
                PolygonVertex(left, top + r, cornerRadius = r),
            )
        return PolygonShape(polygonId = polygonId, name = "Rounded Rect", vertices = verts)
    }

    fun ellipse(
        polygonId: String,
        centerX: Float = 0.5f,
        centerY: Float = 0.5f,
        radiusX: Float = 0.3f,
        radiusY: Float = 0.2f,
        segments: Int = 32,
    ): PolygonShape {
        val n = segments.coerceIn(8, 128)
        val k = 0.5522847498f // cubic approx for circle
        val verts =
            (0 until n).map { i ->
                val a = (Math.PI * 2.0 * i / n)
                val ca = kotlin.math.cos(a).toFloat()
                val sa = kotlin.math.sin(a).toFloat()
                val tx = -sa
                val ty = ca
                val handle = (2.0 * Math.PI * radiusX.coerceAtLeast(radiusY) / n * k).toFloat() * 0.5f
                PolygonVertex(
                    x = centerX + radiusX * ca,
                    y = centerY + radiusY * sa,
                    inX = -tx * handle,
                    inY = -ty * handle,
                    outX = tx * handle,
                    outY = ty * handle,
                )
            }
        return PolygonShape(polygonId = polygonId, name = "Ellipse", vertices = verts)
    }
}
