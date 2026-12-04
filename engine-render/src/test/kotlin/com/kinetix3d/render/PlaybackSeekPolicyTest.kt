package com.kinetix3d.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackSeekPolicyTest {
    @Test
    fun `normal forward playback with a small decode lead does not seek`() {
        assertFalse(
            PlaybackSeekPolicy.needsSeek(
                targetUs = 1_000_000L,
                decodedPtsUs = 1_016_000L,
                lastTargetUs = 1_000_000L,
                playing = true,
            ),
        )
        assertFalse(
            PlaybackSeekPolicy.shouldWaitForClock(
                decodedPtsUs = 1_016_000L,
                lastTargetUs = 1_000_000L,
            ),
        )
    }

    @Test
    fun `decode lead beyond one frame waits for the clock`() {
        assertTrue(
            PlaybackSeekPolicy.shouldWaitForClock(
                decodedPtsUs = 1_100_000L,
                lastTargetUs = 1_000_000L,
            ),
        )
    }

    @Test
    fun `small lag drops frames without seeking`() {
        val target = 1_000_000L
        assertFalse(PlaybackSeekPolicy.needsSeek(target, 950_000L, target, true))
        assertTrue(PlaybackSeekPolicy.shouldDropFrame(850_000L, target))
        assertFalse(PlaybackSeekPolicy.shouldDropFrame(980_000L, target))
    }

    @Test
    fun `large forward jump and backward scrub both seek`() {
        assertTrue(
            PlaybackSeekPolicy.needsSeek(
                targetUs = 3_000_000L,
                decodedPtsUs = 1_000_000L,
                lastTargetUs = 1_000_000L,
                playing = true,
            ),
        )
        assertTrue(
            PlaybackSeekPolicy.needsSeek(
                targetUs = 1_000_000L,
                decodedPtsUs = 1_500_000L,
                lastTargetUs = 1_000_000L,
                playing = true,
            ),
        )
        assertFalse(
            PlaybackSeekPolicy.needsSeek(
                targetUs = 1_000_000L,
                decodedPtsUs = 1_100_000L,
                lastTargetUs = 1_000_000L,
                playing = true,
            ),
        )
    }

    @Test
    fun `paused scrubbing seeks exactly`() {
        assertTrue(
            PlaybackSeekPolicy.needsSeek(
                targetUs = 1_000_001L,
                decodedPtsUs = 1_000_000L,
                lastTargetUs = 1_000_000L,
                playing = false,
            ),
        )
        assertFalse(
            PlaybackSeekPolicy.needsSeek(
                targetUs = 1_000_000L,
                decodedPtsUs = 1_000_000L,
                lastTargetUs = 1_000_000L,
                playing = false,
            ),
        )
    }

    @Test
    fun `negative decode pts never seeks`() {
        assertFalse(PlaybackSeekPolicy.needsSeek(1L, -1L, 0L, true))
        assertEquals(0L, PlaybackSeekPolicy.PLAYBACK_LEAD_US - 33_000L)
    }
}
