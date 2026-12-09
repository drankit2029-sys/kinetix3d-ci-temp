/*
 * Kinetix3D Studio — :ui-studio
 * TASK-008E §3 pure-JVM gesture math: exact xToUs/usToX argument order,
 * clamping, round-trip and the trailing-overscroll canvas width helper.
 */

package com.kinetix3d.ui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimelineGestureMathTest {
    @Test
    fun `xToUs takes width second and duration third`() {
        // 500 px across a 1000 px / 10 s timeline -> 5 s.
        assertEquals(5_000_000L, xToUs(500f, 1000f, 10_000_000L))
        // Swapping the arguments (the old P1-1 bug) must NOT give the same result.
        assertTrue(xToUs(500f, 10_000_000f, 1000L) != 5_000_000L)
    }

    @Test
    fun `xToUs clamps to the timeline`() {
        assertEquals(0L, xToUs(-50f, 1000f, 10_000_000L))
        assertEquals(10_000_000L, xToUs(1500f, 1000f, 10_000_000L))
        assertEquals(0L, xToUs(10f, 0f, 10_000_000L))
    }

    @Test
    fun `usToX round trips with xToUs`() {
        val width = 720f
        val duration = 24_000_000L
        for (us in listOf(0L, 1_000_000L, 12_345_678L, duration)) {
            val x = usToX(us, width, duration)
            assertTrue(
                abs(xToUs(x, width, duration) - us) <= 2_000L,
                "us=$us x=$x roundTrip=${xToUs(x, width, duration)}",
            )
        }
    }

    @Test
    fun `canvas width adds trailing overscroll of half viewport or 240dp`() {
        // Short/narrow viewport: the 240.dp floor wins.
        assertEquals(720f + 240f, computeTimelineCanvasWidthDp(720f, 200f), 0.0001f)
        // Wide viewport: half of the viewport wins.
        assertEquals(720f + 400f, computeTimelineCanvasWidthDp(720f, 800f), 0.0001f)
        // Empty viewport still gets a usable overscroll pad.
        assertEquals(720f + 240f, computeTimelineCanvasWidthDp(720f, 0f), 0.0001f)
        // Canvas is never narrower than the timeline itself.
        assertTrue(computeTimelineCanvasWidthDp(1440f, 100f) >= 1440f)
    }
}
