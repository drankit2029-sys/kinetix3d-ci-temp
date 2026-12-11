/*
 * Kinetix3D Studio — :ui-studio
 * Extracted Obsidian sheets/panels/dialogs from KinetixStudioApp.kt: side panel,
 * portrait bottom sheet, timeline deck, compact bottom dock, media-pool column,
 * and every modal dialog (shortcuts, markers, media, tags, projects, EQ, settings).
 */

package com.kinetix3d.ui

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kinetix3d.evaluator.KeyframeEvaluator
import com.kinetix3d.media.AudioTrackExtractor
import com.kinetix3d.media.ExtractAudioResult
import com.kinetix3d.media.ProxyDecisionPolicy
import com.kinetix3d.media.ScheduledClip
import com.kinetix3d.model.AudioBusSpec
import com.kinetix3d.model.AudioClipPayload
import com.kinetix3d.model.ClipAudioSpec
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CurveClipboardKind
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.DirtyRenderLock
import com.kinetix3d.model.ExtractedAudioProjectHelper
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeGraphTopologyHelper
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.ProjectEditor
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.StudioClipboardHelper
import com.kinetix3d.model.TextClipPayload
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.model.VideoClipPayload
import com.kinetix3d.model.displayName
import com.kinetix3d.platform.project.ProjectSummary
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.LoupeSpec
import com.kinetix3d.render.RenderStats
import com.kinetix3d.render.demoClipGraph
import com.kinetix3d.render.demoCompositeGraph
import com.kinetix3d.render.demoEffectsGraph
import com.kinetix3d.render.demoKernelGraph
import com.kinetix3d.render.glsl.BuiltinGlslRecipes
import com.kinetix3d.render.glsl.GlslSandboxValidator
import com.kinetix3d.render.glsl.GlslValidationResult
import com.kinetix3d.ui.state.NodeGraphCoordinator
import com.kinetix3d.ui.state.StudioStateHolder
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianDialog
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianIconButton
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianPillBadge
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import com.kinetix3d.ui.theme.StudioIcons
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private fun probeRustAbi(): String =
    try {
        "abi v${com.kinetix3d.media.KinetixAudioNative.abiVersion()}"
    } catch (t: Throwable) {
        "unavailable (${t.javaClass.simpleName})"
    }

internal val studioModules =
    listOf(
        StudioModule(com.kinetix3d.platform.ModuleInfo.NAME, "Version-adaptive OS APIs · first-boot profiler"),
        StudioModule(com.kinetix3d.model.ModuleInfo.NAME, "ProjectState · NodeGraph · SQLite WAL"),
        StudioModule(com.kinetix3d.evaluator.ModuleInfo.NAME, "Bezier/spring solvers · ArcLengthLUT · expressions"),
        StudioModule(
            com.kinetix3d.media.ModuleInfo.NAME,
            "Decoder pool · All-I proxy worker · Rust audio (cpal/AAudio)",
        ),
        StudioModule(com.kinetix3d.render.ModuleInfo.NAME, "GLES 3.2 DAG · DoD FBO pool · tile-bucket render"),
        StudioModule(com.kinetix3d.ai.ModuleInfo.NAME, "Offline NPU AI: SAM 2 · DepthAnything · Whisper"),
        StudioModule(ModuleInfo.NAME, "Adaptive studio UI · timeline · OmniTrackpad"),
    )

// ---------------------------------------------------------------------------
// Small shared UI atoms
// ---------------------------------------------------------------------------

@Composable
internal fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = StudioMuted,
        fontSize = 11.sp,
        modifier = modifier,
    )
}

@Composable
internal fun StatusLine(
    text: String,
    color: Color,
) {
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
}

internal data class StudioModule(
    val name: String,
    val description: String,
)

internal fun HardwareTier.displayName(): String =
    when (this) {
        HardwareTier.TIER_1 -> "TIER 1 · flagship"
        HardwareTier.TIER_2 -> "TIER 2 · mainstream"
        HardwareTier.TIER_3 -> "TIER 3 · low-RAM"
    }

internal fun DeviceCapabilityProfile.capabilityLine(): String =
    buildString {
        append(maxHwDecoders)
        append(" hw decoders · ")
        append(if (supportsRgba16f) "RGBA16F" else "RGBA8 only")
        append(if (supportsAhbZeroCopy) " · AHB zero-copy" else " · FBO-copy fallback")
        append(" · max ")
        append(maxTextureSize)
        append("px")
    }

@Composable
internal fun ModuleRow(module: StudioModule) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(StudioAccent),
        )
        Column {
            Text(
                text = module.name,
                color = StudioText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = module.description,
                color = StudioMuted,
                fontSize = 11.sp,
                lineHeight = 14.sp,
            )
        }
    }
}

@Composable
internal fun EqRow(
    label: String,
    valueDb: Float,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onChange((valueDb - 1f).coerceIn(-12f, 12f)) },
            modifier = Modifier.heightIn(min = 44.dp),
        ) {
            Text("−")
        }
        Text(
            text = if (valueDb > 0f) "+${valueDb.toInt()} dB" else "${valueDb.toInt()} dB",
            modifier = Modifier.width(64.dp),
            textAlign = TextAlign.Center,
        )
        TextButton(
            onClick = { onChange((valueDb + 1f).coerceIn(-12f, 12f)) },
            modifier = Modifier.heightIn(min = 44.dp),
        ) {
            Text("+")
        }
    }
}

@Composable
internal fun ProfileSummary(profile: DeviceCapabilityProfile?) {
    if (profile == null) {
        StatusLine("probing hardware…", StudioMuted)
        return
    }
    StatusLine(
        "${profile.tier.displayName()} · ${profile.safeVramBudgetMb} MB VRAM",
        StudioAccent,
    )
    StatusLine(profile.capabilityLine(), StudioText)
    profile.glRenderer?.let { renderer -> StatusLine("GL: $renderer", StudioMuted) }
    if (profile.approximate) {
        StatusLine("conservative estimate — first-boot probe not finalized", StudioWarning)
    }
}

@Composable
internal fun RecoverySummary(inspection: DirtyRenderLock.Inspection?) {
    if (inspection == null) {
        StatusLine("checking render guard…", StudioMuted)
        return
    }
    when (inspection.state) {
        DirtyRenderLock.State.MISSING -> {
            StatusLine("render guard pristine (no frame written yet)", StudioMuted)
        }

        DirtyRenderLock.State.CLEAN -> {
            StatusLine("render guard clean · last swap completed", StudioAccent)
        }

        DirtyRenderLock.State.CORRUPT -> {
            StatusLine("torn guard record ignored · normal boot", StudioMuted)
        }

        DirtyRenderLock.State.ACTIVE_RECORD -> {
            StatusLine(
                "SAFE RECOVERY ARMED · interrupted frame ${inspection.generation} " +
                    "(node ${inspection.nodeIdHash.toString(16)})",
                StudioWarning,
            )
        }
    }
}

/**
 * Phase 6D export action leaf: collects [exportStateFlow] here so progress ticks
 * never recompose the studio root.
 */
@Composable
internal fun ExportActionLeaf(
    exportStateFlow: StateFlow<ExportState>,
    minTouchTarget: Dp,
    exportLabel: String,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onCancelExport: () -> Unit,
    onOpenExport: (String) -> Unit,
) {
    val state by exportStateFlow.collectAsState()
    val running = state is ExportState.Running
    val progress =
        when (state) {
            is ExportState.Running -> (state as ExportState.Running).progress
            is ExportState.Success -> 1f
            else -> 0f
        }
    val status =
        when (state) {
            ExportState.Idle -> null
            is ExportState.Running -> "exporting…"
            is ExportState.Success -> "exported ${(state as ExportState.Success).frames} frames"
            is ExportState.Failure -> "export failed: ${(state as ExportState.Failure).message}"
            ExportState.Cancelled -> "export cancelled"
        }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onExport,
                enabled = !running,
                modifier = Modifier.heightIn(min = minTouchTarget),
            ) {
                Text(if (running) "Exporting…" else exportLabel)
            }
            TextButton(
                onClick = onImport,
                modifier = Modifier.heightIn(min = minTouchTarget),
            ) { Text("Import") }
            val successUri = (state as? ExportState.Success)?.uri
            if (successUri != null) {
                TextButton(onClick = { onOpenExport(successUri) }) { Text("Open") }
            }
            if (running) {
                TextButton(onClick = onCancelExport) { Text("Cancel") }
            }
        }
        if (status != null) {
            Text(status, color = StudioMuted, fontSize = 11.sp)
        }
        if (running) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Shell slots
// ---------------------------------------------------------------------------

// side-panel tabs (FX | Media | Export | Device | Trackpad | Curve)
internal const val TRACKPAD_TAB = 4
internal const val CURVE_TAB = 5
internal const val MASK_TAB = 6
internal const val AUDIO_TAB = 7

// COMPACT_PORTRAIT lower deck (Timeline | Trackpad | Curve)
internal const val LOWER_DECK_TIMELINE = 0
internal const val LOWER_DECK_TRACKPAD = 1
internal const val LOWER_DECK_CURVE = 2
internal const val LOWER_DECK_MASK = 3

internal data class SidePanelTabSpec(
    val tabIds: List<Int>,
    val tabTitles: List<String>,
)

internal fun resolveSidePanelTabs(showDeckTabs: Boolean): SidePanelTabSpec =
    if (showDeckTabs) {
        SidePanelTabSpec(
            tabIds = listOf(0, 1, 2, 3, TRACKPAD_TAB, CURVE_TAB, MASK_TAB, AUDIO_TAB),
            tabTitles = listOf("FX", "Media", "Export", "Device", "Trackpad", "Curve", "Mask", "Audio"),
        )
    } else {
        SidePanelTabSpec(
            tabIds = listOf(0, 1, 2, 3, AUDIO_TAB),
            tabTitles = listOf("FX", "Media", "Export", "Device", "Audio"),
        )
    }

internal fun resolveEffectiveSidePanelTab(
    requestedTabId: Int,
    showDeckTabs: Boolean,
): Pair<Int, Int> {
    val spec = resolveSidePanelTabs(showDeckTabs)
    val selectedIndex = spec.tabIds.indexOf(requestedTabId).coerceAtLeast(0)
    return selectedIndex to spec.tabIds[selectedIndex]
}

internal fun usesOuterSidePanelScroll(effectiveTab: Int): Boolean = effectiveTab <= 3 || effectiveTab == AUDIO_TAB

internal const val KEY_SEEK_STEP_US = 500_000L

internal val MEDIA_BINS = listOf("default", "b-roll", "music", "titles")

// ---------------------------------------------------------------------------
// TASK-009A §2.2: per-clip FX ownership helpers (shared by every FX authoring surface)
// ---------------------------------------------------------------------------

/** Resolves the real FX target: never an audio clip (an A1 selection falls back to the active video clip). */
internal fun resolveFxTargetClipId(
    state: ProjectState,
    selectedClipId: String?,
    activeClip: ScheduledClip?,
): String? {
    val clips = state.activeComposition().clips
    val selected = selectedClipId?.let(clips::get)
    if (selected != null && selected.payload !is AudioClipPayload) return selected.clipId
    return activeClip
        ?.clipId
        ?.let(clips::get)
        ?.takeIf { it.payload !is AudioClipPayload }
        ?.clipId
}

/** Apply a track transform to the active composition (undo via timeline.applyEdit). */
internal fun audioMixerUpdateTrack(
    state: ProjectState,
    trackId: String,
    transform: (TrackNode) -> TrackNode,
): ProjectState {
    val comp = state.activeComposition()
    val updatedTracks = comp.tracks.map { if (it.trackId == trackId) transform(it) else it }
    val updatedComp = comp.copy(tracks = persistentListOf(*updatedTracks.toTypedArray()))
    return state.copy(compositions = state.compositions.putting(comp.compositionId, updatedComp))
}

/** Apply a clip-audio transform via withAudio (TASK-P0D §1.5 schema rule). */
internal fun audioMixerUpdateClipAudio(
    state: ProjectState,
    clipId: String,
    spec: ClipAudioSpec,
): ProjectState {
    val comp = state.activeComposition()
    val clip = comp.clips[clipId] ?: return state
    val updated = clip.withAudio { spec }
    val updatedComp = comp.copy(clips = comp.clips.putting(clipId, updated))
    return state.copy(compositions = state.compositions.putting(comp.compositionId, updatedComp))
}

/** Apply a master-bus transform. */
internal fun audioMixerUpdateMaster(
    state: ProjectState,
    bus: AudioBusSpec,
): ProjectState {
    val comp = state.activeComposition()
    val updatedComp = comp.copy(masterAudio = bus)
    return state.copy(compositions = state.compositions.putting(comp.compositionId, updatedComp))
}

/** Rebuilds the FX-Rack demo graph exactly as the old inline root `when` did. */
internal fun buildFxRackGraph(
    effects: List<String>,
    compositeBlendMode: Int,
): NodeGraph =
    when {
        effects.isEmpty() -> demoClipGraph()
        effects == listOf("color") -> demoEffectsGraph()
        effects == listOf("composite") -> demoCompositeGraph(compositeBlendMode.toFloat())
        else -> demoKernelGraph(effects)
    }

/** Maps a clip NodeGraph back to FX-Rack chips (and composite blend mode when present). */
internal fun extractFxRackSelection(graph: NodeGraph): Pair<List<String>, Int?> {
    val effectNodes =
        graph.nodes.values.filter {
            it.schemaId != NodeSchemaIds.GROUP_INPUT && it.schemaId != NodeSchemaIds.GROUP_OUTPUT
        }
    if (effectNodes.any { it.schemaId == "kinetix.composite" }) {
        val blendMode =
            effectNodes
                .firstOrNull { it.schemaId == "kinetix.composite" }
                ?.params
                ?.get("blendMode")
                ?.value
        return listOf("composite") to blendMode?.roundToInt()
    }
    if (graph.nodes.containsKey("color") &&
        graph.nodes.containsKey("blur") &&
        graph.nodes.containsKey("glow")
    ) {
        return listOf("color") to null
    }
    val keyBySchema =
        mapOf(
            "kinetix.warp" to "warp",
            "kinetix.glitch" to "glitch",
            "kinetix.vectorify" to "vectorify",
            "kinetix.keyer" to "keyer",
            "kinetix.oscillate" to "oscillate",
            "kinetix.optics" to "optics",
            "kinetix.layer-style" to "style",
            "kinetix.corner-pin" to "corner",
        )
    val matchedKeys = effectNodes.mapNotNull { keyBySchema[it.schemaId] }
    return if (matchedKeys.isNotEmpty() && matchedKeys.size == effectNodes.size) {
        matchedKeys to null
    } else {
        // Custom Node Studio / GLSL / Stage3D graph: no FX-Rack representation.
        emptyList<String>() to null
    }
}

private fun glslParamChannels(
    name: String,
    values: FloatArray,
): Map<String, ParamChannel> {
    fun v(i: Int): Float = values.getOrElse(i) { 0f }
    return when (values.size) {
        1 -> {
            mapOf(name to ParamChannel.constant(v(0)))
        }

        2 -> {
            mapOf(name to ParamChannel.constant(v(0), v(1)))
        }

        3 -> {
            mapOf(name to ParamChannel.constant(v(0), v(1)), "$name.z" to ParamChannel.constant(v(2)))
        }

        else -> {
            mapOf(
                name to ParamChannel.constant(v(0), v(1)),
                "$name.z" to ParamChannel.constant(v(2)),
                "$name.w" to ParamChannel.constant(v(3)),
            )
        }
    }
}

private fun glslParamOverrides(
    nodeId: String,
    name: String,
    values: FloatArray,
): Map<OverrideKey, Float> {
    fun v(i: Int): Float = values.getOrElse(i) { 0f }
    return when (values.size) {
        1 -> {
            mapOf(OverrideKey(nodeId, name) to v(0))
        }

        2 -> {
            mapOf(OverrideKey(nodeId, name) to v(0), OverrideKey(nodeId, "$name.y") to v(1))
        }

        3 -> {
            mapOf(
                OverrideKey(nodeId, name) to v(0),
                OverrideKey(nodeId, "$name.y") to v(1),
                OverrideKey(nodeId, "$name.z") to v(2),
            )
        }

        else -> {
            mapOf(
                OverrideKey(nodeId, name) to v(0),
                OverrideKey(nodeId, "$name.y") to v(1),
                OverrideKey(nodeId, "$name.z") to v(2),
                OverrideKey(nodeId, "$name.w") to v(3),
            )
        }
    }
}

/** Syncs FX-Rack chips + Node Studio graph from a clip's graph (null/empty graph clears both). */
internal fun syncNodeGraphFromClip(
    nodeGraph: NodeGraphCoordinator,
    clipGraph: NodeGraph?,
) {
    val activeGraph = clipGraph?.takeIf { StudioClipboardHelper.countEffects(it) > 0 }
    val (fxIds, blendMode) = activeGraph?.let(::extractFxRackSelection) ?: (emptyList<String>() to null)
    nodeGraph.selectedEffectsState.value = fxIds
    if (blendMode != null) nodeGraph.compositeBlendModeState.intValue = blendMode
    nodeGraph.nodeStudioGraphState.value = activeGraph
}

/**
 * TASK-009A §1.4: one shared real-audio-extraction launcher for the Extract pill
 * and the hardware Key.D shortcut. Must be handed the ROOT app scope so a
 * workspace swap never cancels an in-flight extraction.
 */
