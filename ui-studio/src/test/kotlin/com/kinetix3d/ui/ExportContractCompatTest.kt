package com.kinetix3d.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backward-compatibility gate for the Phase 6C [ExportContract] extension:
 * every legacy constructor call must keep compiling with unchanged defaults.
 */
class ExportContractCompatTest {
    @Test
    fun `legacy seven arg export request compiles with defaults`() {
        val legacy =
            ExportRequest(
                "clip.mp4",
                0L,
                1_000_000L,
                1920,
                1080,
                30.0,
                listOf("blur"),
            )
        assertEquals("clip.mp4", legacy.sourcePath)
        assertEquals(0L, legacy.startUs)
        assertEquals(1_000_000L, legacy.durationUs)
        assertEquals(1920, legacy.width)
        assertEquals(1080, legacy.height)
        assertEquals(30.0, legacy.fps, 0.0001)
        assertEquals(listOf("blur"), legacy.effects)
        assertNull(legacy.overlayPath)
        assertEquals(0L, legacy.overlayPtsOffsetUs)
        assertEquals(12_000_000, legacy.bitRate)
        assertEquals(ExportFormat.MP4_H264, legacy.format)
        assertEquals(RateControlMode.VBR, legacy.rateControl)
        assertTrue(legacy.includeAudio)
        assertFalse(legacy.lowRamMode)
        assertNull(legacy.projectId)
    }

    @Test
    fun `legacy named request with explicit bitrate compiles`() {
        val legacy =
            ExportRequest(
                sourcePath = "clip.mp4",
                startUs = 100L,
                durationUs = 2_000_000L,
                width = 1280,
                height = 720,
                fps = 29.97,
                effects = emptyList(),
                overlayPath = "overlay.mov",
                overlayPtsOffsetUs = 33L,
                bitRate = 8_000_000,
            )
        assertEquals("overlay.mov", legacy.overlayPath)
        assertEquals(33L, legacy.overlayPtsOffsetUs)
        assertEquals(8_000_000, legacy.bitRate)
        assertEquals(ExportFormat.MP4_H264, legacy.format)
        assertEquals(RateControlMode.VBR, legacy.rateControl)
        assertTrue(legacy.includeAudio)
        assertFalse(legacy.lowRamMode)
        assertNull(legacy.projectId)
    }

    @Test
    fun `extended request carries every 6c field`() {
        val request =
            ExportRequest(
                sourcePath = "clip.mp4",
                startUs = 10L,
                durationUs = 20L,
                width = 3840,
                height = 2160,
                fps = 60.0,
                effects = listOf("composite"),
                overlayPath = "overlay.mov",
                overlayPtsOffsetUs = 5L,
                bitRate = 40_000_000,
                format = ExportFormat.MP4_AV1,
                rateControl = RateControlMode.CRF,
                includeAudio = false,
                lowRamMode = true,
                projectId = "proj-42",
            )
        assertEquals(ExportFormat.MP4_AV1, request.format)
        assertEquals(RateControlMode.CRF, request.rateControl)
        assertFalse(request.includeAudio)
        assertTrue(request.lowRamMode)
        assertEquals("proj-42", request.projectId)
        assertEquals(40_000_000, request.bitRate)
    }

    @Test
    fun `legacy running state compiles with defaults`() {
        val running = ExportState.Running(0.5f)
        assertEquals(0.5f, running.progress, 0.0001f)
        assertEquals(0, running.completedFrames)
        assertEquals(0, running.totalFrames)
        assertNull(running.etaSeconds)
        assertFalse(running.thermalWarning)
    }

    @Test
    fun `extended running state carries progress metrics`() {
        val running =
            ExportState.Running(
                progress = 0.25f,
                completedFrames = 90,
                totalFrames = 360,
                etaSeconds = 42,
                thermalWarning = true,
            )
        assertEquals(0.25f, running.progress, 0.0001f)
        assertEquals(90, running.completedFrames)
        assertEquals(360, running.totalFrames)
        assertEquals(42, running.etaSeconds)
        assertTrue(running.thermalWarning)
    }

    @Test
    fun `copy preserves 6c defaults`() {
        val running = ExportState.Running(0.5f).copy(progress = 0.75f)
        assertEquals(0.75f, running.progress, 0.0001f)
        assertEquals(0, running.completedFrames)
        assertNull(running.etaSeconds)

        val request =
            ExportRequest("a.mp4", 0L, 1L, 2, 2, 24.0, emptyList())
                .copy(sourcePath = "b.mp4")
        assertEquals("b.mp4", request.sourcePath)
        assertEquals(ExportFormat.MP4_H264, request.format)
        assertEquals(RateControlMode.VBR, request.rateControl)
    }

    @Test
    fun `export format enum preserves declared order`() {
        assertEquals(
            listOf(
                "MP4_H264",
                "MP4_HEVC",
                "MP4_AV1",
                "IMAGE_SEQUENCE_PNG",
                "IMAGE_SEQUENCE_WEBP",
                "GIF",
                "WAV_STEM",
            ),
            ExportFormat.entries.map { it.name },
        )
        assertEquals(listOf("VBR", "CBR", "CRF"), RateControlMode.entries.map { it.name })
    }

    @Test
    fun `export state hierarchy stays complete`() {
        val states: List<ExportState> =
            listOf(
                ExportState.Idle,
                ExportState.Running(0f),
                ExportState.Success("content://export/1", 12),
                ExportState.Failure("boom"),
                ExportState.Cancelled,
            )
        assertEquals(5, states.size)
        assertEquals(ExportState.Idle, ExportState.Idle)
        assertEquals(ExportState.Cancelled, ExportState.Cancelled)
        val success = states[2] as ExportState.Success
        assertEquals("content://export/1", success.uri)
        assertEquals(12, success.frames)
        val failure = states[3] as ExportState.Failure
        assertEquals("boom", failure.message)
    }
}
