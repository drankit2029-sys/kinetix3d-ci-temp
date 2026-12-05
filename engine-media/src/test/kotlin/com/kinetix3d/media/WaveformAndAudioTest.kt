package com.kinetix3d.media

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WaveformAndAudioTest {
    @Test
    fun `peaks cache round trip and rejects bad data`() {
        val peaks = floatArrayOf(0.1f, 0.5f, 0.9f)
        val bytes = PeaksCacheCodec.encode(peaks)
        assertContentEquals(peaks, PeaksCacheCodec.decode(bytes, 3))
        // bad magic
        val bad = bytes.copyOf()
        bad[0] = 0
        assertNull(PeaksCacheCodec.decode(bad, 3))
        // bucket mismatch
        assertNull(PeaksCacheCodec.decode(bytes, 2))
    }

    @Test
    fun `audio preroll trimmer skips expected samples`() {
        // zero skip when buffer at/after start
        assertEquals(0, AudioPrerollTrimmer.samplesToSkip(1000L, 1000L, 48000, 2, 100))
        assertEquals(0, AudioPrerollTrimmer.samplesToSkip(2000L, 1000L, 48000, 2, 100))
        // partial skip: 10ms at 48kHz stereo = 480 frames * 2 = 960 shorts
        assertEquals(960, AudioPrerollTrimmer.samplesToSkip(0L, 10_000L, 48000, 2, 2000))
        // full skip
        assertEquals(100, AudioPrerollTrimmer.samplesToSkip(0L, 1_000_000L, 48000, 2, 100))
        // large PTS delta overflow clamp
        assertEquals(100, AudioPrerollTrimmer.samplesToSkip(0L, Long.MAX_VALUE / 2, 48000, 2, 100))
    }
}
