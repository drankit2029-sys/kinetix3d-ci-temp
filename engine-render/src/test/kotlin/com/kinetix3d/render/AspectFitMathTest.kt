package com.kinetix3d.render

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AspectFitMathTest {
    private fun assertScale(
        srcW: Int,
        srcH: Int,
        compW: Int,
        compH: Int,
        expectedX: Float,
        expectedY: Float,
    ) {
        val (scaleX, scaleY) = AspectFitMath.computeAspectFitScale(srcW, srcH, compW, compH)
        assertTrue(abs(scaleX - expectedX) <= 0.001f, "scaleX=$scaleX expected=$expectedX")
        assertTrue(abs(scaleY - expectedY) <= 0.001f, "scaleY=$scaleY expected=$expectedY")
        // Fit/Contain invariant: no axis ever exceeds 1 (never stretches).
        assertTrue(scaleX in 0f..1f && scaleY in 0f..1f)
        // At least one axis fills the composition exactly.
        assertTrue(abs(scaleX - 1f) <= 0.001f || abs(scaleY - 1f) <= 0.001f)
    }

    @Test
    fun portraitSourceInLandscapePillarboxes() {
        // 9:16 (720x1280) in 16:9 (1920x1080): scaleX = (9/16)/(16/9) = 0.31640625
        assertScale(720, 1280, 1920, 1080, 0.3164f, 1f)
    }

    @Test
    fun landscapeSourceInPortraitLetterboxes() {
        // 16:9 in 9:16: scaleY = (9/16)/(16/9) = 0.31640625
        assertScale(1920, 1080, 720, 1280, 1f, 0.3164f)
    }

    @Test
    fun fourThreeInLandscapePillarboxes() {
        // 4:3 in 16:9: scaleX = (4/3)/(16/9) = 0.75
        assertScale(1440, 1080, 1920, 1080, 0.75f, 1f)
    }

    @Test
    fun squareInLandscapePillarboxes() {
        // 1:1 in 16:9: scaleX = 1/(16/9) = 0.5625
        assertScale(1080, 1080, 1920, 1080, 0.5625f, 1f)
    }

    @Test
    fun matchingAspectIsIdentity() {
        assertScale(1920, 1080, 1920, 1080, 1f, 1f)
        assertScale(720, 1280, 720, 1280, 1f, 1f)
    }

    @Test
    fun zeroAndNegativeDimensionsFallBackToIdentity() {
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(0, 1080, 1920, 1080))
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(1920, 0, 1920, 1080))
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(1920, 1080, 0, 1080))
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(1920, 1080, 1920, 0))
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(-720, 1280, 1920, 1080))
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(720, -1280, 1920, 1080))
        assertEquals(1f to 1f, AspectFitMath.computeAspectFitScale(720, 1280, -1920, 1080))
    }

    @Test
    fun rotated90And270SwapDimensions() {
        // Coded landscape 1920x1080 rotated 90/270 displays as portrait 1080x1920.
        assertEquals(1080 to 1920, AspectFitMath.rotatedDimensions(1920, 1080, 90))
        assertEquals(1080 to 1920, AspectFitMath.rotatedDimensions(1920, 1080, 270))
        assertEquals(1080 to 1920, AspectFitMath.rotatedDimensions(1920, 1080, -90))
        // 0/180 keep coded dimensions.
        assertEquals(1920 to 1080, AspectFitMath.rotatedDimensions(1920, 1080, 0))
        assertEquals(1920 to 1080, AspectFitMath.rotatedDimensions(1920, 1080, 180))
        // Rotated dims feed the fit math: portrait display in landscape comp pillarboxes.
        val (displayW, displayH) = AspectFitMath.rotatedDimensions(1920, 1080, 90)
        val (scaleX, scaleY) = AspectFitMath.computeAspectFitScale(displayW, displayH, 1920, 1080)
        assertTrue(abs(scaleX - 0.3164f) <= 0.001f)
        assertEquals(1f, scaleY)
    }
}
