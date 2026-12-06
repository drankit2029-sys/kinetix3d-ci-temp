/*
 * Kinetix3D Studio — engine-render (Phase 5B Text2D)
 * Pure-Kotlin range selector for per-character/word/line text animation.
 * ZERO android.* imports: safe for JVM unit tests and any thread.
 *
 * weight w_i in [0, 1] per unit from selectorStart / selectorEnd / selectorOffset,
 * ramp/ease, and staggerMode:
 *   0 = FORWARD  (reading-order stagger)
 *   1 = RANDOM   (deterministic seeded hash stagger)
 *   2 = INDEX    (raw index stagger)
 */

package com.kinetix3d.render.text

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Per-unit animated transform emitted by [TextRangeSelector]. */
data class CharTransform(
    val opacity: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scale: Float = 1f,
    val trackingOffset: Float = 0f,
)

/** What a "unit" is when computing per-unit weights. */
enum class TextRangeMode {
    CHARACTER,
    WORD,
    LINE,
}

object TextRangeSelector {
    const val STAGGER_FORWARD: Int = 0
    const val STAGGER_RANDOM: Int = 1
    const val STAGGER_INDEX: Int = 2

    /** A contiguous [start, end) slice of the source string. */
    data class UnitRange(
        val start: Int,
        val end: Int,
        val text: String,
    )

    /** Split [text] into units for [mode]; empty/blank input yields an empty list. */
    fun splitUnits(
        text: String,
        mode: TextRangeMode,
    ): List<UnitRange> {
        if (text.isEmpty()) return emptyList()
        return when (mode) {
            TextRangeMode.CHARACTER -> {
                // Per-character (UTF-16) units; surrogate pairs stay together.
                val out = ArrayList<UnitRange>()
                var i = 0
                while (i < text.length) {
                    val next =
                        if (Character.isHighSurrogate(text[i]) && i + 1 < text.length &&
                            Character.isLowSurrogate(text[i + 1])
                        ) {
                            i + 2
                        } else {
                            i + 1
                        }
                    out += UnitRange(i, next, text.substring(i, next))
                    i = next
                }
                out
            }

            TextRangeMode.WORD -> {
                val out = ArrayList<UnitRange>()
                var i = 0
                while (i < text.length) {
                    // skip whitespace
                    while (i < text.length && text[i].isWhitespace()) i++
                    if (i >= text.length) break
                    val start = i
                    while (i < text.length && !text[i].isWhitespace()) i++
                    out += UnitRange(start, i, text.substring(start, i))
                }
                out
            }

            TextRangeMode.LINE -> {
                val out = ArrayList<UnitRange>()
                var start = 0
                var i = 0
                while (i < text.length) {
                    if (text[i] == '\n') {
                        out += UnitRange(start, i, text.substring(start, i))
                        i++
                        start = i
                    } else {
                        i++
                    }
                }
                out += UnitRange(start, text.length, text.substring(start))
                out
            }
        }
    }

    /**
     * Weight w_i in [0,1] for unit [index] of [count].
     * Empty/single-unit inputs are safe (single unit is fully weighted when inside range).
     */
    fun weight(
        index: Int,
        count: Int,
        selectorStart: Float,
        selectorEnd: Float,
        selectorOffset: Float,
        staggerMode: Int = STAGGER_FORWARD,
        seed: Int = 0,
        rampWidth: Float = 0f,
    ): Float {
        if (count <= 0) return 1f
        if (count == 1) {
            // single unit: inside range -> 1 else 0; range always spans it when start<=end typical
            return 1f
        }
        val n = count.toFloat()
        val pos =
            when (staggerMode) {
                STAGGER_RANDOM -> seededStaggerPosition(index, count, seed)
                STAGGER_INDEX -> index.toFloat() / n
                else -> index.toFloat() / (n - 1f) // FORWARD reading order
            }.coerceIn(0f, 1f)

        val s = selectorStart + selectorOffset
        val e = selectorEnd + selectorOffset
        val lo = min(s, e)
        val hi = max(s, e)
        val width = hi - lo
        val rw = max(rampWidth, 1e-6f)

        if (width <= 1e-6f) {
            // hard step at a single point
            return if (pos >= lo - 1e-6f && pos <= hi + 1e-6f) 1f else 0f
        }

        // ramp/ease: smoothstep inside [lo-rw, hi+rw]
        val t =
            when {
                pos <= lo - rw -> 0f

                pos >= hi + rw -> 0f

                pos < lo -> (pos - (lo - rw)) / rw

                // rising edge
                pos > hi -> ((hi + rw) - pos) / rw

                // falling edge
                else -> 1f
            }.coerceIn(0f, 1f)
        // smoothstep easing on edges
        val eased = smoothstep(t)
        // interior fully weighted; scale by normalized inside range when range < 1
        return eased.coerceIn(0f, 1f)
    }

