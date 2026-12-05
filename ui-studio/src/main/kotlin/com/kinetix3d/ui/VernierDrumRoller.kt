package com.kinetix3d.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixTypography

@Composable
fun VernierDrumRoller(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    step: Float = 1f,
) {
    Box(modifier = modifier.defaultMinSize(minWidth = 48.dp).padding(8.dp)) {
        Text(
            text = "$label ${"%.2f".format(value)}",
            color = InkPrimary,
            style = KinetixTypography.bodySmall,
        )
    }
}
