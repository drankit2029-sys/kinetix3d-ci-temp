package com.kinetix3d.evaluator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PolygonBooleanOpsTest {
    @Test
    fun simpleSquareIsSimple() {
        val pts =
            listOf(
                PolygonPoint(0f, 0f),
                PolygonPoint(1f, 0f),
                PolygonPoint(1f, 1f),
                PolygonPoint(0f, 1f),
            )
        assertTrue(PolygonBooleanOps.isSimplePolygon(pts))
    }

    @Test
    fun bowTieIsNotSimple() {
        val pts =
            listOf(
                PolygonPoint(0f, 0f),
                PolygonPoint(1f, 1f),
                PolygonPoint(1f, 0f),
                PolygonPoint(0f, 1f),
            )
        assertFalse(PolygonBooleanOps.isSimplePolygon(pts))
    }
}
