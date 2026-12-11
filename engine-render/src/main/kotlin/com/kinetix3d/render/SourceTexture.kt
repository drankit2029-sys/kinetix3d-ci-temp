/*
 * Kinetix3D Studio — engine-render
 * Source texture contract for the Phase 2 DAG executor.
 */

package com.kinetix3d.render

interface SourceTexture {
    val textureId: Int

    /** Display-oriented source width in pixels (post-rotation; 0 if unknown). */
    val sourceWidth: Int get() = 0

    /** Display-oriented source height in pixels (post-rotation; 0 if unknown). */
    val sourceHeight: Int get() = 0

    /** Active HDR tone-mapping mode (0=SDR, 1=HLG, 2=PQ). */
    val hdrMode: Int get() = HdrToneMapPolicy.HDR_MODE_SDR

    /** True for `GL_TEXTURE_EXTERNAL_OES` sources (MediaCodec/SurfaceTexture). */
    val isExternal: Boolean get() = false

    /** Whether a real frame has been latched; non-external sources are always ready. */
    val isFrameReady: Boolean get() = true

    fun initialize(): Boolean

    /** Tells a video source whether the transport is running (no-op for stills). */
    fun setPlaying(playing: Boolean) = Unit

    /** Updates the source to [ptsUs] (no-op for still/procedural sources). */
    fun update(ptsUs: Long) = Unit

    /** Column-major texture matrix for external sources (null = identity). */
    fun textureMatrix(): FloatArray? = null

    fun release()
}