@Suppress("LongMethod")
internal fun launchAudioExtraction(
    holder: StudioStateHolder,
    context: Context,
    scope: CoroutineScope,
    clipId: String,
) {
    if (holder.isExtractingAudioState.value) return
    val clipNode =
        holder.timeline.demoState
            .activeComposition()
            .clips[clipId] ?: return
    if (clipNode.payload !is VideoClipPayload) return
    if (ExtractedAudioProjectHelper.hasExtractedAudio(holder.timeline.demoState, clipId)) {
        holder.postStatusBanner("Audio already extracted")
        return
    }
    val sourceUri =
        clipNode.assetId?.let {
            holder.timeline.demoState.mediaPool[it]
                ?.uri
        }
            ?: holder.mediaImport.activeMediaPathState.value
    if (sourceUri.isNullOrBlank()) {
        holder.postStatusBanner("No media file to extract")
        return
    }
    holder.isExtractingAudioState.value = true
    scope.launch {
        try {
            val res =
                AudioTrackExtractor.extractToWav(
                    context = context,
                    sourceUriOrPath = sourceUri,
                    clipId = clipId,
                    sourceInUs = clipNode.sourceInUs,
                    durationUs = (clipNode.sourceOutUs - clipNode.sourceInUs).takeIf { it > 0L } ?: clipNode.durationUs,
                )
            when (res) {
                is ExtractAudioResult.Success -> {
                    val attached =
                        holder.timeline.attachExtractedAudio(
                            clipId,
                            res.outputFile.absolutePath,
                            res.outputFile.length(),
                            res.durationUs,
                        )
                    if (!attached) {
                        // Zero orphan WAVs.
                        res.outputFile.delete()
                        Log.w("KinetixAudio", "extract status=attach_failed clipId=$clipId wav=${res.outputFile.name}")
                        Log.i("KinetixWorkflow", "event=audio_extract status=attach_failed clipId=$clipId")
                        holder.postStatusBanner("Could not attach extracted audio")
                    } else {
                        Log.i(
                            "KinetixAudio",
                            "extract status=success clipId=$clipId wav=${res.outputFile.name} " +
                                "bytes=${res.outputFile.length()} durationUs=${res.durationUs}",
                        )
                        Log.i(
                            "KinetixWorkflow",
                            "event=audio_extract status=success clipId=$clipId wav=${res.outputFile.name} " +
                                "bytes=${res.outputFile.length()} durationUs=${res.durationUs}",
                        )
                        holder.postStatusBanner("Audio extracted")
                    }
                }

                ExtractAudioResult.NoAudioTrack -> {
                    Log.i("KinetixAudio", "extract status=no_audio clipId=$clipId")
                    Log.i("KinetixWorkflow", "event=audio_extract status=no_audio clipId=$clipId")
                    holder.postStatusBanner("No audio track in clip")
                }

                is ExtractAudioResult.Failure -> {
                    Log.w("KinetixAudio", "extract status=error clipId=$clipId reason=${res.reason}")
                    Log.i("KinetixWorkflow", "event=audio_extract status=error clipId=$clipId reason=${res.reason}")
                    holder.postStatusBanner(res.reason)
                }
            }
        } finally {
            holder.isExtractingAudioState.value = false
        }
    }
}

@Composable
internal fun StudioBottomSheetHost(
    holder: StudioStateHolder,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    PortraitBottomSheetHost(
        show = holder.showPortraitSheetState.value,
        onDismiss = { holder.showPortraitSheetState.value = false },
        title = "Inspector / FX / Media / Export / Device / Audio",
        content = content,
    )
}

internal data class Stage3dCameraSnapshot(
    val nodeId: String?,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val fov: Float = 60f,
)

internal fun resolveStage3dCamera(graph: NodeGraph): Stage3dCameraSnapshot {
    val node =
        graph.nodes.values.firstOrNull { it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID }
            ?: return Stage3dCameraSnapshot(null)

    fun param(
        key: String,
        default: Float,
    ): Float = node.params[key]?.value?.takeIf { it.isFinite() } ?: default
    return Stage3dCameraSnapshot(
        nodeId = node.nodeId,
        yaw = param("orbitYaw", 0f),
        pitch = param("orbitPitch", 0f),
        fov = param("fov", 60f).coerceIn(15f, 120f),
    )
}

internal fun clipLocalTimeUsFor(
    holder: StudioStateHolder,
    clipId: String,
): Long {
    val clip =
        holder.timeline.demoState
            .activeComposition()
            .clips[clipId] ?: return 0L
    return (holder.playheadUsState.longValue - clip.timelineInUs).coerceIn(0L, clip.durationUs)
}

internal fun handleOmniTrackpadCommit(
    holder: StudioStateHolder,
    committed: TransientOverrideMap,
    effectiveNodeGraph: NodeGraph,
    activeClipProvider: () -> ScheduledClip?,
) {
    if (committed.isEmpty) return
    val commitClipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
    val clipNode =
        holder.timeline.demoState
            .activeComposition()
            .clips[commitClipId]
    val graph = clipNode?.nodeGraph ?: effectiveNodeGraph
    val stageNode = graph.nodes.values.firstOrNull { it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID }
    val cameraKeys = setOf("orbitYaw", "orbitPitch", "fov")
    val cameraEntries =
        if (stageNode != null) {
            committed.asMap().entries.filter {
                it.key.propertyPath in cameraKeys && it.key.targetId == stageNode.nodeId
            }
        } else {
            emptyList()
        }
    var remaining: Map<OverrideKey, Float> = committed.asMap()
    if (stageNode != null && cameraEntries.isNotEmpty() && commitClipId.isNotEmpty()) {
        var params = stageNode.params
        for (e in cameraEntries) {
            val v = if (e.key.propertyPath == "fov") e.value.coerceIn(15f, 120f) else e.value
            params =
                params.putting(
                    e.key.propertyPath,
                    com.kinetix3d.model.ParamChannel
                        .constant(v),
                )
        }
        val updatedGraph = graph.copy(nodes = graph.nodes.putting(stageNode.nodeId, stageNode.copy(params = params)))
        holder.timeline.updateClipNodeGraph(commitClipId, updatedGraph, "stage3d camera saved")
        if (commitClipId == holder.selectedClipIdState.value) {
            syncNodeGraphFromClip(holder.nodeGraph, updatedGraph)
        }
        val cameraKeySet = cameraEntries.map { it.key }.toSet()
        remaining = remaining.filterKeys { it !in cameraKeySet }
    }
    if (remaining.isNotEmpty() && commitClipId.isNotEmpty()) {
        val clipLocal = clipLocalTimeUsFor(holder, commitClipId)
        holder.timeline.updateClipTransform(commitClipId, TransientOverrideMap.of(remaining), clipLocal)
    }
    holder.nodeGraph.transientMutationManager.clearAll()
    holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
}

@Composable
internal fun OmniTrackpadDeckHost(
    modifier: Modifier,
    holder: StudioStateHolder,
    effectiveNodeGraph: NodeGraph,
    activeClipProvider: () -> ScheduledClip?,
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
) {
    val clipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
    val comp = holder.timeline.demoState.activeComposition()
    val clipNode = comp.clips[clipId]
    val activeTransform = clipNode?.transform ?: TransformBlock()
    val graphForCamera = clipNode?.nodeGraph ?: effectiveNodeGraph
    val camera = resolveStage3dCamera(graphForCamera)
    val polygonNode = graphForCamera.nodes.values.firstOrNull { it.schemaId == "kinetix.polygon" }
    val polygonShape =
        (polygonNode?.inputs?.get("targetPolygonId") as? NodeInput.Literal)?.value?.let { comp.polygons[it] }
            ?: comp.polygons.values.firstOrNull()
    val hasPolygon = polygonShape != null
    OmniTrackpadDeck(
        modifier = modifier,
        targetId = clipId,
        transientMutationManager = holder.nodeGraph.transientMutationManager,
        initialTransform = activeTransform,
        playheadUsProvider = {
            val c =
                holder.timeline.demoState
                    .activeComposition()
                    .clips[clipId]
            if (c !=
                null
            ) {
                (holder.playheadUsState.longValue - c.timelineInUs).coerceIn(0L, c.durationUs)
            } else {
                holder.playheadUsState.longValue
            }
        },
        stage3DNodeId = camera.nodeId,
        cameraOrbitYaw = camera.yaw,
        cameraOrbitPitch = camera.pitch,
        cameraFov = camera.fov,
        uniformScaleLock = holder.uniformScaleLockState.value,
        onToggleUniformScaleLock = { holder.uniformScaleLockState.value = !holder.uniformScaleLockState.value },
        onModeChanged = { holder.activeTrackpadModeState.value = it },
        hasActivePolygon = hasPolygon,
        onPenVertexNudge = { dx, dy, feather, commit ->
            if (clipId.isNotEmpty() && polygonShape != null) {
                val idx = holder.selectedPenVertexIndexState.value ?: 0
                val verts = polygonShape.vertices.toMutableList()
                if (idx in verts.indices) {
                    val v = verts[idx]
                    verts[idx] = v.copy(x = v.x + dx, y = v.y + dy)
                    val updated = polygonShape.copy(vertices = verts, feather = feather.coerceIn(0f, 0.12f))
                    if (commit) {
                        holder.timeline.commitPolygonContour(clipId, updated)
                        holder.renderViewState.value?.setPolygons(emptyMap())
                    } else {
                        holder.renderViewState.value?.setPolygons(mapOf(updated.polygonId to updated))
                    }
                }
            }
        },
        onOpenMask = {
            when (layoutMode) {
                StudioLayoutMode.COMPACT_PORTRAIT -> {
                    holder.lowerDeckTabState.intValue = LOWER_DECK_MASK
                }

                StudioLayoutMode.COMPACT_LANDSCAPE -> {
                    holder.sidePanelTabState.intValue = MASK_TAB
                    holder.showLandscapeFxDrawerState.value = true
                }

                else -> {
                    holder.sidePanelTabState.intValue = MASK_TAB
                }
            }
        },
        onToggleTransformKeyframe = { channel, value, timeUs ->
            if (clipId.isNotEmpty()) {
                holder.timeline.toggleTransformKeyframe(
                    clipId,
                    channel,
                    timeUs,
                    value,
                    clipNode?.durationUs ?: 1_000_000L,
                )
            }
        },
        onSeekPlayhead = { holder.playheadUsState.longValue = it },
        clipDurationUs = clipNode?.durationUs ?: 1_000_000L,
        onFlipH = { if (clipId.isNotEmpty()) holder.timeline.toggleTransformFlip(clipId, true) },
        onFlipV = { if (clipId.isNotEmpty()) holder.timeline.toggleTransformFlip(clipId, false) },
        onCycleEdge = { if (clipId.isNotEmpty()) holder.timeline.cycleTransformEdgeMode(clipId) },
        onCommitOverrides = { committed ->
            handleOmniTrackpadCommit(holder, committed, effectiveNodeGraph, activeClipProvider)
        },
        onTransientOverridesChanged = {
            holder.renderViewState.value?.setTransientOverrides(holder.nodeGraph.transientMutationManager.snapshot())
        },
        onAxisLockChanged = { holder.previewAxisLockState.value = it },
        onTextInputOrModalActiveChange = { holder.precisionPillActiveState.value = it },
    )
}

@Composable
internal fun MaskInspectorHost(
    modifier: Modifier,
    holder: StudioStateHolder,
    effectiveNodeGraph: NodeGraph,
    activeClipProvider: () -> ScheduledClip?,
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
) {
    val clipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
    val comp = holder.timeline.demoState.activeComposition()
    val clipNode = comp.clips[clipId]
    val graph = clipNode?.nodeGraph ?: effectiveNodeGraph
    val polygonNode = graph.nodes.values.firstOrNull { it.schemaId == "kinetix.polygon" }
    val shape =
        (polygonNode?.inputs?.get("targetPolygonId") as? NodeInput.Literal)?.value?.let { comp.polygons[it] }
            ?: comp.polygons.values.firstOrNull()
    val mode = polygonNode?.modeId ?: "mask"
    val invert = (polygonNode?.params?.get("invert")?.value ?: 0f) >= 0.5f

    fun afterMaskCommit() {
        holder.renderViewState.value?.setPolygons(emptyMap())
        val updatedClip =
            holder.timeline.demoState
                .activeComposition()
                .clips[clipId]
        if (updatedClip != null && clipId == holder.selectedClipIdState.value) {
            syncNodeGraphFromClip(holder.nodeGraph, updatedClip.nodeGraph)
        }
    }
    MaskInspectorDeck(
        modifier = modifier,
        clipId = clipId,
        currentShape = shape,
        currentMode = mode,
        currentInvert = invert,
        onPreset = { preset, modeId, feather, inv ->
            if (clipId.isNotEmpty()) {
                holder.timeline.applyClipMaskPreset(clipId, preset, modeId, feather, inv)
                afterMaskCommit()
            }
        },
        onFeatherChange = { feather, commit ->
            val current = shape
            if (current != null) {
                if (commit) {
                    if (clipId.isNotEmpty()) {
                        holder.timeline.applyClipMaskPreset(clipId, current, mode, feather, invert)
                        afterMaskCommit()
                    }
                } else {
                    holder.renderViewState.value?.setPolygons(
                        mapOf(current.polygonId to current.copy(feather = feather.coerceAtLeast(0f))),
                    )
                }
            }
        },
        onOpacityChange = { opacity, commit ->
            val current = shape
            if (current != null && clipId.isNotEmpty()) {
                if (commit) {
                    holder.timeline.applyClipMaskPreset(
                        clipId,
                        current.copy(opacity = opacity.coerceIn(0f, 1f)),
                        mode,
                        current.feather,
                        invert,
                    )
                    afterMaskCommit()
                } else {
                    holder.renderViewState.value?.setPolygons(
                        mapOf(current.polygonId to current.copy(opacity = opacity.coerceIn(0f, 1f))),
                    )
                }
            }
        },
        onInvertToggle = { inv ->
            val current =
                shape ?: com.kinetix3d.model.ParametricPolygons
                    .ellipse("mask-1")
            if (clipId.isNotEmpty()) {
                holder.timeline.applyClipMaskPreset(clipId, current, mode, current.feather, inv)
                afterMaskCommit()
            }
        },
        onModeChange = { newMode ->
            val current =
                shape ?: com.kinetix3d.model.ParametricPolygons
                    .ellipse("mask-1")
            if (clipId.isNotEmpty()) {
                holder.timeline.applyClipMaskPreset(clipId, current, newMode, current.feather, invert)
                afterMaskCommit()
            }
        },
        onClearMask = {
            if (clipId.isNotEmpty()) {
                holder.timeline.clearClipMask(clipId)
                afterMaskCommit()
            }
        },
        onOpenPen = {
            holder.showLandscapeFxDrawerState.value = false
            holder.viewportOverlayModeState.value = ViewportOverlayMode.POLYGON_PEN
        },
    )
}

