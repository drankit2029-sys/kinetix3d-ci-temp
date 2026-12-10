package com.kinetix3d.render

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pure-JVM constructibility: neither quad may touch EGL14/GLES* in <init>,
 * and use(...)/draw()/release() on uninitialized instances are safe no-ops.
 * Touching any android.opengl stub on the JVM would throw, so reaching the
 * assertions proves the guards hold.
 */
class FullscreenQuadConstructibilityTest {
    @Test
    fun fullscreenQuadConstructsCleanlyOnJvm() {
        val quad = FullscreenQuad()
        assertEquals(0, quad.programId)
    }

    @Test
    fun fullscreenQuadEs3ConstructsCleanlyOnJvm() {
        val quad = FullscreenQuadEs3()
        assertEquals(0, quad.programId)
    }

    @Test
    fun uninitializedFullscreenQuadUseDrawReleaseAreSafeNoOps() {
        val quad = FullscreenQuad()
        quad.use(tileOffsetX = 0f, tileOffsetY = 0f, tileScaleX = 1f, tileScaleY = 1f)
        quad.draw()
        quad.release()
        assertEquals(0, quad.programId)
    }

    @Test
    fun uninitializedFullscreenQuadEs3DrawAndReleaseAreSafeNoOps() {
        val quad = FullscreenQuadEs3()
        quad.draw()
        quad.release()
        assertEquals(0, quad.programId)
    }
}
