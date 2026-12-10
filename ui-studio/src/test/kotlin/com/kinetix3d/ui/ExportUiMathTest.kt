package com.kinetix3d.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportUiMathTest {
    @Test
    fun `mp4 size estimate scales with duration and total bitrate`() {
        val tenSeconds =
            estimateFileSizeBytes(
                durationUs = 10_000_000L,
                videoBitRate = 8_000_000,
                audioBitRate = 192_000,
                format = ExportFormat.MP4_H264,
                width = 1920,
                height = 1080,
                fps = 30.0,
            )
        // (8_000_000 + 192_000) bit/s * 10 s / 8 = 10_240_000 bytes.
        assertEquals(10_240_000L, tenSeconds)
        assertEquals(
            5_360_000L,
            estimateFileSizeBytes(10_000_000L, 4_096_000, 192_000, ExportFormat.MP4_HEVC, 1920, 1080, 30.0),
        )
        assertEquals(
            3_990_000L,
            estimateFileSizeBytes(10_000_000L, 3_000_000, 192_000, ExportFormat.MP4_AV1, 1920, 1080, 30.0),
        )
    }

    @Test
    fun `mp4 estimate clamps degenerate input to zero`() {
        assertEquals(0L, estimateFileSizeBytes(0L, 8_000_000, 192_000, ExportFormat.MP4_H264, 1920, 1080, 30.0))
        assertEquals(
            0L,
            estimateFileSizeBytes(-1L, 8_000_000, 192_000, ExportFormat.MP4_H264, 1920, 1080, 30.0),
        )
        assertEquals(0L, estimateFileSizeBytes(1_000_000L, 0, 0, ExportFormat.MP4_H264, 1920, 1080, 30.0))
    }

    @Test
    fun `image sequence estimates use frame count and pixels`() {
        // 1280x720 @ 30 fps for 1 s = 30 frames * 921_600 px * 0.5 B/px.
        assertEquals(
            13_824_000L,
            estimateFileSizeBytes(1_000_000L, 0, 0, ExportFormat.IMAGE_SEQUENCE_PNG, 1280, 720, 30.0),
        )
        assertEquals(
            4_147_200L,
            estimateFileSizeBytes(1_000_000L, 0, 0, ExportFormat.IMAGE_SEQUENCE_WEBP, 1280, 720, 30.0),
        )
        // GIF: 30 frames * 921_600 px * 0.08 B/px.
        assertEquals(
            2_211_840L,
            estimateFileSizeBytes(1_000_000L, 0, 0, ExportFormat.GIF, 1280, 720, 30.0),
        )
    }

    @Test
    fun `image sequence floors at one frame`() {
        assertEquals(
            460_800L,
            estimateFileSizeBytes(1_000L, 0, 0, ExportFormat.IMAGE_SEQUENCE_PNG, 1280, 720, 30.0),
        )
    }

    @Test
    fun `wav stem is audio only at 48k stereo 16-bit rate`() {
        assertEquals(1_536_000L, WAV_48K_STEREO_16BIT_RATE)
        assertEquals(
            1_920_000L,
            estimateFileSizeBytes(10_000_000L, 9_999_999, 1_411_200, ExportFormat.WAV_STEM, 0, 0, 30.0),
        )
        assertEquals(
            1_920_000L,
            estimateFileSizeBytes(10_000_000L, 9_999_999, 0, ExportFormat.WAV_STEM, 0, 0, 30.0),
        )
    }

    @Test
    fun `aspect aware resolution presets`() {
        val p916 = exportResolutionPresetsFor(CanvasAspectPreset.RATIO_9_16)
        assertEquals(1080 to 1920, p916[1].width to p916[1].height)
        assertEquals(2160 to 3840, p916[2].width to p916[2].height)
        val p11 = exportResolutionPresetsFor(CanvasAspectPreset.RATIO_1_1)
        assertEquals(1080 to 1080, p11[1].width to p11[1].height)
        val p45 = exportResolutionPresetsFor(CanvasAspectPreset.RATIO_4_5)
        assertEquals(1080 to 1350, p45[1].width to p45[1].height)
        assertEquals(ExportResolutionPresets, exportResolutionPresetsFor(CanvasAspectPreset.RATIO_16_9))
    }

    @Test
    fun `export space guard requires headroom plus floor`() {
        assertTrue(hasEnoughExportSpace(1_000_000_000L, 100_000_000L))
        assertFalse(hasEnoughExportSpace(60_000_000L, 100_000_000L))
        assertFalse(hasEnoughExportSpace(0L, 0L))
    }

    @Test
    fun `frame count uses fps and is empty safe`() {
        assertEquals(30, estimateFrameCount(1_000_000L, 30.0))
        assertEquals(30, estimateFrameCount(1_000_000L, 29.97))
        assertEquals(0, estimateFrameCount(0L, 30.0))
        assertEquals(0, estimateFrameCount(1_000_000L, 0.0))
        assertEquals(0, estimateFrameCount(1_000_000L, Double.NaN))
    }

    @Test
    fun `formatFileSize uses binary units`() {
        assertEquals("0 B", formatFileSize(0L))
        assertEquals("0 B", formatFileSize(-42L))
        assertEquals("512 B", formatFileSize(512L))
        assertEquals("1.5 KB", formatFileSize(1536L))
        assertEquals("11.9 MB", formatFileSize(12_500_000L))
        assertEquals("1.25 GB", formatFileSize(1_342_177_280L))
    }

    @Test
    fun `formatEta renders tabular timecode strings`() {
        assertEquals("--:--", formatEta(null))
        assertEquals("--:--", formatEta(-1))
        assertEquals("0:00", formatEta(0))
        assertEquals("0:42", formatEta(42))
        assertEquals("1:01", formatEta(61))
        assertEquals("59:59", formatEta(3599))
        assertEquals("1:00:00", formatEta(3600))
        assertEquals("1:01:01", formatEta(3661))
    }

    @Test
    fun `device tier splits at four gigabytes`() {
        assertEquals(ExportDeviceTier.TIER_3_2GB, exportDeviceTier(2_048))
        assertEquals(ExportDeviceTier.TIER_3_2GB, exportDeviceTier(4_095))
        assertEquals(ExportDeviceTier.TIER_1_8GB, exportDeviceTier(4_096))
        assertEquals(ExportDeviceTier.TIER_1_8GB, exportDeviceTier(8_192))
    }

    @Test
    fun `tier 3 caps 4k60 to 720p30 and six megabit`() {
        val cap = recommendSafeExportCap(2_048, 3840, 2160, 60, 60_000_000, ExportFormat.MP4_H264)
        assertEquals(ExportCap(1280, 720, 30, 6_000_000), cap)
    }

    @Test
    fun `eight gigabyte phone keeps 4k60`() {
        val cap = recommendSafeExportCap(8_192, 3840, 2160, 60, 60_000_000, ExportFormat.MP4_H264)
        assertEquals(ExportCap(3840, 2160, 60, 60_000_000), cap)
    }

    @Test
    fun `requested values below the cap are preserved`() {
        val cap = recommendSafeExportCap(8_192, 1920, 1080, 30, 12_000_000, ExportFormat.MP4_H264)
        assertEquals(ExportCap(1920, 1080, 30, 12_000_000), cap)
    }

    @Test
    fun `tier 3 portrait is fitted preserving aspect ratio`() {
        val cap = recommendSafeExportCap(2_048, 1080, 1920, 30, 6_000_000, ExportFormat.MP4_H264)
        assertEquals(404, cap.maxWidth)
        assertEquals(720, cap.maxHeight)
    }

    @Test
    fun `gif stays 720p24 on every tier`() {
        assertEquals(
            ExportCap(1280, 720, 24, 60_000_000),
            recommendSafeExportCap(8_192, 3840, 2160, 60, 60_000_000, ExportFormat.GIF),
        )
        assertEquals(
            ExportCap(1280, 720, 24, 6_000_000),
            recommendSafeExportCap(2_048, 3840, 2160, 60, 60_000_000, ExportFormat.GIF),
        )
    }

    @Test
    fun `audio stem has no video dimensions`() {
        val cap = recommendSafeExportCap(2_048, 1920, 1080, 30, 1_411_200, ExportFormat.WAV_STEM)
        assertEquals(0, cap.maxWidth)
        assertEquals(0, cap.maxHeight)
        assertEquals(1_411_200, cap.maxBitRate)
    }

    @Test
    fun `fitWithinBounds preserves aspect and even alignment`() {
        assertEquals(1920 to 1080, fitWithinBounds(1920, 1080, 3840, 2160))
        assertEquals(40 to 20, fitWithinBounds(100, 50, 40, 40))
        assertEquals(1280 to 720, fitWithinBounds(3840, 2160, 1280, 720))
    }

    @Test
    fun `format helpers classify every export format`() {
        assertTrue(ExportFormat.MP4_H264.isVideoFormat)
        assertTrue(ExportFormat.MP4_HEVC.isVideoFormat)
        assertTrue(ExportFormat.MP4_AV1.isVideoFormat)
        assertFalse(ExportFormat.GIF.isVideoFormat)
        assertTrue(ExportFormat.IMAGE_SEQUENCE_PNG.isImageSequence)
        assertTrue(ExportFormat.IMAGE_SEQUENCE_WEBP.isImageSequence)
        assertTrue(ExportFormat.WAV_STEM.isAudioOnly)
        assertTrue(ExportFormat.MP4_H264.supportsAudio)
        assertFalse(ExportFormat.GIF.supportsAudio)
        assertTrue(ExportFormat.WAV_STEM.supportsAudio)
        assertEquals("mp4", exportFormatExtension(ExportFormat.MP4_AV1))
        assertEquals("png", exportFormatExtension(ExportFormat.IMAGE_SEQUENCE_PNG))
        assertEquals("webp", exportFormatExtension(ExportFormat.IMAGE_SEQUENCE_WEBP))
        assertEquals("gif", exportFormatExtension(ExportFormat.GIF))
        assertEquals("wav", exportFormatExtension(ExportFormat.WAV_STEM))
        assertEquals("MP4 · H.264", exportFormatLabel(ExportFormat.MP4_H264))
        assertEquals("PNG Seq", exportFormatLabel(ExportFormat.IMAGE_SEQUENCE_PNG))
        assertEquals("WAV Stem", exportFormatLabel(ExportFormat.WAV_STEM))
    }

    @Test
    fun `resolution and fps presets match the export contract`() {
        assertEquals(listOf("720p", "1080p", "4K"), ExportResolutionPresets.map { it.label })
        assertEquals(
            listOf(1280 to 720, 1920 to 1080, 3840 to 2160),
            ExportResolutionPresets.map {
                it.width to
                    it.height
            },
        )
        assertEquals(listOf(24, 30, 60), ExportFpsPresets)
    }
}
