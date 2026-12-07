/*
 * Kinetix3D Studio — thin application shell.
 * All engine/UI work lives in the library modules; this class only boots the
 * studio surface hosted by :ui-studio and forwards the Application-owned live
 * device profile / crash-guard state.
 */

package com.kinetix3d.studio

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.kinetix3d.platform.ops.DiagnosticReportBuilder
import com.kinetix3d.platform.project.ProjectCatalog
import com.kinetix3d.platform.project.ProjectStore
import com.kinetix3d.ui.DebugAutomationConfig
import com.kinetix3d.ui.ExportRequest
import com.kinetix3d.ui.KinetixStudioApp
import com.kinetix3d.ui.demoMediaPath
import com.kinetix3d.ui.demoProjectState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val debugAutomationState = MutableStateFlow<DebugAutomationConfig?>(null)
    private val isDebuggable: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onResume() {
        super.onResume()
        (application as KinetixApplication).proxyPreemptionController.onForegroundResumed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isDebuggable) {
            debugAutomationState.value = parseDebugAutomation(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // FIX-005: full-bleed decor behind system bars/cutouts (zero pure-black bands).
        // LayoutParams cutout modes are NewApi-guarded for minSdk 26 / :app:lintDebug.
        window.decorView.setBackgroundColor(0xFF090B0E.toInt())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                }
        }
        if (isDebuggable) {
            debugAutomationState.value = parseDebugAutomation(intent)
        }

        val kinetix = application as KinetixApplication
        setContent {
            val deviceProfile by kinetix.deviceProfile.collectAsState()
            val renderGuard by kinetix.renderGuard.collectAsState()
            val quirks by kinetix.quirks.collectAsState()
            val debugAutomation by debugAutomationState.collectAsState()
            val context = LocalContext.current
            val ioScope = rememberCoroutineScope()
            var activeProjectId by rememberSaveable { mutableStateOf("demo") }
            val projectStore =
                remember(activeProjectId) {
                    ProjectStore.create(context.applicationContext, activeProjectId)
                }
            val catalog = remember { ProjectCatalog(File(context.filesDir, "projects")) }
            // ProjectCatalog list/create I/O never runs on the main thread.
            var projects by remember { mutableStateOf(emptyList<com.kinetix3d.platform.project.ProjectSummary>()) }
            LaunchedEffect(catalog) {
                projects = withContext(Dispatchers.IO) { catalog.list() }
            }
            // Just-in-time permission requests: the export request is held only while
            // the system dialog is up, then started from the launcher callback.
            var pendingExportRequest by remember { mutableStateOf<ExportRequest?>(null) }
            val notificationPermission =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    pendingExportRequest?.let { pending ->
                        pendingExportRequest = null
                        // A denied notification permission must never block the export.
                        ExportForegroundService.start(context, pending)
                    }
                }
            val storagePermission =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    val pending = pendingExportRequest
                    pendingExportRequest = null
                    if (pending != null) {
                        if (granted) {
                            ExportForegroundService.start(context, pending)
                        } else {
                            val deniedToast =
                                Toast.makeText(
                                    context,
                                    "Storage permission denied; export not started",
                                    Toast.LENGTH_LONG,
                                )
                            deniedToast.show()
                        }
                    }
                }
            DisposableEffect(projectStore) {
                onDispose { projectStore.close() }
            }
            KinetixStudioApp(
                deviceProfile = deviceProfile,
                renderGuard = renderGuard,
                projectStore = projectStore,
                platformApi = kinetix.platformApi,
                mediaPath = demoMediaPath(context),
                exportStateFlow = ExportForegroundService.state,
                onExport = { request ->
                    when {
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) != PackageManager.PERMISSION_GRANTED -> {
                            pendingExportRequest = request
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }

                        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            ) != PackageManager.PERMISSION_GRANTED -> {
                            pendingExportRequest = request
                            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }

                        else -> {
                            ExportForegroundService.start(context, request)
                        }
                    }
                },
                onCancelExport = { ExportForegroundService.cancel(context) },
                onOpenExport = { uri ->
                    runCatching { context.startActivity(ExportUriHelper.buildViewIntent(context, uri)) }
                },
                onShareExport = { uri ->
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(ExportUriHelper.buildShareIntent(context, uri), "Share export"),
                        )
                    }
                },
                projects = projects,
                onShareDiagnostics = {
                    ioScope.launch {
                        val zipFile =
                            withContext(Dispatchers.IO) {
                                val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

                                @Suppress("DEPRECATION")
                                val versionName = packageInfo.versionName ?: "unknown"
                                val versionCode =
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                        packageInfo.longVersionCode.toInt()
                                    } else {
                                        @Suppress("DEPRECATION")
                                        packageInfo.versionCode
                                    }
                                DiagnosticReportBuilder.buildZip(
                                    outputFile =
                                        File(
                                            context.filesDir,
                                            "exports/kinetix-diag-${System.currentTimeMillis()}.zip",
                                        ),
                                    profile = deviceProfile,
                                    quirks = quirks,
                                    remoteConfig = kinetix.remoteConfigStore.config.value,
                                    renderGuard = renderGuard,
                                    events = kinetix.diagnosticRingBuffer.snapshot(),
                                    appVersionName = versionName,
                                    appVersionCode = versionCode,
                                )
                            }
                        context.startActivity(
                            Intent.createChooser(
                                ExportUriHelper.buildShareIntent(context, Uri.fromFile(zipFile).toString()),
                                "Share Diagnostics",
                            ),
                        )
                    }
                },
                onOpenProject = { projectId ->
                    activeProjectId = projectId
                    ioScope.launch {
                        val listed = withContext(Dispatchers.IO) { catalog.list() }
                        projects = listed
                    }
                },
                onNewProject = {
                    val projectId = "project-${System.currentTimeMillis()}"
                    activeProjectId = projectId
                    ioScope.launch {
                        val listed =
                            withContext(Dispatchers.IO) {
                                catalog.create(projectId, demoProjectState().copy(projectId = projectId))
                                catalog.list()
                            }
                        projects = listed
                    }
                },
                decoderPool = kinetix.decoderPool,
                onRegisterRenderView = kinetix.proxyPreemptionController::registerRenderView,
                onUnregisterRenderView = kinetix.proxyPreemptionController::unregisterRenderView,
                onRegisterProxyWorker = kinetix.proxyPreemptionController::registerProxyWorker,
                onUnregisterProxyWorker = kinetix.proxyPreemptionController::unregisterProxyWorker,
                canStartProxy = kinetix.proxyPreemptionController::canStartProxy,
                debugAutomation = debugAutomation,
                quirks = quirks,
            )
        }
    }

    private fun parseDebugAutomation(intent: Intent): DebugAutomationConfig? {
        val importPath = intent.getStringExtra("kinetix_import_path")
        val autoPlay = intent.getBooleanExtra("kinetix_autoplay", false)
        val fullscreen = intent.getBooleanExtra("kinetix_fullscreen", false)
        val exportInUs = intent.getLongExtra("kinetix_export_in_us", -1L)
        val exportOutUs = intent.getLongExtra("kinetix_export_out_us", -1L)
        val cancelAfterMs = intent.getLongExtra("kinetix_cancel_after_ms", -1L)
        // strict snake-case Intent extras, strictly gated by FLAG_DEBUGGABLE (isDebuggable)
        val openTrackpad = intent.getBooleanExtra("kinetix_open_trackpad", false)
        val openGraphEditor = intent.getBooleanExtra("kinetix_open_graph_editor", false)
        val enableOnionSkin = intent.getBooleanExtra("kinetix_enable_onion_skin", false)
        val enablePolygonPen = intent.getBooleanExtra("kinetix_enable_polygon_pen", false)
        // Phase 5D strict snake-case extras, FLAG_DEBUGGABLE-gated (zero collision with existing keys)
        val openNodeStudio = intent.getBooleanExtra("kinetix_open_node_studio", false)
        val openOperatorSearch = intent.getBooleanExtra("kinetix_open_operator_search", false)
        val enableViewerSplit = intent.getBooleanExtra("kinetix_enable_viewer_split", false)
        // Phase 6D: 4 unique FLAG_DEBUGGABLE-gated snake-case extras.
        val openExportSheet = intent.getBooleanExtra("kinetix_open_export_sheet", false)
        val openStage3D = intent.getBooleanExtra("kinetix_open_stage3d", false)
        val openGlslEditor = intent.getBooleanExtra("kinetix_open_glsl_editor", false)
        val exportFormat = intent.getStringExtra("kinetix_export_format")
        // TASK-006F: deterministic paused-frame extras for the uncheatable FX gate.
        val debugFx = intent.getStringExtra("kinetix_debug_fx")
        val seekUs = intent.getLongExtra("kinetix_seek_us", -1L)
        val hasAny =
            importPath != null ||
                autoPlay ||
                fullscreen ||
                exportInUs >= 0L ||
                exportOutUs >= 0L ||
                cancelAfterMs >= 0L ||
                openTrackpad ||
                openGraphEditor ||
                enableOnionSkin ||
                enablePolygonPen ||
                openNodeStudio ||
                openOperatorSearch ||
                enableViewerSplit ||
                openExportSheet ||
                openStage3D ||
                openGlslEditor ||
                exportFormat != null ||
                debugFx != null ||
                seekUs >= 0L
        if (!hasAny) return null
        return DebugAutomationConfig(
            importPath = importPath,
            autoPlay = autoPlay,
            fullscreen = fullscreen,
            exportInUs = exportInUs,
            exportOutUs = exportOutUs,
            cancelAfterMs = cancelAfterMs,
            openTrackpad = openTrackpad,
            openGraphEditor = openGraphEditor,
            enableOnionSkin = enableOnionSkin,
            enablePolygonPen = enablePolygonPen,
            openNodeStudio = openNodeStudio,
            openOperatorSearch = openOperatorSearch,
            enableViewerSplit = enableViewerSplit,
            openExportSheet = openExportSheet,
            openStage3D = openStage3D,
            openGlslEditor = openGlslEditor,
            exportFormat = exportFormat,
            debugFx = debugFx,
            seekUs = seekUs,
            nonce = System.nanoTime(),
        )
    }
}
