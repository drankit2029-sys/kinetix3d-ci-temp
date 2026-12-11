package com.kinetix3d.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CfrResamplerTest {
    @Test
    fun `non zero initial pts offset emits from zero relative`() {
        val r = CfrResampler()
        val d1 = r.evaluate(5_000_000L, 30) as CfrResampler.Decision.Emit
        assertEquals(listOf(0L), d1.ptsUsList)
        val d2 = r.evaluate(5_033_333L, 30) as CfrResampler.Decision.Emit
        assertEquals(listOf(33_333L), d2.ptsUsList)
    }

    @Test
    fun `high fps drops extra source frames`() {
        val r = CfrResampler()
        // 60fps source into 30fps CFR: frame clearly before half-step should drop
        val e0 = r.evaluate(0L, 30) as CfrResampler.Decision.Emit
        assertEquals(listOf(0L), e0.ptsUsList)
        val e1 = r.evaluate(10_000L, 30)
        assertTrue(e1 is CfrResampler.Decision.Drop)
        val e2 = r.evaluate(33_333L, 30) as CfrResampler.Decision.Emit
        assertEquals(listOf(33_333L), e2.ptsUsList)
    }

    @Test
    fun `vfr gap duplicates up to cap then fast forwards`() {
        val r = CfrResampler()
        r.evaluate(0L, 30)
        // big gap: 500ms later
        val d = r.evaluate(500_000L, 30) as CfrResampler.Decision.Emit
        assertTrue(d.ptsUsList.isNotEmpty())
        assertEquals(33_333L, d.ptsUsList.first())
        assertTrue(d.ptsUsList.size <= CfrResampler.MAX_DUPLICATE_FRAMES_PER_GAP)
        // next frame after fast-forward should be monotonic
        val d2 = r.evaluate(533_333L, 30)
        val pts2 =
            when (d2) {
                is CfrResampler.Decision.Emit -> d2.ptsUsList
                is CfrResampler.Decision.Drop -> emptyList()
            }
        if (pts2.isNotEmpty()) {
            assertTrue(pts2.first() >= d.ptsUsList.last())
        }
    }

    @Test
    fun `output is monotonic`() {
        val r = CfrResampler()
        var last = -1L
        val src = listOf(0L, 33_000L, 70_000L, 100_000L, 133_000L, 166_000L)
        for (s in src) {
            when (val d = r.evaluate(s, 30)) {
                is CfrResampler.Decision.Emit -> {
                    for (p in d.ptsUsList) {
                        assertTrue(p >= last)
                        last = p
                    }
                }

                is CfrResampler.Decision.Drop -> {
                    Unit
                }
            }
        }
    }
}
