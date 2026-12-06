/*
 * Kinetix3D Studio — :ui-studio
 * Obsidian export configurator sheet: format / resolution / FPS / rate-control
 * segmented bars, bitrate slider, live file-size estimate, Low-RAM safe mode,
 * thermal banner and Export / Cancel / Open / Share actions.
 *
 * exportStateFlow is collected STRICTLY at the leaf (status pill, thermal
 * banner, action row) so progress ticks never recompose the configurator root.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixDanger
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianBottomSheet
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianElevated
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianPillBadge
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import com.kinetix3d.ui.theme.StudioIcons
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** Assumed AAC audio bitrate for size estimates. */
const val EXPORT_AUDIO_BIT_RATE = 192_000

/**
 * Obsidian export configurator, hostable in [ObsidianBottomSheet] or a side panel.
 *
 * @param exportStateFlow export state; collected only in leaf composables
 * @param onExport invoked with the fully-built [ExportRequest]
 * @param onCancel cancel the running export
 * @param onOpen open a finished export URI
 * @param onShare share a finished export URI
 * @param layoutMode selects the touch-target floor (32.dp compact landscape, else 44.dp)
 */
@Composable
fun ExportStudioSheet(
    exportStateFlow: StateFlow<ExportState>,
    onExport: (ExportRequest) -> Unit,
    onCancel: () -> Unit,
    onOpen: (String) -> Unit = {},
    onShare: (String) -> Unit = {},
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    sheetHosted: Boolean = true,
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
    projectId: String? = null,
    sourcePath: String = "",
    effects: List<String> = emptyList(),
    durationUs: Long = 60_000_000L,
    width: Int = 1920,
    height: Int = 1080,
    fps: Double = 30.0,
    bitRate: Int = 12_000_000,
    isTier3: Boolean = false,
) {
    val touchTarget = Stage3DViewportMath.touchTarget(layoutMode, 0)
    var formatIndex by remember { mutableIntStateOf(0) }
    var resolutionIndex by remember {
        mutableIntStateOf(
            ExportResolutionPresets
                .indexOfFirst { it.width == width && it.height == height }
                .coerceAtLeast(1),
        )
    }
    var fpsIndex by remember {
        mutableIntStateOf(ExportFpsPresets.indexOfFirst { it == fps.roundToInt() }.coerceAtLeast(1))
    }
    var rateControlIndex by remember { mutableIntStateOf(0) }
    var bitRateMbps by remember { mutableFloatStateOf((bitRate / 1_000_000f).coerceIn(2f, 60f)) }
    var lowRamMode by remember { mutableStateOf(isTier3) }

    val format = ExportFormat.entries[formatIndex.coerceIn(0, ExportFormat.entries.lastIndex)]
    val resolution = ExportResolutionPresets[resolutionIndex.coerceIn(0, ExportResolutionPresets.lastIndex)]
    val selectedFps = ExportFpsPresets[fpsIndex.coerceIn(0, ExportFpsPresets.lastIndex)]
    val rateControl = RateControlMode.entries[rateControlIndex.coerceIn(0, RateControlMode.entries.lastIndex)]
    val requestedBitRate = (bitRateMbps * 1_000_000f).roundToInt()
    val ramMb = if (isTier3) 2_048 else 8_192
    val safeCap =
        recommendSafeExportCap(
            ramMb = ramMb,
            requestedWidth = resolution.width,
            requestedHeight = resolution.height,
            requestedFps = selectedFps,
            requestedBitRate = requestedBitRate,
            format = format,
        )
    val effectiveWidth = if (lowRamMode) safeCap.maxWidth else resolution.width
    val effectiveHeight = if (lowRamMode) safeCap.maxHeight else resolution.height
    val effectiveFps = if (lowRamMode) safeCap.maxFps else selectedFps
    val effectiveBitRate = if (lowRamMode) safeCap.maxBitRate else requestedBitRate
    val estimateBytes =
        estimateFileSizeBytes(
            durationUs = durationUs,
            videoBitRate = effectiveBitRate,
            audioBitRate = EXPORT_AUDIO_BIT_RATE,
            format = format,
            width = effectiveWidth,
            height = effectiveHeight,
            fps = effectiveFps.toDouble(),
        )
    val request =
        ExportRequest(
            sourcePath = sourcePath,
            startUs = 0L,
            durationUs = durationUs,
            width = effectiveWidth,
            height = effectiveHeight,
            fps = effectiveFps.toDouble(),
            effects = effects,
            bitRate = effectiveBitRate,
            format = format,
            rateControl = rateControl,
            includeAudio = format.supportsAudio,
            lowRamMode = lowRamMode,
            projectId = projectId,
        )
    val tier3Risk =
        !lowRamMode && isTier3 && (resolution.width > TIER3_MAX_WIDTH || selectedFps > TIER3_MAX_FPS)

    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ObsidianCard {
                SectionHeader("FORMAT")
                ObsidianSegmentedBar(
                    items = ExportFormat.entries.map(::exportFormatLabel),
                    selectedIndex = formatIndex,
                    onSelect = { formatIndex = it },
                    modifier = Modifier.fillMaxWidth(),
                    minTouchTarget = touchTarget,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ObsidianPillBadge(text = format.defaultLabel(), statusColor = KinetixCyan)
                    ObsidianPillBadge(text = "RATE ${rateControl.name}", statusColor = InkMuted)
                }
            }

            ObsidianCard {
                SectionHeader("RESOLUTION · FRAME RATE")
                ObsidianSegmentedBar(
                    items = ExportResolutionPresets.map { it.label },
                    selectedIndex = resolutionIndex,
                    onSelect = { resolutionIndex = it },
                    modifier = Modifier.fillMaxWidth(),
                    minTouchTarget = touchTarget,
                )
                ObsidianSegmentedBar(
                    items = ExportFpsPresets.map { "$it fps" },
                    selectedIndex = fpsIndex,
                    onSelect = { fpsIndex = it },
                    modifier = Modifier.fillMaxWidth(),
                    minTouchTarget = touchTarget,
                )
                ObsidianSegmentedBar(
                    items = RateControlMode.entries.map { it.name },
                    selectedIndex = rateControlIndex,
                    onSelect = { rateControlIndex = it },
                    modifier = Modifier.fillMaxWidth(),
                    minTouchTarget = touchTarget,
                )
            }

            ObsidianCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader("BITRATE")
                    Spacer(Modifier.weight(1f))
                    ObsidianPillBadge(text = "${bitRateMbps.roundToInt()} Mbps")
                }
                if (format.isVideoFormat) {
                    ObsidianValueSlider(
                        value = bitRateMbps,
                        valueRange = 2f..60f,
                        onValueChange = { bitRateMbps = it },
                        minTouchTarget = touchTarget,
                    )
                } else {
                    Text(
                        text = "Fixed quality for ${exportFormatLabel(format)}",
                        color = InkSecondary,
                        fontSize = 11.sp,
                    )
                }
            }

            ObsidianCard {
                ObsidianToggleRow(
                    label = "Low-RAM safe mode",
                    checked = lowRamMode,
                    onCheckedChange = { lowRamMode = it },
                    supporting =
                        if (lowRamMode) {
                            "Capped ${safeCap.maxWidth}×${safeCap.maxHeight} · ${safeCap.maxFps} fps"
                        } else {
                            "Full selected quality"
                        },
                    minTouchTarget = touchTarget,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ObsidianPillBadge(
                        text = "EST ${formatFileSize(estimateBytes)}",
                        statusColor = KinetixCyan,
                    )
                    if (tier3Risk) {
                        ObsidianPillBadge(text = "TIER-3 RISK", statusColor = KinetixAmber)
                    }
                }
                ThermalWarningBanner(exportStateFlow = exportStateFlow)
            }

            ObsidianCard {
                ExportStatusLeaf(exportStateFlow = exportStateFlow)
            }

            ExportActionRow(
                exportStateFlow = exportStateFlow,
                request = request,
                onExport = onExport,
                onCancel = onCancel,
                onOpen = onOpen,
                onShare = onShare,
                minTouchTarget = touchTarget,
            )
        }
    }

    if (sheetHosted) {
        ObsidianBottomSheet(
            show = visible,
            onDismiss = onDismiss,
            title = "Export Studio",
        ) {
            Box(modifier = modifier) { content() }
        }
    } else {
        if (!visible) return
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .background(ObsidianPanel)
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Export Studio", color = InkPrimary, fontWeight = FontWeight.SemiBold)
            content()
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun ExportFormat.defaultLabel(): String =
    when (this) {
        ExportFormat.IMAGE_SEQUENCE_PNG, ExportFormat.IMAGE_SEQUENCE_WEBP -> "SEQUENCE"
        ExportFormat.WAV_STEM -> "AUDIO STEM"
        else -> "VIDEO"
    }

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        color = InkSecondary,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
    )
}

