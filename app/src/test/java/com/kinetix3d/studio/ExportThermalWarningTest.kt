package com.kinetix3d.studio

import com.kinetix3d.media.ThermalLevel
import com.kinetix3d.media.ThermalThrottlePolicy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure-JVM coverage for [resolveExportThermalWarning]: direct calls only,
 * zero Robolectric.
 */
class ExportThermalWarningTest {
    private fun adjusted(
        thermalWarning: Boolean = false,
        userNotice: String? = null,
    ) = ThermalAdjustedExportParams(
        width = 1920,
        height = 1080,
        fps = 30.0,
        bitRate = 12_000_000,
        shouldPause = false,
        userNotice = userNotice,
        thermalWarning = thermalWarning,
    )

    @Test
    fun coolStartWithCoolLiveLevelDoesNotWarn() {
        assertFalse(resolveExportThermalWarning(adjusted(), ThermalLevel.NONE))
        assertFalse(resolveExportThermalWarning(adjusted(), ThermalLevel.LIGHT))
    }

    @Test
    fun midExportRiseWarnsEvenWhenAdjustedParamsAreCool() {
        val startAdjusted = adjusted()
        assertFalse(resolveExportThermalWarning(startAdjusted, ThermalLevel.NONE))

        // Live level rises after export start; the adjusted params were
        // captured while cool, so only the live level carries the signal.
        assertTrue(resolveExportThermalWarning(startAdjusted, ThermalLevel.MODERATE))
        assertTrue(resolveExportThermalWarning(startAdjusted, ThermalLevel.SEVERE))
        assertTrue(resolveExportThermalWarning(startAdjusted, ThermalLevel.CRITICAL))
    }

    @Test
    fun everyModerateAndAboveLiveLevelWarns() {
        ThermalLevel.entries.forEach { level ->
            val expected = level.ordinal >= ThermalLevel.MODERATE.ordinal
            assertEquals(
                expected,
                resolveExportThermalWarning(adjusted(), level),
                "liveLevel=$level",
            )
        }
    }

    @Test
    fun adjustedThermalWarningAloneWarnsEvenAfterCooling() {
        assertTrue(
            resolveExportThermalWarning(adjusted(thermalWarning = true), ThermalLevel.NONE),
        )
        assertTrue(
            resolveExportThermalWarning(adjusted(thermalWarning = true), ThermalLevel.LIGHT),
        )
    }

    @Test
    fun adjustedUserNoticeAloneWarnsEvenAfterCooling() {
        assertTrue(
            resolveExportThermalWarning(
                adjusted(userNotice = "Device warm — pacing export to preserve quality"),
                ThermalLevel.NONE,
            ),
        )
        assertTrue(
            resolveExportThermalWarning(
                adjusted(userNotice = "Device warm — pacing export to preserve quality"),
                ThermalLevel.LIGHT,
            ),
        )
    }

    @Test
    fun adjustedParamsFromCoolProfileStayQuietUntilLiveRise() {
        val coolAdjusted =
            applyThermalExportProfile(
                com.kinetix3d.ui.ExportRequest(
                    sourcePath = "/tmp/input.mp4",
                    startUs = 0L,
                    durationUs = 3_000_000L,
                    width = 1920,
                    height = 1080,
                    fps = 30.0,
                    effects = emptyList(),
                    bitRate = 12_000_000,
                ),
                ThermalThrottlePolicy.profileFor(ThermalLevel.NONE),
            )

        assertFalse(resolveExportThermalWarning(coolAdjusted, ThermalLevel.NONE))
        assertFalse(resolveExportThermalWarning(coolAdjusted, ThermalLevel.LIGHT))
        assertTrue(resolveExportThermalWarning(coolAdjusted, ThermalLevel.MODERATE))
        assertTrue(resolveExportThermalWarning(coolAdjusted, ThermalLevel.SHUTDOWN))
    }

    @Test
    fun warmAdjustedParamsWarnAtCoolLiveLevels() {
        val warmAdjusted =
            applyThermalExportProfile(
                com.kinetix3d.ui.ExportRequest(
                    sourcePath = "/tmp/input.mp4",
                    startUs = 0L,
                    durationUs = 3_000_000L,
                    width = 1920,
                    height = 1080,
                    fps = 30.0,
                    effects = emptyList(),
                    bitRate = 12_000_000,
                ),
                ThermalThrottlePolicy.profileFor(ThermalLevel.MODERATE),
            )

        assertTrue(warmAdjusted.thermalWarning)
        assertTrue(resolveExportThermalWarning(warmAdjusted, ThermalLevel.NONE))
        assertTrue(resolveExportThermalWarning(warmAdjusted, ThermalLevel.LIGHT))
        assertTrue(resolveExportThermalWarning(warmAdjusted, ThermalLevel.SEVERE))
    }
}
