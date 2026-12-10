/*
 * Kinetix3D Studio — engine-render
 * Pure-Kotlin Adobe .cube 3D LUT parser (<= 4 MB / <= 150k lines ceilings,
 * validated before allocation) + 6 deterministic procedural builtin LUTs.
 * Zero Android imports: JVM-testable.
 */

package com.kinetix3d.render.kernels

import kotlin.math.roundToInt

/** Parsed .cube 3D LUT. [rgbData] is R-fastest, `size^3 * 3` floats. */
data class CubeLut3D(
    val title: String,
    val size: Int,
    val domainMin: FloatArray,
    val domainMax: FloatArray,
    val rgbData: FloatArray,
) {
    /** RGBA8 bytes (`size^3 * 4`, A = 0xFF); every row is 4-byte aligned. */
    fun toRgba8Bytes(): ByteArray {
        val out = ByteArray(size * size * size * 4)
        for (i in 0 until size * size * size) {
            out[i * 4] = ((rgbData[i * 3].coerceIn(0f, 1f) * 255f).roundToInt()).toByte()
            out[i * 4 + 1] = ((rgbData[i * 3 + 1].coerceIn(0f, 1f) * 255f).roundToInt()).toByte()
            out[i * 4 + 2] = ((rgbData[i * 3 + 2].coerceIn(0f, 1f) * 255f).roundToInt()).toByte()
            out[i * 4 + 3] = 0xFF.toByte()
        }
        return out
    }

    override fun equals(other: Any?): Boolean =
        other is CubeLut3D &&
            title == other.title &&
            size == other.size &&
            domainMin.contentEquals(other.domainMin) &&
            domainMax.contentEquals(other.domainMax) &&
            rgbData.contentEquals(other.rgbData)

    override fun hashCode(): Int {
        var r = title.hashCode()
        r = 31 * r + size
        r = 31 * r + domainMin.contentHashCode()
        r = 31 * r + domainMax.contentHashCode()
        r = 31 * r + rgbData.contentHashCode()
        return r
    }
}

object CubeLutParser {
    const val MAX_CUBE_BYTES: Int = 4 * 1024 * 1024
    const val MAX_CUBE_LINES: Int = 150_000
    const val MIN_SIZE: Int = 2
    const val MAX_SIZE: Int = 65

    fun parse(text: String): Result<CubeLut3D> {
        // Ceilings enforced before any line list / float array allocation.
        if (text.length > MAX_CUBE_BYTES) {
            return Result.failure(IllegalArgumentException("LUT exceeds $MAX_CUBE_BYTES bytes (${text.length})"))
        }
        var lineCount = 1
        for (c in text) if (c == '\n') lineCount++
        if (lineCount > MAX_CUBE_LINES) {
            return Result.failure(IllegalArgumentException("LUT exceeds $MAX_CUBE_LINES lines ($lineCount)"))
        }
        return try {
            Result.success(parseInternal(text))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        }
    }

    private fun parseInternal(text: String): CubeLut3D {
        var title = ""
        var size = -1
        val domainMin = floatArrayOf(0f, 0f, 0f)
        val domainMax = floatArrayOf(1f, 1f, 1f)
        val data = ArrayList<Float>()
        text.lineSequence().forEachIndexed { index, rawLine ->
            val lineNo = index + 1
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val upper = line.uppercase()
            when {
                upper.startsWith("TITLE") -> {
                    title = line.substringAfter("TITLE").trim().trim('"')
                }

                upper.startsWith("LUT_1D_SIZE") -> {
                    throw IllegalArgumentException("Line $lineNo: 1D LUTs are not supported")
                }

                upper.startsWith("LUT_3D_SIZE") -> {
                    val n =
                        line.substringAfter("LUT_3D_SIZE").trim().toIntOrNull()
                            ?: throw IllegalArgumentException("Line $lineNo: malformed LUT_3D_SIZE")
                    require(n in MIN_SIZE..MAX_SIZE) { "Line $lineNo: LUT_3D_SIZE $n outside $MIN_SIZE..$MAX_SIZE" }
                    size = n
                }

                upper.startsWith("DOMAIN_MIN") -> {
                    parseDomain(line, "DOMAIN_MIN", domainMin, lineNo)
                }

                upper.startsWith("DOMAIN_MAX") -> {
                    parseDomain(line, "DOMAIN_MAX", domainMax, lineNo)
                }

                line[0].isLetter() -> {
                    throw IllegalArgumentException("Line $lineNo: unsupported directive '${line.take(24)}'")
                }

                else -> {
                    val parts = line.split(WS_REGEX).filter { it.isNotEmpty() }
                    require(parts.size == 3) { "Line $lineNo: expected 3 RGB values, got ${parts.size}" }
                    for (p in parts) {
                        val v =
                            p.toFloatOrNull()
                                ?: throw IllegalArgumentException("Line $lineNo: malformed float '$p'")
                        require(v.isFinite()) { "Line $lineNo: non-finite LUT value '$p'" }
                        data.add(v)
                    }
                    if (size > 0 && data.size > size * size * size * 3) {
                        throw IllegalArgumentException("Line $lineNo: more RGB entries than $size^3")
                    }
                }
            }
        }
        require(size in MIN_SIZE..MAX_SIZE) { "Missing or invalid LUT_3D_SIZE" }
        val expected = size * size * size
        require(data.size == expected * 3) {
            "LUT entry count ${data.size / 3} != $size^3 ($expected)"
        }
        return CubeLut3D(
            title = title,
            size = size,
            domainMin = domainMin,
            domainMax = domainMax,
            rgbData = FloatArray(data.size) { data[it] },
        )
    }

