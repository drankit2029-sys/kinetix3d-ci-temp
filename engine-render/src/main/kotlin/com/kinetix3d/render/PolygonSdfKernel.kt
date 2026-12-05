package com.kinetix3d.render

/** Phase 4 polygon SDF kernel (GPU CSG path). Minimal compile-safe skeleton. */
class PolygonSdfKernel {
    private val quad = FullscreenQuadEs3()
    var ready: Boolean = false
        private set

    fun ensureCreated(): Boolean {
        if (ready) return true
        ready = quad.create(Phase4Shaders.POLYGON_SDF_FRAG)
        return ready
    }

    fun draw() {
        if (!ensureCreated()) return
        quad.draw()
    }

    fun release() {
        quad.release()
        ready = false
    }
}
