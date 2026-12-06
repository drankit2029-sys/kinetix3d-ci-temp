package com.kinetix3d.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioWindowLayoutTest {
    @Test
    fun `classifies phone portrait`() {
        assertEquals(StudioLayoutMode.COMPACT_PORTRAIT, classifyStudioLayout(360, 800))
        assertEquals(StudioLayoutMode.COMPACT_PORTRAIT, classifyStudioLayout(412, 915))
    }

    @Test
    fun `split screen portrait stays compact portrait but uses compact chrome`() {
        val mode = classifyStudioLayout(360, 400)
        assertEquals(StudioLayoutMode.COMPACT_PORTRAIT, mode)
        assertTrue(useCompactTimelineChrome(mode, 400))
        val metrics = studioLayoutMetrics(mode, 400)
        assertTrue(metrics.compactChrome)
        assertEquals(32f, metrics.minTouchTarget.value, 0.01f)
    }

    @Test
    fun `classifies phone landscape`() {
        assertEquals(StudioLayoutMode.COMPACT_LANDSCAPE, classifyStudioLayout(800, 360))
    }

    @Test
    fun `classifies unfolded foldable`() {
        assertEquals(StudioLayoutMode.MEDIUM_FOLDABLE, classifyStudioLayout(673, 841))
    }

    @Test
    fun `classifies tablet desktop`() {
        assertEquals(StudioLayoutMode.EXPANDED_DESKTOP, classifyStudioLayout(1280, 800))
    }

    @Test
    fun `compact landscape track budget fits two tracks`() {
        val metrics = studioLayoutMetrics(StudioLayoutMode.COMPACT_LANDSCAPE, 360)
        // 48% of 360dp = ~173dp total timeline area; 36dp unified bar + 28dp ruler = 64dp chrome
        // leaves >= 109dp, which fits >= 2 * 40dp tracks.
        val timelineHeightDp = 360 * 0.48f
        val tracksViewport = timelineHeightDp - 36f - metrics.timelineRulerHeight.value
        assertTrue("tracks viewport should fit >=2 tracks", tracksViewport >= metrics.timelineTrackHeight.value * 2f)
    }

    @Test
    fun `touch targets meet minimums`() {
        val landscape = studioLayoutMetrics(StudioLayoutMode.COMPACT_LANDSCAPE, 360)
        val portrait = studioLayoutMetrics(StudioLayoutMode.COMPACT_PORTRAIT, 800)
        val foldable = studioLayoutMetrics(StudioLayoutMode.MEDIUM_FOLDABLE, 841)
        val desktop = studioLayoutMetrics(StudioLayoutMode.EXPANDED_DESKTOP, 800)

        assertEquals(32f, landscape.minTouchTarget.value, 0.01f)
        assertEquals(44f, portrait.minTouchTarget.value, 0.01f)
        assertEquals(44f, foldable.minTouchTarget.value, 0.01f)
        assertEquals(44f, desktop.minTouchTarget.value, 0.01f)
        assertTrue(landscape.compactChrome)
        assertFalse(portrait.compactChrome)
    }

    @Test
    fun `useCompactTimelineChrome covers compact portrait split screen`() {
        assertTrue(useCompactTimelineChrome(StudioLayoutMode.COMPACT_LANDSCAPE, 360))
        assertTrue(useCompactTimelineChrome(StudioLayoutMode.COMPACT_PORTRAIT, 400))
        assertFalse(useCompactTimelineChrome(StudioLayoutMode.COMPACT_PORTRAIT, 800))
        assertFalse(useCompactTimelineChrome(StudioLayoutMode.MEDIUM_FOLDABLE, 841))
        assertFalse(useCompactTimelineChrome(StudioLayoutMode.EXPANDED_DESKTOP, 800))
    }

    @Test
    fun `focus modes are available`() {
        assertEquals(4, StudioFocusMode.entries.size)
        assertEquals(StudioFocusMode.BALANCED, StudioFocusMode.valueOf("BALANCED"))
        assertEquals(StudioFocusMode.FOCUS_TIMELINE, StudioFocusMode.valueOf("FOCUS_TIMELINE"))
        assertEquals(StudioFocusMode.FOCUS_PREVIEW, StudioFocusMode.valueOf("FOCUS_PREVIEW"))
        assertEquals(StudioFocusMode.FOCUS_DECK, StudioFocusMode.valueOf("FOCUS_DECK"))
    }
}
