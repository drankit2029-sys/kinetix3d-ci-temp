/*
 * Kinetix3D Studio — :engine-media
 * Thermal throttling policy for exports (TASK-007H, Phase 7B).
 *
 * Pure JVM — zero android.* imports. Android's PowerManager.THERMAL_STATUS_*
 * integer codes are mapped here by value so the policy is unit-testable
 * without a device; AndroidThermalMonitor is the thin API 29+ bridge.
 */

package com.kinetix3d.media

enum class ThermalLevel {
    NONE,
    LIGHT,
    MODERATE,
    SEVERE,
    CRITICAL,
    EMERGENCY,
    SHUTDOWN,
}

data class ExportThermalProfile(
    val level: ThermalLevel,
    val targetFpsCap: Int,
    val resolutionScale: Float,
    val bitrateScale: Float,
    val shouldPauseExport: Boolean,
    val userNotice: String?,
    val interFrameDelayMs: Long = 0L,
    val thermalWarning: Boolean = false,
)

data class PreviewThermalProfile(
    val level: ThermalLevel,
    val previewScaleMultiplier: Float,
    val showAmberBadge: Boolean,
    val badgeLabel: String?,
)

object ThermalThrottlePolicy {
    fun fromStatusName(statusName: String): ThermalLevel =
        ThermalLevel.entries.firstOrNull { it.name.equals(statusName, ignoreCase = true) }
            ?: ThermalLevel.NONE

    /**
     * Preview (live viewport) step-down for [level]: NONE/LIGHT keep full
     * scale, MODERATE previews at 0.75x, and SEVERE-and-above preview at
     * 0.5x. The amber badge is shown from MODERATE upwards; its label uses
     * tabular numerals in Compose so multiplier updates do not jitter.
     */
    fun previewProfileFor(level: ThermalLevel): PreviewThermalProfile =
        when (level) {
            ThermalLevel.NONE, ThermalLevel.LIGHT -> {
                PreviewThermalProfile(
                    level = level,
                    previewScaleMultiplier = 1.0f,
                    showAmberBadge = false,
                    badgeLabel = null,
                )
            }

            ThermalLevel.MODERATE -> {
                PreviewThermalProfile(
                    level = level,
                    previewScaleMultiplier = 0.75f,
                    showAmberBadge = true,
                    badgeLabel = "Warm · 0.75×",
                )
            }

            ThermalLevel.SEVERE,
            ThermalLevel.CRITICAL,
            ThermalLevel.EMERGENCY,
            ThermalLevel.SHUTDOWN,
            -> {
                PreviewThermalProfile(
                    level = level,
                    previewScaleMultiplier = 0.5f,
                    showAmberBadge = true,
                    badgeLabel = "Hot · 0.5×",
                )
            }
        }

    /** Maps PowerManager.THERMAL_STATUS_* codes 0..6, clamping out-of-range values. */
    fun fromAndroidStatus(status: Int): ThermalLevel =
        when {
            status <= 0 -> ThermalLevel.NONE
            status == 1 -> ThermalLevel.LIGHT
            status == 2 -> ThermalLevel.MODERATE
            status == 3 -> ThermalLevel.SEVERE
            status == 4 -> ThermalLevel.CRITICAL
            status == 5 -> ThermalLevel.EMERGENCY
            else -> ThermalLevel.SHUTDOWN
        }

    /** Pace-only profile for [level]: resolution/fps/bitrate never step down (TASK-P0D §3.5). */
    fun profileFor(level: ThermalLevel): ExportThermalProfile =
        when (level) {
            ThermalLevel.NONE -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = false,
                    userNotice = null,
                    interFrameDelayMs = 0L,
                    thermalWarning = false,
                )
            }

            ThermalLevel.LIGHT -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = false,
                    userNotice = null,
                    interFrameDelayMs = 0L,
                    thermalWarning = false,
                )
            }

            ThermalLevel.MODERATE -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = false,
                    userNotice = "Device warm — pacing export to preserve quality",
                    interFrameDelayMs = 15L,
                    thermalWarning = true,
                )
            }

            ThermalLevel.SEVERE -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = false,
                    userNotice = "High temperature — slowing export to protect device",
                    interFrameDelayMs = 45L,
                    thermalWarning = true,
                )
            }

            ThermalLevel.CRITICAL -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = true,
                    userNotice = "Paused to cool down — resuming automatically",
                    interFrameDelayMs = 0L,
                    thermalWarning = true,
                )
            }

            ThermalLevel.EMERGENCY -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = true,
                    userNotice = "Paused to cool down — resuming automatically",
                    interFrameDelayMs = 0L,
                    thermalWarning = true,
                )
            }

            ThermalLevel.SHUTDOWN -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 1.0f,
                    shouldPauseExport = true,
                    userNotice = "Paused to cool down — resuming automatically",
                    interFrameDelayMs = 0L,
                    thermalWarning = true,
                )
            }
        }
}
