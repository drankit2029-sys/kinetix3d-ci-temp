package com.kinetix3d.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThermalPreviewPolicyTest {
    @Test
    fun `preview profiles are monotonic across all thermal levels`() {
        val levels = ThermalLevel.entries
        val profiles = levels.map { ThermalThrottlePolicy.previewProfileFor(it) }
        assertEquals(levels.toList(), profiles.map { it.level })
        profiles.zipWithNext().forEach { (prev, next) ->
            assertTrue(
                next.previewScaleMultiplier <= prev.previewScaleMultiplier,
                "previewScaleMultiplier must not rise ${prev.level} -> ${next.level}",
            )
            assertTrue(
                !prev.showAmberBadge || next.showAmberBadge,
                "showAmberBadge must not hide again ${prev.level} -> ${next.level}",
            )
        }
    }

    @Test
    fun `preview profile table matches the spec`() {
        listOf(ThermalLevel.NONE, ThermalLevel.LIGHT).forEach { level ->
            val profile = ThermalThrottlePolicy.previewProfileFor(level)
            assertEquals(level, profile.level)
            assertEquals(1.0f, profile.previewScaleMultiplier, "$level preview scale")
            assertFalse(profile.showAmberBadge, "$level must not show the amber badge")
            assertNull(profile.badgeLabel, "$level must not carry a badge label")
        }

        val moderate = ThermalThrottlePolicy.previewProfileFor(ThermalLevel.MODERATE)
        assertEquals(ThermalLevel.MODERATE, moderate.level)
        assertEquals(0.75f, moderate.previewScaleMultiplier)
        assertTrue(moderate.showAmberBadge)
        assertEquals("Warm · 0.75×", moderate.badgeLabel)

        listOf(
            ThermalLevel.SEVERE,
            ThermalLevel.CRITICAL,
            ThermalLevel.EMERGENCY,
            ThermalLevel.SHUTDOWN,
        ).forEach { level ->
            val profile = ThermalThrottlePolicy.previewProfileFor(level)
            assertEquals(level, profile.level)
            assertEquals(0.5f, profile.previewScaleMultiplier, "$level preview scale")
            assertTrue(profile.showAmberBadge, "$level must show the amber badge")
            assertEquals("Hot · 0.5×", profile.badgeLabel, "$level badge label")
        }
    }

    @Test
    fun `fromStatusName is case-insensitive for every level`() {
        ThermalLevel.entries.forEach { level ->
            assertEquals(level, ThermalThrottlePolicy.fromStatusName(level.name))
            assertEquals(level, ThermalThrottlePolicy.fromStatusName(level.name.lowercase()))
            assertEquals(
                level,
                ThermalThrottlePolicy.fromStatusName(level.name.lowercase().replaceFirstChar { it.uppercase() }),
            )
        }
        assertEquals(ThermalLevel.MODERATE, ThermalThrottlePolicy.fromStatusName("MoDeRaTe"))
        assertEquals(ThermalLevel.SHUTDOWN, ThermalThrottlePolicy.fromStatusName("shutdown"))
    }

    @Test
    fun `fromStatusName falls back to NONE for unknown names`() {
        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromStatusName("UNKNOWN"))
        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromStatusName(""))
        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromStatusName("not-a-level"))
        assertEquals(ThermalLevel.NONE, ThermalThrottlePolicy.fromStatusName("MODERATE-ish"))
    }
}
