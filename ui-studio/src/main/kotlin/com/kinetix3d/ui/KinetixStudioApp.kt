/*
 * Kinetix3D Studio — Day 1 shell.
 * Placeholder studio screen that proves the full module graph compiles and links:
 * app -> ui-studio -> (core-model, core-evaluator, core-platform-api,
 *                      engine-media, engine-render, engine-ai)
 * It also surfaces the live DeviceCapabilityProfile and DirtyRenderLock crash
 * guard state owned by :app's KinetixApplication.
 */

package com.kinetix3d.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kinetix3d.media.AllIntraProxyWorker
import com.kinetix3d.media.AudioPlayback
import com.kinetix3d.media.DecoderPoolManager
import com.kinetix3d.media.KinetixAudioNative
import com.kinetix3d.media.MediaImportProbe
import com.kinetix3d.media.ProxyDecisionPolicy
import com.kinetix3d.media.ScheduledClip
import com.kinetix3d.media.WaveformGenerator
import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.BuiltInTransitions
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.DirtyRenderLock
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OperatorSearchIndex
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.PresetBundle
import com.kinetix3d.model.PresetBundleCodec
import com.kinetix3d.model.ProjectEditor
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.TransientMutationManager
import com.kinetix3d.model.Vec2
import com.kinetix3d.model.VideoMime
import com.kinetix3d.model.displayName
import com.kinetix3d.platform.api.PlatformApi
import com.kinetix3d.platform.project.LoadResult
import com.kinetix3d.platform.project.ProjectStore
import com.kinetix3d.platform.project.ProjectSummary
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.LoupeSpec
import com.kinetix3d.render.OnionSkinConfig
import com.kinetix3d.render.RenderStats
import com.kinetix3d.render.demoClipGraph
import com.kinetix3d.render.demoCompositeGraph
import com.kinetix3d.render.demoEffectsGraph
import com.kinetix3d.render.demoKernelGraph
import com.kinetix3d.render.playback.PlaybackClock
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.KinetixTheme
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianDialog
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianIconButton
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianPillBadge
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import com.kinetix3d.ui.theme.PreviewTelemetryPill
import com.kinetix3d.ui.theme.StudioIcons
import com.kinetix3d.ui.theme.sanitizeTelemetryDisplayName
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.RoundedCornerShape as RShape
import com.kinetix3d.ai.ModuleInfo as EngineAi
import com.kinetix3d.evaluator.ModuleInfo as CoreEvaluator
import com.kinetix3d.media.ModuleInfo as EngineMedia
import com.kinetix3d.model.ModuleInfo as CoreModel
import com.kinetix3d.platform.ModuleInfo as CorePlatformApi
import com.kinetix3d.render.ModuleInfo as EngineRender

internal val StudioBackground = ObsidianCanvas
internal val StudioAccent = KinetixCyan
internal val StudioMuted = InkSecondary
internal val StudioText = InkPrimary
private val StudioWarning = KinetixAmber

private const val EXPORT_DEMO_US = 3_000_000L
private const val KEY_SEEK_STEP_US = 500_000L

/** Shared idle flow for previews / callers that do not export. */
private val IdleExportStateFlow: StateFlow<ExportState> = MutableStateFlow(ExportState.Idle)

/** Default live-GLSL snippet (the validator wraps it in the ES 3.0 quad contract). */
private const val DEFAULT_GLSL_SNIPPET = """uniform sampler2D uTexture;
void main() {
    fragColor = texture(uTexture, vUv);
}
"""

private data class PlaybackPushState(
    val playheadUs: Long,
    val overlayPtsUs: Long,
    val playing: Boolean,
)

private const val UNDO_LIMIT = 50

// side-panel tabs (FX | Media | Export | Device | Trackpad | Curve)
private const val TRACKPAD_TAB = 4
private const val CURVE_TAB = 5

// COMPACT_PORTRAIT lower deck (Timeline | Trackpad | Curve)
private const val LOWER_DECK_TIMELINE = 0
private const val LOWER_DECK_TRACKPAD = 1
private const val LOWER_DECK_CURVE = 2
private val MEDIA_BINS = listOf("default", "b-roll", "music", "titles")
internal val COMPOSITE_BLEND_MODES = listOf("Normal", "Screen", "Multiply", "Add")

internal val KERNEL_EFFECTS =
    listOf("warp", "glitch", "vectorify", "keyer", "oscillate", "optics", "style", "corner")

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
    val nonce: Long = System.nanoTime(),
)

private fun formatSeconds(us: Long): String = String.format(Locale.US, "%.1fs", us / 1_000_000.0)

private const val MIN_IMAGE_CLIP_US = 3_000_000L
private const val MIN_BOUND_CLIP_US = 1_000_000L

/**
 * Rebinds the active V1 video clip (or the first V1 clip / a fresh one) to
 * [asset] so a selected/imported video is never overridden by an older clip.
 * Unbound demo placeholders are bound too, so scrubbing forward never drops
 * back to an empty source. Returns the updated project and the playhead that
 * shows the bound clip. Pure: unit-testable on the JVM.
 */
internal fun rebindV1ClipForAsset(
    state: ProjectState,
    asset: MediaAssetDescriptor,
    playheadUs: Long,
): Pair<ProjectState, Long> {
    val composition = state.activeComposition()
    val v1Track =
        composition.tracks.firstOrNull { it.trackId == "V1" && it.type == TrackType.VIDEO }
            ?: composition.tracks.firstOrNull { it.type == TrackType.VIDEO }
    val v1TrackId = v1Track?.trackId ?: "V1"
    val tracks =
        if (v1Track == null) {
            composition.tracks.add(TrackNode(v1TrackId, TrackType.VIDEO))
        } else {
            composition.tracks
        }
    var clips = composition.clips

    fun bound(clip: ClipNode): ClipNode {
        // Images (durationUs == 0) keep their clip length and NEVER collapse to 0.
        val duration =
            if (asset.durationUs <= 0L) {
                clip.durationUs.coerceAtLeast(MIN_IMAGE_CLIP_US)
            } else {
                val available = (asset.durationUs - clip.sourceInUs).coerceAtLeast(1L)
                clip.durationUs.coerceIn(1L, available)
            }
        return clip.copy(
            assetId = asset.assetId,
            timelineOutUs = clip.timelineInUs + duration,
            sourceOutUs = clip.sourceInUs + duration,
        )
    }

    val v1Clips = clips.values.filter { it.trackId == v1TrackId }.sortedBy { it.timelineInUs }
    val active = v1Clips.firstOrNull { playheadUs >= it.timelineInUs && playheadUs < it.timelineOutUs }
    var targetPlayheadUs = playheadUs
    if (active != null) {
        clips = clips.putting(active.clipId, bound(active))
    } else {
        val first = v1Clips.firstOrNull()
        if (first != null) {
            val rebound = bound(first)
            clips = clips.putting(first.clipId, rebound)
            targetPlayheadUs = rebound.timelineInUs
        } else {
            val duration =
                if (asset.durationUs > 0L) {
                    asset.durationUs.coerceAtLeast(MIN_BOUND_CLIP_US)
                } else {
                    MIN_IMAGE_CLIP_US
                }
            val clipId =
                generateSequence(1) { it + 1 }
                    .map { "v1-${asset.assetId}-$it" }
                    .first { it !in clips }
            clips =
                clips.putting(
                    clipId,
                    ClipNode(
                        clipId = clipId,
                        trackId = v1TrackId,
                        timelineInUs = 0L,
                        timelineOutUs = duration,
                        assetId = asset.assetId,
                    ),
                )
            targetPlayheadUs = 0L
        }
    }
    // Bind any remaining unbound V1 placeholders (e.g. demo clips).
    clips.values
        .filter { it.trackId == v1TrackId && it.assetId == null }
        .toList()
        .forEach { clips = clips.putting(it.clipId, bound(it)) }

    val updatedComposition = composition.copy(clips = clips, tracks = tracks)
    val updatedState =
        state.copy(
            mediaPool = state.mediaPool.putting(asset.assetId, asset),
            compositions = state.compositions.putting(composition.compositionId, updatedComposition),
        )
    return updatedState to targetPlayheadUs
}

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

private fun extractThumbnail(
    path: String,
    timeUs: Long,
): Bitmap? =
    try {
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(path)
        val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        retriever.release()
        frame?.let { scaleThumbnail(it) }
    } catch (_: Throwable) {
        null
    }

private fun scaleThumbnail(bitmap: Bitmap): Bitmap {
    val height = 64
    val width = (bitmap.width * height / bitmap.height).coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
    if (scaled !== bitmap) bitmap.recycle()
    return scaled
}

/** Demo media lookup exposed to :app without leaking the engine-render dependency. */
fun demoMediaPath(context: Context): String? = KinetixRenderView.findTestMedia(context)

private fun probeRustAbi(): String =
    try {
        "abi v${KinetixAudioNative.abiVersion()}"
    } catch (t: Throwable) {
        "unavailable (${t.javaClass.simpleName})"
    }

internal data class StudioModule(
    val name: String,
    val description: String,
)

private val studioModules =
    listOf(
        StudioModule(CorePlatformApi.NAME, "Version-adaptive OS APIs · first-boot profiler"),
        StudioModule(CoreModel.NAME, "ProjectState · NodeGraph · SQLite WAL"),
        StudioModule(CoreEvaluator.NAME, "Bezier/spring solvers · ArcLengthLUT · expressions"),
        StudioModule(EngineMedia.NAME, "Decoder pool · All-I proxy worker · Rust audio (cpal/AAudio)"),
        StudioModule(EngineRender.NAME, "GLES 3.2 DAG · DoD FBO pool · tile-bucket render"),
        StudioModule(EngineAi.NAME, "Offline NPU AI: SAM 2 · DepthAnything · Whisper"),
        StudioModule(ModuleInfo.NAME, "Adaptive studio UI · timeline · OmniTrackpad"),
    )