@Composable
internal fun StudioSidePanel(
    modifier: Modifier,
    showDeckTabs: Boolean,
    holder: StudioStateHolder,
    layoutMode: StudioLayoutMode,
    deviceProfile: DeviceCapabilityProfile?,
    renderGuard: DirtyRenderLock.Inspection?,
    exportStateFlow: StateFlow<ExportState>,
    minTouchTarget: Dp,
    activeClipProvider: () -> ScheduledClip?,
    rangeStartUs: Long,
    rangeEndUs: Long,
    rangeDurationUs: Long,
    originalSourcePathProvider: () -> String?,
    activeSourcePathProvider: () -> String?,
    overlaySourcePathProvider: () -> String?,
    overlayClipProvider: () -> TimelineClipUi?,
    effectiveNodeGraph: NodeGraph = holder.nodeGraph.nodeStudioGraphState.value ?: demoClipGraph(),
    // TASK-008C §4.1: defaulted permission plumbing (100% source-compatible).
    permissionGuideState: State<PermissionGuideState>? = null,
    permissionSnapshotState: State<PermissionSnapshot>? = null,
    onAllowPermission: (PermissionKind) -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onDismissPermissionGuide: (PermissionKind, Boolean) -> Unit = { _, _ -> },
    onRequestPermission: (PermissionKind) -> Unit = {},
) {
    val timeline = holder.timeline
    val nodeGraph = holder.nodeGraph
    val export = holder.export
    val media = holder.mediaImport
    val renderView = holder.renderViewState.value
    val selectedEffects = nodeGraph.selectedEffectsState.value
    val isTier3 = deviceProfile?.tier == HardwareTier.TIER_3
    val stage3dInitial =
        remember(effectiveNodeGraph) { Stage3DAndParticlesGraphBinding.readStage3DState(effectiveNodeGraph) }
    val particles3dInitial =
        remember(effectiveNodeGraph) { Stage3DAndParticlesGraphBinding.readParticles3DState(effectiveNodeGraph) }
    // Bidirectional tabIds mapping: MASK_TAB=6 and AUDIO_TAB=7 never alias TRACKPAD_TAB=4.
    val tabSpec = resolveSidePanelTabs(showDeckTabs)
    val (selectedTabIndex, effectiveTab) =
        resolveEffectiveSidePanelTab(holder.sidePanelTabState.intValue, showDeckTabs)
    // Snapshot providers for export dispatch (installed here, flushed in ExportCoordinator).
    val snapshotContext = LocalContext.current
    SideEffect {
        export.snapshotContextProvider = { snapshotContext }
        export.snapshotProjectProvider = { holder.timeline.demoState }
    }
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 8 deck tabs in a ~280.dp rail overflow a single scrollable row (last tab
        // clipped at the edge); two equal-weight rows of 4 keep every label visible.
        val tabRows =
            if (tabSpec.tabTitles.size > 5) {
                tabSpec.tabTitles.chunked(4)
            } else {
                listOf(tabSpec.tabTitles)
            }
        tabRows.forEachIndexed { rowIndex, rowTitles ->
            val rowStart = rowIndex * 4
            ObsidianSegmentedBar(
                items = rowTitles,
                selectedIndex =
                    if (selectedTabIndex in rowStart until rowStart + rowTitles.size) {
                        selectedTabIndex - rowStart
                    } else {
                        -1
                    },
                onSelect = { idx -> holder.sidePanelTabState.intValue = tabSpec.tabIds[rowStart + idx] },
                minTouchTarget = minTouchTarget.coerceAtLeast(44.dp),
                modifier = Modifier.fillMaxWidth(),
                equalWeight = true,
            )
        }
        if (usesOuterSidePanelScroll(effectiveTab)) {
            // .verticalScroll applied inside ONLY tabs 0..3 (FX, Media, Export, Device)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (effectiveTab) {
                    0 -> {
                        val fxClipId =
                            resolveFxTargetClipId(
                                holder.timeline.demoState,
                                holder.selectedClipIdState.value,
                                activeClipProvider(),
                            )
                        val fxClip =
                            fxClipId?.let {
                                holder.timeline.demoState
                                    .activeComposition()
                                    .clips[it]
                            }
                        val fxTextSource = (fxClip?.payload as? TextClipPayload)?.textSource
                        if (fxTextSource != null && fxClipId != null) {
                            TextInspectorPanel(holder, fxClipId, fxTextSource)
                        }
                        ClipFxStackPanel(
                            holder = holder,
                            effectiveNodeGraph = effectiveNodeGraph,
                            activeClipProvider = activeClipProvider,
                            textInspectorMounted = fxTextSource != null,
                            onAddEffectClick = { holder.showOperatorSearchState.value = true },
                        )
                        // Phase 6D: 3D stage + physics inspectors (host already scrolls).
                        // FIX-004: live preview upserts the node once (no undo entry)
                        // and pushes transient overrides; release commits exactly one
                        // undo + persist entry via updateClipNodeGraph.
                        Stage3DInspectorPanel(
                            initial = stage3dInitial,
                            layoutMode = layoutMode,
                            isTier3 = isTier3,
                            onStateChange = { next ->
                                val working =
                                    if (effectiveNodeGraph.nodes.values.none {
                                            it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID
                                        }
                                    ) {
                                        val upserted =
                                            Stage3DAndParticlesGraphBinding.upsertStage3DNode(
                                                effectiveNodeGraph,
                                                next,
                                                isTier3,
                                            )
                                        nodeGraph.mutateGraph(effectiveNodeGraph) { upserted }
                                        upserted
                                    } else {
                                        effectiveNodeGraph
                                    }
                                val nodeId = Stage3DAndParticlesGraphBinding.findStage3DNodeId(working)
                                nodeGraph.transientMutationManager.setBatch(
                                    Stage3DAndParticlesGraphBinding.buildStage3DOverrides(nodeId, next, isTier3),
                                )
                                holder.renderViewState.value?.setTransientOverrides(
                                    nodeGraph.transientMutationManager.snapshot(),
                                )
                            },
                            onStateCommit = { next ->
                                val updated =
                                    Stage3DAndParticlesGraphBinding.upsertStage3DNode(
                                        effectiveNodeGraph,
                                        next,
                                        isTier3,
                                    )
                                nodeGraph.mutateGraph(effectiveNodeGraph) { updated }
                                resolveFxTargetClipId(
                                    holder.timeline.demoState,
                                    holder.selectedClipIdState.value,
                                    activeClipProvider(),
                                )?.let { clipId ->
                                    holder.timeline.updateClipNodeGraph(clipId, updated, "stage3d saved")
                                }
                                nodeGraph.transientMutationManager.clearAll()
                                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
                            },
                            onImportGlb = { media.launchGlbImport() },
                            onRemoveGlb =
                                if (Stage3DAndParticlesGraphBinding.readStage3DModelUri(effectiveNodeGraph) != null) {
                                    {
                                        val cleared =
                                            Stage3DAndParticlesGraphBinding.upsertStage3DNode(
                                                effectiveNodeGraph,
                                                Stage3DAndParticlesGraphBinding.readStage3DState(effectiveNodeGraph),
                                                isTier3,
                                                clearModelUri = true,
                                            )
                                        nodeGraph.mutateGraph(effectiveNodeGraph) { cleared }
                                        resolveFxTargetClipId(
                                            holder.timeline.demoState,
                                            holder.selectedClipIdState.value,
                                            activeClipProvider(),
                                        )?.let { clipId ->
                                            holder.timeline.updateClipNodeGraph(clipId, cleared, "stage3d glb removed")
                                        }
                                    }
                                } else {
                                    null
                                },
                            glbError =
                                media.importedGlbUriState.value
                                    ?.takeIf { it.startsWith("invalid:") }
                                    ?.removePrefix("invalid:"),
                        )
                        media.importedGlbUriState.value
                            ?.takeIf { !it.startsWith("invalid:") }
                            ?.let { glb ->
                                Text(
                                    "GLB: ${glb.substringAfterLast('/')}",
                                    color = StudioAccent,
                                    fontSize = 11.sp,
                                )
                            }
                        Particles3DPhysicsPanel(
                            initial = particles3dInitial,
                            layoutMode = layoutMode,
                            isTier3 = isTier3,
                            onStateChange = { next ->
                                val working =
                                    if (effectiveNodeGraph.nodes.values.none {
                                            it.schemaId == Stage3DAndSimSchemas.PARTICLES3D_ID
                                        }
                                    ) {
                                        val upserted =
                                            Stage3DAndParticlesGraphBinding.upsertParticles3DNode(
                                                effectiveNodeGraph,
                                                next,
                                                isTier3,
                                            )
                                        nodeGraph.mutateGraph(effectiveNodeGraph) { upserted }
                                        upserted
                                    } else {
                                        effectiveNodeGraph
                                    }
                                val nodeId = Stage3DAndParticlesGraphBinding.findParticles3DNodeId(working)
                                nodeGraph.transientMutationManager.setBatch(
                                    Stage3DAndParticlesGraphBinding.buildParticles3DOverrides(nodeId, next, isTier3),
                                )
                                holder.renderViewState.value?.setTransientOverrides(
                                    nodeGraph.transientMutationManager.snapshot(),
                                )
                            },
                            onStateCommit = { next ->
                                val updated =
                                    Stage3DAndParticlesGraphBinding.upsertParticles3DNode(
                                        effectiveNodeGraph,
                                        next,
                                        isTier3,
                                    )
                                nodeGraph.mutateGraph(effectiveNodeGraph) { updated }
                                resolveFxTargetClipId(
                                    holder.timeline.demoState,
                                    holder.selectedClipIdState.value,
                                    activeClipProvider(),
                                )?.let { clipId ->
                                    holder.timeline.updateClipNodeGraph(clipId, updated, "particles3d saved")
                                }
                                nodeGraph.transientMutationManager.clearAll()
                                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
                            },
                        )
                    }

                    AUDIO_TAB -> {
                        val compNow = holder.timeline.demoState.activeComposition()
                        AudioMixerDeck(
                            tracks = compNow.tracks.toList(),
                            masterAudio = compNow.masterAudio,
                            selectedClip = holder.selectedClipIdState.value?.let { compNow.clips[it] },
                            onTrackMutedChange = { trackId, muted ->
                                holder.timeline.applyEdit(
                                    audioMixerUpdateTrack(
                                        holder.timeline.demoState,
                                        trackId,
                                    ) { it.copy(isMuted = muted) },
                                )
                            },
                            onTrackSoloChange = { trackId, solo ->
                                holder.timeline.applyEdit(
                                    audioMixerUpdateTrack(
                                        holder.timeline.demoState,
                                        trackId,
                                    ) { it.copy(isSolo = solo) },
                                )
                            },
                            onTrackBusChange = { trackId, bus ->
                                holder.timeline.applyEdit(
                                    audioMixerUpdateTrack(
                                        holder.timeline.demoState,
                                        trackId,
                                    ) { it.copy(audioBus = bus) },
                                )
                            },
                            onClipAudioChange = { clipId, spec ->
                                holder.timeline.applyEdit(
                                    audioMixerUpdateClipAudio(holder.timeline.demoState, clipId, spec),
                                )
                            },
                            onMasterChange = { bus ->
                                holder.timeline.applyEdit(
                                    audioMixerUpdateMaster(holder.timeline.demoState, bus),
                                )
                                holder.eqLowDbState.value = bus.eqLowDb
                                holder.eqMidDbState.value = bus.eqMidDb
                                holder.eqHighDbState.value = bus.eqHighDb
                            },
                            vuSnapshot =
                                holder.playback.timelineAudioState.value
                                    ?.vuSnapshot,
                            minTouchTarget = minTouchTarget,
                        )
                    }

                    1 -> {
                        MediaPoolPanel(
                            assets =
                                timeline.demoState.mediaPool.values
                                    .toList(),
                        )
                        TextButton(onClick = { media.launchImport() }) { Text("Import") }
                        TextButton(onClick = { holder.showMediaState.value = true }) { Text("Open Media Pool") }
                        TextButton(
                            onClick = {
                                TextClipFactory.appendTextClip(holder, holder.playheadUsState.longValue)
                            },
                        ) { Text("+ Add Text Clip") }
                    }

                    2 -> {
                        ExportSettingsPanel(minTouchTarget = minTouchTarget)
                        Text(
                            "hardware H.264 · " +
                                "${export.exportWidthState.intValue}×${export.exportHeightState.intValue}" +
                                " · ${export.exportBitRateState.intValue / 1_000_000} Mbps",
                            color = StudioMuted,
                            fontSize = 11.sp,
                        )
                        val startQuickExport: () -> Unit = {
                            val path =
                                ProxyDecisionPolicy.exportSource(
                                    originalSourcePathProvider().orEmpty(),
                                    activeSourcePathProvider(),
                                )
                            val isImage =
                                path.endsWith(".png", true) ||
                                    path.endsWith(".jpg", true) ||
                                    path.endsWith(".jpeg", true)
                            if (path.isNotBlank() && !isImage) {
                                export.dispatchExport(
                                    export.buildExportRequest(
                                        sourcePath = path,
                                        startUs = rangeStartUs,
                                        durationUs = rangeEndUs - rangeStartUs,
                                        width = export.exportWidthState.intValue,
                                        height = export.exportHeightState.intValue,
                                        fps = timeline.demoState.settings.fps,
                                        effects = selectedEffects,
                                        overlayPath =
                                            if (selectedEffects == listOf("composite")) {
                                                overlaySourcePathProvider()
                                            } else {
                                                null
                                            },
                                        overlayPtsOffsetUs =
                                            if (selectedEffects == listOf("composite")) {
                                                overlayClipProvider()?.let { it.sourceInUs - it.startUs } ?: 0L
                                            } else {
                                                0L
                                            },
                                        bitRate = export.exportBitRateState.intValue,
                                    ),
                                )
                            }
                        }
                        ExportActionLeaf(
                            exportStateFlow = exportStateFlow,
                            minTouchTarget = minTouchTarget,
                            exportLabel =
                                "Export ${String.format(
                                    Locale.US,
                                    "%.1fs",
                                    rangeDurationUs / 1_000_000.0,
                                )}",
                            onExport = startQuickExport,
                            onImport = { media.launchImport() },
                            onCancelExport = { export.onCancelExport() },
                            onOpenExport = { uri -> export.onOpenExport(uri) },
                        )
                        TextButton(onClick = { export.showExportSheetState.value = true }) {
                            Text("Open Export Studio", fontSize = 11.sp)
                        }
                    }

                    3 -> {
                        DeviceRecoveryPanel {
                            ProfileSummary(profile = deviceProfile)
                            RecoverySummary(inspection = renderGuard)
                            studioModules.forEach { module ->
                                Text(
                                    "${module.name}: ${module.description}",
                                    color = StudioMuted,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        Text(
                            "rust audio core: ${remember { probeRustAbi() }}",
                            color = StudioAccent,
                            fontSize = 12.sp,
                        )
                        Text(
                            "minSdk 26 · targetSdk 37 · compileSdk 37 · RGBA16F pipeline",
                            color = StudioMuted,
                            fontSize = 11.sp,
                        )
                        // TASK-008C §4.3: compact live status row + hub entry.
                        PermissionCompactStatusRow(
                            snapshot = permissionSnapshotState?.value ?: PermissionSnapshot.allGranted(),
                        )
                        Button(
                            onClick = { holder.showPermissionsHubState.value = true },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp),
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = ObsidianCard,
                                    contentColor = KinetixCyan,
                                ),
                        ) {
                            Text("Manage Permissions & Restrictions", fontSize = 12.sp)
                        }
                    }
                }
                StudioSectionTitle("Tools")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = { timeline.addMarker(holder.playheadUsState.longValue) },
                    ) { Text("Add Marker", fontSize = 11.sp) }
                    TextButton(
                        onClick = { holder.showMarkersState.value = true },
                    ) { Text("Markers", fontSize = 11.sp) }
                    TextButton(
                        onClick = { holder.showShortcutsState.value = true },
                    ) { Text("Keys", fontSize = 11.sp) }
                    TextButton(
                        onClick = { holder.showEqState.value = true },
                    ) { Text("EQ", fontSize = 11.sp) }
                    TextButton(
                        onClick = {
                            timeline.addOverlay(
                                holder.playheadUsState.longValue,
                                media.activeMediaPathState.value,
                            )
                        },
                    ) { Text("Add Overlay", fontSize = 11.sp) }
                    TextButton(
                        onClick = { holder.inPointUsState.longValue = holder.playheadUsState.longValue },
                    ) { Text("Set In", fontSize = 11.sp) }
                    TextButton(
                        onClick = { holder.outPointUsState.longValue = holder.playheadUsState.longValue },
                    ) { Text("Set Out", fontSize = 11.sp) }
                    TextButton(
                        onClick = { timeline.splitAll(holder.playheadUsState.longValue) },
                    ) { Text("Split All", fontSize = 11.sp) }
                    TextButton(
                        onClick = { timeline.undo() },
                        enabled = timeline.canUndo,
                    ) { Text("Undo", fontSize = 11.sp) }
                    TextButton(
                        onClick = { timeline.redo() },
                        enabled = timeline.canRedo,
                    ) { Text("Redo", fontSize = 11.sp) }
                }
            }
        } else {
            // Trackpad / Curve: non-scrollable, weight(1f); never inside a modal bottom sheet
            when (effectiveTab) {
                TRACKPAD_TAB -> {
                    val clipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
                    val activeTransform =
                        holder.timeline.demoState
                            .activeComposition()
                            .clips[clipId]
                            ?.transform ?: TransformBlock()
                    OmniTrackpadDeckHost(
                        modifier = Modifier.weight(1f),
                        holder = holder,
                        effectiveNodeGraph = effectiveNodeGraph,
                        activeClipProvider = activeClipProvider,
                        layoutMode = layoutMode,
                    )
                }

                CURVE_TAB -> {
                    StudioCurveEditorHost(
                        modifier = Modifier.weight(1f),
                        holder = holder,
                        effectiveNodeGraph = effectiveNodeGraph,
                        activeClipProvider = activeClipProvider,
                    )
                }

                MASK_TAB -> {
                    MaskInspectorHost(
                        modifier = Modifier.weight(1f),
                        holder = holder,
                        effectiveNodeGraph = effectiveNodeGraph,
                        activeClipProvider = activeClipProvider,
                        layoutMode = layoutMode,
                    )
                }

                else -> {}
            }
        }
    }
}

/**
 * Shared curve-editor host for both curve call sites (tablet side panel and
 * phone lower deck). VALUE mode drives live redraws through a transient
 * override and commits the real ParamChannel curve once on release; VELOCITY
 * mode holds drags in a local draft and commits the clip speed curve once.
 */