    private fun parseDomain(
        line: String,
        keyword: String,
        target: FloatArray,
        lineNo: Int,
    ) {
        val parts =
            line
                .substringAfter(keyword)
                .trim()
                .split(WS_REGEX)
                .filter { it.isNotEmpty() }
        require(parts.size == 3) { "Line $lineNo: $keyword expects 3 values" }
        for (i in 0..2) {
            val v =
                parts[i].toFloatOrNull()
                    ?: throw IllegalArgumentException("Line $lineNo: malformed $keyword value '${parts[i]}'")
            require(v.isFinite()) { "Line $lineNo: non-finite $keyword value" }
            target[i] = v
        }
    }

    private val WS_REGEX = Regex("\\s+")

    /** Deterministic procedural 17^3 LUTs for presets 0..6. */
    fun builtinLut(
        presetIndex: Int,
        size: Int = 17,
    ): CubeLut3D {
        require(presetIndex in 0..6) { "presetIndex $presetIndex outside 0..6" }
        require(size in MIN_SIZE..MAX_SIZE) { "size $size outside $MIN_SIZE..$MAX_SIZE" }
        val titles =
            listOf(
                "Identity",
                "Rec709 Film",
                "Teal & Orange",
                "Kodak 2383 Warm",
                "Bleach Bypass",
                "Monochrome Noir",
                "Cyber Neon",
            )
        val data = FloatArray(size * size * size * 3)
        var i = 0
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    val cr = r / (size - 1).toFloat()
                    val cg = g / (size - 1).toFloat()
                    val cb = b / (size - 1).toFloat()
                    val out = transform(presetIndex, cr, cg, cb)
                    data[i * 3] = out[0].coerceIn(0f, 1f)
                    data[i * 3 + 1] = out[1].coerceIn(0f, 1f)
                    data[i * 3 + 2] = out[2].coerceIn(0f, 1f)
                    i++
                }
            }
        }
        return CubeLut3D(
            title = titles[presetIndex],
            size = size,
            domainMin = floatArrayOf(0f, 0f, 0f),
            domainMax = floatArrayOf(1f, 1f, 1f),
            rgbData = data,
        )
    }

    private fun transform(
        preset: Int,
        r: Float,
        g: Float,
        b: Float,
    ): FloatArray {
        fun filmic(c: Float): Float {
            val s = c * c * (3f - 2f * c)
            return c + (s - c) * 0.45f
        }

        fun luma(): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

        fun saturate(s: Float): FloatArray {
            val l = luma()
            return floatArrayOf(l + (r - l) * s, l + (g - l) * s, l + (b - l) * s)
        }
        return when (preset) {
            0 -> {
                floatArrayOf(r, g, b)
            }

            1 -> {
                val f = floatArrayOf(filmic(r), filmic(g), filmic(b))
                val l = 0.2126f * f[0] + 0.7152f * f[1] + 0.0722f * f[2]
                floatArrayOf(l + (f[0] - l) * 1.06f, l + (f[1] - l) * 1.03f, l + (f[2] - l) * 1.08f)
            }

            2 -> {
                val l = luma()
                val shadowMix = (1f - l).coerceIn(0f, 1f)
                val hiMix = l.coerceIn(0f, 1f)
                floatArrayOf(
                    r + shadowMix * -0.04f + hiMix * 0.10f,
                    g + shadowMix * 0.05f + hiMix * 0.02f,
                    b + shadowMix * 0.08f + hiMix * -0.08f,
                )
            }

            3 -> {
                floatArrayOf(
                    (r * 1.07f + 0.015f).coerceIn(0f, 1f),
                    g * 1.0f + 0.005f,
                    (b * 0.93f).coerceIn(0f, 1f),
                )
            }

            4 -> {
                val l = luma()
                val desat = floatArrayOf(l + (r - l) * 0.55f, l + (g - l) * 0.55f, l + (b - l) * 0.55f)
                floatArrayOf(filmic(desat[0]), filmic(desat[1]), filmic(desat[2]))
            }

            5 -> {
                val l = filmic(luma()).coerceIn(0f, 1f)
                floatArrayOf(l, l, l)
            }

            else -> {
                val s = saturate(1.55f)
                floatArrayOf(
                    (s[0] * 1.08f + 0.03f).coerceIn(0f, 1f),
                    s[1] * 0.95f,
                    (s[2] * 1.10f).coerceIn(0f, 1f),
                )
            }
        }
    }
}
