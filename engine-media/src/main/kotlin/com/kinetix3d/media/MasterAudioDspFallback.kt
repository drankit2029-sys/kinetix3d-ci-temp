/*
 * Kinetix3D Studio — :engine-media
 * Pure-Kotlin mirror of the Rust fused master-bus DSP (TASK-P0D §1.2).
 * Math must match engine-media/rust `process_master_block` within 1e-5:
 * 80 Hz Butterworth HPF + 3-band EQ (200 Hz shelf / 1 kHz peak Q0.7 /
 * 4 kHz shelf) -> stereo-linked soft-knee compressor (6 dB knee) ->
 * master*makeup gain -> continuous tanh-knee soft limiter.
 */

package com.kinetix3d.media

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

object MasterAudioDspFallback {
    private class Biquad(
        val b0: Float,
        val b1: Float,
        val b2: Float,
        val a1: Float,
        val a2: Float,
    ) {
        fun process(
            x: Float,
            z: FloatArray,
            off: Int,
        ): Float {
            val y = b0 * x + z[off]
            z[off] = b1 * x - a1 * y + z[off + 1]
            z[off + 1] = b2 * x - a2 * y
            return y
        }

        companion object {
            fun identity() = Biquad(1f, 0f, 0f, 0f, 0f)

            fun shelf(
                rate: Float,
                freq: Float,
                gainDb: Float,
                high: Boolean,
            ): Biquad {
                if (abs(gainDb) < 0.001f) return identity()
                val a = 10f.pow(gainDb / 40f)
                val w0 = 2f * PI.toFloat() * freq / rate.coerceAtLeast(1f)
                val cosW = cos(w0)
                val alpha = sin(w0) / 2f * sqrt(2f)
                val twoSqrtAAlpha = 2f * sqrt(a) * alpha
                val coeffs =
                    if (high) {
                        floatArrayOf(
                            a * ((a + 1f) + (a - 1f) * cosW + twoSqrtAAlpha),
                            -2f * a * ((a - 1f) + (a + 1f) * cosW),
                            a * ((a + 1f) + (a - 1f) * cosW - twoSqrtAAlpha),
                            (a + 1f) - (a - 1f) * cosW + twoSqrtAAlpha,
                            2f * ((a - 1f) - (a + 1f) * cosW),
                            (a + 1f) - (a - 1f) * cosW - twoSqrtAAlpha,
                        )
                    } else {
                        floatArrayOf(
                            a * ((a + 1f) - (a - 1f) * cosW + twoSqrtAAlpha),
                            2f * a * ((a - 1f) - (a + 1f) * cosW),
                            a * ((a + 1f) - (a - 1f) * cosW - twoSqrtAAlpha),
                            (a + 1f) + (a - 1f) * cosW + twoSqrtAAlpha,
                            -2f * ((a - 1f) + (a + 1f) * cosW),
                            (a + 1f) - (a - 1f) * cosW - twoSqrtAAlpha,
                        )
                    }
                val a0 = coeffs[3]
                return Biquad(coeffs[0] / a0, coeffs[1] / a0, coeffs[2] / a0, coeffs[4] / a0, coeffs[5] / a0)
            }

            fun peak(
                rate: Float,
                freq: Float,
                q: Float,
                gainDb: Float,
            ): Biquad {
                if (abs(gainDb) < 0.001f) return identity()
                val a = 10f.pow(gainDb / 40f)
                val w0 = 2f * PI.toFloat() * freq / rate.coerceAtLeast(1f)
                val cosW = cos(w0)
                val alpha = sin(w0) / (2f * q.coerceAtLeast(0.01f))
                val b0 = 1f + alpha * a
                val b1 = -2f * cosW
                val b2 = 1f - alpha * a
                val a0 = 1f + alpha / a
                val a1 = -2f * cosW
                val a2 = 1f - alpha / a
                return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            }

            fun butterworthHighPass(
                rate: Float,
                freq: Float,
            ): Biquad {
                val w0 = 2f * PI.toFloat() * freq / rate.coerceAtLeast(1f)
                val cosW = cos(w0)
                val alpha = sin(w0) / (2f * (1f / sqrt(2f)))
                val b0 = (1f + cosW) / 2f
                val a0 = 1f + alpha
                return Biquad(b0 / a0, -(1f + cosW) / a0, b0 / a0, -2f * cosW / a0, (1f - alpha) / a0)
            }
        }
    }

