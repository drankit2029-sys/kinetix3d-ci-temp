package com.kinetix3d.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnionSkinAndLoupePlanTest {
    @Test
    fun onionSkinPolicy_respectsVramBudgetAndExport() {
        val config = OnionSkinConfig(enabled = true, framesBefore = 3, framesAfter = 3, baseOpacity = 0.35f)

        val low = OnionSkinPolicy.plan(config = config, isExport = false, safeVramBudgetMb = 18)
        assertTrue(low.enabled)
        assertTrue(low.analyticalOnly)
        assertEquals(0, low.maxRasterSlots)
        assertEquals(0, low.rasterBytesTotal)

        val high = OnionSkinPolicy.plan(config = config, isExport = false, safeVramBudgetMb = 64)
        assertTrue(high.enabled)
        assertFalse(high.analyticalOnly)
        assertEquals(3, high.maxRasterSlots)
        assertTrue(high.rasterWidth <= 640)
        assertTrue(high.rasterHeight <= 360)
        assertTrue(high.rasterBytesTotal <= 640 * 360 * 4 * 3)
        assertEquals(2_764_800, 640 * 360 * 4 * 3)

        val exported = OnionSkinPolicy.plan(config = config, isExport = true, safeVramBudgetMb = 256)
        assertFalse(exported.enabled)
        assertEquals(0, exported.maxRasterSlots)
    }

    @Test
    fun compositeFboRequestedOnlyForPreviewLoupeOrOnionSkin() {
        fun needsCompositeFbo(
            isExport: Boolean,
            loupeActive: Boolean,
            onionEnabled: Boolean,
        ): Boolean = !isExport && (loupeActive || onionEnabled)

        assertFalse(needsCompositeFbo(isExport = true, loupeActive = true, onionEnabled = true))
        assertFalse(needsCompositeFbo(isExport = false, loupeActive = false, onionEnabled = false))
        assertTrue(needsCompositeFbo(isExport = false, loupeActive = true, onionEnabled = false))
        assertTrue(needsCompositeFbo(isExport = false, loupeActive = false, onionEnabled = true))
        assertTrue(needsCompositeFbo(isExport = false, loupeActive = true, onionEnabled = true))
    }

    @Test
    fun loupeTransform_flipsYAndUsesPixelSpaceCircularMask() {
        val spec =
            LoupeSpec(
                active = true,
                sampleNormX = 0.25f,
                sampleNormY = 0.2f,
                displayNormX = 0.6f,
                displayNormY = 0.35f,
                radiusNormY = 0.1f,
                zoom = 2f,
            )

        val layout = LoupeTransform.layout(spec, viewportWidthPx = 2000, viewportHeightPx = 1000)

        assertEquals(0.25f, layout.glSampleX)
        assertTrue(kotlin.math.abs(layout.glSampleY - 0.8f) < 0.0001f)
        assertEquals(0.6f, layout.glDisplayX)
        assertTrue(kotlin.math.abs(layout.glDisplayY - 0.65f) < 0.0001f)
        assertTrue(kotlin.math.abs(layout.radiusPx - 100f) < 0.0001f) // 0.1 * 1000

        val centerX = layout.glDisplayX * 2000f
        val centerY = layout.glDisplayY * 1000f

        // inside circle (edge: 60^2 + 80^2 == 100^2)
        assertTrue(
            LoupeTransform.isInsideMask(
                fragX = centerX + 60f,
                fragY = centerY + 80f,
                displayCenterPxX = centerX,
                displayCenterPxY = centerY,
                radiusPx = layout.radiusPx,
            ),
        )
        assertTrue(
            LoupeTransform.isInsideMask(
                fragX = centerX + 10f,
                fragY = centerY - 10f,
                displayCenterPxX = centerX,
                displayCenterPxY = centerY,
                radiusPx = layout.radiusPx,
            ),
        )
        // outside circle (non-square viewport makes pixel-space mask essential)
        assertFalse(
            LoupeTransform.isInsideMask(
                fragX = centerX + 101f,
                fragY = centerY,
                displayCenterPxX = centerX,
                displayCenterPxY = centerY,
                radiusPx = layout.radiusPx,
            ),
        )
        assertFalse(
            LoupeTransform.isInsideMask(
                fragX = centerX,
                fragY = centerY + 101f,
                displayCenterPxX = centerX,
                displayCenterPxY = centerY,
                radiusPx = layout.radiusPx,
            ),
        )

        val (sx, sy) =
            LoupeTransform.sampleUv(
                fragX = centerX + 20f,
                fragY = centerY - 10f,
                displayCenterPxX = centerX,
                displayCenterPxY = centerY,
                viewportWidthPx = 2000,
                viewportHeightPx = 1000,
                sampleCenterX = layout.glSampleX,
                sampleCenterY = layout.glSampleY,
                zoom = spec.zoom,
            )
        // deltaPx / (viewport * zoom)
        assertTrue(kotlin.math.abs(sx - (0.25f + 20f / (2000f * 2f))) < 0.0001f)
        assertTrue(kotlin.math.abs(sy - (0.8f + (-10f) / (1000f * 2f))) < 0.0001f)
    }
}
