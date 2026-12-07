/*
 * Kinetix3D Studio — :ui-studio
 * Pure-JVM tests for Phase 7A/7B timeline beat-snap math (no Compose runtime).
 */

package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BeatSnapMathTest {
    @Test
    fun `empty beats and non-positive tolerance return pts unchanged`() {
        assertEquals(500_000L, BeatSnapMath.snapToNearestBeat(500_000L, emptyList()))
        assertEquals(500_000L, BeatSnapMath.snapToNearestBeat(500_000L, listOf(500_000L), toleranceUs = 0L))
        assertEquals(500_000L, BeatSnapMath.snapToNearestBeat(500_000L, listOf(500_000L), toleranceUs = -1L))
        assertEquals(
            BeatSnapMath.DEFAULT_TOLERANCE_US,
            BeatSnapMath.snapToNearestBeat(BeatSnapMath.DEFAULT_TOLERANCE_US, emptyList(), toleranceUs = 0L),
        )
    }

    @Test
    fun `snaps exactly on a beat and within default tolerance both sides`() {
        val beats = listOf(1_000_000L, 2_000_000L)
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(1_000_000L, beats))
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(1_050_000L, beats))
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(950_000L, beats))
        assertEquals(80_000L, BeatSnapMath.DEFAULT_TOLERANCE_US)
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(920_000L, beats))
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(1_080_000L, beats))
    }

    @Test
    fun `no snap just outside tolerance`() {
        val beats = listOf(1_000_000L)
        assertEquals(919_999L, BeatSnapMath.snapToNearestBeat(919_999L, beats))
        assertEquals(1_080_001L, BeatSnapMath.snapToNearestBeat(1_080_001L, beats))
    }

    @Test
    fun `respects custom tolerance`() {
        val beats = listOf(1_000_000L)
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(990_000L, beats, toleranceUs = 10_000L))
        assertEquals(989_999L, BeatSnapMath.snapToNearestBeat(989_999L, beats, toleranceUs = 10_000L))
    }

    @Test
    fun `tie breaking prefers the earlier beat`() {
        val beats = listOf(0L, 160_000L)
        assertEquals(0L, BeatSnapMath.snapToNearestBeat(80_000L, beats))
        val unsorted = listOf(160_000L, 0L)
        assertEquals(0L, BeatSnapMath.snapToNearestBeat(80_000L, unsorted))
    }

    @Test
    fun `handles unsorted input`() {
        val beats = listOf(3_000_000L, 1_000_000L, 2_000_000L)
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(1_040_000L, beats))
        assertEquals(2_000_000L, BeatSnapMath.snapToNearestBeat(2_030_000L, beats))
        assertEquals(3_000_000L, BeatSnapMath.snapToNearestBeat(2_960_000L, beats))
        assertEquals(1_500_000L, BeatSnapMath.snapToNearestBeat(1_500_000L, beats))
    }

    @Test
    fun `boundary before first and after last beat`() {
        val beats = listOf(1_000_000L, 2_000_000L)
        assertEquals(1_000_000L, BeatSnapMath.snapToNearestBeat(960_000L, beats))
        assertEquals(0L, BeatSnapMath.snapToNearestBeat(0L, beats))
        assertEquals(2_000_000L, BeatSnapMath.snapToNearestBeat(2_040_000L, beats))
        assertEquals(5_000_000L, BeatSnapMath.snapToNearestBeat(5_000_000L, beats))
    }

    @Test
    fun `negative and zero ptsUs`() {
        assertEquals(-1_000_000L, BeatSnapMath.snapToNearestBeat(-950_000L, listOf(-1_000_000L)))
        assertEquals(-900_000L, BeatSnapMath.snapToNearestBeat(-900_000L, listOf(-1_000_000L)))
        assertEquals(0L, BeatSnapMath.snapToNearestBeat(0L, listOf(0L)))
        assertEquals(0L, BeatSnapMath.snapToNearestBeat(40_000L, listOf(0L)))
        assertEquals(-20_000L, BeatSnapMath.snapToNearestBeat(-20_000L, listOf(0L), toleranceUs = 10_000L))
    }

    @Test
    fun `overflow safety with Long extremes`() {
        assertEquals(
            Long.MIN_VALUE,
            BeatSnapMath.snapToNearestBeat(Long.MIN_VALUE, listOf(Long.MAX_VALUE)),
        )
        assertEquals(
            Long.MAX_VALUE,
            BeatSnapMath.snapToNearestBeat(Long.MAX_VALUE, listOf(Long.MIN_VALUE)),
        )
        assertEquals(Long.MIN_VALUE, BeatSnapMath.snapToNearestBeat(Long.MIN_VALUE, listOf(Long.MIN_VALUE)))
        assertEquals(Long.MAX_VALUE, BeatSnapMath.snapToNearestBeat(Long.MAX_VALUE, listOf(Long.MAX_VALUE)))
        assertEquals(
            0L,
            BeatSnapMath.snapToNearestBeat(0L, listOf(Long.MIN_VALUE, Long.MAX_VALUE)),
        )
    }

    @Test
    fun `usToX inverts xToUs mapping and clamps`() {
        assertTrue(kotlin.math.abs(usToX(0L, 1000f, 10_000_000L)) < 0.001f)
        assertTrue(kotlin.math.abs(usToX(5_000_000L, 1000f, 10_000_000L) - 500f) < 0.001f)
        assertTrue(kotlin.math.abs(usToX(10_000_000L, 1000f, 10_000_000L) - 1000f) < 0.001f)
        assertEquals(0f, usToX(5_000_000L, 0f, 10_000_000L))
        assertEquals(0f, usToX(5_000_000L, 1000f, 0L))
        assertEquals(1000f, usToX(99_000_000L, 1000f, 10_000_000L))
        assertEquals(0f, usToX(-5L, 1000f, 10_000_000L))
    }
}
