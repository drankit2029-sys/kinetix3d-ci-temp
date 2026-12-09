/*
 * Kinetix3D Studio — composition root.
 *
 * The god-file is decomposed into:
 *   - state/StudioStateHolder + 5 coordinators (playback, timeline edit, media
 *     import, node graph, export) owning all UI state and non-composable logic
 *   - StudioDialogs.kt (Obsidian sheets/panels/dialogs)
 *   - StudioViewportContainer.kt (Layer-1 preview + Layer-2 fullscreen exit)
 *
 * KinetixRecomp == 0 invariant: playheadUsState is non-delegated and is never
 * read in this file's root composition body; leaf scopes read it through
 * provider lambdas only.
 */

package com.kinetix3d.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.kinetix3d.media.AllIntraProxyWorker
import com.kinetix3d.media.AudioPlayback
import com.kinetix3d.media.DecoderPoolManager
import com.kinetix3d.media.MediaSourcePathValidator
import com.kinetix3d.media.MediaSourceValidation
import com.kinetix3d.media.ScheduledClip
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.DirtyRenderLock
import com.kinetix3d.model.GpuCodecQuirks
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.VideoMime
import com.kinetix3d.model.displayName
import com.kinetix3d.platform.api.PlatformApi
import com.kinetix3d.platform.project.LoadResult
import com.kinetix3d.platform.project.ProjectStore
import com.kinetix3d.platform.project.ProjectSummary
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.LoupeSpec
import com.kinetix3d.render.OnionSkinConfig
import com.kinetix3d.render.demoClipGraph
import com.kinetix3d.render.demoCompositeGraph
import com.kinetix3d.render.demoEffectsGraph
import com.kinetix3d.render.demoKernelGraph
import com.kinetix3d.ui.state.StudioStateHolder
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixTheme
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.StudioIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal val StudioBackground = ObsidianCanvas
internal val StudioAccent = KinetixCyan
internal val StudioMuted = InkSecondary
internal val StudioText = InkPrimary
internal val StudioWarning = com.kinetix3d.ui.theme.KinetixAmber

private const val EXPORT_DEMO_US = 3_000_000L

/** Shared idle flow for previews / callers that do not export. */
private val IdleExportStateFlow: StateFlow<ExportState> = MutableStateFlow(ExportState.Idle)

data class DebugAutomationConfig(
    val importPath: String? = null,
    val autoPlay: Boolean = false,
    val fullscreen: Boolean = false,
    val exportInUs: Long = -1L,
    val exportOutUs: Long = -1L,
    val cancelAfterMs: Long = -1L,
    val openTrackpad: Boolean = false,
    val openGraphEditor: Boolean = false,
    val enableOnionSkin: Boolean = false,
    val enablePolygonPen: Boolean = false,
    // Phase 5D (3 unique = false defaults, zero collision with existing keys)
    val openNodeStudio: Boolean = false,
    val openOperatorSearch: Boolean = false,
    val enableViewerSplit: Boolean = false,
    // Phase 6D (4 unique FLAG_DEBUGGABLE-gated snake-case extras)
    val openExportSheet: Boolean = false,
    val openStage3D: Boolean = false,
    val openGlslEditor: Boolean = false,
    val exportFormat: String? = null,
    // TASK-006F deterministic paused-frame extras (Gate B)
    val debugFx: String? = null,
    val seekUs: Long = -1L,
    // TASK-008E P0-1/P0-4: real SAF content:// import path for Gate 2 (debuggable only).
    val importUri: String? = null,
    val nonce: Long = System.nanoTime(),
)

/** FX-sheet selection policy: picking an FX always exits the Node Studio override. */
internal data class FxSheetSelection(
    val nodeStudioGraph: NodeGraph?,
    val selectedEffects: List<String>,
)

internal fun applyFxSheetSelection(
    nodeStudioGraph: NodeGraph?,
    effects: List<String>,
): FxSheetSelection = FxSheetSelection(nodeStudioGraph = null, selectedEffects = effects)

/** Node Studio graph wins only while it is non-null; the FX sheet clears it. */
internal fun resolveEffectiveNodeGraph(
    nodeStudioGraph: NodeGraph?,
    demoGraph: NodeGraph,
): NodeGraph = nodeStudioGraph ?: demoGraph

/** Demo media lookup exposed to :app without leaking the engine-render dependency. */
fun demoMediaPath(context: Context): String? =
    if (KinetixRenderView.allowTestFixtureAutoload) KinetixRenderView.findTestMedia(context) else null

/**
 * TASK-008E P0-1: lets :app (which does not depend on :engine-render) opt the
 * preview into leftover test-fixture autoload strictly for debuggable runs.
 */
