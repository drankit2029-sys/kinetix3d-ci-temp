package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertTrue

class OmniTrackpadLayoutTest {
    @Test
    fun modeEnumContainsExpectedModes() {
        val names = TrackpadMode.values().map { it.name }
        assertTrue("MOVE" in names && "PEN" in names && "CAMERA" in names)
    }
}
