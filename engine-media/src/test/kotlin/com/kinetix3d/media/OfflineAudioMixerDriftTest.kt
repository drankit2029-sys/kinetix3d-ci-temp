package com.kinetix3d.media

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TASK-011B WS-C §3.2/§3.4: exact rational resampler phase (zero drift),
 * large-drain safety, mid-stream rate continuity, bounded-memory streaming
 * timeline assembly with non-shortening fades, seek lead-in trimming and the
 * < 128 KB heap proofs. Pure JVM, zero Robolectric.
 */
class OfflineAudioMixerDriftTest {
    // ----------------------------------------------------------------------
    // §3.2 exact integer rational phase accumulator
    // ----------------------------------------------------------------------
    @Test
    fun `ten minutes at 44100 to 48000 has zero drift`() {
        val srcRate = 44_100
        val sourceFrames = 26_460_000L // exactly 600 s of source
        val expectedOutputFrames = 28_800_000L
        val resampler = StreamingLinearResampler(srcRate, 48_000, 2)
        val chunkFrames = 4096
        val chunk = FloatArray(chunkFrames * 2) { 0.25f }
        var produced = 0L
        var remaining = sourceFrames
        while (remaining > 0) {
            val frames = minOf(remaining, chunkFrames.toLong()).toInt()
            resampler.acceptStereo(if (frames == chunkFrames) chunk else FloatArray(frames * 2) { 0.25f })
            remaining -= frames
            var out = resampler.drain(chunkFrames)
            while (out.isNotEmpty()) {
                produced += out.size / 2
                out = resampler.drain(chunkFrames)
            }
        }
        resampler.finish()
        produced += resampler.drainAll().size / 2

        assertEquals(expectedOutputFrames, produced)
        val driftMs = (produced - expectedOutputFrames) * 1000.0 / 48_000.0
        assertEquals(0.0, driftMs, 0.0005, "drift must be 0.000 ms, was $driftMs")
        assertTrue(resampler.peakBufferBytes() < 128 * 1024, "peak ${resampler.peakBufferBytes()} bytes")
    }

    @Test
    fun `drain 48000 returns every requested frame`() {
        val resampler = StreamingLinearResampler(48_000, 48_000, 2)
        resampler.acceptStereo(FloatArray(48_000 * 2) { 0.5f })
        resampler.finish()
        // Baseline silently truncated at 4096; all 48_000 must come back.
        assertEquals(48_000, resampler.drain(48_000).size / 2)
    }

    @Test
    fun `drain Int MAX does not overflow and returns all ready frames`() {
        val sourceFrames = 100_000
        val resampler = StreamingLinearResampler(48_000, 48_000, 2)
        resampler.acceptStereo(FloatArray(sourceFrames * 2) { 0.5f })
        resampler.finish()
        assertEquals(sourceFrames, resampler.drain(Int.MAX_VALUE).size / 2)
        assertTrue(resampler.drain(Int.MAX_VALUE).isEmpty())
    }

    @Test
    fun `mid stream source rate change keeps phase continuity`() {
        // A same-rate change is a no-op: zero phase jump means identical output.
        val changed = StreamingLinearResampler(44_100, 48_000, 2)
        val reference = StreamingLinearResampler(44_100, 48_000, 2)
        val seed = FloatArray(4096 * 2) { (it % 1000).toFloat() }
        changed.acceptStereo(seed)
        reference.acceptStereo(seed)
        changed.setSourceSampleRate(44_100)
        assertEquals(reference.drainAll().toList(), changed.drainAll().toList())

        // A real rate change keeps the cursor and adopts the new slope.
        val resampler = StreamingLinearResampler(44_100, 48_000, 2)
        val firstFrames = 44_100
        val first = FloatArray(firstFrames * 2)
        for (i in 0 until firstFrames) {
            first[i * 2] = i.toFloat()
            first[i * 2 + 1] = i.toFloat()
        }
        resampler.acceptStereo(first)
        val before = resampler.drainAll()

        resampler.setSourceSampleRate(32_000)
        val second = FloatArray(32_000 * 2)
        for (i in 0 until 32_000) {
            second[i * 2] = (firstFrames + i).toFloat()
            second[i * 2 + 1] = (firstFrames + i).toFloat()
        }
        resampler.acceptStereo(second)
        resampler.finish()
        val after = resampler.drainAll()

        assertTrue(before.isNotEmpty() && after.size > 8)
        // The ramp value equals the source position: after the change the slope is 32k/48k.
        val afterSlope = (after[2] - after[0]).toDouble()
        assertEquals(32_000.0 / 48_000.0, afterSlope, 0.02)
        val beforeSlope = before[before.size - 2] - before[before.size - 4]
        assertTrue(afterSlope < beforeSlope, "slope follows the new rate: $afterSlope vs $beforeSlope")
        for (i in 2 until after.size step 2) {
            assertTrue(after[i] >= after[i - 2] - 1e-3f, "monotonic after the change at $i")
        }
    }

