package com.kinetix3d.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PLAYSTATE_PLAYING = 3
private const val PLAYSTATE_PAUSED = 2
private const val SAMPLE_RATE = 48_000

class AudioClockGuardTest {
    @Test
    fun monotonicForwardProgressionReturnsExpectedMicroseconds() {
        val guard = AudioClockGuard()
        assertEquals(0L, guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 0, SAMPLE_RATE, true))
        // 48_000 frames @ 48 kHz = exactly 1 second.
        assertEquals(
            1_000_000L,
            guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, SAMPLE_RATE, SAMPLE_RATE, true),
        )
        // 72_000 frames @ 48 kHz = 1.5 seconds.
        assertEquals(
            1_500_000L,
            guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 72_000, SAMPLE_RATE, true),
        )
    }

    @Test
    fun nonPlayingPlayStateReturnsNull() {
        val guard = AudioClockGuard()
        assertNull(guard.computePositionUs(PLAYSTATE_PAUSED, PLAYSTATE_PLAYING, 48_000, SAMPLE_RATE, true))
    }

    @Test
    fun headResetAfterPriorPositionReturnsNullInsteadOfZero() {
        val guard = AudioClockGuard()
        val prior = guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 96_000, SAMPLE_RATE, true)
        assertTrue(prior != null && prior > 0L)
        // AudioTrack.stop() resets playbackHeadPosition to 0: never emit 0L again.
        assertNull(guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 0, SAMPLE_RATE, true))
        assertEquals(prior, guard.lastUs())
    }

    @Test
    fun resetOnRestartAllowsStartingFreshFromZero() {
        val guard = AudioClockGuard()
        guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 96_000, SAMPLE_RATE, true)
        guard.reset()
        assertEquals(
            0L,
            guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 0, SAMPLE_RATE, true),
        )
    }

    @Test
    fun inactiveTrackOrInvalidSampleRateReturnsNull() {
        val guard = AudioClockGuard()
        assertNull(guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 1_000, SAMPLE_RATE, false))
        assertNull(guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, 1_000, 0, true))
    }

    @Test
    fun headFramesAreTreatedAsUnsigned32Bit() {
        val guard = AudioClockGuard()
        val expected = (0xFFFFFFFFL) * 1_000_000L / SAMPLE_RATE
        assertEquals(
            expected,
            guard.computePositionUs(PLAYSTATE_PLAYING, PLAYSTATE_PLAYING, -1, SAMPLE_RATE, true),
        )
    }
}
