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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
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

internal fun probeRustAbi(): String =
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
    beatDetectionScope: CoroutineScope? = null,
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
                        BeatDetectionCard(holder = holder, beatDetectionScope = beatDetectionScope)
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
                        BeatDetectionCard(holder = holder, beatDetectionScope = beatDetectionScope)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BeatDetectionCard(
    holder: StudioStateHolder,
    beatDetectionScope: CoroutineScope? = null,
) {
    val fallbackScope = rememberCoroutineScope()
    val effectiveScope = beatDetectionScope ?: fallbackScope
    val context = LocalContext.current
    val isDetecting = holder.isDetectingBeatsState.value
    val bpm = holder.detectedBpmState.value
    val tnumStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Beat Detection",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
        )
        Button(
            onClick = { holder.launchBeatDetection(effectiveScope, context) },
            enabled = !isDetecting,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Detect audio beats" }
                    .testTag("btn_detect_beats"),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = ObsidianCard,
                    contentColor = KinetixCyan,
                ),
        ) {
            Text(
                when {
                    isDetecting -> "Detecting\u2026"
                    bpm > 0f -> "Detect Beats (${bpm.toInt()} BPM)"
                    else -> "Detect Beats"
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = tnumStyle,
            )
        }
        if (isDetecting) {
            Button(
                onClick = { holder.cancelBeatDetection() },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "Cancel beat detection" }
                        .testTag("btn_cancel_beat_detect"),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = ObsidianCard,
                        contentColor = KinetixCyan,
                    ),
            ) {
                Text(
                    "Cancel",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Slider(
            value = holder.beatSensitivityState.floatValue,
            onValueChange = { holder.beatSensitivityState.floatValue = it },
            valueRange = 0f..1f,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Beat detection sensitivity" }
                    .testTag("slider_beat_sensitivity"),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val showBeats = holder.showBeatMarkersState.value
            Button(
                onClick = { holder.showBeatMarkersState.value = !showBeats },
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(showBeats)
                            stateDescription = if (showBeats) "Shown" else "Hidden"
                        }.testTag("chip_toggle_beat_markers"),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = ObsidianCard,
                        contentColor = KinetixCyan,
                    ),
            ) {
                Text(
                    if (showBeats) "Beats Shown" else "Beats Hidden",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val snapEnabled = holder.beatSnapEnabledState.value
            Button(
                onClick = { holder.beatSnapEnabledState.value = !snapEnabled },
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(snapEnabled)
                            stateDescription = if (snapEnabled) "Enabled" else "Disabled"
                        }.testTag("chip_toggle_beat_snap"),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = ObsidianCard,
                        contentColor = KinetixCyan,
                    ),
            ) {
                Text(
                    "Snap to Beats",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = {
                    holder.beatMarkersUsState.value = emptyList()
                    holder.detectedBpmState.value = 0f
                    holder.beatDetectStatusMessageState.value = "Beats cleared"
                },
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "Clear beats" }
                        .testTag("chip_clear_beats"),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = ObsidianCard,
                        contentColor = KinetixCyan,
                    ),
            ) {
                Text(
                    "Clear Beats",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val statusMessage = holder.beatDetectStatusMessageState.value
        if (statusMessage.isNotEmpty()) {
            Text(
                statusMessage,
                fontSize = 11.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
