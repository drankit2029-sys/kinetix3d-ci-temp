package com.kinetix3d.ai

import kotlinx.coroutines.runBlocking
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PlanarHomographyTrackerTest {
    private val tracker = PlanarHomographyTracker()
    private val width = 160
    private val height = 90
    private val insetQuad = PlanarQuad(0.25f, 0.25f, 0.75f, 0.25f, 0.75f, 0.75f, 0.25f, 0.75f)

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

    private fun frameShift(
        shiftX: Float,
        shiftY: Float,
    ): LumaFrameBuffer {
        val bytes = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sx = (x - shiftX).coerceIn(0f, (width - 1).toFloat())
                val sy = (y - shiftY).coerceIn(0f, (height - 1).toFloat())
                bytes[y * width + x] = texture(sx, sy).toInt().coerceIn(0, 255).toByte()
            }
        }
        return LumaFrameBuffer(width, height, bytes)
    }

    /** Builds a frame by sampling the texture through a normalized source mapping. */
    private fun frameFromSourceMapping(sourceFor: (nx: Float, ny: Float) -> Pair<Float, Float>): LumaFrameBuffer {
        val bytes = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val (snx, sny) = sourceFor(x.toFloat() / (width - 1), y.toFloat() / (height - 1))
                val sx = (snx * (width - 1)).coerceIn(0f, (width - 1).toFloat())
                val sy = (sny * (height - 1)).coerceIn(0f, (height - 1).toFloat())
                bytes[y * width + x] = texture(sx, sy).toInt().coerceIn(0, 255).toByte()
            }
        }
        return LumaFrameBuffer(width, height, bytes)
    }

    private fun corners(quad: PlanarQuad): List<Pair<Float, Float>> =
        listOf(quad.tlX to quad.tlY, quad.trX to quad.trY, quad.brX to quad.brY, quad.blX to quad.blY)

    private fun assertQuadNear(
        actual: PlanarQuad,
        expected: PlanarQuad,
        tolerance: Float,
    ) {
        val a = corners(actual)
        val e = corners(expected)
        for (i in 0..3) {
            assertEquals(e[i].first, a[i].first, tolerance, "corner $i x: ${a[i]} vs ${e[i]}")
            assertEquals(e[i].second, a[i].second, tolerance, "corner $i y: ${a[i]} vs ${e[i]}")
        }
    }

    private fun invert3(m: FloatArray): FloatArray {
        val a = m[0].toDouble()
        val b = m[1].toDouble()
        val c = m[2].toDouble()
        val d = m[3].toDouble()
        val e = m[4].toDouble()
        val f = m[5].toDouble()
        val g = m[6].toDouble()
        val h = m[7].toDouble()
        val i = m[8].toDouble()
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        return floatArrayOf(
            ((e * i - f * h) / det).toFloat(),
            ((c * h - b * i) / det).toFloat(),
            ((b * f - c * e) / det).toFloat(),
            ((f * g - d * i) / det).toFloat(),
            ((a * i - c * g) / det).toFloat(),
            ((c * d - a * f) / det).toFloat(),
            ((d * h - e * g) / det).toFloat(),
            ((b * g - a * h) / det).toFloat(),
            ((a * e - b * d) / det).toFloat(),
        )
    }

    @Test
    fun identityStaticQuadAndHomography() =
        runBlocking {
            val frame = frameShift(0f, 0f)
            val sample = tracker.trackStep(frame, frame, insetQuad, timeUs = 1_000L)
            assertEquals(1_000L, sample.timeUs)
            assertQuadNear(sample.quad, insetQuad, tolerance = 0.01f)
            assertTrue(sample.confidence > 0.5f, "confidence=${sample.confidence}")
            assertEquals(1f, sample.homography3x3[0], 0.02f)
            assertEquals(1f, sample.homography3x3[4], 0.02f)
            assertEquals(0f, sample.homography3x3[2], 0.01f)
            assertEquals(0f, sample.homography3x3[5], 0.01f)
        }

    @Test
    fun pureTranslationTracking() =
        runBlocking {
            val sample = tracker.trackStep(frameShift(0f, 0f), frameShift(8f, 6f), insetQuad)
            val dx = 8f / (width - 1)
            val dy = 6f / (height - 1)
            val expected =
                PlanarQuad(
                    insetQuad.tlX + dx,
                    insetQuad.tlY + dy,
                    insetQuad.trX + dx,
                    insetQuad.trY + dy,
                    insetQuad.brX + dx,
                    insetQuad.brY + dy,
                    insetQuad.blX + dx,
                    insetQuad.blY + dy,
                )
            assertQuadNear(sample.quad, expected, tolerance = 0.012f)
            assertTrue(sample.confidence > 0.5f, "confidence=${sample.confidence}")
            assertEquals(dx, sample.homography3x3[2], 0.012f)
            assertEquals(dy, sample.homography3x3[5], 0.012f)
        }

    @Test
    fun downwardTranslationBakesToNegativeDy() =
        runBlocking {
            val d = 0.1f
            val shifted = PlanarQuad(0f, d, 1f, d, 1f, 1f + d, 0f, 1f + d)
            val curves =
                tracker.bakeCornerPinCurves(
                    listOf(PlanarTrackSample(0L, shifted, PlanarHomographyTracker.identityHomography(), 1f)),
                )
            assertEquals(
                -d,
                curves.tlY.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                -d,
                curves.trY.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                -d,
                curves.brY.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                -d,
                curves.blY.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                0f,
                curves.tlX.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                0f,
                curves.trX.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                0f,
                curves.brX.keyframes
                    .single()
                    .value,
                1e-4f,
            )
            assertEquals(
                0f,
                curves.blX.keyframes
                    .single()
                    .value,
                1e-4f,
            )
        }

    @Test
    fun uniformScale12Tracking() =
        runBlocking {
            val center = 0.5f
            val curr =
                frameFromSourceMapping { nx, ny ->
                    (center + (nx - center) / 1.2f) to (center + (ny - center) / 1.2f)
                }
            val sample = tracker.trackStep(frameShift(0f, 0f), curr, insetQuad)

            fun scaled(value: Float): Float = center + 1.2f * (value - center)
            val expected =
                PlanarQuad(
                    scaled(insetQuad.tlX),
                    scaled(insetQuad.tlY),
                    scaled(insetQuad.trX),
                    scaled(insetQuad.trY),
                    scaled(insetQuad.brX),
                    scaled(insetQuad.brY),
                    scaled(insetQuad.blX),
                    scaled(insetQuad.blY),
                )
            assertQuadNear(sample.quad, expected, tolerance = 0.02f)
            assertTrue(sample.confidence > 0.4f, "confidence=${sample.confidence}")
        }

    @Test
    fun perspectiveTrapezoidWarpWithinTwoPixels() =
        runBlocking {
            val forward =
                floatArrayOf(
                    1f,
                    0f,
                    0.04f,
                    0f,
                    1f,
                    0.03f,
                    0.12f,
                    0.08f,
                    1f,
                )
            val inverse = invert3(forward)
            val curr =
                frameFromSourceMapping { nx, ny ->
                    PlanarHomographyTracker.applyHomography(inverse, nx, ny) ?: (nx to ny)
                }
            val sample = tracker.trackStep(frameShift(0f, 0f), curr, insetQuad)
            val expectedCorners =
                corners(insetQuad).map { (x, y) ->
                    PlanarHomographyTracker.applyHomography(forward, x, y)!!
                }
            val actualCorners = corners(sample.quad)
            for (i in 0..3) {
                val errorPx =
                    hypot(
                        (actualCorners[i].first - expectedCorners[i].first) * (width - 1),
                        (actualCorners[i].second - expectedCorners[i].second) * (height - 1),
                    )
                assertTrue(
                    errorPx < 2.0f,
                    "corner $i error=${errorPx}px actual=${actualCorners[i]} expected=${expectedCorners[i]}",
                )
            }
            assertTrue(sample.confidence > 0.4f, "confidence=${sample.confidence}")
        }

    @Test
    fun identityQuadBakesZeroOffsets() =
        runBlocking {
            val identity = PlanarQuad(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            val curves =
                tracker.bakeCornerPinCurves(
                    listOf(PlanarTrackSample(0L, identity, PlanarHomographyTracker.identityHomography(), 1f)),
                )
            val all =
                listOf(curves.tlX, curves.tlY, curves.trX, curves.trY, curves.brX, curves.brY, curves.blX, curves.blY)
            assertTrue(all.all { it.keyframes.single().value == 0f }, "curves=$all")
        }

    @Test
    fun eightChannelMonotonicityAndExecCornerPinRoundTrip() =
        runBlocking {
            fun quadAt(step: Int): PlanarQuad {
                val dx = 0.05f * step
                val dy = 0.03f * step
                return PlanarQuad(
                    0.2f + dx,
                    0.2f + dy,
                    0.8f + dx,
                    0.2f + dy,
                    0.8f + dx,
                    0.8f + dy,
                    0.2f + dx,
                    0.8f + dy,
                )
            }
            val samples =
                (0..2).map { step ->
                    PlanarTrackSample(step * 100_000L, quadAt(step), PlanarHomographyTracker.identityHomography(), 1f)
                }
            val curves = tracker.bakeCornerPinCurves(samples, viewportWidth = 1920, viewportHeight = 1080)
            val channels =
                listOf(curves.tlX, curves.tlY, curves.trX, curves.trY, curves.brX, curves.brY, curves.blX, curves.blY)
            for (channel in channels) {
                assertEquals(listOf(0L, 100_000L, 200_000L), channel.keyframes.map { it.timeUs })
                assertTrue(channel.keyframes.zipWithNext().all { (a, b) -> b.timeUs > a.timeUs })
            }
            // Moving right increases every GL x offset; moving down decreases every GL y offset.
            assertTrue(
                curves.tlX.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value > a.value },
            )
            assertTrue(
                curves.trX.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value > a.value },
            )
            assertTrue(
                curves.brX.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value > a.value },
            )
            assertTrue(
                curves.blX.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value > a.value },
            )
            assertTrue(
                curves.tlY.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value < a.value },
            )
            assertTrue(
                curves.trY.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value < a.value },
            )
            assertTrue(
                curves.brY.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value < a.value },
            )
            assertTrue(
                curves.blY.keyframes
                    .zipWithNext()
                    .all { (a, b) -> b.value < a.value },
            )
            // Inverse of the bake formulas reconstructs the top-down quad.
            val aspect = 1080f / 1920f
            val index = 2
            val q = samples[index].quad
            val blX = curves.tlX.keyframes[index].value * aspect
            val blY = 1f - curves.tlY.keyframes[index].value
            val brX = 1f + curves.trX.keyframes[index].value * aspect
            val brY = 1f - curves.trY.keyframes[index].value
            val trX = 1f + curves.brX.keyframes[index].value * aspect
            val trY = -curves.brY.keyframes[index].value
            val tlX = curves.blX.keyframes[index].value * aspect
            val tlY = -curves.blY.keyframes[index].value
            assertEquals(q.blX, blX, 1e-4f)
            assertEquals(q.blY, blY, 1e-4f)
            assertEquals(q.brX, brX, 1e-4f)
            assertEquals(q.brY, brY, 1e-4f)
            assertEquals(q.trX, trX, 1e-4f)
            assertEquals(q.trY, trY, 1e-4f)
            assertEquals(q.tlX, tlX, 1e-4f)
            assertEquals(q.tlY, tlY, 1e-4f)
        }

    @Test
    fun degenerateCollinearQuadFallsBackToTranslation() =
        runBlocking {
            val flat = PlanarQuad(0.25f, 0.5f, 0.75f, 0.5f, 0.75f, 0.5f, 0.25f, 0.5f)
            val sample = tracker.trackStep(frameShift(0f, 0f), frameShift(5f, 7f), flat)
            val dx = 5f / (width - 1)
            val dy = 7f / (height - 1)
            assertEquals(0.25f + dx, sample.quad.tlX, 0.012f, "tlX=${sample.quad.tlX}")
            assertEquals(0.5f + dy, sample.quad.tlY, 0.012f, "tlY=${sample.quad.tlY}")
            assertEquals(0.75f + dx, sample.quad.brX, 0.012f, "brX=${sample.quad.brX}")
            assertTrue(sample.confidence > 0f, "confidence=${sample.confidence}")
            assertTrue(sample.confidence < 0.9f, "confidence=${sample.confidence}")
            assertEquals(1f, sample.homography3x3[0], 0.01f)
            assertEquals(1f, sample.homography3x3[4], 0.01f)
            assertEquals(dx, sample.homography3x3[2], 0.012f)
            assertEquals(dy, sample.homography3x3[5], 0.012f)
        }

    @Test
    fun flippedWindingHomographyIsRejected() =
        runBlocking {
            val flipped = PlanarQuad(0.25f, 0.25f, 0.25f, 0.75f, 0.75f, 0.75f, 0.75f, 0.25f)
            assertTrue(!PlanarHomographyTracker.isConvexPositive(flipped))
            val frame = frameShift(0f, 0f)
            val sample = tracker.trackStep(frame, frame, flipped)
            assertQuadNear(sample.quad, flipped, tolerance = 0.012f)
            assertEquals(1f, sample.homography3x3[0], 0.02f)
            assertEquals(1f, sample.homography3x3[4], 0.02f)
            assertTrue(sample.confidence > 0f, "confidence=${sample.confidence}")
        }

    @Test
    fun multiFrameSequenceConfidenceAndQuadBoundsValidation() {
        runBlocking {
            val start = PlanarQuad(0.30f, 0.30f, 0.70f, 0.30f, 0.70f, 0.70f, 0.30f, 0.70f)
            val frames = listOf(frameShift(0f, 0f), frameShift(5f, 3f), frameShift(10f, 6f))
            val samples = tracker.trackSequence(frames, start, listOf(0L, 33_333L, 66_666L))
            assertEquals(2, samples.size)
            assertTrue(samples.all { it.confidence > 0.4f }, "confidences=${samples.map { it.confidence }}")
            val moved =
                PlanarQuad(
                    start.tlX + 10f / (width - 1),
                    start.tlY + 6f / (height - 1),
                    start.trX + 10f / (width - 1),
                    start.trY + 6f / (height - 1),
                    start.brX + 10f / (width - 1),
                    start.brY + 6f / (height - 1),
                    start.blX + 10f / (width - 1),
                    start.blY + 6f / (height - 1),
                )
            assertQuadNear(samples.last().quad, moved, tolerance = 0.015f)
            val coords =
                floatArrayOf(
                    samples.last().quad.tlX,
                    samples.last().quad.tlY,
                    samples.last().quad.trX,
                    samples.last().quad.trY,
                    samples.last().quad.brX,
                    samples.last().quad.brY,
                    samples.last().quad.blX,
                    samples.last().quad.blY,
                )
            assertTrue(coords.all { it in 0f..1f }, "coords=${coords.toList()}")
            assertFailsWith<IllegalArgumentException> {
                tracker.trackStep(frames[0], frames[1], PlanarQuad(-0.05f, 0.3f, 0.7f, 0.3f, 0.7f, 0.7f, 0.3f, 0.7f))
            }
            assertFailsWith<IllegalArgumentException> {
                tracker.trackStep(frames[0], frames[1], PlanarQuad(0.3f, 0.3f, 0.7f, 0.3f, 0.7f, 1.2f, 0.3f, 0.7f))
            }
        }
    }
}