    // ----------------------------------------------------------------------
    // §3.1 ResamplerRingBuffer
    // ----------------------------------------------------------------------
    @Test
    fun `resampler ring buffer wraps grows and stays bounded`() {
        val ring = ResamplerRingBuffer(initialCapacitySamples = 8)
        ring.append(FloatArray(6) { it.toFloat() })
        assertEquals(6, ring.sizeSamples)
        assertEquals(3, ring.sizeFrames)
        assertEquals(2f, ring[2])
        ring.drop(4)
        assertEquals(2, ring.sizeSamples)
        assertEquals(4f, ring[0])
        ring.append(FloatArray(20) { 100f + it })
        assertEquals(22, ring.sizeSamples)
        assertEquals(4f, ring[0])
        assertEquals(100f, ring[2])
        assertEquals(119f, ring[21])
        assertTrue(ring.peakCapacityBytes < 128 * 1024)
        ring.clear()
        assertEquals(0, ring.sizeSamples)
    }

    // ----------------------------------------------------------------------
    // §3.4 bounded-memory StreamingTimelineAssembler
    // ----------------------------------------------------------------------
    @Test
    fun `two hundred cuts keep every frame and fill gaps with silence`() {
        val sampleRate = 48_000
        val blockFrames = 2_048
        val segmentFrames = 4_800L
        val gapFrames = 2_400L
        val chunks = ArrayList<FloatArray>()
        val assembler =
            StreamingTimelineAssembler(sampleRate, blockFrames) { block ->
                chunks.add(block.copyOf())
            }
        val gapRanges = ArrayList<LongRange>()
        val adjacentCuts = ArrayList<Long>()
        var timelineFrame = 0L
        for (index in 0 until 200) {
            if (index % 10 == 0 && index > 0) {
                gapRanges.add(timelineFrame until timelineFrame + gapFrames)
                timelineFrame += gapFrames
            } else if (index > 0) {
                adjacentCuts.add(timelineFrame)
            }
            assembler.beginSegment(timelineFrame, segmentFrames)
            var fed = 0L
            while (fed < segmentFrames) {
                val frames = minOf(blockFrames.toLong(), segmentFrames - fed).toInt()
                assembler.acceptSegmentBlock(FloatArray(frames * 2) { 0.5f })
                fed += frames
            }
            assembler.endSegment()
            timelineFrame += segmentFrames
        }
        assembler.finish(timelineFrame)

        // Non-shortening: every segment frame plus every gap frame is emitted once.
        assertEquals(timelineFrame, assembler.emittedTimelineFrames, "no frame dropped or added")
        val flat = FloatArray(chunks.sumOf { it.size })
        var pos = 0
        for (chunk in chunks) {
            System.arraycopy(chunk, 0, flat, pos, chunk.size)
            pos += chunk.size
        }
        assertEquals((timelineFrame * 2).toInt(), flat.size)
        for (range in gapRanges) {
            for (frame in range) {
                assertEquals(0f, flat[(frame * 2).toInt()], "gap L @$frame")
                assertEquals(0f, flat[(frame * 2 + 1).toInt()], "gap R @$frame")
            }
        }
        // Adjacent cuts land near zero on both sides: the micro-fade is continuous.
        for (cut in adjacentCuts) {
            val at = (cut * 2).toInt()
            assertTrue(abs(flat[at - 2]) < 0.02f, "fade-out at cut $cut: ${flat[at - 2]}")
            assertTrue(abs(flat[at]) < 0.02f, "fade-in at cut $cut: ${flat[at]}")
        }
        assertTrue(assembler.peakHeapBytes < 128 * 1024, "heap ${assembler.peakHeapBytes}")
    }

    @Test
    fun `assembler buffers stay under 128 KB for ten minutes of audio`() {
        var frames = 0L
        val assembler =
            StreamingTimelineAssembler(48_000, 2_048) { block ->
                frames += block.size / 2
            }
        val block = FloatArray(2_048 * 2) { 0.5f }
        val segFrames = 2_048L * 234
        var start = 0L
        repeat(60) {
            assembler.beginSegment(start, segFrames)
            repeat(234) { assembler.acceptSegmentBlock(block) }
            assembler.endSegment()
            start += segFrames
        }
        assembler.finish(start)
        assertEquals(start, frames)
        assertEquals(start, assembler.emittedTimelineFrames)
        assertTrue(assembler.peakHeapBytes < 128 * 1024, "heap ${assembler.peakHeapBytes}")
    }

