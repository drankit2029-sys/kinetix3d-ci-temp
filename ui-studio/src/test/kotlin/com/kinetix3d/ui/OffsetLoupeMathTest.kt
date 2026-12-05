package com.kinetix3d.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffsetLoupeMathTest {
    private val eps = 1e-2f

    @Test
    fun diameterIs110dpAndMargin8dp() {
        assertEquals(110f, OffsetLoupeMath.DIAMETER_DP, eps)
        assertEquals(55f, OffsetLoupeMath.RADIUS_DP, eps)
        assertEquals(8f, OffsetLoupeMath.MARGIN_DP, eps)
        assertEquals(72f, OffsetLoupeMath.ABOVE_DP, eps)
        val p = OffsetLoupeMath.computeLoupePlacement(Offset(300f, 300f), Size(1000f, 1000f), density = 2f)
        assertEquals(220f, p.diameterPx, eps) // 110dp * density 2
    }

    @Test
    fun placement72dpAboveFingerByDefault() {
        val density = 1f
        val touch = Offset(400f, 400f)
        val view = Size(1000f, 1000f)
        val p = OffsetLoupeMath.computeLoupePlacement(touch, view, density)
        val radiusPx = 55f * density
        // center is 72.dp above touch; top-left = center - radius
        assertEquals(touch.y - 72f * density - radiusPx, p.topPx, eps)
        assertEquals(touch.x - radiusPx, p.leftPx, eps)
        assertFalse(p.flippedBelow)
    }

    @Test
    fun topEdgeAutoFlips72dpBelow() {
        val density = 1f
        val touch = Offset(400f, 100f) // near top edge
        val view = Size(1000f, 1000f)
        // touch.y - 72 - 55 < margin(8) -> flip
        assertTrue(touch.y - 72f * density - 55f * density < 8f * density)
        val p = OffsetLoupeMath.computeLoupePlacement(touch, view, density)
        assertTrue(p.flippedBelow)
        // center is 72.dp below touch
        assertEquals(touch.y + 72f * density - 55f * density, p.topPx, eps)
    }

    @Test
    fun strictlyClampedInsideRenderViewRectPortrait() {
        assertClamped(Size(1080f, 2400f)) // phone portrait
    }

    @Test
    fun strictlyClampedInsideRenderViewRectLandscape() {
        assertClamped(Size(2400f, 1080f)) // phone landscape
    }

    @Test
    fun strictlyClampedInsideRenderViewRectFoldable() {
        assertClamped(Size(1812f, 2176f)) // unfolded foldable
    }

    @Test
    fun strictlyClampedInsideRenderViewRectTablet() {
        assertClamped(Size(2560f, 1600f)) // tablet
    }

    @Test
    fun clampsAtAllCorners() {
        val view = Size(500f, 500f)
        val margin = 8f
        for (touch in listOf(
            Offset(0f, 0f),
            Offset(500f, 0f),
            Offset(0f, 500f),
            Offset(500f, 500f),
            Offset(-50f, -50f),
            Offset(9999f, 9999f),
        )) {
            val p = OffsetLoupeMath.computeLoupePlacement(touch, view, density = 1f)
            assertTrue(p.leftPx >= margin - eps, "left ${p.leftPx}")
            assertTrue(p.topPx >= margin - eps, "top ${p.topPx}")
            assertTrue(p.leftPx + p.diameterPx <= view.width - margin + eps, "right ${p.leftPx + p.diameterPx}")
            assertTrue(p.topPx + p.diameterPx <= view.height - margin + eps, "bottom ${p.topPx + p.diameterPx}")
        }
    }

    private fun assertClamped(view: Size) {
        val margin = 8f
        // sweep touches across the rect incl. edges
        val xs = listOf(0f, view.width * 0.25f, view.width * 0.5f, view.width * 0.75f, view.width)
        val ys = listOf(0f, view.height * 0.25f, view.height * 0.5f, view.height * 0.75f, view.height)
        for (x in xs) {
            for (y in ys) {
                val p = OffsetLoupeMath.computeLoupePlacement(Offset(x, y), view, density = 1f)
                assertTrue(p.leftPx >= margin - eps, "left=${p.leftPx} view=$view")
                assertTrue(p.topPx >= margin - eps, "top=${p.topPx} view=$view")
                assertTrue(
                    p.leftPx + p.diameterPx <= view.width - margin + eps,
                    "right=${p.leftPx + p.diameterPx} view=$view",
                )
                assertTrue(
                    p.topPx + p.diameterPx <= view.height - margin + eps,
                    "bottom=${p.topPx + p.diameterPx} view=$view",
                )
            }
        }
    }

    @Test
    fun loupeUiStateIsNormalized() {
        val view = Size(200f, 100f)
        val touch = Offset(50f, 25f)
        val p = OffsetLoupeMath.computeLoupePlacement(touch, view, density = 1f)
        val s = OffsetLoupeMath.loupeUiState(active = true, touchPx = touch, renderViewSizePx = view, placement = p)
        assertTrue(s.active)
        assertEquals(0.25f, s.sampleNormX, eps)
        assertEquals(0.25f, s.sampleNormY, eps)
        assertTrue(s.displayNormX in 0f..1f)
        assertTrue(s.displayNormY in 0f..1f)
        assertTrue(s.radiusNormY in 0f..1f)
    }
}
