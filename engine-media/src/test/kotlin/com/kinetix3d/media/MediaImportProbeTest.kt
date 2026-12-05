package com.kinetix3d.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaImportProbeTest {
    @Test
    fun `classifyVfr detects cfr vfr and reordered bframes`() {
        // CFR 30fps
        val cfr = (0 until 30).map { it * 33_333L }
        val (fpsCfr, vfrCfr) = MediaImportProbe.classifyVfr(cfr)
        assertFalse(vfrCfr)
        assertTrue(fpsCfr in 29.0..31.0)

        // VFR jitter > 15%
        val vfr = listOf(0L, 33_333L, 80_000L, 100_000L, 150_000L, 166_666L)
        val (_, isVfr) = MediaImportProbe.classifyVfr(vfr)
        assertTrue(isVfr)

        // B-frame reordered timestamps (out of order input but sorted before classify in probe; here pass sorted)
        val reordered = listOf(0L, 33_333L, 66_666L, 100_000L, 133_333L).sorted()
        val (_, vfrReordered) = MediaImportProbe.classifyVfr(reordered)
        assertFalse(vfrReordered)
    }

    @Test
    fun `computeFastFingerprint is deterministic`() {
        val tmp = File.createTempFile("kinetix-fp", ".bin")
        try {
            tmp.writeBytes(ByteArray(200_000) { (it % 251).toByte() })
            val a = MediaImportProbe.computeFastFingerprint(tmp)
            val b = MediaImportProbe.computeFastFingerprint(tmp)
            assertEquals(a, b)
            assertTrue(a.length == 64)
        } finally {
            tmp.delete()
        }
    }
}
