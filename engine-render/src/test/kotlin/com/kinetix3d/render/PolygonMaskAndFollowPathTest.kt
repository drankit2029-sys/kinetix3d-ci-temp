package com.kinetix3d.render

import com.kinetix3d.evaluator.FollowPathEvaluator
import com.kinetix3d.evaluator.PolygonEvaluator
import com.kinetix3d.evaluator.PolygonPoint
import com.kinetix3d.model.ParametricPolygons
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolygonMaskAndFollowPathTest {
    @Test
    fun followPathYConversion() {
        val table =
            PolygonEvaluator.toArcLengthTable(
                listOf(PolygonPoint(0f, 0f), PolygonPoint(1f, 0f), PolygonPoint(1f, 1f)),
            )
        val fp = FollowPathEvaluator.evaluate(table, 1f, orientToPath = false)
        // GL Y-up endpoint (1,1) -> Compose posY = 0.5 - 1 = -0.5, posX = 1 - 0.5 = 0.5
        assertEquals(-0.5f, 0.5f - fp.y, 1e-4f)
        assertTrue(abs((fp.x - 0.5f) - 0.5f) < 1e-4f)
        val m = ClipTransformMath.buildUvMatrix(ResolvedClipTransform(posX = fp.x - 0.5f, posY = 0.5f - fp.y))
        assertEquals(9, m.size)
    }

    @Test
    fun polygonRoundTripWithYFlipAndHandles() {
        val pts =
            listOf(
                ViewportPoint2D(100f, 50f, inX = 10f, inY = 5f, outX = 20f, outY = -5f),
                ViewportPoint2D(300f, 250f),
            )
        val shape =
            PolygonMaskMath.toNormalizedPolygon(
                "p1",
                pts,
                100f,
                50f,
                400f,
                400f,
                closed = true,
                feather = 0.02f,
            )
        assertEquals(0f, shape.vertices[0].x, 1e-4f)
        assertEquals(1f, shape.vertices[0].y, 1e-4f)
        assertEquals(-5f / 400f, shape.vertices[0].inY, 1e-5f)
        val back = PolygonMaskMath.toViewportPoints(shape, 100f, 50f, 400f, 400f)
        assertEquals(100f, back[0].x, 1e-3f)
        assertEquals(50f, back[0].y, 1e-3f)
        assertEquals(300f, back[1].x, 1e-3f)
        assertEquals(250f, back[1].y, 1e-3f)
        assertEquals(5f, back[0].inY, 1e-3f)
    }

    @Test
    fun featherOverridePropagatesToSegments() {
        val shape = ParametricPolygons.ellipse("e1").copy(feather = 0.08f)
        val kernel = PolygonSdfKernel()
        val (_, feathersHigh) = kernel.flatten(shape, shape.feather)
        val (_, feathersLow) = kernel.flatten(shape, 0.01f)
        val maxHigh = feathersHigh.maxOf { it[0] }
        val maxLow = feathersLow.maxOf { it[0] }
        assertTrue(maxLow < maxHigh, "low $maxLow high $maxHigh")
    }

    @Test
    fun initialSeedingPreservesEllipseVertices() {
        val shape = ParametricPolygons.ellipse("seed")
        val pts = PolygonMaskMath.toViewportPoints(shape, 0f, 0f, 800f, 600f)
        assertEquals(shape.vertices.size, pts.size)
        assertTrue(shape.closed)
        val back = PolygonMaskMath.toNormalizedPolygon(shape.polygonId, pts, 0f, 0f, 800f, 600f, closed = shape.closed)
        assertEquals(shape.vertices.size, back.vertices.size)
        assertEquals(shape.vertices[3].x, back.vertices[3].x, 1e-4f)
        assertEquals(shape.vertices[3].y, back.vertices[3].y, 1e-4f)
    }
}
