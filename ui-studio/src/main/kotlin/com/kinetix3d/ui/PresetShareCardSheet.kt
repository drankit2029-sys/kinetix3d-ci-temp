/*
 * Kinetix3D Studio — :ui-studio
 * Phase 7B preset share card & deep-link import sheet.
 *
 * Pure-Kotlin helper (100% JVM-testable without Compose runtime) consuming
 * TASK-007F's PresetShareCardCodec / PresetShareCardPayload /
 * NodeBreakdownFormatter, plus a two-tab Obsidian bottom sheet
 * (Share Card / Import Link). Clipboard uses the API 26+ framework
 * ClipboardManager (never deprecated LocalClipboardManager).
 */

package com.kinetix3d.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.NodeBreakdownFormatter
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.PresetShareCardCodec
import com.kinetix3d.model.PresetShareCardPayload
import com.kinetix3d.model.Vec2
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixDanger
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianBottomSheet
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPillBadge
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap

sealed interface PresetEncodeState {
    data class Ready(
        val shareUrl: String,
        val payloadBytes: Int,
        val breakdownText: String,
        val payload: PresetShareCardPayload,
    ) : PresetEncodeState

    data class Error(
        val message: String,
    ) : PresetEncodeState
}

sealed interface PresetDecodeState {
    data object Idle : PresetDecodeState

    data class Preview(
        val payload: PresetShareCardPayload,
        val summaryLines: List<String>,
    ) : PresetDecodeState

    data class Error(
        val message: String,
    ) : PresetDecodeState
}

object PresetShareCardUiHelper {
    /** Single source of truth: delegates directly to [PresetShareCardCodec.sanitizeHandle]. */
    fun normalizeHandle(raw: String): String = PresetShareCardCodec.sanitizeHandle(raw)

    fun buildShareCard(
        title: String,
        creatorHandle: String,
        graph: NodeGraph,
        remixedFrom: String? = null,
        useAppScheme: Boolean = false,
    ): PresetEncodeState =
        try {
            val normalizedHandle = normalizeHandle(creatorHandle)
            val normalizedRemix =
                remixedFrom?.let { normalizeHandle(it) }?.ifEmpty { null }
            val payload =
                PresetShareCardCodec.fromNodeGraph(
                    title = title,
                    creatorHandle = normalizedHandle,
                    graph = graph,
                    remixedFrom = normalizedRemix,
                )
            val encoded =
                PresetShareCardCodec.encodePayload(payload).getOrElse { failure ->
                    return PresetEncodeState.Error(failure.message ?: "Could not encode preset share card")
                }
            val shareUrl =
                PresetShareCardCodec.encodeUrl(payload, useAppScheme = useAppScheme).getOrElse { failure ->
                    return PresetEncodeState.Error(failure.message ?: "Could not encode preset share card")
                }
            val breakdownText =
                NodeBreakdownFormatter.format(
                    graph = graph,
                    title = title,
                    creatorHandle = normalizedHandle,
                    remixedFrom = normalizedRemix,
                )
            PresetEncodeState.Ready(
                shareUrl = shareUrl,
                payloadBytes = encoded.length,
                breakdownText = breakdownText,
                payload = payload,
            )
        } catch (e: Exception) {
            PresetEncodeState.Error(e.message ?: "Could not encode preset share card")
        }

    fun parseImportInput(rawInput: String): PresetDecodeState {
        if (rawInput.isBlank()) return PresetDecodeState.Idle
        return PresetShareCardCodec.decode(rawInput.trim()).fold(
            onSuccess = { payload -> PresetDecodeState.Preview(payload, summaryLines(payload)) },
            onFailure = { failure ->
                PresetDecodeState.Error(failure.message ?: "Invalid preset link")
            },
        )
    }

    private fun summaryLines(payload: PresetShareCardPayload): List<String> {
        val lines = mutableListOf<String>()
        lines += "Title: ${payload.title}"
        lines += "Creator: ${payload.creatorHandle}"
        payload.remixedFrom?.let { lines += "Remixed from $it" }
        lines += "Nodes: ${payload.nodes.size}"
        if (payload.nodes.isNotEmpty()) {
            val chain =
                payload.nodes.joinToString(" -> ") { entry ->
                    KinetixOperatorCatalog.byId(entry.schemaId)?.displayName ?: entry.schemaId
                }
            lines += "Chain: $chain"
        }
        return lines
    }

