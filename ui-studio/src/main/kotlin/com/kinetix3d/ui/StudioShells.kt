/*
 * Kinetix3D Studio — :ui-studio
 * Adaptive shell router and form-factor shells.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel

internal const val COMPACT_PORTRAIT_DOCK_ACTION_COUNT = 5

@Composable
fun StudioShellRouter(
    layoutMode: StudioLayoutMode,
    heightDp: Int,
    focusMode: StudioFocusMode,
    onToggleFocusMode: () -> Unit,
    previewSlot: @Composable (Modifier) -> Unit,
    timelineSlot: @Composable (Modifier) -> Unit,
    topBarSlot: @Composable (Modifier) -> Unit,
    sidePanelSlot: @Composable (Modifier) -> Unit,
    telemetrySlot: @Composable (Modifier) -> Unit = {},
    bottomSheetSlot: @Composable () -> Unit = {},
    mediaPoolSlot: @Composable (Modifier) -> Unit = {},
    bottomDockSlot: (@Composable (Modifier) -> Unit)? = null,
    workspaceMode: StudioWorkspaceMode = StudioWorkspaceMode.TIMELINE,
    nodeStudioSlot: @Composable (Modifier) -> Unit = {},
) {
    val compactChrome = useCompactTimelineChrome(layoutMode, heightDp)
    // Phase 5D: NODE_STUDIO routes the workspace slot to NodeStudioCanvas across
    // COMPACT_PORTRAIT, COMPACT_LANDSCAPE, MEDIUM_FOLDABLE (16.dp center
    // spacer preserved) and EXPANDED_DESKTOP; preview stays mounted.
    val effectiveTimelineSlot: @Composable (Modifier) -> Unit =
        if (workspaceMode == StudioWorkspaceMode.NODE_STUDIO) nodeStudioSlot else timelineSlot
    when (layoutMode) {
        StudioLayoutMode.COMPACT_LANDSCAPE -> {
            CompactLandscapeShell(
                focusMode = focusMode,
                compactChrome = compactChrome,
                previewSlot = previewSlot,
                timelineSlot = effectiveTimelineSlot,
                sidePanelSlot = sidePanelSlot,
            )
        }

        StudioLayoutMode.COMPACT_PORTRAIT -> {
            CompactPortraitShell(
                compactChrome = compactChrome,
                focusMode = focusMode,
                previewSlot = previewSlot,
                timelineSlot = effectiveTimelineSlot,
                topBarSlot = topBarSlot,
                telemetrySlot = telemetrySlot,
                bottomSheetSlot = bottomSheetSlot,
                bottomDockSlot = bottomDockSlot,
            )
        }

        StudioLayoutMode.MEDIUM_FOLDABLE -> {
            MediumFoldableShell(
                previewSlot = previewSlot,
                timelineSlot = effectiveTimelineSlot,
                sidePanelSlot = sidePanelSlot,
                topBarSlot = topBarSlot,
            )
        }

        StudioLayoutMode.EXPANDED_DESKTOP -> {
            ExpandedDesktopShell(
                previewSlot = previewSlot,
                timelineSlot = effectiveTimelineSlot,
                sidePanelSlot = sidePanelSlot,
                topBarSlot = topBarSlot,
                mediaPoolSlot = mediaPoolSlot,
            )
        }
    }
}

@Composable
private fun VDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().width(1.dp).background(ObsidianHairline))
}

@Composable
private fun HDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(ObsidianHairline))
}

@Composable
fun CompactLandscapeShell(
    focusMode: StudioFocusMode,
    compactChrome: Boolean,
    previewSlot: @Composable (Modifier) -> Unit,
    timelineSlot: @Composable (Modifier) -> Unit,
    sidePanelSlot: @Composable (Modifier) -> Unit,
) {
    val timelineWeight =
        when (focusMode) {
            StudioFocusMode.BALANCED -> 0.48f
            StudioFocusMode.FOCUS_TIMELINE -> 0.72f
            StudioFocusMode.FOCUS_PREVIEW -> 0.28f
            StudioFocusMode.FOCUS_DECK -> 0.72f
        }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f - timelineWeight),
        ) {
            previewSlot(
                Modifier
                    .weight(0.52f)
                    .fillMaxHeight(),
            )
            VDivider()
            sidePanelSlot(
                Modifier
                    .weight(0.48f)
                    .fillMaxHeight(),
            )
        }
        HDivider()
        timelineSlot(
            Modifier
                .fillMaxWidth()
                .weight(timelineWeight),
        )
    }
}

@Composable
fun CompactPortraitShell(
    compactChrome: Boolean,
    focusMode: StudioFocusMode,
    previewSlot: @Composable (Modifier) -> Unit,
    timelineSlot: @Composable (Modifier) -> Unit,
    topBarSlot: @Composable (Modifier) -> Unit,
    telemetrySlot: @Composable (Modifier) -> Unit,
    bottomSheetSlot: @Composable () -> Unit,
    bottomDockSlot: (@Composable (Modifier) -> Unit)? = null,
) {
    val previewWeight =
        when (focusMode) {
            StudioFocusMode.FOCUS_PREVIEW -> 0.48f
            StudioFocusMode.FOCUS_DECK -> 0.28f
            else -> 0.36f
        }
    Column(modifier = Modifier.fillMaxSize()) {
        topBarSlot(
            Modifier
                .fillMaxWidth()
                .height(44.dp),
        )
        HDivider()
        previewSlot(
            Modifier
                .fillMaxWidth()
                .weight(previewWeight),
        )
        HDivider()
        telemetrySlot(Modifier.fillMaxWidth())
        timelineSlot(
            Modifier
                .fillMaxWidth()
                .weight(1f - previewWeight),
        )
        bottomDockSlot?.let { dock ->
            HDivider()
            dock(
                Modifier
                    .fillMaxWidth()
                    .background(ObsidianPanel)
                    .height(52.dp),
            )
        }
    }
    bottomSheetSlot()
}

@Composable
fun MediumFoldableShell(
    previewSlot: @Composable (Modifier) -> Unit,
    timelineSlot: @Composable (Modifier) -> Unit,
    sidePanelSlot: @Composable (Modifier) -> Unit,
    topBarSlot: @Composable (Modifier) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        topBarSlot(Modifier.fillMaxWidth().height(44.dp))
        HDivider()
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(0.58f),
        ) {
            previewSlot(
                Modifier
                    .weight(0.58f)
                    .fillMaxHeight(),
            )
            // Static 16.dp center spacer (zero androidx.window dep) + 1.dp hairline dividers on both panes.
            VDivider()
            Spacer(Modifier.width(16.dp).fillMaxHeight().background(Color(0xFF0D1016)))
            VDivider()
            sidePanelSlot(
                Modifier
                    .weight(0.42f)
                    .fillMaxHeight(),
            )
        }
        HDivider()
        timelineSlot(
            Modifier
                .fillMaxWidth()
                .weight(0.42f),
        )
    }
}

@Composable
fun ExpandedDesktopShell(
    previewSlot: @Composable (Modifier) -> Unit,
    timelineSlot: @Composable (Modifier) -> Unit,
    sidePanelSlot: @Composable (Modifier) -> Unit,
    topBarSlot: @Composable (Modifier) -> Unit,
    mediaPoolSlot: @Composable (Modifier) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        topBarSlot(Modifier.fillMaxWidth().height(44.dp))
        HDivider()
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(0.62f),
        ) {
            mediaPoolSlot(
                Modifier
                    .width(240.dp)
                    .fillMaxHeight(),
            )
            VDivider()
            previewSlot(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            VDivider()
            sidePanelSlot(
                Modifier
                    .width(280.dp)
                    .fillMaxHeight(),
            )
        }
        HDivider()
        timelineSlot(
            Modifier
                .fillMaxWidth()
                .weight(0.38f),
        )
    }
}

@Composable
fun FullscreenExitOverlay(
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        TextButton(
            onClick = onExit,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(12.dp)
                    .height(48.dp)
                    .background(Color(0x99000000)),
        ) {
            Text("Exit", color = Color.White)
        }
    }
}
