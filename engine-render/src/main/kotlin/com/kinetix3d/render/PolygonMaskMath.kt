package com.kinetix3d.render

import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.PolygonVertex

data class ViewportPoint2D(
    val x: Float,
    val y: Float,
    val inX: Float = 0f,
    val inY: Float = 0f,
    val outX: Float = 0f,
    val outY: Float = 0f,
)

object PolygonMaskMath {
    fun toNormalizedPolygon(
        polygonId: String,
        points: List<ViewportPoint2D>,
        rectLeft: Float,
        rectTop: Float,
        rectWidth: Float,
        rectHeight: Float,
        closed: Boolean = true,
        feather: Float = 0f,
    ): PolygonShape {
        val safeW = if (rectWidth.isFinite() && rectWidth > 0f) rectWidth else 1f
        val safeH = if (rectHeight.isFinite() && rectHeight > 0f) rectHeight else 1f
        val verts =
            points.map { p ->
                PolygonVertex(
                    x = (p.x - rectLeft) / safeW,
                    y = 1f - (p.y - rectTop) / safeH,
                    inX = p.inX / safeW,
                    inY = -p.inY / safeH,
                    outX = p.outX / safeW,
                    outY = -p.outY / safeH,
                )
            }
        return PolygonShape(
            polygonId = polygonId,
            vertices = verts,
            closed = closed,
            feather = feather.coerceAtLeast(0f),
        )
    }

    fun toViewportPoints(
        shape: PolygonShape,
        rectLeft: Float,
        rectTop: Float,
        rectWidth: Float,
        rectHeight: Float,
    ): List<ViewportPoint2D> {
        val safeW = if (rectWidth.isFinite() && rectWidth > 0f) rectWidth else 1f
        val safeH = if (rectHeight.isFinite() && rectHeight > 0f) rectHeight else 1f
        return shape.vertices.map { v ->
            ViewportPoint2D(
                x = rectLeft + v.x * safeW,
                y = rectTop + (1f - v.y) * safeH,
                inX = v.inX * safeW,
                inY = -v.inY * safeH,
                outX = v.outX * safeW,
                outY = -v.outY * safeH,
            )
        }
    }
}
