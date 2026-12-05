package com.kinetix3d.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixTypography
import androidx.compose.material3.Surface
import com.kinetix3d.ui.theme.ObsidianCard as ObsidianCardColor

enum class TrackpadMode { MOVE, PIVOT, ROTATE, SCALE, CAMERA, PEN }

@Composable
fun OmniTrackpadDeck(
    modifier: Modifier = Modifier,
    onTransientOverridesChanged: (Map<Pair<String, String>, Float>) -> Unit = {},
    onTextInputOrModalActiveChange: (Boolean) -> Unit = {},
) {
    val mode = remember { mutableStateOf(TrackpadMode.MOVE) }
    Surface(modifier = modifier, color = ObsidianCardColor) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = "Omni Trackpad", color = InkPrimary, style = KinetixTypography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TrackpadMode.values().forEach { m ->
                    Text(
                        text = m.name,
                        color =
                            if (mode.value ==
                                m
                            ) {
                                KinetixCyan
                            } else {
                                InkMuted
                            },
                        style = KinetixTypography.labelSmall,
                    )
                }
            }
            OmniPlanarPad(x = 0f, y = 0f, onDelta = {
                _,
                _,
                _,
                ->
            }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            VernierDrumRoller(value = 0f, onValueChange = {}, label = "X")
            PrecisionValuePill(
                label = "Value",
                valueText = "0.00",
                onTextInputOrModalActiveChange = onTextInputOrModalActiveChange,
            )
        }
    }
}
