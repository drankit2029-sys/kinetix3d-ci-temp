package com.kinetix3d.render

import android.opengl.GLES20
import kotlin.math.max
import kotlin.math.min

data class OnionSkinConfig(
    val enabled: Boolean = false,
    val framesBefore: Int = 3,
    val framesAfter: Int = 3,
    val baseOpacity: Float = 0.35f,
)

data class OnionSkinPlan(
    val enabled: Boolean,
    val analyticalOnly: Boolean,
    val maxRasterSlots: Int,
    val rasterWidth: Int,
    val rasterHeight: Int,
    val rasterBytesTotal: Int,
)

/** Pure-JVM VRAM/bypass policy for onion skinning (no GL/Android calls). */
object OnionSkinPolicy {
    const val MAX_RASTER_WIDTH = 640
    const val MAX_RASTER_HEIGHT = 360
    const val MAX_RASTER_SLOTS = 3
    const val BYTES_PER_PIXEL_RGBA8 = 4

    fun plan(
        config: OnionSkinConfig,
        isExport: Boolean,
        safeVramBudgetMb: Int,
    ): OnionSkinPlan {
        if (!config.enabled || isExport) {
            return OnionSkinPlan(
                enabled = false,
                analyticalOnly = false,
                maxRasterSlots = 0,
                rasterWidth = 0,
                rasterHeight = 0,
                rasterBytesTotal = 0,
            )
        }
        if (safeVramBudgetMb <= 18) {
            return OnionSkinPlan(
                enabled = true,
                analyticalOnly = true,
                maxRasterSlots = 0,
                rasterWidth = 0,
                rasterHeight = 0,
                rasterBytesTotal = 0,
            )
        }
        val slots = min(MAX_RASTER_SLOTS, max(0, config.framesBefore))
        val w = MAX_RASTER_WIDTH
        val h = MAX_RASTER_HEIGHT
        return OnionSkinPlan(
            enabled = true,
            analyticalOnly = false,
            maxRasterSlots = slots,
            rasterWidth = w,
            rasterHeight = h,
            rasterBytesTotal = slots * w * h * BYTES_PER_PIXEL_RGBA8,
        )
    }
}

class OnionSkinPass {
    private val quad = FullscreenQuadEs3()
    var ready: Boolean = false
        private set

    fun ensureCreated(): Boolean {
        if (ready) return true
        ready = quad.create(Phase4Shaders.ONION_SKIN_FRAG)
        return ready
    }

    /**
     * Draws a tinted ghost frame onto the currently bound framebuffer (usually FBO 0).
     * [textureId] is the snapshot texture; [alpha] and [tintRgb] control appearance.
     */
    fun drawGhost(
        textureId: Int,
        alpha: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
    ) {
        if (!ensureCreated() || textureId == 0) return
        GLES20.glUseProgram(quad.programId)
        val uFrame = GLES20.glGetUniformLocation(quad.programId, "uFrame")
        val uAlpha = GLES20.glGetUniformLocation(quad.programId, "uAlpha")
        val uTint = GLES20.glGetUniformLocation(quad.programId, "uTint")
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(uFrame, 0)
        GLES20.glUniform1f(uAlpha, alpha)
        GLES20.glUniform3f(uTint, tintR, tintG, tintB)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        quad.draw()
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /** Releases transient raster caches (called by RenderThread.trimTransientCaches / LOW_MEMORY). */
    fun trimCaches() {
        // No raster slots allocated in this skeleton (analytical-only / no snapshots).
    }

    fun release() {
        trimCaches()
        quad.release()
        ready = false
    }
}
