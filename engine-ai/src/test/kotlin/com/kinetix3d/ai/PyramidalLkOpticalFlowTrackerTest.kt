package com.kinetix3d.ai

import kotlinx.coroutines.runBlocking
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PyramidalLkOpticalFlowTrackerTest {
    private val tracker = PyramidalLkOpticalFlowTracker()

    private fun texture(
        x: Float,
        y: Float,
    ): Float {
        val v =
            127.5f +
                55f * sin(x * 0.13f + 1.7f) * cos(y * 0.11f - 0.4f) +
                35f * sin((x + y) * 0.045f + 0.3f) +
                25f * cos((x - y) * 0.07f + 2f) +
                18f * sin(x * 0.021f - y * 0.033f)
        return v.coerceIn(0f, 255f)
    }

    private fun frame(
        width: Int = 160,
        height: Int = 90,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
    ): LumaFrameBuffer {
        val bytes = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sx = (x - shiftX).coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
                val sy = (y - shiftY).coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
                bytes[y * width + x] = texture(sx, sy).toInt().coerceIn(0, 255).toByte()
            }
        }
        return LumaFrameBuffer(width, height, bytes)
    }

    private fun pointAt(
        px: Float,
        py: Float,
        width: Int = 160,
        height: Int = 90,
    ): TrackPoint = TrackPoint(px / (width - 1), py / (height - 1))

    private fun displacementPx(
        result: TrackPoint,
        start: TrackPoint,
        width: Int = 160,
        height: Int = 90,
    ): Pair<Float, Float> = ((result.x - start.x) * (width - 1)) to ((result.y - start.y) * (height - 1))

    @Test
    fun translationPlus6Plus4Tracked() =
        runBlocking {
            val start = pointAt(60f, 40f)
            val result = tracker.trackStep(frame(), frame(shiftX = 6f, shiftY = 4f), listOf(start)).single()
            val (dx, dy) = displacementPx(result, start)
            assertEquals(6f, dx, 1.5f, "dx=$dx")
            assertEquals(4f, dy, 1.5f, "dy=$dy")
            assertTrue(result.confidence > 0.5f, "confidence=${result.confidence}")
        }

    @Test
    fun translationMinus12Plus8TrackedThroughCoarsePyramid() =
        runBlocking {
            val start = pointAt(80f, 45f)
            val result = tracker.trackStep(frame(), frame(shiftX = -12f, shiftY = 8f), listOf(start)).single()
            val (dx, dy) = displacementPx(result, start)
            assertEquals(-12f, dx, 2f, "dx=$dx")
            assertEquals(8f, dy, 2f, "dy=$dy")
            assertTrue(result.confidence > 0.4f, "confidence=${result.confidence}")
        }

    @Test
    fun subpixelTranslationTracked() =
        runBlocking {
            val start = pointAt(70f, 44f)
            val result = tracker.trackStep(frame(), frame(shiftX = 1.5f, shiftY = -0.75f), listOf(start)).single()
            val (dx, dy) = displacementPx(result, start)
            assertEquals(1.5f, dx, 0.75f, "dx=$dx")
            assertEquals(-0.75f, dy, 0.75f, "dy=$dy")
            assertTrue(result.confidence > 0.4f, "confidence=${result.confidence}")
        }

    @Test
    fun staticFrameHasZeroDrift() =
        runBlocking {
            val start = pointAt(70f, 44f)
            val result = tracker.trackStep(frame(), frame(), listOf(start)).single()
            val (dx, dy) = displacementPx(result, start)
            assertEquals(0f, dx, 0.75f, "dx=$dx")
            assertEquals(0f, dy, 0.75f, "dy=$dy")
            assertTrue(result.confidence > 0.5f, "confidence=${result.confidence}")
        }

    @Test
    fun multiFrameSequenceTracksAndCountsLostFrames() =
        runBlocking {
            val frames =
                listOf(
                    frame(),
                    frame(shiftX = 3f, shiftY = 0f),
                    frame(shiftX = 6f, shiftY = 2f),
                    frame(shiftX = 9f, shiftY = 4f),
                )
            val times = listOf(0L, 33_333L, 66_666L, 100_000L)
            val start = pointAt(60f, 40f)
            val track = tracker.trackSequence(frames, start, times)
            assertEquals(4, track.samples.size)
            assertEquals(0, track.lostFrameCount)
            assertEquals(times, track.samples.map { it.timeUs })
            val last = track.samples.last()
            val dxPx = (last.x - start.x) * 159f
            val dyPx = (last.y - start.y) * 89f
            assertEquals(9f, dxPx, 2f, "dxPx=$dxPx")
            assertEquals(4f, dyPx, 2f, "dyPx=$dyPx")
        }

    @Test
    fun bakeProducesStrictlyIncreasingKeyframes() =
        runBlocking {
            val track =
                PointTrackResult(
                    samples =
                        listOf(
                            PointTrackSample(200_000L, 0.60f, 0.40f, 1f),
                            PointTrackSample(0L, 0.50f, 0.50f, 1f),
                            PointTrackSample(100_000L, 0.55f, 0.45f, 1f),
                            PointTrackSample(100_000L, 0.56f, 0.44f, 1f),
                        ),
                    lostFrameCount = 0,
                )
            val (dxCurve, dyCurve) = tracker.bakeCornerPinTranslationCurves(track)
            assertEquals(listOf(0L, 100_000L, 200_000L), dxCurve.keyframes.map { it.timeUs })
            assertEquals(listOf(0L, 100_000L, 200_000L), dyCurve.keyframes.map { it.timeUs })
            assertTrue(dxCurve.keyframes.zipWithNext().all { (a, b) -> b.timeUs > a.timeUs })
        }

    @Test
    fun bakeUsesExactAspectAndYUpInversion() =
        runBlocking {
            val track =
                PointTrackResult(
                    samples =
                        listOf(
                            PointTrackSample(0L, 0.50f, 0.50f, 1f),
                            PointTrackSample(100_000L, 0.50f, 0.40f, 1f),
                            PointTrackSample(200_000L, 0.60f, 0.40f, 1f),
                        ),
                    lostFrameCount = 0,
                )
            val (dxCurve, dyCurve) =
                tracker.bakeCornerPinTranslationCurves(track, viewportWidth = 1920, viewportHeight = 1080)
            val aspect = 1080f / 1920f
            assertEquals(0f, dxCurve.keyframes[0].value, 1e-4f)
            assertEquals(0f, dyCurve.keyframes[0].value, 1e-4f)
            // Moving up on screen (smaller top-down y) must yield positive GL dy.
            assertEquals(0f, dxCurve.keyframes[1].value, 1e-4f)
            assertEquals(0.10f, dyCurve.keyframes[1].value, 1e-4f)
            assertEquals(0.10f / aspect, dxCurve.keyframes[2].value, 1e-4f)
            assertEquals(0.10f, dyCurve.keyframes[2].value, 1e-4f)
        }

    @Test
    fun bakeDeduplicatesSmallDeltasWithinMinDelta() =
        runBlocking {
            val track =
                PointTrackResult(
                    samples =
                        listOf(
                            PointTrackSample(0L, 0.50f, 0.50f, 1f),
                            PointTrackSample(100_000L, 0.5001f, 0.50f, 1f),
                            PointTrackSample(200_000L, 0.51f, 0.49f, 1f),
                        ),
                    lostFrameCount = 0,
                )
            val (dxCurve, _) = tracker.bakeCornerPinTranslationCurves(track, minDeltaNorm = 0.0005f)
            assertEquals(listOf(0L, 200_000L), dxCurve.keyframes.map { it.timeUs })
        }

    @Test
    fun uniformPatchIsRejectedWithLowConfidence() =
        runBlocking {
            val uniform = LumaFrameBuffer(160, 90, ByteArray(160 * 90) { 128.toByte() })
            val start = pointAt(80f, 45f)
            val result = tracker.trackStep(uniform, uniform, listOf(start)).single()
            assertTrue(result.confidence < 0.1f, "confidence=${result.confidence}")
            assertEquals(start.x, result.x, 1e-4f)
            assertEquals(start.y, result.y, 1e-4f)
        }

    @Test
    fun outOfBoundsPointIsClamped() =
        runBlocking {
            val corner = pointAt(1.5f, 1.5f)
            val tracked = tracker.trackStep(frame(), frame(shiftX = -8f, shiftY = -8f), listOf(corner)).single()
            assertTrue(tracked.x in 0f..1f && tracked.y in 0f..1f, "tracked=$tracked")
            val outside = TrackPoint(1.2f, -0.1f)
            val clamped = tracker.trackStep(frame(), frame(shiftX = 4f, shiftY = 0f), listOf(outside)).single()
            assertTrue(clamped.x in 0f..1f && clamped.y in 0f..1f, "clamped=$clamped")
            assertTrue(clamped.x.isFinite() && clamped.y.isFinite())
        }

    @Test
    fun occludedPatchReducesConfidence() =
        runBlocking {
            val start = pointAt(66f, 44f)
            val occludedBytes = frame(shiftX = 6f, shiftY = 4f).lumaBytes.copyOf()
            val width = 160
            for (y in 32..56) {
                for (x in 54..78) {
                    occludedBytes[y * width + x] = 0
                }
            }
            val occluded = LumaFrameBuffer(width, 90, occludedBytes)
            val result = tracker.trackStep(frame(), occluded, listOf(start)).single()
            assertTrue(
                result.confidence < PyramidalLkOpticalFlowTracker.LOW_CONFIDENCE,
                "confidence=${result.confidence}",
            )
        }

    @Test
    fun invalidBufferDimensionsRejectedAndTinyFrameSafe() =
        runBlocking {
            assertFailsWith<IllegalArgumentException> { LumaFrameBuffer(0, 90, ByteArray(0)) }
            assertFailsWith<IllegalArgumentException> { LumaFrameBuffer(321, 90, ByteArray(321 * 90)) }
            assertFailsWith<IllegalArgumentException> { LumaFrameBuffer(160, 181, ByteArray(160 * 181)) }
            assertFailsWith<IllegalArgumentException> { LumaFrameBuffer(160, 90, ByteArray(10)) }
            val tiny = LumaFrameBuffer(1, 1, byteArrayOf(128.toByte()))
            val result = tracker.trackStep(tiny, tiny, listOf(TrackPoint(0.5f, 0.5f))).single()
            assertEquals(0f, result.confidence, 1e-4f)
            assertTrue(result.x in 0f..1f && result.y in 0f..1f)
            val small = frame(width = 3, height = 3)
            val smallResult = tracker.trackStep(small, small, listOf(TrackPoint(0.5f, 0.5f))).single()
            assertTrue(smallResult.x in 0f..1f && smallResult.y in 0f..1f)
            assertTrue(smallResult.x.isFinite() && smallResult.y.isFinite())
        }
}
