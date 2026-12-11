package com.kinetix3d.render.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GifExporterTest {
    private fun solidFrame(
        width: Int,
        height: Int,
        argb: Int,
    ): IntArray = IntArray(width * height) { argb }

    @Test
    fun `encodes a valid gif89a header and trailer`() {
        val frames =
            listOf(
                solidFrame(8, 8, 0xFFFF0000.toInt()),
                solidFrame(8, 8, 0xFF00FF00.toInt()),
            )
        val result = GifExporter().encode(frames, width = 8, height = 8, fps = 12.0)
        val bytes = result.bytes
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), bytes.last())
        assertEquals(8, result.width)
        assertEquals(8, result.height)
        assertEquals(2, result.frameCount)
        assertTrue(result.paletteSize <= 256)
    }

    @Test
    fun `palette never exceeds 256 colors`() {
        // Gradient with many distinct colors.
        val w = 64
        val h = 64
        val frame =
            IntArray(w * h) { i ->
                val r = (i * 7) and 0xFF
                val g = (i * 13) and 0xFF
                val b = (i * 29) and 0xFF
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        val result = GifExporter().encode(listOf(frame), w, h)
        assertTrue(result.paletteSize <= 256)
        assertTrue(result.paletteSize > 1)
    }

    @Test
    fun `size is clamped to 720p`() {
        val w = 2000
        val h = 1200
        val frame = solidFrame(w, h, 0xFF123456.toInt())
        val result = GifExporter().encode(listOf(frame), w, h)
        assertTrue(result.wasClamped)
        assertTrue(result.width <= GifLimits.MAX_WIDTH)
        assertTrue(result.height <= GifLimits.MAX_HEIGHT)
        assertTrue(result.width.toLong() * result.height <= GifLimits.MAX_PIXELS.toLong())
        // Aspect preserved.
        assertEquals(2000.0 / 1200.0, result.width.toDouble() / result.height, 0.05)
    }

    @Test
    fun `fps is clamped to 24`() {
        val frame = solidFrame(8, 8, 0xFF0000FF.toInt())
        val result = GifExporter().encode(listOf(frame), 8, 8, fps = 60.0)
        assertEquals(24.0, result.fps)
        assertEquals(4, GifLimits.delayHundredths(60.0)) // 100/24 = 4.17 -> 4
    }

    @Test
    fun `few colors round-trip exactly through the palette`() {
        val palette = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt())
        val pixels = intArrayOf(palette[0], palette[1], palette[2], palette[1], palette[0])
        val indices = MedianCutQuantizer.mapToIndices(pixels, pixels.size, palette)
        assertEquals(0.toByte(), indices[0])
        assertEquals(1.toByte(), indices[1])
        assertEquals(2.toByte(), indices[2])
        assertEquals(1.toByte(), indices[3])
        assertEquals(0.toByte(), indices[4])
    }

    @Test
    fun `lzw output is stable and non-empty`() {
        val indices = ByteArray(64) { (it % 4).toByte() }
        val encoder = LzwEncoder(2)
        val a = encoder.encode(indices)
        val b = encoder.encode(indices)
        assertTrue(a.isNotEmpty())
        assertTrue(a.contentEquals(b))
        // Highly repetitive data compresses below the raw size.
        val repetitive = ByteArray(1024) { 0 }
        assertTrue(LzwEncoder(2).encode(repetitive).size < repetitive.size)
    }

    @Test
    fun `palette bits scale with palette size`() {
        val writer = GifWriter()
        assertEquals(1, writer.paletteBits(2))
        assertEquals(2, writer.paletteBits(4))
        assertEquals(8, writer.paletteBits(256))
        assertNotNull(writer.paletteBits(3))
    }

    @Test
    fun `multiple frames produce multiple image descriptors`() {
        val frames = List(3) { solidFrame(4, 4, 0xFF000000.toInt() or (it * 50)) }
        val bytes = GifExporter().encode(frames, 4, 4).bytes
        // Image descriptor separator 0x2C appears once per frame.
        val count = bytes.count { it == 0x2C.toByte() }
        assertEquals(3, count)
    }
}

class GifExporterStreamingTest {
    @org.junit.Test
    fun `encodeStreaming emits GIF89a with bounded frames`() {
        val stream = java.io.ByteArrayOutputStream()
        val frames =
            listOf(
                IntArray(16 * 16) { 0xFFFF0000.toInt() },
                IntArray(16 * 16) { 0xFF00FF00.toInt() },
                IntArray(16 * 16) { 0xFF0000FF.toInt() },
            )
        var progress = 0
        val written =
            GifExporter().encodeStreaming(
                width = 16,
                height = 16,
                frameCount = 3,
                fps = 12,
                outputStream = stream,
                onProgress = { progress = it },
                frameProvider = { frames.getOrNull(it) },
            )
        assertEquals(3, written)
        assertEquals(3, progress)
        val bytes = stream.toByteArray()
        assertTrue(bytes.size > 100)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), bytes[bytes.size - 1])
    }

    @org.junit.Test
    fun `encodeStreaming honours cancellation`() {
        val stream = java.io.ByteArrayOutputStream()
        var calls = 0
        val written =
            GifExporter().encodeStreaming(
                width = 8,
                height = 8,
                frameCount = 10,
                fps = 12,
                outputStream = stream,
                isCancelled = { calls > 3 },
                frameProvider = {
                    calls++
                    IntArray(8 * 8) { 0xFF112233.toInt() }
                },
            )
        assertTrue(written < 10, "written=$written")
    }
}
