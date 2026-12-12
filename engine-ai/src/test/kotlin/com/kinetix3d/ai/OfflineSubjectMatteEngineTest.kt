package com.kinetix3d.ai

import com.kinetix3d.platform.api.PreferredNpuBackend
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineSubjectMatteEngineTest {
    private val engine = OfflineSubjectMatteEngine()
    private val width = 128
    private val height = 72

    private data class Rgb(
        val r: Int,
        val g: Int,
        val b: Int,
    )

    private fun frame(pixel: (x: Int, y: Int) -> Rgb): RgbFrameBuffer {
        val bytes = ByteArray(width * height * 3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val c = pixel(x, y)
                val offset = (y * width + x) * 3
                bytes[offset] = c.r.toByte()
                bytes[offset + 1] = c.g.toByte()
                bytes[offset + 2] = c.b.toByte()
            }
        }
        return RgbFrameBuffer(width, height, bytes)
    }

    private fun centeredSubjectFrame(
        background: Rgb,
        subject: Rgb,
    ): RgbFrameBuffer =
        frame { x, y ->
            if (x in 32 until 96 && y in 18 until 54) subject else background
        }

    private fun alphaAt(
        result: SubjectMatteResult,
        x: Int,
        y: Int,
    ): Int = result.alphaBytes[y * result.width + x].toInt() and 0xFF

    @Test
    fun brightCenteredSubjectOnDarkBorder() =
        runBlocking {
            val result =
                engine.estimateMatte(
                    centeredSubjectFrame(Rgb(20, 20, 20), Rgb(240, 240, 240)),
                    PreferredNpuBackend.OPENCL_GPU,
                )
            assertEquals(width, result.width)
            assertEquals(height, result.height)
            assertEquals(PreferredNpuBackend.OPENCL_GPU, result.backendUsed)
            assertTrue(
                result.foregroundCoverage in 0.15f..0.60f,
                "coverage=${result.foregroundCoverage}",
            )
            assertTrue(alphaAt(result, width / 2, height / 2) > 200, "center=${alphaAt(result, width / 2, height / 2)}")
            assertTrue(alphaAt(result, 2, 2) < 40, "corner=${alphaAt(result, 2, 2)}")
            assertTrue(alphaAt(result, width - 3, height - 3) < 40)
            assertTrue(result.alphaBytes.all { it.toInt() and 0xFF in 0..255 })
        }

    @Test
    fun coloredSubjectOnGreenBorder() =
        runBlocking {
            val result =
                engine.estimateMatte(
                    centeredSubjectFrame(Rgb(30, 190, 50), Rgb(220, 70, 60)),
                    PreferredNpuBackend.XNNPACK_CPU,
                )
            assertTrue(
                result.foregroundCoverage in 0.15f..0.60f,
                "coverage=${result.foregroundCoverage}",
            )
            assertTrue(alphaAt(result, width / 2, height / 2) > 180, "center=${alphaAt(result, width / 2, height / 2)}")
            assertTrue(alphaAt(result, 2, 2) < 40, "corner=${alphaAt(result, 2, 2)}")
            assertTrue(alphaAt(result, width - 3, 2) < 40, "corner=${alphaAt(result, width - 3, 2)}")
        }

    @Test
    fun guidedFilterPreservesSharpSubjectEdge() =
        runBlocking {
            val result =
                engine.estimateMatte(
                    centeredSubjectFrame(Rgb(20, 20, 20), Rgb(240, 240, 240)),
                    PreferredNpuBackend.XNNPACK_CPU,
                )
            val y = height / 2
            val insideNearEdge = alphaAt(result, 93, y)
            val outsideNearEdge = alphaAt(result, 98, y)
            assertTrue(alphaAt(result, 89, y) > 220, "deepInside=${alphaAt(result, 89, y)}")
            assertTrue(alphaAt(result, 101, y) < 40, "deepOutside=${alphaAt(result, 101, y)}")
            assertTrue(insideNearEdge > 170, "insideNearEdge=$insideNearEdge")
            assertTrue(outsideNearEdge < 70, "outsideNearEdge=$outsideNearEdge")
            assertTrue(insideNearEdge - outsideNearEdge > 120, "jump=${insideNearEdge - outsideNearEdge}")
        }

    @Test
    fun uniformBlackFrameReturnsZeroMatte() =
        runBlocking {
            val result =
                engine.estimateMatte(frame { _, _ -> Rgb(0, 0, 0) }, PreferredNpuBackend.XNNPACK_CPU)
            assertEquals(0f, result.foregroundCoverage, 0f)
            assertTrue(result.alphaBytes.all { it.toInt() == 0 })
        }

    @Test
    fun uniformWhiteFrameReturnsZeroMatte() =
        runBlocking {
            val result =
                engine.estimateMatte(frame { _, _ -> Rgb(255, 255, 255) }, PreferredNpuBackend.QNN_HTP)
            assertEquals(0f, result.foregroundCoverage, 0f)
            assertEquals(PreferredNpuBackend.QNN_HTP, result.backendUsed)
            assertTrue(result.alphaBytes.all { it.toInt() == 0 })
        }

    @Test
    fun kmatRoundTripPreservesDimensionsAndAlpha() {
        val alpha = byteArrayOf(0, 17, 127, -128, 64, -1, 33, 99, 200.toByte(), 0, 255.toByte(), 42)
        val encoded = KmatMatteCodec.encode(4, 3, alpha)
        assertEquals(16 + alpha.size, encoded.size)
        assertEquals('K'.code, encoded[0].toInt() and 0xFF)
        assertEquals('M'.code, encoded[1].toInt() and 0xFF)
        assertEquals('A'.code, encoded[2].toInt() and 0xFF)
        assertEquals('T'.code, encoded[3].toInt() and 0xFF)
        val decoded = KmatMatteCodec.decode(encoded)
        assertTrue(decoded != null)
        assertEquals(4, decoded.first)
        assertEquals(3, decoded.second)
        assertTrue(decoded.third.contentEquals(alpha))
    }

    @Test
    fun kmatBadMagicReturnsNull() {
        val encoded = KmatMatteCodec.encode(2, 2, byteArrayOf(1, 2, 3, 4))
        encoded[0] = 'X'.code.toByte()
        assertNull(KmatMatteCodec.decode(encoded))
    }

    @Test
    fun kmatBadVersionReturnsNull() {
        val encoded = KmatMatteCodec.encode(2, 2, byteArrayOf(1, 2, 3, 4))
        encoded[7] = 2
        assertNull(KmatMatteCodec.decode(encoded))
    }

    @Test
    fun kmatTruncatedOrWrongLengthPayloadReturnsNull() {
        val encoded = KmatMatteCodec.encode(3, 2, byteArrayOf(9, 8, 7, 6, 5, 4))
        assertNull(KmatMatteCodec.decode(encoded.copyOf(encoded.size - 1)))
        assertNull(KmatMatteCodec.decode(encoded + byteArrayOf(0)))
        assertNull(KmatMatteCodec.decode(encoded.copyOf(8)))
        assertNull(KmatMatteCodec.decode(ByteArray(0)))
    }

    @Test
    fun rgbFrameBufferSizeGuard() {
        assertFailsWith<IllegalArgumentException> { RgbFrameBuffer(257, 10, ByteArray(257 * 10 * 3)) }
        assertFailsWith<IllegalArgumentException> { RgbFrameBuffer(10, 145, ByteArray(10 * 145 * 3)) }
        assertFailsWith<IllegalArgumentException> { RgbFrameBuffer(0, 10, ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { RgbFrameBuffer(16, 16, ByteArray(10)) }
        assertFailsWith<IllegalArgumentException> {
            SubjectMatteResult(4, 4, ByteArray(3), PreferredNpuBackend.XNNPACK_CPU, 0f)
        }
    }
}
