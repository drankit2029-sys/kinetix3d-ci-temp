package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixTypography
import androidx.compose.material3.Surface
import com.kinetix3d.ui.theme.ObsidianCard as ObsidianCardColor

enum class GraphEditorMode { VALUE, VELOCITY }

@Composable
fun DualModeGraphEditor(
    modifier: Modifier = Modifier,
    mode: GraphEditorMode = GraphEditorMode.VALUE,
    onModeChange: (GraphEditorMode) -> Unit = {},
) {
    Surface(modifier = modifier, color = ObsidianCardColor) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "Graph (${mode.name.lowercase()})",
                color = InkPrimary,
                style = KinetixTypography.titleMedium,
            )
            Canvas(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                drawRect(Color(0xFF0F1012))
            }
        }
    }
}
