/*
 * Kinetix3D Studio — :engine-media
 * Pure-Kotlin [sourceInUs, sourceOutUs] waveform slicing (TASK-P0D §1.6).
 */

package com.kinetix3d.media

import kotlin.math.ceil
import kotlin.math.floor

object WaveformSliceMath {
    fun slicePeaks(
        fullPeaks: FloatArray,
        assetDurationUs: Long,
        sourceInUs: Long,
        sourceOutUs: Long,
    ): FloatArray {
        if (fullPeaks.isEmpty()) return FloatArray(0)
        if (assetDurationUs <= 0L || sourceOutUs <= sourceInUs) return fullPeaks
        val n = fullPeaks.size
        val startIdx = floor((sourceInUs.toDouble() / assetDurationUs.toDouble()) * n).toInt().coerceIn(0, n - 1)
        val endIdx = ceil((sourceOutUs.toDouble() / assetDurationUs.toDouble()) * n).toInt().coerceIn(startIdx + 1, n)
        if (startIdx == 0 && endIdx >= n) return fullPeaks
        return fullPeaks.copyOfRange(startIdx, endIdx)
    }
}
