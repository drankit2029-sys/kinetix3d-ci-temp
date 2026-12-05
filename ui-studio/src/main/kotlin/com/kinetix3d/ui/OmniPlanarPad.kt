package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color

@Composable
fun OmniPlanarPad(
    x: Float,
    y: Float,
    onDelta: (dx: Float, dy: Float, twoFinger: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawLine(
                Color(0xFF22D3EE).copy(alpha = 0.6f),
                Offset(size.width / 2f, 0f),
                Offset(size.width / 2f, size.height),
            )
            drawLine(
                Color(0xFF22D3EE).copy(alpha = 0.6f),
                Offset(0f, size.height / 2f),
                Offset(
                    size.width,
                    size.height / 2f,
                ),
            )
        }
    }
}
