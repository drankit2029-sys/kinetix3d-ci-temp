package com.kinetix3d.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** TASK-008C §0A.5: 10 Hz playback quantization with 1 ms paused/scrub precision. */
class TimelineTimecodeQuantizationTest {
    @Test
    fun playingQuantizesTo10Hz() {
        assertEquals(1_200_000L, quantizeTimecodeUs(1_234_567L, isPlaying = true))
        assertEquals(1_200_000L, quantizeTimecodeUs(1_299_999L, isPlaying = true))
        assertEquals(100_000L, quantizeTimecodeUs(199_999L, isPlaying = true))
    }

    @Test
    fun pausedPreserves1msPrecision() {
        assertEquals(1_234_000L, quantizeTimecodeUs(1_234_567L, isPlaying = false))
        assertEquals(1_234_000L, quantizeTimecodeUs(1_234_999L, isPlaying = false))
    }

    @Test
    fun negativeTimestampsClampToZero() {
        assertEquals(0L, quantizeTimecodeUs(-1L, isPlaying = true))
        assertEquals(0L, quantizeTimecodeUs(-1L, isPlaying = false))
        assertEquals(0L, quantizeTimecodeUs(-123_456L, isPlaying = false))
    }
}