@Composable
private fun SectionLabel(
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
private fun StatusLine(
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

private fun HardwareTier.displayName(): String =
    when (this) {
        HardwareTier.TIER_1 -> "TIER 1 · flagship"
        HardwareTier.TIER_2 -> "TIER 2 · mainstream"
        HardwareTier.TIER_3 -> "TIER 3 · low-RAM"
    }

private fun DeviceCapabilityProfile.capabilityLine(): String =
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
private fun ModuleRow(module: StudioModule) {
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
fun KinetixStudioApp(
    deviceProfile: DeviceCapabilityProfile? = null,
    renderGuard: DirtyRenderLock.Inspection? = null,
    projectStore: ProjectStore? = null,
    platformApi: PlatformApi? = null,
    mediaPath: String? = null,
    exportStateFlow: StateFlow<ExportState> = IdleExportStateFlow,
    onExport: (ExportRequest) -> Unit = {},
    onCancelExport: () -> Unit = {},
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
) {
    val playheadUsState = remember { mutableLongStateOf(0L) }
    var demoState by remember { mutableStateOf(demoProjectState()) }
    var selectedClipId by remember { mutableStateOf<String?>(null) }
    var selectedEffects by remember { mutableStateOf<List<String>>(emptyList()) }
    var compositeBlendMode by remember { mutableIntStateOf(0) }
    var showFxRack by remember { mutableStateOf(true) }
    var previewFullscreen by remember { mutableStateOf(false) }
    var focusMode by remember { mutableStateOf(StudioFocusMode.BALANCED) }
    var sidePanelTab by remember { mutableIntStateOf(0) }
    var lowerDeckTab by remember { mutableIntStateOf(LOWER_DECK_TIMELINE) }
    var showPortraitSheet by remember { mutableStateOf(false) }
    // ---- Phase 6D: export studio / live GLSL / 3D stage / corrupt recovery ----
    var showExportSheet by remember { mutableStateOf(false) }
    var showGlslEditor by remember { mutableStateOf(false) }
    var glslEditorActive by remember { mutableStateOf(false) }
    var glslDraft by remember { mutableStateOf(DEFAULT_GLSL_SNIPPET) }
    var glslCompileError by remember { mutableStateOf<GlslCompileErrorUi?>(null) }
    var importedGlbUri by remember { mutableStateOf<String?>(null) }
    var corruptProjectNotice by remember { mutableStateOf<String?>(null) }
    var lowRamDirectExportActive by remember { mutableStateOf(false) }
    val stage3DCameraAccumulator = remember { mutableStateOf(Stage3DCamera()) }
    val previewBoundsState = remember { mutableStateOf(IntRect.Zero) }
    val rootCoordsHolder = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    var proxyBySource by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var proxyBuilding by remember { mutableStateOf(false) }
    var proxyWorker by remember { mutableStateOf<AllIntraProxyWorker?>(null) }
    var importedSourceFps by remember { mutableIntStateOf(30) }
    var importedSourceVfr by remember { mutableStateOf(false) }
    var importedSourceVideoMime by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = previewFullscreen) { previewFullscreen = false }
    var isPlaying by remember { mutableStateOf(false) }
    var persistenceStatus by remember { mutableStateOf("in-memory demo") }
    val renderStatsState = remember { mutableStateOf(RenderStats()) }
    var thumbnailsByPath by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var waveformsByPath by remember { mutableStateOf<Map<String, FloatArray>>(emptyMap()) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var mediaError by remember { mutableStateOf<String?>(null) }
    var inPointUs by remember { mutableLongStateOf(0L) }
    var outPointUs by remember { mutableLongStateOf(0L) }
    var showSettings by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    var showMedia by remember { mutableStateOf(false) }
    var tagAssetId by remember { mutableStateOf<String?>(null) }
    var tagText by remember { mutableStateOf("") }
    var showMarkers by remember { mutableStateOf(false) }
    var showShortcuts by remember { mutableStateOf(false) }
    var precisionPillActive by remember { mutableStateOf(false) }
    var textInputFocusedRaw by remember { mutableStateOf(false) }
    // ---- Phase 5D: workspace mode + preview parking + viewer split + deep search + presets ----
    // Hoisted above any workspace swap so playback (PlaybackClock) is never torn down.
    val workspaceModeState = remember { mutableStateOf(StudioWorkspaceMode.TIMELINE) }
    // 0x0 parking: when false Layer-1 measures 0x0 WITHOUT removing SurfaceView (zero EGL teardown).
    val previewVisibleState = remember { mutableStateOf(true) }
    val viewportOverlayModeState = remember { mutableStateOf(ViewportOverlayMode.NONE) }
    val viewerSplitEnabled = viewportOverlayModeState.value == ViewportOverlayMode.VIEWER_SPLIT
    val polygonPenEnabled = viewportOverlayModeState.value == ViewportOverlayMode.POLYGON_PEN
    val stage3DCameraMode = viewportOverlayModeState.value == ViewportOverlayMode.STAGE_3D_CAMERA
    var compareNodeId by remember { mutableStateOf<String?>(null) }
    // Non-delegated float state: A/B wipe drags never recompose KinetixStudioApp (KinetixRecomp == 0).
    val splitFractionState = remember { mutableFloatStateOf(0.5f) }
    var showOperatorSearch by remember { mutableStateOf(false) }
    var operatorSearchActive by remember { mutableStateOf(false) }
    var showPresetManager by remember { mutableStateOf(false) }
    var pendingKpresetImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var kpresetExportBytes by remember { mutableStateOf<ByteArray>(ByteArray(0)) }
    var kpresetExportName by remember { mutableStateOf("preset.kpreset") }
    var nodeStudioGraphState by remember { mutableStateOf<NodeGraph?>(null) }
    var selectedNodeStudioId by remember { mutableStateOf<String?>(null) }
    val operatorSearchIndex = remember { OperatorSearchIndex.fromCatalog() }

    val isTextInputFocused by remember {
        derivedStateOf {
            textInputFocusedRaw ||
                precisionPillActive ||
                operatorSearchActive ||
                showOperatorSearch ||
                glslEditorActive
        }
    }
    var exportBitRate by remember { mutableIntStateOf(12_000_000) }
    var exportWidth by remember { mutableIntStateOf(1920) }
    var exportHeight by remember { mutableIntStateOf(1080) }
    var muted by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    var eqLowDb by remember { mutableStateOf(0f) }
    var eqMidDb by remember { mutableStateOf(0f) }
    var eqHighDb by remember { mutableStateOf(0f) }
    var audioPlayback by remember { mutableStateOf<AudioPlayback?>(null) }
    var renderView by remember { mutableStateOf<KinetixRenderView?>(null) }
    // Phase 6D: map LiveGlslSandboxKernel.lastErrors (via the render view) to the decoupled UI error model.
    LaunchedEffect(renderView) {
        val view = renderView ?: return@LaunchedEffect
        view.glslErrors.collect { errors ->
            glslCompileError = errors.firstOrNull()?.let { GlslCompileErrorUi(it.line, it.message) }
        }
    }

    // 4C integration: transient trackpad overrides + onion-skin + polygon pen + loupe state
    val transientMutationManager = remember { TransientMutationManager() }
    var onionSkinEnabled by remember { mutableStateOf(false) }
    var loupeActive by remember { mutableStateOf(false) }
    var loupeAnchorPx by remember { mutableStateOf(Offset.Zero) }
    var loupeContainerSize by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    var previewAxisLock by remember { mutableStateOf(AxisLock.NONE) }
    val canExport4k = deviceProfile?.supportsEncode(VideoMime.H264, 3840, 2160) ?: true
    LaunchedEffect(deviceProfile) {
        val profile = deviceProfile ?: return@LaunchedEffect
        if (exportWidth >= 3840 && !profile.supportsEncode(VideoMime.H264, 3840, 2160)) {
            exportWidth = 1920
            exportHeight = 1080
        }
    }
    // Low-RAM direct export: unmount the studio UI and show only the progress screen.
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
    val context = LocalContext.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val timelineHeight = if (screenHeightDp < 800) 220.dp else 300.dp
    // Phase 6D: unified phone-only IME parking (0x0 measure, SurfaceView stays mounted).
    val configuration = LocalConfiguration.current
    val isPhoneFormFactor =
        classifyStudioLayout(configuration.screenWidthDp, configuration.screenHeightDp) in
            setOf(StudioLayoutMode.COMPACT_PORTRAIT, StudioLayoutMode.COMPACT_LANDSCAPE)
    val density = LocalDensity.current
    val imeVisible = isPhoneFormFactor && WindowInsets.ime.getBottom(density) > 0
    val prefs = remember { context.getSharedPreferences("kinetix", Context.MODE_PRIVATE) }
    var activeMediaPath by remember { mutableStateOf(prefs.getString("source_path", null) ?: mediaPath) }
    val scope = rememberCoroutineScope()
    val demoGraph =
        remember(selectedEffects, compositeBlendMode) {
            when {
                selectedEffects.isEmpty() -> {
                    demoClipGraph()
                }

                selectedEffects == listOf("color") -> {
                    demoEffectsGraph()
                }

                selectedEffects == listOf("composite") -> {
                    demoCompositeGraph(compositeBlendMode.toFloat())
                }

                else -> {
                    demoKernelGraph(selectedEffects)
                }
            }
        }
    val effectLabel =
        when {
            selectedEffects.isEmpty() -> {
                "Clean"
            }

            selectedEffects == listOf("color") -> {
                "ColorSuite → Blur → Glow"
            }

            selectedEffects == listOf("composite") -> {
                "Composite · ${COMPOSITE_BLEND_MODES[compositeBlendMode]}"
            }

            else -> {
                selectedEffects.joinToString(" → ") { it.replaceFirstChar { c -> c.uppercase() } }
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
                        track.clips.map { clip ->
                            ScheduledClip(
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

    // ---- Hoisted PlaybackClock + playback tick (survives Timeline <-> Trackpad / Curve swapping) ----
    val audioPositionUsProvider: () -> Long? = {
        val playback = audioPlayback
        if (playback != null && playback.isActive()) {
            playback.positionUsOrNull()?.let { playback.startPtsUs() + it }
        } else {
            null
        }
    }
    val playbackClock = remember { PlaybackClock(timelineProject.durationUs, timelineProject.fps) }
    LaunchedEffect(timelineProject.durationUs) { playbackClock.durationUs = timelineProject.durationUs }
    LaunchedEffect(timelineProject.fps) { playbackClock.frameRate = timelineProject.fps }
    val currentPlayheadUsProvider by rememberUpdatedState(playheadUsProvider)
    val currentAudioPositionUsProvider by rememberUpdatedState(audioPositionUsProvider)
    val onPlayheadChange: (Long) -> Unit = { ptsUs ->
        playheadUsState.longValue = ptsUs
        playbackClock.seekTo(ptsUs, System.nanoTime())
    }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) {
            playbackClock.pause(System.nanoTime())
            return@LaunchedEffect
        }
        val startNanos = System.nanoTime()
        playbackClock.seekTo(currentPlayheadUsProvider(), startNanos)
        playbackClock.play(startNanos)
        while (isPlaying) {
            withFrameNanos { frameNanos ->
                val audio = currentAudioPositionUsProvider()
                val nextPts =
                    if (audio != null) {
                        // Audio is the master clock; re-sync wall clock to audio only.
                        playbackClock.seekTo(audio, frameNanos)
                        audio
                    } else {
                        // Wall-clock branch: read the monotonic clock; NEVER seekTo/reset it here.
                        playbackClock.framePtsUsAt(frameNanos)
                    }
                // Drive playhead directly; onPlayheadChange + seekTo are reserved for user scrubs/keyboard seeks.
                playheadUsState.longValue = nextPts
                if (audio == null && !playbackClock.isPlaying) {
                    isPlaying = false
                }
            }
        }
    }
    val decoderPoolManager = remember { DecoderPoolManager(maxDecoders = 4) }
    val activeClip by
        remember(scheduledClips) {
            derivedStateOf {
                decoderPoolManager.activeClip(playheadUsState.longValue, scheduledClips)
            }
        }
    val originalSourcePath =
        activeClip?.sourcePath?.takeIf { it.isNotBlank() } ?: activeMediaPath
    var verifiedProxyBySource by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(proxyBySource) {
        verifiedProxyBySource =
            withContext(Dispatchers.IO) {
                proxyBySource.filterValues { path -> File(path).isFile }
            }
    }
    // Each clip resolves its own proxy; a proxy for one asset must never be
    // applied to a different clip on the timeline.
    val activeSourcePath =
        originalSourcePath?.let { verifiedProxyBySource[it] } ?: originalSourcePath
    val activeClipLabel =
        activeClip?.let { scheduled ->
            timelineProject.tracks
                .asSequence()
                .flatMap { it.clips.asSequence() }
                .firstOrNull { it.id == scheduled.clipId }
                ?.label
        } ?: "none"
    val overlayTrack = timelineProject.tracks.firstOrNull { it.name == "V2" && it.type == "VIDEO" }
    val overlayClip by
        remember(overlayTrack) {
            derivedStateOf {
                overlayTrack?.clips?.firstOrNull {
                    playheadUsState.longValue >= it.startUs && playheadUsState.longValue < it.startUs + it.durationUs
                }
            }
        }
    val overlaySourcePath =
        overlayClip?.assetId?.let { assetPaths[it] } ?: activeMediaPath
    val focusRequester = remember { FocusRequester() }
    val undoStack = remember { mutableStateListOf<ProjectState>() }
    val redoStack = remember { mutableStateListOf<ProjectState>() }
    var moveBefore by remember { mutableStateOf<ProjectState?>(null) }
    var trimBefore by remember { mutableStateOf<ProjectState?>(null) }
    val applyEdit: (ProjectState) -> Unit = { updated ->
        if (updated != demoState) {
            undoStack.add(demoState)
            if (undoStack.size > UNDO_LIMIT) undoStack.removeAt(0)
            redoStack.clear()
            demoState = updated
        }
    }
    val applySettings: (Int, Int, Double) -> Unit = { width, height, fps ->
        val newSettings = demoState.settings.copy(width = width, height = height, fps = fps)
        val composition = demoState.activeComposition().copy(settings = newSettings)
        val updated =
            demoState.copy(
                settings = newSettings,
                compositions = demoState.compositions.putting(composition.compositionId, composition),
            )
        applyEdit(updated)
        val store = projectStore
        if (store != null) {
            scope.launch {
                runCatching { store.recordSnapshot(updated) }
                    .onSuccess { persistenceStatus = "settings saved" }
                    .onFailure { persistenceStatus = "save failed" }
            }
        }
    }

    // Unified media selection: rebind V1 first so an older clip never overrides
    // the chosen asset, then move the playhead onto the bound clip.
    fun selectAssetForPreview(
        asset: MediaAssetDescriptor,
        persistToPrefs: Boolean = true,
        persistToStore: Boolean = true,
    ) {
        val (updated, targetPlayheadUs) =
            rebindV1ClipForAsset(demoState, asset, playheadUsState.longValue)
        applyEdit(updated)
        onPlayheadChange(targetPlayheadUs)
        activeMediaPath = asset.uri
        if (persistToPrefs) {
            prefs.edit().putString("source_path", asset.uri).apply()
        }
        if (persistToStore) {
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "asset selected" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }

    suspend fun importMediaFile(
        file: File,
        persistToPrefs: Boolean = true,
    ): MediaAssetDescriptor? =
        runCatching {
            withContext(Dispatchers.IO) {
                val mime =
                    when (file.extension.lowercase()) {
                        "png" -> "image/png"
                        "jpg", "jpeg" -> "image/jpeg"
                        "mov" -> "video/quicktime"
                        else -> "video/mp4"
                    }
                val kind = if (mime.startsWith("image/")) AssetKind.IMAGE else AssetKind.VIDEO
                if (kind == AssetKind.IMAGE) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    val fingerprint = MediaImportProbe.computeFastFingerprint(file)
                    importedSourceFps = 30
                    importedSourceVfr = false
                    importedSourceVideoMime = null
                    MediaAssetDescriptor(
                        assetId = "asset-${System.currentTimeMillis()}",
                        uri = file.absolutePath,
                        mimeType = mime,
                        sizeBytes = file.length(),
                        kind = AssetKind.IMAGE,
                        fastFingerprint = fingerprint,
                        durationUs = 0L,
                        width = bounds.outWidth.coerceAtLeast(0),
                        height = bounds.outHeight.coerceAtLeast(0),
                        rotationDegrees = 0,
                        name = file.name,
                    )
                } else {
                    val probe = runCatching { MediaImportProbe.probe(file.absolutePath) }.getOrNull()
                    val retriever =
                        runCatching {
                            MediaMetadataRetriever().apply { setDataSource(file.absolutePath) }
                        }.getOrNull()
                    val durationMs =
                        probe?.durationUs?.let { it / 1000L }
                            ?: retriever
                                ?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                ?.toLongOrNull()
                            ?: 0L
                    val width =
                        probe?.width?.takeIf { it > 0 }
                            ?: retriever
                                ?.extractMetadata(
                                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
                                )?.toIntOrNull()
                            ?: 0
                    val height =
                        probe?.height?.takeIf { it > 0 }
                            ?: retriever
                                ?.extractMetadata(
                                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
                                )?.toIntOrNull()
                            ?: 0
                    val rotationDegrees = probe?.rotationDegrees ?: 0
                    val sourceFps =
                        probe
                            ?.fps
                            ?.takeIf { it > 0.0 }
                            ?.toInt()
                            ?.coerceIn(1, 120)
                            ?: runCatching { retriever?.extractMetadata(21)?.toIntOrNull() }.getOrNull()?.takeIf {
                                it in
                                    1..120
                            }
                            ?: 30
                    retriever?.runCatching { release() }
                    importedSourceFps = sourceFps
                    importedSourceVfr = probe?.isVfr ?: false
                    importedSourceVideoMime = probe?.videoMime
                    MediaAssetDescriptor(
                        assetId = "asset-${System.currentTimeMillis()}",
                        uri = file.absolutePath,
                        mimeType = mime,
                        sizeBytes = file.length(),
                        kind = AssetKind.VIDEO,
                        fastFingerprint = probe?.fastFingerprint ?: MediaImportProbe.computeFastFingerprint(file),
                        durationUs = if (probe != null) probe.durationUs else durationMs * 1000L,
                        width = width,
                        height = height,
                        rotationDegrees = rotationDegrees,
                        colorStandard = probe?.colorStandard ?: com.kinetix3d.model.ColorStandard.UNKNOWN,
                        colorTransfer = probe?.colorTransfer ?: com.kinetix3d.model.ColorTransfer.UNKNOWN,
                        colorRange = probe?.colorRange ?: com.kinetix3d.model.ColorRange.UNKNOWN,
                        name = file.name,
                    )
                }
            }
        }.onSuccess { asset ->
            activeMediaPath = asset.uri
            val updated = demoState.copy(mediaPool = demoState.mediaPool.putting(asset.assetId, asset))
            applyEdit(updated)
            // automated test fixtures must never overwrite persisted source_path
            if (persistToPrefs) {
                prefs.edit().putString("source_path", asset.uri).apply()
                val store = projectStore
                if (store != null) {
                    scope.launch {
                        runCatching { store.recordSnapshot(updated) }
                            .onSuccess { persistenceStatus = "asset added" }
                            .onFailure { persistenceStatus = "save failed" }
                    }
                }
            }
            importStatus = "imported"
            android.util.Log.d(
                "KinetixProxy",
                "imported asset=${asset.assetId} path=${asset.uri} mime=${asset.mimeType}",
            )
            val proxyFps = importedSourceFps.coerceIn(1, 120)
            if (asset.kind == AssetKind.VIDEO && !proxyBySource.containsKey(asset.uri)) {
                val profile = deviceProfile ?: DeviceCapabilityProfile.tier2Default()
                val mimeForDecision = importedSourceVideoMime ?: asset.mimeType
                val vMime =
                    when {
                        mimeForDecision.contains("hevc", ignoreCase = true) ||
                            mimeForDecision.contains("h265", ignoreCase = true) -> {
                            com.kinetix3d.model.VideoMime.HEVC
                        }

                        mimeForDecision.contains("av01", ignoreCase = true) ||
                            mimeForDecision.contains("av1", ignoreCase = true) -> {
                            com.kinetix3d.model.VideoMime.AV1
                        }

                        else -> {
                            com.kinetix3d.model.VideoMime.H264
                        }
                    }
                if (ProxyDecisionPolicy.shouldProxy(
                        vfr = importedSourceVfr,
                        width = asset.width,
                        height = asset.height,
                        fps = proxyFps.toDouble(),
                        mime = vMime,
                        profile = profile,
                    )
                ) {
                    val (w, h) =
                        ProxyDecisionPolicy.targetSize(
                            asset.width,
                            asset.height,
                            profile.tier,
                            profile.largeMemoryClassMb,
                        )
                    val key = ProxyDecisionPolicy.cacheKey(asset.fastFingerprint ?: asset.assetId, h, proxyFps)
                    val cacheDir = File(context.getExternalFilesDir(null), "proxies")
                    cacheDir.mkdirs()
                    val out = File(cacheDir, "$key.mp4")
                    if (out.isFile) {
                        proxyBySource = proxyBySource + (asset.uri to out.absolutePath)
                        android.util.Log.d("KinetixProxy", "reuse cached proxy path=${out.absolutePath}")
                        importStatus = "proxy ready"
                    } else {
                        android.util.Log.d("KinetixProxy", "proxy start source=${asset.uri} out=${out.absolutePath}")
                        proxyBuilding = true
                        val worker =
                            AllIntraProxyWorker(
                                sourcePath = asset.uri,
                                targetWidth = w,
                                targetHeight = h,
                                cfrFps = proxyFps,
                                bitRate = ProxyDecisionPolicy.targetBitRate(proxyFps.toDouble()),
                                outputPath = out.absolutePath,
                                decoderPool = decoderPool,
                                canRun = canStartProxy,
                                onComplete = { path ->
                                    proxyBySource = proxyBySource + (asset.uri to path)
                                    val updatedState =
                                        demoState.copy(
                                            mediaPool =
                                                demoState.mediaPool.putting(
                                                    asset.assetId,
                                                    (demoState.mediaPool[asset.assetId] ?: asset).copy(proxyUri = path),
                                                ),
                                        )
                                    demoState = updatedState
                                    proxyBuilding = false
                                    proxyWorker?.let { onUnregisterProxyWorker(it) }
                                    proxyWorker = null
                                    importStatus = "proxy ready"
                                    android.util.Log.d("KinetixProxy", "proxy ready path=$path")
                                },
                                onFailure = { err ->
                                    proxyBuilding = false
                                    proxyWorker?.let { onUnregisterProxyWorker(it) }
                                    proxyWorker = null
                                    importStatus = "proxy failed: ${err.message}"
                                    android.util.Log.w("KinetixProxy", "proxy failed", err)
                                },
                            )
                        proxyWorker?.let { onUnregisterProxyWorker(it) }
                        onRegisterProxyWorker(worker)
                        proxyWorker = worker
                        worker.start()
                    }
                }
            }
        }.onFailure {
            importStatus = "import failed: ${it.message}"
        }.getOrNull()

    // Phase 5D: KPRS .kpreset SAF import/export (zero Activity coupling in PresetPackageManager)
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

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                proxyWorker?.cancel()
                proxyWorker = null
                proxyBuilding = false
                scope.launch {
                    val imported =
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val mime = context.contentResolver.getType(uri).orEmpty()
                                val extension =
                                    when {
                                        mime.contains("png") -> "png"
                                        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                                        mime.contains("quicktime") -> "mov"
                                        else -> "mp4"
                                    }
                                val target =
                                    File(
                                        context.getExternalFilesDir(null),
                                        "kinetix-import-${System.currentTimeMillis()}.$extension",
                                    )
                                context.contentResolver.openInputStream(uri)?.use { input ->
                                    target.outputStream().use { output -> input.copyTo(output) }
                                } ?: error("Unable to open the selected file")
                                val displayName =
                                    context.contentResolver
                                        .query(
                                            uri,
                                            arrayOf(OpenableColumns.DISPLAY_NAME),
                                            null,
                                            null,
                                            null,
                                        )?.use { cursor ->
                                            if (cursor.moveToFirst()) cursor.getString(0) else null
                                        }?.takeIf { it.isNotBlank() }
                                        ?: target.name
                                val kind = if (mime.startsWith("image/")) AssetKind.IMAGE else AssetKind.VIDEO
                                if (kind == AssetKind.IMAGE) {
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeFile(target.absolutePath, bounds)
                                    val fingerprint = MediaImportProbe.computeFastFingerprint(target)
                                    importedSourceFps = 30
                                    importedSourceVfr = false
                                    importedSourceVideoMime = null
                                    MediaAssetDescriptor(
                                        assetId = "asset-${System.currentTimeMillis()}",
                                        uri = target.absolutePath,
                                        mimeType = mime.ifBlank { "image/*" },
                                        sizeBytes = target.length(),
                                        kind = AssetKind.IMAGE,
                                        fastFingerprint = fingerprint,
                                        durationUs = 0L,
                                        width = bounds.outWidth.coerceAtLeast(0),
                                        height = bounds.outHeight.coerceAtLeast(0),
                                        rotationDegrees = 0,
                                        name = displayName,
                                    )
                                } else {
                                    val probe = runCatching { MediaImportProbe.probe(target.absolutePath) }.getOrNull()
                                    val retriever =
                                        runCatching {
                                            MediaMetadataRetriever().apply {
                                                setDataSource(
                                                    target.absolutePath,
                                                )
                                            }
                                        }.getOrNull()
                                    val durationMs =
                                        probe?.durationUs?.let { it / 1000L }
                                            ?: retriever
                                                ?.extractMetadata(
                                                    MediaMetadataRetriever.METADATA_KEY_DURATION,
                                                )?.toLongOrNull()
                                            ?: 0L
                                    val width =
                                        probe?.width?.takeIf { it > 0 }
                                            ?: retriever
                                                ?.extractMetadata(
                                                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
                                                )?.toIntOrNull()
                                            ?: 0
                                    val height =
                                        probe?.height?.takeIf { it > 0 }
                                            ?: retriever
                                                ?.extractMetadata(
                                                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
                                                )?.toIntOrNull()
                                            ?: 0
                                    val rotationDegrees = probe?.rotationDegrees ?: 0
                                    val sourceFps =
                                        probe
                                            ?.fps
                                            ?.takeIf { it > 0.0 }
                                            ?.toInt()
                                            ?.coerceIn(1, 120)
                                            ?: runCatching {
                                                retriever
                                                    ?.extractMetadata(
                                                        21,
                                                    )?.toIntOrNull()
                                            }.getOrNull()?.takeIf {
                                                it in
                                                    1..120
                                            }
                                            ?: 30
                                    retriever?.runCatching { release() }
                                    importedSourceFps = sourceFps
                                    importedSourceVfr = probe?.isVfr ?: false
                                    importedSourceVideoMime = probe?.videoMime
                                    MediaAssetDescriptor(
                                        assetId = "asset-${System.currentTimeMillis()}",
                                        uri = target.absolutePath,
                                        mimeType = mime.ifBlank { "video/mp4" },
                                        sizeBytes = target.length(),
                                        kind = AssetKind.VIDEO,
                                        fastFingerprint =
                                            probe?.fastFingerprint ?: MediaImportProbe.computeFastFingerprint(target),
                                        durationUs = if (probe != null) probe.durationUs else durationMs * 1000L,
                                        width = width,
                                        height = height,
                                        rotationDegrees = rotationDegrees,
                                        colorStandard =
                                            probe?.colorStandard ?: com.kinetix3d.model.ColorStandard.UNKNOWN,
                                        colorTransfer =
                                            probe?.colorTransfer ?: com.kinetix3d.model.ColorTransfer.UNKNOWN,
                                        colorRange = probe?.colorRange ?: com.kinetix3d.model.ColorRange.UNKNOWN,
                                        name = displayName,
                                    )
                                }
                            }
                        }
                    imported
                        .onSuccess { asset ->
                            selectAssetForPreview(asset, persistToPrefs = true, persistToStore = true)
                            importStatus = "imported"
                            val proxyFps = importedSourceFps.coerceIn(1, 120)
                            Log.d(
                                "KinetixProxy",
                                "import kind=${asset.kind} ${asset.width}x${asset.height} " +
                                    "mime=${asset.mimeType} sourceFps=$proxyFps " +
                                    "tier=${(deviceProfile ?: DeviceCapabilityProfile.tier2Default()).tier}",
                            )
                            if (asset.kind == AssetKind.VIDEO && !proxyBySource.containsKey(asset.uri)) {
                                val profile = deviceProfile ?: DeviceCapabilityProfile.tier2Default()
                                val mimeForDecision = importedSourceVideoMime ?: asset.mimeType
                                val mime =
                                    when {
                                        mimeForDecision.contains("hevc", ignoreCase = true) ||
                                            mimeForDecision.contains("h265", ignoreCase = true) -> {
                                            com.kinetix3d.model.VideoMime.HEVC
                                        }

                                        mimeForDecision.contains("av01", ignoreCase = true) ||
                                            mimeForDecision.contains("av1", ignoreCase = true) -> {
                                            com.kinetix3d.model.VideoMime.AV1
                                        }

                                        else -> {
                                            com.kinetix3d.model.VideoMime.H264
                                        }
                                    }
                                if (ProxyDecisionPolicy.shouldProxy(
                                        vfr = importedSourceVfr,
                                        width = asset.width,
                                        height = asset.height,
                                        fps = proxyFps.toDouble(),
                                        mime = mime,
                                        profile = profile,
                                    )
                                ) {
                                    val (w, h) =
                                        ProxyDecisionPolicy.targetSize(
                                            asset.width,
                                            asset.height,
                                            profile.tier,
                                            profile.largeMemoryClassMb,
                                        )
                                    val key =
                                        ProxyDecisionPolicy.cacheKey(
                                            asset.fastFingerprint ?: asset.assetId,
                                            h,
                                            proxyFps,
                                        )
                                    val cacheDir = File(context.getExternalFilesDir(null), "proxies")
                                    cacheDir.mkdirs()
                                    val out = File(cacheDir, "$key.mp4")
                                    if (out.isFile) {
                                        proxyBySource = proxyBySource + (asset.uri to out.absolutePath)
                                        Log.d("KinetixProxy", "reuse cached proxy ${out.name}")
                                    } else {
                                        Log.d("KinetixProxy", "starting proxy ${w}x$h -> ${out.name}")
                                        proxyBuilding = true
                                        val worker =
                                            AllIntraProxyWorker(
                                                sourcePath = asset.uri,
                                                targetWidth = w,
                                                targetHeight = h,
                                                cfrFps = proxyFps,
                                                bitRate = ProxyDecisionPolicy.targetBitRate(proxyFps.toDouble()),
                                                outputPath = out.absolutePath,
                                                decoderPool = decoderPool,
                                                canRun = canStartProxy,
                                                onComplete = { path ->
                                                    proxyBySource = proxyBySource + (asset.uri to path)
                                                    val updatedState =
                                                        demoState.copy(
                                                            mediaPool =
                                                                demoState.mediaPool.putting(
                                                                    asset.assetId,
                                                                    (demoState.mediaPool[asset.assetId] ?: asset).copy(
                                                                        proxyUri = path,
                                                                    ),
                                                                ),
                                                        )
                                                    demoState = updatedState
                                                    proxyBuilding = false
                                                    proxyWorker?.let { onUnregisterProxyWorker(it) }
                                                    proxyWorker = null
                                                    importStatus = "proxy ready"
                                                    projectStore?.let { store ->
                                                        scope.launch {
                                                            runCatching { store.recordSnapshot(updatedState) }
                                                        }
                                                    }
                                                    Log.d("KinetixProxy", "proxy ready $path")
                                                },
                                                onFailure = { err ->
                                                    proxyBuilding = false
                                                    proxyWorker?.let { onUnregisterProxyWorker(it) }
                                                    proxyWorker = null
                                                    importStatus = "proxy failed: ${err.message}"
                                                    Log.w("KinetixProxy", "proxy failed", err)
                                                },
                                            )
                                        proxyWorker = worker
                                        onRegisterProxyWorker(worker)
                                        worker.start()
                                    }
                                }
                            }
                        }.onFailure { error ->
                            importStatus = "import failed: ${error.message}"
                        }
                }
            }
        }

    // Phase 6D: .glb import for the Filament 3D stage inspector.
    val glbImportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importedGlbUri = uri.toString()
        }

    val addMarker: () -> Unit = {
        val updated = ProjectEditor.addMarker(demoState, playheadUsState.longValue)
        if (updated != demoState) {
            applyEdit(updated)
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "marker added" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val removeAsset: (String) -> Unit = { assetId ->
        val updated = demoState.copy(mediaPool = demoState.mediaPool.remove(assetId))
        if (updated != demoState) {
            applyEdit(updated)
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "asset removed" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val removeMarker: (String) -> Unit = { markerId ->
        val updated = ProjectEditor.removeMarker(demoState, markerId)
        if (updated != demoState) {
            applyEdit(updated)
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "marker removed" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val addOverlay: () -> Unit = {
        val track =
            timelineProject.tracks.firstOrNull { it.name == "V2" && it.type == "VIDEO" }
                ?: timelineProject.tracks.firstOrNull { it.type == "VIDEO" }
        val path = activeMediaPath
        if (track != null && path != null) {
            val assetId =
                demoState.mediaPool.values
                    .firstOrNull { it.uri == path }
                    ?.assetId ?: path
            val updated =
                ProjectEditor.addClip(
                    state = demoState,
                    trackId = track.name,
                    startUs = playheadUsState.longValue,
                    durationUs = 3_000_000L,
                    sourceInUs = 500_000L,
                    assetId = assetId,
                )
            if (updated != demoState) {
                applyEdit(updated)
                val store = projectStore
                if (store != null) {
                    scope.launch {
                        runCatching { store.recordSnapshot(updated) }
                            .onSuccess { persistenceStatus = "overlay added" }
                            .onFailure { persistenceStatus = "save failed" }
                    }
                }
            }
        }
    }
    val addAssetToTimeline: (MediaAssetDescriptor) -> Unit = { asset ->
        val track =
            timelineProject.tracks.firstOrNull { it.name == "V1" && it.type == "VIDEO" }
                ?: timelineProject.tracks.firstOrNull { it.type == "VIDEO" }
        if (track != null) {
            val duration =
                if (asset.durationUs > 0L) minOf(asset.durationUs, 5_000_000L) else 3_000_000L
            val updated =
                ProjectEditor.addClip(
                    state = demoState,
                    trackId = track.name,
                    startUs = playheadUsState.longValue,
                    durationUs = duration,
                    sourceInUs = 0L,
                    assetId = asset.assetId,
                )
            if (updated != demoState) {
                applyEdit(updated)
                val store = projectStore
                if (store != null) {
                    scope.launch {
                        runCatching { store.recordSnapshot(updated) }
                            .onSuccess { persistenceStatus = "asset added" }
                            .onFailure { persistenceStatus = "save failed" }
                    }
                }
            }
        }
    }
    val splitClip: (String) -> Unit = { id ->
        val before = demoState
        val updated = ProjectEditor.splitClip(before, id, playheadUsState.longValue)
        if (updated != before) {
            val newId =
                updated
                    .activeComposition()
                    .clips.keys
                    .firstOrNull { it !in before.activeComposition().clips }
            val left = updated.activeComposition().clips[id]
            val right = newId?.let { updated.activeComposition().clips[it] }
            applyEdit(updated)
            selectedClipId = newId ?: id
            val store = projectStore
            if (left != null && right != null && store != null) {
                scope.launch {
                    runCatching { store.recordClipSplit(updated, left, right) }
                        .onSuccess { persistenceStatus = "saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val splitAll: () -> Unit = {
        val updated = ProjectEditor.splitAll(demoState, playheadUsState.longValue)
        if (updated != demoState) {
            applyEdit(updated)
            selectedClipId = null
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "split all saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val rippleTrim: (String) -> Unit = { id ->
        val clip = timelineProject.tracks.flatMap { it.clips }.firstOrNull { it.id == id }
        if (clip != null) {
            val updated =
                ProjectEditor.rippleTrimOut(
                    demoState,
                    id,
                    clip.startUs + clip.durationUs - KEY_SEEK_STEP_US,
                )
            if (updated != demoState) {
                applyEdit(updated)
                val store = projectStore
                if (store != null) {
                    scope.launch {
                        runCatching { store.recordSnapshot(updated) }
                            .onSuccess { persistenceStatus = "ripple saved" }
                            .onFailure { persistenceStatus = "save failed" }
                    }
                }
            }
        }
    }
    val moveSelected: (Long) -> Unit = { deltaUs ->
        val id = selectedClipId
        val clip = id?.let { clipId -> timelineProject.tracks.flatMap { it.clips }.firstOrNull { it.id == clipId } }
        if (id != null && clip != null) {
            val updated = ProjectEditor.moveClip(demoState, id, (clip.startUs + deltaUs).coerceAtLeast(0L))
            if (updated != demoState) {
                applyEdit(updated)
                val store = projectStore
                if (store != null) {
                    scope.launch {
                        runCatching { store.recordSnapshot(updated) }
                            .onSuccess { persistenceStatus = "moved" }
                            .onFailure { persistenceStatus = "save failed" }
                    }
                }
            }
        }
    }
    val slipClip: (String, Long) -> Unit = { id, delta ->
        val updated = ProjectEditor.slipClip(demoState, id, delta)
        if (updated != demoState) {
            applyEdit(updated)
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "slipped" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val slideClip: (String, Long) -> Unit = { id, delta ->
        val updated = ProjectEditor.slideClip(demoState, id, delta)
        if (updated != demoState) {
            applyEdit(updated)
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "slid" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val detachAudio: (String) -> Unit = { id ->
        val updated = ProjectEditor.detachAudio(demoState, id)
        if (updated != demoState) {
            applyEdit(updated)
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(updated) }
                        .onSuccess { persistenceStatus = "audio detached" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val deleteClip: (String) -> Unit = { id ->
        val updated = ProjectEditor.removeClip(demoState, id)
        if (updated != demoState) {
            applyEdit(updated)
            selectedClipId = null
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordClipDelete(updated, id) }
                        .onSuccess { persistenceStatus = "saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val cycleClip: () -> Unit = {
        val ids = timelineProject.tracks.flatMap { it.clips }.map { it.id }
        if (ids.isNotEmpty()) {
            val index = ids.indexOf(selectedClipId)
            selectedClipId = ids[(index + 1) % ids.size]
        }
    }
    val undo: () -> Unit = {
        val previous = undoStack.removeLastOrNull()
        if (previous != null) {
            redoStack.add(demoState)
            demoState = previous
            selectedClipId = null
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(previous) }
                        .onSuccess { persistenceStatus = "undo saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }
    val redo: () -> Unit = {
        val next = redoStack.removeLastOrNull()
        if (next != null) {
            undoStack.add(demoState)
            demoState = next
            selectedClipId = null
            val store = projectStore
            if (store != null) {
                scope.launch {
                    runCatching { store.recordSnapshot(next) }
                        .onSuccess { persistenceStatus = "redo saved" }
                        .onFailure { persistenceStatus = "save failed" }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        repeat(3) {
            runCatching { focusRequester.requestFocus() }
            withFrameNanos { }
        }
    }

    LaunchedEffect(renderView, activeSourcePath) {
        renderView?.setSourcePath(activeSourcePath)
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
    DisposableEffect(originalSourcePath) {
        val playback = originalSourcePath?.let { AudioPlayback(it) }
        playback?.setEq(eqLowDb, eqMidDb, eqHighDb)
        audioPlayback = playback
        onDispose {
            playback?.close()
            audioPlayback = null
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
        audioPlayback?.setEq(eqLowDb, eqMidDb, eqHighDb)
    }

    LaunchedEffect(isPlaying, audioPlayback) {
        val playback = audioPlayback
        if (isPlaying) {
            playback?.start(playheadUsState.longValue)
            playback?.setVolume(if (muted) 0f else 1f)
        } else {
            playback?.stop()
        }
    }

    LaunchedEffect(muted, audioPlayback) {
        audioPlayback?.setVolume(if (muted) 0f else 1f)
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
        val peaksDir = File(context.cacheDir, "peaks")
        val thumbUpdates = mutableMapOf<String, ImageBitmap>()
        val waveUpdates = mutableMapOf<String, FloatArray>()
        withContext(Dispatchers.IO) {
            peaksDir.mkdirs()
            for ((assetKey, uri, fastFingerprint) in distinctAssets) {
                if (!thumbnailsByPath.containsKey(uri)) {
                    extractThumbnail(uri, 0L)?.let { thumbUpdates[uri] = it.asImageBitmap() }
                }
                if (!waveformsByPath.containsKey(uri)) {
                    val fp = fastFingerprint ?: assetKey
                    waveUpdates[uri] =
                        WaveformGenerator.generateOrLoadCached(uri, fp, peaksDir, 256)
                }
            }
        }
        if (thumbUpdates.isNotEmpty()) thumbnailsByPath = thumbnailsByPath + thumbUpdates
        if (waveUpdates.isNotEmpty()) waveformsByPath = waveformsByPath + waveUpdates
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
        when (val result = runCatching { store.loadResult() }.getOrNull()) {
            null, LoadResult.NotFound -> {
                runCatching { store.save(demoState) }
                persistenceStatus = "new project saved"
            }

            is LoadResult.Corrupt -> {
                // Non-destructive recovery: the corrupt file was renamed aside, never overwritten.
                corruptProjectNotice =
                    "Project file was corrupt. A backup was kept as ${result.backupFile.name}."
                persistenceStatus = "corrupt project recovered"
            }

            is LoadResult.Loaded -> {
                val recovered = runCatching { store.recover(result.state) }.getOrDefault(result.state)
                demoState = recovered
                val hydrated =
                    withContext(Dispatchers.IO) {
                        recovered.mediaPool.values
                            .mapNotNull { asset ->
                                val p = asset.proxyUri
                                if (p != null && File(p).isFile) asset.uri to p else null
                            }.toMap()
                    }
                if (hydrated.isNotEmpty()) proxyBySource = proxyBySource + hydrated
                persistenceStatus = "restored ${recovered.projectId}"
            }
        }
    }

    val recompCount = remember { intArrayOf(0) }
    SideEffect {
        recompCount[0]++
        Log.d("KinetixRecomp", "scope=KinetixStudioApp count=${recompCount[0]}")
    }

    val currentOverlayClip by rememberUpdatedState(overlayClip)
    val currentIsPlaying by rememberUpdatedState(isPlaying)

    LaunchedEffect(renderView, deviceProfile) {
        val view = renderView ?: return@LaunchedEffect
        view.setDeviceProfile(deviceProfile ?: DeviceCapabilityProfile.tier2Default())
    }
    // Phase 5D: Node Studio edits flow into the same render graph; workspace swaps never reset it.
    val effectiveNodeGraph = resolveEffectiveNodeGraph(nodeStudioGraphState, demoGraph)
    LaunchedEffect(renderView, demoState, effectiveNodeGraph, previewScale) {
        val view = renderView ?: return@LaunchedEffect
        view.setProjectState(demoState, effectiveNodeGraph)
        view.setPreviewScale(previewScale)
    }
    // Phase 5D A/B viewer split: imperative forward, KinetixRecomp stays 0.
    val activeCompareNodeId =
        compareNodeId ?: effectiveNodeGraph.nodes.keys.firstOrNull { it != effectiveNodeGraph.outputNodeId }
    LaunchedEffect(renderView, viewerSplitEnabled, activeCompareNodeId, effectiveNodeGraph) {
        val view = renderView ?: return@LaunchedEffect
        view.setViewerSplit(
            compareNodeId = if (viewerSplitEnabled) activeCompareNodeId else null,
            splitFraction = splitFractionState.floatValue,
        )
    }
    LaunchedEffect(renderView, activeSourcePath) {
        val view = renderView ?: return@LaunchedEffect
        view.setSourcePath(activeSourcePath)
    }
    LaunchedEffect(renderView, onionSkinEnabled) {
        renderView?.setOnionSkinConfig(OnionSkinConfig(enabled = onionSkinEnabled))
    }
    LaunchedEffect(renderView, selectedEffects, overlayClip, overlaySourcePath) {
        val view = renderView ?: return@LaunchedEffect
        view.setOverlaySourcePath(
            if (selectedEffects == listOf("composite") && overlayClip != null) {
                overlaySourcePath
            } else {
                null
            },
        )
    }
    LaunchedEffect(renderView) {
        val view = renderView ?: return@LaunchedEffect
        snapshotFlow {
            val pts = playheadUsState.longValue
            val overlayPts =
                currentOverlayClip?.let { clip ->
                    clip.sourceInUs + (pts - clip.startUs)
                } ?: 0L
            PlaybackPushState(pts, overlayPts, currentIsPlaying)
        }.collect { state ->
            view.setPlaybackState(state.playheadUs, state.overlayPtsUs, state.playing)
        }
    }

    LaunchedEffect(debugAutomation) {
        val cfg = debugAutomation ?: return@LaunchedEffect
        val importedAsset =
            cfg.importPath?.let { path ->
                importMediaFile(File(path), persistToPrefs = false)?.also { asset ->
                    // Automated runs never pollute kinetix.xml or projects/demo.
                    selectAssetForPreview(asset, persistToPrefs = false, persistToStore = false)
                }
            }
        if (cfg.fullscreen) {
            previewFullscreen = true
        }
        if (cfg.autoPlay) {
            isPlaying = true
        }
        if (cfg.openTrackpad) {
            sidePanelTab = TRACKPAD_TAB
            lowerDeckTab = LOWER_DECK_TRACKPAD
        }
        if (cfg.openGraphEditor) {
            sidePanelTab = CURVE_TAB
            lowerDeckTab = LOWER_DECK_CURVE
        }
        if (cfg.enableOnionSkin) {
            onionSkinEnabled = true
        }
        if (cfg.enablePolygonPen) {
            viewportOverlayModeState.value = ViewportOverlayMode.POLYGON_PEN
        }
        // Phase 5D Node Studio workspace (clock stays hoisted across the swap)
        if (cfg.openNodeStudio) {
            workspaceModeState.value = StudioWorkspaceMode.NODE_STUDIO
        }
        // Phase 5D operator deep search sheet
        if (cfg.openOperatorSearch) {
            showOperatorSearch = true
        }
        // Phase 5D A/B viewer split: switch workspace back to TIMELINE, show preview,
        // close any open modal/search sheet BEFORE enabling split so it is never occluded.
        if (cfg.enableViewerSplit) {
            workspaceModeState.value = StudioWorkspaceMode.TIMELINE
            previewVisibleState.value = true
            previewFullscreen = false
            showOperatorSearch = false
            operatorSearchActive = false
            showPresetManager = false
            showShortcuts = false
            showSettings = false
            showProjects = false
            showMedia = false
            showMarkers = false
            showEq = false
            showPortraitSheet = false
            tagAssetId = null
            precisionPillActive = false
            // mutually exclusive with pen/loupe
            if (viewportOverlayModeState.value == ViewportOverlayMode.POLYGON_PEN) {
                viewportOverlayModeState.value = ViewportOverlayMode.NONE
            }
            loupeActive = false
            renderView?.setLoupeSpec(LoupeSpec())
            compareNodeId =
                compareNodeId
                    ?: effectiveNodeGraph.nodes.keys.firstOrNull { it != effectiveNodeGraph.outputNodeId }
            viewportOverlayModeState.value = ViewportOverlayMode.VIEWER_SPLIT
            renderView?.setViewerSplit(
                compareNodeId =
                    compareNodeId ?: effectiveNodeGraph.nodes.keys.firstOrNull {
                        it != effectiveNodeGraph.outputNodeId
                    },
                splitFraction = splitFractionState.floatValue,
            )
        }
        // Phase 6D: export studio sheet
        if (cfg.openExportSheet) {
            showExportSheet = true
        }
        // Phase 6D: 3D stage preview must never be occluded by a modal/workspace swap.
        if (cfg.openStage3D) {
            showExportSheet = false
            showGlslEditor = false
            workspaceModeState.value = StudioWorkspaceMode.TIMELINE
            previewVisibleState.value = true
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
                nodeStudioGraphState = g.copy(nodes = nodes)
            }
            viewportOverlayModeState.value = ViewportOverlayMode.STAGE_3D_CAMERA
        }
        // Phase 6D: live GLSL editor (export sheet closes first).
        if (cfg.openGlslEditor) {
            showExportSheet = false
            showGlslEditor = true
        }
        // TASK-006F: deterministic paused-frame debug extras (Gate B). Forced last
        // so it always wins over autoplay: exact pts + exact FX selection.
        if (cfg.debugFx != null || cfg.seekUs >= 0L) {
            isPlaying = false
            onPlayheadChange(cfg.seekUs.takeIf { it >= 0L } ?: 2_000_000L)
            cfg.debugFx?.let { fx ->
                nodeStudioGraphState = null
                selectedEffects =
                    if (fx == "clean") {
                        emptyList()
                    } else {
                        fx.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    }
            }
        }
        if (cfg.exportInUs >= 0L && cfg.exportOutUs > cfg.exportInUs) {
            inPointUs = cfg.exportInUs
            outPointUs = cfg.exportOutUs
            val sourceUri = importedAsset?.uri ?: activeMediaPath
            if (sourceUri != null) {
                onExport(
                    ExportRequest(
                        sourcePath = sourceUri,
                        startUs = cfg.exportInUs,
                        durationUs = cfg.exportOutUs - cfg.exportInUs,
                        width = exportWidth,
                        height = exportHeight,
                        fps = settings.fps,
                        effects = selectedEffects,
                        overlayPath = if (selectedEffects == listOf("composite")) overlaySourcePath else null,
                        overlayPtsOffsetUs =
                            if (selectedEffects == listOf("composite")) {
                                overlayClip?.let { it.sourceInUs - it.startUs } ?: 0L
                            } else {
                                0L
                            },
                        bitRate = exportBitRate,
                        format =
                            cfg.exportFormat
                                ?.let { name -> runCatching { ExportFormat.valueOf(name) }.getOrNull() }
                                ?: ExportFormat.MP4_H264,
                    ),
                )
                if (cfg.cancelAfterMs > 0L) {
                    delay(cfg.cancelAfterMs)
                    onCancelExport()
                }
            }
        }
    }

    KinetixTheme {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = StudioBackground,
        ) { innerPadding ->
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { rootCoordsHolder[0] = it },
            ) {
                BoxWithConstraints(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .displayCutoutPadding()
                            .imePadding()
                            .focusRequester(focusRequester)
                            .focusable()
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val hasModalDialog =
                                    tagAssetId != null ||
                                        showSettings ||
                                        showProjects ||
                                        showMedia ||
                                        showMarkers ||
                                        showShortcuts ||
                                        showEq ||
                                        showPortraitSheet ||
                                        precisionPillActive ||
                                        // Phase 5D: operator search sheet + preset manager suppress hw keys
                                        showOperatorSearch ||
                                        operatorSearchActive ||
                                        showPresetManager ||
                                        // Phase 6D: export studio + live GLSL editor
                                        showExportSheet ||
                                        showGlslEditor
                                if (isTextInputFocused || hasModalDialog) {
                                    return@onPreviewKeyEvent false
                                }
                                if (event.isCtrlPressed && event.key == Key.Z) {
                                    if (event.isShiftPressed) redo() else undo()
                                    return@onPreviewKeyEvent true
                                }
                                when (event.key) {
                                    Key.C -> {
                                        cycleClip()
                                        true
                                    }

                                    Key.S -> {
                                        if (event.isShiftPressed) splitAll() else selectedClipId?.let(splitClip)
                                        true
                                    }

                                    Key.R -> {
                                        selectedClipId?.let(rippleTrim)
                                        true
                                    }

                                    Key.D -> {
                                        selectedClipId?.let(detachAudio)
                                        true
                                    }

                                    Key.Comma -> {
                                        selectedClipId?.let { slipClip(it, -KEY_SEEK_STEP_US) }
                                        true
                                    }

                                    Key.Period -> {
                                        selectedClipId?.let { slipClip(it, KEY_SEEK_STEP_US) }
                                        true
                                    }

                                    Key.Semicolon -> {
                                        selectedClipId?.let { slideClip(it, -KEY_SEEK_STEP_US) }
                                        true
                                    }

                                    Key.Apostrophe -> {
                                        selectedClipId?.let { slideClip(it, KEY_SEEK_STEP_US) }
                                        true
                                    }

                                    Key.I -> {
                                        inPointUs = playheadUsState.longValue
                                        true
                                    }

                                    Key.O -> {
                                        outPointUs = playheadUsState.longValue
                                        true
                                    }

                                    Key.Delete, Key.Backspace -> {
                                        selectedClipId?.let(deleteClip)
                                        true
                                    }

                                    Key.Spacebar -> {
                                        isPlaying = !isPlaying
                                        true
                                    }

                                    Key.MoveHome -> {
                                        onPlayheadChange(0L)
                                        true
                                    }

                                    Key.DirectionLeft -> {
                                        if (event.isShiftPressed) {
                                            moveSelected(-KEY_SEEK_STEP_US)
                                        } else {
                                            onPlayheadChange(
                                                (playheadUsState.longValue - KEY_SEEK_STEP_US).coerceAtLeast(0L),
                                            )
                                        }
                                        true
                                    }

                                    Key.DirectionRight -> {
                                        if (event.isShiftPressed) {
                                            moveSelected(KEY_SEEK_STEP_US)
                                        } else {
                                            onPlayheadChange(
                                                (playheadUsState.longValue + KEY_SEEK_STEP_US).coerceAtMost(
                                                    timelineProject.durationUs,
                                                ),
                                            )
                                        }
                                        true
                                    }

                                    else -> {
                                        false
                                    }
                                }
                            },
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
                    val topBar: @Composable (Modifier) -> Unit = { mod ->
                        Row(
                            modifier = mod.fillMaxWidth().padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "Kinetix3D",
                                    color = KinetixCyan,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                Box(
                                    modifier =
                                        Modifier
                                            .background(ObsidianCard, RoundedCornerShape(999.dp))
                                            .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                            .clickable { showProjects = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = "${demoState.activeComposition().name} ▾",
                                        color = InkPrimary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            ObsidianIconButton(
                                icon = StudioIcons.Undo,
                                contentDescription = "Undo",
                                onClick = { undo() },
                                minTouchTarget = minTouchTarget,
                                enabled = undoStack.isNotEmpty(),
                                tint = InkSecondary,
                            )
                            ObsidianIconButton(
                                icon = StudioIcons.Redo,
                                contentDescription = "Redo",
                                onClick = { redo() },
                                minTouchTarget = minTouchTarget,
                                enabled = redoStack.isNotEmpty(),
                                tint = InkSecondary,
                            )
                            ObsidianIconButton(
                                icon = StudioIcons.Settings,
                                contentDescription = "Settings",
                                onClick = { showSettings = true },
                                minTouchTarget = minTouchTarget,
                                tint = InkSecondary,
                            )
                            if (studioLayoutMode == StudioLayoutMode.COMPACT_PORTRAIT) {
                                ObsidianIconButton(
                                    icon = StudioIcons.Sliders,
                                    contentDescription = "Inspector",
                                    onClick = { showPortraitSheet = true },
                                    minTouchTarget = minTouchTarget,
                                    tint = InkSecondary,
                                )
                            }
                            // Phase 5D: TIMELINE <-> NODE_STUDIO workspace toggle (clock stays hoisted)
                            ObsidianSegmentedBar(
                                items = listOf("Timeline", "Node Studio"),
                                selectedIndex =
                                    if (workspaceModeState.value ==
                                        StudioWorkspaceMode.NODE_STUDIO
                                    ) {
                                        1
                                    } else {
                                        0
                                    },
                                onSelect = { idx ->
                                    workspaceModeState.value =
                                        if (idx == 1) StudioWorkspaceMode.NODE_STUDIO else StudioWorkspaceMode.TIMELINE
                                },
                                minTouchTarget = minTouchTarget,
                            )
                            ObsidianIconButton(
                                icon = StudioIcons.Search,
                                contentDescription = "Operator search",
                                onClick = { showOperatorSearch = true },
                                minTouchTarget = minTouchTarget,
                                tint = InkSecondary,
                            )
                            ObsidianIconButton(
                                icon = StudioIcons.Sliders,
                                contentDescription = "Presets",
                                onClick = { showPresetManager = true },
                                minTouchTarget = minTouchTarget,
                                tint = InkSecondary,
                            )
                            Box(
                                modifier =
                                    Modifier
                                        .defaultMinSize(minHeight = minTouchTarget)
                                        .background(KinetixCyan, RoundedCornerShape(999.dp))
                                        .clickable {
                                            sidePanelTab = 2
                                            if (studioLayoutMode ==
                                                StudioLayoutMode.COMPACT_PORTRAIT
                                            ) {
                                                showPortraitSheet = true
                                            }
                                        }.padding(horizontal = 14.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "Export",
                                    color = KinetixOnCyan,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    val previewPane: @Composable (Modifier) -> Unit = { slotModifier ->
                        Box(
                            modifier =
                                slotModifier
                                    .onGloballyPositioned { coords ->
                                        val root = rootCoordsHolder[0] ?: return@onGloballyPositioned
                                        val pos = root.localPositionOf(coords, Offset.Zero)
                                        val size = coords.size
                                        val rect =
                                            IntRect(
                                                pos.x.roundToInt(),
                                                pos.y.roundToInt(),
                                                (pos.x + size.width).roundToInt(),
                                                (pos.y + size.height).roundToInt(),
                                            )
                                        if (previewBoundsState.value != rect) previewBoundsState.value = rect
                                    },
                        )
                    }

                    val telemetry: @Composable (Modifier) -> Unit = { mod ->
                        Row(
                            mod.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // Leaf read of renderStatsState to keep KinetixRecomp == 0 at root.
                            val matchedAsset =
                                demoState.mediaPool.values.firstOrNull {
                                    (originalSourcePath != null && it.uri == originalSourcePath) ||
                                        (activeSourcePath != null && it.proxyUri == activeSourcePath)
                                }
                            val rawName =
                                matchedAsset?.displayName()
                                    ?: originalSourcePath?.let { File(it).name }
                                    ?: "Procedural"
                            val cleanDisplayName = sanitizeTelemetryDisplayName(rawName)
                            val isProxy = activeSourcePath != null && activeSourcePath != originalSourcePath
                            PreviewTelemetryPill(
                                statsProvider = { renderStatsState.value },
                                displayName = cleanDisplayName,
                                isProxy = isProxy,
                                onClick = {
                                    sidePanelTab = 3
                                    showPortraitSheet = true
                                },
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.weight(1f))
                            ObsidianIconButton(
                                icon = StudioIcons.Fullscreen,
                                contentDescription = "Fullscreen",
                                onClick = { previewFullscreen = true },
                                minTouchTarget = minTouchTarget,
                            )
                        }
                    }

                    val sidePanel: @Composable (Modifier, Boolean) -> Unit = { mod, showDeckTabs ->
                        val tabTitles =
                            if (showDeckTabs) {
                                listOf("FX", "Media", "Export", "Device", "Trackpad", "Curve")
                            } else {
                                listOf("FX", "Media", "Export", "Device")
                            }
                        val effectiveTab = sidePanelTab.coerceIn(0, tabTitles.lastIndex)
                        Column(
                            mod.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ObsidianSegmentedBar(
                                items = tabTitles,
                                selectedIndex = effectiveTab,
                                onSelect = { sidePanelTab = it },
                                minTouchTarget = minTouchTarget,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (effectiveTab <= 3) {
                                // .verticalScroll applied inside ONLY tabs 0..3 (FX, Media, Export, Device)
                                Column(
                                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    when (effectiveTab) {
                                        0 -> {
                                            FxRackPanel(
                                                selectedEffects = selectedEffects,
                                                minTouchTarget = minTouchTarget,
                                                onSelectEffects = { effects ->
                                                    val selection =
                                                        applyFxSheetSelection(nodeStudioGraphState, effects)
                                                    nodeStudioGraphState = selection.nodeStudioGraph
                                                    selectedEffects = selection.selectedEffects
                                                },
                                                onClearFx = {
                                                    val selection =
                                                        applyFxSheetSelection(nodeStudioGraphState, emptyList())
                                                    nodeStudioGraphState = selection.nodeStudioGraph
                                                    selectedEffects = selection.selectedEffects
                                                },
                                                compositeBlendMode = compositeBlendMode,
                                                onSelectBlendMode = { compositeBlendMode = it },
                                                kernelEffects = KERNEL_EFFECTS,
                                                compositeBlendModes = COMPOSITE_BLEND_MODES,
                                            )
                                            // Phase 6D: 3D stage + physics inspectors (host already scrolls).
                                            Stage3DInspectorPanel(
                                                layoutMode = studioLayoutMode,
                                                isTier3 = deviceProfile?.tier == HardwareTier.TIER_3,
                                                onImportGlb = { glbImportLauncher.launch(arrayOf("*/*")) },
                                            )
                                            importedGlbUri?.let { glb ->
                                                Text(
                                                    "GLB: ${glb.substringAfterLast('/')}",
                                                    color = StudioAccent,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            Particles3DPhysicsPanel(
                                                layoutMode = studioLayoutMode,
                                                isTier3 = deviceProfile?.tier == HardwareTier.TIER_3,
                                            )
                                        }

                                        1 -> {
                                            MediaPoolPanel(assets = demoState.mediaPool.values.toList())
                                            TextButton(
                                                onClick = { importLauncher.launch(arrayOf("video/*", "image/*")) },
                                            ) { Text("Import") }
                                            TextButton(onClick = { showMedia = true }) { Text("Open Media Pool") }
                                        }

                                        2 -> {
                                            ExportSettingsPanel(minTouchTarget = minTouchTarget)
                                            Text(
                                                "hardware H.264 · $exportWidth×$exportHeight · ${exportBitRate / 1_000_000} Mbps",
                                                color = StudioMuted,
                                                fontSize = 11.sp,
                                            )
                                            val startQuickExport: () -> Unit = {
                                                val path =
                                                    ProxyDecisionPolicy.exportSource(
                                                        originalSourcePath.orEmpty(),
                                                        activeSourcePath,
                                                    )
                                                val isImage =
                                                    path.endsWith(".png", true) ||
                                                        path.endsWith(".jpg", true) ||
                                                        path.endsWith(".jpeg", true)
                                                if (path.isNotBlank() && !isImage) {
                                                    onExport(
                                                        ExportRequest(
                                                            sourcePath = path,
                                                            startUs = rangeStartUs,
                                                            durationUs = (rangeEndUs - rangeStartUs).coerceAtLeast(1L),
                                                            width = exportWidth,
                                                            height = exportHeight,
                                                            fps = settings.fps,
                                                            effects = selectedEffects,
                                                            overlayPath =
                                                                if (selectedEffects == listOf("composite")) {
                                                                    overlaySourcePath
                                                                } else {
                                                                    null
                                                                },
                                                            overlayPtsOffsetUs =
                                                                if (selectedEffects == listOf("composite")) {
                                                                    overlayClip?.let { it.sourceInUs - it.startUs }
                                                                        ?: 0L
                                                                } else {
                                                                    0L
                                                                },
                                                            bitRate = exportBitRate,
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
                                                onImport = { importLauncher.launch(arrayOf("video/*", "image/*")) },
                                                onCancelExport = onCancelExport,
                                                onOpenExport = { uri ->
                                                    val intent =
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    runCatching { context.startActivity(intent) }
                                                },
                                            )
                                            TextButton(onClick = { showExportSheet = true }) {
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
                                        }
                                    }
                                    StudioSectionTitle("Tools")
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        TextButton(onClick = addMarker) { Text("Add Marker", fontSize = 11.sp) }
                                        TextButton(
                                            onClick = { showMarkers = true },
                                        ) { Text("Markers", fontSize = 11.sp) }
                                        TextButton(
                                            onClick = { showShortcuts = true },
                                        ) { Text("Keys", fontSize = 11.sp) }
                                        TextButton(onClick = { showEq = true }) { Text("EQ", fontSize = 11.sp) }
                                        TextButton(onClick = addOverlay) { Text("Add Overlay", fontSize = 11.sp) }
                                        TextButton(
                                            onClick = { inPointUs = playheadUsState.longValue },
                                        ) { Text("Set In", fontSize = 11.sp) }
                                        TextButton(
                                            onClick = { outPointUs = playheadUsState.longValue },
                                        ) { Text("Set Out", fontSize = 11.sp) }
                                        TextButton(onClick = splitAll) { Text("Split All", fontSize = 11.sp) }
                                        TextButton(
                                            onClick = undo,
                                            enabled = undoStack.isNotEmpty(),
                                        ) { Text("Undo", fontSize = 11.sp) }
                                        TextButton(
                                            onClick = redo,
                                            enabled = redoStack.isNotEmpty(),
                                        ) { Text("Redo", fontSize = 11.sp) }
                                    }
                                }
                            } else {
                                // Trackpad / Curve: non-scrollable, weight(1f); never inside a modal bottom sheet
                                when (effectiveTab) {
                                    TRACKPAD_TAB -> {
                                        OmniTrackpadDeck(
                                            modifier = Modifier.weight(1f),
                                            targetId = selectedClipId ?: activeClip?.clipId ?: "",
                                            transientMutationManager = transientMutationManager,
                                            onTransientOverridesChanged = {
                                                renderView?.setTransientOverrides(
                                                    transientMutationManager.snapshot(),
                                                )
                                            },
                                            onAxisLockChanged = { previewAxisLock = it },
                                            onTextInputOrModalActiveChange = { precisionPillActive = it },
                                        )
                                    }

                                    CURVE_TAB -> {
                                        DualModeGraphEditor(
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    else -> {}
                                }
                            }
                        }
                    }

                    val bottomSheet: @Composable () -> Unit = {
                        PortraitBottomSheetHost(
                            show = showPortraitSheet,
                            onDismiss = { showPortraitSheet = false },
                            title = "Inspector / FX / Media / Export / Device",
                        ) {
                            sidePanel(Modifier.fillMaxWidth(), false)
                        }
                    }

                    val timelinePanel: @Composable (Modifier) -> Unit = { slotModifier ->
                        TimelinePanel(
                            project = timelineProject,
                            playheadUsProvider = playheadUsProvider,
                            inPointUs = inPointUs,
                            outPointUs = outPointUs,
                            onPlayheadChange = onPlayheadChange,
                            isPlaying = isPlaying,
                            onPlayingChange = { isPlaying = it },
                            muted = muted,
                            onMutedChange = { muted = it },
                            audioPositionUs = audioPositionUsProvider,
                            selectedClipId = selectedClipId,
                            onSelectClip = { selectedClipId = it },
                            onTrimClip = { id, start, end ->
                                demoState = demoState.trimClip(id, start, end)
                            },
                            onTrimStart = { trimBefore = demoState },
                            onTrimEnd = {
                                val before = trimBefore
                                if (before != null && demoState != before) {
                                    undoStack.add(before)
                                    if (undoStack.size > UNDO_LIMIT) undoStack.removeAt(0)
                                    redoStack.clear()
                                    val store = projectStore
                                    if (store != null) {
                                        scope.launch {
                                            runCatching { store.recordSnapshot(demoState) }
                                                .onFailure { persistenceStatus = "save failed" }
                                        }
                                    }
                                }
                                trimBefore = null
                            },
                            onRippleTrimClip = { id, newEnd -> rippleTrim(id) },
                            onSlipClip = { id, delta -> slipClip(id, delta) },
                            onSlideClip = { id, delta -> slideClip(id, delta) },
                            onSplitClip = splitClip,
                            onDeleteClip = deleteClip,
                            onDetachAudio = detachAudio,
                            onMoveClipStart = { moveBefore = demoState },
                            onMoveClip = { id, startUs ->
                                demoState = ProjectEditor.moveClip(demoState, id, startUs)
                            },
                            onMoveClipEnd = { id, startUs ->
                                val before = moveBefore
                                val updated = ProjectEditor.moveClip(demoState, id, startUs)
                                if (before != null && updated != before) {
                                    undoStack.add(before)
                                    if (undoStack.size > UNDO_LIMIT) undoStack.removeAt(0)
                                    redoStack.clear()
                                    demoState = updated
                                    val store = projectStore
                                    if (store != null) {
                                        scope.launch {
                                            runCatching { store.recordSnapshot(updated) }
                                                .onSuccess { persistenceStatus = "moved" }
                                                .onFailure { persistenceStatus = "save failed" }
                                        }
                                    }
                                }
                                moveBefore = null
                            },
                            thumbnails = thumbnails,
                            waveforms = waveforms,
                            markers = demoState.markers,
                            compactChrome = compactChrome,
                            minTouchTarget = minTouchTarget,
                            focusMode = focusMode,
                            onToggleFocusMode = onToggleFocusMode,
                            modifier = slotModifier.clip(RoundedCornerShape(12.dp)),
                        )
                    }

                    val timeline: @Composable (Modifier) -> Unit = { slotModifier ->
                        if (studioLayoutMode == StudioLayoutMode.COMPACT_PORTRAIT) {
                            // swappable Timeline | Trackpad | Curve lower deck inside timelineSlot;
                            // PlaybackClock hoisted, so swapping never halts playback; 52.dp bottomDockSlot preserved.
                            Column(modifier = slotModifier) {
                                ObsidianSegmentedBar(
                                    items = listOf("Timeline", "Trackpad", "Curve"),
                                    selectedIndex = lowerDeckTab,
                                    onSelect = { lowerDeckTab = it },
                                    minTouchTarget = minTouchTarget,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                when (lowerDeckTab) {
                                    LOWER_DECK_TIMELINE -> {
                                        timelinePanel(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)))
                                    }

                                    LOWER_DECK_TRACKPAD -> {
                                        OmniTrackpadDeck(
                                            modifier = Modifier.weight(1f).padding(8.dp),
                                            targetId = selectedClipId ?: activeClip?.clipId ?: "",
                                            transientMutationManager = transientMutationManager,
                                            onTransientOverridesChanged = {
                                                renderView?.setTransientOverrides(
                                                    transientMutationManager.snapshot(),
                                                )
                                            },
                                            onAxisLockChanged = { previewAxisLock = it },
                                            onTextInputOrModalActiveChange = { precisionPillActive = it },
                                        )
                                    }

                                    else -> {
                                        DualModeGraphEditor(
                                            modifier = Modifier.weight(1f).padding(8.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            timelinePanel(slotModifier)
                        }
                    }

                    // ---- Phase 5D Node Studio workspace ----
                    fun mutateNodeStudioGraph(block: (NodeGraph) -> NodeGraph) {
                        nodeStudioGraphState = block(effectiveNodeGraph)
                    }

                    fun nodeStudioAddNode(
                        schemaId: String,
                        modeId: String?,
                        worldPosition: Vec2,
                    ) {
                        val id = "n-${System.nanoTime()}"
                        mutateNodeStudioGraph { g ->
                            g.copy(
                                nodes =
                                    g.nodes.put(
                                        id,
                                        GraphNode(
                                            nodeId = id,
                                            schemaId = schemaId,
                                            modeId = modeId,
                                            canvasPosition = worldPosition,
                                        ),
                                    ),
                            )
                        }
                    }

                    fun nodeStudioConnect(
                        fromNodeId: String,
                        fromSocket: String,
                        toNodeId: String,
                        toSocket: String,
                    ) {
                        mutateNodeStudioGraph { g ->
                            val target = g.nodes[toNodeId] ?: return@mutateNodeStudioGraph g
                            g.copy(
                                nodes =
                                    g.nodes.put(
                                        toNodeId,
                                        target.copy(
                                            inputs =
                                                target.inputs.put(
                                                    toSocket,
                                                    NodeInput.FromNode(fromNodeId, fromSocket),
                                                ),
                                        ),
                                    ),
                            )
                        }
                    }

                    fun nodeStudioDisconnect(
                        toNodeId: String,
                        toSocket: String,
                    ) {
                        mutateNodeStudioGraph { g ->
                            val target = g.nodes[toNodeId] ?: return@mutateNodeStudioGraph g
                            g.copy(nodes = g.nodes.put(toNodeId, target.copy(inputs = target.inputs.remove(toSocket))))
                        }
                    }

                    fun nodeStudioToggleBypass(nodeId: String) {
                        mutateNodeStudioGraph { g ->
                            val node = g.nodes[nodeId] ?: return@mutateNodeStudioGraph g
                            g.copy(nodes = g.nodes.put(nodeId, node.copy(enabled = !node.enabled)))
                        }
                    }

                    fun nodeStudioDelete(nodeId: String) {
                        mutateNodeStudioGraph { g ->
                            val pruned =
                                g.nodes
                                    .filterKeys { it != nodeId }
                                    .mapValues { (_, node) ->
                                        node.copy(
                                            inputs =
                                                node.inputs
                                                    .filterValues { input ->
                                                        input !is NodeInput.FromNode || input.nodeId != nodeId
                                                    }.toPersistentMap(),
                                        )
                                    }.toPersistentMap()
                            g.copy(nodes = pruned)
                        }
                    }

                    fun nodeStudioMove(
                        nodeId: String,
                        worldPosition: Vec2,
                    ) {
                        mutateNodeStudioGraph { g ->
                            val node = g.nodes[nodeId] ?: return@mutateNodeStudioGraph g
                            g.copy(nodes = g.nodes.put(nodeId, node.copy(canvasPosition = worldPosition)))
                        }
                    }

                    val nodeStudioSlot: @Composable (Modifier) -> Unit = { slotModifier ->
                        NodeStudioCanvas(
                            graph = effectiveNodeGraph,
                            modifier = slotModifier.fillMaxSize(),
                            selectedNodeId = selectedNodeStudioId,
                            layoutMode = studioLayoutMode,
                            pipPreview = null,
                            onRequestAddNode = { worldPos -> nodeStudioAddNode("kinetix.blur", null, worldPos) },
                            onSelectNode = { id -> selectedNodeStudioId = id },
                            onConnectNodes = {
                                from,
                                fromSock,
                                to,
                                toSock,
                                ->
                                nodeStudioConnect(from, fromSock, to, toSock)
                            },
                            onDisconnectEdge = { to, toSock -> nodeStudioDisconnect(to, toSock) },
                            onSpliceNode = { wire, nodeId ->
                                nodeStudioConnect(nodeId, "out", wire.toNodeId, wire.toSocket)
                            },
                            onToggleBypass = { id -> nodeStudioToggleBypass(id) },
                            onDeleteNode = { id -> nodeStudioDelete(id) },
                            onNodeMoved = { id, pos -> nodeStudioMove(id, pos) },
                        )
                    }

                    StudioShellRouter(
                        layoutMode = studioLayoutMode,
                        heightDp = maxHeight.value.toInt(),
                        focusMode = focusMode,
                        onToggleFocusMode = onToggleFocusMode,
                        previewSlot = previewPane,
                        timelineSlot = timeline,
                        topBarSlot = topBar,
                        sidePanelSlot = { mod -> sidePanel(mod, true) },
                        telemetrySlot = telemetry,
                        bottomSheetSlot = bottomSheet,
                        workspaceMode = workspaceModeState.value,
                        nodeStudioSlot = nodeStudioSlot,
                        bottomDockSlot = { mod ->
                            Row(
                                modifier = mod,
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

                                DockAction("Add", StudioIcons.Filmstrip) {
                                    sidePanelTab = 1
                                    showPortraitSheet = true
                                }
                                DockAction("Split", StudioIcons.Scissors) {
                                    selectedClipId?.let(splitClip)
                                        ?: activeClip?.clipId?.let(splitClip)
                                        ?: splitAll()
                                }
                                DockAction("Marker", StudioIcons.MarkerFlag) {
                                    addMarker()
                                }
                                DockAction("FX", StudioIcons.Sliders) {
                                    sidePanelTab = 0
                                    showPortraitSheet = true
                                }
                                DockAction("Audio", StudioIcons.DetachAudio) {
                                    showEq = true
                                }
                            }
                        },
                        mediaPoolSlot = { mod ->
                            Column(mod.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ObsidianCard {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        StudioSectionTitle("Media Pool", modifier = Modifier.weight(1f))
                                        ObsidianIconButton(
                                            icon = StudioIcons.Add,
                                            contentDescription = "Import media",
                                            onClick = { importLauncher.launch(arrayOf("video/*", "image/*")) },
                                            minTouchTarget = minTouchTarget,
                                            tint = KinetixCyan,
                                        )
                                        ObsidianIconButton(
                                            icon = StudioIcons.Filmstrip,
                                            contentDescription = "Open media pool",
                                            onClick = { showMedia = true },
                                            minTouchTarget = minTouchTarget,
                                        )
                                    }
                                    val poolItems =
                                        demoState.mediaPool.values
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
                                                        selectAssetForPreview(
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
                        },
                    )
                }

                // Layer 1: single permanently mounted preview surface (no recomposition on bounds updates)
                Box(
                    modifier =
                        Modifier
                            .absoluteOffset {
                                if (previewFullscreen) {
                                    IntOffset.Zero
                                } else {
                                    IntOffset(previewBoundsState.value.left, previewBoundsState.value.top)
                                }
                            }.layout { measurable, constraints ->
                                val target =
                                    if (previewFullscreen) {
                                        IntRect(0, 0, constraints.maxWidth, constraints.maxHeight)
                                    } else {
                                        previewBoundsState.value
                                    }
                                // Phase 5D 0x0 parking: when preview hidden (or the phone IME is up),
                                // measure 0x0 but keep SurfaceView mounted (zero detach / EGL teardown).
                                val previewVisible = previewVisibleState.value && !imeVisible
                                val w =
                                    if (!previewVisible) 0 else target.width.coerceIn(0, constraints.maxWidth)
                                val h =
                                    if (!previewVisible) 0 else target.height.coerceIn(0, constraints.maxHeight)
                                val p = measurable.measure(Constraints.fixed(w, h))
                                layout(w, h) {
                                    if (w > 0 && h > 0) p.place(0, 0)
                                }
                            }.background(ObsidianCanvas)
                            .onSizeChanged { size ->
                                loupeContainerSize =
                                    androidx.compose.ui.geometry
                                        .Size(size.width.toFloat(), size.height.toFloat())
                            }.pointerInput(Unit) {
                                // non-consuming observer: drive offset-loupe anchor without stealing touch
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: continue
                                        when (event.type) {
                                            PointerEventType.Press, PointerEventType.Move -> {
                                                loupeAnchorPx = change.position
                                                loupeActive = change.pressed
                                            }

                                            PointerEventType.Release -> {
                                                loupeActive = false
                                            }

                                            else -> {}
                                        }
                                    }
                                }
                            },
                ) {
                    AndroidView(
                        factory = { ctx ->
                            KinetixRenderView(ctx).also { view ->
                                // NEVER call setZOrderOnTop(true)
                                decoderPool?.let { view.setDecoderPool(it) }
                                onRegisterRenderView(view)
                                view.onStats = { stats -> renderStatsState.value = stats }
                                view.onSourceError = { err -> mediaError = err }
                                renderView = view
                                view.setSourcePath(activeSourcePath)
                            }
                        },
                        update = {},
                        // CRITICAL: never clip this SurfaceView below API 33.
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Empty-canvas prompt / decode-error pill: non-blocking overlay
                    // (no clickable modifier) above the dark preview surface.
                    if (mediaError != null) {
                        Row(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(12.dp)
                                    .background(ObsidianCard, RShape(10.dp))
                                    .border(1.dp, ObsidianHairline, RShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(6.dp).background(StudioWarning, CircleShape))
                            Text(
                                text = mediaError.orEmpty(),
                                color = InkPrimary,
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else if (activeSourcePath == null && previewVisibleState.value) {
                        Text(
                            text = "Import a video or photo to start editing",
                            color = StudioMuted,
                            fontSize = 12.sp,
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(16.dp)
                                    .background(ObsidianCard.copy(alpha = 0.85f), RShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    // Layer-1 matchParentSize overlays above AndroidView (Layer 2 reserved for FullscreenExitOverlay)
                    if (previewVisibleState.value) {
                        MagneticAxisGuide(
                            axisLock = previewAxisLock,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    // Phase 6D: unified ViewportOverlayMode.STAGE_3D_CAMERA camera gestures.
                    // 120 Hz deltas are forwarded imperatively (KinetixRecomp == 0).
                    if (stage3DCameraMode && previewVisibleState.value && !imeVisible) {
                        val stage3DCameraNodeId =
                            effectiveNodeGraph.nodes.values
                                .firstOrNull { it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID }
                                ?.nodeId
                                ?: "stage3d-preview"

                        fun publishStage3DCamera(camera: Stage3DCamera) {
                            transientMutationManager.setBatch(
                                mapOf(
                                    OverrideKey(stage3DCameraNodeId, "orbitYaw") to camera.yawDeg,
                                    OverrideKey(stage3DCameraNodeId, "orbitPitch") to camera.pitchDeg,
                                    OverrideKey(stage3DCameraNodeId, "dolly") to camera.dolly,
                                    OverrideKey(stage3DCameraNodeId, "fov") to camera.fovDeg,
                                ),
                            )
                            renderView?.setTransientOverrides(transientMutationManager.snapshot())
                        }
                        Stage3DViewportOverlay(
                            onCameraDelta = { delta ->
                                val cam = stage3DCameraAccumulator.value
                                val next =
                                    cam.copy(
                                        yawDeg = Stage3DViewportMath.normalizeYaw(cam.yawDeg + delta.yawDeltaDeg),
                                        pitchDeg = Stage3DViewportMath.clampPitch(cam.pitchDeg + delta.pitchDeltaDeg),
                                        dolly = Stage3DViewportMath.clampDolly(cam.dolly * delta.dollyFactor),
                                        fovDeg = Stage3DViewportMath.clampFov(cam.fovDeg + delta.fovDeltaDeg),
                                        panOffset = cam.panOffset + delta.panDelta,
                                    )
                                stage3DCameraAccumulator.value = next
                                publishStage3DCamera(next)
                            },
                            onCameraChanged = { camera ->
                                stage3DCameraAccumulator.value = camera
                                publishStage3DCamera(camera)
                            },
                            onTransientOverridesChanged = { active ->
                                if (!active) {
                                    // Gesture released: keep the last camera snapshot (no snap-back).
                                    publishStage3DCamera(stage3DCameraAccumulator.value)
                                }
                            },
                        )
                    }
                    OffsetLoupeOverlay(
                        anchorXPx = loupeAnchorPx.x,
                        anchorYPx = loupeAnchorPx.y,
                        containerWidthPx = loupeContainerSize.width,
                        containerHeightPx = loupeContainerSize.height,
                        modifier = Modifier.matchParentSize(),
                        visible = loupeActive && !viewerSplitEnabled && previewVisibleState.value,
                        active = loupeActive && !viewerSplitEnabled,
                        onLoupeStateChanged = { loupeState ->
                            renderView?.setLoupeSpec(
                                LoupeSpec(
                                    active = loupeState.active,
                                    sampleNormX = loupeState.sampleNormX,
                                    sampleNormY = loupeState.sampleNormY,
                                    displayNormX = loupeState.displayNormX,
                                    displayNormY = loupeState.displayNormY,
                                    radiusNormY = loupeState.radiusNormY,
                                    zoom = 3f,
                                ),
                            )
                        },
                    )
                    PolygonPenOverlay(
                        modifier = Modifier.matchParentSize(),
                        enabled =
                            polygonPenEnabled && !previewFullscreen && previewVisibleState.value && !viewerSplitEnabled,
                        onContourChanged = { _, _ -> },
                    )
                    // Layer-1 ViewerSplitOverlay (matchParentSize): mutually exclusive with
                    // PolygonPenOverlay / OffsetLoupeOverlay; hidden when !previewVisibleState.value.
                    // Forward onSplitFractionChanged imperatively; KinetixRecomp stays 0.
                    val viewerSplitVisible =
                        viewerSplitEnabled &&
                            previewVisibleState.value &&
                            !loupeActive
                    if (viewerSplitVisible) {
                        ViewerSplitOverlay(
                            modifier = Modifier.matchParentSize(),
                            onSplitFractionChanged = { fraction ->
                                splitFractionState.floatValue = fraction
                                // imperative forward; KinetixRecomp==0
                                renderView?.setViewerSplit(activeCompareNodeId, fraction)
                            },
                        )
                    }
                    if (!previewFullscreen && previewVisibleState.value) {
                        Box(
                            modifier =
                                Modifier
                                    .matchParentSize()
                                    .border(1.dp, ObsidianHairline),
                        )
                    }
                }

                // Layer 2: fullscreen exit overlay
                if (previewFullscreen) {
                    FullscreenExitOverlay(onExit = { previewFullscreen = false })
                }

                // Phase 6D: non-destructive Obsidian corrupt-project recovery banner.
                corruptProjectNotice?.let { notice ->
                    Row(
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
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
                        TextButton(onClick = { corruptProjectNotice = null }) { Text("Dismiss") }
                    }
                }

                // Phase 5D Layer-1 sheet: operator deep search (onTextInputOrModalActiveChange ->
                // hasModalDialog + isTextInputFocused so hardware Space/J/K/L never fire while searching).
                OperatorDeepSearchSheet(
                    searchIndex = operatorSearchIndex,
                    visible = showOperatorSearch,
                    onInsertOperator = { schemaId, modeId ->
                        val g = effectiveNodeGraph
                        val id = "n-${System.nanoTime()}"
                        nodeStudioGraphState =
                            g.copy(
                                nodes =
                                    g.nodes.put(
                                        id,
                                        GraphNode(
                                            nodeId = id,
                                            schemaId = schemaId,
                                            modeId = modeId,
                                            canvasPosition = Vec2.ZERO,
                                        ),
                                    ),
                            )
                        showOperatorSearch = false
                    },
                    onDismiss = { showOperatorSearch = false },
                    onTextInputOrModalActiveChange = { active ->
                        operatorSearchActive = active
                    },
                )

                // Phase 5D preset manager: KPRS .kpreset SAF import/export + all 8 BuiltInTransitions.all.
                // PresetPackageManager applies its own .verticalScroll; host in a BOUNDED non-scrollable slot.
                if (showPresetManager) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(ObsidianPanel),
                    ) {
                        Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                            PresetPackageManager(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                builtInPresets = BuiltInTransitions.all,
                                pendingImportBytes = pendingKpresetImportBytes,
                                onApplyPreset = { bundle -> nodeStudioGraphState = bundle.graph },
                                onExportPresetBytes = { bundle, bytes ->
                                    kpresetExportBytes = bytes
                                    kpresetExportName = "${bundle.name}.kpreset"
                                    kpresetExportLauncher.launch(kpresetExportName)
                                },
                                onRequestImportBytes = { kpresetImportLauncher.launch(arrayOf("*/*")) },
                            )
                            ObsidianIconButton(
                                icon = StudioIcons.Close,
                                contentDescription = "Close presets",
                                onClick = { showPresetManager = false },
                                minTouchTarget = 48.dp,
                                tint = InkSecondary,
                            )
                        }
                    }
                }

                // Phase 6D: plug the live GLSL editor into the render graph.
                fun applyGlslSource(source: String) {
                    glslDraft = source
                    val g = effectiveNodeGraph
                    val existing =
                        g.nodes.values.firstOrNull { it.schemaId == Stage3DAndSimSchemas.GLSL_SANDBOX_ID }
                    val nodeId = existing?.nodeId ?: "glsl-sandbox-preview"
                    val inputId = g.nodes[NodeSchemaIds.GROUP_INPUT]?.nodeId
                    val outputId = g.nodes[NodeSchemaIds.GROUP_OUTPUT]?.nodeId
                    val base =
                        existing
                            ?: GraphNode(
                                nodeId = nodeId,
                                schemaId = Stage3DAndSimSchemas.GLSL_SANDBOX_ID,
                                inputs =
                                    if (inputId != null) {
                                        persistentMapOf("clipSource" to NodeInput.FromNode(inputId))
                                    } else {
                                        persistentMapOf()
                                    },
                            )
                    var nodes =
                        g.nodes.put(
                            nodeId,
                            base.copy(
                                inputs =
                                    base.inputs.put(
                                        Stage3DAndSimSchemas.GLSL_SOURCE_INPUT,
                                        NodeInput.Literal(source),
                                    ),
                            ),
                        )
                    if (outputId != null) {
                        val outNode = nodes.getValue(outputId)
                        nodes =
                            nodes.put(
                                outputId,
                                outNode.copy(inputs = outNode.inputs.put("clipSource", NodeInput.FromNode(nodeId))),
                            )
                    }
                    nodeStudioGraphState = g.copy(nodes = nodes)
                    glslCompileError = null
                }

                // Phase 6D: Export Studio sheet (collects exportStateFlow only in its leaves).
                ExportStudioSheet(
                    exportStateFlow = exportStateFlow,
                    onExport = { request ->
                        showExportSheet = false
                        if (request.lowRamMode) lowRamDirectExportActive = true
                        onExport(request)
                    },
                    onCancel = onCancelExport,
                    onOpen = { uri ->
                        val intent =
                            Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { context.startActivity(intent) }
                    },
                    onShare = { uri ->
                        val send =
                            Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        runCatching { context.startActivity(Intent.createChooser(send, "Share export")) }
                    },
                    onDismiss = { showExportSheet = false },
                    visible = showExportSheet,
                    layoutMode = classifyStudioLayout(configuration.screenWidthDp, configuration.screenHeightDp),
                    projectId = demoState.projectId,
                    sourcePath = activeSourcePath.orEmpty(),
                    effects = selectedEffects,
                    durationUs = rangeDurationUs,
                    width = exportWidth,
                    height = exportHeight,
                    fps = settings.fps,
                    bitRate = exportBitRate,
                    isTier3 = deviceProfile?.tier == HardwareTier.TIER_3,
                )

                // Phase 6D: live GLSL editor sheet.
                LiveGlslEditorSheet(
                    source = glslDraft,
                    onSourceChange = { glslDraft = it },
                    onApply = { source -> applyGlslSource(source) },
                    onReset = { glslDraft = DEFAULT_GLSL_SNIPPET },
                    onDismiss = { showGlslEditor = false },
                    onTextInputOrModalActiveChange = { glslEditorActive = it },
                    visible = showGlslEditor,
                    compileError = glslCompileError,
                    layoutMode = classifyStudioLayout(configuration.screenWidthDp, configuration.screenHeightDp),
                )
                if (showShortcuts) {
                    ObsidianDialog(
                        onDismissRequest = { showShortcuts = false },
                        title = { Text("Keyboard shortcuts") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "Space — play / pause",
                                    "Home / ← / → — seek 0.5s",
                                    "C — cycle selected clip",
                                    "S — split selected clip",
                                    "Shift+S — split all tracks",
                                    "Del / Backspace — delete clip",
                                    "R — ripple trim out 0.5s",
                                    "D — detach audio",
                                    ", / . — slip source −/+0.5s",
                                    "; / ' — slide clip −/+0.5s",
                                    "Shift+← / → — move clip 0.5s",
                                    "I / O — set in / out point",
                                    "Ctrl+Z / Ctrl+Shift+Z — undo / redo",
                                ).forEach { line ->
                                    Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showShortcuts = false }) {
                                Text("Close")
                            }
                        },
                    )
                }
                if (showMarkers) {
                    ObsidianDialog(
                        onDismissRequest = { showMarkers = false },
                        title = { Text("Markers") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (demoState.markers.isEmpty()) {
                                    Text(
                                        "No markers yet. Use Add Marker at the playhead.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                demoState.markers.forEach { marker ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "${formatSeconds(marker.ptsUs)} ${marker.label}".trim(),
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = { removeMarker(marker.markerId) }) {
                                            Text("Delete")
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showMarkers = false }) {
                                Text("Close")
                            }
                        },
                    )
                }
                if (showMedia) {
                    ObsidianDialog(
                        onDismissRequest = { showMedia = false },
                        title = { Text("Media pool") },
                        text = {
                            Column(
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (demoState.mediaPool.isEmpty()) {
                                    Text(
                                        "Import a video or image to add it to the pool.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                demoState.mediaPool.values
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
                                                            selectAssetForPreview(
                                                                asset,
                                                                persistToPrefs = true,
                                                                persistToStore = true,
                                                            )
                                                            showMedia = false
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
                                                    TextButton(onClick = { removeAsset(asset.assetId) }) {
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
                                                    TextButton(onClick = { addAssetToTimeline(asset) }) {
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
                                                                    demoState,
                                                                    asset.assetId,
                                                                    next,
                                                                )
                                                            if (updated != demoState) {
                                                                applyEdit(updated)
                                                                val store = projectStore
                                                                if (store != null) {
                                                                    scope.launch {
                                                                        runCatching { store.recordSnapshot(updated) }
                                                                            .onSuccess {
                                                                                persistenceStatus =
                                                                                    "bin updated"
                                                                            }.onFailure {
                                                                                persistenceStatus =
                                                                                    "save failed"
                                                                            }
                                                                    }
                                                                }
                                                            }
                                                        },
                                                    ) {
                                                        Text("Bin: ${asset.binId}")
                                                    }
                                                    TextButton(
                                                        onClick = {
                                                            tagAssetId = asset.assetId
                                                            tagText = ""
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
                                    importLauncher.launch(arrayOf("video/*", "image/*"))
                                    showMedia = false
                                },
                            ) {
                                Text("Import")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showMedia = false }) {
                                Text("Close")
                            }
                        },
                    )
                }
                val tagAsset = tagAssetId?.let { demoState.mediaPool[it] }
                if (tagAsset != null) {
                    ObsidianDialog(
                        onDismissRequest = { tagAssetId = null },
                        title = { Text("Tags · ${tagAsset.kind}") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = tagText,
                                    onValueChange = { tagText = it },
                                    label = { Text("New tag") },
                                    singleLine = true,
                                    modifier = Modifier.onFocusChanged { textInputFocusedRaw = it.isFocused },
                                )
                                tagAsset.tags.forEach { tag ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("#$tag", modifier = Modifier.weight(1f))
                                        TextButton(
                                            onClick = {
                                                val updated =
                                                    ProjectEditor.removeAssetTag(
                                                        demoState,
                                                        tagAsset.assetId,
                                                        tag,
                                                    )
                                                if (updated != demoState) {
                                                    applyEdit(updated)
                                                    val store = projectStore
                                                    if (store != null) {
                                                        scope.launch {
                                                            runCatching { store.recordSnapshot(updated) }
                                                                .onSuccess { persistenceStatus = "tag removed" }
                                                                .onFailure { persistenceStatus = "save failed" }
                                                        }
                                                    }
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
                                            demoState,
                                            tagAsset.assetId,
                                            tagText,
                                        )
                                    if (updated != demoState) {
                                        applyEdit(updated)
                                        val store = projectStore
                                        if (store != null) {
                                            scope.launch {
                                                runCatching { store.recordSnapshot(updated) }
                                                    .onSuccess { persistenceStatus = "tag added" }
                                                    .onFailure { persistenceStatus = "save failed" }
                                            }
                                        }
                                    }
                                    tagText = ""
                                },
                            ) {
                                Text("Add")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { tagAssetId = null }) {
                                Text("Close")
                            }
                        },
                    )
                }
                if (showProjects) {
                    ObsidianDialog(
                        onDismissRequest = { showProjects = false },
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
                                                    onOpenProject(project.projectId)
                                                    showProjects = false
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
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    onNewProject()
                                    showProjects = false
                                },
                            ) {
                                Text("New Project")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showProjects = false }) {
                                Text("Close")
                            }
                        },
                    )
                }
                if (showEq) {
                    ObsidianDialog(
                        onDismissRequest = { showEq = false },
                        title = { Text("Audio EQ") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                EqRow("Low 200 Hz", eqLowDb) { eqLowDb = it }
                                EqRow("Mid 1 kHz", eqMidDb) { eqMidDb = it }
                                EqRow("High 4 kHz", eqHighDb) { eqHighDb = it }
                                TextButton(
                                    onClick = {
                                        eqLowDb = 0f
                                        eqMidDb = 0f
                                        eqHighDb = 0f
                                    },
                                ) {
                                    Text("Reset")
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showEq = false }) {
                                Text("Close")
                            }
                        },
                    )
                }
                if (showSettings) {
                    ObsidianDialog(
                        onDismissRequest = { showSettings = false },
                        title = { Text("Project settings") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                                .selectable(
                                                    selected = settings.width == width && settings.height == height,
                                                    onClick = { applySettings(width, height, settings.fps) },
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
                                                .selectable(
                                                    selected = settings.fps == fps,
                                                    onClick = { applySettings(settings.width, settings.height, fps) },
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
                                    val supported = width < 3840 || canExport4k
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .selectable(
                                                    selected = exportWidth == width && exportHeight == height,
                                                    enabled = supported,
                                                    onClick = {
                                                        exportWidth = width
                                                        exportHeight = height
                                                    },
                                                    role = Role.RadioButton,
                                                ),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = exportWidth == width && exportHeight == height,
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
                                if (!canExport4k) {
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
                                                .selectable(
                                                    selected = exportBitRate == rate,
                                                    onClick = { exportBitRate = rate },
                                                    role = Role.RadioButton,
                                                ),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = exportBitRate == rate,
                                            onClick = null,
                                        )
                                        Text("${rate / 1_000_000} Mbps")
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showSettings = false }) {
                                Text("Done")
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileSummary(profile: DeviceCapabilityProfile?) {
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
private fun RecoverySummary(inspection: DirtyRenderLock.Inspection?) {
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

@Composable
private fun EqRow(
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

@Preview(showBackground = true, backgroundColor = 0xFF10141B)
@Composable
private fun KinetixStudioAppPreview() {
    KinetixStudioApp()
}

/** Cyan `#22D3EE` magnetic axis guide rendered inside Layer-1's `(w, h)` preview Box. */
@Composable
private fun MagneticAxisGuide(
    axisLock: AxisLock,
    modifier: Modifier = Modifier,
) {
    if (axisLock == AxisLock.NONE) return
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val guide = KinetixCyan.copy(alpha = 0.85f)
        when (axisLock) {
            AxisLock.LOCKED_X -> {
                drawLine(
                    guide,
                    androidx.compose.ui.geometry
                        .Offset(0f, h / 2f),
                    androidx.compose.ui.geometry.Offset(
                        w,
                        h / 2f,
                    ),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            AxisLock.LOCKED_Y -> {
                drawLine(
                    guide,
                    androidx.compose.ui.geometry
                        .Offset(w / 2f, 0f),
                    androidx.compose.ui.geometry
                        .Offset(w / 2f, h),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            AxisLock.NONE -> {}
        }
    }
}

/**
 * Phase 6D export action leaf: collects [exportStateFlow] here so progress ticks
 * never recompose the studio root.
 */
@Composable
private fun ExportActionLeaf(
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