@Composable
private fun ObsidianToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    minTouchTarget: Dp = 44.dp,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = minTouchTarget)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Switch) { onCheckedChange(!checked) }
                .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = InkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            if (supporting != null) {
                Text(text = supporting, color = InkSecondary, fontSize = 10.sp, maxLines = 1)
            }
        }
        ObsidianPillBadge(
            text = if (checked) "ON" else "OFF",
            statusColor = if (checked) KinetixCyan else InkMuted,
        )
    }
}

@Composable
private fun ObsidianActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = false,
    minTouchTarget: Dp = 44.dp,
) {
    val background =
        when {
            !enabled -> ObsidianCard
            accent -> KinetixCyan
            else -> ObsidianElevated
        }
    val foreground =
        when {
            !enabled -> InkMuted
            accent -> KinetixOnCyan
            else -> InkPrimary
        }
    Box(
        modifier =
            modifier
                .defaultMinSize(minHeight = minTouchTarget)
                .clip(RoundedCornerShape(8.dp))
                .background(background)
                .border(1.dp, if (accent && enabled) KinetixCyan else ObsidianHairline, RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Draggable Obsidian slider. Uses one awaitEachGesture so a simple press jumps
 * to the value and a drag tracks it; every change is consumed so the parent
 * bottom sheet never steals the gesture.
 */
@Composable
private fun ObsidianValueSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    minTouchTarget: Dp = 44.dp,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = minTouchTarget)
                .pointerInput(valueRange) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)

                        fun emit(x: Float) {
                            val widthPx = size.width.coerceAtLeast(1).toFloat()
                            val raw = valueRange.start + (x / widthPx).coerceIn(0f, 1f) * span
                            onValueChange(raw.coerceIn(valueRange.start, valueRange.endInclusive))
                        }
                        emit(down.position.x)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (!change.pressed) break
                            emit(change.position.x)
                            change.consume()
                        }
                    }
                },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(ObsidianHairline, RoundedCornerShape(2.dp)),
        )
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(4.dp)
                .background(KinetixCyan, RoundedCornerShape(2.dp)),
        )
        Box(
            Modifier
                .offset {
                    IntOffset(
                        x = (maxWidth.toPx() * fraction - 7.dp.toPx()).roundToInt(),
                        y = 0,
                    )
                }.size(14.dp)
                .background(KinetixCyan, CircleShape),
        )
    }
}

