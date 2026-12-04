/*
 * Kinetix3D Studio — :engine-media
 * Pure policy for the All-Intra proxy pipeline. No Android dependencies so the
 * JVM tests cover VFR/oversize triggering, cache keys and CFR math.
 */

package com.kinetix3d.media

import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.VideoMime
import kotlin.math.roundToInt

object ProxyDecisionPolicy {
    const val PROXY_BIT_RATE_30: Int = 4_000_000
    const val PROXY_BIT_RATE_60: Int = 6_000_000
    const val LOW_RAM_HEIGHT: Int = 540
    const val HIGH_TIER_HEIGHT: Int = 720

    /** True when an imported clip should get an All-Intra CFR proxy. */
    fun shouldProxy(
        vfr: Boolean,
        width: Int,
        height: Int,
        fps: Double,
        mime: VideoMime,
        profile: DeviceCapabilityProfile,
    ): Boolean {
        if (vfr) return true
        if (width > 1080 || height > 1080) return true
        val ceiling = profile.decodeMatrix[mime] ?: return false
        val maxSide = maxOf(ceiling.width, ceiling.height)
        return maxOf(width, height) > maxSide || fps > ceiling.fps
    }

    /** Target proxy size, preserving aspect ratio and aligned to multiples of 16. */
    fun targetSize(
        width: Int,
        height: Int,
        tier: HardwareTier,
        largeMemoryClassMb: Int = 0,
    ): Pair<Int, Int> {
        val shortSide =
            if (tier == HardwareTier.TIER_3 || largeMemoryClassMb in 1..191) {
                LOW_RAM_HEIGHT
            } else {
                HIGH_TIER_HEIGHT
            }
        val scale = shortSide.toDouble() / minOf(width, height).coerceAtLeast(1)
        val rawW = (width * scale).roundToInt()
        val rawH = (height * scale).roundToInt()
        return align(rawW) to align(rawH)
    }

    /** Even multiple of 16 (at least 2) for hardware encoder compatibility. */
    fun align(value: Int): Int = ((value.coerceAtLeast(2) + 15) / 16) * 16

    fun targetBitRate(fps: Double): Int = if (fps > 30.0) PROXY_BIT_RATE_60 else PROXY_BIT_RATE_30

    /** Deterministic cache key: re-imports and partial files reuse the proxy. */
    fun cacheKey(
        fingerprint: String,
        targetHeight: Int,
        cfrFps: Int,
    ): String = "${fingerprint.ifBlank { "unknown" }}_${targetHeight}p_${cfrFps}fps"

    /** Export always uses the original asset, never a preview proxy. */
    fun exportSource(
        originalPath: String,
        proxyPath: String?,
    ): String = originalPath

    /** Strict CFR timestamp resampling, avoiding duplicate PTS for a 0 step. */
    fun cfrTimestamp(
        frameIndex: Int,
        cfrFps: Int,
    ): Long {
        val rate = cfrFps.coerceAtLeast(1)
        val stepUs = 1_000_000L / rate
        return frameIndex.toLong() * stepUs
    }
}
