package com.kinetix3d.media.audio

import com.kinetix3d.media.ClipDecoderState
import com.kinetix3d.media.ClipMixEntry
import com.kinetix3d.media.DecoderPool
import com.kinetix3d.media.MediaClipBlockReader
import com.kinetix3d.media.OfflineAudioMixer
import com.kinetix3d.media.StreamingLinearResampler
import com.kinetix3d.media.seedSourceSampleRate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
        assertTrue(abs(measuredHz - 440.0) < 5.0, "pitch continuity lost: measured $measuredHz Hz")
    }

    @Test
    fun decoderOpenFailureIsCachedUntilSeek() {
        val entry =
            ClipMixEntry(
                clipId = "bad",
                trackId = "A1",
                sourcePath = "/nonexistent/nope.mp4",
                timelineInUs = 0L,
                timelineOutUs = 1_000_000L,
                sourceInUs = 0L,
                sourceOutUs = 1_000_000L,
            )
        val reader = MediaClipBlockReader(entry)
        val out = FloatArray(16)
        // Host JVM: the android.media stub throws in MediaExtractor(), so the
        // open fails. That failure must be cached (same throwable instance on
        // the next read proves no re-probe / no second leaked codec attempt),
        // and only a seek may clear it for a retry.
        assertEquals(0, reader.readStereo48k(out, 8))
        assertEquals(ClipDecoderState.OPEN_FAILED, reader.decoderState)
        val failure = reader.decoderFailure
        assertTrue(failure != null, "open failure records its cause")
        assertEquals(0, reader.readStereo48k(out, 8))
        assertTrue(reader.decoderFailure === failure, "second read does not re-probe the decoder")
        reader.seekSourceUs(0L)
        assertEquals(ClipDecoderState.NOT_ATTEMPTED, reader.decoderState)
        assertTrue(reader.decoderFailure == null, "seek clears the cached failure")
        reader.close()
    }

    @Test
    fun audioDecodersAreDecoupledFromVideoDecoderPool() {
        // DECISION-P0INT-CLOSURE Q2: software AAC audio must not consume
        // hardware video DecoderPool slots (Tier-2 pool=2, Tier-3=1), so
        // neither the streaming reader nor the offline mixer may accept or
        // expose a DecoderPool at the JVM API level.
        assertTrue(
            MediaClipBlockReader::class.java.constructors.none { ctor ->
                ctor.parameterTypes.any { it == DecoderPool::class.java }
            },
            "MediaClipBlockReader takes no DecoderPool",
        )
        assertTrue(
            OfflineAudioMixer::class.java.constructors.none { ctor ->
                ctor.parameterTypes.any { it == DecoderPool::class.java }
            },
            "OfflineAudioMixer takes no DecoderPool",
        )
        assertTrue(
            OfflineAudioMixer::class.java.methods.none { it.name == "getDecoderPool" || it.name == "setDecoderPool" },
            "OfflineAudioMixer exposes no decoderPool accessor",
        )
        assertTrue(
            MediaClipBlockReader::class.java.methods.none { it.name == "getDecoderPool" },
            "MediaClipBlockReader exposes no decoderPool accessor",
        )
    }

    @Test
    fun probeIsUnknownBeforeFirstOpenAttempt() {
        val entry =
            ClipMixEntry(
                clipId = "probe",
                trackId = "A1",
                sourcePath = "/nonexistent/nope.mp4",
                timelineInUs = 0L,
                timelineOutUs = 1_000_000L,
                sourceInUs = 0L,
                sourceOutUs = 1_000_000L,
            )
        val reader = MediaClipBlockReader(entry)
        assertNull(reader.diagProbeHasAudioTrack, "no probe has run yet")
        assertNull(reader.diagProbeAudioMime, "no probe mime has run yet")
        reader.close()
    }
}
