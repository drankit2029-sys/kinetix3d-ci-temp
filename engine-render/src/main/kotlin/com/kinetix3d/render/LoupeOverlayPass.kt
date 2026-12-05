package com.kinetix3d.render

data class LoupeSpec(
    val active: Boolean = false,
    val centerNormX: Float = 0.5f,
    val centerNormY: Float = 0.5f,
    val zoom: Float = 3f,
    val radiusPx: Float = 120f,
)

class LoupeOverlayPass {
    private val quad = FullscreenQuadEs3()
    var ready: Boolean = false
        private set

    fun ensureCreated(): Boolean {
        if (ready) return true
        ready = quad.create(Phase4Shaders.LOUPE_FRAG)
        return ready
    }

    fun release() {
        quad.release()
        ready = false
    }
}
