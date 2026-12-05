package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

@Composable
fun OffsetLoupeOverlay(
    anchorXPx: Float,
    anchorYPx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    if (!visible) return
    val density = LocalDensity.current
    val diameterPx = with(density) { 120.dp.toPx() }
    val marginPx = with(density) { 8.dp.toPx() }
    val abovePx = with(density) { 72.dp.toPx() }
    val p =
        OffsetLoupeMath.computeLoupePlacement(
            anchorXPx,
            anchorYPx,
            containerWidthPx,
            containerHeightPx,
            diameterPx,
            marginPx,
            abovePx,
        )
    Box(
        modifier =
            modifier
                .offset {
                    IntOffset(p.leftPx.toInt(), p.topPx.toInt())
                }.size(with(density) { p.diameterPx.toDp() }),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            drawCircle(Color(0xFF22D3EE), style = Stroke(width = 2.dp.toPx()))
        }
    }
}
