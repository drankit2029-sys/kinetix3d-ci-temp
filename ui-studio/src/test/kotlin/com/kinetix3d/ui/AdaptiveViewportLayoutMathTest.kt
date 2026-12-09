package com.kinetix3d.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveViewportLayoutMathTest {
    @Test
    fun `phone portrait balanced gives preview at least 45 percent height`() {
        val mode = classifyStudioLayout(360, 780)
        assertEquals(StudioLayoutMode.COMPACT_PORTRAIT, mode)
        val weights = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.BALANCED)
        assertTrue(weights.previewHeightWeight >= 0.45f)
        assertEquals(0.46f, weights.previewHeightWeight, 0.0001f)
        assertEquals(0.54f, weights.timelineHeightWeight, 0.0001f)
        assertEquals(1f, weights.previewHeightWeight + weights.timelineHeightWeight, 0.0001f)
        assertEquals(44, weights.topBarHeightDp)
    }

    @Test
    fun `phone portrait focus modes preserve deck invariant`() {
        val mode = classifyStudioLayout(360, 780)
        val preview = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.FOCUS_PREVIEW)
        assertEquals(0.56f, preview.previewHeightWeight, 0.0001f)
        assertEquals(0.44f, preview.timelineHeightWeight, 0.0001f)
        val timeline = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.FOCUS_TIMELINE)
        assertEquals(0.34f, timeline.previewHeightWeight, 0.0001f)
        assertEquals(0.66f, timeline.timelineHeightWeight, 0.0001f)
        val deck = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.FOCUS_DECK)
        assertEquals(0.28f, deck.previewHeightWeight, 0.0001f)
        assertEquals(0.72f, deck.timelineHeightWeight, 0.0001f)
        for (focus in StudioFocusMode.entries) {
            val w = AdaptiveViewportLayoutMath.weightsFor(mode, focus)
            assertEquals(1f, w.previewHeightWeight + w.timelineHeightWeight, 0.0001f)
            assertTrue(w.topBarHeightDp > 0)
        }
    }

    @Test
    fun `phone landscape balanced is full-width preview with 58 percent timeline`() {
        val mode = classifyStudioLayout(780, 360)
        assertEquals(StudioLayoutMode.COMPACT_LANDSCAPE, mode)
        val weights = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.BALANCED)
        assertEquals(1f, weights.previewWidthWeight, 0.0001f)
        assertEquals(0f, weights.sidePanelWidthWeight, 0.0001f)
        assertEquals(0.58f, weights.timelineHeightWeight, 0.0001f)
        assertEquals(0.42f, weights.previewHeightWeight, 0.0001f)
        assertEquals(1f, weights.previewHeightWeight + weights.timelineHeightWeight, 0.0001f)
        assertEquals(32, weights.topBarHeightDp)
    }

    @Test
    fun `phone landscape focus modes keep calibrated splits and full-width preview`() {
        val mode = StudioLayoutMode.COMPACT_LANDSCAPE
        val timeline = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.FOCUS_TIMELINE)
        assertEquals(0.72f, timeline.timelineHeightWeight, 0.0001f)
        assertEquals(0.28f, timeline.previewHeightWeight, 0.0001f)
        assertEquals(1f, timeline.previewWidthWeight, 0.0001f)
        assertEquals(0f, timeline.sidePanelWidthWeight, 0.0001f)
        val deck = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.FOCUS_DECK)
        assertEquals(0.72f, deck.timelineHeightWeight, 0.0001f)
        assertEquals(0.28f, deck.previewHeightWeight, 0.0001f)
        val preview = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.FOCUS_PREVIEW)
        assertEquals(0.36f, preview.timelineHeightWeight, 0.0001f)
        assertEquals(0.64f, preview.previewHeightWeight, 0.0001f)
        assertEquals(1f, preview.previewWidthWeight, 0.0001f)
        for (focus in StudioFocusMode.entries) {
            val w = AdaptiveViewportLayoutMath.weightsFor(mode, focus)
            assertEquals(1f, w.previewHeightWeight + w.timelineHeightWeight, 0.0001f)
            assertEquals(1f, w.previewWidthWeight, 0.0001f)
            assertEquals(0f, w.sidePanelWidthWeight, 0.0001f)
            assertEquals(32, w.topBarHeightDp)
        }
    }

    @Test
    fun `phone landscape track budget survives compact transport and 48dp ruler band`() {
        val mode = StudioLayoutMode.COMPACT_LANDSCAPE
        val compactTransportDp = 36f
        // TASK-008E §3.1: 32.dp visual ruler inside a 48.dp touch band.
        val compactRulerDp = 48f
        val weights = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.BALANCED)
        for (heightDp in listOf(360f, 384f)) {
            val navBarDp = 24f
            val usableH =
                (heightDp - navBarDp - weights.topBarHeightDp - 2f) * weights.timelineHeightWeight -
                    compactTransportDp - compactRulerDp
            assertTrue("usableH=$usableH height=$heightDp", usableH >= 84f)
        }
    }

    @Test
    fun `foldable unfolded weights sum to one`() {
        val mode = classifyStudioLayout(673, 841)
        assertEquals(StudioLayoutMode.MEDIUM_FOLDABLE, mode)
        val weights = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.BALANCED)
        assertTrue(weights.previewWidthWeight >= 0.50f)
        assertEquals(0.58f, weights.previewWidthWeight, 0.0001f)
        assertEquals(0.42f, weights.sidePanelWidthWeight, 0.0001f)
        assertEquals(0.58f, weights.previewHeightWeight, 0.0001f)
        assertEquals(0.42f, weights.timelineHeightWeight, 0.0001f)
        assertEquals(1f, weights.previewHeightWeight + weights.timelineHeightWeight, 0.0001f)
        assertEquals(44, weights.topBarHeightDp)
    }

    @Test
    fun `tablet and desktop are expanded with balanced vertical weights`() {
        for ((width, height) in listOf(1280 to 800, 1920 to 1080)) {
            val mode = classifyStudioLayout(width, height)
            assertEquals(StudioLayoutMode.EXPANDED_DESKTOP, mode)
            val weights = AdaptiveViewportLayoutMath.weightsFor(mode, StudioFocusMode.BALANCED)
            assertEquals(0.58f, weights.previewHeightWeight, 0.0001f)
            assertEquals(0.42f, weights.timelineHeightWeight, 0.0001f)
            assertEquals(1f, weights.previewHeightWeight + weights.timelineHeightWeight, 0.0001f)
            assertEquals(0.54f, weights.previewWidthWeight, 0.0001f)
            assertEquals(0.28f, weights.sidePanelWidthWeight, 0.0001f)
            assertTrue(weights.topBarHeightDp > 0)
            assertEquals(44, weights.topBarHeightDp)
        }
    }

    @Test
    fun `safe content rect handles asymmetric cutouts`() {
        val rect =
            AdaptiveViewportLayoutMath.computeSafeContentRect(
                screenWidth = 1080,
                screenHeight = 2400,
                insetLeft = 24,
                insetTop = 80,
                insetRight = 0,
                insetBottom = 120,
            )
        assertEquals(SafeContentRect(left = 24, top = 80, width = 1056, height = 2200), rect)
    }

    @Test
    fun `safe content rect handles zero insets`() {
        val rect =
            AdaptiveViewportLayoutMath.computeSafeContentRect(
                screenWidth = 780,
                screenHeight = 360,
                insetLeft = 0,
                insetTop = 0,
                insetRight = 0,
                insetBottom = 0,
            )
        assertEquals(SafeContentRect(left = 0, top = 0, width = 780, height = 360), rect)
    }

    @Test
    fun `safe content rect clamps negative and extreme insets`() {
        val negative =
            AdaptiveViewportLayoutMath.computeSafeContentRect(
                screenWidth = 360,
                screenHeight = 780,
                insetLeft = -10,
                insetTop = -5,
                insetRight = -20,
                insetBottom = -1,
            )
        assertEquals(SafeContentRect(left = 0, top = 0, width = 360, height = 780), negative)

        val extreme =
            AdaptiveViewportLayoutMath.computeSafeContentRect(
                screenWidth = 100,
                screenHeight = 200,
                insetLeft = 500,
                insetTop = 900,
                insetRight = 500,
                insetBottom = 900,
            )
        assertEquals(0, extreme.width)
        assertEquals(0, extreme.height)
        assertTrue(extreme.left in 0..100)
        assertTrue(extreme.top in 0..200)

        val overflow =
            AdaptiveViewportLayoutMath.computeSafeContentRect(
                screenWidth = Int.MAX_VALUE,
                screenHeight = Int.MAX_VALUE,
                insetLeft = Int.MAX_VALUE,
                insetTop = Int.MAX_VALUE,
                insetRight = Int.MAX_VALUE,
                insetBottom = Int.MAX_VALUE,
            )
        assertEquals(0, overflow.width)
        assertEquals(0, overflow.height)

        val negativeScreen =
            AdaptiveViewportLayoutMath.computeSafeContentRect(
                screenWidth = -5,
                screenHeight = -5,
                insetLeft = 10,
                insetTop = 10,
                insetRight = 10,
                insetBottom = 10,
            )
        assertEquals(0, negativeScreen.width)
        assertEquals(0, negativeScreen.height)
    }
}
