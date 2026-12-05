package com.kinetix3d.render

data class OnionSkinConfig(
    val enabled: Boolean = false,
    val pastFrames: Int = 0,
    val futureFrames: Int = 0,
)

class OnionSkinPass {
    private val quad = FullscreenQuadEs3()
    var ready: Boolean = false
        private set

    fun ensureCreated(): Boolean {
        if (ready) return true
        ready = quad.create(Phase4Shaders.ONION_SKIN_FRAG)
        return ready
    }

    /** Releases transient raster caches (called by RenderThread.trimTransientCaches / LOW_MEMORY). */
    fun trimCaches() {
        // No raster slots allocated in this skeleton.
    }

    fun release() {
        quad.release()
        ready = false
    }
}
