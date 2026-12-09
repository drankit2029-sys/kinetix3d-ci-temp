package com.kinetix3d.media

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WavStemWriterTest {
    private fun tempTarget(name: String): File {
        val dir = Files.createTempDirectory("wavstem").toFile()
        return File(dir, name)
    }

    @Test
    fun `44 byte RIFF WAV header for 16 bit`() {
        val target = tempTarget("stem16.wav")
        val writer = WavStemWriter(target, sampleRate = 48_000, channels = 2, bitsPerSample = 16)
        writer.writeSamples(floatArrayOf(0f, 0f, 0.5f, -0.5f, 1f, -1f))
        writer.finish()

        val bytes = target.readBytes()
        assertTrue(bytes.size >= 44, "at least 44-byte header")
        // RIFF....WAVEfmt ....data
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVE", String(bytes, 8, 4))
        assertEquals("fmt ", String(bytes, 12, 4))
        assertEquals("data", String(bytes, 36, 4))
        // fmt chunk size 16, PCM format 1
        assertEquals(16, readIntLE(bytes, 16))
        assertEquals(1, readShortLE(bytes, 20))
        // channels=2 sampleRate=48000 blockAlign=4 byteRate=192000 bits=16
        assertEquals(2, readShortLE(bytes, 22))
        assertEquals(48_000, readIntLE(bytes, 24))
        assertEquals(192_000, readIntLE(bytes, 28))
        assertEquals(4, readShortLE(bytes, 32))
        assertEquals(16, readShortLE(bytes, 34))
        // no leftover temp
        assertFalse(File(target.absolutePath + ".tmp").exists(), "0 leftover temp files")
    }

    @Test
    fun `16 bit PCM byte length`() {
        val target = tempTarget("stem16len.wav")
        val writer = WavStemWriter(target, sampleRate = 48_000, channels = 2, bitsPerSample = 16)
        // 100 stereo frames = 400 samples; 16-bit = 2 bytes => 800 data bytes
        val samples = FloatArray(200) { 0.1f }
        writer.writeSamples(samples)
        writer.finish()

        val bytes = target.readBytes()
        assertEquals(44 + 400, bytes.size, "44 header + 16-bit PCM data bytes")
        val dataSize = readIntLE(bytes, 40)
        assertEquals(400, dataSize)
        val riffSize = readIntLE(bytes, 4)
        assertEquals(36 + 400, riffSize)
    }

    @Test
    fun `24 bit PCM byte length`() {
        val target = tempTarget("stem24.wav")
        val writer = WavStemWriter(target, sampleRate = 48_000, channels = 2, bitsPerSample = 24)
        // 100 stereo frames = 200 samples; 24-bit = 3 bytes => 600 data bytes
        writer.writeSamples(FloatArray(200) { 0.1f })
        writer.finish()

        val bytes = target.readBytes()
        assertEquals(44 + 600, bytes.size, "44 header + 24-bit PCM data bytes")
        assertEquals(24, readShortLE(bytes, 34))
        // blockAlign = 2ch * 3 = 6 ; byteRate = 48000*6
        assertEquals(6, readShortLE(bytes, 32))
        assertEquals(48_000 * 6, readIntLE(bytes, 28))
        assertEquals(600, readIntLE(bytes, 40))
    }

    @Test
    fun `tmp deleted on error`() {
        val target = tempTarget("err.wav")
        val tmp = File(target.absolutePath + ".tmp")
        val writer = WavStemWriter(target, bitsPerSample = 16)
        // write something then force an error on finish path
        writer.writeSamples(floatArrayOf(0.1f, 0.1f))
        // Simulate cancellation path: cancel() must delete tmp.
        writer.cancel()
        assertFalse(tmp.exists(), ".tmp deleted on cancel")
        assertFalse(target.exists(), "no target produced on cancel")
    }

    @Test
    fun `tmp deleted when cancelled inside use`() {
        val target = tempTarget("cancel.wav")
        val tmp = File(target.absolutePath + ".tmp")
        try {
            WavStemWriter(target, bitsPerSample = 16).use { writer ->
                writer.writeSamples(floatArrayOf(0.1f, 0.1f))
                error("boom") // trigger error inside block
            }
        } catch (t: Throwable) {
            // expected
        }
        assertFalse(tmp.exists(), ".tmp deleted inside finally on error")
        assertFalse(target.exists(), "no partial target")
    }

    @Test
    fun `invalid bits per sample rejected`() {
        assertFailsWith<IllegalArgumentException> { WavStemWriter(tempTarget("x.wav"), bitsPerSample = 8) }
    }

    @Test
    fun `writePcm16Bytes matches writePcm16 sample parity`() {
        val shorts = ShortArray(1000) { (it * 37 - 500).toShort() }
        val packed =
            ByteArray(shorts.size * 2) { idx ->
                val s = shorts[idx / 2].toInt()
                if (idx % 2 == 0) (s and 0xFF).toByte() else ((s ushr 8) and 0xFF).toByte()
            }

        val viaShorts = tempTarget("parity_shorts.wav")
        WavStemWriter(viaShorts, sampleRate = 44_100, channels = 2, bitsPerSample = 16).use { w ->
            w.writePcm16(shorts)
            w.finish()
        }
        val viaBytes = tempTarget("parity_bytes.wav")
        WavStemWriter(viaBytes, sampleRate = 44_100, channels = 2, bitsPerSample = 16).use { w ->
            // Offset/length slicing must respect the frame-aligned window.
            w.writePcm16Bytes(packed, offset = 4, length = packed.size - 4)
            w.finish()
        }

        val shortsBytes = viaShorts.readBytes()
        val bytesBytes = viaBytes.readBytes()
        assertEquals(44 + shorts.size * 2, shortsBytes.size, "44 header + 16-bit PCM data bytes")
        assertEquals(44 + packed.size - 4, bytesBytes.size)
        assertEquals(readIntLE(bytesBytes, 40), readIntLE(shortsBytes, 40) - 4)
        assertEquals(readIntLE(bytesBytes, 4), 36 + packed.size - 4)
        // Sample parity after the 2-frame (4-byte) skip.
        for (i in 4 until packed.size) {
            assertEquals(shortsBytes[44 + i], bytesBytes[44 + i - 4], "sample byte $i")
        }
    }

    @Test
    fun `multi second buffered writePcm16 over 64 KB produces valid header and exact length`() {
        val target = tempTarget("stem_multi_second.wav")
        val sampleRate = 48_000
        val channels = 2
        val totalFrames = sampleRate * 3 // 3 s stereo = 576 000 bytes > 64 KB
        val expected = ShortArray(totalFrames * channels) { (it % 512 - 256).toShort() }
        WavStemWriter(target, sampleRate = sampleRate, channels = channels, bitsPerSample = 16).use { w ->
            var written = 0
            while (written < expected.size) {
                // Frame-aligned chunks (channels = 2) so no partial frame is dropped.
                val chunk = minOf(998, expected.size - written)
                w.writePcm16(expected, offset = written, count = chunk)
                written += chunk
            }
            w.finish()
        }

        val bytes = target.readBytes()
        val dataBytes = totalFrames * channels * 2
        assertEquals(44 + dataBytes, bytes.size, "44-byte header + exact PCM payload")
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVE", String(bytes, 8, 4))
        assertEquals("data", String(bytes, 36, 4))
        assertEquals(36 + dataBytes, readIntLE(bytes, 4))
        assertEquals(dataBytes, readIntLE(bytes, 40))
        assertEquals(16, readShortLE(bytes, 34))
        assertEquals(4, readShortLE(bytes, 32))
        // Full sample parity for every frame.
        for (i in expected.indices) {
            val off = 44 + i * 2
            val actual = ((bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)).toShort()
            assertEquals(expected[i], actual, "sample $i")
        }
        assertFalse(File(target.absolutePath + ".tmp").exists(), "0 leftover temp files")
    }

    private fun readIntLE(
        b: ByteArray,
        off: Int,
    ): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readShortLE(
        b: ByteArray,
        off: Int,
    ): Int = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
}
