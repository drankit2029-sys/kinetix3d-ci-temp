package com.kinetix3d.render.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackClockTest {
    private val second = 1_000_000_000L

    @Test
    fun startsPausedAtZero() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        assertFalse(clock.isPlaying)
        assertEquals(0L, clock.ptsUsAt(0L))
    }

    @Test
    fun playAdvancesWithMonotonicTime() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        clock.play(nowNanos = 0L)
        assertTrue(clock.isPlaying)
        assertEquals(500_000L, clock.ptsUsAt(second / 2))
        assertEquals(2_000_000L, clock.ptsUsAt(2 * second))
    }

    @Test
    fun pauseFreezesThePlayhead() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        clock.play(nowNanos = 0L)
        clock.pause(nowNanos = second)
        assertEquals(1_000_000L, clock.ptsUsAt(5 * second))
        assertFalse(clock.isPlaying)
    }

    @Test
    fun seekClampsAndReanchors() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        clock.seekTo(4_000_000L, nowNanos = 0L)
        assertEquals(4_000_000L, clock.ptsUsAt(0L))
        clock.seekTo(-5L, nowNanos = 0L)
        assertEquals(0L, clock.ptsUsAt(0L))
        clock.seekTo(99_000_000L, nowNanos = 0L)
        assertEquals(10_000_000L, clock.ptsUsAt(0L))
    }

    @Test
    fun seekWhilePlayingKeepsPlayingFromTheNewPoint() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        clock.play(nowNanos = 0L)
        clock.seekTo(3_000_000L, nowNanos = second)
        assertTrue(clock.isPlaying)
        assertEquals(3_500_000L, clock.ptsUsAt(second + second / 2))
    }

    @Test
    fun speedScalesElapsedTime() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        clock.speed = 2f
        clock.play(nowNanos = 0L)
        assertEquals(2_000_000L, clock.ptsUsAt(second))
    }

    @Test
    fun stopsAtDurationWithoutLoop() {
        val clock = PlaybackClock(durationUs = 2_000_000L)
        clock.play(nowNanos = 0L)
        assertEquals(2_000_000L, clock.ptsUsAt(5 * second))
        assertFalse(clock.isPlaying)
    }

    @Test
    fun loopWrapsAtDuration() {
        val clock = PlaybackClock(durationUs = 2_000_000L)
        clock.loop = true
        clock.play(nowNanos = 0L)
        assertEquals(500_000L, clock.ptsUsAt(2_500_000_000L))
        assertTrue(clock.isPlaying)
    }

    @Test
    fun frameQuantizationFloorsToTheSourceGrid() {
        val clock = PlaybackClock(durationUs = 10_000_000L, frameRate = 60.0)
        clock.play(nowNanos = 0L)
        // 60fps -> 16_666us frames; 20_000us lands on frame 1.
        assertEquals(16_666L, clock.framePtsUsAt(20_000_000L))
    }

    @Test
    fun frameQuantizationKeepsTheEndMarker() {
        val clock = PlaybackClock(durationUs = 2_000_000L, frameRate = 60.0)
        clock.play(nowNanos = 0L)
        assertEquals(2_000_000L, clock.framePtsUsAt(5 * second))
    }

    @Test
    fun playFromEndRestartsAtZero() {
        val clock = PlaybackClock(durationUs = 2_000_000L)
        clock.seekTo(2_000_000L)
        clock.play(nowNanos = 0L)
        assertEquals(0L, clock.ptsUsAt(0L))
        assertTrue(clock.isPlaying)
    }

    @Test
    fun durationChangeClampsThePlayhead() {
        val clock = PlaybackClock(durationUs = 10_000_000L)
        clock.seekTo(8_000_000L)
        clock.durationUs = 4_000_000L
        assertEquals(4_000_000L, clock.ptsUsAt(0L))
    }

    @Test
    fun framePtsUsAtAdvancesMonotonicallyAcross120HzTicksFor60And30Fps() {
        // 120 Hz frame callback: consecutive ticks every 8.33 ms.
        val tickNanos = 8_330_000L
        val ticksPerSecond = 120
        for (fps in listOf(60.0, 30.0)) {
            val clock = PlaybackClock(durationUs = 10_000_000L, frameRate = fps)
            clock.play(nowNanos = 0L)

            val ptsValues = ArrayList<Long>(ticksPerSecond)
            var frameNanos = 0L
            repeat(ticksPerSecond) {
                ptsValues += clock.framePtsUsAt(frameNanos)
                frameNanos += tickNanos
            }

            // Monotonic: consecutive 120 Hz ticks never move the playhead backwards.
            for (i in 1 until ptsValues.size) {
                assertTrue(
                    ptsValues[i] >= ptsValues[i - 1],
                    "fps=$fps regressed at tick $i: ${ptsValues[i - 1]} -> ${ptsValues[i]}",
                )
            }
            // Advances overall: a full second of 120 Hz ticks moves past the first frame.
            assertTrue(ptsValues.last() > ptsValues.first(), "fps=$fps playhead did not advance: $ptsValues")
            assertTrue(ptsValues.distinct().size > 1, "fps=$fps playhead stuck on one value: $ptsValues")
            // Without resetting to 0L: once advanced past zero it never returns to zero.
            val firstNonZero = ptsValues.indexOfFirst { it > 0L }
            assertTrue(firstNonZero >= 0, "fps=$fps never advanced past 0L: $ptsValues")
            for (i in firstNonZero until ptsValues.size) {
                assertTrue(ptsValues[i] > 0L, "fps=$fps reset to 0L at tick $i: $ptsValues")
            }
            // Frame grid sanity: 60 fps emits 2 ticks/frame, 30 fps emits 4 ticks/frame.
            val frameDurationUs = (1_000_000.0 / fps).toLong()
            assertTrue(ptsValues.last() >= frameDurationUs, "fps=$fps did not reach one frame in 1s")
        }
    }
}
