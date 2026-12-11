package com.kinetix3d.render.kernels

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CubeLutParserTest {
    private fun cubeText(
        size: Int,
        value: (Int, Int, Int) -> Triple<Float, Float, Float>,
    ): String {
        val sb = StringBuilder()
        sb.append("TITLE \"Test\"\nLUT_3D_SIZE $size\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n")
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    val (vr, vg, vb) = value(r, g, b)
                    sb.append("$vr $vg $vb\n")
                }
            }
        }
        return sb.toString()
    }

    @Test
    fun `parses 2 and 17 cube identity luts`() {
        val lut2 = CubeLutParser.parse(cubeText(2) { r, g, b -> Triple(r.toFloat(), g.toFloat(), b.toFloat()) })
        assertTrue(lut2.isSuccess)
        assertEquals(2, lut2.getOrNull()?.size)
        assertEquals(24, lut2.getOrNull()?.rgbData?.size)
        val lut17 =
            CubeLutParser.parse(
                cubeText(17) { r, g, b ->
                    Triple(r / 16f, g / 16f, b / 16f)
                },
            )
        assertTrue(lut17.isSuccess)
        assertEquals(17, lut17.getOrNull()?.size)
        val bytes = lut17.getOrNull()!!.toRgba8Bytes()
        assertEquals(17 * 17 * 17 * 4, bytes.size)
        assertEquals(255.toByte(), bytes[3])
    }

    @Test
    fun `rejects truncated nan oversized and bad size inputs`() {
        val truncated =
            cubeText(2) { r, g, b -> Triple(r.toFloat(), g.toFloat(), b.toFloat()) }
                .trimEnd()
                .lines()
                .dropLast(1)
                .joinToString("\n")
        assertTrue(CubeLutParser.parse(truncated).isFailure)
        val nan = cubeText(2) { _, _, _ -> Triple(Float.NaN, 0f, 0f) }
        assertTrue(CubeLutParser.parse(nan).isFailure)
        val inf = cubeText(2) { _, _, _ -> Triple(Float.POSITIVE_INFINITY, 0f, 0f) }
        assertTrue(CubeLutParser.parse(inf).isFailure)
        val oversizedBytes = "x".repeat(CubeLutParser.MAX_CUBE_BYTES + 1)
        assertTrue(CubeLutParser.parse(oversizedBytes).isFailure)
        val oversizedLines =
            buildString {
                append("LUT_3D_SIZE 2\n")
                repeat(CubeLutParser.MAX_CUBE_LINES + 5) { append("0 0 0\n") }
            }
        assertTrue(CubeLutParser.parse(oversizedLines).isFailure)
        val badSize =
            cubeText(2) { r, g, b -> Triple(r.toFloat(), g.toFloat(), b.toFloat()) }
                .replace("LUT_3D_SIZE 2", "LUT_3D_SIZE 1")
        assertTrue(CubeLutParser.parse(badSize).isFailure)
    }

    @Test
    fun `all six builtin presets are distinct non-identity transforms`() {
        val luts = (0..6).map { CubeLutParser.builtinLut(it) }
        val identity = luts[0]
        for (preset in 1..6) {
            val lut = luts[preset]
            var differs = false
            for (i in lut.rgbData.indices) {
                if (lut.rgbData[i] != identity.rgbData[i]) {
                    differs = true
                    break
                }
            }
            assertTrue(differs, "preset $preset is identity")
        }
        // Presets are pairwise distinct somewhere.
        for (a in 1..6) {
            for (b in a + 1..6) {
                val la = luts[a].rgbData
                val lb = luts[b].rgbData
                assertTrue(la.indices.any { la[it] != lb[it] }, "presets $a/$b identical")
            }
        }
        assertEquals(17, identity.size)
        assertEquals(17 * 17 * 17 * 4, identity.toRgba8Bytes().size)
    }
}