@Composable
internal fun StudioCurveEditorHost(
    modifier: Modifier,
    holder: StudioStateHolder,
    effectiveNodeGraph: NodeGraph,
    activeClipProvider: () -> ScheduledClip?,
) {
    val mode = holder.graphEditorModeState.value
    val selectedParam = holder.selectedCurveParamState.value
    val paramOptions =
        remember(effectiveNodeGraph, holder.selectedClipIdState.value ?: activeClipProvider()?.clipId) {
            val cid = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
            (if (cid.isNotEmpty()) CurveGraphBinding.listTransformTargets(cid) else emptyList()) +
                CurveGraphBinding.listEditableParams(effectiveNodeGraph)
        }
    val clipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
    val clip =
        holder.timeline.demoState
            .activeComposition()
            .clips[clipId]
    val clipDurationUs = clip?.durationUs ?: 1_000_000L
    // TASK-009A §2.2: a stale parameter (e.g. after Copy/Paste FX replaced the graph)
    // must render the honest empty state instead of a flat dummy curve.
    val validSelectedParam =
        selectedParam?.takeIf { param ->
            when (param.kind) {
                CurveTargetKind.TRANSFORM_CHANNEL -> {
                    clip != null && param.nodeId == clip.clipId &&
                        holder.timeline.demoState
                            .activeComposition()
                            .clips
                            .containsKey(param.nodeId)
                }

                CurveTargetKind.NODE_PARAM -> {
                    effectiveNodeGraph.nodes.containsKey(param.nodeId)
                }
            }
        }
    LaunchedEffect(effectiveNodeGraph, clip?.clipId, selectedParam) {
        if (selectedParam != null && validSelectedParam == null) {
            holder.selectedCurveParamState.value = null
        }
    }
    var selectedSegmentIndex by remember(validSelectedParam, clip?.clipId, mode) { mutableIntStateOf(0) }
    var selectedKeyIndex by remember(validSelectedParam, clip?.clipId, mode) { mutableIntStateOf(0) }
    val currentKind =
        if (mode == GraphEditorMode.VALUE) CurveClipboardKind.VALUE else CurveClipboardKind.VELOCITY

    // Live-drag drafts: VALUE mirrors the transient override preview, VELOCITY
    // holds edits locally so applyEdit never fires per Move frame.
    var draftValueCurve by remember(validSelectedParam, clip?.clipId) { mutableStateOf<KeyframeCurve<Float>?>(null) }
    var draftSpeedCurve by remember(clip?.clipId, clip?.timeRemap) {
        mutableStateOf<KeyframeCurve<Float>?>(null)
    }
    // Live easing preview (spring XY drags): shapes the displayed curve only;
    // the graph/speed commit fires once on release via onEasingCommit below.
    var draftEasing by remember(validSelectedParam, clip?.clipId) {
        mutableStateOf<com.kinetix3d.model.Easing?>(null)
    }

    val resolvedValueCurve =
        when (validSelectedParam?.kind) {
            CurveTargetKind.TRANSFORM_CHANNEL -> {
                CurveGraphBinding.resolveTransformCurve(
                    transform = clip?.transform ?: TransformBlock(),
                    channelKey = validSelectedParam.paramKey,
                    clipDurationUs = clipDurationUs,
                )
            }

            CurveTargetKind.NODE_PARAM -> {
                CurveGraphBinding.resolveValueCurve(effectiveNodeGraph, validSelectedParam, clipDurationUs)
            }

            null -> {
                KeyframeCurve(
                    listOf(
                        Keyframe(0L, 0f, com.kinetix3d.model.Easing.Linear),
                        Keyframe(clipDurationUs.coerceAtLeast(1_000_000L), 0f, com.kinetix3d.model.Easing.Linear),
                    ),
                )
            }
        }
    val resolvedSpeedCurve =
        clip?.let { CurveGraphBinding.resolveSpeedCurve(it) }
            ?: KeyframeCurve(
                listOf(
                    Keyframe(0L, 1f, com.kinetix3d.model.Easing.Linear),
                    Keyframe(1_000_000L, 1f, com.kinetix3d.model.Easing.Linear),
                ),
            )
    val displayCurve =
        if (mode == GraphEditorMode.VELOCITY) {
            draftSpeedCurve ?: resolvedSpeedCurve
        } else {
            draftValueCurve ?: resolvedValueCurve
        }
    val clampedSegmentIndex = selectedSegmentIndex.coerceIn(0, (displayCurve.keyframes.lastIndex - 1).coerceAtLeast(0))
    val previewCurve =
        draftEasing?.let { CurveGraphBinding.applyEasingToSegment(displayCurve, clampedSegmentIndex, it) }
            ?: displayCurve
    val canCopyCurve = clip != null && (mode == GraphEditorMode.VELOCITY || validSelectedParam != null)
    val canPasteCurve = holder.copiedCurveState.value?.kind == currentKind && canCopyCurve

    DualModeGraphEditor(
        modifier = modifier,
        mode = mode,
        onModeChange = { nextMode ->
            holder.graphEditorModeState.value = nextMode
            val nextKind =
                if (nextMode == GraphEditorMode.VALUE) CurveClipboardKind.VALUE else CurveClipboardKind.VELOCITY
            val nextCanCopy = clip != null && (nextMode == GraphEditorMode.VELOCITY || validSelectedParam != null)
            val nextCanPaste = holder.copiedCurveState.value?.kind == nextKind && nextCanCopy
            runCatching {
                Log.i(
                    "KinetixWorkflow",
                    "event=curve_mode_change mode=$nextMode canPasteCurve=$nextCanPaste " +
                        "clipboardMode=${holder.copiedCurveState.value
                            ?.kind
                            ?.name ?: "NONE"}",
                )
            }
        },
        curve = previewCurve,
        onCurveChanged = { updated ->
            if (mode == GraphEditorMode.VELOCITY) {
                draftSpeedCurve = updated
            } else {
                draftValueCurve = updated
                val param = validSelectedParam
                if (param != null) {
                    val clipLocalPtsUs =
                        clip?.let { (holder.playheadUsState.longValue - it.timelineInUs).coerceIn(0L, it.durationUs) }
                            ?: 0L
                    val evaluated = KeyframeEvaluator.evaluateFloat(updated, clipLocalPtsUs)
                    holder.nodeGraph.transientMutationManager.set(
                        CurveGraphBinding.overrideKeyFor(param),
                        evaluated,
                    )
                    holder.renderViewState.value?.setTransientOverrides(
                        holder.nodeGraph.transientMutationManager.snapshot(),
                    )
                }
            }
        },
        onCurveCommit = { finalCurve, source ->
            if (mode == GraphEditorMode.VELOCITY) {
                val targetClip = clip
                if (targetClip != null) {
                    holder.timeline.updateClipSpeedCurve(targetClip.clipId, finalCurve)
                }
                draftSpeedCurve = null
            } else {
                val param = validSelectedParam
                if (param != null) {
                    when (param.kind) {
                        CurveTargetKind.TRANSFORM_CHANNEL -> {
                            holder.timeline.updateClipTransformCurve(param.nodeId, param.paramKey, finalCurve)
                        }

                        CurveTargetKind.NODE_PARAM -> {
                            val updatedGraph = CurveGraphBinding.commitValueCurve(effectiveNodeGraph, param, finalCurve)
                            holder.nodeGraph.applyPreset(updatedGraph)
                            resolveFxTargetClipId(
                                holder.timeline.demoState,
                                holder.selectedClipIdState.value,
                                activeClipProvider(),
                            )?.let { fxTargetId ->
                                holder.timeline.updateClipNodeGraph(fxTargetId, updatedGraph, "Value curve saved")
                            }
                        }
                    }
                    runCatching {
                        Log.i(
                            "KinetixWorkflow",
                            "event=curve_commit clipId=${param.nodeId} channel=${param.paramKey} source=$source",
                        )
                    }
                }
                draftValueCurve = null
                holder.nodeGraph.transientMutationManager.clearAll()
                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
            }
            draftEasing = null
        },
        easing =
            if (displayCurve.keyframes.size >=
                2
            ) {
                displayCurve.segmentEasing(clampedSegmentIndex)
            } else {
                com.kinetix3d.model.Easing.Linear
            },
        onEasingChanged = { easing ->
            // Live preview only (e.g. spring XY drags): shape the displayed
            // curve via draftEasing; never touch the graph or undo stack here.
            draftEasing = easing
        },
        onEasingCommit = { easing ->
            if (mode == GraphEditorMode.VELOCITY) {
                val targetClip = clip
                val finalCurve =
                    CurveGraphBinding.applyEasingToCurve(draftSpeedCurve ?: resolvedSpeedCurve, easing)
                if (targetClip != null) {
                    holder.timeline.updateClipSpeedCurve(targetClip.clipId, finalCurve)
                }
                draftSpeedCurve = null
            } else {
                val param = validSelectedParam
                if (param != null) {
                    val finalCurve =
                        CurveGraphBinding.applyEasingToCurve(draftValueCurve ?: resolvedValueCurve, easing)
                    val updatedGraph = CurveGraphBinding.commitValueCurve(effectiveNodeGraph, param, finalCurve)
                    holder.nodeGraph.applyPreset(updatedGraph)
                    resolveFxTargetClipId(
                        holder.timeline.demoState,
                        holder.selectedClipIdState.value,
                        activeClipProvider(),
                    )?.let { fxTargetId ->
                        holder.timeline.updateClipNodeGraph(fxTargetId, updatedGraph, "Value curve saved")
                    }
                }
                draftValueCurve = null
                holder.nodeGraph.transientMutationManager.clearAll()
                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
            }
            draftEasing = null
        },
        playheadUsProvider = {
            val c = clip
            if (c != null) (holder.playheadUsState.longValue - c.timelineInUs).coerceIn(0L, c.durationUs) else 0L
        },
        clipDurationUs = clipDurationUs,
        valueBounds = validSelectedParam?.bounds ?: CurveValueBounds(-1f, 1f),
        selectedKeyIndex = selectedKeyIndex,
        selectedSegmentIndex = clampedSegmentIndex,
        onSelectKey = { selectedKeyIndex = it },
        onSelectSegment = { selectedSegmentIndex = it },
        onSegmentEasingCommit = { segIdx, easing ->
            val baseCurve =
                draftValueCurve ?: (if (mode == GraphEditorMode.VELOCITY) resolvedSpeedCurve else resolvedValueCurve)
            val finalCurve = CurveGraphBinding.applyEasingToSegment(baseCurve, segIdx, easing)
            if (mode == GraphEditorMode.VELOCITY) {
                clip?.let { holder.timeline.updateClipSpeedCurve(it.clipId, finalCurve) }
                draftSpeedCurve = null
            } else {
                val param = validSelectedParam
                if (param != null) {
                    when (param.kind) {
                        CurveTargetKind.TRANSFORM_CHANNEL -> {
                            holder.timeline.updateClipTransformCurve(param.nodeId, param.paramKey, finalCurve)
                        }

                        CurveTargetKind.NODE_PARAM -> {
                            val updatedGraph = CurveGraphBinding.commitValueCurve(effectiveNodeGraph, param, finalCurve)
                            holder.nodeGraph.applyPreset(updatedGraph)
                            resolveFxTargetClipId(
                                holder.timeline.demoState,
                                holder.selectedClipIdState.value,
                                activeClipProvider(),
                            )?.let { fxId ->
                                holder.timeline.updateClipNodeGraph(fxId, updatedGraph, "Value curve saved")
                            }
                        }
                    }
                    runCatching {
                        Log.i(
                            "KinetixWorkflow",
                            "event=curve_commit clipId=${param.nodeId} channel=${param.paramKey} source=preset",
                        )
                    }
                }
                draftValueCurve = null
                holder.nodeGraph.transientMutationManager.clearAll()
                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
            }
            draftEasing = null
        },
        onApplyEasingToAll = { easing ->
            val baseCurve =
                draftValueCurve ?: (if (mode == GraphEditorMode.VELOCITY) resolvedSpeedCurve else resolvedValueCurve)
            val finalCurve = CurveGraphBinding.applyEasingToCurve(baseCurve, easing)
            if (mode == GraphEditorMode.VELOCITY) {
                clip?.let { holder.timeline.updateClipSpeedCurve(it.clipId, finalCurve) }
                draftSpeedCurve = null
            } else {
                val param = validSelectedParam
                if (param != null) {
                    when (param.kind) {
                        CurveTargetKind.TRANSFORM_CHANNEL -> {
                            holder.timeline.updateClipTransformCurve(param.nodeId, param.paramKey, finalCurve)
                        }

                        CurveTargetKind.NODE_PARAM -> {
                            val updatedGraph = CurveGraphBinding.commitValueCurve(effectiveNodeGraph, param, finalCurve)
                            holder.nodeGraph.applyPreset(updatedGraph)
                            resolveFxTargetClipId(
                                holder.timeline.demoState,
                                holder.selectedClipIdState.value,
                                activeClipProvider(),
                            )?.let { fxId ->
                                holder.timeline.updateClipNodeGraph(fxId, updatedGraph, "Value curve saved")
                            }
                        }
                    }
                    runCatching {
                        Log.i(
                            "KinetixWorkflow",
                            "event=curve_commit clipId=${param.nodeId} channel=${param.paramKey} source=preset",
                        )
                    }
                }
                draftValueCurve = null
                holder.nodeGraph.transientMutationManager.clearAll()
                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
            }
            draftEasing = null
        },
        onScrubPlayhead = { newClipLocal ->
            val c = clip
            if (c !=
                null
            ) {
                holder.playheadUsState.longValue =
                    (c.timelineInUs + newClipLocal).coerceIn(c.timelineInUs, c.timelineInUs + c.durationUs)
            }
        },
        onSeekPlayhead = { newClipLocal ->
            val c = clip
            if (c !=
                null
            ) {
                holder.playheadUsState.longValue =
                    (c.timelineInUs + newClipLocal).coerceIn(c.timelineInUs, c.timelineInUs + c.durationUs)
            }
        },
        paramOptions = paramOptions,
        selectedParam = validSelectedParam,
        onSelectParam = { holder.selectedCurveParamState.value = it },
        onCopyCurve = {
            if (canCopyCurve) {
                holder.copiedCurveState.value = StudioClipboardHelper.copyCurve(currentKind, previewCurve)
                runCatching {
                    Log.i(
                        "KinetixWorkflow",
                        "event=copy_curve kind=$currentKind clipId=${clip?.clipId ?: "none"} " +
                            "keyCount=${previewCurve.keyframes.size} srcDurationUs=$clipDurationUs",
                    )
                }
                holder.postStatusBanner("Copied ${if (mode == GraphEditorMode.VALUE) "value" else "speed"} curve")
            }
        },
        onPasteCurve = {
            val targetClipId =
                if (mode == GraphEditorMode.VALUE) {
                    resolveFxTargetClipId(
                        holder.timeline.demoState,
                        holder.selectedClipIdState.value,
                        activeClipProvider(),
                    )
                } else {
                    clip?.clipId
                }
            if (targetClipId != null) {
                val targetDurationUs =
                    holder.timeline.demoState
                        .activeComposition()
                        .clips[targetClipId]
                        ?.durationUs
                        ?: clipDurationUs
                val pasted =
                    StudioClipboardHelper.pasteCurve(holder.copiedCurveState.value, currentKind, targetDurationUs)
                if (pasted != null) {
                    // Clear every local draft/override so the graph refreshes next frame.
                    draftValueCurve = null
                    draftSpeedCurve = null
                    draftEasing = null
                    holder.nodeGraph.transientMutationManager.clearAll()
                    holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
                    if (mode == GraphEditorMode.VELOCITY) {
                        holder.timeline.updateClipSpeedCurve(targetClipId, pasted)
                    } else {
                        val param = validSelectedParam
                        if (param != null) {
                            when (param.kind) {
                                CurveTargetKind.TRANSFORM_CHANNEL -> {
                                    holder.timeline.updateClipTransformCurve(param.nodeId, param.paramKey, pasted)
                                    runCatching {
                                        Log.i(
                                            "KinetixWorkflow",
                                            "event=curve_commit clipId=${param.nodeId} channel=${param.paramKey} source=paste",
                                        )
                                    }
                                }

                                CurveTargetKind.NODE_PARAM -> {
                                    val updatedGraph =
                                        CurveGraphBinding.commitValueCurve(
                                            effectiveNodeGraph,
                                            param,
                                            pasted,
                                        )
                                    holder.nodeGraph.applyPreset(updatedGraph)
                                    holder.timeline.updateClipNodeGraph(
                                        targetClipId,
                                        updatedGraph,
                                        "Value curve pasted",
                                    )
                                }
                            }
                        }
                    }
                    val easings = pasted.keyframes.joinToString(",") { it.easing::class.simpleName.orEmpty() }
                    runCatching {
                        Log.i(
                            "KinetixWorkflow",
                            "event=paste_curve kind=$currentKind targetClipId=$targetClipId " +
                                "targetDurationUs=$targetDurationUs keyCount=${pasted.keyframes.size} " +
                                "minTimeUs=${pasted.keyframes.first().timeUs} " +
                                "maxTimeUs=${pasted.keyframes.last().timeUs} " +
                                "easings=$easings",
                        )
                    }
                    holder.postStatusBanner("Pasted curve")
                }
            }
        },
        canCopyCurve = canCopyCurve,
        canPasteCurve = canPasteCurve,
        onResetSpeedToConstant =
            if (mode == GraphEditorMode.VELOCITY && clip != null) {
                {
                    draftSpeedCurve = null
                    draftEasing = null
                    holder.timeline.resetClipSpeedToConstant(clip.clipId, 1f)
                }
            } else {
                null
            },
        emptyMessage =
            when {
                mode == GraphEditorMode.VALUE && paramOptions.isEmpty() -> {
                    "Add an FX to animate value curves."
                }

                mode == GraphEditorMode.VALUE && validSelectedParam == null -> {
                    "Select a parameter to edit its curve."
                }

                mode == GraphEditorMode.VELOCITY && clip == null -> {
                    "Select a clip to edit its speed curve."
                }

                else -> {
                    null
                }
            },
    )
}

