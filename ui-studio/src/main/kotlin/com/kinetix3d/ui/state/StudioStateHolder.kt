/*
 * Kinetix3D Studio — :ui-studio
 * @Stable UI/shell state holder. Owns the non-delegated hot state (playhead,
 * viewer split) plus every modal/focus flag, and wires the five coordinators.
 *
 * KinetixRecomp == 0 invariant: playheadUsState is a non-delegated
 * MutableLongState and must only be read from leaf draw/layout/effect scopes,
 * never from KinetixStudioApp's root composition body.
 */

package com.kinetix3d.ui.state

import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntRect
import com.kinetix3d.model.CopiedCurve
import com.kinetix3d.model.CopiedFxStack
import com.kinetix3d.model.ProjectState
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.RenderStats
import com.kinetix3d.ui.AxisLock
import com.kinetix3d.ui.CurveParamTarget
import com.kinetix3d.ui.GraphEditorMode
import com.kinetix3d.ui.SafeZonePreset
import com.kinetix3d.ui.StudioFocusMode
import com.kinetix3d.ui.StudioWorkspaceMode
import com.kinetix3d.ui.ViewportOverlayMode
import com.kinetix3d.ui.emptyProjectState

/** TASK-009A §2.2: strictly monotonic transient banner event (repeats always re-trigger). */
data class StatusBannerEvent(
    val seq: Long,
    val message: String,
)

@Stable
class StudioStateHolder(
    initialProject: ProjectState = emptyProjectState(),
    initialMediaPath: String? = null,
) {
    // ---- Non-delegated hot state (NEVER read in the root composition body) ----
    val playheadUsState: MutableLongState = mutableLongStateOf(0L)
    val splitFractionState: MutableFloatState = mutableFloatStateOf(0.5f)

    // ---- Coordinators ----
    val playback = PlaybackCoordinator(playheadUsState)
    val timeline = TimelineEditCoordinator(initialProject)
    val mediaImport = MediaImportCoordinator(initialMediaPath)
    val nodeGraph = NodeGraphCoordinator()
    val export = ExportCoordinator()

    /** Shared clip selection (owned by the timeline coordinator). */
    val selectedClipIdState: MutableState<String?> get() = timeline.selectedClipIdState

    // ---- Workspace / shell ----
    val workspaceModeState = mutableStateOf(StudioWorkspaceMode.TIMELINE)
    val previewVisibleState = mutableStateOf(true)
    val viewportOverlayModeState = mutableStateOf(ViewportOverlayMode.NONE)
    val focusModeState = mutableStateOf(StudioFocusMode.BALANCED)
    val sidePanelTabState = mutableIntStateOf(0)
    val lowerDeckTabState = mutableIntStateOf(0)
    val previewFullscreenState = mutableStateOf(false)
    val compareNodeIdState = mutableStateOf<String?>(null)
    val showPortraitSheetState = mutableStateOf(false)
    val graphEditorModeState = mutableStateOf(GraphEditorMode.VALUE)
    val selectedCurveParamState = mutableStateOf<CurveParamTarget?>(null)

    // ---- Modals / focus flags ----
    val showSettingsState = mutableStateOf(false)
    val showProjectsState = mutableStateOf(false)
    val showMediaState = mutableStateOf(false)
    val showMarkersState = mutableStateOf(false)
    val showShortcutsState = mutableStateOf(false)
    val showEqState = mutableStateOf(false)
    val showOperatorSearchState = mutableStateOf(false)
    val operatorSearchActiveState = mutableStateOf(false)
    val tagAssetIdState = mutableStateOf<String?>(null)
    val tagTextState = mutableStateOf("")
    val precisionPillActiveState = mutableStateOf(false)
    val textInputFocusedRawState = mutableStateOf(false)
    val showPresetShareSheetState = mutableStateOf(false)
    val showPrivacySheetState = mutableStateOf(false)
    val showStarterTemplatesState = mutableStateOf(false)
    val showPermissionsHubState = mutableStateOf(false)
    val showOssLicensesState = mutableStateOf(false)

    // ---- Timeline range ----
    val inPointUsState = mutableLongStateOf(0L)
    val outPointUsState = mutableLongStateOf(0L)
    val beatMarkersUsState = mutableStateOf<List<Long>>(emptyList())
    val beatSnapEnabledState = mutableStateOf(true)
    val rippleModeState = mutableStateOf(false)
    val syncLockState = mutableStateOf(false)

    // ---- Persistence status ----
    val persistenceStatusState = mutableStateOf("in-memory demo")

    // ---- TASK-009A §2.2: transient user-action status banner (decoupled from
    // background persistenceStatusState) ----
    private var statusBannerSeq: Long = 0L
    val statusBannerEventState = mutableStateOf<StatusBannerEvent?>(null)

    fun postStatusBanner(message: String) {
        if (message.isBlank()) return
        statusBannerSeq += 1L
        statusBannerEventState.value = StatusBannerEvent(seq = statusBannerSeq, message = message)
        // Safe in non-Android-mocked :ui-studio JVM unit tests (no unitTests.isReturnDefaultValues).
        runCatching {
            android.util.Log.i(
                "KinetixWorkflow",
                "event=status_banner seq=$statusBannerSeq message=$message",
            )
        }
    }

    // ---- TASK-009A §2.2: creator clipboard & extraction guard ----
    val isExtractingAudioState = mutableStateOf(false)
    val copiedFxStackState = mutableStateOf<CopiedFxStack?>(null)
    val copiedCurveState = mutableStateOf<CopiedCurve?>(null)

    // ---- Viewport / preview ----
    val renderViewState = mutableStateOf<KinetixRenderView?>(null)
    val renderStatsState = mutableStateOf(RenderStats())
    val previewBoundsState = mutableStateOf(IntRect.Zero)
    val rootCoordsHolder: Array<LayoutCoordinates?> = arrayOfNulls(1)
    val onionSkinEnabledState = mutableStateOf(false)
    val loupeActiveState = mutableStateOf(false)
    val loupeAnchorPxState = mutableStateOf(Offset.Zero)
    val loupeContainerSizeState = mutableStateOf(Size.Zero)
    val previewAxisLockState = mutableStateOf(AxisLock.NONE)
    val safeZonePresetState = mutableStateOf(SafeZonePreset.OFF)
    val selectedPenVertexIndexState = mutableStateOf<Int?>(null)
    val uniformScaleLockState = mutableStateOf(true)
    val activeTrackpadModeState = mutableStateOf(com.kinetix3d.ui.OmniTrackpadMode.MOVE)
    val showLandscapeFxDrawerState = mutableStateOf(false)

    // ---- Audio EQ ----
    val eqLowDbState = mutableStateOf(0f)
    val eqMidDbState = mutableStateOf(0f)
    val eqHighDbState = mutableStateOf(0f)

    // ---- Convenience derived flags ----
    val viewerSplitEnabled: Boolean get() = viewportOverlayModeState.value == ViewportOverlayMode.VIEWER_SPLIT
    val polygonPenEnabled: Boolean get() = viewportOverlayModeState.value == ViewportOverlayMode.POLYGON_PEN
    val stage3DCameraMode: Boolean get() = viewportOverlayModeState.value == ViewportOverlayMode.STAGE_3D_CAMERA

    // ---- Composition-injected shell callbacks ----
    var canExport4k: Boolean = true
    var onOpenProject: (String) -> Unit = {}
    var onNewProject: () -> Unit = {}
}
