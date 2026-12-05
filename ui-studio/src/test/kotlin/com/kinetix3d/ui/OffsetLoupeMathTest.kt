package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertTrue

class OffsetLoupeMathTest {
    @Test
    fun placementStaysInsideContainer() {
        val p =
            OffsetLoupeMath.computeLoupePlacement(
                anchorXPx = 10f,
                anchorYPx = 10f,
                containerWidthPx = 300f,
                containerHeightPx = 400f,
                loupeDiameterPx = 120f,
                marginPx = 8f,
                aboveOffsetPx = 72f,
            )
        assertTrue(p.leftPx >= 0f)
        assertTrue(p.topPx >= 0f)
        assertTrue(p.leftPx + p.diameterPx <= 300f)
        assertTrue(p.topPx + p.diameterPx <= 400f)
    }

    @Test
    fun flipsBelowWhenNoRoomAbove() {
        val p =
            OffsetLoupeMath.computeLoupePlacement(
                anchorXPx = 150f,
                anchorYPx = 20f,
                containerWidthPx = 300f,
                containerHeightPx = 400f,
                loupeDiameterPx = 120f,
                marginPx = 8f,
                aboveOffsetPx = 72f,
            )
        assertTrue(p.flippedBelow)
    }
}
