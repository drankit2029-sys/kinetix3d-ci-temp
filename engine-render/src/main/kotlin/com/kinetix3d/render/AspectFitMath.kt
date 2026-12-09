/*
 * Kinetix3D Studio — engine-render
 * TASK-008A §1: pure-Kotlin Fit/Contain aspect math (zero stretching).
 * Zero android.* imports so this file is unit-testable on the JVM.
 */

package com.kinetix3d.render

object AspectFitMath {
    /**
     * Returns Fit/Contain normalized (scaleX, scaleY) in (0f..1f] so a
     * [srcW]x[srcH] source renders unstretched inside a [compW]x[compH] canvas.
     * Returns (1f, 1f) if any dimension <= 0 or non-finite.
     */
    fun computeAspectFitScale(
        srcW: Int,
        srcH: Int,
        compW: Int,
        compH: Int,
    ): Pair<Float, Float> {
        if (srcW <= 0 || srcH <= 0 || compW <= 0 || compH <= 0) return 1f to 1f
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        val compAspect = compW.toFloat() / compH.toFloat()
        if (!srcAspect.isFinite() || !compAspect.isFinite() || srcAspect <= 0f || compAspect <= 0f) {
            return 1f to 1f
        }
        val scaleX = minOf(1f, srcAspect / compAspect)
        val scaleY = minOf(1f, compAspect / srcAspect)
        return scaleX to scaleY
    }

    /**
     * Display-oriented dimensions for a coded [width]x[height] buffer after
     * a [rotationDegrees] display rotation: 90/270 swap width/height, any
     * other rotation (0/180/unknown) keeps them. Pure helper so the swap
     * rule is JVM-testable without a MediaFormat.
     */
    fun rotatedDimensions(
        width: Int,
        height: Int,
        rotationDegrees: Int,
    ): Pair<Int, Int> {
        val normalized = (rotationDegrees % 180 + 180) % 180
        return if (normalized == 90) height to width else width to height
    }
}