    @Suppress("LongParameterList")
    fun processMasterBlock(
        samples: FloatArray,
        frameCount: Int,
        sampleRate: Float,
        masterGain: Float,
        lowDb: Float,
        midDb: Float,
        highDb: Float,
        highPassEnabled: Boolean,
        compThresholdDb: Float,
        compRatio: Float,
        compAttackMs: Float,
        compReleaseMs: Float,
        compMakeupDb: Float,
        limiterCeiling: Float,
        eqState: FloatArray,
        compState: FloatArray,
    ) {
        if (eqState.size < 16 || compState.size < 2) return
        val frames = minOf(frameCount.coerceAtLeast(0), samples.size / 2)
        if (frames == 0) return
        val rate = if (sampleRate.isFinite() && sampleRate > 0f) sampleRate else 48_000f
        val low = Biquad.shelf(rate, 200f, lowDb, high = false)
        val mid = Biquad.peak(rate, 1_000f, 0.7f, midDb)
        val high = Biquad.shelf(rate, 4_000f, highDb, high = true)
        val hpf = if (highPassEnabled) Biquad.butterworthHighPass(rate, 80f) else Biquad.identity()
        val compBypass = compRatio <= 1.001f || compThresholdDb >= 0f
        val attackCoeff = exp(-1f / ((compAttackMs / 1000f).coerceAtLeast(0.0001f) * rate))
        val releaseCoeff = exp(-1f / ((compReleaseMs / 1000f).coerceAtLeast(0.0001f) * rate))
        val kneeDb = 6f
        val makeup = if (compMakeupDb.isFinite()) 10f.pow(compMakeupDb.coerceIn(0f, 12f) / 20f) else 1f
        val ceiling = if (limiterCeiling.isFinite()) limiterCeiling.coerceIn(0.1f, 1f) else 0.98f
        val linearCeiling = 0.85f * ceiling
        val gain = if (masterGain.isFinite()) masterGain else 1f
        val totalGain = if (compBypass) gain else gain * makeup

        for (frame in 0 until frames) {
            val chOut = FloatArray(2)
            for (ch in 0 until 2) {
                val idx = frame * 2 + ch
                var x = samples[idx]
                if (!x.isFinite()) x = 0f
                x = hpf.process(x, eqState, 12 + ch * 2)
                val base = ch * 6
                x = low.process(x, eqState, base)
                x = mid.process(x, eqState, base + 2)
                x = high.process(x, eqState, base + 4)
                chOut[ch] = x
            }
            var compGain = 1f
            if (compBypass) {
                compState[1] = 0f
            } else {
                val peak = maxOf(kotlin.math.abs(chOut[0]), kotlin.math.abs(chOut[1]))
                val coeff = if (peak > compState[0]) attackCoeff else releaseCoeff
                compState[0] = coeff * compState[0] + (1f - coeff) * peak
                val envDb = 20f * log10(compState[0].coerceAtLeast(1e-6f))
                val overDb = envDb - compThresholdDb
                val grDb =
                    when {
                        overDb <= -kneeDb / 2f -> {
                            0f
                        }

                        overDb < kneeDb / 2f -> {
                            val x = overDb + kneeDb / 2f
                            (1f / compRatio.coerceAtLeast(1f) - 1f) * x * x / (2f * kneeDb)
                        }

                        else -> {
                            overDb / compRatio.coerceAtLeast(1f) - overDb
                        }
                    }
                val target = grDb.coerceAtMost(0f)
                compState[1] = coeff * compState[1] + (1f - coeff) * target
                compGain = 10f.pow(compState[1].coerceAtMost(0f) / 20f)
            }
            for (ch in 0 until 2) {
                val idx = frame * 2 + ch
                var y = chOut[ch] * compGain * totalGain
                if (!y.isFinite()) y = 0f
                val absY = kotlin.math.abs(y)
                val limited =
                    if (absY <= linearCeiling) {
                        y
                    } else {
                        val span = (ceiling - linearCeiling).coerceAtLeast(1e-6f)
                        val knee = tanh((absY - linearCeiling) / span)
                        (linearCeiling + span * knee) * if (y >= 0f) 1f else -1f
                    }
                samples[idx] = if (limited.isFinite()) limited.coerceIn(-ceiling, ceiling) else 0f
            }
        }
    }
}
