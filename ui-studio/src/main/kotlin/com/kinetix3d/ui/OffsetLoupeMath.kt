package com.kinetix3d.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** Placement of the circular loupe inside the render-view pixel rect. */
data class LoupePlacement(
    val leftPx: Float,
    val topPx: Float,
    val diameterPx: Float,
    val flippedBelow: Boolean,
)

/** Normalized loupe state emitted to `4C` for the GPU loupe cutout. */
data class LoupeUiState(
    val active: Boolean,
    val sampleNormX: Float,
    val sampleNormY: Float,
    val displayNormX: Float,
    val displayNormY: Float,
    val radiusNormY: Float,
)

/**
 * Pure offset-loupe placement math.
 *
 * Circular diameter **110.dp** (`radiusPx = 55.dp * density`), inner margin
 * **8.dp**. Positioned **72.dp above** the touch point by default; auto-flips
 * **72.dp below** when near the top edge
 * (`touchPx.y - 72.dp - radiusPx < marginPx`). **Strictly clamped** inside the
 * [KinetixRenderView] pixel rect both horizontally and vertically.
 */
object OffsetLoupeMath {
    const val DIAMETER_DP = 110f
    const val RADIUS_DP = 55f
    const val MARGIN_DP = 8f
    const val ABOVE_DP = 72f

    /** `computeLoupePlacement(touchPx, renderViewSizePx, density)`. */
    fun computeLoupePlacement(
        touchPx: Offset,
        renderViewSizePx: Size,
        density: Float,
    ): LoupePlacement {
        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        val diameterPx = DIAMETER_DP * safeDensity
        val radiusPx = RADIUS_DP * safeDensity
        val marginPx = MARGIN_DP * safeDensity
        val abovePx = ABOVE_DP * safeDensity

        val viewWidth = renderViewSizePx.width.coerceAtLeast(0f)
        val viewHeight = renderViewSizePx.height.coerceAtLeast(0f)

        // shrink diameter if the view itself is tiny, but keep >= 2*margin budget
        val effectiveDiameter =
            diameterPx.coerceAtMost((minOf(viewWidth, viewHeight) - marginPx * 2f).coerceAtLeast(0f))

        // flip condition (exactly as specified)
        val flippedBelow = touchPx.y - abovePx - radiusPx < marginPx

        val centerX = touchPx.x
        val centerY = if (flippedBelow) touchPx.y + abovePx else touchPx.y - abovePx

        val leftPx = centerX - effectiveDiameter / 2f
        val topPx = centerY - effectiveDiameter / 2f

        val maxLeft = (viewWidth - effectiveDiameter - marginPx).coerceAtLeast(marginPx)
        val maxTop = (viewHeight - effectiveDiameter - marginPx).coerceAtLeast(marginPx)

        return LoupePlacement(
            leftPx = leftPx.coerceIn(marginPx, maxLeft),
            topPx = topPx.coerceIn(marginPx, maxTop),
            diameterPx = effectiveDiameter,
            flippedBelow = flippedBelow,
        )
    }

    /** Build normalized [LoupeUiState] from touch + placement. */
    fun loupeUiState(
        active: Boolean,
        touchPx: Offset,
        renderViewSizePx: Size,
        placement: LoupePlacement,
    ): LoupeUiState {
        val w = renderViewSizePx.width.coerceAtLeast(1e-3f)
        val h = renderViewSizePx.height.coerceAtLeast(1e-3f)
        val radiusPx = placement.diameterPx / 2f
        return LoupeUiState(
            active = active,
            sampleNormX = (touchPx.x / w).coerceIn(0f, 1f),
            sampleNormY = (touchPx.y / h).coerceIn(0f, 1f),
            displayNormX = ((placement.leftPx + radiusPx) / w).coerceIn(0f, 1f),
            displayNormY = ((placement.topPx + radiusPx) / h).coerceIn(0f, 1f),
            radiusNormY = (radiusPx / h).coerceIn(0f, 1f),
        )
    }
}
