package com.kinetix3d.render.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportMuxerGateTest {
    @Test
    fun `video only starts as soon as the video track arrives`() {
        val gate = ExportMuxerGate().apply { expect(video = true, audio = false) }
        assertEquals(MuxerStartDecision.START, gate.onTrackAdded(MuxTrackKind.VIDEO, 0))
        gate.markStarted()
        assertTrue(gate.canWrite(MuxTrackKind.VIDEO))
        assertFalse(gate.hasTrack(MuxTrackKind.AUDIO))
    }

    @Test
    fun `video waits for audio when both are expected`() {
        val gate = ExportMuxerGate().apply { expect(video = true, audio = true) }
        assertEquals(MuxerStartDecision.WAIT, gate.onTrackAdded(MuxTrackKind.VIDEO, 0))
        assertFalse(gate.isStarted())
        assertFalse(gate.canWrite(MuxTrackKind.VIDEO))
        assertEquals(MuxerStartDecision.START, gate.onTrackAdded(MuxTrackKind.AUDIO, 1))
        gate.markStarted()
        assertTrue(gate.canWrite(MuxTrackKind.VIDEO))
        assertTrue(gate.canWrite(MuxTrackKind.AUDIO))
        assertEquals(0, gate.trackIndex(MuxTrackKind.VIDEO))
        assertEquals(1, gate.trackIndex(MuxTrackKind.AUDIO))
    }

    @Test
    fun `audio first then video also starts`() {
        val gate = ExportMuxerGate().apply { expect(video = true, audio = true) }
        assertEquals(MuxerStartDecision.WAIT, gate.onTrackAdded(MuxTrackKind.AUDIO, 3))
        assertEquals(MuxerStartDecision.START, gate.onTrackAdded(MuxTrackKind.VIDEO, 2))
    }

    @Test
    fun `audio only starts on the audio track`() {
        val gate = ExportMuxerGate().apply { expect(video = false, audio = true) }
        assertEquals(MuxerStartDecision.START, gate.onTrackAdded(MuxTrackKind.AUDIO, 0))
    }

    @Test
    fun `duplicate track reports already started`() {
        val gate = ExportMuxerGate().apply { expect(video = true, audio = false) }
        gate.onTrackAdded(MuxTrackKind.VIDEO, 0)
        gate.markStarted()
        assertEquals(MuxerStartDecision.ALREADY_STARTED, gate.onTrackAdded(MuxTrackKind.VIDEO, 1))
    }
}

class AacPrimingTest {
    @Test
    fun `priming is 1024 frames at 48k`() {
        assertEquals(1024, AacPriming.encoderDelayFrames(48_000))
        assertEquals(21_333L, AacPriming.primingUs(48_000))
        // Frame count scales with sample rate; the delay duration stays ~21.3 ms.
        assertEquals(2048, AacPriming.encoderDelayFrames(96_000))
        assertEquals(21_333L, AacPriming.primingUs(96_000))
    }

    @Test
    fun `output pts starts at zero and stays monotonic`() {
        val priming = AacPriming.primingUs(48_000)
        // First buffer's raw PTS equals the priming delay -> t = 0.
        assertEquals(0L, AacPriming.adjustedOutputPtsUs(priming, 48_000))
        // Earlier raw PTS clamps to 0.
        assertEquals(0L, AacPriming.adjustedOutputPtsUs(priming / 2, 48_000))
        // Later buffer keeps its offset.
        val later = priming + 21_333L
        assertEquals(21_333L, AacPriming.adjustedOutputPtsUs(later, 48_000))
        // Monotonic against the last written PTS.
        assertEquals(100L, AacPriming.adjustedOutputPtsUs(50L, 48_000, lastWrittenPtsUs = 99L))
        assertEquals(21_333L, AacPriming.adjustedOutputPtsUs(later, 48_000, lastWrittenPtsUs = 0L))
    }

    @Test
    fun `input pts is zero based at the sample rate`() {
        assertEquals(0L, AacPriming.inputPtsUs(0, 48_000))
        assertEquals(20_833L, AacPriming.inputPtsUs(1000, 48_000))
        assertEquals(1_000_000L, AacPriming.inputPtsUs(48_000, 48_000))
    }

    @Test
    fun `long input pts survives past twelve point four hours`() {
        // 2_160_000_000 frames @ 48 kHz = 12.5 h; the Int overload would wrap.
        assertEquals(45_000_000_000L, AacPriming.inputPtsUs(2_160_000_000L, 48_000))
        // Default sample rate matches the explicit 48 kHz reference.
        assertEquals(45_000_000_000L, AacPriming.inputPtsUs(2_160_000_000L))
        // Negative indices clamp to zero.
        assertEquals(0L, AacPriming.inputPtsUs(-5L, 48_000))
    }

    @Test
    fun `per chunk pts is strictly monotonic across a 2048 frame block`() {
        val blockFrames = 2_048L
        val chunkFrames = 512L
        val pts = ArrayList<Long>()
        var frame = 0L
        while (frame <= blockFrames) {
            pts.add(AacPriming.inputPtsUs(frame, 48_000))
            frame += chunkFrames
        }
        assertEquals(5, pts.size)
        for (i in 1 until pts.size) {
            assertTrue(pts[i] > pts[i - 1], "chunk PTS must strictly increase: ${pts[i]} <= ${pts[i - 1]}")
        }
        // The final chunk lands exactly on the full-block timestamp.
        assertEquals(AacPriming.inputPtsUs(blockFrames, 48_000), pts.last())
    }

    @Test
    fun `trim priming removes whole frames only`() {
        // 3 frames of stereo after 2 priming frames.
        val pcm = floatArrayOf(0f, 0f, 0f, 0f, 1f, 2f, 3f, 4f, 5f, 6f)
        val trimmed = AacPriming.trimPriming(pcm, channels = 2, delayFrames = 2)
        assertEquals(floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f).toList(), trimmed.toList())
        // Trimming everything yields an empty array, never a crash.
        assertTrue(AacPriming.trimPriming(pcm, 2, 100).isEmpty())
    }
}
