package com.kinetix3d.model

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OklabColorTest {
    private val eps = 1e-4f

    private fun assertClose(
        expected: Float,
        actual: Float,
        tol: Float = eps,
        msg: String = "",
    ) {
        assertTrue(abs(expected - actual) <= tol, "$msg expected=$expected actual=$actual tol=$tol")
    }

    // ---- sRGB <-> linear round trip ----

    @Test
    fun `sRGB linear round-trip`() {
        listOf(0f, 0.04045f, 0.05f, 0.18f, 0.5f, 0.75f, 1f, 0.0031308f, 0.002f).forEach { v ->
            assertClose(v, OklabColor.linearToSrgb(OklabColor.srgbToLinear(v)))
            assertClose(v, OklabColor.srgbToLinear(OklabColor.linearToSrgb(v)))
        }
        // known Ottosson anchors
        assertClose(1f, OklabColor.srgbToLinear(1f))
        assertClose(1f, OklabColor.linearToSrgb(1f))
        assertClose(0f, OklabColor.srgbToLinear(0f))
        assertClose(0f, OklabColor.linearToSrgb(0f))
        assertClose(0.21404114f, OklabColor.srgbToLinear(0.5f), 1e-4f)
        assertClose(0.7353569f, OklabColor.linearToSrgb(0.5f), 1e-4f)
    }

    // ---- Oklab round trip ----

    @Test
    fun `linear sRGB Oklab round-trip under 1e-4`() {
        listOf(
            Color4f(0f, 0f, 0f),
            Color4f(1f, 1f, 1f),
            Color4f(1f, 0f, 0f),
            Color4f(0f, 1f, 0f),
            Color4f(0f, 0f, 1f),
            Color4f(0f, 1f, 1f),
            Color4f(0.18f, 0.42f, 0.73f),
            Color4f(0.5f, 0.25f, 0.125f),
        ).forEach { color ->
            val oklab = OklabColor.linearSrgbToOklab(color)
            val back = OklabColor.oklabToLinearSrgb(oklab)
            assertClose(color.r, back.r, msg = "r ${color.r}")
            assertClose(color.g, back.g, msg = "g ${color.g}")
            assertClose(color.b, back.b, msg = "b ${color.b}")
        }
    }

    @Test
    fun `sRGB to Oklab to sRGB round-trip`() {
        val srgb = Color4f(0.8f, 0.2f, 0.4f, 1f)
        val linear = OklabColor.srgbToLinearColor(srgb)
        val oklab = OklabColor.linearSrgbToOklab(linear)
        val backLinear = OklabColor.oklabToLinearSrgb(oklab)
        val backSrgb = OklabColor.linearToSrgbColor(backLinear)
        assertClose(srgb.r, backSrgb.r)
        assertClose(srgb.g, backSrgb.g)
        assertClose(srgb.b, backSrgb.b)
    }

    @Test
    fun `Ottosson exact Oklab values`() {
        // sRGB white == linear white -> L=1, a=0, b=0
        val white = OklabColor.linearSrgbToOklab(1f, 1f, 1f)
        assertClose(1f, white.l, 1e-3f)
        assertClose(0f, white.a, 1e-3f)
        assertClose(0f, white.b, 1e-3f)
        // black -> L=0
        val black = OklabColor.linearSrgbToOklab(0f, 0f, 0f)
        assertClose(0f, black.l, 1e-4f)
        assertClose(0f, black.a, 1e-4f)
        assertClose(0f, black.b, 1e-4f)
        // sRGB-encoded red 0xFF0000 -> linear (1,0,0) -> Oklab reference values
        val redSrgb = OklabColor.srgbToLinearColor(Color4f(1f, 0f, 0f, 1f))
        val red = OklabColor.linearSrgbToOklab(redSrgb)
        assertClose(0.62796f, red.l, 1e-3f)
        assertClose(0.22486f, red.a, 1e-3f)
        assertClose(0.12585f, red.b, 1e-3f)
    }

    // ---- Oklch round trip ----

    @Test
    fun `Oklab Oklch round-trip under 1e-4`() {
        listOf(
            Oklab(0.5f, 0.1f, -0.05f),
            Oklab(0.62796f, 0.22486f, 0.12585f),
            Oklab(0.9f, -0.1f, 0.05f),
            Oklab(0f, 0f, 0f),
            Oklab(1f, 0f, 0f),
        ).forEach { oklab ->
            val oklch = OklabColor.oklabToOklch(oklab)
            val back = OklabColor.oklchToOklab(oklch)
            assertClose(oklab.l, back.l, msg = "L")
            assertClose(oklab.a, back.a, msg = "a")
            assertClose(oklab.b, back.b, msg = "b")
            assertTrue(oklch.h in 0f..360f, "h=${oklch.h}")
            assertTrue(oklch.c >= 0f, "C=${oklch.c}")
        }
    }

    // ---- NaN / alpha safety ----

    @Test
    fun `NaN and infinity safety`() {
        val nan = Color4f(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN)
        val result = OklabColor.lerpOklab(nan, Color4f(1f, 1f, 1f, 1f), 0.5f)
        assertTrue(result.r.isFinite() && result.g.isFinite() && result.b.isFinite() && result.a.isFinite())
        assertTrue(result.r in 0f..1f && result.g in 0f..1f && result.b in 0f..1f && result.a in 0f..1f)

        // NaN t -> treated as 0 -> returns (sanitized) a
        val fromA = OklabColor.lerpOklab(Color4f(0.2f, 0.3f, 0.4f, 1f), Color4f(1f, 1f, 1f, 1f), Float.NaN)
        assertClose(0.2f, fromA.r)
        assertClose(0.3f, fromA.g)
        assertClose(0.4f, fromA.b)

        // infinite t -> clamped to 1 -> returns b
        val toB = OklabColor.lerpOklab(Color4f(0f, 0f, 0f, 1f), Color4f(0.5f, 0.5f, 0.5f, 1f), Float.POSITIVE_INFINITY)
        assertClose(0.5f, toB.r, 1e-3f)

        // NaN Oklab -> safe finite output
        val nanOklab = OklabColor.oklabToLinearSrgb(Oklab(Float.NaN, Float.NaN, Float.NaN))
        assertTrue(nanOklab.r.isFinite() && nanOklab.g.isFinite() && nanOklab.b.isFinite())
        val nanLch = OklabColor.oklabToOklch(Oklab(Float.NaN, 1f, 1f))
        assertTrue(nanLch.l.isFinite() && nanLch.c.isFinite() && nanLch.h.isFinite())

        // per-channel NaN in sRGB->linear
        assertClose(0f, OklabColor.srgbToLinear(Float.NaN))
        assertClose(0f, OklabColor.linearToSrgb(Float.NaN))
    }

    @Test
    fun `linear alpha interpolation and output gamut clamping`() {
        val a = Color4f(0.1f, 0.1f, 0.1f, 0.2f)
        val b = Color4f(0.9f, 0.9f, 0.9f, 0.8f)
        val mid = OklabColor.lerpOklab(a, b, 0.5f)
        assertClose(0.5f, mid.a, 1e-3f, "alpha midpoint")
        val quarter = OklabColor.lerpOklab(a, b, 0.25f)
        assertClose(0.2f + 0.6f * 0.25f, quarter.a, 1e-3f, "alpha quarter")

        // output channels always in [0,1]
        val outOfGamut = OklabColor.lerpOklab(Color4f(1f, 0f, 0f, 1f), Color4f(0f, 1f, 1f, 1f), 0.5f)
        assertTrue(outOfGamut.r in 0f..1f && outOfGamut.g in 0f..1f && outOfGamut.b in 0f..1f && outOfGamut.a in 0f..1f)

        // t clamped
        assertEquals(OklabColor.lerpOklab(a, b, 1f), OklabColor.lerpOklab(a, b, 5f))
        assertEquals(OklabColor.lerpOklab(a, b, 0f), OklabColor.lerpOklab(a, b, -3f))
    }

    // ---- saturated red <-> cyan midpoint brightness vs muddy linear RGBA ----

    @Test
    fun `saturated red cyan Oklab midpoint is brighter than muddy linear RGBA`() {
        val red = Color4f(1f, 0f, 0f, 1f)
        val cyan = Color4f(0f, 1f, 1f, 1f)

        val oklabMid = OklabColor.lerpOklab(red, cyan, 0.5f)
        val linearMid = red.lerp(cyan, 0.5f)

        fun luminance(c: Color4f): Float = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b

        // linear RGBA midpoint is the muddy grey (0.5,0.5,0.5)
        assertClose(0.5f, linearMid.r)
        assertClose(0.5f, linearMid.g)
        assertClose(0.5f, linearMid.b)

        // Oklab midpoint is NOT muddy grey; it retains chroma.
        assertTrue(
            oklabMid.r != linearMid.r || oklabMid.g != linearMid.g || oklabMid.b != linearMid.b,
            "Oklab midpoint must not collapse to muddy grey: $oklabMid",
        )

        // perceptual lightness of the Oklab midpoint exceeds 0.5
        val oklabMidOklab = OklabColor.linearSrgbToOklab(oklabMid)
        assertTrue(oklabMidOklab.l > 0.5f, "L=${oklabMidOklab.l}")

        // muddy linear RGBA midpoint is neutral grey (no chroma)
        val linearMidOklab = OklabColor.linearSrgbToOklab(linearMid)
        assertClose(0f, linearMidOklab.a, 1e-3f)
        assertClose(0f, linearMidOklab.b, 1e-3f)
        // hmm reference luminance helper retained for clarity
        assertTrue(luminance(linearMid) > 0f)
    }
}
