/*
 * Kinetix3D Studio — ui-studio
 * Export request/state contract shared by the studio UI and the app's
 * ExportForegroundService.
 *
 * Phase 6C extends the contract strictly backward-compatibly: every new
 * parameter is defaulted and trailing, so legacy positional/named callers
 * (ExportRequest 7-arg, ExportState.Running(0.5f)) keep compiling unchanged.
 */

package com.kinetix3d.ui

/** Container/codec chosen for an export job. */
enum class ExportFormat {
    MP4_H264,
    MP4_HEVC,
    MP4_AV1,
    IMAGE_SEQUENCE_PNG,
    IMAGE_SEQUENCE_WEBP,
    GIF,
    WAV_STEM,
}

/** Encoder rate-control strategy. */
enum class RateControlMode {
    VBR,
    CBR,
    CRF,
}

data class ExportRequest(
    val sourcePath: String,
    val startUs: Long,
    val durationUs: Long,
    val width: Int,
    val height: Int,
    val fps: Double,
    val effects: List<String>,
    val overlayPath: String? = null,
    val overlayPtsOffsetUs: Long = 0L,
    val bitRate: Int = 12_000_000,
    val format: ExportFormat = ExportFormat.MP4_H264,
    val rateControl: RateControlMode = RateControlMode.VBR,
    val includeAudio: Boolean = true,
    val lowRamMode: Boolean = false,
    val projectId: String? = null,
    val projectSnapshotPath: String? = null,
    val inOutRangeEnabled: Boolean = false,
    val webpLossless: Boolean = false,
)

sealed interface ExportState {
    data object Idle : ExportState

    data class Running(
        val progress: Float,
        val completedFrames: Int = 0,
        val totalFrames: Int = 0,
        val etaSeconds: Int? = null,
        val thermalWarning: Boolean = false,
        val thermalNotice: String? = null,
    ) : ExportState

    data class Success(
        val uri: String,
        val frames: Int,
    ) : ExportState

    data class Failure(
        val message: String,
    ) : ExportState

    data object Cancelled : ExportState
}
