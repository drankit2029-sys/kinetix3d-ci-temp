package com.kinetix3d.evaluator

import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExpressionRuntimeCacheTest {
    private fun context(
        timeSeconds: Float = 0f,
        baseValue: Float = 0f,
        audioBass: Float = 0f,
        audioMid: Float = 0f,
        audioHigh: Float = 0f,
        audioRms: Float = 0f,
        frameRate: Float = 30f,
    ): DagExpressionContext =
        DagExpressionContext().update(
            timeSeconds = timeSeconds,
            baseValue = baseValue,
            audioBass = audioBass,
            audioMid = audioMid,
            audioHigh = audioHigh,
            audioRms = audioRms,
            frameRate = frameRate,
        )

    @Test
    fun `time value frame and frameRate variables resolve`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context(timeSeconds = 1.5f, baseValue = 7f, frameRate = 30f)
        assertEquals(1.5f, cache.evaluateOrFallback("time", ctx, -1f), 1e-6f)
        assertEquals(14f, cache.evaluateOrFallback("value * 2", ctx, -1f), 1e-6f)
        assertEquals(45f, cache.evaluateOrFallback("frame", ctx, -1f), 1e-6f)
        assertEquals(30f, cache.evaluateOrFallback("frameRate", ctx, -1f), 1e-6f)
        assertEquals(3.1415927f, cache.evaluateOrFallback("PI", ctx, -1f), 1e-5f)
        assertEquals(3.1415927f, cache.evaluateOrFallback("pi", ctx, -1f), 1e-5f)
        assertEquals(2.7182817f, cache.evaluateOrFallback("e", ctx, -1f), 1e-5f)
    }

    @Test
    fun `missing variables resolve to zero`() {
        val cache = ExpressionRuntimeCache()
        assertEquals(5f, cache.evaluateOrFallback("missing + 5", context(), -1f), 1e-6f)
    }

    @Test
    fun `audioBand resolves every band and its aliases`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context(audioBass = 0.8f, audioMid = 0.5f, audioHigh = 0.3f, audioRms = 0.6f)
        assertEquals(0.8f, cache.evaluateOrFallback("audioBand(\"bass\")", ctx, -1f), 1e-6f)
        assertEquals(0.8f, cache.evaluateOrFallback("audioBand(\"kick\")", ctx, -1f), 1e-6f)
        assertEquals(0.8f, cache.evaluateOrFallback("audioBand(\"low\")", ctx, -1f), 1e-6f)
        assertEquals(0.5f, cache.evaluateOrFallback("audioBand(\"mid\")", ctx, -1f), 1e-6f)
        assertEquals(0.5f, cache.evaluateOrFallback("audioBand(\"snare\")", ctx, -1f), 1e-6f)
        assertEquals(0.3f, cache.evaluateOrFallback("audioBand(\"high\")", ctx, -1f), 1e-6f)
        assertEquals(0.3f, cache.evaluateOrFallback("audioBand(\"treble\")", ctx, -1f), 1e-6f)
        assertEquals(0.3f, cache.evaluateOrFallback("audioBand(\"hat\")", ctx, -1f), 1e-6f)
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand(\"rms\")", ctx, -1f), 1e-6f)
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand(\"full\")", ctx, -1f), 1e-6f)
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand(\"all\")", ctx, -1f), 1e-6f)
    }

    @Test
    fun `audioBand is case-insensitive and defaults to rms`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context(audioBass = 0.8f, audioHigh = 0.3f, audioRms = 0.6f)
        assertEquals(0.8f, cache.evaluateOrFallback("audioBand(\"BASS\")", ctx, -1f), 1e-6f)
        assertEquals(0.3f, cache.evaluateOrFallback("audioBand(\"High\")", ctx, -1f), 1e-6f)
        // Zero-argument and empty/unknown bands all read the rms band.
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand()", ctx, -1f), 1e-6f)
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand(\"\")", ctx, -1f), 1e-6f)
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand(\"unknown\")", ctx, -1f), 1e-6f)
        assertEquals(0.6f, cache.evaluateOrFallback("audioBand(3)", ctx, -1f), 1e-6f)
    }

    @Test
    fun `wiggle is deterministic bounded and smooth`() {
        val cache = ExpressionRuntimeCache()
        val first = context(timeSeconds = 2.25f)
        val second = context(timeSeconds = 2.25f)
        val a = cache.evaluateOrFallback("wiggle(4, 25)", first, -1f)
        val b = cache.evaluateOrFallback("wiggle(4, 25)", second, -1f)
        assertEquals(a, b)
        assertTrue(abs(a) <= 25f, "wiggle exceeded its amplitude: $a")

        val seeded = cache.evaluateOrFallback("wiggle(4, 25, 7)", first, -1f)
        assertTrue(abs(seeded) <= 25f)
        assertTrue(seeded != a, "different seeds must decorrelate wiggle")

        for (step in 0..100) {
            val sampled = cache.evaluateOrFallback("wiggle(4, 25)", context(timeSeconds = step * 0.05f), -1f)
            assertTrue(abs(sampled) <= 25f, "wiggle exceeded its amplitude at step $step: $sampled")
        }

        val samples =
            (0..40).map { step ->
                cache.evaluateOrFallback("wiggle(4, 1, 42)", context(timeSeconds = step * 0.01f), -1f)
            }
        for (index in 1 until samples.size) {
            assertTrue(abs(samples[index] - samples[index - 1]) < 0.2f, "wiggle jumped at sample $index")
        }
    }

    @Test
    fun `wiggle degenerate parameters collapse to zero`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context(timeSeconds = 1f)
        assertEquals(0f, cache.evaluateOrFallback("wiggle(0, 10)", ctx, -1f), 0f)
        assertEquals(0f, cache.evaluateOrFallback("wiggle(4, 0)", ctx, -1f), 0f)
        assertEquals(0f, cache.evaluateOrFallback("wiggle()", ctx, -1f), 0f)
        assertEquals(0f, cache.evaluateOrFallback("wiggle(-2, 10)", ctx, -1f), 0f)
    }

    @Test
    fun `intrinsic math functions evaluate through the cache`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context()
        assertEquals(3f, cache.evaluateOrFallback("abs(-3)", ctx, -1f), 1e-6f)
        assertEquals(0f, cache.evaluateOrFallback("sin(0)", ctx, -1f), 1e-6f)
        assertEquals(1f, cache.evaluateOrFallback("cos(0)", ctx, -1f), 1e-6f)
        assertEquals(0.5f, cache.evaluateOrFallback("clamp(1.5, 0, 0.5)", ctx, -1f), 1e-6f)
        assertEquals(5f, cache.evaluateOrFallback("lerp(0, 10, 0.5)", ctx, -1f), 1e-6f)
    }

    @Test
    fun `combined wiggle and audioBand expression stays finite and bounded`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context(timeSeconds = 0.75f, audioBass = 0.5f)
        val result = cache.evaluateOrFallback("wiggle(4, 25) + audioBand(\"kick\") * 50", ctx, -1f)
        assertTrue(result.isFinite())
        assertTrue(abs(result) <= 25f + 25f, "combined expression out of bounds: $result")
    }

    @Test
    fun `LRU cache evicts beyond sixty four entries and stays correct`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context()
        for (index in 0 until ExpressionRuntimeCache.MAX_ENTRIES) {
            assertEquals(index.toFloat(), cache.evaluateOrFallback("$index", ctx, -1f), 1e-6f)
        }
        assertEquals(ExpressionRuntimeCache.MAX_ENTRIES, cache.size())
        // One more distinct entry evicts the least recently used entry.
        assertEquals(64f, cache.evaluateOrFallback("64", ctx, -1f), 1e-6f)
        assertEquals(ExpressionRuntimeCache.MAX_ENTRIES, cache.size())
        // Evicted entries simply recompile and still evaluate correctly.
        assertEquals(0f, cache.evaluateOrFallback("0", ctx, -1f), 1e-6f)
        assertEquals(ExpressionRuntimeCache.MAX_ENTRIES, cache.size())
        for (index in 100 until 200) {
            cache.evaluateOrFallback("$index + 1", ctx, -1f)
        }
        assertEquals(ExpressionRuntimeCache.MAX_ENTRIES, cache.size())
    }

    @Test
    fun `small cache honours its bound and clear empties it`() {
        val cache = ExpressionRuntimeCache(maxEntries = 2)
        val ctx = context()
        cache.evaluateOrFallback("1 + 1", ctx, -1f)
        cache.evaluateOrFallback("2 + 2", ctx, -1f)
        assertEquals(2, cache.size())
        // Touching the eldest entry keeps it resident; the middle entry is evicted.
        cache.evaluateOrFallback("1 + 1", ctx, -1f)
        cache.evaluateOrFallback("3 + 3", ctx, -1f)
        assertEquals(2, cache.size())
        assertEquals(2f, cache.evaluateOrFallback("1 + 1", ctx, -1f), 1e-6f)
        assertEquals(6f, cache.evaluateOrFallback("3 + 3", ctx, -1f), 1e-6f)
        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun `syntax errors fall back and are cached as invalid`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context()
        assertEquals(42f, cache.evaluateOrFallback("1 +", ctx, 42f))
        assertEquals(42f, cache.evaluateOrFallback("(1 + 2", ctx, 42f))
        assertEquals(42f, cache.evaluateOrFallback("1 @ 2", ctx, 42f))
        // Re-evaluating a broken expression hits the cached sentinel, same fallback.
        assertEquals(42f, cache.evaluateOrFallback("1 +", ctx, 42f))
        assertEquals(3, cache.size())
    }

    @Test
    fun `non-finite results fall back`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context()
        // OP_DIV by zero yields IEEE infinity/NaN in the VM; the cache maps both
        // to the caller fallback instead of propagating them into the DAG.
        assertEquals(7f, cache.evaluateOrFallback("1 / 0", ctx, 7f))
        assertEquals(7f, cache.evaluateOrFallback("-1 / 0", ctx, 7f))
        assertEquals(7f, cache.evaluateOrFallback("0 / 0", ctx, 7f))
        assertEquals(7f, cache.evaluateOrFallback("1 / 0 + 1", ctx, 7f))
    }

    @Test
    fun `unknown functions and blank expressions fall back`() {
        val cache = ExpressionRuntimeCache()
        val ctx = context()
        assertEquals(9f, cache.evaluateOrFallback("doesNotExist(1)", ctx, 9f))
        assertEquals(9f, cache.evaluateOrFallback("", ctx, 9f))
        assertEquals(9f, cache.evaluateOrFallback("   ", ctx, 9f))
    }

    @Test
    fun `dag expression context is reusable and guards its fields`() {
        val ctx = DagExpressionContext()
        val same = ctx.update(timeSeconds = 1f, baseValue = 2f, audioBass = 0.25f)
        assertTrue(same === ctx)
        assertEquals(1f, ctx.timeSeconds)
        assertEquals(2f, ctx.baseValue)
        assertEquals(0.25f, ctx.audioBass)

        // Reuse: bands not mentioned keep their previous values.
        ctx.update(timeSeconds = 2f, baseValue = 3f)
        assertEquals(0.25f, ctx.audioBass)

        // Non-finite inputs and out-of-range bands are sanitised.
        ctx.update(
            timeSeconds = Float.NaN,
            baseValue = Float.POSITIVE_INFINITY,
            audioBass = 2f,
            audioMid = -1f,
            audioHigh = Float.NaN,
            audioRms = 0.5f,
            frameRate = 0f,
        )
        assertEquals(0f, ctx.timeSeconds)
        assertEquals(0f, ctx.baseValue)
        assertEquals(1f, ctx.audioBass)
        assertEquals(0f, ctx.audioMid)
        assertEquals(0f, ctx.audioHigh)
        assertEquals(0.5f, ctx.audioRms)
        assertEquals(30f, ctx.frameRate)
    }

    @Test
    fun `shared cache evaluates correctly under concurrency`() {
        val cache = ExpressionRuntimeCache.shared
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures =
                (0 until 4).map { threadIndex ->
                    pool.submit<Float> {
                        val ctx =
                            context(
                                timeSeconds = threadIndex.toFloat(),
                                baseValue = 10f,
                                audioBass = 0.5f,
                            )
                        var last = Float.NaN
                        repeat(25) {
                            last = cache.evaluateOrFallback("value * 2 + time", ctx, -1f)
                            val band = cache.evaluateOrFallback("audioBand(\"bass\")", ctx, -1f)
                            assertEquals(0.5f, band, 1e-6f)
                        }
                        last
                    }
                }
            futures.forEachIndexed { index, future ->
                assertEquals(20f + index, future.get(), 1e-6f)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
