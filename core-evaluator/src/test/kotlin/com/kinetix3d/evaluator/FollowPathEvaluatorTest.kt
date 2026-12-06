package com.kinetix3d.evaluator

import com.kinetix3d.model.ParametricPolygons
import kotlin.test.Test
import kotlin.test.assertTrue

class FollowPathEvaluatorTest {
    @Test
    fun evaluateReturnsPointOnPath() {
        val shape = ParametricPolygons.regularPolygon("p", sides = 4, radius = 0.2f)
        val table = PolygonEvaluator.toArcLengthTable(PolygonEvaluator.flatten(shape))
        val t = FollowPathEvaluator.evaluate(table, progress = 0.5f, orientToPath = true)
        assertTrue(t.x.isFinite() && t.y.isFinite())
        assertTrue(t.rotationDegrees.isFinite())
    }

    @Test
    fun packArcLengthLutHasExpectedSize() {
        val shape = ParametricPolygons.regularPolygon("p", sides = 6)
        val table = PolygonEvaluator.toArcLengthTable(PolygonEvaluator.flatten(shape))
        val lut = FollowPathEvaluator.packArcLengthLut(table, samples = 512)
        assertEqualsSize(512 * 4, lut.size)
    }

    private fun assertEqualsSize(
        expected: Int,
        actual: Int,
    ) {
        kotlin.test.assertEquals(expected, actual)
    }
}
