package com.kinetix3d.media

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Multi-resolution min/max waveform pyramid sidecar (`.wf`, magic "KWF1").
 * Stores 3 mip levels ([256, 1024, 4096] buckets) as quantized signed Int8
 * min/max pairs in [-127, 127] so TimelinePanel renders zoom-crisp waveforms
 * at 60/120fps with ~10.8 KB total disk footprint per clip.
 */
data class WaveformPyramid(
    val durationUs: Long,
    val levels: List<WaveformLevel>,
) {
    /** Selects the coarsest mip level with at least [targetBuckets] buckets (or finest available). */
    fun selectLevel(targetBuckets: Int): WaveformLevel {
        require(levels.isNotEmpty()) { "WaveformPyramid must contain at least one level" }
        val sorted = levels.sortedBy { it.bucketCount }
        return sorted.firstOrNull { it.bucketCount >= targetBuckets.coerceAtLeast(1) } ?: sorted.last()
    }

    /** Down-projects the finest level into a normalized 0f..1f peak array for legacy callers. */
    fun toPeakArray(buckets: Int = 256): FloatArray {
        val level = selectLevel(buckets)
        val count = buckets.coerceAtLeast(1)
        val out = FloatArray(count)
        if (level.bucketCount == count) {
            for (i in 0 until count) out[i] = level.peakAt(i)
            return out
        }
        val ratio = level.bucketCount.toDouble() / count.toDouble()
        for (i in 0 until count) {
            val start = (i * ratio).toInt().coerceIn(0, level.bucketCount - 1)
            val end = (((i + 1) * ratio).toInt()).coerceIn(start + 1, level.bucketCount)
            var peak = 0f
            for (j in start until end) {
                val p = level.peakAt(j)
                if (p > peak) peak = p
            }
            out[i] = peak
        }
        return out
    }
}

data class WaveformLevel(
    val bucketCount: Int,
    /** Interleaved [min0, max0, min1, max1, ...] quantized in [-127, 127]. */
    val minMaxBytes: ByteArray,
) {
    init {
        require(bucketCount > 0) { "bucketCount must be > 0" }
        require(minMaxBytes.size == bucketCount * 2) {
            "minMaxBytes size ${minMaxBytes.size} != ${bucketCount * 2}"
        }
    }

    fun minAt(index: Int): Float = (minMaxBytes[index * 2].toInt() / 127f).coerceIn(-1f, 1f)

    fun maxAt(index: Int): Float = (minMaxBytes[index * 2 + 1].toInt() / 127f).coerceIn(-1f, 1f)

    fun peakAt(index: Int): Float = maxOf(kotlin.math.abs(minAt(index)), kotlin.math.abs(maxAt(index)))

    override fun equals(other: Any?): Boolean =
        this === other ||
            (
                other is WaveformLevel && bucketCount == other.bucketCount &&
                    minMaxBytes.contentEquals(other.minMaxBytes)
            )

    override fun hashCode(): Int = 31 * bucketCount + minMaxBytes.contentHashCode()
}

object WaveformPyramidCodec {
    const val MAGIC: Int = 0x4B574631 // "KWF1"
    const val VERSION: Int = 1
    const val FINE_BUCKETS: Int = 4096
    val DEFAULT_LEVEL_BUCKETS: IntArray = intArrayOf(256, 1024, 4096)

    /** Builds a 3-level pyramid by downsampling fine min/max floats in [-1f, 1f]. */
    fun buildFromFineMinMax(
        durationUs: Long,
        fineMin: FloatArray,
        fineMax: FloatArray,
    ): WaveformPyramid {
        require(fineMin.size == fineMax.size && fineMin.isNotEmpty()) {
            "fineMin/fineMax must be non-empty and equal length"
        }
        val levels =
            DEFAULT_LEVEL_BUCKETS.map { target ->
                val bytes = ByteArray(target * 2)
                val ratio = fineMin.size.toDouble() / target.toDouble()
                for (b in 0 until target) {
                    val start = (b * ratio).toInt().coerceIn(0, fineMin.size - 1)
                    val end = (((b + 1) * ratio).toInt()).coerceIn(start + 1, fineMin.size)
                    var lo = 0f
                    var hi = 0f
                    var init = false
                    for (k in start until end) {
                        if (!init) {
                            lo = fineMin[k]
                            hi = fineMax[k]
                            init = true
                        } else {
                            if (fineMin[k] < lo) lo = fineMin[k]
                            if (fineMax[k] > hi) hi = fineMax[k]
                        }
                    }
                    bytes[b * 2] = (lo.coerceIn(-1f, 1f) * 127f).toInt().coerceIn(-127, 127).toByte()
                    bytes[b * 2 + 1] = (hi.coerceIn(-1f, 1f) * 127f).toInt().coerceIn(-127, 127).toByte()
                }
                WaveformLevel(target, bytes)
            }
        return WaveformPyramid(durationUs = durationUs.coerceAtLeast(1L), levels = levels)
    }

    fun encode(pyramid: WaveformPyramid): ByteArray {
        val headerBytes = 4 + 4 + 8 + 4
        val bodyBytes = pyramid.levels.sumOf { 4 + it.minMaxBytes.size }
        val buf = ByteBuffer.allocate(headerBytes + bodyBytes).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC)
        buf.putInt(VERSION)
        buf.putLong(pyramid.durationUs)
        buf.putInt(pyramid.levels.size)
        for (level in pyramid.levels) {
            buf.putInt(level.bucketCount)
            buf.put(level.minMaxBytes)
        }
        return buf.array()
    }

    fun decode(bytes: ByteArray): WaveformPyramid? {
        if (bytes.size < 20) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.int
        val version = buf.int
        val durationUs = buf.long
        val levelCount = buf.int
        if (magic != MAGIC || version != VERSION || durationUs <= 0L || levelCount !in 1..8) return null
        val levels = ArrayList<WaveformLevel>(levelCount)
        for (i in 0 until levelCount) {
            if (buf.remaining() < 4) return null
            val count = buf.int
            if (count <= 0 || count > 65_536) return null
            val byteLen = count * 2
            if (buf.remaining() < byteLen) return null
            val arr = ByteArray(byteLen)
            buf.get(arr)
            levels.add(WaveformLevel(count, arr))
        }
        return WaveformPyramid(durationUs = durationUs, levels = levels)
    }
}
