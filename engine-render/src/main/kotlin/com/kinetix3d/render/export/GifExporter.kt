/*
 * Kinetix3D Studio — engine-render
 * Phase 6B GIF89a exporter. 100% pure Kotlin (no android.*), JVM-testable.
 *
 * Median-cut 256-color palette + LZW encoder. Output is bounded to <= 720p
 * (1280x720) and <= 24 fps; larger requests are clamped by [GifLimits].
 */

package com.kinetix3d.render.export

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Hard GIF bounds. */
object GifLimits {
    const val MAX_WIDTH: Int = 1280
    const val MAX_HEIGHT: Int = 720
    const val MAX_PIXELS: Int = MAX_WIDTH * MAX_HEIGHT
    const val MAX_FPS: Double = 24.0
    const val MAX_COLORS: Int = 256

    /** Clamp dims preserving aspect to the 720p box (never upscales). */
    fun clampSize(
        width: Int,
        height: Int,
    ): Pair<Int, Int> {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val scale = minOf(1.0, MAX_WIDTH.toDouble() / w, MAX_HEIGHT.toDouble() / h)
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    fun clampFps(fps: Double): Double = fps.coerceIn(1.0, MAX_FPS)

    /** GIF frame delay in hundredths of a second (min 2 for browser compatibility). */
    fun delayHundredths(fps: Double): Int = max(2, (100.0 / clampFps(fps)).roundToInt())
}

/** A quantized GIF frame: 8-bit palette indices, row-major. */
data class IndexedGifFrame(
    val width: Int,
    val height: Int,
    val indices: ByteArray,
)

/** Encoded GIF result. */
data class GifEncodeResult(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val fps: Double,
    val frameCount: Int,
    val paletteSize: Int,
    val clampedFromWidth: Int,
    val clampedFromHeight: Int,
) {
    val wasClamped: Boolean
        get() = width != clampedFromWidth || height != clampedFromHeight

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = System.identityHashCode(this)
}

/**
 * Pure-Kotlin GIF89a writer. Feed ARGB frames (`0xAARRGGBB`) with
 * [encode]; the palette is derived once from all frames via median cut.
 */
class GifExporter(
    maxColors: Int = GifLimits.MAX_COLORS,
) {
    private val maxColors: Int = maxColors.coerceIn(2, 256)

    /**
     * Encode [frames] (each `width * height` ARGB ints) into GIF89a bytes.
     * Size is clamped to <= 720p and fps to <= 24.
     */
    fun encode(
        frames: List<IntArray>,
        width: Int,
        height: Int,
        fps: Double = 12.0,
        loop: Boolean = true,
    ): GifEncodeResult {
        require(width > 0 && height > 0) { "frame size must be positive" }
        require(frames.isNotEmpty()) { "at least one frame is required" }
        frames.forEach { require(it.size >= width * height) { "frame shorter than width*height" } }

        val (w, h) = GifLimits.clampSize(width, height)
        val clampedFrames =
            if (w == width && h == height) {
                frames
            } else {
                frames.map { downscale(it, width, height, w, h) }
            }
        val clampedFps = GifLimits.clampFps(fps)

        winCheck(w, h)

        val palette = MedianCutQuantizer.quantize(clampedFrames, w * h, maxColors)
        val indexed =
            clampedFrames.map { frame ->
                IndexedGifFrame(w, h, MedianCutQuantizer.mapToIndices(frame, w * h, palette))
            }

        val bytes = GifWriter().write(indexed, palette, clampedFps, loop)
        return GifEncodeResult(
            bytes = bytes,
            width = w,
            height = h,
            fps = clampedFps,
            frameCount = indexed.size,
            paletteSize = palette.size,
            clampedFromWidth = width,
            clampedFromHeight = height,
        )
    }

    /**
     * Bounded-RAM streaming GIF encode (TASK-P0D §3.4): pass 1 samples up to
     * 16 evenly spaced frames downscaled to <=160px for one global palette;
     * pass 2 pulls one frame at a time into reused buffers and streams LZW
     * to [outputStream]. Returns frames written. Peak delta stays < 64 MB.
     */
    fun encodeStreaming(
        width: Int,
        height: Int,
        frameCount: Int,
        fps: Int,
        outputStream: java.io.OutputStream,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
        frameProvider: (Int) -> IntArray?,
    ): Int {
        require(width > 0 && height > 0) { "frame size must be positive" }
        require(frameCount > 0) { "frameCount must be positive" }
        val (w, h) = GifLimits.clampSize(width, height)
        val clampedFps = GifLimits.clampFps(fps.toDouble())
        winCheck(w, h)

        // Pass 1: global palette from <=16 evenly spaced downscaled samples.
        val sampleCount = minOf(16, frameCount)
        val samples = ArrayList<IntArray>(sampleCount)
        val sampleScale =
            minOf(160.0 / w.coerceAtLeast(1), 160.0 / h.coerceAtLeast(1), 1.0)
        val sampleW = max(1, (w * sampleScale).toInt())
        val sampleH = max(1, (h * sampleScale).toInt())
        for (s in 0 until sampleCount) {
            if (isCancelled()) return 0
            val index = if (sampleCount == 1) 0 else s * (frameCount - 1) / (sampleCount - 1)
            val frame = frameProvider(index) ?: continue
            val clamped = if (w == width && h == height) frame else downscale(frame, width, height, w, h)
            samples.add(
                if (sampleW == w &&
                    sampleH == h
                ) {
                    clamped.copyOf()
                } else {
                    downscale(clamped, w, h, sampleW, sampleH)
                },
            )
        }
        val palette =
            if (samples.isEmpty()) {
                intArrayOf(0xFF000000.toInt())
            } else {
                MedianCutQuantizer.quantize(samples, sampleW * sampleH, maxColors)
            }
        samples.clear()

        // Pass 2: stream frames one at a time.
        val writer = GifWriter()
        val paletteBits = writer.paletteBits(palette.size)
        val tableSize = 1 shl paletteBits
        val out = java.io.BufferedOutputStream(outputStream, 64 * 1024)

        fun writeAscii(text: String) {
            for (c in text) out.write(c.code)
        }

        fun writeShortLe(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        writeAscii("GIF89a")
        writeShortLe(w)
        writeShortLe(h)
        out.write((1 shl 7) or (7 shl 4) or (paletteBits - 1))
        out.write(0)
        out.write(0)
        for (i in 0 until tableSize) {
            val c = if (i < palette.size) palette[i] else 0xFF000000.toInt()
            out.write((c ushr 16) and 0xFF)
            out.write((c ushr 8) and 0xFF)
            out.write(c and 0xFF)
        }
        // Netscape loop extension.
        out.write(0x21)
        out.write(0xFF)
        out.write(0x0B)
        writeAscii("NETSCAPE2.0")
        out.write(0x03)
        out.write(0x01)
        writeShortLe(0)
        out.write(0x00)

        val delay = GifLimits.delayHundredths(clampedFps)
        val frameScratch = IntArray(w * h)
        var indexScratch = ByteArray(w * h)
        var written = 0
        for (index in 0 until frameCount) {
            if (isCancelled()) break
            val src = frameProvider(index) ?: break
            val frame =
                when {
                    w == width && h == height -> {
                        src
                    }

                    frameScratch.size == w * h && src.size == width * height -> {
                        val scaled = downscale(src, width, height, w, h)
                        System.arraycopy(scaled, 0, frameScratch, 0, w * h)
                        frameScratch
                    }

                    else -> {
                        src
                    }
                }
            if (indexScratch.size < w * h) {
                // Grow-once scratch; encodeStreaming reuses it across frames.
                indexScratch = ByteArray(w * h)
            }
            MedianCutQuantizer.mapToIndicesInto(frame, w * h, palette, indexScratch)
            val indices = indexScratch
            // Graphic Control Extension.
            out.write(0x21)
            out.write(0xF9)
            out.write(0x04)
            out.write(0x04)
            writeShortLe(delay)
            out.write(0)
            out.write(0x00)
            // Image Descriptor.
            out.write(0x2C)
            writeShortLe(0)
            writeShortLe(0)
            writeShortLe(w)
            writeShortLe(h)
            out.write(0)
            val minCodeSize = max(2, paletteBits)
            out.write(minCodeSize)
            val compressed = LzwEncoder(minCodeSize).encode(indices)
            var offset = 0
            while (offset < compressed.size) {
                val len = min(255, compressed.size - offset)
                out.write(len)
                out.write(compressed, offset, len)
                offset += len
            }
            out.write(0)
            written++
            onProgress(written)
        }
        out.write(0x3B)
        out.flush()
        return written
    }

    private fun winCheck(
        w: Int,
        h: Int,
    ) {
        require(w <= GifLimits.MAX_WIDTH && h <= GifLimits.MAX_HEIGHT) { "GIF size ${w}x$h exceeds 720p bound" }
        require(w.toLong() * h.toLong() <= GifLimits.MAX_PIXELS.toLong()) { "GIF pixel count exceeds 720p bound" }
    }

    private fun downscale(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
    ): IntArray {
        // Box-average downscale for quality.
        val out = IntArray(dstW * dstH)
        for (y in 0 until dstH) {
            val y0 = y * srcH / dstH
            val y1 = max(y0 + 1, (y + 1) * srcH / dstH)
            for (x in 0 until dstW) {
                val x0 = x * srcW / dstW
                val x1 = max(x0 + 1, (x + 1) * srcW / dstW)
                var a = 0L
                var r = 0L
                var g = 0L
                var b = 0L
                var n = 0
                for (sy in y0 until min(y1, srcH)) {
                    for (sx in x0 until min(x1, srcW)) {
                        val c = src[sy * srcW + sx]
                        a += (c ushr 24) and 0xFF
                        r += (c ushr 16) and 0xFF
                        g += (c ushr 8) and 0xFF
                        b += c and 0xFF
                        n++
                    }
                }
                if (n == 0) {
                    out[y * dstW + x] = src[(y0.coerceIn(0, srcH - 1)) * srcW + x0.coerceIn(0, srcW - 1)]
                } else {
                    out[y * dstW + x] =
                        (((a / n).toInt() and 0xFF) shl 24) or
                        (((r / n).toInt() and 0xFF) shl 16) or
                        (((g / n).toInt() and 0xFF) shl 8) or
                        ((b / n).toInt() and 0xFF)
                }
            }
        }
        return out
    }
}

/** Median-cut color quantization over ARGB pixels. */
object MedianCutQuantizer {
    /** Cap on distinct colors tracked (memory bound on photographic frames). */
    const val MAX_UNIQUE_COLORS: Int = 32_768

    /** Cap on the per-frame nearest-color cache (bounded-RAM streaming GIF). */
    const val MAX_COLOR_CACHE: Int = 32_768

    /**
     * Returns a palette of <= [maxColors] ARGB entries (opaque; alpha folded
     * into the color). Deterministic ordering by first split sequence.
     */
    fun quantize(
        frames: List<IntArray>,
        pixelsPerFrame: Int,
        maxColors: Int = 256,
    ): IntArray {
        val histogram = HashMap<Int, Int>()
        for (frame in frames) {
            val limit = min(frame.size, pixelsPerFrame)
            var i = 0
            while (i < limit) {
                val argb = frame[i]
                // Fully transparent pixels map to a single entry.
                val key = if ((argb ushr 24) == 0) 0 else (argb or (0xFF shl 24))
                val existing = histogram[key]
                if (existing != null) {
                    histogram[key] = existing + 1
                } else if (histogram.size < MAX_UNIQUE_COLORS) {
                    histogram[key] = 1
                }
                i++
            }
        }
        if (histogram.isEmpty()) return intArrayOf(0xFF000000.toInt())

        val colors = histogram.keys.toIntArray()
        val counts = IntArray(colors.size) { histogram.getValue(colors[it]) }
        if (colors.size <= maxColors) return colors

        data class Box(
            val from: Int,
            val to: Int,
            val range: Long,
            val channel: Int,
        )

        fun boxRange(
            from: Int,
            to: Int,
        ): Pair<Long, Int> {
            var rMin = Int.MAX_VALUE
            var rMax = Int.MIN_VALUE
            var gMin = Int.MAX_VALUE
            var gMax = Int.MIN_VALUE
            var bMin = Int.MAX_VALUE
            var bMax = Int.MIN_VALUE
            for (i in from until to) {
                val c = colors[i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                rMin = min(rMin, r)
                rMax = max(rMax, r)
                gMin = min(gMin, g)
                gMax = max(gMax, g)
                bMin = min(bMin, b)
                bMax = max(bMax, b)
            }
            val rRange = (rMax - rMin).toLong()
            val gRange = (gMax - gMin).toLong()
            val bRange = (bMax - bMin).toLong()
            val (bestRange, channel) =
                when {
                    rRange >= gRange && rRange >= bRange -> rRange to 16
                    gRange >= bRange -> gRange to 8
                    else -> bRange to 0
                }
            // Weight channel range by perceptual importance.
            val weighted = bestRange * if (channel == 8) 2L else 1L
            return weighted to channel
        }

        val boxes = ArrayList<Box>()
        val firstRange = boxRange(0, colors.size)
        boxes.add(Box(0, colors.size, firstRange.first, firstRange.second))

        while (boxes.size < maxColors) {
            // Pick splittable box with largest range.
            var bestIndex = -1
            var bestRange = -1L
            for ((idx, box) in boxes.withIndex()) {
                if (box.to - box.from > 1 && box.range > bestRange) {
                    bestRange = box.range
                    bestIndex = idx
                }
            }
            if (bestIndex < 0) break
            val box = boxes.removeAt(bestIndex)
            // Sort slice by box channel then split at weighted median.
            val indices = (box.from until box.to).toMutableList()
            val channelShift = box.channel
            indices.sortBy { (colors[it] ushr channelShift) and 0xFF }
            // Reorder colors+counts in place for the slice.
            val sortedColors = IntArray(indices.size) { colors[indices[it]] }
            for (i in indices.indices) colors[box.from + i] = sortedColors[i]

            var total = 0L
            for (i in box.from until box.to) total += counts[i]
            var acc = 0L
            var split = box.from + 1
            for (i in box.from until box.to - 1) {
                acc += counts[i]
                if (acc * 2 >= total) {
                    split = i + 1
                    break
                }
            }
            split = split.coerceIn(box.from + 1, box.to - 1)
            val rangeA = boxRange(box.from, split)
            val rangeB = boxRange(split, box.to)
            boxes.add(Box(box.from, split, rangeA.first, rangeA.second))
            boxes.add(Box(split, box.to, rangeB.first, rangeB.second))
        }

        // Palette = count-weighted average of each box.
        val palette = IntArray(boxes.size)
        for ((idx, box) in boxes.withIndex()) {
            var a = 0L
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0L
            for (i in box.from until box.to) {
                val c = colors[i]
                val w = counts[i].toLong()
                a += ((c ushr 24) and 0xFF) * w
                r += ((c ushr 16) and 0xFF) * w
                g += ((c ushr 8) and 0xFF) * w
                b += (c and 0xFF) * w
                n += w
            }
            if (n == 0L) {
                palette[idx] = 0xFF000000.toInt()
            } else {
                palette[idx] =
                    (((a / n).toInt() and 0xFF) shl 24) or
                    (((r / n).toInt() and 0xFF) shl 16) or
                    (((g / n).toInt() and 0xFF) shl 8) or
                    ((b / n).toInt() and 0xFF)
            }
        }
        return palette
    }

    /** Map ARGB [pixels] to nearest palette indices (cached per color). */
    fun mapToIndices(
        pixels: IntArray,
        pixelCount: Int,
        palette: IntArray,
    ): ByteArray {
        val out = ByteArray(pixelCount)
        mapToIndicesInto(pixels, pixelCount, palette, out)
        return out
    }

    /** Bounded-RAM variant writing into a caller-owned reused buffer. */
    fun mapToIndicesInto(
        pixels: IntArray,
        pixelCount: Int,
        palette: IntArray,
        out: ByteArray,
    ) {
        val cache = HashMap<Int, Int>()
        val limit = min(pixelCount, pixels.size)
        for (i in 0 until limit) {
            val argb = pixels[i]
            val key = if ((argb ushr 24) == 0) 0 else (argb or (0xFF shl 24))
            // Bounded cache (TASK-P0D PSS): noisy frames must not grow the
            // per-frame color cache without limit (heap PSS spike).
            val cached = cache[key]
            val index =
                if (cached != null) {
                    cached
                } else {
                    val computed = nearestIndex(key, palette)
                    if (cache.size < MAX_COLOR_CACHE) cache[key] = computed
                    computed
                }
            out[i] = index.toByte()
        }
    }

    private fun nearestIndex(
        argb: Int,
        palette: IntArray,
    ): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        var best = 0
        var bestDist = Long.MAX_VALUE
        for (i in palette.indices) {
            val c = palette[i]
            val dr = r - ((c ushr 16) and 0xFF)
            val dg = g - ((c ushr 8) and 0xFF)
            val db = b - (c and 0xFF)
            // Weighted Euclidean (perceptual-ish).
            val dist = dr.toLong() * dr * 3 + dg.toLong() * dg * 6 + db.toLong() * db
            if (dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }
}

/** Low-level GIF89a block writer + LZW. */
class GifWriter {
    /** Serialize indexed frames + palette into GIF89a bytes. */
    fun write(
        frames: List<IndexedGifFrame>,
        palette: IntArray,
        fps: Double,
        loop: Boolean,
    ): ByteArray {
        require(frames.isNotEmpty()) { "frames required" }
        val width = frames[0].width
        val height = frames[0].height
        frames.forEach { require(it.width == width && it.height == height) { "frame size mismatch" } }

        // Pad palette to a power of two (2..256) for the global color table.
        val paletteBits = paletteBits(palette.size)
        val tableSize = 1 shl paletteBits

        val out = ByteBufferWriter()
        // Header.
        out.writeAscii("GIF89a")
        // Logical Screen Descriptor.
        out.writeShortLe(width)
        out.writeShortLe(height)
        val globalTableFlag = 1 shl 7
        val colorResolution = 7 shl 4 // 8 bits per primary
        val sortFlag = 0
        out.writeByte(globalTableFlag or colorResolution or sortFlag or (paletteBits - 1))
        out.writeByte(0) // background color index
        out.writeByte(0) // aspect ratio
        // Global Color Table.
        for (i in 0 until tableSize) {
            val c = if (i < palette.size) palette[i] else 0xFF000000.toInt()
            out.writeByte((c ushr 16) and 0xFF)
            out.writeByte((c ushr 8) and 0xFF)
            out.writeByte(c and 0xFF)
        }
        // Netscape looping extension.
        if (loop) {
            out.writeByte(0x21)
            out.writeByte(0xFF)
            out.writeByte(0x0B)
            out.writeAscii("NETSCAPE2.0")
            out.writeByte(0x03)
            out.writeByte(0x01)
            out.writeShortLe(0) // infinite loop
            out.writeByte(0x00)
        }
        val delay = GifLimits.delayHundredths(fps)
        for (frame in frames) {
            // Graphic Control Extension.
            out.writeByte(0x21)
            out.writeByte(0xF9)
            out.writeByte(0x04)
            out.writeByte(0x04) // disposal = restore to background, no transparency
            out.writeShortLe(delay)
            out.writeByte(0) // transparent color index (unused)
            out.writeByte(0) // block terminator
            // Image Descriptor.
            out.writeByte(0x2C)
            out.writeShortLe(0)
            out.writeShortLe(0)
            out.writeShortLe(frame.width)
            out.writeShortLe(frame.height)
            out.writeByte(0) // no local color table, no interlace
            // LZW image data.
            val minCodeSize = max(2, paletteBits)
            out.writeByte(minCodeSize)
            val lzw = LzwEncoder(minCodeSize)
            val compressed = lzw.encode(frame.indices)
            writeSubBlocks(out, compressed)
        }
        // Trailer.
        out.writeByte(0x3B)
        return out.toByteArray()
    }

    /** Bits per palette index: 1..8. */
    fun paletteBits(paletteSize: Int): Int {
        var bits = 1
        while ((1 shl bits) < paletteSize.coerceAtLeast(2) && bits < 8) bits++
        return bits
    }

    private fun writeSubBlocks(
        out: ByteBufferWriter,
        data: ByteArray,
    ) {
        var offset = 0
        while (offset < data.size) {
            val len = min(255, data.size - offset)
            out.writeByte(len)
            out.writeBytes(data, offset, len)
            offset += len
        }
        out.writeByte(0) // block terminator
    }
}

/** GIF variable-length LZW encoder (LSB-first bit packing). */
class LzwEncoder(
    private val minCodeSize: Int,
) {
    private val clearCode = 1 shl minCodeSize
    private val endCode = clearCode + 1

    /** Encode palette [indices] into GIF LZW-compressed bytes. */
    fun encode(indices: ByteArray): ByteArray {
        val out = BitPacker()
        var codeSize = minCodeSize + 1
        var nextCode = endCode + 1
        var dictionary = HashMap<Long, Int>()

        out.write(clearCode, codeSize)
        if (indices.isEmpty()) {
            out.write(endCode, codeSize)
            return out.finish()
        }
        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val key = (prefix.toLong() shl 8) or k.toLong()
            val existing = dictionary[key]
            if (existing != null) {
                prefix = existing
            } else {
                out.write(prefix, codeSize)
                if (nextCode < 4096) {
                    dictionary[key] = nextCode
                    nextCode++
                    if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                } else {
                    out.write(clearCode, codeSize)
                    dictionary = HashMap()
                    codeSize = minCodeSize + 1
                    nextCode = endCode + 1
                }
                prefix = k
            }
        }
        out.write(prefix, codeSize)
        // Code size may have grown after the final dictionary insert.
        if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
        out.write(endCode, codeSize)
        return out.finish()
    }

    private class BitPacker {
        private val bytes = ByteBufferWriter()
        private var accum: Int = 0
        private var bitCount: Int = 0

        fun write(
            value: Int,
            bits: Int,
        ) {
            var v = value
            var remaining = bits
            while (remaining > 0) {
                val take = min(8 - bitCount, remaining)
                accum = accum or ((v and ((1 shl take) - 1)) shl bitCount)
                bitCount += take
                v = v ushr take
                remaining -= take
                if (bitCount == 8) {
                    bytes.writeByte(accum and 0xFF)
                    accum = 0
                    bitCount = 0
                }
            }
        }

        fun finish(): ByteArray {
            if (bitCount > 0) {
                bytes.writeByte(accum and 0xFF)
                accum = 0
                bitCount = 0
            }
            return bytes.toByteArray()
        }
    }
}

/** Growable byte sink with little-endian helpers. */
internal class ByteBufferWriter {
    private var buffer = ByteArray(1024)
    private var size = 0

    fun writeByte(value: Int) {
        ensure(1)
        buffer[size++] = (value and 0xFF).toByte()
    }

    fun writeBytes(
        data: ByteArray,
        offset: Int,
        length: Int,
    ) {
        ensure(length)
        System.arraycopy(data, offset, buffer, size, length)
        size += length
    }

    fun writeShortLe(value: Int) {
        writeByte(value and 0xFF)
        writeByte((value ushr 8) and 0xFF)
    }

    fun writeAscii(text: String) {
        for (c in text) writeByte(c.code)
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private fun ensure(extra: Int) {
        if (size + extra <= buffer.size) return
        var newSize = buffer.size
        while (newSize < size + extra) newSize *= 2
        buffer = buffer.copyOf(newSize)
    }
}
