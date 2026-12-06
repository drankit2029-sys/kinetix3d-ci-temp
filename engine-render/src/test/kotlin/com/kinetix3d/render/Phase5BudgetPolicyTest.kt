package com.kinetix3d.render

import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.render.kernels.ParticleBudgetPolicy
import com.kinetix3d.render.kernels.TimeFxBudgetPolicy
import com.kinetix3d.render.text.GlyphAtlasPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Phase5BudgetPolicyTest {
    private fun profile(
        tier: HardwareTier,
        largeMemoryClassMb: Int = 0,
    ) = DeviceCapabilityProfile.tier2Default().copy(tier = tier, largeMemoryClassMb = largeMemoryClassMb)

    // ===================== GlyphAtlasPolicy =====================

    @Test
    fun `glyph atlas 4MB tier3`() {
        assertEquals(4, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_3)))
        assertEquals(4 * 1024 * 1024, GlyphAtlasPolicy.maxBytes(profile(HardwareTier.TIER_3)))
    }

    @Test
    fun `glyph atlas 4MB low large-memory-class`() {
        // largeMemoryClassMb in 1..191 -> tight
        assertEquals(4, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_1, largeMemoryClassMb = 128)))
        assertEquals(4, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_1, largeMemoryClassMb = 1)))
        assertEquals(4, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_1, largeMemoryClassMb = 191)))
    }

    @Test
    fun `glyph atlas 16MB tier1 tier2`() {
        assertEquals(16, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_1)))
        assertEquals(16, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_2)))
        // largeMemoryClassMb 0 -> not in 1..191
        assertEquals(16, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_1, largeMemoryClassMb = 0)))
        // >=192 -> relaxed
        assertEquals(16, GlyphAtlasPolicy.maxPages(profile(HardwareTier.TIER_1, largeMemoryClassMb = 512)))
        assertEquals(16 * 1024 * 1024, GlyphAtlasPolicy.maxBytes(profile(HardwareTier.TIER_1)))
    }

    @Test
    fun `glyph page size 1024 R8`() {
        assertEquals(1024, GlyphAtlasPolicy.PAGE_SIZE)
        assertEquals(1024 * 1024, GlyphAtlasPolicy.PAGE_BYTES)
    }

    // ===================== ParticleBudgetPolicy =====================

    @Test
    fun `particle budget tier3`() {
        assertEquals(4_000, ParticleBudgetPolicy.maxParticles(HardwareTier.TIER_3, export = false))
        assertEquals(15_000, ParticleBudgetPolicy.maxParticles(HardwareTier.TIER_3, export = true))
    }

    @Test
    fun `particle budget tier2`() {
        assertEquals(20_000, ParticleBudgetPolicy.maxParticles(HardwareTier.TIER_2, export = false))
        assertEquals(50_000, ParticleBudgetPolicy.maxParticles(HardwareTier.TIER_2, export = true))
    }

    @Test
    fun `particle budget tier1`() {
        assertEquals(25_000, ParticleBudgetPolicy.maxParticles(HardwareTier.TIER_1, export = false))
        assertEquals(50_000, ParticleBudgetPolicy.maxParticles(HardwareTier.TIER_1, export = true))
    }

    @Test
    fun `particle clamp`() {
        assertEquals(4_000, ParticleBudgetPolicy.clampCount(999_999, HardwareTier.TIER_3, export = false))
        assertEquals(15_000, ParticleBudgetPolicy.clampCount(999_999, HardwareTier.TIER_3, export = true))
    }

    // ===================== TimeFxBudgetPolicy =====================

    @Test
    fun `timefx tier3 4x480x270 under 2_07MB`() {
        val b = TimeFxBudgetPolicy.forTier(HardwareTier.TIER_3)
        assertEquals(4, b.maxSlots)
        assertEquals(480, b.maxWidth)
        assertEquals(270, b.maxHeight)
        assertTrue(b.maxTotalBytes <= 2_073_600L, "total ${b.maxTotalBytes} must be <= 2.07MB (4x480x270x4)")
        assertEquals(4 * 480 * 270 * 4L, b.maxTotalBytes)
    }

    @Test
    fun `timefx tier2 8x640x360`() {
        val b = TimeFxBudgetPolicy.forTier(HardwareTier.TIER_2)
        assertEquals(8, b.maxSlots)
        assertEquals(640, b.maxWidth)
        assertEquals(360, b.maxHeight)
        assertEquals(8 * 640 * 360 * 4L, b.maxTotalBytes)
    }

    @Test
    fun `timefx tier1 12x960x540`() {
        val b = TimeFxBudgetPolicy.forTier(HardwareTier.TIER_1)
        assertEquals(12, b.maxSlots)
        assertEquals(960, b.maxWidth)
        assertEquals(540, b.maxHeight)
    }

    @Test
    fun `timefx preview slots per tier`() {
        assertEquals(4, TimeFxBudgetPolicy.maxSlots(HardwareTier.TIER_3, export = false, width = 480, height = 270))
        assertEquals(8, TimeFxBudgetPolicy.maxSlots(HardwareTier.TIER_2, export = false, width = 640, height = 360))
        assertEquals(12, TimeFxBudgetPolicy.maxSlots(HardwareTier.TIER_1, export = false, width = 960, height = 540))
    }

    @Test
    fun `timefx export budget bytes divided by frameBytes clamped 1 to 32`() {
        // frameBytes = 480*270*4 = 518_400
        val frameBytes = 480L * 270L * 4L
        // exportBudget 32 * frameBytes -> 32
        assertEquals(
            32,
            TimeFxBudgetPolicy.maxSlots(
                HardwareTier.TIER_3,
                export = true,
                width = 480,
                height = 270,
                exportBudgetBytes =
                    frameBytes * 32,
            ),
        )
        // exportBudget exactly 1 frame -> 1
        assertEquals(
            1,
            TimeFxBudgetPolicy.maxSlots(
                HardwareTier.TIER_3,
                export = true,
                width = 480,
                height = 270,
                exportBudgetBytes = frameBytes,
            ),
        )
        // huge budget -> clamp 32
        assertEquals(
            32,
            TimeFxBudgetPolicy.maxSlots(
                HardwareTier.TIER_3,
                export = true,
                width = 480,
                height = 270,
                exportBudgetBytes =
                    frameBytes * 1000,
            ),
        )
        // zero budget -> at least 1
        assertTrue(
            TimeFxBudgetPolicy.maxSlots(
                HardwareTier.TIER_3,
                export = true,
                width = 480,
                height = 270,
                exportBudgetBytes = 0,
            ) >=
                1,
        )
    }
}
