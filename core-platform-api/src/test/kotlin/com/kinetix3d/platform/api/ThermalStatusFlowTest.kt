package com.kinetix3d.platform.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThermalStatusFlowTest {
    private class FakeThermalApi(
        private val status: ThermalStatus,
    ) : ThermalAndMemoryApiManager {
        override fun currentThermalStatus(): ThermalStatus = status

        override fun registerTrimCallback(cb: (TrimReason) -> Unit): AutoCloseable = AutoCloseable {}

        override fun recordFrameRenderTime(nanos: Long): Boolean = false
    }

    @Test
    fun `tracker starts at the initial status`() {
        assertEquals(ThermalStatus.NONE, ThermalStatusTracker().thermalStatus.value)
        assertEquals(
            ThermalStatus.SEVERE,
            ThermalStatusTracker(ThermalStatus.SEVERE).thermalStatus.value,
        )
    }

    @Test
    fun `tracker emits rising transitions and fires onPressure at MODERATE and above`() {
        val tracker = ThermalStatusTracker()
        var pressures = 0

        tracker.update(ThermalStatus.MODERATE) { pressures++ }
        assertEquals(ThermalStatus.MODERATE, tracker.thermalStatus.value)
        assertEquals(1, pressures)

        tracker.update(ThermalStatus.SEVERE) { pressures++ }
        assertEquals(ThermalStatus.SEVERE, tracker.thermalStatus.value)
        assertEquals(2, pressures)
    }

    @Test
    fun `tracker emits cooling transitions without firing onPressure`() {
        val tracker = ThermalStatusTracker(ThermalStatus.SEVERE)
        var pressures = 0

        tracker.update(ThermalStatus.LIGHT) { pressures++ }
        assertEquals(ThermalStatus.LIGHT, tracker.thermalStatus.value)
        assertEquals(0, pressures)

        tracker.update(ThermalStatus.NONE) { pressures++ }
        assertEquals(ThermalStatus.NONE, tracker.thermalStatus.value)
        assertEquals(0, pressures)
    }

    @Test
    fun `onPressure is gated to at-least-moderate statuses`() {
        val tracker = ThermalStatusTracker()
        var pressures = 0
        val onPressure: () -> Unit = { pressures++ }

        tracker.update(ThermalStatus.NONE, onPressure)
        tracker.update(ThermalStatus.LIGHT, onPressure)
        tracker.update(ThermalStatus.UNKNOWN, onPressure)
        assertEquals(0, pressures)

        tracker.update(ThermalStatus.MODERATE, onPressure)
        tracker.update(ThermalStatus.SEVERE, onPressure)
        tracker.update(ThermalStatus.CRITICAL, onPressure)
        tracker.update(ThermalStatus.EMERGENCY, onPressure)
        tracker.update(ThermalStatus.SHUTDOWN, onPressure)
        assertEquals(5, pressures)
        assertEquals(ThermalStatus.SHUTDOWN, tracker.thermalStatus.value)
    }

    @Test
    fun `isAtLeastModerate matches the pressure gate`() {
        listOf(
            ThermalStatus.MODERATE,
            ThermalStatus.SEVERE,
            ThermalStatus.CRITICAL,
            ThermalStatus.EMERGENCY,
            ThermalStatus.SHUTDOWN,
        ).forEach { status ->
            assertTrue(status.isAtLeastModerate(), "$status must gate onPressure on")
        }
        listOf(
            ThermalStatus.NONE,
            ThermalStatus.LIGHT,
            ThermalStatus.UNKNOWN,
        ).forEach { status ->
            assertFalse(status.isAtLeastModerate(), "$status must gate onPressure off")
        }
    }

    @Test
    fun `default interface thermalStatus reflects currentThermalStatus`() {
        ThermalStatus.entries.forEach { status ->
            val api: ThermalAndMemoryApiManager = FakeThermalApi(status)
            assertEquals(status, api.thermalStatus.value)
        }
        assertEquals(
            ThermalStatus.MODERATE,
            FakeThermalApi(ThermalStatus.MODERATE).thermalStatus.value,
        )
    }
}