fun setTestFixtureAutoloadAllowed(allowed: Boolean) {
    KinetixRenderView.allowTestFixtureAutoload = allowed
}

@Composable
fun KinetixStudioApp(
    deviceProfile: DeviceCapabilityProfile? = null,
    renderGuard: DirtyRenderLock.Inspection? = null,
    projectStore: ProjectStore? = null,
    platformApi: PlatformApi? = null,
    mediaPath: String? = null,
    exportStateFlow: StateFlow<ExportState> = IdleExportStateFlow,
    onExport: (ExportRequest) -> Unit = {},
    onCancelExport: () -> Unit = {},
    onOpenExport: (String) -> Unit = {},
    onShareExport: (String) -> Unit = {},
    projects: List<ProjectSummary> = emptyList(),
    onOpenProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
    decoderPool: com.kinetix3d.media.DecoderPool? = null,
    onRegisterRenderView: (KinetixRenderView) -> Unit = {},
    onUnregisterRenderView: (KinetixRenderView) -> Unit = {},
    onRegisterProxyWorker: (AllIntraProxyWorker) -> Unit = {},
    onUnregisterProxyWorker: (AllIntraProxyWorker) -> Unit = {},
    canStartProxy: () -> Boolean = { true },
    debugAutomation: DebugAutomationConfig? = null,
    quirks: GpuCodecQuirks = GpuCodecQuirks(),
    onShareDiagnostics: () -> Unit = {},
    // TASK-008C §4.1: defaulted permission plumbing (100% source-compatible).
    // Both states are passed BY REFERENCE; this root body never reads .value.
    permissionGuideState: State<PermissionGuideState>? = null,
    permissionSnapshotState: State<PermissionSnapshot>? = null,
    onAllowPermission: (PermissionKind) -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onDismissPermissionGuide: (PermissionKind, Boolean) -> Unit = { _, _ -> },
    onRequestPermission: (PermissionKind) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("kinetix", Context.MODE_PRIVATE) }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val holder =
        remember {
            StudioStateHolder(
                initialMediaPath = null,
            )
        }
    val playback = holder.playback
    val timeline = holder.timeline
    val media = holder.mediaImport
    val nodeGraph = holder.nodeGraph
    val export = holder.export
    val playheadUsState = holder.playheadUsState
    // TASK-008C §4.1: resolved by-reference permission states (never read here).
    val permissionGuide = permissionGuideState ?: remember { mutableStateOf(PermissionGuideState.Hidden) }
    val permissionSnapshot = permissionSnapshotState ?: remember { mutableStateOf(PermissionSnapshot.allGranted()) }

    // ---- State aliases (the state itself lives in the holder/coordinators) ----
    var demoState by timeline.demoStateState
    val selectedEffectsState = nodeGraph.selectedEffectsState
    val compositeBlendModeState = nodeGraph.compositeBlendModeState
    var previewFullscreen by holder.previewFullscreenState
    var focusMode by holder.focusModeState
    var glslEditorActive by nodeGraph.glslEditorActiveState
    var importedGlbUri by media.importedGlbUriState
    var lowRamDirectExportActive by export.lowRamDirectExportActiveState
    val rootCoordsHolder = holder.rootCoordsHolder
    var proxyBySource by media.proxyBySourceState
    var proxyWorker by media.proxyWorkerState
    var isPlaying by playback.isPlayingState
    var persistenceStatus by holder.persistenceStatusState
    var thumbnailsByPath by media.thumbnailsByPathState
    var waveformsByPath by media.waveformsByPathState
    var mediaError by media.mediaErrorState
    var inPointUs by holder.inPointUsState
    var outPointUs by holder.outPointUsState
    var precisionPillActive by holder.precisionPillActiveState
    var textInputFocusedRaw by holder.textInputFocusedRawState
    val workspaceModeState = holder.workspaceModeState
    var compareNodeId by holder.compareNodeIdState
    var showOperatorSearch by holder.showOperatorSearchState
    var operatorSearchActive by holder.operatorSearchActiveState
    var pendingKpresetImportBytes by nodeGraph.pendingKpresetImportBytesState
    var kpresetExportBytes by nodeGraph.kpresetExportBytesState
    var selectedNodeStudioId by nodeGraph.selectedNodeStudioIdState
    var exportWidth by export.exportWidthState
    var muted by playback.mutedState
    var eqLowDb by holder.eqLowDbState
    var eqMidDb by holder.eqMidDbState
    var eqHighDb by holder.eqHighDbState
    var audioPlayback by playback.audioPlaybackState
    var renderView by holder.renderViewState
    var activeMediaPath by media.activeMediaPathState

    BackHandler(enabled = previewFullscreen) { previewFullscreen = false }

    val isPhoneFormFactor =
        classifyStudioLayout(configuration.screenWidthDp, configuration.screenHeightDp) in
            setOf(StudioLayoutMode.COMPACT_PORTRAIT, StudioLayoutMode.COMPACT_LANDSCAPE)
    val imeVisible = isPhoneFormFactor && WindowInsets.ime.getBottom(density) > 0

    val isTextInputFocused by remember {
        derivedStateOf {
            textInputFocusedRaw ||
                precisionPillActive ||
                operatorSearchActive ||
                showOperatorSearch ||
                glslEditorActive
        }
    }

    // ---- Derived timeline/preview values ----
    val demoGraph =
        remember(selectedEffectsState.value, compositeBlendModeState.intValue) {
            when {
                selectedEffectsState.value.isEmpty() -> {
                    demoClipGraph()
                }

                selectedEffectsState.value == listOf("color") -> {
                    demoEffectsGraph()
                }

                selectedEffectsState.value == listOf("composite") -> {
                    demoCompositeGraph(compositeBlendModeState.intValue.toFloat())
                }

                else -> {
                    demoKernelGraph(selectedEffectsState.value)
                }
            }
        }
    val mediaNames =
        remember(demoState.mediaPool) {
            demoState.mediaPool.values.associate { it.assetId to it.displayName() }
        }
    val assetPaths =
        remember(demoState.mediaPool) {
            demoState.mediaPool.values.associate { it.assetId to it.uri }
        }
    val timelineProject =
        remember(demoState, mediaNames) {
            demoState.activeComposition().toTimelineProjectUi(mediaNames)
        }
    val hasRange = outPointUs > inPointUs
    val rangeStartUs = if (hasRange) inPointUs else 0L
    val rangeEndUs =
        if (hasRange) {
            outPointUs
        } else {
            minOf(demoState.activeComposition().durationUs(), EXPORT_DEMO_US)
        }
    val rangeDurationUs = (rangeEndUs - rangeStartUs).coerceAtLeast(1L)
    val settings = demoState.settings
    val previewScale = if (settings.height >= 2160) 0.25f else 0.5f
    val scheduledClips =
        remember(timelineProject, activeMediaPath, assetPaths) {
            timelineProject.tracks
                .mapIndexedNotNull { index, track ->
                    if (track.type != "VIDEO") {
                        null
                    } else {
                        // TASK-007I-C §1.1: only base VideoClipPayload clips
                        // (isVideo) are scheduled; V2 text/overlay clips such
                        // as "Title" must never flip the active decoder clip.
                        track.clips.filter { it.isVideo }.map { clip ->
                            com.kinetix3d.media.ScheduledClip(
                                clipId = clip.id,
                                trackId = track.name,
                                startUs = clip.startUs,
                                endUs = clip.startUs + clip.durationUs,
                                sourcePath =
                                    clip.assetId?.let { assetPaths[it] }
                                        ?: activeMediaPath.orEmpty(),
                                priority = timelineProject.tracks.size - index,
                            )
                        }
                    }
                }.flatten()
        }
    val playheadUsProvider: () -> Long = { playheadUsState.longValue }
    val audioPositionUsProvider: () -> Long? = {
        playback.audioPositionUs(audioPlayback)
    }
    val currentPlayheadUsProvider by rememberUpdatedState(playheadUsProvider)
    val currentAudioPositionUsProvider by rememberUpdatedState(audioPositionUsProvider)
    val decoderPoolManager = remember { DecoderPoolManager(maxDecoders = 4) }
    // TASK-007I-C §1.2: playhead-derived values stay behind State objects and
    // are NEVER read (no `by` delegation, no `.value`) in this root body, so a
    // V2 overlay boundary crossing cannot recompose KinetixStudioApp
    // (recomp_KinetixStudioApp_count == 0). Leaf consumers read them through
    // the provider lambdas below or StudioRenderViewEffects snapshotFlows.
    val activeClipState =
        remember(scheduledClips) {
            derivedStateOf {
                decoderPoolManager.activeClip(playheadUsState.longValue, scheduledClips)
            }
        }
    val originalSourcePathState =
        remember(activeClipState) {
            derivedStateOf {
                activeClipState.value?.sourcePath?.takeIf { it.isNotBlank() }
                    ?: media.activeMediaPathState.value
            }
        }
    // Each clip resolves its own proxy; a proxy for one asset must never be
    // applied to a different clip on the timeline.
    val activeSourcePathState =
        remember(originalSourcePathState) {
            derivedStateOf {
                val originalPath = originalSourcePathState.value
                originalPath?.let { media.verifiedProxyBySourceState.value[it] } ?: originalPath
            }
        }
    val overlayClipState =
        remember(timelineProject) {
            derivedStateOf {
                val v2OverlayTrack =
                    timelineProject.tracks.firstOrNull { it.name == "V2" && it.type == "VIDEO" }
                v2OverlayTrack?.clips?.firstOrNull {
                    playheadUsState.longValue >= it.startUs &&
                        playheadUsState.longValue < it.startUs + it.durationUs
                }
            }
        }
    val overlaySourcePathState =
        remember(overlayClipState, assetPaths) {
            derivedStateOf {
                overlayClipState.value?.assetId?.let { assetPaths[it] }
                    ?: media.activeMediaPathState.value
            }
        }
    val activeClipProvider: () -> ScheduledClip? = { activeClipState.value }
    val originalSourcePathProvider: () -> String? = { originalSourcePathState.value }
    val activeSourcePathProvider: () -> String? = { activeSourcePathState.value }
    val overlayClipProvider: () -> TimelineClipUi? = { overlayClipState.value }
    val overlaySourcePathProvider: () -> String? = { overlaySourcePathState.value }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(exportStateFlow) {
        exportStateFlow.collect { state ->
            if (lowRamDirectExportActive && state !is ExportState.Running) {
                lowRamDirectExportActive = false
            }
        }
    }
    if (lowRamDirectExportActive) {
        LowRamExportProgressScreen(
            exportStateFlow = exportStateFlow,
            onCancel = {
                onCancelExport()
                lowRamDirectExportActive = false
            },
            projectLabel = "Low-RAM direct export",
        )
        return
    }

    // ---- Launchers ----
    val kpresetImportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val bytes =
                        runCatching {
                            withContext(Dispatchers.IO) {
                                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            }
                        }.getOrNull()
                    if (bytes != null) pendingKpresetImportBytes = bytes
                }
            }
        }
    val kpresetExportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) {
                val bytes = kpresetExportBytes
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        }
                    }
                }
            }
        }
    val glbImportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importedGlbUri = uri.toString()
        }
    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) media.handleImportUri(uri)
        }

    // ---- Coordinator wiring (idempotent; refreshes captured composition values) ----
    SideEffect {
        media.context = context
        media.prefs = prefs
        media.scope = scope
        media.decoderPool = decoderPool
        media.canStartProxy = canStartProxy
        media.onRegisterProxyWorker = onRegisterProxyWorker
        media.onUnregisterProxyWorker = onUnregisterProxyWorker
        media.deviceProfileProvider = { deviceProfile }
        media.projectStoreProvider = { projectStore }
        media.projectStateProvider = { timeline.demoState }
        media.playheadUsProvider = { playheadUsState.longValue }
        media.applyEdit = timeline::applyEdit
        media.onPlayheadChange = playback::onPlayheadChange
        media.saveSourcePath = { prefs.edit().putString("source_path", it).apply() }
        media.persistSnapshot = { state, message ->
            projectStore?.let { store ->
                scope.launch {
                    runCatching { store.recordSnapshot(state) }
                        .onSuccess { persistenceStatus = message }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
        media.latestStateSetter = { timeline.demoState = it }
        media.launchImport = { importLauncher.launch(arrayOf("video/*", "image/*")) }
        media.launchGlbImport = { glbImportLauncher.launch(arrayOf("*/*")) }
        media.launchKpresetImport = { kpresetImportLauncher.launch(arrayOf("*/*")) }
        media.launchKpresetExport = { name -> kpresetExportLauncher.launch(name) }

        timeline.onPersist = { state, message ->
            projectStore?.let { store ->
                scope.launch {
                    runCatching { store.recordSnapshot(state) }
                        .onSuccess { persistenceStatus = message }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
        timeline.onPersistQuiet = { state ->
            projectStore?.let { store ->
                scope.launch {
                    runCatching { store.recordSnapshot(state) }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
        // FIX-004: undo/redo (any surface) re-syncs the Node Studio graph;
        // assigning null for an empty restored graph cleanly removes nodes
        // that were upserted by a since-undone inspector commit.
        timeline.onUndoRedo = { restored ->
            val comp = restored.activeComposition()
            val clipId = holder.selectedClipIdState.value ?: activeClipState.value?.clipId
            val restoredClip =
                clipId?.let { comp.clips[it] }
                    ?: comp.clips.values.firstOrNull { comp.trackById(it.trackId)?.type == TrackType.VIDEO }
            nodeGraph.nodeStudioGraphState.value =
                restoredClip?.nodeGraph?.takeIf { it.nodes.isNotEmpty() }
        }
        timeline.onClipSplit = { state, left, right ->
            projectStore?.let { store ->
                scope.launch {
                    runCatching { store.recordClipSplit(state, left, right) }
                        .onSuccess { persistenceStatus = "saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
        timeline.onClipDelete = { state, id ->
            projectStore?.let { store ->
                scope.launch {
                    runCatching { store.recordClipDelete(state, id) }
                        .onSuccess { persistenceStatus = "saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }

        export.onExport = onExport
        export.onCancelExport = onCancelExport
        export.onOpenExport = onOpenExport
        export.onShareExport = onShareExport

        holder.canExport4k = deviceProfile?.supportsEncode(VideoMime.H264, 3840, 2160) ?: true
        holder.onOpenProject = onOpenProject
        holder.onNewProject = onNewProject
    }

    // ---- Effects ----
    // TASK-FIX-001: never blindly hand an unvalidated persisted source_path to the
    // renderer on cold launch; validate on IO and fall back to a clean canvas.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val saved = prefs.getString("source_path", null)
            if (saved != null) {
                when (val validation = MediaSourcePathValidator.validateLocalPath(saved)) {
                    is MediaSourceValidation.Valid -> {
                        media.activeMediaPathState.value = validation.path
                    }

                    else -> {
                        Log.w("KinetixMedia", "Clearing stale/non-local source_path=$saved ($validation)")
                        prefs.edit().remove("source_path").apply()
                        media.mediaErrorState.value = null
                        val fallback =
                            mediaPath?.let { MediaSourcePathValidator.validateLocalPath(it) }
                        media.activeMediaPathState.value =
                            (fallback as? MediaSourceValidation.Valid)?.path
                    }
                }
            } else if (mediaPath != null) {
                val validation = MediaSourcePathValidator.validateLocalPath(mediaPath)
                if (validation is MediaSourceValidation.Valid) {
                    media.activeMediaPathState.value = validation.path
                }
            }
        }
    }
    LaunchedEffect(deviceProfile) {
        val profile = deviceProfile ?: return@LaunchedEffect
        if (exportWidth >= 3840 && !profile.supportsEncode(VideoMime.H264, 3840, 2160)) {
            export.clampTo1080p()
        }
    }
    LaunchedEffect(timelineProject.durationUs, timelineProject.fps) {
        playback.updateTimeline(timelineProject.durationUs, timelineProject.fps)
    }
    LaunchedEffect(isPlaying) {
        playback.runPlaybackTickLoop(
            isPlaying = { isPlaying },
            stop = { isPlaying = false },
            playheadUs = { currentPlayheadUsProvider() },
            audioPositionUs = { currentAudioPositionUsProvider() },
        )
    }
    LaunchedEffect(Unit) {
        repeat(3) {
            runCatching { focusRequester.requestFocus() }
            withFrameNanos { }
        }
    }
    // TASK-007I-C §1.2: the setSourcePath push lives in StudioRenderViewEffects'
    // snapshotFlow collector; the duplicate root effect was removed.
    // Live quirk/kill-switch updates propagate down to the GL render thread.
    LaunchedEffect(renderView, quirks) {
        renderView?.setQuirks(quirks)
    }
    DisposableEffect(Unit) {
        onDispose {
            renderView?.let { view ->
                onUnregisterRenderView(view)
                view.release()
            }
            renderView = null
        }
    }
    DisposableEffect(proxyWorker) {
        val worker = proxyWorker
        if (worker != null) onRegisterProxyWorker(worker)
        onDispose {
            if (worker != null) onUnregisterProxyWorker(worker)
        }
    }
    // Audio always comes from the original clip; the proxy is video-only.
    // TASK-007I-C §1.2: snapshotFlow collector (zero root-body state reads).
    LaunchedEffect(Unit) {
        try {
            snapshotFlow { originalSourcePathState.value }.distinctUntilChanged().collect { path ->
                playback.closeAudioSource()
                playback.openAudioSource(path)?.setEq(eqLowDb, eqMidDb, eqHighDb)
            }
        } finally {
            playback.closeAudioSource()
        }
    }
    // Proxy workers outlive source swaps; only cancel on teardown or explicit replacement.
    DisposableEffect(Unit) {
        onDispose {
            proxyWorker?.cancel()
            proxyWorker = null
        }
    }
    LaunchedEffect(eqLowDb, eqMidDb, eqHighDb, audioPlayback) {
        playback.applyEq(eqLowDb, eqMidDb, eqHighDb)
    }
    LaunchedEffect(isPlaying, audioPlayback) {
        playback.syncAudioTransport(isPlaying, muted, playheadUsState.longValue)
    }
    LaunchedEffect(muted, audioPlayback) {
        audioPlayback?.setVolume(if (muted) 0f else 1f)
    }
    LaunchedEffect(proxyBySource) {
        media.verifyProxies()
    }
    val distinctAssets =
        remember(demoState.mediaPool, activeMediaPath) {
            val fromPool =
                demoState.mediaPool.values.map { asset ->
                    Triple(asset.assetId, asset.uri, asset.fastFingerprint)
                }
            val active = activeMediaPath
            val extras =
                if (active != null && fromPool.none { it.second == active }) {
                    listOf(Triple("active:$active", active, null as String?))
                } else {
                    emptyList()
                }
            (fromPool + extras).distinctBy { it.second }
        }
    LaunchedEffect(distinctAssets) {
        media.generateThumbnailsAndWaveforms(distinctAssets, context.cacheDir)
    }
    val thumbnails =
        remember(timelineProject, thumbnailsByPath, assetPaths, activeMediaPath) {
            timelineProject.tracks
                .flatMap { it.clips }
                .filter { it.isVideo }
                .mapNotNull { clip ->
                    val path = clip.assetId?.let { assetPaths[it] } ?: activeMediaPath ?: return@mapNotNull null
                    thumbnailsByPath[path]?.let { clip.id to it }
                }.toMap()
        }
    val waveforms =
        remember(timelineProject, waveformsByPath, assetPaths, activeMediaPath) {
            timelineProject.tracks
                .flatMap { it.clips }
                .filter { !it.isVideo }
                .mapNotNull { clip ->
                    val path = clip.assetId?.let { assetPaths[it] } ?: activeMediaPath ?: return@mapNotNull null
                    waveformsByPath[path]?.let { clip.id to it }
                }.toMap()
        }
    LaunchedEffect(projectStore) {
        val store = projectStore ?: return@LaunchedEffect
        persistenceStatus = export.restoreProject(store, timeline, media)
    }

    val recompCount = remember { intArrayOf(0) }
    SideEffect {
        recompCount[0]++
        Log.d("KinetixRecomp", "scope=KinetixStudioApp count=${recompCount[0]}")
    }

    // Phase 5D: Node Studio edits flow into the same render graph; workspace swaps never reset it.
    val effectiveNodeGraph = nodeGraph.resolveEffectiveGraph(demoGraph)
    // Phase 5D A/B viewer split: imperative forward, KinetixRecomp stays 0.
    val activeCompareNodeId =
        compareNodeId ?: effectiveNodeGraph.nodes.keys.firstOrNull { it != effectiveNodeGraph.outputNodeId }
    StudioRenderViewEffects(
        holder = holder,
        deviceProfile = deviceProfile,
        effectiveNodeGraph = effectiveNodeGraph,
        previewScale = previewScale,
        activeCompareNodeId = activeCompareNodeId,
        activeSourcePathProvider = activeSourcePathProvider,
        overlayClipProvider = overlayClipProvider,
        overlaySourcePathProvider = overlaySourcePathProvider,
    )

    // TASK-008E P0-1/P0-4: real SAF content:// import hook for Gate 2. Exercises the
    // exact contentResolver.openInputStream + OpenableColumns.DISPLAY_NAME + describeFile
    // + MediaCodecSource pipeline (never the synthetic kinetix_import_path bypass).
    LaunchedEffect(debugAutomation) {
        val importUri = debugAutomation?.importUri ?: return@LaunchedEffect
        media.handleImportUri(Uri.parse(importUri))
    }

    StudioDebugAutomationEffect(
        holder = holder,
        debugAutomation = debugAutomation,
        effectiveNodeGraph = effectiveNodeGraph,
        overlayClipProvider = overlayClipProvider,
        overlaySourcePathProvider = overlaySourcePathProvider,
    )

    KinetixTheme {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ObsidianCanvas,
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(ObsidianCanvas)
                        .onGloballyPositioned { rootCoordsHolder[0] = it },
            ) {
                BoxWithConstraints(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .focusRequester(focusRequester)
                            .focusable()
                            .studioKeyboardShortcuts(
                                holder,
                                isTextInputFocused,
                                { timelineProject.durationUs },
                                permissionGuideVisible = { permissionGuide.value.isVisible },
                            ),
                ) {
                    val studioLayoutMode = classifyStudioLayout(maxWidth.value.toInt(), maxHeight.value.toInt())
                    val studioMetrics = studioLayoutMetrics(studioLayoutMode, maxHeight.value.toInt())
                    val compactChrome = studioMetrics.compactChrome
                    val minTouchTarget = studioMetrics.minTouchTarget
                    val onToggleFocusMode = {
                        focusMode =
                            when (focusMode) {
                                StudioFocusMode.BALANCED -> StudioFocusMode.FOCUS_TIMELINE
                                StudioFocusMode.FOCUS_TIMELINE -> StudioFocusMode.FOCUS_PREVIEW
                                StudioFocusMode.FOCUS_PREVIEW -> StudioFocusMode.FOCUS_DECK
                                StudioFocusMode.FOCUS_DECK -> StudioFocusMode.BALANCED
                            }
                    }
                    StudioShellRouter(
                        layoutMode = studioLayoutMode,
                        heightDp = maxHeight.value.toInt(),
                        focusMode = focusMode,
                        onToggleFocusMode = onToggleFocusMode,
                        previewSlot = { mod -> StudioPreviewPane(mod, holder) },
                        timelineSlot = { mod ->
                            if (studioLayoutMode == StudioLayoutMode.COMPACT_PORTRAIT) {
                                StudioTimelineDeck(
                                    mod,
                                    holder,
                                    minTouchTarget,
                                    activeClipProvider,
                                    effectiveNodeGraph = effectiveNodeGraph,
                                ) { panelMod ->
                                    StudioTimelinePanel(
                                        modifier = panelMod,
                                        holder = holder,
                                        project = timelineProject,
                                        thumbnails = thumbnails,
                                        waveforms = waveforms,
                                        compactChrome = compactChrome,
                                        minTouchTarget = minTouchTarget,
                                        focusMode = focusMode,
                                        onToggleFocusMode = onToggleFocusMode,
                                        playheadUsProvider = playheadUsProvider,
                                        audioPositionUsProvider = audioPositionUsProvider,
                                    )
                                }
                            } else {
                                StudioTimelinePanel(
                                    modifier = mod,
                                    holder = holder,
                                    project = timelineProject,
                                    thumbnails = thumbnails,
                                    waveforms = waveforms,
                                    compactChrome = compactChrome,
                                    minTouchTarget = minTouchTarget,
                                    focusMode = focusMode,
                                    onToggleFocusMode = onToggleFocusMode,
                                    playheadUsProvider = playheadUsProvider,
                                    audioPositionUsProvider = audioPositionUsProvider,
                                )
                            }
                        },
                        topBarSlot = { mod -> StudioTopBar(mod, holder, studioLayoutMode, minTouchTarget) },
                        sidePanelSlot = { mod ->
                            StudioSidePanel(
                                modifier = mod,
                                showDeckTabs = true,
                                holder = holder,
                                layoutMode = studioLayoutMode,
                                deviceProfile = deviceProfile,
                                renderGuard = renderGuard,
                                exportStateFlow = exportStateFlow,
                                minTouchTarget = minTouchTarget,
                                activeClipProvider = activeClipProvider,
                                rangeStartUs = rangeStartUs,
                                rangeEndUs = rangeEndUs,
                                rangeDurationUs = rangeDurationUs,
                                originalSourcePathProvider = originalSourcePathProvider,
                                activeSourcePathProvider = activeSourcePathProvider,
                                overlaySourcePathProvider = overlaySourcePathProvider,
                                overlayClipProvider = overlayClipProvider,
                                effectiveNodeGraph = effectiveNodeGraph,
                                permissionGuideState = permissionGuide,
                                permissionSnapshotState = permissionSnapshot,
                                onAllowPermission = onAllowPermission,
                                onOpenAppSettings = onOpenAppSettings,
                                onDismissPermissionGuide = onDismissPermissionGuide,
                                onRequestPermission = onRequestPermission,
                            )
                        },
                        telemetrySlot = { mod ->
                            StudioTelemetryBar(
                                mod,
                                holder,
                                originalSourcePathProvider,
                                activeSourcePathProvider,
                                minTouchTarget,
                            )
                        },
                        bottomSheetSlot = {
                            StudioBottomSheetHost(holder) {
                                StudioSidePanel(
                                    modifier = Modifier.fillMaxWidth(),
                                    showDeckTabs = false,
                                    holder = holder,
                                    layoutMode = studioLayoutMode,
                                    deviceProfile = deviceProfile,
                                    renderGuard = renderGuard,
                                    exportStateFlow = exportStateFlow,
                                    minTouchTarget = minTouchTarget,
                                    activeClipProvider = activeClipProvider,
                                    rangeStartUs = rangeStartUs,
                                    rangeEndUs = rangeEndUs,
                                    rangeDurationUs = rangeDurationUs,
                                    originalSourcePathProvider = originalSourcePathProvider,
                                    activeSourcePathProvider = activeSourcePathProvider,
                                    overlaySourcePathProvider = overlaySourcePathProvider,
                                    overlayClipProvider = overlayClipProvider,
                                    effectiveNodeGraph = effectiveNodeGraph,
                                    permissionGuideState = permissionGuide,
                                    permissionSnapshotState = permissionSnapshot,
                                    onAllowPermission = onAllowPermission,
                                    onOpenAppSettings = onOpenAppSettings,
                                    onDismissPermissionGuide = onDismissPermissionGuide,
                                    onRequestPermission = onRequestPermission,
                                )
                            }
                        },
                        workspaceMode = workspaceModeState.value,
                        nodeStudioSlot = { mod ->
                            NodeStudioCanvas(
                                graph = effectiveNodeGraph,
                                modifier = mod.fillMaxSize(),
                                selectedNodeId = selectedNodeStudioId,
                                layoutMode = studioLayoutMode,
                                pipPreview = null,
                                onRequestAddNode = { worldPos ->
                                    nodeGraph.addNode(effectiveNodeGraph, "kinetix.blur", null, worldPos)
                                },
                                onSelectNode = { id -> selectedNodeStudioId = id },
                                onConnectNodes = { from, fromSock, to, toSock ->
                                    nodeGraph.connect(effectiveNodeGraph, from, fromSock, to, toSock)
                                },
                                onDisconnectEdge = { to, toSock ->
                                    nodeGraph.disconnect(effectiveNodeGraph, to, toSock)
                                },
                                onSpliceNode = { wire, nodeId ->
                                    nodeGraph.spliceNode(effectiveNodeGraph, wire.toNodeId, wire.toSocket, nodeId)
                                },
                                onToggleBypass = { id -> nodeGraph.toggleBypass(effectiveNodeGraph, id) },
                                onDeleteNode = { id -> nodeGraph.deleteNode(effectiveNodeGraph, id) },
                                onNodeMoved = { id, pos -> nodeGraph.moveNode(effectiveNodeGraph, id, pos) },
                            )
                        },
                        bottomDockSlot = { mod -> StudioBottomDock(mod, holder, activeClipProvider) },
                        mediaPoolSlot = { mod -> StudioMediaPoolSlot(mod, holder, minTouchTarget) },
                    )
                }

                StudioViewportContainer(
                    holder = holder,
                    decoderPool = decoderPool,
                    activeSourcePathProvider = activeSourcePathProvider,
                    activeCompareNodeId = activeCompareNodeId,
                    effectiveNodeGraph = effectiveNodeGraph,
                    mediaError = mediaError,
                    imeVisible = imeVisible,
                    onRegisterRenderView = onRegisterRenderView,
                    onRelinkMedia = { media.launchImport() },
                    onClearBrokenSource = {
                        media.clearBrokenSource(activeSourcePathState.value)
                        renderView?.setSourcePath(null)
                    },
                    activeClipIdProvider = { activeClipProvider()?.clipId },
                )

                StudioDialogHost(
                    holder = holder,
                    projects = projects,
                    exportStateFlow = exportStateFlow,
                    layoutMode = classifyStudioLayout(configuration.screenWidthDp, configuration.screenHeightDp),
                    activeSourcePathProvider = activeSourcePathProvider,
                    rangeDurationUs = rangeDurationUs,
                    effectiveNodeGraph = effectiveNodeGraph,
                    deviceProfile = deviceProfile,
                    onShareDiagnostics = onShareDiagnostics,
                    permissionGuideState = permissionGuide,
                    permissionSnapshotState = permissionSnapshot,
                    onAllowPermission = onAllowPermission,
                    onOpenAppSettings = onOpenAppSettings,
                    onDismissPermissionGuide = onDismissPermissionGuide,
                    onRequestPermission = onRequestPermission,
                )

                // TASK-007I-E §1: zero-recomposition leaf starter sheet.
                // visibleState is passed by reference (State<Boolean>,
                // NEVER .value), so toggling showStarterTemplatesState
                // never recomposes StudioDialogHost or this root scope.
                StarterTemplateGallerySheet(
                    visibleState = holder.showStarterTemplatesState,
                    onSelectTemplate = { template ->
                        nodeGraph.applyPreset(template.buildGraph())
                        holder.showStarterTemplatesState.value = false
                    },
                    onDismiss = { holder.showStarterTemplatesState.value = false },
                )

                // TASK-008C §2: zero-recomposition permission guide root leaf.
                // guideState is passed by reference (State<PermissionGuideState>,
                // NEVER .value), so showing/dismissing it never recomposes this root.
                PermissionGuideOverlay(
                    guideState = permissionGuide,
                    onAllowPermission = onAllowPermission,
                    onOpenAppSettings = onOpenAppSettings,
                    onDismiss = onDismissPermissionGuide,
                )
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF10141B)
@Composable
private fun KinetixStudioAppPreview() {
    KinetixStudioApp()
}
