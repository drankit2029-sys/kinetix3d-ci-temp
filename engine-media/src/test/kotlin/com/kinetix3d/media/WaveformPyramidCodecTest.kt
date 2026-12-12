package com.kinetix3d.media

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WaveformPyramidCodecTest {
    private fun impulsePyramid(): WaveformPyramid {
        val fineCount = WaveformPyramidCodec.FINE_BUCKETS
        val fineMin = FloatArray(fineCount)
        val fineMax = FloatArray(fineCount)
        // Positive impulse at fine bucket 100 (coarse bucket 6 at 256 levels).
        fineMax[100] = 1f
        fineMin[100] = -0.5f
        // Negative impulse at fine bucket 4000 (coarse bucket 250 at 256 levels).
        fineMin[4000] = -1f
        fineMax[4000] = 0.25f
        return WaveformPyramidCodec.buildFromFineMinMax(8_000_000L, fineMin, fineMax)
    }

    @Test
    fun `round trip preserves duration and 256 1024 4096 levels`() {
        val pyramid = impulsePyramid()
        val decoded = WaveformPyramidCodec.decode(WaveformPyramidCodec.encode(pyramid))

        assertNotNull(decoded)
        assertEquals(pyramid, decoded)
        assertEquals(8_000_000L, decoded.durationUs)
        assertEquals(listOf(256, 1024, 4096), decoded.levels.map { it.bucketCount })
        assertEquals(WaveformPyramidCodec.DEFAULT_LEVEL_BUCKETS.toList(), decoded.levels.map { it.bucketCount })
    }

    @Test
    fun `bad magic version truncation and level count decode to null`() {
        val bytes = WaveformPyramidCodec.encode(impulsePyramid())

        val badMagic = bytes.copyOf()
        badMagic[0] = 0
        assertNull(WaveformPyramidCodec.decode(badMagic))

        val badVersion = bytes.copyOf()
        ByteBuffer.wrap(badVersion).order(ByteOrder.BIG_ENDIAN).putInt(4, 99)
        assertNull(WaveformPyramidCodec.decode(badVersion))

        assertNull(WaveformPyramidCodec.decode(bytes.copyOf(bytes.size - 10)))
        assertNull(WaveformPyramidCodec.decode(ByteArray(10)))

        val zeroLevels = bytes.copyOf()
        ByteBuffer.wrap(zeroLevels).order(ByteOrder.BIG_ENDIAN).putInt(16, 0)
        assertNull(WaveformPyramidCodec.decode(zeroLevels))

        val tooManyLevels = bytes.copyOf()
        ByteBuffer.wrap(tooManyLevels).order(ByteOrder.BIG_ENDIAN).putInt(16, 9)
        assertNull(WaveformPyramidCodec.decode(tooManyLevels))
    }

    @Test
    fun `selectLevel picks coarsest level covering target`() {
        val pyramid = impulsePyramid()

        assertEquals(256, pyramid.selectLevel(180).bucketCount)
        assertEquals(1024, pyramid.selectLevel(600).bucketCount)
        assertEquals(4096, pyramid.selectLevel(2500).bucketCount)
        assertEquals(256, pyramid.selectLevel(0).bucketCount)
        assertEquals(4096, pyramid.selectLevel(5_000).bucketCount)
    }

    @Test
    fun `toPeakArray preserves impulse peaks`() {
        val pyramid = impulsePyramid()

        val peaks = pyramid.toPeakArray(256)
        assertEquals(256, peaks.size)
        assertEquals(1f, peaks[6], 1e-6f)
        assertEquals(1f, peaks[250], 1e-6f)
        assertTrue(peaks.maxOrNull() == 1f)

        val finePeaks = pyramid.toPeakArray(4096)
        assertEquals(1f, finePeaks[100], 1e-6f)
        assertEquals(1f, finePeaks[4000], 1e-6f)
    }

    @Test
    fun `build rejects mismatched fine arrays`() {
        assertFailsWith<IllegalArgumentException> {
            WaveformPyramidCodec.buildFromFineMinMax(1L, FloatArray(2), FloatArray(3))
        }
    }
}
