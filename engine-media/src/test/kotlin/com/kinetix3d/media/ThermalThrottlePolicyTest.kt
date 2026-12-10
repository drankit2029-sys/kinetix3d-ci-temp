package com.kinetix3d.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThermalThrottlePolicyTest {
    @Test
    fun `profiles step down monotonically from NONE to SHUTDOWN`() {
        val levels = ThermalLevel.entries
        val profiles = levels.map { ThermalThrottlePolicy.profileFor(it) }
        assertEquals(levels.toList(), profiles.map { it.level })
        profiles.zipWithNext().forEach { (prev, next) ->
            assertTrue(
                next.targetFpsCap <= prev.targetFpsCap,
                "targetFpsCap must not rise ${prev.level} -> ${next.level}",
            )
            assertTrue(
                next.resolutionScale <= prev.resolutionScale,
                "resolutionScale must not rise ${prev.level} -> ${next.level}",
            )
            assertTrue(
                next.bitrateScale <= prev.bitrateScale,
                "bitrateScale must not rise ${prev.level} -> ${next.level}",
            )
        }
    }

    @Test
    fun `pause flags and notices follow the policy table`() {
        listOf(ThermalLevel.NONE, ThermalLevel.LIGHT, ThermalLevel.MODERATE, ThermalLevel.SEVERE).forEach { level ->
            val profile = ThermalThrottlePolicy.profileFor(level)
            assertFalse(profile.shouldPauseExport, "$level must not pause export")
        }
        assertEquals(null, ThermalThrottlePolicy.profileFor(ThermalLevel.NONE).userNotice)
        assertEquals(null, ThermalThrottlePolicy.profileFor(ThermalLevel.LIGHT).userNotice)
        assertEquals(
            "Device warm — pacing export to preserve quality",
            ThermalThrottlePolicy.profileFor(ThermalLevel.MODERATE).userNotice,
        )
        assertEquals(
            "High temperature — slowing export to protect device",
            ThermalThrottlePolicy.profileFor(ThermalLevel.SEVERE).userNotice,
        )

        listOf(ThermalLevel.CRITICAL, ThermalLevel.EMERGENCY, ThermalLevel.SHUTDOWN).forEach { level ->
            val profile = ThermalThrottlePolicy.profileFor(level)
            assertTrue(profile.shouldPauseExport, "$level must pause export")
            assertEquals(60, profile.targetFpsCap, "$level pace-only: fps cap preserved")
            assertTrue(!profile.userNotice.isNullOrBlank(), "$level must carry a user notice")
        }

        val none = ThermalThrottlePolicy.profileFor(ThermalLevel.NONE)
        assertEquals(60, none.targetFpsCap)
        assertEquals(1.0f, none.resolutionScale)
        assertEquals(1.0f, none.bitrateScale)
        val light = ThermalThrottlePolicy.profileFor(ThermalLevel.LIGHT)
        assertEquals(1.0f, light.bitrateScale)
        assertEquals(0L, light.interFrameDelayMs)
        assertFalse(light.thermalWarning)
        val moderate = ThermalThrottlePolicy.profileFor(ThermalLevel.MODERATE)
        assertEquals(60, moderate.targetFpsCap)
        assertEquals(1.0f, moderate.resolutionScale)
        assertEquals(1.0f, moderate.bitrateScale)
        assertEquals(15L, moderate.interFrameDelayMs)
        assertTrue(moderate.thermalWarning)
        val severe = ThermalThrottlePolicy.profileFor(ThermalLevel.SEVERE)
        assertEquals(45L, severe.interFrameDelayMs)
        assertTrue(severe.thermalWarning)
        assertEquals(1.0f, severe.resolutionScale)
        assertEquals(1.0f, severe.bitrateScale)
    }

    @Test
    fun `fromAndroidStatus maps zero to six and clamps out-of-range values`() {
        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromAndroidStatus(0))
        assertEquals(ThermalLevel.LIGHT, ThermalThrottlePolicy.fromAndroidStatus(1))
        assertEquals(ThermalLevel.MODERATE, ThermalThrottlePolicy.fromAndroidStatus(2))
        assertEquals(ThermalLevel.SEVERE, ThermalThrottlePolicy.fromAndroidStatus(3))
        assertEquals(ThermalLevel.CRITICAL, ThermalThrottlePolicy.fromAndroidStatus(4))
        assertEquals(ThermalLevel.EMERGENCY, ThermalThrottlePolicy.fromAndroidStatus(5))
        assertEquals(ThermalLevel.SHUTDOWN, ThermalThrottlePolicy.fromAndroidStatus(6))

        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromAndroidStatus(-1))
        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromAndroidStatus(Int.MIN_VALUE))
        assertEquals(ThermalLevel.SHUTDOWN, ThermalThrottlePolicy.fromAndroidStatus(7))
        assertEquals(ThermalLevel.SHUTDOWN, ThermalThrottlePolicy.fromAndroidStatus(99))
        assertEquals(ThermalLevel.SHUTDOWN, ThermalThrottlePolicy.fromAndroidStatus(Int.MAX_VALUE))
    }
}
