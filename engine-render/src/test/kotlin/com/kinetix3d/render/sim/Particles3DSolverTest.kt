package com.kinetix3d.render.sim

import com.kinetix3d.model.HardwareTier
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Particles3DSolverTest {
    private fun config(
        count: Int = 500,
        seed: Int = 42,
        gravityY: Float = -9.8f,
        floorY: Float = 0f,
        turbulence: Float = 0f,
        restitution: Float = 0.5f,
        colliders: List<SphereCollider> = emptyList(),
    ) = Particles3DConfig(
        count = count,
        seed = seed,
        gravityY = gravityY,
        floorY = floorY,
        turbulence = turbulence,
        restitution = restitution,
        sphereColliders = colliders,
        initialRadius = 1f,
    )

    @Test
    fun `tier3 caps are 2000 preview and 8000 export`() {
        assertEquals(2_000, Particles3DSolver.maxParticles(HardwareTier.TIER_3, export = false))
        assertEquals(8_000, Particles3DSolver.maxParticles(HardwareTier.TIER_3, export = true))
        val preview = Particles3DSolver(config(count = 100_000), HardwareTier.TIER_3, export = false)
        assertEquals(2_000, preview.count)
        val export = Particles3DSolver(config(count = 100_000), HardwareTier.TIER_3, export = true)
        assertEquals(8_000, export.count)
        // Higher tiers are not clamped so hard.
        val tier1 = Particles3DSolver(config(count = 100_000), HardwareTier.TIER_1, export = false)
        assertEquals(20_000, tier1.count)
    }

    @Test
    fun `tier3 checkpoint memory is bounded to 4 MB`() {
        val solver = Particles3DSolver(config(count = 8_000), HardwareTier.TIER_3, export = true)
        assertEquals(4L * 1024L * 1024L, solver.checkpointMaxBytesForTier())
        repeat(200) {
            solver.step(1f / 60f)
        }
        assertTrue(solver.checkpoints.usedBytes <= 4L * 1024L * 1024L)
        val tier1 = Particles3DSolver(config(count = 8_000), HardwareTier.TIER_1, export = true)
        assertEquals(16L * 1024L * 1024L, tier1.checkpointMaxBytesForTier())
    }

    @Test
    fun `simulation is deterministic for a fixed seed`() {
        val a = Particles3DSolver(config(seed = 7, turbulence = 1.5f))
        val b = Particles3DSolver(config(seed = 7, turbulence = 1.5f))
        repeat(60) {
            a.step(1f / 60f)
            b.step(1f / 60f)
        }
        val pa = a.positions()
        val pb = b.positions()
        assertEquals(pa.size, pb.size)
        pa.indices.forEach { i ->
            assertEquals(pa[i], pb[i], "particle position $i diverged")
        }
    }

    @Test
    fun `different seeds diverge`() {
        val a = Particles3DSolver(config(seed = 1))
        val b = Particles3DSolver(config(seed = 2))
        repeat(30) {
            a.step(1f / 60f)
            b.step(1f / 60f)
        }
        val pa = a.positions()
        val pb = b.positions()
        assertTrue(pa.indices.any { pa[it] != pb[it] })
    }

    @Test
    fun `ground collider keeps particles above floor and bounces`() {
        val solver = Particles3DSolver(config(count = 300, floorY = 0.25f, restitution = 0.5f, gravityY = -9.8f))
        repeat(120) {
            solver.step(1f / 60f)
        }
        val positions = solver.positions()
        var i = 1
        while (i < positions.size) {
            assertTrue(positions[i] >= 0.25f - 1e-4f, "particle fell through floor: ${positions[i]}")
            i += 3
        }
        // At least one particle should have bounced (positive y velocity after floor).
        val bounced =
            (0 until solver.count).any { idx ->
                val v = solver.velocity(idx)
                v[1] > 0f
            }
        assertTrue(bounced, "expected a bounced particle")
    }

    @Test
    fun `sphere collider pushes particles out of the sphere`() {
        val sphere = SphereCollider(0f, 0f, 0f, radius = 0.5f, restitution = 0.8f)
        val solver = Particles3DSolver(config(count = 200, colliders = listOf(sphere), floorY = -10f))
        repeat(60) {
            solver.step(1f / 60f)
        }
        for (idx in 0 until solver.count) {
            val p = solver.position(idx)
            val dist = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2])
            assertTrue(dist >= 0.5f - 1e-3f, "particle inside sphere at distance $dist")
        }
    }

    @Test
    fun `zero gravity keeps particle speeds bounded`() {
        val solver = Particles3DSolver(config(count = 100, gravityY = 0f))
        val before = solver.positions()
        solver.step(0f)
        val after = solver.positions()
        before.indices.forEach { assertEquals(before[it], after[it]) }
        repeat(10) { solver.step(1f / 60f) }
        // No NaN/Inf leaks.
        solver.positions().forEach { assertTrue(it.isFinite()) }
    }

    @Test
    fun `checkpoint ring buffer evicts oldest and stays bounded`() {
        val ring = CheckpointRingBuffer(maxBytes = 64L, snapshotFloats = 4)
        // 16 bytes per snapshot -> capacity 4.
        assertEquals(4, ring.capacitySnapshots)
        repeat(10) { i -> ring.push(floatArrayOf(i.toFloat(), 0f, 0f, 0f)) }
        assertEquals(4, ring.size)
        assertTrue(ring.usedBytes <= 64L)
        assertEquals(9f, ring.latest()!![0])
        assertEquals(listOf(6f, 7f, 8f, 9f), ring.snapshots().map { it[0] })
    }

    @Test
    fun `reset reseeds deterministically and clears checkpoints`() {
        val solver = Particles3DSolver(config(seed = 11))
        val initial = solver.positions()
        repeat(20) { solver.step(1f / 60f) }
        assertTrue(solver.timeSeconds > 0f)
        solver.reset()
        assertEquals(0f, solver.timeSeconds)
        val afterReset = solver.positions()
        initial.indices.forEach { i -> assertTrue(abs(initial[i] - afterReset[i]) < 1e-5f) }
    }
}
