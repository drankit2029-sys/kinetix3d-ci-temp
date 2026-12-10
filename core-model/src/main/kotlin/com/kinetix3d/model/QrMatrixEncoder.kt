/*
 * Kinetix3D Studio — core-model
 * Pure-Kotlin ISO/IEC 18004 Byte-mode QR encoder, Versions 1–20, ECC levels
 * L and M. Zero external dependencies. Tables follow ISO 18004 Annex D /
 * Table 9 (verified against the ZXing reference tables).
 */

package com.kinetix3d.model

/** Error-correction level for [QrMatrixEncoder.encode] (L = 01, M = 00 in format info). */
enum class QrEcLevel(
    val formatBits: Int,
) {
    L(0b01),
    M(0b00),
}

/** Encoded QR symbol: [modules] row-major (`y * size + x`), true = dark. */
data class QrMatrix(
    val version: Int,
    val size: Int,
    val modules: BooleanArray,
) {
    operator fun get(
        x: Int,
        y: Int,
    ): Boolean = modules[y * size + x]

    override fun equals(other: Any?): Boolean =
        other is QrMatrix && version == other.version && size == other.size && modules.contentEquals(other.modules)

    override fun hashCode(): Int = 31 * (31 * version + size) + modules.contentHashCode()
}

object QrMatrixEncoder {
    /** GF(256) primitive polynomial x^8+x^4+x^3+x^2+1 (0x11D), generator alpha = 2. */
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]
    }

    private fun gfMul(
        a: Int,
        b: Int,
    ): Int = if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

    /** (version, ecPerBlock, groups of (count, dataCodewordsPerBlock)) per ECC level. */
    private data class EcSpec(
        val ecPerBlock: Int,
        val groups: List<Pair<Int, Int>>,
    ) {
        val numBlocks: Int get() = groups.sumOf { it.first }
        val dataCodewords: Int get() = groups.sumOf { it.first * it.second }
        val blockSizes: List<Int> get() = groups.flatMap { (count, dc) -> List(count) { dc } }
    }

    private fun spec(
        ec: Int,
        vararg groups: Pair<Int, Int>,
    ): EcSpec = EcSpec(ec, groups.toList())

    // Indexed 1..20 (index 0 unused).
    private val specsM: List<EcSpec?> =
        listOf(
            null,
            spec(10, 1 to 16),
            spec(16, 1 to 28),
            spec(26, 1 to 44),
            spec(18, 2 to 32),
            spec(24, 2 to 43),
            spec(16, 4 to 27),
            spec(18, 4 to 31),
            spec(22, 2 to 38, 2 to 39),
            spec(22, 3 to 36, 2 to 37),
            spec(26, 4 to 43, 1 to 44),
            spec(30, 1 to 50, 4 to 51),
            spec(22, 6 to 36, 2 to 37),
            spec(22, 8 to 37, 1 to 38),
            spec(24, 4 to 40, 5 to 41),
            spec(24, 5 to 41, 5 to 42),
            spec(28, 7 to 45, 3 to 46),
            spec(28, 10 to 46, 1 to 47),
            spec(26, 9 to 43, 4 to 44),
            spec(26, 3 to 44, 11 to 45),
            spec(26, 3 to 41, 13 to 42),
        )

    private val specsL: List<EcSpec?> =
        listOf(
            null,
            spec(7, 1 to 19),
            spec(10, 1 to 34),
            spec(15, 1 to 55),
            spec(20, 1 to 80),
            spec(26, 1 to 108),
            spec(18, 2 to 68),
            spec(20, 2 to 78),
            spec(24, 2 to 97),
            spec(30, 2 to 116),
            spec(18, 2 to 68, 2 to 69),
            spec(20, 4 to 81),
            spec(24, 2 to 92, 2 to 93),
            spec(26, 4 to 107),
            spec(30, 3 to 115, 1 to 116),
            spec(22, 5 to 87, 1 to 88),
            spec(24, 5 to 98, 1 to 99),
            spec(28, 1 to 107, 5 to 108),
            spec(30, 5 to 120, 1 to 121),
            spec(28, 3 to 113, 4 to 114),
            spec(28, 3 to 107, 5 to 108),
        )

    private val alignmentCenters: List<IntArray> =
        listOf(
            intArrayOf(),
            intArrayOf(),
            intArrayOf(6, 18),
            intArrayOf(6, 22),
            intArrayOf(6, 26),
            intArrayOf(6, 30),
            intArrayOf(6, 34),
            intArrayOf(6, 22, 38),
            intArrayOf(6, 24, 42),
            intArrayOf(6, 26, 46),
            intArrayOf(6, 28, 50),
            intArrayOf(6, 30, 54),
            intArrayOf(6, 32, 58),
            intArrayOf(6, 34, 62),
            intArrayOf(6, 26, 46, 66),
            intArrayOf(6, 26, 48, 70),
            intArrayOf(6, 26, 50, 74),
            intArrayOf(6, 30, 54, 78),
            intArrayOf(6, 30, 56, 82),
            intArrayOf(6, 30, 58, 86),
            intArrayOf(6, 34, 62, 90),
        )

    /** Maximum UTF-8 byte-mode payload for [version] at [level]. */
    fun maxPayloadBytes(
        version: Int,
        level: QrEcLevel = QrEcLevel.M,
    ): Int {
        val s = (if (level == QrEcLevel.M) specsM else specsL)[version] ?: return 0
        val headerBits = 4 + if (version <= 9) 8 else 16
        return (s.dataCodewords * 8 - headerBits) / 8
    }

    fun encode(
        text: String,
        level: QrEcLevel = QrEcLevel.M,
    ): QrMatrix {
        require(text.isNotEmpty()) { "QR payload must not be empty" }
        val bytes = text.toByteArray(Charsets.UTF_8)
        val specs = if (level == QrEcLevel.M) specsM else specsL
        val version =
            (1..20).firstOrNull { v -> bytes.size <= maxPayloadBytes(v, level) }
                ?: throw IllegalArgumentException(
                    "Payload of ${bytes.size} bytes exceeds QR Version 20 capacity at ECC $level",
                )
        val spec = specs[version]!!
        val dataCodewords = buildDataCodewords(bytes, version, spec.dataCodewords)
        val finalBits = interleaveWithEcc(dataCodewords, spec)
        return buildMatrix(finalBits, version, level)
    }

    private class BitBuffer {
        val bits = ArrayList<Boolean>()

        fun append(
            value: Int,
            length: Int,
        ) {
            for (i in length - 1 downTo 0) bits.add(((value shr i) and 1) == 1)
        }

        val size: Int get() = bits.size
    }

    private fun buildDataCodewords(
        bytes: ByteArray,
        version: Int,
        dataCw: Int,
    ): IntArray {
        val buf = BitBuffer()
        buf.append(0b0100, 4)
        buf.append(bytes.size, if (version <= 9) 8 else 16)
        for (b in bytes) buf.append(b.toInt() and 0xFF, 8)
        val capacityBits = dataCw * 8
        val terminator = minOf(4, capacityBits - buf.size)
        repeat(terminator) { buf.append(0, 1) }
        while (buf.size % 8 != 0) buf.append(0, 1)
        var pad = 0xEC
        while (buf.size < capacityBits) {
            buf.append(pad, 8)
            pad = if (pad == 0xEC) 0x11 else 0xEC
        }
        val out = IntArray(dataCw)
        for (i in 0 until dataCw) {
            var v = 0
            for (j in 0 until 8) {
                v = (v shl 1) or if (buf.bits[i * 8 + j]) 1 else 0
            }
            out[i] = v
        }
        return out
    }

    private fun rsGenerator(degree: Int): IntArray {
        // Coefficients (highest degree first) of prod (x - alpha^i), i=0..degree-1.
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], gfExp[i])
            }
            poly = next
        }
        return poly
    }

    private fun rsEncode(
        data: IntArray,
        ecLength: Int,
    ): IntArray {
        val gen = rsGenerator(ecLength)
        val result = IntArray(ecLength)
        for (b in data) {
            val factor = b xor result[0]
            System.arraycopy(result, 1, result, 0, ecLength - 1)
            result[ecLength - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLength) {
                    result[j] = result[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return result
    }

    private fun interleaveWithEcc(
        data: IntArray,
        spec: EcSpec,
    ): List<Boolean> {
        val blocks = ArrayList<IntArray>()
        val eccBlocks = ArrayList<IntArray>()
        var offset = 0
        for (size in spec.blockSizes) {
            val block = data.copyOfRange(offset, offset + size)
            offset += size
            blocks.add(block)
            eccBlocks.add(rsEncode(block, spec.ecPerBlock))
        }
        val bits = BitBuffer()
        val maxData = blocks.maxOf { it.size }
        for (i in 0 until maxData) {
            for (block in blocks) {
                if (i < block.size) bits.append(block[i], 8)
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ecc in eccBlocks) bits.append(ecc[i], 8)
        }
        return bits.bits
    }

    // ---- matrix construction ----

    private fun buildMatrix(
        finalBits: List<Boolean>,
        version: Int,
        level: QrEcLevel,
    ): QrMatrix {
        val size = 17 + 4 * version
        var best: BooleanArray? = null
        var bestPenalty = Int.MAX_VALUE
        var bestVersion = version
        for (mask in 0..7) {
            val modules = BooleanArray(size * size)
            val reserved = BooleanArray(size * size)
            embedFunctionPatterns(modules, reserved, version, size)
            embedFormatInfo(modules, level, mask, size)
            if (version >= 7) embedVersionInfo(modules, version, size)
            embedData(modules, reserved, finalBits, mask, size)
            val penalty = penalty(modules, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                best = modules
                bestVersion = version
            }
        }
        return QrMatrix(bestVersion, size, best!!)
    }

    private fun idx(
        x: Int,
        y: Int,
        size: Int,
    ) = y * size + x

    private fun setFunc(
        m: BooleanArray,
        reserved: BooleanArray,
        x: Int,
        y: Int,
        size: Int,
        dark: Boolean,
    ) {
        if (x in 0 until size && y in 0 until size) {
            m[idx(x, y, size)] = dark
            reserved[idx(x, y, size)] = true
        }
    }

    private fun embedFunctionPatterns(
        m: BooleanArray,
        reserved: BooleanArray,
        version: Int,
        size: Int,
    ) {
        // Finder patterns + separators.
        fun finder(
            x0: Int,
            y0: Int,
        ) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val dark =
                        when {
                            dx in 0..6 && dy in 0..6 -> {
                                dx == 0 || dx == 6 || dy == 0 || dy == 6 ||
                                    (dx in 2..4 && dy in 2..4)
                            }

                            else -> {
                                false
                            }
                        }
                    setFunc(m, reserved, x0 + dx, y0 + dy, size, dark)
                }
            }
        }
        finder(0, 0)
        finder(size - 7, 0)
        finder(0, size - 7)
        // Timing patterns.
        for (i in 8 until size - 8) {
            val dark = i % 2 == 0
            setFunc(m, reserved, i, 6, size, dark)
            setFunc(m, reserved, 6, i, size, dark)
        }
        // Alignment patterns (skip the three overlapping finder corners).
        val centers = alignmentCenters[version]
        if (centers.isNotEmpty()) {
            for (cy in centers) {
                for (cx in centers) {
                    val nearCorner =
                        (cx == centers.first() && cy == centers.first()) ||
                            (cx == centers.first() && cy == centers.last()) ||
                            (cx == centers.last() && cy == centers.first())
                    if (nearCorner) continue
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val ring = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            setFunc(m, reserved, cx + dx, cy + dy, size, ring != 1)
                        }
                    }
                }
            }
        }
        // Dark module.
        setFunc(m, reserved, 8, size - 8, size, true)
        // Reserve format-info cells (values written per-mask afterwards).
        val formatCells =
            listOf(
                8 to 0,
                8 to 1,
                8 to 2,
                8 to 3,
                8 to 4,
                8 to 5,
                8 to 7,
                8 to 8,
                7 to 8,
                5 to 8,
                4 to 8,
                3 to 8,
                2 to 8,
                1 to 8,
                0 to 8,
            )
        for ((x, y) in formatCells) setFunc(m, reserved, x, y, size, false)
        for (i in 0..7) setFunc(m, reserved, size - 1 - i, 8, size, false)
        for (i in 0..6) setFunc(m, reserved, 8, size - 7 + i, size, false)
        if (version >= 7) {
            for (i in 0 until 18) {
                val x = size - 11 + i % 3
                val y = i / 3
                setFunc(m, reserved, x, y, size, false)
                setFunc(m, reserved, y, x, size, false)
            }
        }
    }

    private fun bchCode(
        value: Int,
        poly: Int,
    ): Int {
        var v = value
        val msbInPoly = 32 - poly.countLeadingZeroBits()
        v = v shl (msbInPoly - 1)
        while ((32 - v.countLeadingZeroBits()) >= msbInPoly && v != 0) {
            v = v xor (poly shl ((32 - v.countLeadingZeroBits()) - msbInPoly))
        }
        return v
    }

    private fun formatBits(
        level: QrEcLevel,
        mask: Int,
    ): Int {
        val data = (level.formatBits shl 3) or mask
        val bch = bchCode(data, 0x537)
        return ((data shl 10) or bch) xor 0x5412
    }

    private fun embedFormatInfo(
        m: BooleanArray,
        level: QrEcLevel,
        mask: Int,
        size: Int,
    ) {
        val bits = formatBits(level, mask)

        fun bitAt(i: Int): Boolean = ((bits shr i) and 1) == 1
        // Copy 1 (top-left): bit i (LSB-first per ZXing embedTypeInfo order).
        val coords =
            listOf(
                8 to 0,
                8 to 1,
                8 to 2,
                8 to 3,
                8 to 4,
                8 to 5,
                8 to 7,
                8 to 8,
                7 to 8,
                5 to 8,
                4 to 8,
                3 to 8,
                2 to 8,
                1 to 8,
                0 to 8,
            )
        for (i in 0..14) {
            val (x, y) = coords[i]
            m[idx(x, y, size)] = bitAt(i)
            if (i < 8) {
                m[idx(size - 1 - i, 8, size)] = bitAt(i)
            } else {
                m[idx(8, size - 15 + i, size)] = bitAt(i)
            }
        }
        m[idx(8, size - 8, size)] = true
    }

    private fun embedVersionInfo(
        m: BooleanArray,
        version: Int,
        size: Int,
    ) {
        val bits = (version shl 12) or bchCode(version, 0x1F25)
        var bitIndex = 0
        for (i in 0 until 6) {
            for (j in 0 until 3) {
                // LSB-first placement order (matches ISO 18004 / ZXing embedVersionInfo).
                val bit = ((bits shr bitIndex) and 1) == 1
                bitIndex++
                m[idx(i, size - 11 + j, size)] = bit
                m[idx(size - 11 + j, i, size)] = bit
            }
        }
    }

    private fun maskApplies(
        mask: Int,
        x: Int,
        y: Int,
    ): Boolean =
        when (mask) {
            0 -> (y + x) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (y + x) % 3 == 0
            4 -> (y / 2 + x / 3) % 2 == 0
            5 -> ((x * y) % 2) + ((x * y) % 3) == 0
            6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
            else -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
        }

    private fun embedData(
        m: BooleanArray,
        reserved: BooleanArray,
        bits: List<Boolean>,
        mask: Int,
        size: Int,
    ) {
        var bitIndex = 0
        var upward = true
        var x = size - 1
        while (x > 0) {
            if (x == 6) x--
            val yRange = if (upward) (size - 1 downTo 0) else (0 until size)
            for (y in yRange) {
                for (dx in 0..1) {
                    val xx = x - dx
                    if (reserved[idx(xx, y, size)]) continue
                    var bit = if (bitIndex < bits.size) bits[bitIndex++] else false
                    if (maskApplies(mask, xx, y)) bit = !bit
                    m[idx(xx, y, size)] = bit
                }
            }
            upward = !upward
            x -= 2
        }
    }

    private fun penalty(
        m: BooleanArray,
        size: Int,
    ): Int {
        var score = 0

        fun at(
            x: Int,
            y: Int,
        ) = m[idx(x, y, size)]
        // Rule 1: runs of >=5.
        for (y in 0 until size) {
            var run = 1
            for (x in 1 until size) {
                if (at(x, y) == at(x - 1, y)) {
                    run++
                } else {
                    if (run >= 5) score += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) score += 3 + (run - 5)
        }
        for (x in 0 until size) {
            var run = 1
            for (y in 1 until size) {
                if (at(x, y) == at(x, y - 1)) {
                    run++
                } else {
                    if (run >= 5) score += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) score += 3 + (run - 5)
        }
        // Rule 2: 2x2 blocks.
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val v = at(x, y)
                if (v == at(x + 1, y) && v == at(x, y + 1) && v == at(x + 1, y + 1)) score += 3
            }
        }
        // Rule 3: finder-like patterns.
        val pat1 = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
        val pat2 = booleanArrayOf(false, false, false, false, true, false, true, true, true, false, true)
        for (y in 0 until size) {
            for (x in 0..size - 11) {
                if ((0..10).all { at(x + it, y) == pat1[it] } || (0..10).all { at(x + it, y) == pat2[it] }) score += 40
            }
        }
        for (x in 0 until size) {
            for (y in 0..size - 11) {
                if ((0..10).all { at(x, y + it) == pat1[it] } || (0..10).all { at(x, y + it) == pat2[it] }) score += 40
            }
        }
        // Rule 4: dark ratio.
        val dark = m.count { it }
        val pct = dark * 100 / (size * size)
        val k = kotlin.math.abs(pct - 50) / 5
        score += k * 10
        return score
    }
}