    /** Per-unit weights for [text] split by [mode]. */
    fun weights(
        text: String,
        mode: TextRangeMode,
        selectorStart: Float = 0f,
        selectorEnd: Float = 1f,
        selectorOffset: Float = 0f,
        staggerMode: Int = STAGGER_FORWARD,
        seed: Int = 0,
        rampWidth: Float = 0f,
    ): List<Float> {
        val units = splitUnits(text, mode)
        if (units.isEmpty()) return emptyList()
        val n = units.size
        return units.indices.map { i ->
            weight(i, n, selectorStart, selectorEnd, selectorOffset, staggerMode, seed, rampWidth)
        }
    }

    /**
     * Per-unit [CharTransform]s. Effect amounts scale by weight w_i:
     * identity at w=0, full effect at w=1. Empty input -> empty list.
     */
    fun transforms(
        text: String,
        mode: TextRangeMode = TextRangeMode.CHARACTER,
        selectorStart: Float = 0f,
        selectorEnd: Float = 1f,
        selectorOffset: Float = 0f,
        staggerMode: Int = STAGGER_FORWARD,
        seed: Int = 0,
        rampWidth: Float = 0f,
        opacityTarget: Float = 1f,
        offsetXTarget: Float = 0f,
        offsetYTarget: Float = 0f,
        scaleTarget: Float = 1f,
        trackingTarget: Float = 0f,
    ): List<CharTransform> {
        val ws = weights(text, mode, selectorStart, selectorEnd, selectorOffset, staggerMode, seed, rampWidth)
        return ws.map { w ->
            CharTransform(
                opacity = lerp(1f, opacityTarget, w),
                offsetX = lerp(0f, offsetXTarget, w),
                offsetY = lerp(0f, offsetYTarget, w),
                scale = lerp(1f, scaleTarget, w),
                trackingOffset = lerp(0f, trackingTarget, w),
            )
        }
    }

    /** Per-CHARACTER [CharTransform]s; every character inherits its unit's weight. */
    fun charTransforms(
        text: String,
        mode: TextRangeMode = TextRangeMode.CHARACTER,
        selectorStart: Float = 0f,
        selectorEnd: Float = 1f,
        selectorOffset: Float = 0f,
        staggerMode: Int = STAGGER_FORWARD,
        seed: Int = 0,
        rampWidth: Float = 0f,
        opacityTarget: Float = 1f,
        offsetXTarget: Float = 0f,
        offsetYTarget: Float = 0f,
        scaleTarget: Float = 1f,
        trackingTarget: Float = 0f,
    ): List<CharTransform> {
        if (text.isEmpty()) return emptyList()
        val units = splitUnits(text, mode)
        val n = units.size
        if (n == 0) return emptyList()
        val unitWeights =
            units.indices.map { i ->
                weight(i, n, selectorStart, selectorEnd, selectorOffset, staggerMode, seed, rampWidth)
            }
        // map each character index to its unit's weight
        val perChar = FloatArray(text.length) { 1f }
        for ((ui, u) in units.withIndex()) {
            val w = unitWeights[ui]
            for (c in u.start until u.end) perChar[c] = w
        }
        // surrogate pairs share weight
        var i = 0
        val out = ArrayList<CharTransform>(text.length)
        while (i < text.length) {
            val next =
                if (Character.isHighSurrogate(text[i]) && i + 1 < text.length &&
                    Character.isLowSurrogate(text[i + 1])
                ) {
                    i + 2
                } else {
                    i + 1
                }
            val w = perChar[i]
            out +=
                CharTransform(
                    opacity = lerp(1f, opacityTarget, w),
                    offsetX = lerp(0f, offsetXTarget, w),
                    offsetY = lerp(0f, offsetYTarget, w),
                    scale = lerp(1f, scaleTarget, w),
                    trackingOffset = lerp(0f, trackingTarget, w),
                )
            i = next
        }
        return out
    }

    // ---- deterministic seeded hash stagger ----

    /** Stagger position in [0,1] for [index], deterministically shuffled by [seed]. */
    fun seededStaggerPosition(
        index: Int,
        count: Int,
        seed: Int,
    ): Float {
        if (count <= 1) return 0.5f
        // rank by deterministic hash -> reproducible permutation
        val ranks = IntArray(count) { it }
        // stable sort by hash(seed, i)
        val order = ranks.sortedBy { hash01(seed, it) }
        val rank = order.indexOf(index)
        return rank.toFloat() / (count - 1f)
    }

    /** Deterministic hash -> [0,1). */
    fun hash01(
        seed: Int,
        value: Int,
    ): Float {
        var h = seed * 0x9E3779B1.toInt() xor (value * 0x85EBCA77.toInt())
        h = h xor (h ushr 16)
        h *= 0x7FEB352D
        h = h xor (h ushr 15)
        h *= 0x846CA68B.toInt()
        h = h xor (h ushr 16)
        // map to [0,1)
        return ((h.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296.0f).coerceIn(0f, 0.9999999f)
    }

    private fun smoothstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun lerp(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t.coerceIn(0f, 1f)

    /** Exposed for completeness; not required by rendering. */
    @Suppress("unused")
    fun approxEquals(
        a: Float,
        b: Float,
        eps: Float = 1e-4f,
    ): Boolean = abs(a - b) <= eps || floor(a * 10000f) == floor(b * 10000f)
}
