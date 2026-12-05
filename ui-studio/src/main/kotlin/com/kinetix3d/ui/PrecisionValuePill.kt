package com.kinetix3d.ui

import androidx.compose.foundation.layout.Row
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
fun PrecisionValuePill(
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
    onTextInputOrModalActiveChange: (Boolean) -> Unit = {},
) {
    // Placeholder: real implementation would support text edit and report active state.
    Row(modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            text = "$label: $valueText",
            color = InkSecondary,
            style = KinetixTypography.bodySmall,
        )
    }
}
