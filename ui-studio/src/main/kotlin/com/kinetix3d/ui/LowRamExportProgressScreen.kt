/*
 * Kinetix3D Studio — :ui-studio
 * Minimal Low-RAM export progress overlay.
 *
 * Deliberately animation-free: a deterministic progress bar, tabular ETA and
 * frame counter, and a >= 48.dp Cancel target. exportStateFlow is collected
 * only inside the small readout / cancel leaves.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixDanger
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.KinetixTimecodeStyle
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianElevated
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** Minimum Cancel touch target on the Low-RAM progress screen. */
val LOW_RAM_CANCEL_MIN_TARGET = 48.dp

/**
 * Full-screen Obsidian progress overlay for constrained devices.
 *
 * @param exportStateFlow export state; collected in leaf composables only
 * @param onCancel cancel the running export
 * @param title headline label
 * @param projectLabel optional project/file subtitle
 */
@Composable
fun LowRamExportProgressScreen(
    exportStateFlow: StateFlow<ExportState>,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Exporting",
    projectLabel: String? = null,
    onDone: () -> Unit = {},
    onOpen: (String) -> Unit = {},
    onShare: (String) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val heightDp = LocalConfiguration.current.screenHeightDp
    val outerPadding = if (heightDp < 480) 12.dp else 24.dp
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(ObsidianCanvas)
                .padding(outerPadding),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(ObsidianPanel, RoundedCornerShape(12.dp))
                    .border(1.dp, ObsidianHairline, RoundedCornerShape(12.dp))
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                color = InkPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (projectLabel != null) {
                Text(
                    text = projectLabel,
                    color = InkSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            LowRamProgressReadout(exportStateFlow = exportStateFlow)
            CancelExportButton(exportStateFlow = exportStateFlow, onCancel = onCancel)
            LowRamCompletionLeaf(
                exportStateFlow = exportStateFlow,
                onOpen = onOpen,
                onShare = onShare,
                onRetry = onRetry,
                onDone = onDone,
            )
        }
    }
}

/** Persistent completion card: Success (Open/Share/Done) or Failure (Retry/Done). */
@Composable
private fun LowRamCompletionLeaf(
    exportStateFlow: StateFlow<ExportState>,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onRetry: () -> Unit,
    onDone: () -> Unit,
) {
    val state by exportStateFlow.collectAsState()
    when (val current = state) {
        is ExportState.Success -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Export complete",
                    color = InkPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LowRamActionButton("Open", Modifier.weight(1f)) { onOpen(current.uri) }
                    LowRamActionButton("Share", Modifier.weight(1f)) { onShare(current.uri) }
                    LowRamActionButton("Done", Modifier.weight(1f), accent = true) { onDone() }
                }
            }
        }

        is ExportState.Failure -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = current.message,
                    color = KinetixDanger,
                    fontSize = 12.sp,
                    maxLines = 2,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LowRamActionButton("Retry", Modifier.weight(1f), accent = true) { onRetry() }
                    LowRamActionButton("Done", Modifier.weight(1f)) { onDone() }
                }
            }
        }

        else -> {
            Unit
        }
    }
}

@Composable
private fun LowRamActionButton(
    label: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            modifier
                .defaultMinSize(minHeight = LOW_RAM_CANCEL_MIN_TARGET)
                .clip(RoundedCornerShape(10.dp))
                .background(if (accent) KinetixCyan else ObsidianElevated)
                .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (accent) KinetixOnCyan else InkPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun LowRamProgressReadout(exportStateFlow: StateFlow<ExportState>) {
    val state by exportStateFlow.collectAsState()
    val running = state as? ExportState.Running
    val progress =
        when {
            running != null -> running.progress.coerceIn(0f, 1f)
            state is ExportState.Success -> 1f
            else -> 0f
        }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "ETA", color = InkSecondary, fontSize = 10.sp)
            Text(
                text = formatEta(running?.etaSeconds),
                style = KinetixTimecodeStyle,
                color = InkPrimary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "FRAMES", color = InkSecondary, fontSize = 10.sp)
            Text(
                text = "${running?.completedFrames ?: 0} / ${running?.totalFrames ?: 0}",
                style = KinetixTimecodeStyle,
                color = InkPrimary,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(ObsidianHairline, RoundedCornerShape(3.dp)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(6.dp)
                    .background(KinetixCyan, RoundedCornerShape(3.dp)),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = statusLabel(state),
                color = if (state is ExportState.Failure) KinetixDanger else InkSecondary,
                fontSize = 11.sp,
            )
            if (running != null) {
                Text(
                    text = "${(progress * 100f).roundToInt()}%",
                    style = KinetixTimecodeStyle,
                    color = KinetixCyan,
                )
            }
        }
    }
}

private fun statusLabel(state: ExportState): String =
    when (state) {
        ExportState.Idle -> {
            "Waiting for export…"
        }

        is ExportState.Running -> {
            if (state.thermalWarning) "Thermal throttling · export continues" else "Encoding frames…"
        }

        is ExportState.Success -> {
            "Export complete · ${state.frames} frames"
        }

        is ExportState.Failure -> {
            state.message
        }

        ExportState.Cancelled -> {
            "Export cancelled"
        }
    }

@Composable
private fun CancelExportButton(
    exportStateFlow: StateFlow<ExportState>,
    onCancel: () -> Unit,
) {
    val state by exportStateFlow.collectAsState()
    val enabled = state is ExportState.Running || state is ExportState.Idle
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = LOW_RAM_CANCEL_MIN_TARGET)
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianElevated)
                .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onCancel)
                .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Cancel",
            color = if (enabled) InkPrimary else InkMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
