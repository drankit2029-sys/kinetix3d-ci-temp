package com.kinetix3d.media

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamingBeatAnalyzerTest {
    private val sampleRate = 48_000
    private val clickPeriodUs = 500_000L
    private val clickDurationUs = 10_000L
    private val clickSamples = (sampleRate * clickDurationUs / 1_000_000L).toInt()

    /** 8-second 120 BPM click track: 10 ms 1 kHz bursts every 500_000 us. */
    private fun clickTrack(
        durationSeconds: Int = 8,
        channels: Int = 2,
    ): Pair<ShortArray, List<Long>> {
        val totalSamples = sampleRate * durationSeconds
        val pcm = ShortArray(totalSamples * channels)
        val clickPtsUs = mutableListOf<Long>()
        var clickPts = 0L
        val totalDurationUs = durationSeconds * 1_000_000L
        while (clickPts < totalDurationUs) {
            clickPtsUs.add(clickPts)
            val startSample = (clickPts * sampleRate / 1_000_000L).toInt()
            for (i in 0 until clickSamples) {
                val sampleIndex = startSample + i
                if (sampleIndex >= totalSamples) break
                val t = i.toDouble() / sampleRate
                val value = (Short.MAX_VALUE * 0.9 * sin(2.0 * PI * 1000.0 * t)).toInt().toShort()
                for (c in 0 until channels) pcm[sampleIndex * channels + c] = value
            }
            clickPts += clickPeriodUs
        }
        return pcm to clickPtsUs
    }

    /** Feeds [pcm] in irregular [chunkShorts]-element slices (splits stereo frames on purpose). */
    private fun feedInChunks(
        acc: StreamingBeatAccumulator,
        pcm: ShortArray,
        chunkShorts: Int = 731,
    ) {
        var offset = 0
        while (offset < pcm.size) {
            val count = minOf(chunkShorts, pcm.size - offset)
            acc.feedInterleavedPcm16(pcm.copyOfRange(offset, offset + count), count)
            offset += count
        }
    }

    private fun sineTrack(
        frequencyHz: Double,
        durationSeconds: Int = 2,
    ): ShortArray {
        val totalSamples = sampleRate * durationSeconds
        val pcm = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            pcm[i] = (Short.MAX_VALUE * 0.8 * sin(2.0 * PI * frequencyHz * t)).toInt().toShort()
        }
        return pcm
    }

    private fun meanAfterTransient(envelope: AudioEnvelope): Float {
        val values = envelope.values
        if (values.isEmpty()) return 0f
        val from = minOf(20, values.size - 1)
        var sum = 0f
        for (i in from until values.size) sum += values[i]
        return sum / (values.size - from)
    }

    @Test
    fun `120 bpm click track in irregular 731 chunks detects beats within 25ms`() {
        val (pcm, clickPtsUs) = clickTrack(channels = 2)
        val acc = StreamingBeatAccumulator(sampleRate, channelCount = 2)
        feedInChunks(acc, pcm, chunkShorts = 731)

        val result = acc.finish(sensitivity = 0.5f, minSpacingMs = 250)

        assertTrue(result.hasAudioTrack)
        assertTrue(result.bpm in 117f..123f, "bpm=${result.bpm} beats=${result.beatPtsUs}")
        assertTrue(result.beatPtsUs.isNotEmpty())
        result.beatPtsUs.zipWithNext { a, b -> b - a }.forEach { gapUs ->
            assertTrue(gapUs > 0L, "not strictly increasing: ${result.beatPtsUs}")
            assertTrue(gapUs >= 250_000L, "minSpacing violated: gapUs=$gapUs beats=${result.beatPtsUs}")
        }
        clickPtsUs.forEach { clickPts ->
            val nearest = result.beatPtsUs.minOf { kotlin.math.abs(it - clickPts) }
            assertTrue(
                nearest <= 25_000L,
                "click at $clickPts nearest beat off by $nearest us beats=${result.beatPtsUs}",
            )
        }
    }

    @Test
    fun `higher sensitivity detects at least as many beats`() {
        val (pcm, _) = clickTrack(channels = 2)
        val acc = StreamingBeatAccumulator(sampleRate, channelCount = 2)
        feedInChunks(acc, pcm, chunkShorts = 731)

        val low = acc.finish(sensitivity = 0.1f, minSpacingMs = 250).beatPtsUs.size
        val high = acc.finish(sensitivity = 0.9f, minSpacingMs = 250).beatPtsUs.size

        assertTrue(high >= low, "high=$high low=$low")
    }

    @Test
    fun `10 minute stream processes with fixed ring and zero envelopes`() {
        // Silence is fed from one reused chunk: the input stream itself is
        // never retained; only the fixed FRAME_SIZE rings + per-hop stats grow.
        val acc = StreamingBeatAccumulator(sampleRate, channelCount = 2)
        val chunk = ShortArray(4096 * 2)
        val totalFrames = sampleRate * 600L
        var fedFrames = 0L
        while (fedFrames < totalFrames) {
            val framesNow = minOf(chunk.size / 2, (totalFrames - fedFrames).toInt())
            acc.feedInterleavedPcm16(chunk, framesNow * 2)
            fedFrames += framesNow
        }

        val result = acc.finish()
        val expectedHops =
            1 + ((totalFrames - StreamingBeatAccumulator.FRAME_SIZE) / StreamingBeatAccumulator.HOP_SIZE)
        assertEquals(totalFrames, acc.totalMonoSamples)
        assertEquals(expectedHops.toInt(), result.envelope.values.size)
        assertTrue(result.beatPtsUs.isEmpty())
        assertEquals(0f, result.bpm)
        assertTrue(result.envelope.values.all { it == 0f })
        assertTrue(
            result.threeBandEnvelope.bass.values
                .all { it == 0f },
        )
        assertTrue(
            result.threeBandEnvelope.mid.values
                .all { it == 0f },
        )
        assertTrue(
            result.threeBandEnvelope.high.values
                .all { it == 0f },
        )
    }

    @Test
    fun `3 band envelopes separate bass mid and high sines`() {
        fun bandMeans(frequencyHz: Double): Triple<Float, Float, Float> {
            val acc = StreamingBeatAccumulator(sampleRate, channelCount = 1)
            feedInChunks(acc, sineTrack(frequencyHz), chunkShorts = 4096)
            val bands = acc.finish().threeBandEnvelope
            return Triple(
                meanAfterTransient(bands.bass),
                meanAfterTransient(bands.mid),
                meanAfterTransient(bands.high),
            )
        }

        val (bass100, mid100, high100) = bandMeans(100.0)
        assertTrue(bass100 > 2f * mid100, "100Hz bass=$bass100 mid=$mid100 high=$high100")
        assertTrue(bass100 > 2f * high100, "100Hz bass=$bass100 mid=$mid100 high=$high100")

        val (bass1k, mid1k, high1k) = bandMeans(1_000.0)
        assertTrue(mid1k > 2f * bass1k, "1kHz bass=$bass1k mid=$mid1k high=$high1k")
        assertTrue(mid1k > 2f * high1k, "1kHz bass=$bass1k mid=$mid1k high=$high1k")

        val (bass8k, mid8k, high8k) = bandMeans(8_000.0)
        assertTrue(high8k > 2f * bass8k, "8kHz bass=$bass8k mid=$mid8k high=$high8k")
        assertTrue(high8k > 2f * mid8k, "8kHz bass=$bass8k mid=$mid8k high=$high8k")
    }

    @Test
    fun `silent and empty inputs return empties without throwing`() {
        val silentAcc = StreamingBeatAccumulator(sampleRate, channelCount = 2)
        feedInChunks(silentAcc, ShortArray(sampleRate * 2 * 2), chunkShorts = 731)
        val silent = silentAcc.finish()
        assertTrue(silent.beatPtsUs.isEmpty())
        assertEquals(0f, silent.bpm)
        assertEquals(0f, silent.envelope.sampleAt(0L))
        assertTrue(silent.envelope.values.all { it == 0f })
        assertTrue(
            silent.threeBandEnvelope.bass.values
                .all { it == 0f },
        )

        val empty = StreamingBeatAccumulator(sampleRate, channelCount = 2).finish()
        assertTrue(empty.beatPtsUs.isEmpty())
        assertEquals(0f, empty.bpm)
        assertTrue(empty.envelope.values.isEmpty())
        assertTrue(!empty.hasAudioTrack)
    }

    @Test
    fun `malformed rate and channels are clamped instead of throwing`() {
        val acc = StreamingBeatAccumulator(sampleRate = 0, channelCount = 0)
        assertEquals(8_000, acc.safeSampleRate)
        assertEquals(1, acc.safeChannelCount)

        acc.feedInterleavedPcm16(ShortArray(16_000) { 1_000 })
        val result = acc.finish()
        assertTrue(result.hasAudioTrack)
        assertEquals(64_000L, result.envelope.hopUs)
    }
}
