package com.kinetix3d.render

/** Phase 4 curve-deform kernel (512x3 RGBA32F LUT / 64x64 mesh placeholder). */
class CurveDeformKernel {
    var ready: Boolean = false
        private set

    fun ensureCreated(): Boolean {
        ready = true
        return true
    }

    fun release() {
        ready = false
    }
}
