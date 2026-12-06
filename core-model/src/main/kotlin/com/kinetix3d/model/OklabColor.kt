/*
 * Kinetix3D Studio — core-model
 * Björn Ottosson's Oklab perceptual color space (https://bottosson.github.io/posts/oklab/).
 *
 * Exact reference conversion matrices, pure Kotlin, no allocations beyond the
 * result types. NaN / non-finite inputs are sanitized; conversions themselves
 * are NOT gamut-clamped (Ottosson-exact); only [OklabColor.lerpOklab] clamps
 * output channels to [0, 1]. All sRGB<->linear helpers operate per channel.
 */

package com.kinetix3d.model

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Oklab perceptual color: `l` lightness, `a` green↔red, `b` blue↔yellow. */
@Serializable
data class Oklab(
    val l: Float,
    val a: Float,
    val b: Float,
)

/** Oklab cylindrical form: `l` lightness, `c` chroma, `h` hue in degrees [0, 360). */
@Serializable
data class Oklch(
    val l: Float,
    val c: Float,
    val h: Float,
)

object OklabColor {
    /** sRGB transfer function, per channel. Non-finite -> 0. */
    fun srgbToLinear(c: Float): Float {
        if (!c.isFinite()) return 0f
        return if (c >= 0.04045f) ((c + 0.055f) / 1.055f).pow(2.4f) else c / 12.92f
    }

    /** Inverse sRGB transfer function, per channel. Non-finite -> 0. */
    fun linearToSrgb(c: Float): Float {
        if (!c.isFinite()) return 0f
        return if (c >= 0.0031308f) 1.055f * c.pow(1f / 2.4f) - 0.055f else 12.92f * c
    }

    /** sRGB-encoded color -> linear-light sRGB color (alpha preserved, sanitized). */
    fun srgbToLinearColor(color: Color4f): Color4f =
        Color4f(srgbToLinear(color.r), srgbToLinear(color.g), srgbToLinear(color.b), sanitizeAlpha(color.a))

    /** Linear-light sRGB color -> sRGB-encoded color (alpha preserved, sanitized). */
    fun linearToSrgbColor(color: Color4f): Color4f =
        Color4f(linearToSrgb(color.r), linearToSrgb(color.g), linearToSrgb(color.b), sanitizeAlpha(color.a))

    /** Ottosson `linear_srgb_to_oklab`. Non-finite channels are treated as 0. */
    fun linearSrgbToOklab(
        r: Float,
        g: Float,
        b: Float,
    ): Oklab {
        val rl = finiteOrZero(r)
        val gl = finiteOrZero(g)
        val bl = finiteOrZero(b)

        val l = 0.4122214708f * rl + 0.5363325363f * gl + 0.0514459929f * bl
        val m = 0.2119034982f * rl + 0.6806995451f * gl + 0.1073969566f * bl
        val s = 0.0883024619f * rl + 0.2817188376f * gl + 0.6299787005f * bl

        val lCbrt = cbrt(l)
        val mCbrt = cbrt(m)
        val sCbrt = cbrt(s)

        return Oklab(
            l = 0.2104542553f * lCbrt + 0.7936177850f * mCbrt - 0.0040720468f * sCbrt,
            a = 1.9779984951f * lCbrt - 2.4285922050f * mCbrt + 0.4505937099f * sCbrt,
            b = 0.0259040371f * lCbrt + 0.7827717669f * mCbrt - 0.8086757660f * sCbrt,
        )
    }

    fun linearSrgbToOklab(color: Color4f): Oklab = linearSrgbToOklab(color.r, color.g, color.b)

    fun linearSrgbToOklab(color: Vec3): Oklab = linearSrgbToOklab(color.x, color.y, color.z)

    /** Ottosson `oklab_to_linear_srgb`. NOT gamut-clamped; NaN-safe; result alpha = 1. */
    fun oklabToLinearSrgb(oklab: Oklab): Color4f {
        val rgb = oklabToLinearSrgb3(oklab)
        return Color4f(rgb.x, rgb.y, rgb.z, 1f)
    }

