package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpuCodecQuirksRegistryTest {
    @Test
    fun maliForcesHighpFragment() {
        val quirks = GpuCodecQuirksRegistry.resolve("Mali-G68 MC4")
        assertTrue(quirks.forceHighpFragment)
        assertEquals(listOf("mali"), quirks.matchedRules)
    }

    @Test
    fun adreno6xxCapsDecodersAtThree() {
        val quirks = GpuCodecQuirksRegistry.resolve("Adreno (TM) 640")
        assertEquals(3, quirks.maxHwDecodersOverride)
        assertEquals(listOf("adreno6xx"), quirks.matchedRules)
    }

    @Test
    fun adreno7xxIsBaselineClean() {
        val quirks = GpuCodecQuirksRegistry.resolve("Adreno (TM) 740")
        assertNull(quirks.maxHwDecodersOverride)
        assertTrue("adreno7xx" in quirks.matchedRules)
        assertEquals(false, quirks.forceHighpFragment)
        assertEquals(false, quirks.disableEgl15Sync)
        assertEquals(false, quirks.forceSdrToneMap)
    }

    @Test
    fun powerVrDisablesEgl15Sync() {
        val quirks = GpuCodecQuirksRegistry.resolve("PowerVR Rogue GE8320")
        assertTrue(quirks.disableEgl15Sync)
        assertTrue(quirks.forceHighpFragment)
        assertEquals(2, quirks.maxHwDecodersOverride)
        assertEquals(listOf("powervr"), quirks.matchedRules)
    }

    @Test
    fun mediaTekForcesSdrToneMap() {
        for (soc in listOf("MT6789", "Dimensity 920", "Helio G99")) {
            val quirks = GpuCodecQuirksRegistry.resolve("Mali-G57 MC2", socModel = soc)
            assertTrue(quirks.forceSdrToneMap, "soc=$soc")
            assertEquals(2, quirks.maxHwDecodersOverride, "soc=$soc")
        }
    }

    @Test
    fun killSwitchOverridesBuiltInRules() {
        val killSwitch =
            RemoteKillSwitchConfig(
                disableHdrToneMap = true,
                disableEgl15Sync = true,
                maxHwDecodersOverride = 1,
            )
        val quirks =
            GpuCodecQuirksRegistry.resolve(
                glRenderer = "Mali-G68",
                killSwitch = killSwitch,
            )
        assertTrue(quirks.forceSdrToneMap)
        assertTrue(quirks.disableEgl15Sync)
        assertEquals(1, quirks.maxHwDecodersOverride)
    }

    @Test
    fun killSwitchDisablesActiveFeatures() {
        val killSwitch =
            RemoteKillSwitchConfig(
                disableFilament3d = true,
                disableGlslSandbox = true,
                disableProxyWorker = true,
            )
        val quirks = GpuCodecQuirksRegistry.resolve(null, killSwitch = killSwitch)
        assertTrue(quirks.disableFilament3d)
        assertTrue(quirks.disableGlslSandbox)
        assertTrue(quirks.disableProxyWorker)
        assertEquals(emptyList(), quirks.matchedRules)
    }

    @Test
    fun decoderOverrideIsClampedToOne() {
        val quirks =
            GpuCodecQuirksRegistry.resolve(
                null,
                killSwitch = RemoteKillSwitchConfig(maxHwDecodersOverride = 0),
            )
        assertEquals(1, quirks.maxHwDecodersOverride)
    }
}
