/*
 * Kinetix3D Studio — :ui-studio
 * Adaptive shell router and form-factor shells.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel

internal const val COMPACT_PORTRAIT_DOCK_ACTION_COUNT = 5

/**
 * TASK-007I-C §1.4 active-layer touch blocker for warm persistent panes: on the
 * active layer, consume every pointer change so touches on empty areas never
 * bleed through to the hidden (alpha 0, zIndex 0) pane underneath. Inactive
 * layers get no pointer input from this wrapper.
 */
internal fun Modifier.warmPaneTouchBlock(active: Boolean): Modifier =
    if (!active) {
        this
    } else {
        pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
        }
    }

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
    val nodeStudioActive = workspaceMode == StudioWorkspaceMode.NODE_STUDIO
    // TASK-007I-C §1.4: Timeline and Node Studio stay warm-mounted in a
    // persistent Box across every shell (COMPACT_PORTRAIT, COMPACT_LANDSCAPE,
    // MEDIUM_FOLDABLE with its 16.dp center spacer preserved, and
    // EXPANDED_DESKTOP); preview stays mounted. The shell's Modifier.weight(...)
    // applies to the outer Box(mod); both panes receive matchParentSize and
    // toggle via zIndex + alpha + opaque canvas + the active touch blocker, so
    // a workspace switch is a single GPU composite frame with zero freezes.
    val effectiveTimelineSlot: @Composable (Modifier) -> Unit = { mod ->
        Box(mod) {
            Box(
                Modifier
                    .matchParentSize()
                    .zIndex(if (nodeStudioActive) 0f else 1f)
                    .graphicsLayer { alpha = if (nodeStudioActive) 0f else 1f }
                    .background(ObsidianCanvas)
                    .warmPaneTouchBlock(!nodeStudioActive),
            ) {
                timelineSlot(Modifier.matchParentSize())
            }
            Box(
                Modifier
                    .matchParentSize()
                    .zIndex(if (nodeStudioActive) 1f else 0f)
                    .graphicsLayer { alpha = if (nodeStudioActive) 1f else 0f }
                    .background(ObsidianCanvas)
                    .warmPaneTouchBlock(nodeStudioActive),
            ) {
                nodeStudioSlot(Modifier.matchParentSize())
            }
        }
    }
    when (layoutMode) {
        StudioLayoutMode.COMPACT_LANDSCAPE -> {
            CompactLandscapeShell(
                focusMode = focusMode,
                compactChrome = compactChrome,
                previewSlot = previewSlot,
                timelineSlot = effectiveTimelineSlot,
                sidePanelSlot = sidePanelSlot,
                topBarSlot = topBarSlot,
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
    topBarSlot: @Composable (Modifier) -> Unit = {},
) {
    val weights =
        AdaptiveViewportLayoutMath.weightsFor(StudioLayoutMode.COMPACT_LANDSCAPE, focusMode)
    // TASK-008E §4.1: side panel becomes a dismissible overlay drawer, so
    // Modifier.weight(0f) can NEVER execute in the main column.
    var showLandscapeFxDrawer by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            topBarSlot(
                Modifier
                    .fillMaxWidth()
                    .height(weights.topBarHeightDp.dp),
            )
            HDivider()
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(weights.previewHeightWeight),
            ) {
                previewSlot(Modifier.fillMaxSize())
                // >= 48.dp FX pill replaces the crushed side panel in the preview row.
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(ObsidianPanel, RoundedCornerShape(999.dp))
                            .clickable { showLandscapeFxDrawer = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("FX", color = KinetixCyan)
                }
            }
            HDivider()
            timelineSlot(
                Modifier
                    .fillMaxWidth()
                    .weight(weights.timelineHeightWeight),
            )
        }
        if (showLandscapeFxDrawer) {
            // Overlay scrim + drawer inside the root Box (zero DialogWindow ->
            // KinetixRecomp == 0). Tapping the scrim dismisses.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        .clickable { showLandscapeFxDrawer = false },
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterEnd)
                        .widthIn(max = 320.dp)
                        .fillMaxHeight()
                        .background(ObsidianCanvas),
            ) {
                sidePanelSlot(Modifier.fillMaxSize())
            }
        }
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
    val weights =
        AdaptiveViewportLayoutMath.weightsFor(StudioLayoutMode.COMPACT_PORTRAIT, focusMode)
    Column(modifier = Modifier.fillMaxSize()) {
        topBarSlot(
            Modifier
                .fillMaxWidth()
                .height(weights.topBarHeightDp.dp),
        )
        HDivider()
        previewSlot(
            Modifier
                .fillMaxWidth()
                .weight(weights.previewHeightWeight),
        )
        HDivider()
        telemetrySlot(Modifier.fillMaxWidth())
        timelineSlot(
            Modifier
                .fillMaxWidth()
                .weight(weights.timelineHeightWeight),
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
    // FIX-005: vertical/width split from AdaptiveViewportLayoutMath (focus-independent).
    val weights =
        AdaptiveViewportLayoutMath.weightsFor(StudioLayoutMode.MEDIUM_FOLDABLE, StudioFocusMode.BALANCED)
    Column(modifier = Modifier.fillMaxSize()) {
        topBarSlot(Modifier.fillMaxWidth().height(weights.topBarHeightDp.dp))
        HDivider()
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(weights.previewHeightWeight),
        ) {
            previewSlot(
                Modifier
                    .weight(weights.previewWidthWeight)
                    .fillMaxHeight(),
            )
            // Static 16.dp center spacer (zero androidx.window dep) + 1.dp hairline dividers on both panes.
            VDivider()
            Spacer(Modifier.width(16.dp).fillMaxHeight().background(Color(0xFF0D1016)))
            VDivider()
            sidePanelSlot(
                Modifier
                    .weight(weights.sidePanelWidthWeight)
                    .fillMaxHeight(),
            )
        }
        HDivider()
        timelineSlot(
            Modifier
                .fillMaxWidth()
                .weight(weights.timelineHeightWeight),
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
    // FIX-005: vertical split from AdaptiveViewportLayoutMath; the fixed
    // 240.dp media pool / weight(1f) preview / 280.dp side rails are preserved.
    val weights =
        AdaptiveViewportLayoutMath.weightsFor(StudioLayoutMode.EXPANDED_DESKTOP, StudioFocusMode.BALANCED)
    Column(modifier = Modifier.fillMaxSize()) {
        topBarSlot(Modifier.fillMaxWidth().height(weights.topBarHeightDp.dp))
        HDivider()
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(weights.previewHeightWeight),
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
                .weight(weights.timelineHeightWeight),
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