    /**
     * Materializes a decoded [PresetShareCardPayload] into a valid acyclic [NodeGraph]
     * chaining `GROUP_INPUT -> CompactNodeEntry[0..n-1] -> GROUP_OUTPUT` via `"clipSource"`
     * [NodeInput.FromNode] sockets and [ParamChannel.constant] parameters.
     */
    fun toNodeGraph(payload: PresetShareCardPayload): NodeGraph {
        val nodes = linkedMapOf<String, GraphNode>()
        nodes[NodeSchemaIds.GROUP_INPUT] =
            GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)

        var prevId = NodeSchemaIds.GROUP_INPUT
        payload.nodes.forEachIndexed { idx, entry ->
            val nodeId = "preset_node_$idx"
            nodes[nodeId] =
                GraphNode(
                    nodeId = nodeId,
                    schemaId = entry.schemaId,
                    inputs = persistentMapOf("clipSource" to NodeInput.FromNode(prevId)),
                    modeId = entry.modeId,
                    params = entry.params.mapValues { ParamChannel.constant(it.value) }.toPersistentMap(),
                    enabled = true,
                    canvasPosition = Vec2(x = (idx + 1) * 0.25f, y = 0f),
                )
            prevId = nodeId
        }

        nodes[NodeSchemaIds.GROUP_OUTPUT] =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(prevId)),
            )
        return NodeGraph(nodes = nodes.toPersistentMap(), outputNodeId = NodeSchemaIds.GROUP_OUTPUT)
    }
}