@Composable
internal fun StudioTimelineDeck(
    modifier: Modifier,
    holder: StudioStateHolder,
    minTouchTarget: Dp,
    activeClipProvider: () -> ScheduledClip?,
    effectiveNodeGraph: NodeGraph = holder.nodeGraph.nodeStudioGraphState.value ?: demoClipGraph(),
    timelinePanel: @Composable (Modifier) -> Unit,
) {
    // TASK-008A §3: the Timeline is the permanent full-height default (no
    // [Timeline | Trackpad | Curve] segmented bar, no blank void below the
    // tabs). Transform/Curve open warm-mounted CONTEXTUAL panes (placement-
    // phase parked offscreen while inactive) over it from the selected
    // clip's action bar; "Done" returns to the full-height Timeline.
    // PlaybackClock stays hoisted, so opening a pane never halts playback.
    // DebugAutomationConfig.openTrackpad/openGraphEditor still set
    // lowerDeckTabState directly (preserved hooks).
    val activeTab = holder.lowerDeckTabState.intValue
    val trackpadClipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
    val selectedClipNode =
        holder.timeline.demoState
            .activeComposition()
            .clips[trackpadClipId]
    val trackpadTransform = selectedClipNode?.transform ?: TransformBlock()
    val contextualClipName =
        selectedClipNode?.assetId?.let {
            holder.timeline.demoState.mediaPool[it]
                ?.displayName()
        }
            ?: selectedClipNode?.clipId
            ?: "clip"
    Box(modifier) {
        // Permanent full-height Timeline at (0, 0): ruler + track headers +
        // clips + playhead always visible by default, never occluded by a
        // hidden sibling (inactive panes are parked at y = 100_000, z -1).
        Box(Modifier.fillMaxSize()) {
            timelinePanel(Modifier.fillMaxSize())
        }
        // Contextual Transform (OmniTrackpadDeck), warm-mounted offscreen.
        val trackpadActive = activeTab == LOWER_DECK_TRACKPAD
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (trackpadActive) 10f else -1f)
                .layout { measurable, constraints ->
                    val p = measurable.measure(constraints)
                    layout(p.width, p.height) {
                        p.placeRelative(0, if (trackpadActive) 0 else 100_000)
                    }
                }.background(ObsidianCanvas),
        ) {
            Column(Modifier.fillMaxSize()) {
                LowerDeckContextualHeader(
                    title = "Transform · $contextualClipName",
                    onDone = { holder.lowerDeckTabState.intValue = LOWER_DECK_TIMELINE },
                    onReset = {
                        val resetClipId = holder.selectedClipIdState.value ?: activeClipProvider()?.clipId ?: ""
                        holder.nodeGraph.transientMutationManager.clearAll()
                        holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
                        holder.previewAxisLockState.value = AxisLock.NONE
                        if (resetClipId.isNotEmpty()) {
                            holder.timeline.resetClipTransform(resetClipId)
                        }
                    },
                )
                OmniTrackpadDeckHost(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(8.dp),
                    holder = holder,
                    effectiveNodeGraph = effectiveNodeGraph,
                    activeClipProvider = activeClipProvider,
                    layoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
                )
            }
        }
        // Contextual Curve (StudioCurveEditorHost), warm-mounted offscreen.
        val curveActive = activeTab == LOWER_DECK_CURVE
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (curveActive) 10f else -1f)
                .layout { measurable, constraints ->
                    val p = measurable.measure(constraints)
                    layout(p.width, p.height) {
                        p.placeRelative(0, if (curveActive) 0 else 100_000)
                    }
                }.background(ObsidianCanvas),
        ) {
            Column(Modifier.fillMaxSize()) {
                LowerDeckContextualHeader(
                    title = "Curve · $contextualClipName",
                    onDone = { holder.lowerDeckTabState.intValue = LOWER_DECK_TIMELINE },
                )
                StudioCurveEditorHost(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(8.dp),
                    holder = holder,
                    effectiveNodeGraph = effectiveNodeGraph,
                    activeClipProvider = activeClipProvider,
                )
            }
        }
        // Contextual Mask (MaskInspectorDeck), warm-mounted offscreen.
        val maskActive = activeTab == LOWER_DECK_MASK
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (maskActive) 10f else -1f)
                .layout { measurable, constraints ->
                    val pp = measurable.measure(constraints)
                    layout(pp.width, pp.height) {
                        pp.placeRelative(0, if (maskActive) 0 else 100_000)
                    }
                }.background(ObsidianCanvas),
        ) {
            Column(Modifier.fillMaxSize()) {
                LowerDeckContextualHeader(
                    title = "Mask · $contextualClipName",
                    onDone = { holder.lowerDeckTabState.intValue = LOWER_DECK_TIMELINE },
                )
                MaskInspectorHost(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(8.dp),
                    holder = holder,
                    effectiveNodeGraph = effectiveNodeGraph,
                    activeClipProvider = activeClipProvider,
                    layoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
                )
            }
        }
    }
}

