package com.kinetix3d.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class CanvasAspectPresetTest {
    @Test
    fun cycleOrderWraps() {
        assertEquals(CanvasAspectPreset.RATIO_9_16, CanvasAspectPreset.nextPreset(CanvasAspectPreset.RATIO_16_9))
        assertEquals(CanvasAspectPreset.RATIO_1_1, CanvasAspectPreset.nextPreset(CanvasAspectPreset.RATIO_9_16))
        assertEquals(CanvasAspectPreset.RATIO_4_5, CanvasAspectPreset.nextPreset(CanvasAspectPreset.RATIO_1_1))
        assertEquals(CanvasAspectPreset.RATIO_16_9, CanvasAspectPreset.nextPreset(CanvasAspectPreset.RATIO_4_5))
    }

    @Test
    fun resolvesExactDimensions() {
        assertEquals(CanvasAspectPreset.RATIO_16_9, CanvasAspectPreset.fromDimensions(3840, 2160))
        assertEquals(CanvasAspectPreset.RATIO_9_16, CanvasAspectPreset.fromDimensions(720, 1280))
        assertEquals(CanvasAspectPreset.RATIO_1_1, CanvasAspectPreset.fromDimensions(1080, 1080))
        assertEquals(CanvasAspectPreset.RATIO_4_5, CanvasAspectPreset.fromDimensions(1080, 1350))
    }

    @Test
    fun invalidDimensionsFallBackTo16x9() {
        assertEquals(CanvasAspectPreset.RATIO_16_9, CanvasAspectPreset.fromDimensions(0, 1080))
        assertEquals(CanvasAspectPreset.RATIO_16_9, CanvasAspectPreset.fromDimensions(1920, 0))
        assertEquals(CanvasAspectPreset.RATIO_16_9, CanvasAspectPreset.fromDimensions(-1, -1))
    }
}