    // ----------------------------------------------------------------------
    // §3.3 SeekLeadInTrimmer + TimelineFrameClock
    // ----------------------------------------------------------------------
    @Test
    fun `seek lead in trimmer skips frames before the seek point`() {
        // Buffer already at/after the seek point: nothing to skip.
        assertEquals(
            0,
            SeekLeadInTrimmer.framesToSkip(
                bufferPtsUs = 1_000_000L,
                seekToUs = 1_000_000L,
                srcSampleRate = 48_000,
                decodedFrames = 1024,
            ),
        )
        assertEquals(
            0,
            SeekLeadInTrimmer.framesToSkip(2_000_000L, 1_000_000L, 48_000, 1024),
        )
        // 10 ms early at 48 kHz = 480 frames.
        assertEquals(
            480,
            SeekLeadInTrimmer.framesToSkip(990_000L, 1_000_000L, 48_000, 1024),
        )
        // Clamped to the decoded packet length.
        assertEquals(
            1024,
            SeekLeadInTrimmer.framesToSkip(0L, 10_000_000L, 48_000, 1024),
        )
        // Degenerate inputs never skip.
        assertEquals(0, SeekLeadInTrimmer.framesToSkip(0L, 1_000_000L, 48_000, 0))
        assertEquals(0, SeekLeadInTrimmer.framesToSkip(0L, 1_000_000L, 0, 1024))
    }

    @Test
    fun `timeline frame clock rounds to nearest frame`() {
        assertEquals(0L, TimelineFrameClock.usToFrame(0L, 48_000))
        assertEquals(0L, TimelineFrameClock.usToFrame(-5L, 48_000))
        assertEquals(48_000L, TimelineFrameClock.usToFrame(1_000_000L, 48_000))
        assertEquals(24_000L, TimelineFrameClock.usToFrame(500_000L, 48_000))
        assertEquals(0L, TimelineFrameClock.usToFrame(1_000_000L, 0))
        assertEquals(0L, TimelineFrameClock.segmentFrameCount(1_000L, 1_000L, 48_000))
        assertEquals(48_000L, TimelineFrameClock.segmentFrameCount(1_000_000L, 2_000_000L, 48_000))
    }

    // ----------------------------------------------------------------------
    // TASK-011B export audio-length defect: exact fed-frame count for 3.0 s
    // ----------------------------------------------------------------------
    @Test
    fun `three seconds at 44100 resamples to exactly 144000 frames at 48000`() {
        val resampler = StreamingLinearResampler(44_100, 48_000, 2)
        val sourceFrames = 132_300L // exactly 3.0 s at 44.1 kHz
        val chunkFrames = 1024
        var remaining = sourceFrames
        var produced = 0L
        while (remaining > 0) {
            val frames = minOf(remaining, chunkFrames.toLong()).toInt()
            resampler.acceptStereo(FloatArray(frames * 2) { 0.25f })
            remaining -= frames
            var out = resampler.drain(chunkFrames)
            while (out.isNotEmpty()) {
                produced += out.size / 2
                out = resampler.drain(chunkFrames)
            }
        }
        resampler.finish()
        produced += resampler.drainAll().size / 2
        assertEquals(144_000L, produced, "3.0 s at 48 kHz must be exactly 144000 frames")
        assertEquals(
            144_000L,
            TimelineFrameClock.rangeFrameCount(0L, 3_000_000L, 48_000),
        )
    }

    @Test
    fun `exact block counts for 3 seconds end with the partial block`() {
        val total = TimelineFrameClock.rangeFrameCount(0L, 3_000_000L, 48_000)
        assertEquals(144_000L, total)
        val blocks = TimelineFrameClock.blockFrameCounts(total, 2_048).toList()
        assertEquals(144_000L, blocks.sumOf { it.toLong() }, "blocks must sum to the exact frame count")
        assertEquals(71, blocks.size)
        assertEquals(640, blocks.last(), "final block is the 640-frame remainder, not a full block")
        assertTrue(blocks.dropLast(1).all { it == 2_048 })
        // Regression proof: the previous mixToPcmConsumer loop advanced by
        // truncated per-block µs (2048 frames = 42666 µs) and always rendered
        // a full block, feeding 71 * 2048 = 145408 frames for a 3.0 s range.
        var legacyStartUs = 0L
        var legacyFed = 0L
        while (legacyStartUs < 3_000_000L) {
            legacyFed += 2_048L
            legacyStartUs += 2_048L * 1_000_000L / 48_000L
        }
        assertEquals(145_408L, legacyFed, "legacy loop overshoot documented")
        // Empty and reversed ranges produce no blocks at all.
        assertEquals(0L, TimelineFrameClock.rangeFrameCount(3_000_000L, 0L, 48_000))
        assertTrue(TimelineFrameClock.blockFrameCounts(0L, 2_048).toList().isEmpty())
        assertEquals(3_000_000L, TimelineFrameClock.framesToUs(144_000L, 48_000))
    }
}