@Composable
private fun ThermalWarningBanner(exportStateFlow: StateFlow<ExportState>) {
    val state by exportStateFlow.collectAsState()
    val running = state as? ExportState.Running ?: return
    if (!running.thermalWarning) return
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(Color(0x33F59E0B), RoundedCornerShape(8.dp))
                .border(1.dp, KinetixAmber, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = StudioIcons.Warning,
            contentDescription = null,
            tint = KinetixAmber,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = "Device is throttling · export may slow down",
            color = KinetixAmber,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExportStatusLeaf(exportStateFlow: StateFlow<ExportState>) {
    val state by exportStateFlow.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val current = state) {
            ExportState.Idle -> {
                ObsidianPillBadge(text = "READY", statusColor = KinetixCyan)
            }

            is ExportState.Running -> {
                val percent = (current.progress.coerceIn(0f, 1f) * 100f).roundToInt()
                val frames =
                    if (current.totalFrames > 0) {
                        "${current.completedFrames}/${current.totalFrames} frames"
                    } else {
                        "frame ${current.completedFrames}"
                    }
                ObsidianPillBadge(
                    text = "$percent% · $frames · ETA ${formatEta(current.etaSeconds)}",
                    statusColor = if (current.thermalWarning) KinetixAmber else KinetixCyan,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(ObsidianHairline, RoundedCornerShape(2.dp)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(current.progress.coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(KinetixCyan, RoundedCornerShape(2.dp)),
                    )
                }
            }

            is ExportState.Success -> {
                ObsidianPillBadge(text = "DONE · ${current.frames} frames", statusColor = KinetixCyan)
            }

            is ExportState.Failure -> {
                ObsidianPillBadge(
                    text = "FAILED · ${current.message.take(40)}",
                    statusColor = KinetixDanger,
                )
            }

            ExportState.Cancelled -> {
                ObsidianPillBadge(text = "CANCELLED", statusColor = InkMuted)
            }
        }
    }
}

@Composable
private fun ExportActionRow(
    exportStateFlow: StateFlow<ExportState>,
    request: ExportRequest,
    onExport: (ExportRequest) -> Unit,
    onCancel: () -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    minTouchTarget: Dp,
) {
    val state by exportStateFlow.collectAsState()
    val running = state is ExportState.Running
    val successUri = (state as? ExportState.Success)?.uri
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ObsidianActionButton(
                label = "Export",
                onClick = { onExport(request) },
                modifier = Modifier.weight(1f),
                enabled = !running,
                accent = true,
                minTouchTarget = minTouchTarget,
            )
            ObsidianActionButton(
                label = "Cancel",
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                enabled = running,
                minTouchTarget = minTouchTarget,
            )
        }
        if (successUri != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ObsidianActionButton(
                    label = "Open",
                    onClick = { onOpen(successUri) },
                    modifier = Modifier.weight(1f),
                    minTouchTarget = minTouchTarget,
                )
                ObsidianActionButton(
                    label = "Share",
                    onClick = { onShare(successUri) },
                    modifier = Modifier.weight(1f),
                    minTouchTarget = minTouchTarget,
                )
            }
        }
    }
}