    /** Ottosson `oklab_to_linear_srgb` returning an unclamped RGB triple; NaN-safe. */
    fun oklabToLinearSrgb3(oklab: Oklab): Vec3 {
        val l = finiteOrZero(oklab.l)
        val a = finiteOrZero(oklab.a)
        val b = finiteOrZero(oklab.b)

        val lCbrt = l + 0.3963377774f * a + 0.2158037573f * b
        val mCbrt = l - 0.1055613458f * a - 0.0638541728f * b
        val sCbrt = l - 0.0894841775f * a - 1.2914855480f * b

        val lCube = lCbrt * lCbrt * lCbrt
        val mCube = mCbrt * mCbrt * mCbrt
        val sCube = sCbrt * sCbrt * sCbrt

        return Vec3(
            +4.0767416621f * lCube - 3.3077115913f * mCube + 0.2309699292f * sCube,
            -1.2684380046f * lCube + 2.6097574011f * mCube - 0.3413193965f * sCube,
            -0.0041960863f * lCube - 0.7034186147f * mCube + 1.7076147010f * sCube,
        )
    }

    /** Gamut-clamped variant of [oklabToLinearSrgb]; output channels in [0,1]. */
    fun oklabToLinearSrgbClamped(oklab: Oklab): Color4f {
        val rgb = oklabToLinearSrgb3(oklab)
        return Color4f(clamp01(rgb.x), clamp01(rgb.y), clamp01(rgb.z), 1f)
    }

    /** Oklab -> Oklch (h in degrees [0, 360)). */
    fun oklabToOklch(oklab: Oklab): Oklch {
        val l = finiteOrZero(oklab.l)
        val a = finiteOrZero(oklab.a)
        val b = finiteOrZero(oklab.b)
        val c = sqrt(a * a + b * b)
        var h = Math.toDegrees(atan2(b, a).toDouble()).toFloat()
        if (h < 0f) h += 360f
        if (h >= 360f) h -= 360f
        if (!h.isFinite()) h = 0f
        return Oklch(l = l, c = c, h = h)
    }

    fun oklabToOklch(
        l: Float,
        a: Float,
        b: Float,
    ): Oklch = oklabToOklch(Oklab(l, a, b))

    /** Oklch -> Oklab. h in degrees. */
    fun oklchToOklab(oklch: Oklch): Oklab {
        val l = finiteOrZero(oklch.l)
        val c = finiteOrZero(oklch.c)
        val hRad = Math.toRadians(finiteOrZero(oklch.h).toDouble()).toFloat()
        return Oklab(l = l, a = c * cos(hRad), b = c * sin(hRad))
    }

    fun oklchToOklab(
        l: Float,
        c: Float,
        h: Float,
    ): Oklab = oklchToOklab(Oklch(l, c, h))

    /**
     * Interpolate [a] -> [b] in Oklab space at [t] (clamped [0,1]; non-finite guarded),
     * linear alpha interpolation, NaN/±Inf guards, output channels clamped [0,1].
     *
     * Inputs are linear-light sRGB [Color4f]; output is linear-light sRGB.
     */
    fun lerpOklab(
        a: Color4f,
        b: Color4f,
        t: Float,
    ): Color4f {
        val safeT =
            when {
                t.isNaN() -> 0f
                t == Float.POSITIVE_INFINITY -> 1f
                t == Float.NEGATIVE_INFINITY -> 0f
                else -> t.coerceIn(0f, 1f)
            }
        val aSafe = sanitizeColor(a)
        val bSafe = sanitizeColor(b)

        val okA = linearSrgbToOklab(aSafe.r, aSafe.g, aSafe.b)
        val okB = linearSrgbToOklab(bSafe.r, bSafe.g, bSafe.b)

        val l = lerp(okA.l, okB.l, safeT)
        val oa = lerp(okA.a, okB.a, safeT)
        val ob = lerp(okA.b, okB.b, safeT)
        val alpha = lerp(aSafe.a, bSafe.a, safeT)

        val rgb = oklabToLinearSrgb3(Oklab(l, oa, ob))
        return Color4f(
            r = clamp01(rgb.x),
            g = clamp01(rgb.y),
            b = clamp01(rgb.z),
            a = clamp01(alpha),
        )
    }

    private fun lerp(
        from: Float,
        to: Float,
        t: Float,
    ): Float = from + (to - from) * t

    private fun cbrt(value: Float): Float =
        if (value == 0f || !value.isFinite()) 0f else Math.cbrt(value.toDouble()).toFloat()

    private fun finiteOrZero(value: Float): Float = if (value.isFinite()) value else 0f

    private fun sanitizeAlpha(value: Float): Float = if (value.isFinite()) value else 1f

    private fun sanitizeColor(color: Color4f): Color4f =
        Color4f(
            r = finiteOrZero(color.r),
            g = finiteOrZero(color.g),
            b = finiteOrZero(color.b),
            a = sanitizeAlpha(color.a),
        )

    private fun clamp01(value: Float): Float = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
}
