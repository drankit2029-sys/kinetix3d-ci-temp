package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class GraphEditorMathTest {
    @Test
    fun finiteDifferenceVelocityUsesNeighbors() {
        val v = GraphEditorMath.finiteDifferenceVelocity(listOf(0f, 1f, 4f), listOf(0f, 1f, 2f), 1)
        assertEquals(2.0f, v)
    }
}
