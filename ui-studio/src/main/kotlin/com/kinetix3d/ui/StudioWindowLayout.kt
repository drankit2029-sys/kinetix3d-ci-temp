/*
 * Kinetix3D Studio — :ui-studio
 * Pure layout classifier for adaptive multi-form-factor shells.
 */

package com.kinetix3d.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class StudioLayoutMode {
    COMPACT_LANDSCAPE,
    COMPACT_PORTRAIT,
    MEDIUM_FOLDABLE,
    EXPANDED_DESKTOP,
}

enum class StudioFocusMode {
    BALANCED,
    FOCUS_TIMELINE,
    FOCUS_PREVIEW,
    FOCUS_DECK,
}

/**
 * Phase 5D workspace mode. TIMELINE keeps the classic NLE shell; NODE_STUDIO
 * swaps the timeline slot for the Obsidian [NodeStudioCanvas] while keeping
 * the single permanently mounted preview surface (0x0 parking, zero
 * SurfaceView detach / EGL teardown) and the hoisted PlaybackClock intact.
 */
enum class StudioWorkspaceMode {
    TIMELINE,
    NODE_STUDIO,
}

/**
 * Phase 6D: single mutually-exclusive Layer-1 viewport overlay mode. Replaces
 * Phase 5D's independent boolean flags so at most one interactive overlay owns
 * the preview surface at a time.
 */
enum class ViewportOverlayMode {
    NONE,
    POLYGON_PEN,
    VIEWER_SPLIT,
    STAGE_3D_CAMERA,
}

fun classifyStudioLayout(
    widthDp: Int,
    heightDp: Int,
): StudioLayoutMode =
    when {
        heightDp < 480 && widthDp >= 560 -> StudioLayoutMode.COMPACT_LANDSCAPE
        widthDp < 600 -> StudioLayoutMode.COMPACT_PORTRAIT
        widthDp < 840 -> StudioLayoutMode.MEDIUM_FOLDABLE
        else -> StudioLayoutMode.EXPANDED_DESKTOP
    }

fun useCompactTimelineChrome(
    layoutMode: StudioLayoutMode,
    heightDp: Int,
): Boolean =
    layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE ||
        (layoutMode == StudioLayoutMode.COMPACT_PORTRAIT && heightDp < 480)

data class StudioLayoutMetrics(
    val topBarHeight: Dp,
    val timelineTrackHeight: Dp,
    val timelineRulerHeight: Dp,
    val minTouchTarget: Dp,
    val compactChrome: Boolean,
)

fun studioLayoutMetrics(
    layoutMode: StudioLayoutMode,
    heightDp: Int,
): StudioLayoutMetrics {
    val compact = useCompactTimelineChrome(layoutMode, heightDp)
    return StudioLayoutMetrics(
        topBarHeight = if (layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE) 0.dp else 44.dp,
        timelineTrackHeight = if (compact) 40.dp else 44.dp,
        timelineRulerHeight = 28.dp,
        minTouchTarget = if (compact) 32.dp else 44.dp,
        compactChrome = compact,
    )
}
