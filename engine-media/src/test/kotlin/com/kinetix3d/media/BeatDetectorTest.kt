package com.kinetix3d.media

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BeatDetectorTest {
    private val sampleRate = 44_100
    private val clickPeriodUs = 500_000L
    private val clickDurationUs = 10_000L
    private val clickSamples = (sampleRate * clickDurationUs / 1_000_000L).toInt()

    /** 8-second 120 BPM click track: 10 ms high-amplitude 1 kHz bursts every 500_000 us. */
    private fun clickTrack(
        durationSeconds: Int = 8,
        channels: Int = 1,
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

    @Test
    fun `synthetic 120 bpm click track detects accurate beats envelope and monotonic spacing`() {
        val (pcm, clickPtsUs) = clickTrack()
        val minSpacingMs = 250

        val result = BeatDetector.analyzePcm16(pcm, sampleRate, minSpacingMs = minSpacingMs)

        assertTrue(result.bpm in 118f..122f, "bpm=${result.bpm} beats=${result.beatPtsUs}")
        assertTrue(result.beatPtsUs.isNotEmpty())
        result.beatPtsUs.zipWithNext { a, b -> b - a }.forEach { gapUs ->
            assertTrue(gapUs > 0L, "not strictly increasing: ${result.beatPtsUs}")
            assertTrue(gapUs >= minSpacingMs * 1_000L, "minSpacing violated: gapUs=$gapUs")
        }
        // Probe every click that has full energy inside the analyzed stream.
        clickPtsUs.dropLast(1).forEach { clickPts ->
            val peak = result.envelope.sampleAt(clickPts)
            assertTrue(peak > 0.5f, "envelope at click $clickPts = $peak")
            val midGap = result.envelope.sampleAt(clickPts + clickPeriodUs / 2)
            assertTrue(midGap < 0.1f, "envelope mid-gap at $clickPts = $midGap")
        }
    }

    @Test
    fun `silent pcm returns empty analysis`() {
        val result = BeatDetector.analyzePcm16(ShortArray(sampleRate * 2), sampleRate)

        assertTrue(result.beatPtsUs.isEmpty())
        assertEquals(0f, result.bpm)
        assertEquals(0f, result.envelope.sampleAt(0L))
    }

    @Test
    fun `stereo click track keeps accuracy`() {
        val (pcm, _) = clickTrack(channels = 2)
        val result = BeatDetector.analyzePcm16(pcm, sampleRate, channels = 2)

        assertTrue(result.bpm in 118f..122f, "stereo bpm=${result.bpm} beats=${result.beatPtsUs}")
    }
}
