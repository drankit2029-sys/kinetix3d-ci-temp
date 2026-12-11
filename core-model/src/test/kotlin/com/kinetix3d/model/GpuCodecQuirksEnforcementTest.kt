package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpuCodecQuirksEnforcementTest {
    @Test
    fun apiPre31ForcesSdrToneMap() {
        for (sdk in listOf(26, 28, 30)) {
            val quirks = GpuCodecQuirksRegistry.resolve(null, sdkInt = sdk)
            assertTrue(quirks.forceSdrToneMap, "sdk=$sdk")
            assertTrue("api_pre_31_hdr" in quirks.matchedRules, "sdk=$sdk")
        }
        for (sdk in listOf(31, 34)) {
            val quirks = GpuCodecQuirksRegistry.resolve(null, sdkInt = sdk)
            assertFalse(quirks.forceSdrToneMap, "sdk=$sdk")
            assertFalse("api_pre_31_hdr" in quirks.matchedRules, "sdk=$sdk")
        }
    }

    @Test
    fun exynosMaliG68RuleMatchesSmM366bAndS5e8835() {
        val bySoc = GpuCodecQuirksRegistry.resolve("Mali-G68 MC4", socModel = "s5e8835")
        val byDevice = GpuCodecQuirksRegistry.resolve("Mali-G68 MC4", deviceModel = "SM-M366B")
        for (quirks in listOf(bySoc, byDevice)) {
            assertTrue(quirks.forceHighpFragment)
            assertEquals(3, quirks.maxHwDecodersOverride)
            assertEquals(listOf("mali", "exynos_mali_g68"), quirks.matchedRules)
        }
    }

    @Test
    fun standaloneMaliG68PreservesLegacyMatchedRules() {
        val quirks = GpuCodecQuirksRegistry.resolve("Mali-G68 MC4")
        assertEquals(listOf("mali"), quirks.matchedRules)
    }

    @Test
    fun overrideProviderOnlyTightensNeverLoosens() {
        // MediaTek base quirks: SDR tone-map forced + 2 decoders.
        val loosening =
            GpuCodecQuirksOverrideProvider { _, _, _, _ ->
                GpuCodecQuirks(forceSdrToneMap = false, maxHwDecodersOverride = 8)
            }
        val mediatek =
            GpuCodecQuirksRegistry.resolve(
                glRenderer = "Mali-G57 MC2",
                socModel = "Dimensity 920",
                overrideProvider = loosening,
            )
        assertTrue(mediatek.forceSdrToneMap)
        assertEquals(2, mediatek.maxHwDecodersOverride)
        assertEquals(listOf("mali", "mediatek", "override"), mediatek.matchedRules)

        // API 29 base quirks cannot be loosened either.
        val api29 = GpuCodecQuirksRegistry.resolve(null, sdkInt = 29, overrideProvider = loosening)
        assertTrue(api29.forceSdrToneMap)
        assertEquals(listOf("api_pre_31_hdr", "override"), api29.matchedRules)

        // A genuinely tightening override is applied.
        val tightening =
            GpuCodecQuirksOverrideProvider { _, _, _, _ ->
                GpuCodecQuirks(
                    maxHwDecodersOverride = 1,
                    disableFilament3d = true,
                    disableProxyWorker = true,
                )
            }
        val tightened = GpuCodecQuirksRegistry.resolve(null, overrideProvider = tightening)
        assertEquals(1, tightened.maxHwDecodersOverride)
        assertTrue(tightened.disableFilament3d)
        assertTrue(tightened.disableProxyWorker)
        assertEquals(listOf("override"), tightened.matchedRules)
    }

    @Test
    fun catalogCoreV100SizeRemains14() {
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)
    }
}
