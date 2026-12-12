/*
 * Kinetix3D Studio — engine-ai
 * Zero-model-weight offline subject matte: border background prior +
 * foreground saliency + integral-image guided filter (pure Kotlin/JVM).
 */

package com.kinetix3d.ai

import com.kinetix3d.platform.api.PreferredNpuBackend
import kotlin.math.exp

/**
 * Estimates a subject alpha matte from an [RgbFrameBuffer] (<= 256x144)
 * without any model weights or native libraries.
 */
class OfflineSubjectMatteEngine : AiMatteEngine {
    override suspend fun estimateMatte(
        frame: RgbFrameBuffer,
        backend: PreferredNpuBackend,
    ): SubjectMatteResult {
        val w = frame.width
        val h = frame.height
        val pixelCount = w * h
        val borderW = maxOf(1, (w * BORDER_FRACTION).toInt())
        val borderH = maxOf(1, (h * BORDER_FRACTION).toInt())

        // Border background prior + overall per-channel statistics.
        var borderCount = 0.0
        var borderSumR = 0.0
        var borderSumG = 0.0
        var borderSumB = 0.0
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumSqR = 0.0
        var sumSqG = 0.0
        var sumSqB = 0.0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val offset = (y * w + x) * 3
                val r = (frame.rgbBytes[offset].toInt() and 0xFF).toDouble()
                val g = (frame.rgbBytes[offset + 1].toInt() and 0xFF).toDouble()
                val b = (frame.rgbBytes[offset + 2].toInt() and 0xFF).toDouble()
                sumR += r
                sumG += g
                sumB += b
                sumSqR += r * r
                sumSqG += g * g
                sumSqB += b * b
                if (x < borderW || x >= w - borderW || y < borderH || y >= h - borderH) {
                    borderCount += 1.0
                    borderSumR += r
                    borderSumG += g
                    borderSumB += b
                }
            }
        }
        val count = pixelCount.toDouble()

        fun channelVariance(
            sum: Double,
            sumSq: Double,
        ): Double {
            val mean = sum / count
            return (sumSq / count - mean * mean).coerceAtLeast(0.0)
        }
        val overallVariance =
            (
                channelVariance(sumR, sumSqR) +
                    channelVariance(sumG, sumSqG) +
                    channelVariance(sumB, sumSqB)
            ) / 3.0
        if (!overallVariance.isFinite() || overallVariance < UNIFORM_VARIANCE_THRESHOLD) {
            return SubjectMatteResult(w, h, ByteArray(pixelCount), backend, foregroundCoverage = 0f)
        }

        val bgR = borderSumR / borderCount
        val bgG = borderSumG / borderCount
        val bgB = borderSumB / borderCount
        var borderSqR = 0.0
        var borderSqG = 0.0
        var borderSqB = 0.0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < borderW || x >= w - borderW || y < borderH || y >= h - borderH) {
                    val offset = (y * w + x) * 3
                    val dr = (frame.rgbBytes[offset].toInt() and 0xFF) - bgR
                    val dg = (frame.rgbBytes[offset + 1].toInt() and 0xFF) - bgG
                    val db = (frame.rgbBytes[offset + 2].toInt() and 0xFF) - bgB
                    borderSqR += dr * dr
                    borderSqG += dg * dg
                    borderSqB += db * db
                }
            }
        }
        val varR = maxOf(borderSqR / borderCount, MIN_BORDER_VARIANCE.toDouble())
        val varG = maxOf(borderSqG / borderCount, MIN_BORDER_VARIANCE.toDouble())
        val varB = maxOf(borderSqB / borderCount, MIN_BORDER_VARIANCE.toDouble())

        // Foreground saliency (Mahalanobis-like colour distance) x centre prior,
        // with normalized luma kept as the guided-filter guidance image.
        val p0 = FloatArray(pixelCount)
        val luma = DoubleArray(pixelCount)
        for (y in 0 until h) {
            val ny = if (h > 1) y.toFloat() / (h - 1) else 0.5f
            for (x in 0 until w) {
                val index = y * w + x
                val offset = index * 3
                val r = (frame.rgbBytes[offset].toInt() and 0xFF).toDouble()
                val g = (frame.rgbBytes[offset + 1].toInt() and 0xFF).toDouble()
                val b = (frame.rgbBytes[offset + 2].toInt() and 0xFF).toDouble()
                luma[index] = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
                val dr = r - bgR
                val dg = g - bgG
                val db = b - bgB
                val distance2 = (dr * dr / varR + dg * dg / varG + db * db / varB) / 3.0
                val saliency = (1.0 - exp(-distance2 / SALIENCY_SCALE)).coerceIn(0.0, 1.0)
                val nx = if (w > 1) x.toFloat() / (w - 1) else 0.5f
                val centreDx = nx - 0.5f
                val centreDy = ny - 0.5f
                val centrePrior =
                    exp(-((centreDx * centreDx) / 0.32f + (centreDy * centreDy) / 0.36f).toDouble())
                val combined = saliency * (0.25 + 0.75 * centrePrior)
                p0[index] = combined.coerceIn(0.0, 1.0).toFloat()
            }
        }

        val guided = guidedFilter(luma, p0, w, h, GUIDE_RADIUS, GUIDE_EPSILON.toDouble())

        // Adaptive contrast sigmoid around a mean-shifted threshold, then a
        // light binomial feather so isolated specks soften without moving edges.
        val meanGuided = guided.sum().toDouble() / count
        val threshold = ((meanGuided + 0.5) / 2.0).coerceIn(0.25, 0.65)
        val alpha = FloatArray(pixelCount)
        for (i in 0 until pixelCount) {
            val p = guided[i].toDouble()
            val z = (p - threshold) * SIGMOID_STEEPNESS.toDouble()
            val s = 1.0 / (1.0 + exp(-z))
            val safe =
                if (s.isFinite()) {
                    s
                } else if (z > 0.0) {
                    1.0
                } else {
                    0.0
                }
            alpha[i] = safe.coerceIn(0.0, 1.0).toFloat()
        }
        val feathered = feather(alpha, w, h)
        val alphaBytes = ByteArray(pixelCount)
        var coverageSum = 0.0
        for (i in 0 until pixelCount) {
            val value = (feathered[i] * 255f).toInt().coerceIn(0, 255)
            alphaBytes[i] = value.toByte()
            coverageSum += value / 255.0
        }
        val coverage = (coverageSum / count).toFloat().takeIf(Float::isFinite) ?: 0f
        return SubjectMatteResult(w, h, alphaBytes, backend, foregroundCoverage = coverage.coerceIn(0f, 1f))
    }

    /** O(1)-per-pixel box guided filter via summed-area tables. */
    private fun guidedFilter(
        guidance: DoubleArray,
        input: FloatArray,
        w: Int,
        h: Int,
        radius: Int,
        eps: Double,
    ): FloatArray {
        val inputDouble = DoubleArray(input.size) { input[it].toDouble() }
        val meanI = boxMeans(integralImage(guidance, w, h), w, h, radius)
        val meanP = boxMeans(integralImage(inputDouble, w, h), w, h, radius)
        val guidanceSq = DoubleArray(guidance.size) { guidance[it] * guidance[it] }
        val corrIp = DoubleArray(guidance.size) { guidance[it] * inputDouble[it] }
        val meanII = boxMeans(integralImage(guidanceSq, w, h), w, h, radius)
        val meanIp = boxMeans(integralImage(corrIp, w, h), w, h, radius)
        val a = DoubleArray(guidance.size)
        val b = DoubleArray(guidance.size)
        for (i in guidance.indices) {
            val covariance = meanIp[i] - meanI[i] * meanP[i]
            val variance = (meanII[i] - meanI[i] * meanI[i]).coerceAtLeast(0.0)
            a[i] = covariance / (variance + eps)
            b[i] = meanP[i] - a[i] * meanI[i]
        }
        val meanA = boxMeans(integralImage(a, w, h), w, h, radius)
        val meanB = boxMeans(integralImage(b, w, h), w, h, radius)
        val out = FloatArray(guidance.size)
        for (i in guidance.indices) {
            val q = meanA[i] * guidance[i] + meanB[i]
            out[i] = (if (q.isFinite()) q else 0.0).coerceIn(0.0, 1.0).toFloat()
        }
        return out
    }

    private fun integralImage(
        values: DoubleArray,
        w: Int,
        h: Int,
    ): DoubleArray {
        val stride = w + 1
        val sat = DoubleArray(stride * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0.0
            for (x in 0 until w) {
                rowSum += values[y * w + x]
                sat[(y + 1) * stride + x + 1] = sat[y * stride + x + 1] + rowSum
            }
        }
        return sat
    }

    private fun boxMeans(
        sat: DoubleArray,
        w: Int,
        h: Int,
        radius: Int,
    ): DoubleArray {
        val stride = w + 1
        val out = DoubleArray(w * h)
        for (y in 0 until h) {
            val y0 = maxOf(0, y - radius)
            val y1 = minOf(h, y + radius + 1)
            for (x in 0 until w) {
                val x0 = maxOf(0, x - radius)
                val x1 = minOf(w, x + radius + 1)
                val sum =
                    sat[y1 * stride + x1] - sat[y0 * stride + x1] -
                        sat[y1 * stride + x0] + sat[y0 * stride + x0]
                out[y * w + x] = sum / ((x1 - x0) * (y1 - y0))
            }
        }
        return out
    }

    /** 3x3 binomial blur blended 25% into the matte (morphological feather). */
    private fun feather(
        alpha: FloatArray,
        w: Int,
        h: Int,
    ): FloatArray {
        val out = FloatArray(alpha.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var weighted = 0f
                var weightSum = 0f
                for (dy in -1..1) {
                    val sy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val sx = (x + dx).coerceIn(0, w - 1)
                        val weight =
                            if (dx == 0 && dy == 0) {
                                4f
                            } else if (dx == 0 || dy == 0) {
                                2f
                            } else {
                                1f
                            }
                        weighted += weight * alpha[sy * w + sx]
                        weightSum += weight
                    }
                }
                val blurred = if (weightSum > 0f) weighted / weightSum else alpha[y * w + x]
                out[y * w + x] = (0.75f * alpha[y * w + x] + 0.25f * blurred).coerceIn(0f, 1f)
            }
        }
        return out
    }

    companion object {
        const val BORDER_FRACTION: Float = 0.10f
        const val MIN_BORDER_VARIANCE: Float = 16f
        const val UNIFORM_VARIANCE_THRESHOLD: Float = 4f
        const val GUIDE_RADIUS: Int = 4
        const val GUIDE_EPSILON: Float = 0.01f
        const val SALIENCY_SCALE: Double = 9.0
        const val SIGMOID_STEEPNESS: Float = 12f
    }
}
