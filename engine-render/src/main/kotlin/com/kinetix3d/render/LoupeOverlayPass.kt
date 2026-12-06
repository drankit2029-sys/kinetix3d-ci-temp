package com.kinetix3d.render

import android.opengl.GLES20
import kotlin.math.max

data class LoupeSpec(
    val active: Boolean = false,
    val sampleNormX: Float = 0.5f,
    val sampleNormY: Float = 0.5f,
    val displayNormX: Float = 0.5f,
    val displayNormY: Float = 0.35f,
    val radiusNormY: Float = 0.12f,
    val zoom: Float = 3f,
)

data class LoupeLayout(
    val glSampleX: Float,
    val glSampleY: Float,
    val glDisplayX: Float,
    val glDisplayY: Float,
    val radiusPx: Float,
)

/** Pure-Kotlin coordinate math for the loupe (no GL/Android calls). */
object LoupeTransform {
    fun layout(
        spec: LoupeSpec,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
    ): LoupeLayout {
        val h = max(1, viewportHeightPx).toFloat()
        return LoupeLayout(
            glSampleX = spec.sampleNormX,
            glSampleY = 1f - spec.sampleNormY,
            glDisplayX = spec.displayNormX,
            glDisplayY = 1f - spec.displayNormY,
            radiusPx = spec.radiusNormY * h,
        )
    }

    fun isInsideMask(
        fragX: Float,
        fragY: Float,
        displayCenterPxX: Float,
        displayCenterPxY: Float,
        radiusPx: Float,
    ): Boolean {
        val dx = fragX - displayCenterPxX
        val dy = fragY - displayCenterPxY
        return dx * dx + dy * dy <= radiusPx * radiusPx
    }

    fun sampleUv(
        fragX: Float,
        fragY: Float,
        displayCenterPxX: Float,
        displayCenterPxY: Float,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        sampleCenterX: Float,
        sampleCenterY: Float,
        zoom: Float,
    ): Pair<Float, Float> {
        val w = max(1, viewportWidthPx).toFloat()
        val h = max(1, viewportHeightPx).toFloat()
        val z = max(0.001f, zoom)
        val deltaX = fragX - displayCenterPxX
        val deltaY = fragY - displayCenterPxY
        return ((sampleCenterX + deltaX / (w * z)) to (sampleCenterY + deltaY / (h * z)))
    }
}

class LoupeOverlayPass {
    private val quad = FullscreenQuadEs3()
    var ready: Boolean = false
        private set

    fun ensureCreated(): Boolean {
        if (ready) return true
        ready = quad.create(Phase4Shaders.LOUPE_FRAG)
        return ready
    }

    fun render(
        sourceTextureId: Int,
        spec: LoupeSpec,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        isExport: Boolean,
    ) {
        if (isExport || !spec.active) return
        if (!ensureCreated() || sourceTextureId == 0) return
        val layout = LoupeTransform.layout(spec, viewportWidthPx, viewportHeightPx)
        GLES20.glUseProgram(quad.programId)
        val uSource = GLES20.glGetUniformLocation(quad.programId, "uSource")
        val uSampleCenter = GLES20.glGetUniformLocation(quad.programId, "uSampleCenter")
        val uDisplayCenterPx = GLES20.glGetUniformLocation(quad.programId, "uDisplayCenterPx")
        val uViewport = GLES20.glGetUniformLocation(quad.programId, "uViewport")
        val uRadiusPx = GLES20.glGetUniformLocation(quad.programId, "uRadiusPx")
        val uZoom = GLES20.glGetUniformLocation(quad.programId, "uZoom")

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTextureId)
        GLES20.glUniform1i(uSource, 0)
        GLES20.glUniform2f(uSampleCenter, layout.glSampleX, layout.glSampleY)
        GLES20.glUniform2f(
            uDisplayCenterPx,
            layout.glDisplayX * viewportWidthPx.toFloat(),
            layout.glDisplayY * viewportHeightPx.toFloat(),
        )
        GLES20.glUniform2f(uViewport, viewportWidthPx.toFloat(), viewportHeightPx.toFloat())
        GLES20.glUniform1f(uRadiusPx, layout.radiusPx)
        GLES20.glUniform1f(uZoom, spec.zoom)
        quad.draw()
    }

    fun release() {
        quad.release()
        ready = false
    }
}
