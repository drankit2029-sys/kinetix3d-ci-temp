package com.kinetix3d.studio

import com.kinetix3d.media.ExportThermalProfile
import com.kinetix3d.media.ThermalLevel
import com.kinetix3d.media.ThermalThrottlePolicy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure-JVM coverage for [applyThermalExportProfile]: the thermal step-down
 * applied by ExportForegroundService before building its codec request.
 */
class ExportThermalWiringTest {
    private fun request() =
        com.kinetix3d.ui.ExportRequest(
            sourcePath = "/tmp/input.mp4",
            startUs = 0L,
            durationUs = 3_000_000L,
            width = 1920,
            height = 1080,
            fps = 60.0,
            effects = emptyList(),
            bitRate = 12_000_000,
        )

    private fun profile(level: ThermalLevel): ExportThermalProfile = ThermalThrottlePolicy.profileFor(level)

    @Test
    fun noneLevelLeavesRequestUnchanged() {
        val adjusted = applyThermalExportProfile(request(), profile(ThermalLevel.NONE))

        assertEquals(1920, adjusted.width)
        assertEquals(1080, adjusted.height)
        assertEquals(60.0, adjusted.fps)
        assertEquals(12_000_000, adjusted.bitRate)
        assertFalse(adjusted.shouldPause)
        assertNull(adjusted.userNotice)
    }

    @Test
    fun moderateLevelCapsFpsScalesResolutionAndBitrate() {
        val adjusted = applyThermalExportProfile(request(), profile(ThermalLevel.MODERATE))

        assertEquals(30.0, adjusted.fps)
        assertEquals(1632, adjusted.width)
        assertEquals(918, adjusted.height)
        assertEquals((12_000_000 * 0.75f).toInt(), adjusted.bitRate)
        assertFalse(adjusted.shouldPause)
        assertNotNull(adjusted.userNotice)
    }

    @Test
    fun criticalEmergencyAndShutdownPauseExport() {
        for (level in listOf(ThermalLevel.CRITICAL, ThermalLevel.EMERGENCY, ThermalLevel.SHUTDOWN)) {
            val adjusted = applyThermalExportProfile(request(), profile(level))

            assertTrue(adjusted.shouldPause, "expected pause for $level")
            assertNotNull(adjusted.userNotice, "expected userNotice for $level")
        }
    }
}
