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
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import com.kinetix3d.media.AllIntraProxyWorker
import com.kinetix3d.media.AudioPlayback
import com.kinetix3d.media.DecoderPoolManager
import com.kinetix3d.media.KinetixAudioNative
import com.kinetix3d.media.ProxyDecisionPolicy
import com.kinetix3d.media.ScheduledClip
import com.kinetix3d.media.WaveformGenerator
import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.DirtyRenderLock
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.ProjectEditor
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.VideoMime
import com.kinetix3d.model.displayName
import com.kinetix3d.platform.api.PlatformApi
import com.kinetix3d.platform.project.ProjectStore
import com.kinetix3d.platform.project.ProjectSummary
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.RenderStats
import com.kinetix3d.render.demoClipGraph
import com.kinetix3d.render.demoCompositeGraph
import com.kinetix3d.render.demoEffectsGraph
import com.kinetix3d.render.demoKernelGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import com.kinetix3d.ai.ModuleInfo as EngineAi
import com.kinetix3d.evaluator.ModuleInfo as CoreEvaluator
import com.kinetix3d.media.ModuleInfo as EngineMedia
import com.kinetix3d.model.ModuleInfo as CoreModel
import com.kinetix3d.platform.ModuleInfo as CorePlatformApi
import com.kinetix3d.render.ModuleInfo as EngineRender

private val StudioBackground = Color(0xFF10141B)
private val StudioAccent = Color(0xFF38E1C6)
private val StudioMuted = Color(0xFF8A94A3)
private val StudioText = Color(0xFFE7ECF3)
private val StudioWarning = Color(0xFFFFB454)

private const val EXPORT_DEMO_US = 3_000_000L
private const val KEY_SEEK_STEP_US = 500_000L
private const val UNDO_LIMIT = 50
private val MEDIA_BINS = listOf("default", "b-roll", "music", "titles")
private val COMPOSITE_BLEND_MODES = listOf("Normal", "Screen", "Multiply", "Add")

private fun formatSeconds(us: Long): String = String.format(Locale.US, "%.1fs", us / 1_000_000.0)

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

