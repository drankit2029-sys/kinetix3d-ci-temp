/*
 * Kinetix3D Studio — engine-render
 * Android `MediaCodecList`-backed [EncoderProbe]. NewApi-Safe for minSdk 26:
 * every referenced platform constant that is API > 26 is a literal int, and
 * API-28 `BITRATE_MODE_CQ` is runtime-gated on `Build.VERSION.SDK_INT`.
 */

package com.kinetix3d.render.export

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * Probes hardware/software encoders via [MediaCodecList]. H.264 `video/avc`,
 * HEVC `video/hevc`, AV1 `video/av01` (literal; NOT `MediaFormat.MIMETYPE_VIDEO_AV1`).
 */
class AndroidEncoderProbe(
    private val codecList: MediaCodecList = MediaCodecList(MediaCodecList.ALL_CODECS),
) : EncoderProbe {
    override fun isSupported(
        mimeType: String,
        width: Int,
        height: Int,
        fps: Double,
        bitrate: Int,
        profile: Int,
        rateControl: RateControlMode,
    ): Boolean {
        // Normalize AV1 alias to our canonical literal.
        val canonicalMime =
            if (mimeType.equals(
                    "video/av01",
                    ignoreCase = true,
                )
            ) {
                ExportVideoCodec.AV1_MIME
            } else {
                mimeType
            }
        val infos = runCatching { codecList.codecInfos }.getOrDefault(emptyArray())
        for (info in infos) {
            if (!info.isEncoder) continue
            val types = runCatching { info.supportedTypes }.getOrDefault(emptyArray())
            if (types.none { it.equals(canonicalMime, ignoreCase = true) }) continue
            val caps = runCatching { info.getCapabilitiesForType(canonicalMime) }.getOrNull() ?: continue
            val video = caps.videoCapabilities ?: continue
            val sizeRateOk =
                runCatching { video.areSizeAndRateSupported(width, height, fps) }.getOrDefault(false) ||
                    runCatching { video.isSizeSupported(width, height) }.getOrDefault(false)
            if (!sizeRateOk) continue
            // Bitrate within encoder range.
            val bitrateOk =
                runCatching {
                    val range = video.bitrateRange
                    bitrate in range.lower..range.upper
                }.getOrDefault(true)
            if (!bitrateOk) continue
            // Profile support (0 = unspecified always ok).
            if (profile != ExportCodecSelector.Profiles.LEVEL_UNSPECIFIED && profile >= 0) {
                val profiles = caps.profileLevels.map { it.profile }.toSet()
                if (profiles.isNotEmpty() && profile !in profiles) continue
            }
            // Rate-control mode support. CQ (CRF) is API 28.
            val encoderCaps = caps.encoderCapabilities
            if (encoderCaps != null) {
                val mode = rateControl.androidBitrateMode
                if (mode == RateControlMode.BITRATE_MODE_CQ && Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    continue
                }
                val rcOk = runCatching { encoderCaps.isBitrateModeSupported(mode) }.getOrDefault(true)
                if (!rcOk) continue
            }
            // Surface input for hardware export rendering.
            val surfaceOk = caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            if (!surfaceOk && canonicalMime != MediaFormat.MIMETYPE_AUDIO_AAC) continue
            return true
        }
        return false
    }
}
