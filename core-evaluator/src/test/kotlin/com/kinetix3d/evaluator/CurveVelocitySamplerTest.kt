package com.kinetix3d.evaluator

import com.kinetix3d.model.ParametricPolygons
import kotlin.test.Test
import kotlin.test.assertTrue

class CurveVelocitySamplerTest {
    @Test
    fun velocityIsFinite() {
        val shape = ParametricPolygons.ellipse("e", segments = 32)
        val table = PolygonEvaluator.toArcLengthTable(PolygonEvaluator.flatten(shape))
        val v = CurveVelocitySampler.sampleVelocity(table, 0.25f)
        assertTrue(v.isFinite())
        assertTrue(v >= 0f)
    }
}