@Composable
fun PresetShareCardSheet(
    visible: Boolean,
    graph: NodeGraph,
    onDismiss: () -> Unit,
    onImportPayload: (PresetShareCardPayload) -> Unit,
    modifier: Modifier = Modifier,
    onTextInputOrModalActiveChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val activeChangeState = rememberUpdatedState(onTextInputOrModalActiveChange)
    var fieldFocused by remember { mutableStateOf(false) }

    LaunchedEffect(visible, fieldFocused) {
        activeChangeState.value(visible || fieldFocused)
    }
    DisposableEffect(Unit) {
        onDispose { activeChangeState.value(false) }
    }

    fun dismiss() {
        activeChangeState.value(false)
        onDismiss()
    }

    fun copyText(
        label: String,
        text: String,
    ) {
        context
            .getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    var selectedTab by remember(visible) { mutableIntStateOf(0) }
    var title by remember(visible) { mutableStateOf("Untitled preset") }
    var creatorHandle by remember(visible) { mutableStateOf("") }
    var remixedFrom by remember(visible) { mutableStateOf("") }
    var importInput by remember(visible) { mutableStateOf("") }

    val encodeState =
        remember(title, creatorHandle, remixedFrom, graph) {
            PresetShareCardUiHelper.buildShareCard(
                title = title,
                creatorHandle = creatorHandle,
                graph = graph,
                remixedFrom = remixedFrom.ifBlank { null },
            )
        }
    val decodeState = remember(importInput) { PresetShareCardUiHelper.parseImportInput(importInput) }

    ObsidianBottomSheet(
        show = visible,
        onDismiss = ::dismiss,
        title = "Preset share card",
    ) {
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ObsidianSegmentedBar(
                items = listOf("Share Card", "Import Link"),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                modifier = Modifier.fillMaxWidth(),
                minTouchTarget = 44.dp,
            )

            if (selectedTab == 0) {
                PresetSheetTextField(
                    label = "Title",
                    value = title,
                    onValueChange = { title = it },
                    placeholder = "Preset title",
                    onFocusChanged = { fieldFocused = it },
                )
                PresetSheetTextField(
                    label = "Creator handle",
                    value = creatorHandle,
                    onValueChange = { creatorHandle = it },
                    placeholder = "@handle",
                    onFocusChanged = { fieldFocused = it },
                )
                PresetSheetTextField(
                    label = "Remixed from (optional)",
                    value = remixedFrom,
                    onValueChange = { remixedFrom = it },
                    placeholder = "@original creator",
                    onFocusChanged = { fieldFocused = it },
                )

                when (val state = encodeState) {
                    is PresetEncodeState.Ready -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ObsidianPillBadge(
                                text = "${state.payloadBytes} / ${PresetShareCardCodec.MAX_PAYLOAD_BYTES} B",
                                statusColor = KinetixCyan,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "QR-ready payload",
                                color = InkSecondary,
                                fontSize = 11.sp,
                            )
                        }
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianCard, RoundedCornerShape(8.dp))
                                    .border(1.dp, ObsidianHairline, RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = state.shareUrl,
                                    color = InkPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 4,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PresetSheetButton(
                                label = "Copy Link",
                                onClick = { copyText("Kinetix3D Preset", state.shareUrl) },
                                modifier = Modifier.weight(1f),
                                accent = true,
                            )
                            PresetSheetButton(
                                label = "Copy Breakdown",
                                onClick = { copyText("Kinetix3D Preset Breakdown", state.breakdownText) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianCard, RoundedCornerShape(8.dp))
                                    .border(1.dp, ObsidianHairline, RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = state.breakdownText,
                                    color = InkSecondary,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }

                    is PresetEncodeState.Error -> {
                        ObsidianPillBadge(
                            text = "0 / ${PresetShareCardCodec.MAX_PAYLOAD_BYTES} B",
                            statusColor = KinetixAmber,
                        )
                        PresetErrorBanner(message = state.message)
                        Text(
                            text = "Add a title and a creator handle such as @ankit to build a share link.",
                            color = InkMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
            } else {
                PresetSheetTextField(
                    label = "Preset link",
                    value = importInput,
                    onValueChange = { importInput = it },
                    placeholder = "https://kx3d.app/p/v1/... or kinetix3d://p/v1/...",
                    onFocusChanged = { fieldFocused = it },
                    singleLine = false,
                )
                when (val state = decodeState) {
                    PresetDecodeState.Idle -> {
                        Text(
                            text = "Paste a Kinetix3D preset link to preview it before importing.",
                            color = InkMuted,
                            fontSize = 11.sp,
                        )
                    }

                    is PresetDecodeState.Preview -> {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianCard, RoundedCornerShape(8.dp))
                                    .border(1.dp, ObsidianHairline, RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                state.summaryLines.forEach { line ->
                                    Text(
                                        text = line,
                                        color = InkPrimary,
                                        fontSize = 12.sp,
                                        fontWeight =
                                            if (line.startsWith(
                                                    "Title:",
                                                )
                                            ) {
                                                FontWeight.SemiBold
                                            } else {
                                                FontWeight.Normal
                                            },
                                    )
                                }
                            }
                        }
                        PresetSheetButton(
                            label = "Import Preset",
                            onClick = { onImportPayload(state.payload) },
                            modifier = Modifier.fillMaxWidth(),
                            accent = true,
                        )
                    }

                    is PresetDecodeState.Error -> {
                        PresetErrorBanner(message = state.message)
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetSheetTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onFocusChanged: (Boolean) -> Unit,
    singleLine: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, color = InkSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .background(ObsidianCard, RoundedCornerShape(8.dp))
                    .border(1.dp, ObsidianHairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(text = placeholder, color = InkMuted, fontSize = 13.sp, maxLines = if (singleLine) 1 else 3)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = TextStyle(color = InkPrimary, fontSize = 13.sp),
                cursorBrush = SolidColor(KinetixCyan),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = label }
                        .onFocusChanged { focus -> onFocusChanged(focus.isFocused) },
            )
        }
    }
}

@Composable
private fun PresetSheetButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 44.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (accent) KinetixCyan else ObsidianCard,
                contentColor = if (accent) KinetixOnCyan else KinetixCyan,
            ),
    ) {
        Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PresetErrorBanner(message: String) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(ObsidianCard, RoundedCornerShape(8.dp))
                .border(1.dp, KinetixDanger, RoundedCornerShape(8.dp))
                .padding(10.dp),
    ) {
        Text(text = message, color = KinetixDanger, fontSize = 12.sp)
    }
}
