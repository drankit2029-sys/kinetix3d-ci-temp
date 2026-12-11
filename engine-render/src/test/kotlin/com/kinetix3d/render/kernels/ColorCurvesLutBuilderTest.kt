package com.kinetix3d.render.kernels

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorCurvesLutBuilderTest {
    private fun u(b: Byte): Int = b.toInt() and 0xFF

    @Test
    fun `output is monotone non-decreasing with correct endpoints`() {
        val lut = ColorCurvesLutBuilder.buildRgba8Lut256(0.1f, 0.6f, 0.9f)
        assertEquals(256 * 4, lut.size)
        for (channel in 0..3) {
            assertEquals(0, u(lut[channel]), "channel $channel start")
            assertEquals(255, u(lut[255 * 4 + channel]), "channel $channel end")
            for (i in 1 until 256) {
                assertTrue(u(lut[i * 4 + channel]) >= u(lut[(i - 1) * 4 + channel]), "channel $channel at $i")
            }
        }
    }

    @Test
    fun `shadow midtone highlight control points shape the curve`() {
        val lifted = ColorCurvesLutBuilder.buildRgba8Lut256(0.4f, 0.65f, 0.85f)
        val lowered = ColorCurvesLutBuilder.buildRgba8Lut256(0.05f, 0.3f, 0.6f)
        // At x=0.25 (index ~64) lifted shadows sit above lowered shadows.
        assertTrue(u(lifted[64 * 4]) > u(lowered[64 * 4]))
        assertTrue(u(lifted[64 * 4]) > 64)
        // Identity-ish default control points pass through near-linear.
        val identity = ColorCurvesLutBuilder.buildRgba8Lut256(0.25f, 0.5f, 0.75f)
        assertEquals(128, u(identity[128 * 4]), "midtone midpoint")
    }

    @Test
    fun `per channel midtone offsets diverge channels`() {
        val lut = ColorCurvesLutBuilder.buildRgba8Lut256(0.25f, 0.5f, 0.75f, rMid = 0.75f, gMid = 0.25f, bMid = 0.5f)
        assertTrue(u(lut[128 * 4]) > u(lut[128 * 4 + 1]))
        assertTrue(u(lut[128 * 4 + 1]) < 128)
    }

    @Test
    fun `non monotonic control inputs are enforced monotone`() {
        val lut = ColorCurvesLutBuilder.buildRgba8Lut256(0.9f, 0.1f, 0.2f)
        for (i in 1 until 256) {
            assertTrue(u(lut[i * 4]) >= u(lut[(i - 1) * 4]), "at $i")
        }
    }
}