/** TASK-008A §3: compact 36.dp contextual header with a >= 44.dp "Done" target. */
@Composable
private fun LowerDeckContextualHeader(
    title: String,
    onDone: () -> Unit,
    onReset: (() -> Unit)? = null,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = InkPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onReset != null) {
            Box(
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(com.kinetix3d.ui.theme.ObsidianElevated, RoundedCornerShape(999.dp))
                        .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                        .semantics { contentDescription = "Reset clip transform" }
                        .clickable(role = Role.Button) { onReset() }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Reset",
                    color = InkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Box(
            modifier =
                Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(KinetixCyan, RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) { onDone() }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Done",
                color = Color(0xFF0B0D12),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun StudioTimelinePanel(
    modifier: Modifier,
    holder: StudioStateHolder,
    project: TimelineProjectUi,
    thumbnails: Map<String, ImageBitmap>,
    waveforms: Map<String, FloatArray>,
    compactChrome: Boolean,
    minTouchTarget: Dp,
    focusMode: StudioFocusMode,
    onToggleFocusMode: () -> Unit,
    playheadUsProvider: () -> Long,
    audioPositionUsProvider: () -> Long?,
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
) {
    val timeline = holder.timeline
    val context = LocalContext.current
    val selectedNode =
        holder.selectedClipIdState.value?.let {
            timeline.demoState.activeComposition().clips[it]
        }
    val selectedSourceUri =
        selectedNode?.assetId?.let { timeline.demoState.mediaPool[it]?.uri }
            ?: holder.mediaImport.activeMediaPathState.value
    TimelinePanel(
        project = project,
        playheadUsProvider = playheadUsProvider,
        inPointUs = holder.inPointUsState.longValue,
        outPointUs = holder.outPointUsState.longValue,
        onPlayheadChange = { pts -> holder.playback.onPlayheadChange(pts) },
        isPlaying = holder.playback.isPlayingState.value,
        onPlayingChange = { holder.playback.isPlayingState.value = it },
        muted = holder.playback.mutedState.value,
        onMutedChange = { holder.playback.mutedState.value = it },
        audioPositionUs = audioPositionUsProvider,
        selectedClipId = holder.selectedClipIdState.value,
        onSelectClip = { id ->
            holder.selectedClipIdState.value = id
            if (id == null) {
                // Deterministic deselection evidence (never fires on cold start).
                runCatching { Log.i("KinetixWorkflow", "event=clip_select selectedClipId=null") }
            }
        },
        onTrimClip = { id, start, end ->
            val existing = timeline.demoState.activeComposition().clips[id]
            if (holder.rippleModeState.value && existing != null && start == existing.timelineInUs &&
                end != existing.timelineOutUs
            ) {
                timeline.demoState = ProjectEditor.rippleTrimOut(timeline.demoState, id, end)
            } else {
                timeline.demoState = timeline.demoState.trimClip(id, start, end)
            }
        },
        onTrimStart = { timeline.trimBefore = timeline.demoState },
        onTrimEnd = {
            timeline.commitGesture(timeline.trimBefore, timeline.demoState, null)
            timeline.trimBefore = null
        },
        onRippleTrimClip = { id, newOutUs -> timeline.rippleTrimTo(id, newOutUs) },
        onTrimCommit = { id, newInUs, newOutUs ->
            timeline.commitTrim(id, newInUs, newOutUs, ripple = holder.rippleModeState.value)
        },
        onMoveCommit = { id, newStartUs -> timeline.commitMove(id, newStartUs) },
        previewTrimBounds = { clipId, newInUs, newOutUs ->
            val before = timeline.demoState
            val updated = ProjectEditor.trimClip(before, clipId, newInUs, newOutUs)
            val target = updated.activeComposition().clips[clipId]
            if (target != null) {
                val peers =
                    updated
                        .activeComposition()
                        .clips.values
                        .filter { it.clipId != clipId }
                        .mapNotNull { c ->
                            val orig = before.activeComposition().clips[c.clipId]
                            if (orig != null &&
                                (orig.timelineInUs != c.timelineInUs || orig.timelineOutUs != c.timelineOutUs)
                            ) {
                                c.clipId to (c.timelineInUs to c.timelineOutUs)
                            } else {
                                null
                            }
                        }.toMap()
                TimelineDragBounds(target.timelineInUs, target.timelineOutUs, peers)
            } else {
                null
            }
        },
        previewMoveBounds = { clipId, newStartUs ->
            val before = timeline.demoState
            val updated = ProjectEditor.moveClip(before, clipId, newStartUs)
            val target = updated.activeComposition().clips[clipId]
            if (target != null) {
                val peers =
                    updated
                        .activeComposition()
                        .clips.values
                        .filter { it.clipId != clipId }
                        .mapNotNull { c ->
                            val orig = before.activeComposition().clips[c.clipId]
                            if (orig != null &&
                                (orig.timelineInUs != c.timelineInUs || orig.timelineOutUs != c.timelineOutUs)
                            ) {
                                c.clipId to (c.timelineInUs to c.timelineOutUs)
                            } else {
                                null
                            }
                        }.toMap()
                TimelineDragBounds(target.timelineInUs, target.timelineOutUs, peers)
            } else {
                null
            }
        },
        overlapCountProvider = { timeline.overlapCount() },
        undoStackDepthProvider = { timeline.undoStackDepth },
        onSlipClip = { id, delta -> timeline.slipClip(id, delta) },
        onSlideClip = { id, delta -> timeline.slideClip(id, delta) },
        onSplitClip = { id -> timeline.splitClip(id, holder.playheadUsState.longValue) },
        onDeleteClip = { id ->
            timeline.deleteClip(
                id,
                ripple = holder.rippleModeState.value,
                syncAllTracks = holder.syncLockState.value,
            )
            val maxUs = timeline.demoState.activeComposition().durationUs()
            if (holder.playheadUsState.longValue > maxUs) {
                holder.playback.onPlayheadChange(maxUs)
            }
        },
        onDetachAudio = { id -> timeline.detachAudio(id) },
        // TASK-009A §1.4: BOTH the pill and Key.D share the same real extraction
        // launcher; the ROOT app scope (media.scope) survives workspace swaps.
        onExtractAudio = { clipId ->
            launchAudioExtraction(holder, context, holder.mediaImport.scope, clipId)
        },
        isExtractingAudio = holder.isExtractingAudioState.value,
        canExtractAudio = selectedNode?.payload is VideoClipPayload && !selectedSourceUri.isNullOrBlank(),
        hasExtractedAudioForSelection =
            selectedNode != null &&
                ExtractedAudioProjectHelper.hasExtractedAudio(timeline.demoState, selectedNode.clipId),
        // TASK-009A §2.3: contextual per-clip FX clipboard.
        canCopyFx =
            selectedNode != null &&
                StudioClipboardHelper.copyFxFromClip(timeline.demoState, selectedNode.clipId) != null,
        copiedFxSummary = holder.copiedFxStackState.value?.summary,
        onCopyFx = { id ->
            val copied = StudioClipboardHelper.copyFxFromClip(timeline.demoState, id)
            if (copied != null) {
                holder.copiedFxStackState.value = copied
                runCatching {
                    Log.i(
                        "KinetixWorkflow",
                        "event=copy_fx clipId=$id " +
                            "fxCount=${copied.nodeGraph?.let(StudioClipboardHelper::countEffects) ?: 0} " +
                            "hasTransform=${copied.transform != null} summary=${copied.summary}",
                    )
                }
                holder.postStatusBanner("Copied ${copied.summary}")
            } else {
                holder.postStatusBanner("No FX or transform to copy")
            }
        },
        onPasteFx = { id ->
            val copied = holder.copiedFxStackState.value
            if (copied != null) {
                val pasted = holder.timeline.pasteFxToClip(id, copied)
                if (pasted) {
                    if (id == holder.selectedClipIdState.value && copied.nodeGraph != null) {
                        syncNodeGraphFromClip(holder.nodeGraph, copied.nodeGraph)
                    }
                    runCatching {
                        Log.i(
                            "KinetixWorkflow",
                            "event=paste_fx targetClipId=$id " +
                                "fxCount=${copied.nodeGraph?.let(StudioClipboardHelper::countEffects) ?: 0} " +
                                "hasTransform=${copied.transform != null} summary=${copied.summary}",
                        )
                    }
                    holder.postStatusBanner("Pasted ${copied.summary}")
                }
            }
        },
        onMoveClipStart = { timeline.moveBefore = timeline.demoState },
        onMoveClip = { id, startUs ->
            timeline.demoState = ProjectEditor.moveClip(timeline.demoState, id, startUs)
        },
        onMoveClipEnd = { id, startUs ->
            val before = timeline.moveBefore
            val updated = ProjectEditor.moveClip(timeline.demoState, id, startUs)
            timeline.commitGesture(before, updated, "moved")
            timeline.moveBefore = null
        },
        thumbnails = thumbnails,
        waveforms = waveforms,
        markers = timeline.demoState.markers,
        compactChrome = compactChrome,
        minTouchTarget = minTouchTarget,
        focusMode = focusMode,
        onToggleFocusMode = onToggleFocusMode,
        beatMarkersUs = holder.beatMarkersUsState.value,
        beatSnapEnabled = holder.beatSnapEnabledState.value,
        layoutMode = layoutMode,
        onOpenTransform = {
            when (layoutMode) {
                StudioLayoutMode.COMPACT_PORTRAIT -> {
                    holder.lowerDeckTabState.intValue = LOWER_DECK_TRACKPAD
                }

                StudioLayoutMode.COMPACT_LANDSCAPE -> {
                    holder.sidePanelTabState.intValue = TRACKPAD_TAB
                    holder.showLandscapeFxDrawerState.value = true
                }

                else -> {
                    holder.sidePanelTabState.intValue = TRACKPAD_TAB
                }
            }
        },
        onOpenCurve = {
            when (layoutMode) {
                StudioLayoutMode.COMPACT_PORTRAIT -> {
                    holder.lowerDeckTabState.intValue = LOWER_DECK_CURVE
                }

                StudioLayoutMode.COMPACT_LANDSCAPE -> {
                    holder.sidePanelTabState.intValue = CURVE_TAB
                    holder.showLandscapeFxDrawerState.value = true
                }

                else -> {
                    holder.sidePanelTabState.intValue = CURVE_TAB
                }
            }
        },
        onOpenMask = {
            when (layoutMode) {
                StudioLayoutMode.COMPACT_PORTRAIT -> {
                    holder.lowerDeckTabState.intValue = LOWER_DECK_MASK
                }

                StudioLayoutMode.COMPACT_LANDSCAPE -> {
                    holder.sidePanelTabState.intValue = MASK_TAB
                    holder.showLandscapeFxDrawerState.value = true
                }

                else -> {
                    holder.sidePanelTabState.intValue = MASK_TAB
                }
            }
        },
        onAddTrack = { timeline.addTrack(it) },
        rippleMode = holder.rippleModeState.value,
        onToggleRippleMode = { holder.rippleModeState.value = !holder.rippleModeState.value },
        syncLock = holder.syncLockState.value,
        onToggleSyncLock = { holder.syncLockState.value = !holder.syncLockState.value },
        modifier = modifier.clip(RoundedCornerShape(12.dp)),
    )
}

@Composable
internal fun StudioBottomDock(
    modifier: Modifier,
    holder: StudioStateHolder,
    activeClipProvider: () -> ScheduledClip?,
) {
    val timeline = holder.timeline
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun DockAction(
            label: String,
            icon: androidx.compose.ui.graphics.vector.ImageVector,
            onClick: () -> Unit,
        ) {
            Column(
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                        .clickable(onClick = onClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = InkSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = label,
                    color = InkSecondary,
                    fontSize = 9.sp,
                    maxLines = 1,
                )
            }
        }

        var showAddChooser by remember { mutableStateOf(false) }
        DockAction("Add", StudioIcons.Filmstrip) {
            showAddChooser = true
        }
        if (showAddChooser) {
            com.kinetix3d.ui.theme.ObsidianDialog(
                onDismissRequest = { showAddChooser = false },
                title = { Text("Add", color = InkPrimary) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                showAddChooser = false
                                holder.sidePanelTabState.intValue = 1
                                holder.showPortraitSheetState.value = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Add Media", color = InkPrimary) }
                        TextButton(
                            onClick = {
                                showAddChooser = false
                                TextClipFactory.appendTextClip(holder, holder.playheadUsState.longValue)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("+ Add Text", color = KinetixCyan) }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showAddChooser = false }) { Text("Cancel", color = InkSecondary) }
                },
            )
        }
        DockAction("Split", StudioIcons.Scissors) {
            holder.selectedClipIdState.value?.let { timeline.splitClip(it, holder.playheadUsState.longValue) }
                ?: activeClipProvider()?.clipId?.let { timeline.splitClip(it, holder.playheadUsState.longValue) }
                ?: timeline.splitAll(holder.playheadUsState.longValue)
        }
        DockAction("Marker", StudioIcons.MarkerFlag) {
            timeline.addMarker(holder.playheadUsState.longValue)
        }
        DockAction("FX", StudioIcons.Sliders) {
            holder.sidePanelTabState.intValue = 0
            holder.showPortraitSheetState.value = true
        }
        DockAction("Audio", StudioIcons.DetachAudio) {
            holder.showEqState.value = true
        }
    }
}

@Composable
internal fun StudioMediaPoolSlot(
    modifier: Modifier,
    holder: StudioStateHolder,
    minTouchTarget: Dp,
) {
    val media = holder.mediaImport
    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.kinetix3d.ui.theme.ObsidianCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioSectionTitle("Media Pool", modifier = Modifier.weight(1f))
                ObsidianIconButton(
                    icon = StudioIcons.Add,
                    contentDescription = "Import media",
                    onClick = { media.launchImport() },
                    minTouchTarget = minTouchTarget,
                    tint = KinetixCyan,
                )
                ObsidianIconButton(
                    icon = StudioIcons.Filmstrip,
                    contentDescription = "Open media pool",
                    onClick = { holder.showMediaState.value = true },
                    minTouchTarget = minTouchTarget,
                )
            }
            TextButton(
                onClick = {
                    TextClipFactory.appendTextClip(holder, holder.playheadUsState.longValue)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("+ Add Text Clip", color = KinetixCyan) }
            val poolItems =
                holder.timeline.demoState.mediaPool.values
                    .take(8)
                    .toList()
            if (poolItems.isEmpty()) {
                Text("No media imported", color = InkSecondary, fontSize = 12.sp)
            } else {
                poolItems.forEach { asset ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                media.selectAssetForPreview(
                                    asset,
                                    persistToPrefs = true,
                                    persistToStore = true,
                                )
                            }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = asset.displayName().substringBeforeLast('.'),
                            color = InkPrimary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ObsidianPillBadge(
                            text = asset.kind.name.lowercase(Locale.US),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Dialog host
// ---------------------------------------------------------------------------

@Composable
internal fun StudioDialogHost(
    holder: StudioStateHolder,
    projects: List<ProjectSummary>,
    exportStateFlow: StateFlow<ExportState>,
    layoutMode: StudioLayoutMode,
    activeSourcePathProvider: () -> String?,
    rangeDurationUs: Long,
    effectiveNodeGraph: NodeGraph,
    deviceProfile: DeviceCapabilityProfile?,
    // TASK-009A §2.2: active playhead clip for FX target resolution (never read in composition).
    activeClipProvider: () -> ScheduledClip? = { null },
    onShareDiagnostics: () -> Unit = {},
    // TASK-008C §4.1: defaulted permission plumbing (100% source-compatible).
    permissionGuideState: State<PermissionGuideState>? = null,
    permissionSnapshotState: State<PermissionSnapshot>? = null,
    onAllowPermission: (PermissionKind) -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onDismissPermissionGuide: (PermissionKind, Boolean) -> Unit = { _, _ -> },
    onRequestPermission: (PermissionKind) -> Unit = {},
) {
    val timeline = holder.timeline
    val export = holder.export
    val media = holder.mediaImport
    val nodeGraph = holder.nodeGraph
    val settings = timeline.demoState.settings
    val modalScope = rememberCoroutineScope()

    holder.showShortcutsState.value.let { show ->
        if (show) {
            ObsidianDialog(
                onDismissRequest = { holder.showShortcutsState.value = false },
                title = { Text("Keyboard shortcuts") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "Space — play / pause",
                            "J — step back 1 frame (paused)",
                            "K — pause",
                            "L — play; press again to step forward 1 frame",
                            "← / → — step 1 frame when paused, seek 0.5s when playing",
                            "Ctrl+← / → (Cmd+← / →) — seek 0.5s",
                            "Home — seek to start",
                            "M — add marker at playhead",
                            "B / Ctrl+B — razor split at playhead (Shift+B splits all)",
                            "C — cycle selected clip",
                            "S — split selected clip",
                            "Shift+S — split all tracks",
                            "Del / Backspace — delete clip (ripple if Ripple is on)",
                            "R — ripple trim out 0.5s",
                            "D — extract audio",
                            ", / . — slip source −/+0.5s",
                            "; / ' — slide clip −/+0.5s",
                            "Shift+← / → — move clip 0.5s",
                            "I / O — set in / out point",
                            "Ctrl+Z / Cmd+Z — undo; Ctrl+Shift+Z / Cmd+Shift+Z / Ctrl+Y — redo",
                        ).forEach { line ->
                            Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { holder.showShortcutsState.value = false }) {
                        Text("Close")
                    }
                },
            )
        }
    }
    if (holder.showMarkersState.value) {
        ObsidianDialog(
            onDismissRequest = { holder.showMarkersState.value = false },
            title = { Text("Markers") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (timeline.demoState.markers.isEmpty()) {
                        Text(
                            "No markers yet. Use Add Marker at the playhead.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    timeline.demoState.markers.forEach { marker ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${formatSeconds(marker.ptsUs)} ${marker.label}".trim(),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { timeline.removeMarker(marker.markerId) }) {
                                Text("Delete")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { holder.showMarkersState.value = false }) {
                    Text("Close")
                }
            },
        )
    }
    if (holder.showMediaState.value) {
        ObsidianDialog(
            onDismissRequest = { holder.showMediaState.value = false },
            title = { Text("Media pool") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (timeline.demoState.mediaPool.isEmpty()) {
                        Text(
                            "Import a video or image to add it to the pool.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    timeline.demoState.mediaPool.values
                        .groupBy { it.binId }
                        .toSortedMap()
                        .forEach { (bin, assets) ->
                            Text(
                                bin.uppercase(),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 11.sp,
                            )
                            assets.forEach { asset ->
                                Column(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                media.selectAssetForPreview(
                                                    asset,
                                                    persistToPrefs = true,
                                                    persistToStore = true,
                                                )
                                                holder.showMediaState.value = false
                                            },
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(asset.displayName(), maxLines = 1)
                                            Text(
                                                "${asset.kind} · ${asset.width}×${asset.height}",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.sp,
                                            )
                                        }
                                        Text(
                                            "${asset.sizeBytes / 1024} KB",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.sp,
                                        )
                                        TextButton(onClick = { timeline.removeAsset(asset.assetId) }) {
                                            Text("Delete")
                                        }
                                    }
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        TextButton(
                                            onClick = {
                                                timeline.addAssetToTimeline(
                                                    asset,
                                                    holder.playheadUsState.longValue,
                                                )
                                            },
                                        ) {
                                            Text("Add")
                                        }
                                        TextButton(
                                            onClick = {
                                                val next =
                                                    MEDIA_BINS[
                                                        (MEDIA_BINS.indexOf(asset.binId) + 1)
                                                            .mod(MEDIA_BINS.size),
                                                    ]
                                                val updated =
                                                    ProjectEditor.setAssetBin(
                                                        timeline.demoState,
                                                        asset.assetId,
                                                        next,
                                                    )
                                                if (updated != timeline.demoState) {
                                                    timeline.applyEdit(updated)
                                                    timeline.onPersist(updated, "bin updated")
                                                }
                                            },
                                        ) {
                                            Text("Bin: ${asset.binId}")
                                        }
                                        TextButton(
                                            onClick = {
                                                holder.tagAssetIdState.value = asset.assetId
                                                holder.tagTextState.value = ""
                                            },
                                        ) {
                                            Text("Tag")
                                        }
                                        asset.tags.forEach { tag ->
                                            Text(
                                                "#$tag",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        media.launchImport()
                        holder.showMediaState.value = false
                    },
                ) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { holder.showMediaState.value = false }) {
                    Text("Close")
                }
            },
        )
    }
    val tagAsset = holder.tagAssetIdState.value?.let { timeline.demoState.mediaPool[it] }
    if (tagAsset != null) {
        ObsidianDialog(
            onDismissRequest = { holder.tagAssetIdState.value = null },
            title = { Text("Tags · ${tagAsset.kind}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = holder.tagTextState.value,
                        onValueChange = { holder.tagTextState.value = it },
                        label = { Text("New tag") },
                        singleLine = true,
                        modifier =
                            Modifier.onFocusChanged {
                                holder.textInputFocusedRawState.value = it.isFocused
                            },
                    )
                    tagAsset.tags.forEach { tag ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("#$tag", modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    val updated =
                                        ProjectEditor.removeAssetTag(
                                            timeline.demoState,
                                            tagAsset.assetId,
                                            tag,
                                        )
                                    if (updated != timeline.demoState) {
                                        timeline.applyEdit(updated)
                                        timeline.onPersist(updated, "tag removed")
                                    }
                                },
                            ) {
                                Text("Remove")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updated =
                            ProjectEditor.addAssetTag(
                                timeline.demoState,
                                tagAsset.assetId,
                                holder.tagTextState.value,
                            )
                        if (updated != timeline.demoState) {
                            timeline.applyEdit(updated)
                            timeline.onPersist(updated, "tag added")
                        }
                        holder.tagTextState.value = ""
                    },
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(onClick = { holder.tagAssetIdState.value = null }) {
                    Text("Close")
                }
            },
        )
    }
    if (holder.showProjectsState.value) {
        ObsidianDialog(
            onDismissRequest = { holder.showProjectsState.value = false },
            title = { Text("Projects") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (projects.isEmpty()) {
                        Text(
                            "No saved projects yet.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    projects.forEach { project ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        holder.onOpenProject(project.projectId)
                                        holder.showProjectsState.value = false
                                    },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(project.displayName, modifier = Modifier.weight(1f))
                            Text(
                                "${project.sizeBytes / 1024} KB",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Button(
                        onClick = {
                            holder.showProjectsState.value = false
                            modalScope.launch {
                                withFrameNanos { }
                                holder.showStarterTemplatesState.value = true
                            }
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = ObsidianCard,
                                contentColor = KinetixCyan,
                            ),
                    ) {
                        Text("Starter Templates")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        holder.onNewProject()
                        holder.showProjectsState.value = false
                    },
                ) {
                    Text("New Project")
                }
            },
            dismissButton = {
                TextButton(onClick = { holder.showProjectsState.value = false }) {
                    Text("Close")
                }
            },
        )
    }
    if (holder.showEqState.value) {
        val compNow = holder.timeline.demoState.activeComposition()
        AudioMixerSheet(
            visible = true,
            onDismiss = { holder.showEqState.value = false },
            tracks = compNow.tracks.toList(),
            masterAudio = compNow.masterAudio,
            selectedClip = holder.selectedClipIdState.value?.let { compNow.clips[it] },
            onTrackMutedChange = { trackId, muted ->
                holder.timeline.applyEdit(
                    audioMixerUpdateTrack(holder.timeline.demoState, trackId) { it.copy(isMuted = muted) },
                )
            },
            onTrackSoloChange = { trackId, solo ->
                holder.timeline.applyEdit(
                    audioMixerUpdateTrack(holder.timeline.demoState, trackId) { it.copy(isSolo = solo) },
                )
            },
            onTrackBusChange = { trackId, bus ->
                holder.timeline.applyEdit(
                    audioMixerUpdateTrack(holder.timeline.demoState, trackId) { it.copy(audioBus = bus) },
                )
            },
            onClipAudioChange = { clipId, spec ->
                holder.timeline.applyEdit(
                    audioMixerUpdateClipAudio(holder.timeline.demoState, clipId, spec),
                )
            },
            onMasterChange = { bus ->
                holder.timeline.applyEdit(audioMixerUpdateMaster(holder.timeline.demoState, bus))
                holder.eqLowDbState.value = bus.eqLowDb
                holder.eqMidDbState.value = bus.eqMidDb
                holder.eqHighDbState.value = bus.eqHighDb
            },
            vuSnapshot =
                holder.playback.timelineAudioState.value
                    ?.vuSnapshot,
            minTouchTarget = 44.dp,
            onReset = {
                holder.eqLowDbState.value = 0f
                holder.eqMidDbState.value = 0f
                holder.eqHighDbState.value = 0f
                holder.timeline.applyEdit(
                    audioMixerUpdateMaster(
                        holder.timeline.demoState,
                        compNow.masterAudio.copy(eqLowDb = 0f, eqMidDb = 0f, eqHighDb = 0f),
                    ),
                )
            },
        )
    }
    if (holder.showSettingsState.value) {
        ObsidianDialog(
            onDismissRequest = { holder.showSettingsState.value = false },
            title = { Text("Project settings") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Resolution",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    listOf(1920 to 1080, 3840 to 2160).forEach { (width, height) ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .selectable(
                                        selected = settings.width == width && settings.height == height,
                                        onClick = { timeline.applySettings(width, height, settings.fps) },
                                        role = Role.RadioButton,
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.width == width && settings.height == height,
                                onClick = null,
                            )
                            Text("$width×$height")
                        }
                    }
                    Text(
                        "Frame rate",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    listOf(30.0, 60.0).forEach { fps ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .selectable(
                                        selected = settings.fps == fps,
                                        onClick = { timeline.applySettings(settings.width, settings.height, fps) },
                                        role = Role.RadioButton,
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.fps == fps,
                                onClick = null,
                            )
                            Text("${fps.toInt()} fps")
                        }
                    }
                    Text(
                        "Export resolution",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    listOf(1920 to 1080, 3840 to 2160).forEach { (width, height) ->
                        val supported = width < 3840 || holder.canExport4k
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .selectable(
                                        selected =
                                            export.exportWidthState.intValue == width &&
                                                export.exportHeightState.intValue == height,
                                        enabled = supported,
                                        onClick = {
                                            export.exportWidthState.intValue = width
                                            export.exportHeightState.intValue = height
                                        },
                                        role = Role.RadioButton,
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected =
                                    export.exportWidthState.intValue == width &&
                                        export.exportHeightState.intValue == height,
                                onClick = null,
                                enabled = supported,
                            )
                            Text(
                                "$width×$height",
                                color =
                                    if (supported) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        }
                    }
                    if (!holder.canExport4k) {
                        Text(
                            "4K encoding is not supported on this device; 1080p is selected.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                        )
                    }
                    Text(
                        "Export bitrate",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    listOf(6_000_000, 12_000_000, 24_000_000).forEach { rate ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .selectable(
                                        selected = export.exportBitRateState.intValue == rate,
                                        onClick = { export.exportBitRateState.intValue = rate },
                                        role = Role.RadioButton,
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = export.exportBitRateState.intValue == rate,
                                onClick = null,
                            )
                            Text("${rate / 1_000_000} Mbps")
                        }
                    }
                    Button(
                        onClick = { onShareDiagnostics() },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = ObsidianCard,
                                contentColor = KinetixCyan,
                            ),
                    ) {
                        Text("Share Diagnostics")
                    }
                    Button(
                        onClick = {
                            holder.showSettingsState.value = false
                            holder.showPrivacySheetState.value = true
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = ObsidianCard,
                                contentColor = KinetixCyan,
                            ),
                    ) {
                        Text("Privacy & Data Safety")
                    }
                    // TASK-008C §4.3: dedicated Permissions & Restrictions hub entry.
                    Button(
                        onClick = {
                            holder.showSettingsState.value = false
                            holder.showPermissionsHubState.value = true
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = ObsidianCard,
                                contentColor = KinetixCyan,
                            ),
                    ) {
                        Text("Permissions & Restrictions")
                    }
                    Button(
                        onClick = {
                            holder.showSettingsState.value = false
                            holder.showOssLicensesState.value = true
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = ObsidianCard,
                                contentColor = KinetixCyan,
                            ),
                    ) {
                        Text("Open Source Licenses")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { holder.showSettingsState.value = false },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text("Done")
                }
            },
        )
    }
    if (holder.showOssLicensesState.value) {
        val ossContext = LocalContext.current
        var noticesText by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(ossContext) {
            noticesText =
                runCatching {
                    withContext(Dispatchers.IO) {
                        ossContext.assets
                            .open("OSS_NOTICES.txt")
                            .bufferedReader()
                            .use { it.readText() }
                    }
                }.getOrElse { "Unable to load open source license notices." }
        }
        val maxBodyHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.50f).coerceIn(160.dp, 320.dp)
        ObsidianDialog(
            onDismissRequest = { holder.showOssLicensesState.value = false },
            title = { Text("Open Source Licenses") },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxBodyHeight)
                            .verticalScroll(rememberScrollState()),
                ) {
                    if (noticesText == null) {
                        Text("Loading open source licenses...")
                    } else {
                        Text(
                            noticesText!!,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { holder.showOssLicensesState.value = false },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text("Done")
                }
            },
        )
    }
    // TASK-008C §4.4: in-settings Permissions & Restrictions hub (scrollable,
    // multi-theme semantic tokens + emerald status accent, live device data).
    if (holder.showPermissionsHubState.value) {
        val snapshot = permissionSnapshotState?.value ?: PermissionSnapshot.allGranted()
        val sdkInt = Build.VERSION.SDK_INT
        ObsidianDialog(
            onDismissRequest = { holder.showPermissionsHubState.value = false },
            title = { Text("Permissions & Restrictions") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Export permissions",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    PermissionHubStatusCard(
                        title = "Export Notifications",
                        subtitle =
                            if (PermissionFlowController.isNotificationsApplicable(sdkInt)) {
                                "API 33+ · export progress + completion alerts"
                            } else {
                                "Not required on this Android version"
                            },
                        granted = snapshot.isGranted(PermissionKind.EXPORT_NOTIFICATIONS),
                        applicable = snapshot.notificationsApplicable,
                        onGrant = { onRequestPermission(PermissionKind.EXPORT_NOTIFICATIONS) },
                    )
                    PermissionHubStatusCard(
                        title = "Legacy Gallery Storage",
                        subtitle =
                            if (PermissionFlowController.isLegacyStorageApplicable(sdkInt)) {
                                "API 26–28 · save exported MP4 to Gallery"
                            } else {
                                "Not required on this Android version"
                            },
                        granted = snapshot.isGranted(PermissionKind.LEGACY_STORAGE),
                        applicable = snapshot.legacyStorageApplicable,
                        onGrant = { onRequestPermission(PermissionKind.LEGACY_STORAGE) },
                    )
                    PermissionHubInfoCard(
                        title = "Photo Picker & SAF",
                        body = "Active · Zero Broad Storage Access",
                        statusText = "Active",
                        statusColor = PermissionEmerald,
                    )
                    Text(
                        "Device & export restrictions",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    PermissionHubInfoCard(
                        title = "Media processing (API 35+)",
                        body =
                            if (sdkInt >= 35) {
                                "Foreground exports use the mediaProcessing service type."
                            } else {
                                "Not applicable below Android 15."
                            },
                        statusText = if (sdkInt >= 35) "Required" else "N/A",
                        statusColor = if (sdkInt >= 35) MaterialTheme.colorScheme.primary else StudioMuted,
                    )
                    PermissionHubInfoCard(
                        title = "Device capability profile",
                        body =
                            if (deviceProfile != null) {
                                "Tier ${deviceProfile.tier} · safe VRAM ${deviceProfile.safeVramBudgetMb} MB " +
                                    "· max HW decoders ${deviceProfile.maxHwDecoders}"
                            } else {
                                "Profile not yet probed on this device."
                            },
                        statusText = deviceProfile?.tier?.name ?: "Pending",
                        statusColor = if (deviceProfile != null) PermissionEmerald else StudioMuted,
                    )
                    PermissionHubInfoCard(
                        title = "OEM background restrictions",
                        body =
                            "Some vendors kill background exports. If an export stops while " +
                                "Kinetix3D is backgrounded, allow unrestricted battery use.",
                        statusText = "Check",
                        statusColor = StudioMuted,
                        actionLabel = "Open App Settings",
                        onAction = onOpenAppSettings,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { holder.showPermissionsHubState.value = false }) { Text("Done") }
            },
        )
    }
    // Non-destructive corrupt-project recovery banner.
    holder.export.corruptProjectNoticeState.value?.let { notice ->
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = 56.dp, start = 12.dp, end = 12.dp)
                    .background(ObsidianCard, RoundedCornerShape(10.dp))
                    .border(1.dp, KinetixAmber, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                notice,
                color = InkPrimary,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { holder.export.corruptProjectNoticeState.value = null }) { Text("Dismiss") }
        }
    }
    // Phase 5D preset manager: KPRS .kpreset SAF import/export + all 8 BuiltInTransitions.all.
    if (nodeGraph.showPresetManagerState.value) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(ObsidianPanel),
        ) {
            Column(modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(12.dp)) {
                PresetPackageManager(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    builtInPresets = com.kinetix3d.model.BuiltInTransitions.all,
                    pendingImportBytes = nodeGraph.pendingKpresetImportBytesState.value,
                    onApplyPreset = { bundle ->
                        nodeGraph.applyPreset(bundle.graph)
                        resolveFxTargetClipId(
                            holder.timeline.demoState,
                            holder.selectedClipIdState.value,
                            activeClipProvider(),
                        )?.let { clipId ->
                            holder.timeline.updateClipNodeGraph(clipId, bundle.graph, "Preset applied")
                        }
                    },
                    onExportPresetBytes = { bundle, bytes ->
                        nodeGraph.kpresetExportBytesState.value = bytes
                        nodeGraph.kpresetExportNameState.value = "${bundle.name}.kpreset"
                        media.launchKpresetExport(nodeGraph.kpresetExportNameState.value)
                    },
                    onRequestImportBytes = { media.launchKpresetImport() },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { holder.showPresetShareSheetState.value = true },
                        modifier =
                            Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = ObsidianCard,
                                contentColor = KinetixCyan,
                            ),
                    ) {
                        Text("Share / Import Card")
                    }
                    ObsidianIconButton(
                        icon = StudioIcons.Close,
                        contentDescription = "Close presets",
                        onClick = { nodeGraph.showPresetManagerState.value = false },
                        minTouchTarget = 48.dp,
                        tint = InkSecondary,
                    )
                }
            }
        }
    }
    PresetShareCardSheet(
        visible = holder.showPresetShareSheetState.value,
        graph = effectiveNodeGraph,
        onDismiss = { holder.showPresetShareSheetState.value = false },
        onImportPayload = { payload ->
            val importedGraph = PresetShareCardUiHelper.toNodeGraph(payload)
            nodeGraph.applyPreset(importedGraph)
            resolveFxTargetClipId(
                holder.timeline.demoState,
                holder.selectedClipIdState.value,
                activeClipProvider(),
            )?.let { clipId ->
                holder.timeline.updateClipNodeGraph(clipId, importedGraph, "Preset applied")
            }
            holder.showPresetShareSheetState.value = false
        },
        onTextInputOrModalActiveChange = { active ->
            holder.textInputFocusedRawState.value = active
        },
    )
    PrivacyComplianceSheet(
        visible = holder.showPrivacySheetState.value,
        onDismiss = { holder.showPrivacySheetState.value = false },
        onShareDiagnostics = onShareDiagnostics,
    )
    // TASK-007I-E §1: StarterTemplateGallerySheet is mounted as a
    // zero-recomposition leaf directly in KinetixStudioApp's root Box
    // (visibleState passed by reference), NOT here — reading
    // holder.showStarterTemplatesState.value in this host would recompose
    // the whole dialog host on every open/close.
    StudioOverlaySheets(
        holder = holder,
        exportStateFlow = exportStateFlow,
        layoutMode = layoutMode,
        activeSourcePathProvider = activeSourcePathProvider,
        rangeDurationUs = rangeDurationUs,
        effectiveNodeGraph = effectiveNodeGraph,
        deviceProfile = deviceProfile,
        activeClipProvider = activeClipProvider,
    )
}

