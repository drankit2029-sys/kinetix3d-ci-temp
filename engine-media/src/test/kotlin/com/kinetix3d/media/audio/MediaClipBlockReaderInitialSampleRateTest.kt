package com.kinetix3d.media.audio

import com.kinetix3d.media.StreamingLinearResampler
import com.kinetix3d.media.seedSourceSampleRate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TASK-010-P0-INT §3.1 / A3: MediaClipBlockReader must seed the resampler from
 * MediaExtractor's KEY_SAMPLE_RATE before the first block read (never assume 48 kHz
 * until MediaCodec.INFO_OUTPUT_FORMAT_CHANGED). Pure JVM, zero Robolectric.
 */
class MediaClipBlockReaderInitialSampleRateTest {
    @Test
    fun seedsFromExtractorFormatBeforeFirstBlock() {
        assertEquals(44_100, seedSourceSampleRate(44_100))
        assertEquals(22_050, seedSourceSampleRate(22_050))
        assertEquals(48_000, seedSourceSampleRate(null))
        assertEquals(48_000, seedSourceSampleRate(0))
        assertEquals(48_000, seedSourceSampleRate(-1))
    }

    @Test
    fun firstBlockResamples44100To48000WithPitchContinuity() {
        val rs = StreamingLinearResampler(seedSourceSampleRate(44_100), 48_000, 2)
        // 0.5 s of 440 Hz stereo sine at 44.1 kHz.
        val srcFrames = 22_050
        val stereo = FloatArray(srcFrames * 2)
        for (i in 0 until srcFrames) {
            val s = sin(2.0 * PI * 440.0 * i / 44_100.0).toFloat()
            stereo[i * 2] = s
            stereo[i * 2 + 1] = s
        }
        rs.acceptStereo(stereo)
        rs.finish()
        val out = rs.drain(48_000)
        val frames = out.size / 2
        // 0.5 s at 48 kHz output == 24_000 stereo frames.
        assertTrue(abs(frames - 24_000) <= 2, "expected ~24000 output frames, got $frames")
        var crossings = 0
        for (i in 1 until frames) {
            if ((out[(i - 1) * 2] >= 0f) != (out[i * 2] >= 0f)) crossings++
        }
        val measuredHz = crossings / 2.0 / (frames / 48_000.0)
        assertTrue(abs(measuredHz - 440.0) < 5.0, "pitch continuity lost: measured ${measuredHz} Hz")
    }
}