private data class StudioModule(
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
fun KinetixStudioApp(
    deviceProfile: DeviceCapabilityProfile? = null,
    renderGuard: DirtyRenderLock.Inspection? = null,
    projectStore: ProjectStore? = null,
    platformApi: PlatformApi? = null,
    mediaPath: String? = null,
    exportState: ExportState = ExportState.Idle,
    onExport: (ExportRequest) -> Unit = {},
    onCancelExport: () -> Unit = {},
    projects: List<ProjectSummary> = emptyList(),
    onOpenProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
) {
    var playheadUs by remember { mutableLongStateOf(0L) }
    var demoState by remember { mutableStateOf(demoProjectState()) }
    var selectedClipId by remember { mutableStateOf<String?>(null) }
    var selectedEffects by remember { mutableStateOf<List<String>>(emptyList()) }
    var compositeBlendMode by remember { mutableIntStateOf(0) }
    var showFxRack by remember { mutableStateOf(true) }
    var previewFullscreen by remember { mutableStateOf(false) }
    var proxyBySource by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var proxyBuilding by remember { mutableStateOf(false) }
    var proxyWorker by remember { mutableStateOf<AllIntraProxyWorker?>(null) }
    var importedSourceFps by remember { mutableIntStateOf(30) }
    BackHandler(enabled = previewFullscreen) { previewFullscreen = false }
    var isPlaying by remember { mutableStateOf(false) }
    var persistenceStatus by remember { mutableStateOf("in-memory demo") }
    var renderStats by remember { mutableStateOf(RenderStats()) }
    var thumbnails by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var waveforms by remember { mutableStateOf<Map<String, FloatArray>>(emptyMap()) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var inPointUs by remember { mutableLongStateOf(0L) }
    var outPointUs by remember { mutableLongStateOf(0L) }
    var showSettings by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    var showMedia by remember { mutableStateOf(false) }
    var tagAssetId by remember { mutableStateOf<String?>(null) }
    var tagText by remember { mutableStateOf("") }
    var showMarkers by remember { mutableStateOf(false) }
    var showShortcuts by remember { mutableStateOf(false) }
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
    val exporting = exportState is ExportState.Running
    val canExport4k = deviceProfile?.supportsEncode(VideoMime.H264, 3840, 2160) ?: true
    LaunchedEffect(deviceProfile) {
        val profile = deviceProfile ?: return@LaunchedEffect
        if (exportWidth >= 3840 && !profile.supportsEncode(VideoMime.H264, 3840, 2160)) {
            exportWidth = 1920
            exportHeight = 1080
        }
    }
    val exportProgress =
        when (val state = exportState) {
            is ExportState.Running -> state.progress
            is ExportState.Success -> 1f
            else -> 0f
        }
    val exportStatus =
        when (val state = exportState) {
            ExportState.Idle -> null
            is ExportState.Running -> "exporting…"
            is ExportState.Success -> "exported ${state.frames} frames"
            is ExportState.Failure -> "export failed: ${state.message}"
            ExportState.Cancelled -> "export cancelled"
        }
    val context = LocalContext.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val timelineHeight = if (screenHeightDp < 800) 220.dp else 300.dp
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
    val playheadUsProvider: () -> Long = { playheadUs }
    val activeClip by
        remember(scheduledClips) {
            derivedStateOf {
                DecoderPoolManager(maxDecoders = 4).activeClip(playheadUs, scheduledClips)
            }
        }
    val originalSourcePath =
        activeClip?.sourcePath?.takeIf { it.isNotBlank() } ?: activeMediaPath
    // Each clip resolves its own proxy; a proxy for one asset must never be
    // applied to a different clip on the timeline.
    val activeSourcePath =
        originalSourcePath?.let { proxyBySource[it] }?.takeIf { File(it).isFile }
            ?: originalSourcePath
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
                    playheadUs >= it.startUs && playheadUs < it.startUs + it.durationUs
                }
            }
        }
    val overlaySourcePath =
        overlayClip?.assetId?.let { assetPaths[it] } ?: activeMediaPath
    val overlayPtsUs by
        remember(overlayClip) {
            derivedStateOf {
                overlayClip?.let { it.sourceInUs + (playheadUs - it.startUs) } ?: 0L
            }
        }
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
                                val retriever = MediaMetadataRetriever()
                                retriever.setDataSource(target.absolutePath)
                                val durationMs =
                                    retriever
                                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                        ?.toLongOrNull() ?: 0L
                                val width =
                                    retriever
                                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                                        ?.toIntOrNull() ?: 0
                                val height =
                                    retriever
                                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                                        ?.toIntOrNull() ?: 0
                                val sourceFps =
                                    runCatching {
                                        retriever
                                            // METADATA_KEY_VIDEO_FRAME_RATE (key 21, API 30+).
                                            .extractMetadata(21)
                                            ?.toIntOrNull()
                                    }.getOrNull()?.takeIf { it in 1..120 } ?: 30
                                retriever.release()
                                importedSourceFps = sourceFps
                                MediaAssetDescriptor(
                                    assetId = "asset-${System.currentTimeMillis()}",
                                    uri = target.absolutePath,
                                    mimeType = mime.ifBlank { "video/mp4" },
                                    sizeBytes = target.length(),
                                    kind = if (mime.startsWith("image/")) AssetKind.IMAGE else AssetKind.VIDEO,
                                    durationUs = durationMs * 1000L,
                                    width = width,
                                    height = height,
                                    name = displayName,
                                )
                            }
                        }
                    imported
                        .onSuccess { asset ->
                            activeMediaPath = asset.uri
                            prefs.edit().putString("source_path", asset.uri).apply()
                            renderView?.setSourcePath(asset.uri)
                            val updated =
                                demoState.copy(
                                    mediaPool = demoState.mediaPool.putting(asset.assetId, asset),
                                )
                            applyEdit(updated)
                            val store = projectStore
                            if (store != null) {
                                scope.launch {
                                    runCatching { store.recordSnapshot(updated) }
                                        .onSuccess { persistenceStatus = "asset added" }
                                        .onFailure { persistenceStatus = "save failed" }
                                }
                            }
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
                                val mime =
                                    when {
                                        asset.mimeType.contains("hevc") -> com.kinetix3d.model.VideoMime.HEVC
                                        asset.mimeType.contains("av01") -> com.kinetix3d.model.VideoMime.AV1
                                        else -> com.kinetix3d.model.VideoMime.H264
                                    }
                                if (ProxyDecisionPolicy.shouldProxy(
                                        vfr = false,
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
                                                onComplete = { path ->
                                                    proxyBySource = proxyBySource + (asset.uri to path)
                                                    proxyBuilding = false
                                                    importStatus = "proxy ready"
                                                    Log.d("KinetixProxy", "proxy ready $path")
                                                },
                                                onFailure = { err ->
                                                    proxyBuilding = false
                                                    importStatus = "proxy failed: ${err.message}"
                                                    Log.w("KinetixProxy", "proxy failed", err)
                                                },
                                            )
                                        proxyWorker = worker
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
    val addMarker: () -> Unit = {
        val updated = ProjectEditor.addMarker(demoState, playheadUs)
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
                    startUs = playheadUs,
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
                    startUs = playheadUs,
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
        val updated = ProjectEditor.splitClip(before, id, playheadUs)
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
        val updated = ProjectEditor.splitAll(demoState, playheadUs)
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

    LaunchedEffect(activeClip?.clipId) {
        val path = activeClip?.sourcePath
        if (!path.isNullOrBlank()) renderView?.setSourcePath(path)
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
            playback?.start(playheadUs)
            playback?.setVolume(if (muted) 0f else 1f)
        } else {
            playback?.stop()
        }
    }

    LaunchedEffect(muted, audioPlayback) {
        audioPlayback?.setVolume(if (muted) 0f else 1f)
    }

    LaunchedEffect(timelineProject, activeMediaPath, assetPaths) {
        val videoClips = timelineProject.tracks.flatMap { it.clips }.filter { it.isVideo }
        val audioClips = timelineProject.tracks.flatMap { it.clips }.filter { !it.isVideo }
        thumbnails =
            withContext(Dispatchers.IO) {
                videoClips
                    .mapNotNull { clip ->
                        val path =
                            clip.assetId?.let { assetPaths[it] }
                                ?: activeMediaPath
                                ?: return@mapNotNull null
                        extractThumbnail(path, clip.startUs + clip.durationUs / 2)
                            ?.let { clip.id to it.asImageBitmap() }
                    }.toMap()
            }
        waveforms =
            withContext(Dispatchers.IO) {
                val peaksByPath = mutableMapOf<String, FloatArray>()
                audioClips
                    .mapNotNull { clip ->
                        val path =
                            clip.assetId?.let { assetPaths[it] }
                                ?: activeMediaPath
                                ?: return@mapNotNull null
                        val peaks = peaksByPath.getOrPut(path) { WaveformGenerator.generate(path, 256) }
                        clip.id to peaks
                    }.toMap()
            }
    }

    LaunchedEffect(projectStore) {
        val store = projectStore ?: return@LaunchedEffect
        val loaded = runCatching { store.load() }.getOrNull()
        if (loaded == null) {
            runCatching { store.save(demoState) }
            persistenceStatus = "new project saved"
        } else {
            val recovered = runCatching { store.recover(loaded) }.getOrDefault(loaded)
            demoState = recovered
            persistenceStatus = "restored ${recovered.projectId}"
        }
    }

    MaterialTheme {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = StudioBackground,
        ) { innerPadding ->
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .navigationBarsPadding()
                        .focusRequester(focusRequester)
                        .focusable()
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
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
                                    inPointUs = playheadUs
                                    true
                                }

                                Key.O -> {
                                    outPointUs = playheadUs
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
                                    playheadUs = 0L
                                    true
                                }

                                Key.DirectionLeft -> {
                                    if (event.isShiftPressed) {
                                        moveSelected(-KEY_SEEK_STEP_US)
                                    } else {
                                        playheadUs = (playheadUs - KEY_SEEK_STEP_US).coerceAtLeast(0L)
                                    }
                                    true
                                }

                                Key.DirectionRight -> {
                                    if (event.isShiftPressed) {
                                        moveSelected(KEY_SEEK_STEP_US)
                                    } else {
                                        playheadUs =
                                            (playheadUs + KEY_SEEK_STEP_US)
                                                .coerceAtMost(timelineProject.durationUs)
                                    }
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        }.verticalScroll(rememberScrollState())
                        .padding(innerPadding)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Kinetix3D",
                        color = StudioText,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = demoState.activeComposition().name,
                        color = StudioAccent,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier =
                        if (previewFullscreen) {
                            Modifier
                                .fillMaxWidth()
                                .height(screenHeightDp.dp)
                                .background(Color.Black)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(12.dp))
                        },
                ) {
                    AndroidView(
                        factory = { context ->
                            KinetixRenderView(context).also { view ->
                                view.onStats = { stats -> renderStats = stats }
                                renderView = view
                                view.setSourcePath(activeSourcePath)
                            }
                        },
                        update = { view ->
                            view.setDeviceProfile(deviceProfile ?: DeviceCapabilityProfile.tier2Default())
                            view.setProjectState(demoState, demoGraph)
                            view.setPreviewScale(previewScale)
                            view.setPlaying(isPlaying)
                            view.setPlayheadUs(playheadUsProvider())
                            view.setSourcePath(activeSourcePath)
                            view.setOverlaySourcePath(
                                if (selectedEffects == listOf("composite") && overlayClip != null) {
                                    overlaySourcePath
                                } else {
                                    null
                                },
                            )
                            view.setOverlayPtsUs(overlayPtsUs)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (previewFullscreen) {
                    Popup(alignment = Alignment.TopEnd) {
                        TextButton(
                            onClick = { previewFullscreen = false },
                            modifier =
                                Modifier
                                    .padding(16.dp)
                                    .background(Color(0x99000000), RoundedCornerShape(8.dp)),
                        ) {
                            Text("Exit", color = Color.White)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text =
                            "${settings.width}×${settings.height} · ${settings.fps.toInt()} fps · " +
                                "${(settings.height * previewScale).toInt()}p PREVIEW · $effectLabel" +
                                if (proxyBuilding) {
                                    " · proxy building"
                                } else if (activeSourcePath != originalSourcePath) {
                                    " · PROXY"
                                } else {
                                    ""
                                },
                        color = StudioMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { showFxRack = !showFxRack },
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(if (showFxRack) "Hide FX" else "Show FX", fontSize = 11.sp)
                    }
                    TextButton(
                        onClick = { previewFullscreen = true },
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("Full", fontSize = 11.sp)
                    }
                }
                Text(
                    text =
                        "preview ${renderStats.fps.roundToInt()} fps · " +
                            "${String.format(Locale.US, "%.1f", renderStats.frameMillis)} ms · " +
                            "${renderStats.tiles} tiles ${renderStats.format}",
                    color = StudioMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text =
                        "source: ${activeSourcePath?.let { File(it).name } ?: "procedural"}" +
                            " · clip: $activeClipLabel" +
                            (importStatus?.let { " · $it" } ?: ""),
                    color = StudioMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showFxRack) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedEffects.isEmpty(),
                            onClick = { selectedEffects = emptyList() },
                            label = { Text("Clean") },
                        )
                        FilterChip(
                            selected = selectedEffects == listOf("color"),
                            onClick = { selectedEffects = listOf("color") },
                            label = { Text("Color") },
                        )
                        FilterChip(
                            selected = selectedEffects == listOf("composite"),
                            onClick = { selectedEffects = listOf("composite") },
                            label = { Text("Composite") },
                        )
                        listOf("warp", "glitch", "vectorify", "keyer", "oscillate", "optics", "style", "corner")
                            .forEach { effect ->
                                FilterChip(
                                    selected = effect in selectedEffects,
                                    onClick = {
                                        val base = selectedEffects.filter { it != "color" }
                                        selectedEffects = if (effect in base) base - effect else base + effect
                                    },
                                    label = { Text(effect.replaceFirstChar { it.uppercase() }) },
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
                            COMPOSITE_BLEND_MODES.forEachIndexed { index, name ->
                                FilterChip(
                                    selected = compositeBlendMode == index,
                                    onClick = { compositeBlendMode = index },
                                    label = { Text(name) },
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = {
                            val path =
                                ProxyDecisionPolicy.exportSource(
                                    originalSourcePath.orEmpty(),
                                    activeSourcePath,
                                )
                            if (path.isBlank()) return@Button
                            if (path.endsWith(".png", true) || path.endsWith(".jpg", true) ||
                                path.endsWith(".jpeg", true)
                            ) {
                                return@Button
                            }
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
                                        if (selectedEffects == listOf("composite")) overlaySourcePath else null,
                                    overlayPtsOffsetUs =
                                        if (selectedEffects == listOf("composite")) {
                                            overlayClip?.let { it.sourceInUs - it.startUs } ?: 0L
                                        } else {
                                            0L
                                        },
                                    bitRate = exportBitRate,
                                ),
                            )
                        },
                        modifier = Modifier.height(40.dp),
                    ) {
                        Text(
                            if (exporting) {
                                "Exporting…"
                            } else {
                                "Export ${String.format(Locale.US, "%.1fs", rangeDurationUs / 1_000_000.0)}"
                            },
                        )
                    }
                    Button(
                        onClick = { importLauncher.launch(arrayOf("video/*", "image/*")) },
                        modifier = Modifier.height(40.dp),
                    ) {
                        Text("Import")
                    }
                    if (exportState is ExportState.Success) {
                        TextButton(
                            onClick = {
                                val intent =
                                    Intent(Intent.ACTION_VIEW, Uri.parse(exportState.uri))
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                runCatching { context.startActivity(intent) }
                            },
                        ) {
                            Text("Open")
                        }
                    }
                    if (exporting) {
                        TextButton(onClick = onCancelExport) {
                            Text("Cancel")
                        }
                    }
                }
                Text(
                    text =
                        exportStatus
                            ?: "hardware H.264 · $exportWidth×$exportHeight · " +
                            "${exportBitRate / 1_000_000} Mbps",
                    color = StudioMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (exporting) {
                    LinearProgressIndicator(
                        progress = { exportProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TimelinePanel(
                    project = timelineProject,
                    playheadUsProvider = playheadUsProvider,
                    inPointUs = inPointUs,
                    outPointUs = outPointUs,
                    onPlayheadChange = { playheadUs = it },
                    isPlaying = isPlaying,
                    onPlayingChange = { isPlaying = it },
                    muted = muted,
                    onMutedChange = { muted = it },
                    audioPositionUs = {
                        val playback = audioPlayback
                        if (playback != null && playback.isActive()) {
                            playback.startPtsUs() + playback.positionUs()
                        } else {
                            null
                        }
                    },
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
                                        .onSuccess { persistenceStatus = "saved" }
                                        .onFailure { persistenceStatus = "save failed" }
                                }
                            }
                        }
                        trimBefore = null
                    },
                    onRippleTrimClip = { id, _ -> rippleTrim(id) },
                    onSlipClip = slipClip,
                    onSlideClip = slideClip,
                    onSplitClip = splitClip,
                    onDeleteClip = deleteClip,
                    onDetachAudio = detachAudio,
                    onMoveClipStart = { moveBefore = demoState },
                    onMoveClip = { id, start ->
                        demoState = ProjectEditor.moveClip(demoState, id, start)
                    },
                    onMoveClipEnd = { id, start ->
                        val before = moveBefore
                        val updated = ProjectEditor.moveClip(demoState, id, start)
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
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(timelineHeight)
                            .clip(RoundedCornerShape(12.dp)),
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = addMarker) {
                        Text("Add Marker")
                    }
                    TextButton(onClick = { showMarkers = true }) {
                        Text("Markers")
                    }
                    TextButton(onClick = { showShortcuts = true }) {
                        Text("Keys")
                    }
                    TextButton(onClick = { showMedia = true }) {
                        Text("Media")
                    }
                    TextButton(onClick = { showEq = true }) {
                        Text("EQ")
                    }
                    TextButton(onClick = { showProjects = true }) {
                        Text("Projects")
                    }
                    TextButton(onClick = addOverlay) {
                        Text("Add Overlay")
                    }
                    TextButton(onClick = { showSettings = true }) {
                        Text("Settings")
                    }
                    TextButton(onClick = { inPointUs = playheadUs }) {
                        Text("Set In")
                    }
                    TextButton(onClick = { outPointUs = playheadUs }) {
                        Text("Set Out")
                    }
                    TextButton(onClick = splitAll) {
                        Text("Split All")
                    }
                    TextButton(onClick = undo, enabled = undoStack.isNotEmpty()) {
                        Text("Undo")
                    }
                    TextButton(onClick = redo, enabled = redoStack.isNotEmpty()) {
                        Text("Redo")
                    }
                    Text(
                        text =
                            "project: $persistenceStatus" +
                                if (hasRange) {
                                    " · range ${formatSeconds(inPointUs)}–${formatSeconds(outPointUs)}"
                                } else {
                                    ""
                                },
                        color = StudioMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                SectionLabel(
                    text = "DEVICE",
                    modifier = Modifier.padding(top = 8.dp),
                )
                ProfileSummary(deviceProfile)
                SectionLabel(
                    text = "SAFE RECOVERY",
                    modifier = Modifier.padding(top = 8.dp),
                )
                RecoverySummary(renderGuard)
                SectionLabel(
                    text = "MODULES",
                    modifier = Modifier.padding(top = 8.dp),
                )
                studioModules.forEach { module ->
                    ModuleRow(module)
                }
                Text(
                    text = "rust audio core: ${remember { probeRustAbi() }}",
                    color = StudioAccent,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    text = "minSdk 26 · targetSdk 37 · compileSdk 37 · RGBA16F pipeline",
                    color = StudioMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
        if (showShortcuts) {
            AlertDialog(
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
            AlertDialog(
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
            AlertDialog(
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
                                                    activeMediaPath = asset.uri
                                                    prefs.edit().putString("source_path", asset.uri).apply()
                                                    renderView?.setSourcePath(asset.uri)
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
                                                                    .onSuccess { persistenceStatus = "bin updated" }
                                                                    .onFailure { persistenceStatus = "save failed" }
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
            AlertDialog(
                onDismissRequest = { tagAssetId = null },
                title = { Text("Tags · ${tagAsset.kind}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = tagText,
                            onValueChange = { tagText = it },
                            label = { Text("New tag") },
                            singleLine = true,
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
                                ProjectEditor.addAssetTag(demoState, tagAsset.assetId, tagText)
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
            AlertDialog(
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
            AlertDialog(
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
            AlertDialog(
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
            modifier = Modifier.height(40.dp),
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
            modifier = Modifier.height(40.dp),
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
