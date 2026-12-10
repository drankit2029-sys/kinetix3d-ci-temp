/*
 * Kinetix3D Studio — engine-render
 * Pure-Kotlin 256x1 RGBA curves LUT builder: Fritsch-Carlson monotone cubic
 * Hermite spline through (0,0), (0.25,shadows), (0.5,midtones), (0.75,highlights),
 * (1,1). Monotonicity is guaranteed (zero overshoot) for any finite inputs.
 */

package com.kinetix3d.render.kernels

import kotlin.math.min
import kotlin.math.roundToInt

object ColorCurvesLutBuilder {
    const val LUT_ENTRIES: Int = 256

    private val XS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

    /** Monotone-enforced control Y values for one channel. */
    fun controlPoints(
        shadowsY: Float,
        midtonesY: Float,
        highlightsY: Float,
    ): FloatArray {
        val ys =
            floatArrayOf(
                0f,
                shadowsY.coerceIn(0f, 1f),
                midtonesY.coerceIn(0f, 1f),
                highlightsY.coerceIn(0f, 1f),
                1f,
            )
        for (i in 1 until ys.size) {
            if (ys[i] < ys[i - 1]) ys[i] = ys[i - 1]
        }
        return ys
    }

    /** Fritsch-Carlson monotone cubic Hermite evaluation. */
    fun evaluate(
        x: Float,
        ys: FloatArray,
    ): Float {
        val cx = x.coerceIn(0f, 1f)
        val slopes = FloatArray(ys.size)
        val deltas = FloatArray(ys.size - 1)
        for (k in 0 until deltas.size) {
            deltas[k] = (ys[k + 1] - ys[k]) / (XS[k + 1] - XS[k])
        }
        slopes[0] = deltas[0]
        slopes[slopes.lastIndex] = deltas[deltas.lastIndex]
        for (k in 1 until slopes.lastIndex) {
            val d0 = deltas[k - 1]
            val d1 = deltas[k]
            slopes[k] =
                if (d0 * d1 <= 0f) {
                    0f
                } else {
                    val m = 2f / (1f / d0 + 1f / d1)
                    min(m, 3f * min(d0, d1))
                }
        }
        var seg = 0
        while (seg < XS.lastIndex - 1 && cx > XS[seg + 1]) seg++
        val x0 = XS[seg]
        val x1 = XS[seg + 1]
        val h = x1 - x0
        val t = (cx - x0) / h
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2
        val y =
            h00 * ys[seg] + h10 * h * slopes[seg] + h01 * ys[seg + 1] + h11 * h * slopes[seg + 1]
        return y.coerceIn(0f, 1f)
    }

    /**
     * Builds a 256x1 RGBA8 LUT (R, G, B, Luma per entry). Per-channel midtone
     * offsets shift that channel's midtone control point by `channelMid - 0.5`.
     */
    fun buildRgba8Lut256(
        shadowsY: Float,
        midtonesY: Float,
        highlightsY: Float,
        rMid: Float = 0.5f,
        gMid: Float = 0.5f,
        bMid: Float = 0.5f,
    ): ByteArray {
        val master = controlPoints(shadowsY, midtonesY, highlightsY)
        val rCurve = controlPoints(shadowsY, midtonesY + (rMid - 0.5f), highlightsY)
        val gCurve = controlPoints(shadowsY, midtonesY + (gMid - 0.5f), highlightsY)
        val bCurve = controlPoints(shadowsY, midtonesY + (bMid - 0.5f), highlightsY)
        val out = ByteArray(LUT_ENTRIES * 4)
        val prev = IntArray(4)
        for (i in 0 until LUT_ENTRIES) {
            val x = i / (LUT_ENTRIES - 1).toFloat()
            val values =
                intArrayOf(
                    (evaluate(x, rCurve) * 255f).roundToInt().coerceIn(0, 255),
                    (evaluate(x, gCurve) * 255f).roundToInt().coerceIn(0, 255),
                    (evaluate(x, bCurve) * 255f).roundToInt().coerceIn(0, 255),
                    (evaluate(x, master) * 255f).roundToInt().coerceIn(0, 255),
                )
            // Byte-level cumulative max: float plateau noise can never flip a byte down.
            for (c in 0..3) {
                val v = maxOf(values[c], prev[c])
                prev[c] = v
                out[i * 4 + c] = v.toByte()
            }
        }
        return out
    }
}
