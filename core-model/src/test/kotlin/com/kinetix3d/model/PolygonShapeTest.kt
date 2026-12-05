package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolygonShapeTest {
    @Test
    fun regularPolygonHasExpectedVertexCount() {
        val poly = ParametricPolygons.regularPolygon("p1", sides = 6)
        assertEquals(6, poly.vertices.size)
        assertTrue(poly.closed)
    }

    @Test
    fun starHasDoublePoints() {
        val poly = ParametricPolygons.star("s1", points = 5)
        assertEquals(10, poly.vertices.size)
    }

    @Test
    fun roundedRectAndEllipseBuild() {
        val r = ParametricPolygons.roundedRect("r1")
        val e = ParametricPolygons.ellipse("e1", segments = 24)
        assertEquals(8, r.vertices.size)
        assertEquals(24, e.vertices.size)
    }
}
