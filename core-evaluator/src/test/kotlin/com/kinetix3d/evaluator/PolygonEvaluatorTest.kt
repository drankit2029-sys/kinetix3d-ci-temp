package com.kinetix3d.evaluator

import com.kinetix3d.model.ParametricPolygons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolygonEvaluatorTest {
    @Test
    fun flattenProducesBoundedPoints() {
        val shape = ParametricPolygons.ellipse("e", segments = 32)
        val pts = PolygonEvaluator.flatten(shape, maxPoints = 256)
        assertTrue(pts.isNotEmpty())
        assertTrue(pts.size <= 256)
    }

    @Test
    fun arcLengthTableSamplesEndpoints() {
        val shape = ParametricPolygons.regularPolygon("p", sides = 4)
        val table = PolygonEvaluator.toArcLengthTable(PolygonEvaluator.flatten(shape))
        val a = PolygonEvaluator.sampleAtArcLength(table, 0f)
        val b = PolygonEvaluator.sampleAtArcLength(table, table.totalLength)
        assertTrue(table.totalLength > 0f)
        assertEquals(a.x, table.points.first().x)
        assertEquals(b.x, table.points.last().x)
    }
}
