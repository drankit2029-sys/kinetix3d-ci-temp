/*
 * Kinetix3D Studio — :ui-studio
 * Extracted studio panels / controls used by adaptive shells.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.render.RenderStats
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.ObsidianBottomSheet
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import java.util.Locale

@Composable
fun RenderStatsBadge(
    statsProvider: () -> RenderStats,
    modifier: Modifier = Modifier,
) {
    val stats = statsProvider()
    Text(
        text =
            "preview ${stats.fps.toInt()} fps · " +
                "${String.format(Locale.US, "%.1f", stats.frameMillis)} ms · " +
                "${stats.tiles} tiles ${stats.format}",
        color = InkSecondary,
        fontSize = 11.sp,
        modifier = modifier,
    )
}

@Composable
fun StudioSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(Locale.US),
        color = InkSecondary,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = modifier,
    )
}

@Composable
fun FxRackPanel(
    selectedEffects: List<String>,
    minTouchTarget: Dp,
    onSelectEffects: (List<String>) -> Unit,
    onClearFx: () -> Unit,
    modifier: Modifier = Modifier,
    compositeBlendMode: Int = 0,
    onSelectBlendMode: (Int) -> Unit = {},
    kernelEffects: List<String> = KERNEL_EFFECTS,
    compositeBlendModes: List<String> = COMPOSITE_BLEND_MODES,
) {
    ObsidianCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioSectionTitle("FX Rack", modifier = Modifier.weight(1f))
            TextButton(onClick = onClearFx, modifier = Modifier.heightIn(min = minTouchTarget)) {
                Text("Hide FX", color = InkSecondary)
            }
        }
        val modeItems = listOf("Clean", "Color", "Composite")
        val modeIndex =
            when {
                selectedEffects.isEmpty() -> 0
                selectedEffects == listOf("color") -> 1
                selectedEffects == listOf("composite") -> 2
                else -> 0
            }
        ObsidianSegmentedBar(
            items = modeItems,
            selectedIndex = modeIndex,
            onSelect = { idx ->
                when (idx) {
                    0 -> onSelectEffects(emptyList())
                    1 -> onSelectEffects(listOf("color"))
                    2 -> onSelectEffects(listOf("composite"))
                }
            },
            minTouchTarget = minTouchTarget,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            kernelEffects.forEach { effect ->
                val selected = effect in selectedEffects
                val bg =
                    if (selected) {
                        com.kinetix3d.ui.theme.ObsidianElevated
                    } else {
                        androidx.compose.ui.graphics.Color(
                            0xFF121821,
                        )
                    }
                val border =
                    if (selected) {
                        com.kinetix3d.ui.theme.KinetixCyan
                    } else {
                        com.kinetix3d.ui.theme.ObsidianHairline
                    }
                val fg =
                    if (selected) {
                        com.kinetix3d.ui.theme.KinetixCyan
                    } else {
                        InkSecondary
                    }
                androidx.compose.foundation.layout.Box(
                    modifier =
                        Modifier
                            .heightIn(min = minTouchTarget)
                            .then(
                                Modifier
                                    .background(
                                        bg,
                                        androidx.compose.foundation.shape
                                            .RoundedCornerShape(999.dp),
                                    ).border(
                                        1.dp,
                                        border,
                                        androidx.compose.foundation.shape
                                            .RoundedCornerShape(999.dp),
                                    ).clickable {
                                        val base = selectedEffects.filter { it != "color" && it != "composite" }
                                        onSelectEffects(if (effect in base) base - effect else base + effect)
                                    },
                            ).padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(effect.replaceFirstChar { it.uppercase() }, color = fg, fontSize = 12.sp)
                }
            }
        }
        if (selectedEffects == listOf("composite")) {
            ObsidianSegmentedBar(
                items = compositeBlendModes,
                selectedIndex = compositeBlendMode.coerceIn(0, (compositeBlendModes.size - 1).coerceAtLeast(0)),
                onSelect = onSelectBlendMode,
                minTouchTarget = minTouchTarget,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun MediaPoolPanel(
    assets: List<com.kinetix3d.model.MediaAssetDescriptor>,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    ObsidianCard(modifier = modifier) {
        StudioSectionTitle("Media Pool (${assets.size})")
        content()
    }
}

@Composable
fun ExportSettingsPanel(
    minTouchTarget: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    ObsidianCard(modifier = modifier) {
        StudioSectionTitle("Export / Settings")
        content()
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
fun DeviceRecoveryPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    ObsidianCard(modifier = modifier) {
        StudioSectionTitle("Device / Safe Recovery / Modules")
        content()
    }
}

@Composable
fun PortraitBottomSheetHost(
    show: Boolean,
    onDismiss: () -> Unit,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    ObsidianBottomSheet(show = show, onDismiss = onDismiss, title = title, content = content)
}
