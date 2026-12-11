package com.kinetix3d.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReferenceCountedFboPoolTest {
    private class FakeFboGlOps : FboGlOps {
        private var nextId = 1000
        val deletedFbs = mutableListOf<Int>()
        val deletedTextures = mutableListOf<Int>()

        override fun createColor(
            width: Int,
            height: Int,
            bytes: Long,
        ): ReferenceCountedFboPool.Handle = ReferenceCountedFboPool.Handle(nextId++, nextId++, width, height, bytes)

        override fun createDepth(
            width: Int,
            height: Int,
            bytes: Long,
        ): ReferenceCountedFboPool.DepthFboHandle =
            ReferenceCountedFboPool.DepthFboHandle(nextId++, nextId++, nextId++, width, height, bytes)

        override fun createWboit(
            width: Int,
            height: Int,
            bytes: Long,
        ): ReferenceCountedFboPool.WboitMrtHandle =
            ReferenceCountedFboPool.WboitMrtHandle(nextId++, nextId++, nextId++, nextId++, width, height, bytes)

        override fun deleteResources(
            fb: Int,
            vararg textures: Int,
        ) {
            deletedFbs += fb
            deletedTextures += textures.toList()
        }

        fun deletionsOf(framebufferId: Int): Int = deletedFbs.count { it == framebufferId }
    }

    @Test
    fun `trim decrements allocated bytes exactly once per pool`() {
        val ops = FakeFboGlOps()
        val pool = ReferenceCountedFboPool(budgetBytes = 10_000_000L, glOps = ops)
        val color = assertNotNull(pool.acquire(16, 16))
        val depth = assertNotNull(pool.acquireDepth(16, 16))
        val wboit = assertNotNull(pool.acquireWboitMrt(16, 16))
        val total = color.bytes + depth.bytes + wboit.bytes
        assertEquals(total, pool.allocatedVramBytes)

        pool.release(color)
        pool.release(depth)
        pool.release(wboit)
        assertEquals(total, pool.allocatedVramBytes)

        pool.trim()
        assertEquals(0L, pool.allocatedVramBytes)
        assertEquals(1, ops.deletionsOf(color.framebufferId))
        assertEquals(1, ops.deletionsOf(depth.framebufferId))
        assertEquals(1, ops.deletionsOf(wboit.framebufferId))
        assertTrue(ops.deletedTextures.contains(color.textureId))
        assertTrue(ops.deletedTextures.contains(depth.colorTextureId))
        assertTrue(ops.deletedTextures.contains(depth.depthTextureId))
        assertTrue(ops.deletedTextures.contains(wboit.accumTextureId))
        assertTrue(ops.deletedTextures.contains(wboit.revealageTextureId))
        assertTrue(ops.deletedTextures.contains(wboit.depthTextureId))
        pool.close()
        assertEquals(0L, pool.allocatedVramBytes)
    }

    @Test
    fun `trim deletes only free handles and close deletes in-use handles`() {
        val ops = FakeFboGlOps()
        val pool = ReferenceCountedFboPool(budgetBytes = 10_000_000L, glOps = ops)
        val colorInUse = assertNotNull(pool.acquire(16, 16))
        val colorFree = assertNotNull(pool.acquire(16, 16))
        pool.release(colorFree)
        val depthInUse = assertNotNull(pool.acquireDepth(16, 16))
        val depthFree = assertNotNull(pool.acquireDepth(16, 16))
        pool.release(depthFree)
        val wboitInUse = assertNotNull(pool.acquireWboitMrt(16, 16))
        val wboitFree = assertNotNull(pool.acquireWboitMrt(16, 16))
        pool.release(wboitFree)

        pool.trim()
        assertEquals(colorInUse.bytes + depthInUse.bytes + wboitInUse.bytes, pool.allocatedVramBytes)
        assertEquals(1, ops.deletionsOf(colorFree.framebufferId))
        assertEquals(1, ops.deletionsOf(depthFree.framebufferId))
        assertEquals(1, ops.deletionsOf(wboitFree.framebufferId))
        assertEquals(0, ops.deletionsOf(colorInUse.framebufferId))
        assertEquals(0, ops.deletionsOf(depthInUse.framebufferId))
        assertEquals(0, ops.deletionsOf(wboitInUse.framebufferId))

        pool.close()
        assertEquals(0L, pool.allocatedVramBytes)
        assertEquals(6, ops.deletedFbs.size)
        assertEquals(1, ops.deletionsOf(colorInUse.framebufferId))
        assertEquals(1, ops.deletionsOf(depthInUse.framebufferId))
        assertEquals(1, ops.deletionsOf(wboitInUse.framebufferId))
        assertEquals(1, ops.deletionsOf(colorFree.framebufferId))
        assertEquals(1, ops.deletionsOf(depthFree.framebufferId))
        assertEquals(1, ops.deletionsOf(wboitFree.framebufferId))
    }

    @Test
    fun `budget enforcement holds after trim`() {
        val ops = FakeFboGlOps()
        val pool = ReferenceCountedFboPool(budgetBytes = 1024L, glOps = ops)
        val first = assertNotNull(pool.acquire(16, 16))
        assertEquals(1024L, first.bytes)
        pool.release(first)
        assertEquals(1024L, pool.allocatedVramBytes)

        // 32x32 needs 4096 bytes: trim frees the 16x16 handle, still over budget.
        assertNull(pool.acquire(32, 32))
        assertEquals(0L, pool.allocatedVramBytes)
        assertEquals(1, ops.deletionsOf(first.framebufferId))

        val second = assertNotNull(pool.acquire(16, 16))
        assertEquals(1024L, pool.allocatedVramBytes)

        // Held in use: trim cannot reclaim it, so the next acquire is denied.
        assertNull(pool.acquire(16, 16))
        assertEquals(1024L, pool.allocatedVramBytes)

        pool.close()
        assertEquals(0L, pool.allocatedVramBytes)
        assertEquals(1, ops.deletionsOf(second.framebufferId))
    }
}
