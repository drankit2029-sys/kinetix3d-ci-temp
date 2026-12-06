package com.kinetix3d.render.export

import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.MaxResFps
import com.kinetix3d.model.VideoMime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportCodecSelectorTest {
    private val tier3 =
        DeviceCapabilityProfile(
            tier = HardwareTier.TIER_3,
            maxHwDecoders = 2,
            supportsRgba16f = false,
            supportsAhbZeroCopy = false,
            maxTextureSize = 4096,
            safeVramBudgetMb = 18,
            decodeMatrix = mapOf(VideoMime.H264 to MaxResFps(1920, 1080, 30.0)),
            encodeMatrix = mapOf(VideoMime.H264 to MaxResFps(1280, 720, 30.0)),
            glesMajor = 3,
            glesMinor = 0,
            largeMemoryClassMb = 192,
        )

    private val eightGb =
        DeviceCapabilityProfile(
            tier = HardwareTier.TIER_1,
            maxHwDecoders = 8,
            supportsRgba16f = true,
            supportsAhbZeroCopy = true,
            maxTextureSize = 16384,
            safeVramBudgetMb = 32,
            decodeMatrix = mapOf(VideoMime.HEVC to MaxResFps(3840, 2160, 60.0)),
            encodeMatrix = mapOf(VideoMime.HEVC to MaxResFps(3840, 2160, 60.0)),
            glesMajor = 3,
            glesMinor = 2,
            largeMemoryClassMb = 8192,
        )

    @Test
    fun `av1 mime is the literal video av01`() {
        // NEVER MediaFormat.MIMETYPE_VIDEO_AV1 (API 29) on minSdk 26.
        assertEquals("video/av01", ExportVideoCodec.AV1.mimeType)
        assertEquals("video/av01", ExportVideoCodec.AV1_MIME)
        assertEquals(ExportVideoCodec.AV1, ExportVideoCodec.fromMime("video/av01"))
        assertEquals("video/avc", ExportVideoCodec.H264.mimeType)
        assertEquals("video/hevc", ExportVideoCodec.HEVC.mimeType)
    }

    @Test
    fun `tier3 and low ram clamp to 720p30`() {
        val ceiling = ExportCodecSelector.resolutionCeiling(tier3)
        assertEquals(1280, ceiling.maxWidth)
        assertEquals(720, ceiling.maxHeight)
        assertEquals(30.0, ceiling.maxFps)
        assertEquals(8_000_000, ceiling.maxBitrate)

        val (w, h) = ExportCodecSelector.clampResolution(3840, 2160, ceiling)
        assertEquals(1280, w)
        assertEquals(720, h)

        val choice =
            ExportCodecSelector.select(
                ExportCodecRequest(3840, 2160, 60.0, tier3, targetBitrate = 20_000_000),
                probe = { _, _, _, _, _, _, _ -> true },
            )
        assertEquals(1280, choice.width)
        assertEquals(720, choice.height)
        assertEquals(30.0, choice.fps)
        assertTrue(choice.bitrate <= 8_000_000)
        assertEquals(HardwareTier.TIER_3, choice.tier)
        assertFalse(choice.originalSourceResolution)
    }

    @Test
    fun `eight gb phone allows 4k60`() {
        val ceiling = ExportCodecSelector.resolutionCeiling(eightGb)
        assertEquals(3840, ceiling.maxWidth)
        assertEquals(2160, ceiling.maxHeight)
        assertEquals(60.0, ceiling.maxFps)

        val (w, h) = ExportCodecSelector.clampResolution(3840, 2160, ceiling)
        assertEquals(3840, w)
        assertEquals(2160, h)

        val choice =
            ExportCodecSelector.select(
                ExportCodecRequest(3840, 2160, 60.0, eightGb),
                probe = { _, _, _, _, _, _, _ -> true },
            )
        assertEquals(3840, choice.width)
        assertEquals(2160, choice.height)
        assertEquals(60.0, choice.fps)
        assertTrue(choice.originalSourceResolution)
    }

    @Test
    fun `clamp never upscales and preserves aspect`() {
        val ceiling = ExportCodecSelector.resolutionCeiling(tier3)
        val (w, h) = ExportCodecSelector.clampResolution(640, 360, ceiling)
        assertEquals(640, w)
        assertEquals(360, h)
        val (w2, h2) = ExportCodecSelector.clampResolution(1920, 1080, ceiling)
        assertEquals(1280, w2)
        assertEquals(720, h2)
        // Even alignment.
        assertEquals(0, w2 % 2)
        assertEquals(0, h2 % 2)
    }

    @Test
    fun `codec order is h264 first then hevc then av1`() {
        val request = ExportCodecRequest(1920, 1080, 30.0, eightGb)
        assertEquals(
            listOf(ExportVideoCodec.H264, ExportVideoCodec.HEVC, ExportVideoCodec.AV1),
            ExportCodecSelector.codecOrder(request),
        )
        assertEquals(
            listOf(ExportVideoCodec.HEVC),
            ExportCodecSelector.codecOrder(request.copy(preferredCodec = ExportVideoCodec.HEVC)),
        )
        assertEquals(
            listOf(ExportVideoCodec.H264),
            ExportCodecSelector.codecOrder(request.copy(allowHevc = false, allowAv1 = false)),
        )
    }

    @Test
    fun `ladder walks crf cbr vbr and a safe rung`() {
        val h264 = ExportCodecSelector.ladder(ExportVideoCodec.H264)
        assertTrue(h264.any { it.rateControl == RateControlMode.CRF })
        assertTrue(h264.any { it.rateControl == RateControlMode.CBR })
        assertTrue(h264.any { it.rateControl == RateControlMode.VBR })
        assertEquals("vbr-safe/1", h264.last().label)
        // Every codec has a ladder.
        ExportVideoCodec.entries.forEach { assertTrue(ExportCodecSelector.ladder(it).isNotEmpty()) }
    }

    @Test
    fun `rate control maps to platform bitrate modes`() {
        assertEquals(1, RateControlMode.VBR.androidBitrateMode)
        assertEquals(2, RateControlMode.CBR.androidBitrateMode)
        assertEquals(0, RateControlMode.CRF.androidBitrateMode)
    }

    @Test
    fun `selection falls back to h264 when nothing is supported`() {
        val choice =
            ExportCodecSelector.select(
                ExportCodecRequest(1920, 1080, 30.0, tier3),
                probe = { _, _, _, _, _, _, _ -> false },
            )
        assertEquals(ExportVideoCodec.H264, choice.codec)
        assertEquals(RateControlMode.VBR, choice.rateControl)
        assertTrue(choice.rungLabel.startsWith("vbr-fallback"))
    }

    @Test
    fun `selection picks the first supported rung and honors av1 preference`() {
        val requested = ArrayList<Pair<String, RateControlMode>>()
        val choice =
            ExportCodecSelector.select(
                ExportCodecRequest(1280, 720, 30.0, eightGb, preferredCodec = ExportVideoCodec.AV1),
                probe = { mime, _, _, _, _, _, rc ->
                    requested.add(mime to rc)
                    mime == "video/av01" && rc == RateControlMode.CBR
                },
            )
        assertEquals(ExportVideoCodec.AV1, choice.codec)
        assertEquals("video/av01", choice.mimeType)
        assertEquals(RateControlMode.CBR, choice.rateControl)
        assertTrue(requested.all { it.first == "video/av01" })
    }
}
