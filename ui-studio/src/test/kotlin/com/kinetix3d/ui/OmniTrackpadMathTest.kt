package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OmniTrackpadMathTest {
    @Test
    fun vernierDeltaScalesWhenTwoFinger() {
        assertEquals(1.0f, OmniTrackpadMath.vernierDelta(10f, twoFinger = false, factor = 0.1f) / 10f)
        assertEquals(0.1f, OmniTrackpadMath.vernierDelta(10f, twoFinger = true, factor = 0.1f) / 10f)
    }

    @Test
    fun magneticAxisLockLocksNearAxis() {
        val (_, locked) = OmniTrackpadMath.magneticAxisLockRadians(dx = 20f, dy = 1f, lockDegrees = 8f)
        assertTrue(locked)
    }
}
