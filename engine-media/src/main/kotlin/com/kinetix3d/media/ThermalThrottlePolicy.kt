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
)

object ThermalThrottlePolicy {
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

    /** Deterministic monotonic step-down profile for [level]. */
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
                )
            }

            ThermalLevel.LIGHT -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 60,
                    resolutionScale = 1.0f,
                    bitrateScale = 0.9f,
                    shouldPauseExport = false,
                    userNotice = null,
                )
            }

            ThermalLevel.MODERATE -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 30,
                    resolutionScale = 0.85f,
                    bitrateScale = 0.75f,
                    shouldPauseExport = false,
                    userNotice = "Device warming up — export throttled to 30 fps",
                )
            }

            ThermalLevel.SEVERE -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 24,
                    resolutionScale = 0.75f,
                    bitrateScale = 0.6f,
                    shouldPauseExport = false,
                    userNotice = "High device temperature — export running at reduced speed",
                )
            }

            ThermalLevel.CRITICAL -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 0,
                    resolutionScale = 0.5f,
                    bitrateScale = 0.5f,
                    shouldPauseExport = true,
                    userNotice = "Export paused — device temperature critical",
                )
            }

            ThermalLevel.EMERGENCY -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 0,
                    resolutionScale = 0.5f,
                    bitrateScale = 0.5f,
                    shouldPauseExport = true,
                    userNotice = "Export paused — thermal emergency; cooling required",
                )
            }

            ThermalLevel.SHUTDOWN -> {
                ExportThermalProfile(
                    level = level,
                    targetFpsCap = 0,
                    resolutionScale = 0.5f,
                    bitrateScale = 0.5f,
                    shouldPauseExport = true,
                    userNotice = "Export paused — thermal shutdown protection",
                )
            }
        }
}
