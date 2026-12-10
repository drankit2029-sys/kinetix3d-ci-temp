package com.kinetix3d.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WaveformSliceMathTest {
    private val peaks = FloatArray(100) { it.toFloat() }

    @Test
    fun `slices middle range`() {
        val sliced = WaveformSliceMath.slicePeaks(peaks, 10_000_000L, 2_000_000L, 5_000_000L)
        assertEquals(20f, sliced.first())
        assertEquals(49f, sliced.last())
        assertEquals(30, sliced.size)
    }

    @Test
    fun `full range returns source`() {
        val sliced = WaveformSliceMath.slicePeaks(peaks, 10_000_000L, 0L, 10_000_000L)
        assertTrue(sliced.contentEquals(peaks))
    }

    @Test
    fun `empty peaks stay empty`() {
        assertEquals(0, WaveformSliceMath.slicePeaks(FloatArray(0), 10L, 0L, 5L).size)
    }

    @Test
    fun `degenerate inputs return full peaks`() {
        assertTrue(WaveformSliceMath.slicePeaks(peaks, 0L, 1L, 2L).contentEquals(peaks))
        assertTrue(WaveformSliceMath.slicePeaks(peaks, 10_000_000L, 5L, 5L).contentEquals(peaks))
    }

    @Test
    fun `out of range clamps`() {
        val sliced = WaveformSliceMath.slicePeaks(peaks, 10_000_000L, 9_000_000L, 50_000_000L)
        assertEquals(90f, sliced.first())
        assertEquals(99f, sliced.last())
    }
}
