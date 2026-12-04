/*
 * Kinetix3D Studio — :ui-studio
 * Extracted studio panels / controls used by adaptive shells.
 */

package com.kinetix3d.ui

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.render.RenderStats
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
        color = StudioMuted,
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
        text = text,
        color = StudioText,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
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
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioSectionTitle("FX Rack", modifier = Modifier.weight(1f))
            TextButton(onClick = onClearFx, modifier = Modifier.heightIn(min = minTouchTarget)) {
                Text("Hide FX")
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedEffects.isEmpty(),
                onClick = { onSelectEffects(emptyList()) },
                label = { Text("Clean") },
                modifier = Modifier.heightIn(min = minTouchTarget),
            )
            FilterChip(
                selected = selectedEffects == listOf("color"),
                onClick = { onSelectEffects(listOf("color")) },
                label = { Text("Color") },
                modifier = Modifier.heightIn(min = minTouchTarget),
            )
            FilterChip(
                selected = selectedEffects == listOf("composite"),
                onClick = { onSelectEffects(listOf("composite")) },
                label = { Text("Composite") },
                modifier = Modifier.heightIn(min = minTouchTarget),
            )
            kernelEffects.forEach { effect ->
                FilterChip(
                    selected = effect in selectedEffects,
                    onClick = {
                        val base = selectedEffects.filter { it != "color" && it != "composite" }
                        onSelectEffects(if (effect in base) base - effect else base + effect)
                    },
                    label = { Text(effect.replaceFirstChar { it.uppercase() }) },
                    modifier = Modifier.heightIn(min = minTouchTarget),
                )
            }
        }
        if (selectedEffects == listOf("composite")) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                compositeBlendModes.forEachIndexed { index, name ->
                    FilterChip(
                        selected = compositeBlendMode == index,
                        onClick = { onSelectBlendMode(index) },
                        label = { Text(name) },
                        modifier = Modifier.heightIn(min = minTouchTarget),
                    )
                }
            }
        }
    }
}

@Composable
fun MediaPoolPanel(
    assets: List<com.kinetix3d.model.MediaAssetDescriptor>,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
    Column(modifier = modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StudioSectionTitle("Device / Safe Recovery / Modules")
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortraitBottomSheetHost(
    show: Boolean,
    onDismiss: () -> Unit,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, color = StudioText, fontWeight = FontWeight.SemiBold)
            content()
            Spacer(Modifier.height(16.dp))
        }
    }
}
