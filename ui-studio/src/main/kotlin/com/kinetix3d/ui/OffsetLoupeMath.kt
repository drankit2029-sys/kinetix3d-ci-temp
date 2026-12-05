package com.kinetix3d.ui

data class LoupePlacement(
    val leftPx: Float,
    val topPx: Float,
    val diameterPx: Float,
    val flippedBelow: Boolean,
)

object OffsetLoupeMath {
    /**
     * Compute loupe placement clamped inside [containerWidthPx]x[containerHeightPx].
     * Prefers 72dp (in px) above anchor; auto-flips below when not enough room.
     */
    fun computeLoupePlacement(
        anchorXPx: Float,
        anchorYPx: Float,
        containerWidthPx: Float,
        containerHeightPx: Float,
        loupeDiameterPx: Float,
        marginPx: Float,
        aboveOffsetPx: Float,
    ): LoupePlacement {
        val diameter = loupeDiameterPx.coerceAtMost(minOf(containerWidthPx, containerHeightPx) - marginPx * 2f)
        val preferTop = anchorYPx - aboveOffsetPx - diameter
        val flipped = preferTop < marginPx
        val top =
            if (flipped) {
                (anchorYPx + aboveOffsetPx).coerceIn(
                    marginPx,
                    (containerHeightPx - diameter - marginPx).coerceAtLeast(marginPx),
                )
            } else {
                preferTop.coerceIn(marginPx, (containerHeightPx - diameter - marginPx).coerceAtLeast(marginPx))
            }
        val left =
            (anchorXPx - diameter / 2f).coerceIn(
                marginPx,
                (containerWidthPx - diameter - marginPx).coerceAtLeast(marginPx),
            )
        return LoupePlacement(leftPx = left, topPx = top, diameterPx = diameter, flippedBelow = flipped)
    }
}
