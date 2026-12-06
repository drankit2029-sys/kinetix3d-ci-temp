package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewerSplitOverlayMathTest {
    private val eps = 1e-4f

    // ---------------- drag-to-fraction clamping ----------------

    @Test
    fun dragToFractionBasic() {
        assertEquals(0.5f, computeSplitFraction(500f, 1000f), eps)
        assertEquals(0.25f, computeSplitFraction(250f, 1000f), eps)
        assertEquals(0.75f, computeSplitFraction(750f, 1000f), eps)
    }

    @Test
    fun dragToFractionClamps005to095() {
        assertEquals(SPLIT_FRACTION_MIN, computeSplitFraction(0f, 1000f), eps)
        assertEquals(SPLIT_FRACTION_MIN, computeSplitFraction(-500f, 1000f), eps)
        assertEquals(SPLIT_FRACTION_MIN, computeSplitFraction(10f, 1000f), eps) // 0.01 -> clamp
        assertEquals(0.05f, computeSplitFraction(50f, 1000f), eps)
        assertEquals(SPLIT_FRACTION_MAX, computeSplitFraction(1000f, 1000f), eps)
        assertEquals(SPLIT_FRACTION_MAX, computeSplitFraction(5000f, 1000f), eps)
        assertEquals(SPLIT_FRACTION_MAX, computeSplitFraction(990f, 1000f), eps) // 0.99 -> clamp
        assertEquals(0.95f, computeSplitFraction(950f, 1000f), eps)
    }

    @Test
    fun dragToFractionAtBoundaries() {
        assertEquals(SPLIT_FRACTION_MIN, computeSplitFraction(50f, 1000f), eps)
        assertEquals(SPLIT_FRACTION_MAX, computeSplitFraction(950f, 1000f), eps)
        assertTrue(computeSplitFraction(50.0001f, 1000f) >= SPLIT_FRACTION_MIN)
        assertTrue(computeSplitFraction(949.9999f, 1000f) <= SPLIT_FRACTION_MAX)
    }

    // ---------------- zero-width safety ----------------

    @Test
    fun zeroWidthSafe() {
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(100f, 0f), eps)
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(0f, 0f), eps)
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(-100f, 0f), eps)
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(100f, -50f), eps) // negative width
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(100f, Float.NaN), eps)
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(100f, Float.POSITIVE_INFINITY), eps)
    }

    @Test
    fun nonFiniteDragSafe() {
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(Float.NaN, 1000f), eps)
        assertEquals(SPLIT_FRACTION_DEFAULT, computeSplitFraction(Float.POSITIVE_INFINITY, 1000f), eps)
        // clampSplitFraction
        assertEquals(SPLIT_FRACTION_DEFAULT, clampSplitFraction(Float.NaN), eps)
        assertEquals(SPLIT_FRACTION_MIN, clampSplitFraction(0f), eps)
        assertEquals(SPLIT_FRACTION_MAX, clampSplitFraction(1f), eps)
    }

    // ---------------- >= 44.dp handle hit-testing ----------------

    @Test
    fun handleHitTestingAtLeast44Dp() {
        assertEquals(44f, SPLIT_HANDLE_HIT_SIZE_DP)
        assertEquals(44f, SPLIT_HANDLE_SIZE.value) // Compose Dp value
        // inside
        assertTrue(isSplitHandleHit(100f, 100f, 100f, 100f, density = 1f))
        assertTrue(isSplitHandleHit(115f, 100f, 100f, 100f, density = 1f))
        // boundary at 22.dp radius (44.dp diameter) inclusive
        assertTrue(isSplitHandleHit(122f, 100f, 100f, 100f, density = 1f))
        // hit radius never below 44.dp even if caller asks smaller
        assertTrue(isSplitHandleHit(121f, 100f, 100f, 100f, density = 1f, handleHitDp = 1f))
        // outside
        assertFalse(isSplitHandleHit(200f, 100f, 100f, 100f, density = 1f))
        assertFalse(isSplitHandleHit(100f, 200f, 100f, 100f, density = 1f))
        // density scaling
        assertTrue(isSplitHandleHit(180f, 100f, 100f, 100f, density = 2f)) // 44dp*2=88px diameter
        assertFalse(isSplitHandleHit(300f, 100f, 100f, 100f, density = 2f))
    }

    @Test
    fun handleHitTestingNonSquareCenter() {
        // Non-square center: hit must use handleCenterYPx for the Y term (not handleCenterXPx).
        // Center (100, 500); a touch on the X-center but far in Y must MISS;
        // a touch on the Y-center but far in X must MISS; near both hits.
        assertFalse(isSplitHandleHit(100f, 500f + 500f, 100f, 500f, density = 1f))
        assertFalse(isSplitHandleHit(100f + 500f, 500f, 100f, 500f, density = 1f))
        // Y term uses handleCenterYPx (500), not handleCenterXPx (100):
        // touch at X=100,Y=500+21 hits; X=100,Y=100+21 with center Y=500 misses.
        assertTrue(isSplitHandleHit(100f, 500f + 21f, 100f, 500f, density = 1f))
        assertFalse(isSplitHandleHit(100f, 100f + 21f, 100f, 500f, density = 1f))
        // asymmetric center rectangle (centerX != centerY) still hits at its own center
        assertTrue(isSplitHandleHit(80f, 640f, 80f, 640f, density = 1f))
        assertFalse(isSplitHandleHit(80f, 80f, 80f, 640f, density = 1f))
    }

    @Test
    fun handleHitDensitySafe() {
        assertTrue(isSplitHandleHit(100f, 100f, 100f, 100f, density = 0f))
        assertTrue(isSplitHandleHit(100f, 100f, 100f, 100f, density = -1f))
        assertTrue(isSplitHandleHit(100f, 100f, 100f, 100f, density = Float.NaN))
    }

    // ---------------- contract constants ----------------

    @Test
    fun splitContractConstants() {
        assertEquals(0.05f, SPLIT_FRACTION_MIN)
        assertEquals(0.95f, SPLIT_FRACTION_MAX)
        assertEquals(0.5f, SPLIT_FRACTION_DEFAULT)
        assertEquals(2f, SPLIT_LINE_WIDTH.value)
        assertEquals(44f, SPLIT_HANDLE_SIZE.value)
    }
}
