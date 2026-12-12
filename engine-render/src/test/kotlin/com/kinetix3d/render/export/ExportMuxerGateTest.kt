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
    fun `priming is 2048 frames at 48k`() {
        // Effective encoder delay measured on-device (see ExportMuxerGate):
        // 145408 fed frames -> 144 packets and 96256 fed frames -> 96 packets
        // both solve to a delay in (1024, 2048] samples, i.e. two AAC frames.
        assertEquals(2048, AacPriming.encoderDelayFrames(48_000))
        assertEquals(42_666L, AacPriming.primingUs(48_000))
        // Frame count scales with sample rate; the delay duration stays ~42.7 ms.
        assertEquals(4096, AacPriming.encoderDelayFrames(96_000))
        assertEquals(42_666L, AacPriming.primingUs(96_000))
    }

    @Test
    fun `priming drop covers exactly two AAC packets at 48k`() {
        assertEquals(2, AacPriming.primingPacketsToDrop(48_000))
        assertEquals(42_666L, AacPriming.primingDropUs(48_000))
        assertEquals(AacPriming.primingUs(48_000), AacPriming.primingDropUs(48_000))
        assertTrue(AacPriming.shouldDropPrimingPacket(0, 48_000))
        assertTrue(AacPriming.shouldDropPrimingPacket(1, 48_000))
        assertFalse(AacPriming.shouldDropPrimingPacket(2, 48_000))
        assertFalse(AacPriming.shouldDropPrimingPacket(-1, 48_000))
    }

    @Test
    fun `dropping priming packets yields exact container duration for 144000 fed frames`() {
        // Simulate the device encoder for exactly 144000 fed PCM frames with
        // a 2048-sample delay: ceil((144000 + 2048) / 1024) = 143 packets,
        // raw PTS stepping one AAC frame (1024 samples) per packet from 0.
        val fedFrames = 144_000L
        val delayFrames = 2048L
        val packetCount = ((fedFrames + delayFrames + 1023L) / 1024L).toInt()
        assertEquals(143, packetCount)
        val dropCount = AacPriming.primingPacketsToDrop(48_000)
        var lastPtsUs = Long.MIN_VALUE
        var kept = 0
        var firstKeptPtsUs = -1L
        var lastKeptPtsUs = -1L
        for (packet in 0 until packetCount) {
            if (AacPriming.shouldDropPrimingPacket(packet, 48_000)) continue
            val rawPtsUs = packet.toLong() * 1024L * 1_000_000L / 48_000L
            val ptsUs = AacPriming.adjustedOutputPtsUs(rawPtsUs, 48_000, lastPtsUs)
            if (kept == 0) firstKeptPtsUs = ptsUs
            if (lastPtsUs != Long.MIN_VALUE) {
                assertTrue(ptsUs > lastPtsUs, "kept PTS must strictly increase (no duplicate PTS 0)")
            }
            lastPtsUs = ptsUs
            lastKeptPtsUs = ptsUs
            kept++
        }
        assertEquals(packetCount - dropCount, kept)
        assertEquals(0L, firstKeptPtsUs, "first kept packet must present at t=0")
        assertEquals(141, kept)
        // Container end = last PTS + one AAC frame (1024 samples = 21333 µs):
        // 141 packets * 1024 samples = 144384 samples = 3.008 s (8 ms drift).
        val endUs = lastKeptPtsUs + 1024L * 1_000_000L / 48_000L
        val driftMs = kotlin.math.abs(endUs - 3_000_000L) / 1_000L
        assertTrue(driftMs <= 35L, "container A/V drift $driftMs ms must be <= 35 ms")
        assertEquals(3_008_000L, endUs)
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