// ---------------------------------------------------------------------------
// Overlay sheets hosted above the shell
// ---------------------------------------------------------------------------

@Composable
internal fun StudioOverlaySheets(
    holder: StudioStateHolder,
    exportStateFlow: StateFlow<ExportState>,
    layoutMode: StudioLayoutMode,
    activeSourcePathProvider: () -> String?,
    rangeDurationUs: Long,
    effectiveNodeGraph: NodeGraph,
    deviceProfile: DeviceCapabilityProfile?,
    activeClipProvider: () -> ScheduledClip? = { null },
) {
    val timeline = holder.timeline
    val nodeGraph = holder.nodeGraph
    val export = holder.export
    val media = holder.mediaImport
    val densityPxValue = LocalDensity.current.density

    // Phase 5D Layer-1 sheet: operator deep search (onTextInputOrModalActiveChange ->
    // hasModalDialog + isTextInputFocused so hardware Space/J/K/L never fire while searching).
    OperatorDeepSearchSheet(
        searchIndex = nodeGraph.operatorSearchIndex,
        visible = holder.showOperatorSearchState.value,
        onInsertOperator = { schemaId, modeId ->
            val newNodeId =
                nodeGraph.insertOperatorNode(
                    effectiveNodeGraph,
                    schemaId,
                    modeId,
                    densityPx = densityPxValue,
                )
            nodeGraph.selectedNodeStudioIdState.value = newNodeId
            resolveFxTargetClipId(
                holder.timeline.demoState,
                holder.selectedClipIdState.value,
                activeClipProvider(),
            )?.let { id ->
                nodeGraph.nodeStudioGraphState.value?.let { g ->
                    timeline.updateClipNodeGraph(id, g, "Node graph saved")
                }
            }
            holder.showOperatorSearchState.value = false
        },
        onDismiss = { holder.showOperatorSearchState.value = false },
        onTextInputOrModalActiveChange = { active ->
            holder.operatorSearchActiveState.value = active
        },
    )

    // Phase 6D: Export Studio sheet (collects exportStateFlow only in its leaves).
    // TASK-P0D §3.5: same snapshot-flush dispatchExport pipeline as Tab 2 quick export;
    // sheet stays open across Running -> Success (completion card), dismiss guarded inside.
    val exportSheetContext = LocalContext.current
    val exportAvailableBytes by
        produceState<Long?>(initialValue = null, exportSheetContext, export.showExportSheetState.value) {
            if (export.showExportSheetState.value) {
                value =
                    withContext(Dispatchers.IO) {
                        runCatching { android.os.StatFs(exportSheetContext.cacheDir.path).availableBytes }
                            .getOrDefault(Long.MAX_VALUE)
                    }
            }
        }
    val compForExport = timeline.demoState.activeComposition()
    ExportStudioSheet(
        exportStateFlow = exportStateFlow,
        onExport = { request ->
            export.snapshotContextProvider = { exportSheetContext }
            export.snapshotProjectProvider = { timeline.demoState }
            if (request.lowRamMode) export.lowRamDirectExportActiveState.value = true
            export.dispatchExport(request)
        },
        onCancel = { export.onCancelExport() },
        onOpen = { uri -> export.onOpenExport(uri) },
        onShare = { uri -> export.onShareExport(uri) },
        onDismiss = { export.showExportSheetState.value = false },
        visible = export.showExportSheetState.value,
        layoutMode = layoutMode,
        projectId = timeline.demoState.projectId,
        sourcePath = activeSourcePathProvider().orEmpty(),
        effects = nodeGraph.selectedEffectsState.value,
        durationUs = rangeDurationUs,
        width = export.exportWidthState.intValue,
        height = export.exportHeightState.intValue,
        fps = timeline.demoState.settings.fps,
        bitRate = export.exportBitRateState.intValue,
        isTier3 = deviceProfile?.tier == HardwareTier.TIER_3,
        inPointUs = compForExport.workAreaInUs ?: holder.inPointUsState.longValue,
        outPointUs = compForExport.workAreaOutUs ?: holder.outPointUsState.longValue,
        aspectPreset =
            CanvasAspectPreset.fromDimensions(
                export.exportWidthState.intValue,
                export.exportHeightState.intValue,
            ),
        availableBytes = exportAvailableBytes ?: Long.MAX_VALUE,
    )

    // Phase 6D: live GLSL editor sheet.
    LiveGlslEditorSheet(
        source = nodeGraph.glslDraftState.value,
        onSourceChange = { nodeGraph.glslDraftState.value = it },
        onApply = { source ->
            nodeGraph.applyGlslSource(effectiveNodeGraph, source)
            resolveFxTargetClipId(
                holder.timeline.demoState,
                holder.selectedClipIdState.value,
                activeClipProvider(),
            )?.let { id ->
                nodeGraph.nodeStudioGraphState.value?.let { g ->
                    timeline.updateClipNodeGraph(id, g, "Node graph saved")
                }
            }
        },
        onReset = { nodeGraph.glslDraftState.value = NodeGraphCoordinator.DEFAULT_GLSL_SNIPPET },
        onDismiss = { nodeGraph.showGlslEditorState.value = false },
        onTextInputOrModalActiveChange = { nodeGraph.glslEditorActiveState.value = it },
        visible = nodeGraph.showGlslEditorState.value,
        compileError = nodeGraph.glslCompileErrorState.value,
        layoutMode = layoutMode,
        recipes = BuiltinGlslRecipes.ALL.map { GlslRecipeUi(it.id, it.name, it.source) },
        validateGlsl = { src ->
            when (val result = GlslSandboxValidator.validate(src)) {
                is GlslValidationResult.Valid -> {
                    GlslValidationUi(
                        error = null,
                        params =
                            result.params.map {
                                GlslParamUi(it.name, it.glslType, it.defaultValue, it.min, it.max)
                            },
                    )
                }

                is GlslValidationResult.Invalid -> {
                    GlslValidationUi(
                        error =
                            result.errors.firstOrNull()?.let {
                                GlslCompileErrorUi(it.line, it.message)
                            },
                        params =
                            GlslSandboxValidator.extractParamAnnotations(src).map {
                                GlslParamUi(it.name, it.glslType, it.defaultValue, it.min, it.max)
                            },
                    )
                }
            }
        },
        onParamPreview = { name, values ->
            val glslNodeId =
                effectiveNodeGraph.nodes.values
                    .firstOrNull { it.schemaId == Stage3DAndSimSchemas.GLSL_SANDBOX_ID }
                    ?.nodeId
            if (glslNodeId != null) {
                nodeGraph.transientMutationManager.setBatch(
                    glslParamOverrides(glslNodeId, name, values),
                )
                holder.renderViewState.value?.setTransientOverrides(
                    nodeGraph.transientMutationManager.snapshot(),
                )
            }
        },
        onParamCommit = { name, values ->
            val glslNodeId =
                effectiveNodeGraph.nodes.values
                    .firstOrNull { it.schemaId == Stage3DAndSimSchemas.GLSL_SANDBOX_ID }
                    ?.nodeId
            if (glslNodeId != null) {
                nodeGraph.updateNodeParams(
                    effectiveNodeGraph,
                    glslNodeId,
                    glslParamChannels(name, values),
                )
                resolveFxTargetClipId(
                    holder.timeline.demoState,
                    holder.selectedClipIdState.value,
                    activeClipProvider(),
                )?.let { id ->
                    nodeGraph.nodeStudioGraphState.value?.let { g ->
                        timeline.updateClipNodeGraph(id, g, "GLSL param updated")
                    }
                }
                nodeGraph.transientMutationManager.clearAll()
                holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Debug automation (FLAG_DEBUGGABLE-gated test harness)
// ---------------------------------------------------------------------------

internal fun shouldAdoptImportedAspect(importMode: String?): Boolean = importMode != "overlay_v2"

internal fun isAudioMixerDebugAction(debugFx: String?): Boolean = debugFx == "audio_mixer"

internal fun resolveOverlayDebugEffects(existingEffects: List<String>): List<String> =
    existingEffects.filter { it.isNotBlank() && it != "composite" }.ifEmpty { listOf("composite") }

internal fun debugFxSchemaId(effectToken: String): String? =
    when (effectToken.trim().lowercase()) {
        "color" -> "kinetix.color-suite"
        "warp" -> "kinetix.warp"
        "glitch" -> "kinetix.glitch"
        "vectorify" -> "kinetix.vectorify"
        "keyer" -> "kinetix.keyer"
        "oscillate" -> "kinetix.oscillate"
        "optics" -> "kinetix.optics"
        "style" -> "kinetix.layer-style"
        "corner" -> "kinetix.corner-pin"
        "composite" -> "kinetix.composite"
        else -> null
    }

internal fun spliceDebugEffectsIntoClipGraph(
    existingGraph: NodeGraph,
    effects: List<String>,
): NodeGraph {
    var updated = existingGraph
    effects.forEachIndexed { index, effect ->
        val schemaId = debugFxSchemaId(effect) ?: return@forEachIndexed
        val alreadyPresent = updated.nodes.values.any { it.schemaId == schemaId }
        if (!alreadyPresent) {
            updated =
                NodeGraphTopologyHelper.insertOperatorAutoSplice(
                    graph = updated,
                    schemaId = schemaId,
                    modeId = null,
                    newNodeId = "debug_fx_${effect.trim().lowercase()}_${updated.nodes.size}_$index",
                )
        }
    }
    return updated
}

@Composable
internal fun StudioDebugAutomationEffect(
    holder: StudioStateHolder,
    debugAutomation: DebugAutomationConfig?,
    effectiveNodeGraph: NodeGraph,
    overlayClipProvider: () -> TimelineClipUi?,
    overlaySourcePathProvider: () -> String?,
) {
    val timeline = holder.timeline
    val media = holder.mediaImport
    val nodeGraph = holder.nodeGraph
    val export = holder.export
    val dbgAutomationContext = LocalContext.current
    LaunchedEffect(debugAutomation) {
        val cfg = debugAutomation ?: return@LaunchedEffect
        val importedAsset =
            cfg.importPath?.let { path ->
                media.importMediaFile(File(path), persistToPrefs = false)?.also { asset ->
                    if (!shouldAdoptImportedAspect(cfg.importMode)) {
                        // P0-B: V2 overlay PiP composite - never replaces V1 or mutates canvas aspect ratio
                        val priorEffects = nodeGraph.selectedEffectsState.value
                        val beforeIds =
                            timeline.demoState
                                .activeComposition()
                                .clips.keys
                        timeline.addOverlay(
                            playheadUs = holder.playheadUsState.longValue,
                            activeMediaPath = asset.uri,
                        )
                        val afterComp = timeline.demoState.activeComposition()
                        val newV2Id =
                            (afterComp.clips.keys - beforeIds).firstOrNull()
                                ?: afterComp.clips.values
                                    .lastOrNull {
                                        it.trackId != "V1" && (it.payload is VideoClipPayload || it.assetId != null)
                                    }?.clipId
                        if (newV2Id != null) {
                            val compositeGraph =
                                demoCompositeGraph(nodeGraph.compositeBlendModeState.intValue.toFloat())
                            timeline.updateClipNodeGraph(
                                newV2Id,
                                compositeGraph,
                                status = "V2 overlay composite attached",
                            )
                            syncNodeGraphFromClip(nodeGraph, compositeGraph)
                            // Preserve any non-composite FX (e.g., "color") already active before overlay_v2 attach
                            nodeGraph.selectedEffectsState.value = resolveOverlayDebugEffects(priorEffects)
                            timeline.selectedClipIdState.value = newV2Id
                        }
                    } else {
                        // P0-D: Primary V1 preview import + CanvasAspectPreset & 1080p export dimension adoption
                        media.selectAssetForPreview(asset, persistToPrefs = false, persistToStore = false)
                        val adoptedPreset =
                            when {
                                asset.height > asset.width && asset.width > 0 -> CanvasAspectPreset.RATIO_9_16
                                asset.width > 0 && asset.width == asset.height -> CanvasAspectPreset.RATIO_1_1
                                else -> CanvasAspectPreset.RATIO_16_9
                            }
                        val presets = exportResolutionPresetsFor(adoptedPreset)
                        val default1080p = presets.getOrNull(1) ?: presets.first()
                        // Adaptation: the contract's timeline.updateCanvasAspectPreset(adoptedPreset)
                        // has no counterpart in this codebase; the export dimensions carry the
                        // adopted preset exactly as P0-D shipped it.
                        export.exportWidthState.intValue = default1080p.width
                        export.exportHeightState.intValue = default1080p.height
                    }
                }
            }
        if (cfg.fullscreen) {
            holder.previewFullscreenState.value = true
        }
        if (cfg.autoPlay) {
            holder.playback.isPlayingState.value = true
        }
        if (cfg.openTrackpad) {
            holder.sidePanelTabState.intValue = TRACKPAD_TAB
            holder.lowerDeckTabState.intValue = LOWER_DECK_TRACKPAD
        }
        if (cfg.openGraphEditor) {
            if (holder.viewportOverlayModeState.value == ViewportOverlayMode.POLYGON_PEN) {
                holder.viewportOverlayModeState.value = ViewportOverlayMode.NONE
            }
            holder.sidePanelTabState.intValue = CURVE_TAB
            holder.lowerDeckTabState.intValue = LOWER_DECK_CURVE
        }
        if (cfg.enableOnionSkin) {
            holder.onionSkinEnabledState.value = true
            runCatching { Log.i("KinetixWorkflow", "event=viewport_toggle tool=onion_skin enabled=true") }
        }
        if (cfg.enablePolygonPen) {
            holder.showLandscapeFxDrawerState.value = false
            holder.viewportOverlayModeState.value = ViewportOverlayMode.POLYGON_PEN
        }
        // Phase 5D Node Studio workspace (clock stays hoisted across the swap)
        if (cfg.openNodeStudio) {
            holder.workspaceModeState.value = StudioWorkspaceMode.NODE_STUDIO
        }
        // Phase 5D operator deep search sheet
        if (cfg.openOperatorSearch) {
            holder.showOperatorSearchState.value = true
        }
        // Phase 5D A/B viewer split: switch workspace back to TIMELINE, show preview,
        // close any open modal/search sheet BEFORE enabling split so it is never occluded.
        if (cfg.enableViewerSplit) {
            holder.workspaceModeState.value = StudioWorkspaceMode.TIMELINE
            holder.previewVisibleState.value = true
            holder.previewFullscreenState.value = false
            holder.showOperatorSearchState.value = false
            holder.operatorSearchActiveState.value = false
            nodeGraph.showPresetManagerState.value = false
            holder.showShortcutsState.value = false
            holder.showSettingsState.value = false
            holder.showOssLicensesState.value = false
            holder.showProjectsState.value = false
            holder.showMediaState.value = false
            holder.showMarkersState.value = false
            holder.showEqState.value = false
            holder.showPortraitSheetState.value = false
            holder.tagAssetIdState.value = null
            holder.precisionPillActiveState.value = false
            // mutually exclusive with pen/loupe
            if (holder.viewportOverlayModeState.value == ViewportOverlayMode.POLYGON_PEN) {
                holder.viewportOverlayModeState.value = ViewportOverlayMode.NONE
            }
            holder.loupeActiveState.value = false
            holder.renderViewState.value?.setLoupeSpec(LoupeSpec())
            holder.compareNodeIdState.value =
                holder.compareNodeIdState.value
                    ?: effectiveNodeGraph.nodes.keys.firstOrNull { it != effectiveNodeGraph.outputNodeId }
            holder.viewportOverlayModeState.value = ViewportOverlayMode.VIEWER_SPLIT
            runCatching { Log.i("KinetixWorkflow", "event=viewport_toggle tool=ab_split enabled=true") }
            holder.renderViewState.value?.setViewerSplit(
                compareNodeId =
                    holder.compareNodeIdState.value ?: effectiveNodeGraph.nodes.keys.firstOrNull {
                        it != effectiveNodeGraph.outputNodeId
                    },
                splitFraction = holder.splitFractionState.floatValue,
            )
        }
        // Phase 6D: export studio sheet
        if (cfg.openExportSheet) {
            export.showExportSheetState.value = true
        }
        // Phase 6D: 3D stage preview must never be occluded by a modal/workspace swap.
        if (cfg.openStage3D) {
            export.showExportSheetState.value = false
            nodeGraph.showGlslEditorState.value = false
            holder.workspaceModeState.value = StudioWorkspaceMode.TIMELINE
            holder.previewVisibleState.value = true
            val g = effectiveNodeGraph
            if (g.nodes.values.none { it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID }) {
                val stageId = "stage3d-preview"
                val inputId = g.nodes[NodeSchemaIds.GROUP_INPUT]?.nodeId
                val outputId = g.nodes[NodeSchemaIds.GROUP_OUTPUT]?.nodeId
                var nodes =
                    g.nodes.put(
                        stageId,
                        GraphNode(
                            nodeId = stageId,
                            schemaId = Stage3DAndSimSchemas.STAGE3D_ID,
                            inputs =
                                if (inputId != null) {
                                    persistentMapOf("clipSource" to NodeInput.FromNode(inputId))
                                } else {
                                    persistentMapOf()
                                },
                        ),
                    )
                if (outputId != null) {
                    val outNode = nodes.getValue(outputId)
                    nodes =
                        nodes.put(
                            outputId,
                            outNode.copy(inputs = outNode.inputs.put("clipSource", NodeInput.FromNode(stageId))),
                        )
                }
                // TASK-P0D §2.4: chain WBOIT Particles3D after Stage3D so the capture
                // exercises Filament alpha-over + WBOIT particles over live video.
                val particlesId = "particles3d-preview"
                if (nodes.values.none { it.schemaId == Stage3DAndSimSchemas.PARTICLES3D_ID }) {
                    var pNodes =
                        nodes.put(
                            particlesId,
                            GraphNode(
                                nodeId = particlesId,
                                schemaId = Stage3DAndSimSchemas.PARTICLES3D_ID,
                                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(stageId)),
                                params =
                                    persistentMapOf(
                                        "transparencyMode" to ParamChannel.constant(2f),
                                        "wboitEnabled" to ParamChannel.constant(1f),
                                        "count" to ParamChannel.constant(1_000f),
                                        "exportCount" to ParamChannel.constant(2_000f),
                                    ),
                            ),
                        )
                    if (outputId != null) {
                        val outNode2 = pNodes.getValue(outputId)
                        pNodes =
                            pNodes.put(
                                outputId,
                                outNode2.copy(
                                    inputs = outNode2.inputs.put("clipSource", NodeInput.FromNode(particlesId)),
                                ),
                            )
                    }
                    nodes = pNodes
                }
                nodeGraph.nodeStudioGraphState.value = g.copy(nodes = nodes)
            }
            holder.viewportOverlayModeState.value = ViewportOverlayMode.STAGE_3D_CAMERA
        }
        // Phase 6D: live GLSL editor (export sheet closes first).
        if (cfg.openGlslEditor) {
            export.showExportSheetState.value = false
            nodeGraph.showGlslEditorState.value = true
        }
        // TASK-006F: deterministic paused-frame debug extras (Gate B). Forced last
        // so it always wins over autoplay: exact pts + exact FX selection.
        if (isAudioMixerDebugAction(cfg.debugFx)) {
            export.showExportSheetState.value = false
            holder.showEqState.value = true
            runCatching { Log.i("KinetixWorkflow", "event=audio_mixer_open") }
        } else if (cfg.debugFx != null || cfg.seekUs >= 0L) {
            holder.playback.isPlayingState.value = false
            holder.playback.onPlayheadChange(cfg.seekUs.takeIf { it >= 0L } ?: 2_000_000L)
            cfg.debugFx?.let { fx ->
                val requestedEffects =
                    if (fx == "clean") {
                        emptyList()
                    } else {
                        fx.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    }
                val selectedClipId = timeline.selectedClipIdState.value
                val existingClipGraph =
                    selectedClipId?.let {
                        timeline.demoState
                            .activeComposition()
                            .clips[it]
                            ?.nodeGraph
                    }
                if (
                    selectedClipId != null &&
                    existingClipGraph != null &&
                    existingClipGraph.nodes.containsKey(existingClipGraph.outputNodeId) &&
                    StudioClipboardHelper.countEffects(existingClipGraph) > 0 &&
                    requestedEffects.isNotEmpty()
                ) {
                    val updatedGraph = spliceDebugEffectsIntoClipGraph(existingClipGraph, requestedEffects)
                    timeline.updateClipNodeGraph(
                        clipId = selectedClipId,
                        updatedGraph = updatedGraph,
                        status = "Debug FX ${cfg.debugFx}",
                    )
                    syncNodeGraphFromClip(nodeGraph, updatedGraph)
                } else {
                    nodeGraph.nodeStudioGraphState.value = null
                    nodeGraph.selectedEffectsState.value = requestedEffects
                }
            }
        }
        if (cfg.exportInUs >= 0L && cfg.exportOutUs > cfg.exportInUs) {
            holder.inPointUsState.longValue = cfg.exportInUs
            holder.outPointUsState.longValue = cfg.exportOutUs
            val sourceUri = importedAsset?.uri ?: media.activeMediaPathState.value
            val activeOverlayClip = overlayClipProvider()
            val resolvedOverlayPath =
                if (activeOverlayClip != null || nodeGraph.selectedEffectsState.value == listOf("composite")) {
                    overlaySourcePathProvider()
                } else {
                    null
                }
            val resolvedOverlayPtsOffsetUs =
                if (resolvedOverlayPath != null) {
                    activeOverlayClip?.let { it.sourceInUs - it.startUs } ?: 0L
                } else {
                    0L
                }
            if (sourceUri != null) {
                val dbgContext = dbgAutomationContext
                export.snapshotContextProvider = { dbgContext }
                export.snapshotProjectProvider = { holder.timeline.demoState }
                export.dispatchExport(
                    export.buildExportRequest(
                        sourcePath = sourceUri,
                        startUs = cfg.exportInUs,
                        durationUs = cfg.exportOutUs - cfg.exportInUs,
                        width = export.exportWidthState.intValue,
                        height = export.exportHeightState.intValue,
                        fps = timeline.demoState.settings.fps,
                        effects = nodeGraph.selectedEffectsState.value,
                        overlayPath = resolvedOverlayPath,
                        overlayPtsOffsetUs = resolvedOverlayPtsOffsetUs,
                        bitRate = export.exportBitRateState.intValue,
                        format =
                            cfg.exportFormat
                                ?.let { name -> runCatching { ExportFormat.valueOf(name) }.getOrNull() }
                                ?: ExportFormat.MP4_H264,
                    ),
                )
                if (cfg.cancelAfterMs > 0L) {
                    delay(cfg.cancelAfterMs)
                    export.onCancelExport()
                }
            }
        }
    }
}

/** Hardware keyboard shortcuts for the studio shell (extracted from the root). */
internal fun Modifier.studioKeyboardShortcuts(
    holder: StudioStateHolder,
    isTextInputFocused: Boolean,
    durationUsProvider: () -> Long,
    // TASK-008C §4.2: permission guide visibility without a root recomposition
    // (the .value read happens only inside the key-event lambda below).
    permissionGuideVisible: () -> Boolean = { false },
    // TASK-009A §1.4: Key.D runs real audio extraction (legacy detach by default
    // keeps every existing caller source-compatible).
    onExtractAudio: (String) -> Unit = { holder.timeline.detachAudio(it) },
): Modifier {
    val timeline = holder.timeline
    return onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val hasModalDialog =
            holder.tagAssetIdState.value != null ||
                holder.showSettingsState.value ||
                holder.showProjectsState.value ||
                holder.showMediaState.value ||
                holder.showMarkersState.value ||
                holder.showShortcutsState.value ||
                holder.showEqState.value ||
                holder.showPortraitSheetState.value ||
                holder.precisionPillActiveState.value ||
                // Phase 5D: operator search sheet + preset manager suppress hw keys
                holder.showOperatorSearchState.value ||
                holder.operatorSearchActiveState.value ||
                holder.nodeGraph.showPresetManagerState.value ||
                // Phase 6D: export studio + live GLSL editor
                holder.export.showExportSheetState.value ||
                holder.nodeGraph.showGlslEditorState.value ||
                // Phase 7B: preset share card + privacy sheets
                holder.showPresetShareSheetState.value ||
                holder.showPrivacySheetState.value ||
                // Phase 7H: cold-start starter templates gallery
                holder.showStarterTemplatesState.value ||
                // TASK-008C: permissions hub + permission guide overlay
                holder.showPermissionsHubState.value ||
                holder.showOssLicensesState.value ||
                permissionGuideVisible()
        if (isTextInputFocused || hasModalDialog) {
            return@onPreviewKeyEvent false
        }
        val stepFrameUs = frameDurationUs(timeline.demoState.settings.fps)
        if ((event.isCtrlPressed || event.isMetaPressed) && event.key == Key.Z) {
            if (event.isShiftPressed) timeline.redo() else timeline.undo()
            return@onPreviewKeyEvent true
        }
        if ((event.isCtrlPressed || event.isMetaPressed) && event.key == Key.Y) {
            timeline.redo()
            return@onPreviewKeyEvent true
        }
        when (event.key) {
            Key.B -> {
                if (event.isShiftPressed) {
                    timeline.splitAll(holder.playheadUsState.longValue)
                } else {
                    holder.selectedClipIdState.value?.let {
                        timeline.splitClip(it, holder.playheadUsState.longValue)
                    } ?: timeline.splitAll(holder.playheadUsState.longValue)
                }
                true
            }

            Key.J -> {
                holder.playback.isPlayingState.value = false
                holder.playback.onPlayheadChange(
                    (holder.playheadUsState.longValue - stepFrameUs).coerceAtLeast(0L),
                )
                true
            }

            Key.K -> {
                holder.playback.isPlayingState.value = false
                true
            }

            Key.L -> {
                if (!holder.playback.isPlayingState.value) {
                    holder.playback.isPlayingState.value = true
                } else {
                    holder.playback.onPlayheadChange(
                        (holder.playheadUsState.longValue + stepFrameUs).coerceAtMost(durationUsProvider()),
                    )
                }
                true
            }

            Key.M -> {
                timeline.addMarker(holder.playheadUsState.longValue)
                true
            }

            Key.C -> {
                timeline.cycleClip()
                true
            }

            Key.S -> {
                if (event.isShiftPressed) {
                    timeline.splitAll(holder.playheadUsState.longValue)
                } else {
                    holder.selectedClipIdState.value?.let {
                        timeline.splitClip(it, holder.playheadUsState.longValue)
                    }
                }
                true
            }

            Key.R -> {
                holder.selectedClipIdState.value?.let {
                    timeline.rippleTrim(
                        it,
                        KEY_SEEK_STEP_US,
                    )
                }
                true
            }

            Key.D -> {
                holder.selectedClipIdState.value?.let(onExtractAudio)
                true
            }

            Key.Comma -> {
                holder.selectedClipIdState.value?.let {
                    timeline.slipClip(
                        it,
                        -KEY_SEEK_STEP_US,
                    )
                }
                true
            }

            Key.Period -> {
                holder.selectedClipIdState.value?.let {
                    timeline.slipClip(
                        it,
                        KEY_SEEK_STEP_US,
                    )
                }
                true
            }

            Key.Semicolon -> {
                holder.selectedClipIdState.value?.let {
                    timeline.slideClip(
                        it,
                        -KEY_SEEK_STEP_US,
                    )
                }
                true
            }

            Key.Apostrophe -> {
                holder.selectedClipIdState.value?.let {
                    timeline.slideClip(
                        it,
                        KEY_SEEK_STEP_US,
                    )
                }
                true
            }

            Key.I -> {
                holder.inPointUsState.longValue = holder.playheadUsState.longValue
                true
            }

            Key.O -> {
                holder.outPointUsState.longValue = holder.playheadUsState.longValue
                true
            }

            Key.Delete, Key.Backspace -> {
                holder.selectedClipIdState.value?.let {
                    timeline.deleteClip(
                        it,
                        ripple = holder.rippleModeState.value,
                        syncAllTracks = holder.syncLockState.value,
                    )
                }
                true
            }

            Key.Spacebar -> {
                holder.playback.isPlayingState.value = !holder.playback.isPlayingState.value
                true
            }

            Key.MoveHome -> {
                holder.playback.onPlayheadChange(0L)
                true
            }

            Key.DirectionLeft -> {
                when {
                    event.isShiftPressed -> {
                        timeline.moveSelected(-KEY_SEEK_STEP_US)
                    }

                    event.isCtrlPressed || event.isMetaPressed -> {
                        holder.playback.onPlayheadChange(
                            (holder.playheadUsState.longValue - KEY_SEEK_STEP_US).coerceAtLeast(0L),
                        )
                    }

                    !holder.playback.isPlayingState.value -> {
                        holder.playback.onPlayheadChange(
                            (holder.playheadUsState.longValue - stepFrameUs).coerceAtLeast(0L),
                        )
                    }

                    else -> {
                        holder.playback.onPlayheadChange(
                            (holder.playheadUsState.longValue - KEY_SEEK_STEP_US).coerceAtLeast(0L),
                        )
                    }
                }
                true
            }

            Key.DirectionRight -> {
                when {
                    event.isShiftPressed -> {
                        timeline.moveSelected(KEY_SEEK_STEP_US)
                    }

                    event.isCtrlPressed || event.isMetaPressed -> {
                        holder.playback.onPlayheadChange(
                            (holder.playheadUsState.longValue + KEY_SEEK_STEP_US)
                                .coerceAtMost(durationUsProvider()),
                        )
                    }

                    !holder.playback.isPlayingState.value -> {
                        holder.playback.onPlayheadChange(
                            (holder.playheadUsState.longValue + stepFrameUs)
                                .coerceAtMost(durationUsProvider()),
                        )
                    }

                    else -> {
                        holder.playback.onPlayheadChange(
                            (holder.playheadUsState.longValue + KEY_SEEK_STEP_US)
                                .coerceAtMost(durationUsProvider()),
                        )
                    }
                }
                true
            }

            else -> {
                false
            }
        }
    }
}

// ---------------------------------------------------------------------------
// TASK-008C §4: Permissions & Restrictions hub components
// ---------------------------------------------------------------------------

@Composable
private fun PermissionStatusPill(
    text: String,
    color: Color,
) {
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(color.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun PermissionCompactStatusRow(snapshot: PermissionSnapshot) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "Permissions",
            color = StudioMuted,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
        )
        PermissionStatusPill(
            text =
                if (snapshot.isGranted(PermissionKind.EXPORT_NOTIFICATIONS)) {
                    "Notifications OK"
                } else {
                    "Notifications off"
                },
            color =
                if (snapshot.isGranted(PermissionKind.EXPORT_NOTIFICATIONS)) {
                    PermissionEmerald
                } else {
                    KinetixAmber
                },
        )
        PermissionStatusPill(
            text =
                if (snapshot.isGranted(PermissionKind.LEGACY_STORAGE)) {
                    "Storage OK"
                } else {
                    "Storage off"
                },
            color =
                if (snapshot.isGranted(PermissionKind.LEGACY_STORAGE)) {
                    PermissionEmerald
                } else {
                    KinetixAmber
                },
        )
    }
}

@Composable
private fun PermissionHubStatusCard(
    title: String,
    subtitle: String,
    granted: Boolean,
    applicable: Boolean,
    onGrant: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            PermissionStatusPill(
                text =
                    when {
                        !applicable -> "N/A"
                        granted -> "Granted"
                        else -> "Not granted"
                    },
                color =
                    when {
                        !applicable -> StudioMuted
                        granted -> PermissionEmerald
                        else -> KinetixAmber
                    },
            )
        }
        Text(
            text = subtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
        )
        if (applicable && !granted) {
            TextButton(
                onClick = onGrant,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Grant", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun PermissionHubInfoCard(
    title: String,
    body: String,
    statusText: String,
    statusColor: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            PermissionStatusPill(text = statusText, color = statusColor)
        }
        Text(
            text = body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
        )
        if (actionLabel != null && onAction != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(actionLabel, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
