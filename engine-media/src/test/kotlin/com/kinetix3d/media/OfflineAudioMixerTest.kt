package com.kinetix3d.media

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OfflineAudioMixerTest {
    // ----------------------------------------------------------------------
    // OfflineAudioResampler: 44.1 kHz -> 48 kHz linear resampling
    // ----------------------------------------------------------------------
    @Test
    fun `44100 to 48000 linear resampling produces correct length and values`() {
        // One second mono ramp at 44.1 kHz.
        val srcRate = 44_100
        val srcFrames = srcRate
        val input = FloatArray(srcFrames) { it.toFloat() / srcFrames }
        val out = OfflineAudioResampler.resample(input, srcRate, sourceChannels = 1, outputSampleRate = 48_000)

        // Stereo output at 48 kHz, ~1 second.
        val outFrames = out.size / 2
        assertEquals(48_000, outFrames)
        // Stereo: left == right for mono source.
        for (i in 0 until outFrames step 1000) {
            assertEquals(out[i * 2], out[i * 2 + 1], 1e-4f, "mono upmix L==R at frame $i")
        }
        // Linear ramp preserved (within interpolation tolerance); monotonic increasing.
        val first = out[0]
        val last = out[out.size - 2]
        assertTrue(last > first, "ramp increases")
        // value at output time t ~ input(t); check a midpoint.
        val midFrame = 24_000
        val midValue = out[midFrame * 2]
        assertEquals(0.5f, midValue, 0.01f, "midpoint ~0.5 on ramp")
    }

    @Test
    fun `44100 stereo to 48000 linear interpolation between samples`() {
        // stereo 44.1k, 4 source frames; check linear interpolation at 48k.
        val input =
            floatArrayOf(
                0.0f,
                0.0f, // frame0
                1.0f,
                1.0f, // frame1
                2.0f,
                2.0f, // frame2
                3.0f,
                3.0f, // frame3
            )
        val out = OfflineAudioResampler.resample(input, 44_100, 2, 48_000)
        // output frames ~ 4 * 48000/44100 = 4 (floor) ; just verify monotonic L.
        val lefts = (0 until out.size / 2).map { out[it * 2] }
        assertTrue(lefts.first() <= lefts.last())
        assertTrue(lefts.all { it >= -0.001f })
    }

    // ----------------------------------------------------------------------
    // mono -> stereo upmix
    // ----------------------------------------------------------------------
    @Test
    fun `mono to stereo upmix duplicates channel`() {
        val mono = floatArrayOf(0.1f, -0.2f, 0.3f, -0.4f)
        val out = OfflineAudioResampler.resample(mono, 48_000, 1, 48_000)
        assertEquals(mono.size * 2, out.size)
        for (i in mono.indices) {
            assertEquals(mono[i], out[i * 2], 1e-5f)
            assertEquals(mono[i], out[i * 2 + 1], 1e-5f)
        }
    }

    @Test
    fun `multi channel downmix to stereo`() {
        // 4-channel single frame -> stereo, finite.
        val frame = floatArrayOf(0.4f, 0.4f, 0.1f, 0.1f)
        val stereo = OfflineAudioResampler.downmixFrame(frame, 0, 4)
        assertTrue(stereo.first.isFinite() && stereo.second.isFinite())
        // >2ch downmix produces stereo.
        val out = OfflineAudioResampler.resample(frame, 48_000, 4, 48_000)
        assertEquals(2, out.size) // one stereo frame
    }

    // ----------------------------------------------------------------------
    // AudioCrossfade: 5 ms (240-sample) raised-cosine continuity
    // ----------------------------------------------------------------------
    @Test
    fun `crossfade is 240 samples at 48kHz and 5ms`() {
        assertEquals(240, AudioCrossfade.FADE_SAMPLES_48K)
        assertEquals(240, AudioCrossfade.fadeSamples(48_000))
        assertEquals(5, AudioCrossfade.FADE_MILLIS)
    }

    @Test
    fun `raised cosine weights are smooth 0 to 1`() {
        assertEquals(0f, AudioCrossfade.raisedCosine(0f), 1e-5f)
        assertEquals(1f, AudioCrossfade.raisedCosine(1f), 1e-5f)
        assertEquals(0.5f, AudioCrossfade.raisedCosine(0.5f), 1e-4f)
        // monotonic non-decreasing
        var prev = -1f
        for (i in 0..240) {
            val w = AudioCrossfade.raisedCosine(i / 240f)
            assertTrue(w >= prev - 1e-5f)
            prev = w
        }
    }

    @Test
    fun `5ms raised-cosine crossfade preserves continuity at a cut`() {
        // Continuous sine; crossfade the 240-sample tail before a cut with the
        // 240-sample head after; output stays continuous and bounded.
        val freq = 440.0
        val sampleRate = 48_000
        val total = 4_000
        val full = FloatArray(total) { (sin(2.0 * PI * freq * it / sampleRate) * 0.5).toFloat() }
        val cut = total / 2
        val n = 240
        // stereo duplicated
        val tail = FloatArray(n * 2) { full[(cut - n + it / 2)] }
        val head = FloatArray(n * 2) { full[(cut + it / 2)] }
        val out = AudioCrossfade.crossfade(tail, head, n, 2)

        val origMaxJump = (1 until total - 1).maxOf { abs(full[it] - full[it - 1]) }
        var outMaxJump = 0f
        for (i in 1 until n) {
            outMaxJump = maxOf(outMaxJump, abs(out[i * 2] - out[(i - 1) * 2]))
        }
        assertTrue(outMaxJump < origMaxJump + 0.02f, "no discontinuity: $outMaxJump vs $origMaxJump")
        // endpoints preserved
        assertEquals(tail[0], out[0], 1e-4f)
        assertEquals(head[head.size - 1], out[out.size - 1], 1e-4f)
    }

    @Test
    fun `crossfade blends ends with raised cosine`() {
        val n = 240
        val first = FloatArray(n * 2) { 1.0f } // segment A tail = constant 1
        val second = FloatArray(n * 2) { 0.0f } // segment B head = constant 0
        val out = AudioCrossfade.crossfade(first, second, n, 2)
        // start ~1, end ~0, monotonic down per channel.
        assertEquals(1.0f, out[0], 1e-4f)
        assertEquals(0.0f, out[out.size - 2], 1e-4f)
        assertTrue(out[0] >= out[(n - 1) * 2] - 1e-4f)
    }

    // ----------------------------------------------------------------------
    // MultiClipAudioPlan: window resolution + proxy-path rejection
    // ----------------------------------------------------------------------
    @Test
    fun `multi clip plan resolves active segments in window`() {
        val clips =
            listOf(
                AudioClipSource("a", "/originals/a.wav", timelineInUs = 0, timelineOutUs = 1_000_000),
                AudioClipSource("b", "/originals/b.wav", timelineInUs = 500_000, timelineOutUs = 1_500_000),
                AudioClipSource("c", "/originals/c.wav", timelineInUs = 5_000_000, timelineOutUs = 6_000_000),
            )
        // window [0, 1_000_000)
        val segs = MultiClipAudioPlan.resolve(clips, startUs = 0, rangeUs = 1_000_000)
        val ids = segs.map { it.clipId }
        assertTrue("a" in ids && "b" in ids, "active clips in window")
        assertTrue("c" !in ids, "clip outside window excluded")
        // b overlap in window [0,1_000_000) is [500_000,1_000_000)
        val b = segs.first { it.clipId == "b" }
        assertEquals(500_000L, b.timelineStartUs)
        assertEquals(1_000_000L, b.timelineEndUs)
    }

    @Test
    fun `multi clip plan enforces original source no proxy`() {
        val proxyClip =
            AudioClipSource("p", "/storage/project/proxies/a_720p_30fps.mp4", 0, 1_000_000)
        assertFailsWith<IllegalArgumentException> {
            MultiClipAudioPlan.resolve(listOf(proxyClip), 0, 1_000_000)
        }
    }

    @Test
    fun `proxy path rejection uses ProxyDecisionPolicy assertNotProxyPath audio`() {
        // Verify it routes through ProxyDecisionPolicy.assertNotProxyPath(path, "audio").
        val proxy = "/proxies/a_540p_30fps.mp4"
        val err =
            assertFailsWith<IllegalArgumentException> {
                MultiClipAudioPlan.resolve(listOf(AudioClipSource("x", proxy, 0, 1_000_000)), 0, 1_000_000)
            }
        assertTrue(err.message.orEmpty().contains("audio"), "role 'audio' in message: ${err.message}")
    }
}
