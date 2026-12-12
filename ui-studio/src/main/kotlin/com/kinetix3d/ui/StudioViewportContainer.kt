/*
 * Kinetix3D Studio — :ui-studio
 * Layer-1 preview surface container: permanently mounted AndroidView with 0x0
 * parking (including phone IME), the mutually exclusive ViewportOverlayMode
 * overlays and the Layer-2 FullscreenExitOverlay. Also hosts the studio top bar
 * and preview telemetry strip so KinetixStudioApp stays a thin composition root.
 */

package com.kinetix3d.ui

import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.kinetix3d.media.DecoderPool
import com.kinetix3d.media.ThermalThrottlePolicy
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.model.displayName
import com.kinetix3d.platform.api.ThermalStatus
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.LoupeSpec
import com.kinetix3d.render.OnionSkinConfig
import com.kinetix3d.render.PolygonMaskMath
import com.kinetix3d.render.RenderStats
import com.kinetix3d.render.ViewportPoint2D
import com.kinetix3d.render.computeLetterboxViewport
import com.kinetix3d.ui.state.StudioStateHolder
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianElevated
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianIconButton
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianPillBadge
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import com.kinetix3d.ui.theme.PreviewTelemetryPill
import com.kinetix3d.ui.theme.StudioIcons
import com.kinetix3d.ui.theme.sanitizeTelemetryDisplayName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * TASK-008A §2 pure loupe gate: the offset loupe may activate ONLY while the
 * POLYGON_PEN viewport overlay owns the preview AND the pointer is pressed.
 * Plain preview taps in NONE / VIEWER_SPLIT / STAGE_3D_CAMERA modes must
 * never activate the loupe (kills the stray oversized blue circle on tap).
 */
internal fun shouldActivateLoupe(
    mode: ViewportOverlayMode,
    pressed: Boolean,
): Boolean = mode == ViewportOverlayMode.POLYGON_PEN && pressed

/** Layer-1 + Layer-2 preview surface with 0x0 parking and exclusive overlays. */
@Composable
internal fun StudioPreviewPane(
    slotModifier: Modifier,
    holder: StudioStateHolder,
) {
    Box(
        modifier =
            slotModifier
                .onGloballyPositioned { coords ->
                    val root = holder.rootCoordsHolder[0] ?: return@onGloballyPositioned
                    val pos = root.localPositionOf(coords, Offset.Zero)
                    val size = coords.size
                    val rect =
                        IntRect(
                            pos.x.roundToInt(),
                            pos.y.roundToInt(),
                            (pos.x + size.width).roundToInt(),
                            (pos.y + size.height).roundToInt(),
                        )
                    if (holder.previewBoundsState.value != rect) holder.previewBoundsState.value = rect
                },
    )
}

/** Layer-1 + Layer-2 preview surface with 0x0 parking and exclusive overlays. */
@Composable
internal fun StudioViewportContainer(
    holder: StudioStateHolder,
    decoderPool: DecoderPool?,
    activeSourcePathProvider: () -> String?,
    activeCompareNodeId: String?,
    effectiveNodeGraph: NodeGraph,
    mediaError: String?,
    imeVisible: Boolean,
    onRegisterRenderView: (KinetixRenderView) -> Unit,
    onRelinkMedia: () -> Unit = {},
    onClearBrokenSource: () -> Unit = {},
    activeClipIdProvider: () -> String? = {
        holder.timeline.demoState
            .activeComposition()
            .clips.keys
            .firstOrNull()
    },
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
) {
    // Leaf read (TASK-007I-C §1.2): the root passes a provider so playhead-
    // derived path changes never recompose KinetixStudioApp.
    val activeSourcePath = activeSourcePathProvider()
    val previewVisibleState = holder.previewVisibleState
    val previewBoundsState = holder.previewBoundsState
    // Compose-phase read: overlays below must not be first composed while
    // previewBounds is still Zero (container then measures 0x0 and their
    // semantics nodes are poisoned/excluded from the a11y tree for good,
    // even after the container is placed at its real size).
    val previewBounds = previewBoundsState.value
    val hasPreviewBounds = previewBounds.width > 0 && previewBounds.height > 0
    val previewFullscreen = holder.previewFullscreenState.value
    val viewportOverlayMode = holder.viewportOverlayModeState.value
    val viewerSplitEnabled = viewportOverlayMode == ViewportOverlayMode.VIEWER_SPLIT
    val polygonPenEnabled = viewportOverlayMode == ViewportOverlayMode.POLYGON_PEN
    val stage3DCameraMode = viewportOverlayMode == ViewportOverlayMode.STAGE_3D_CAMERA
    val loupeActive = holder.loupeActiveState.value
    val loupeAnchorPx = holder.loupeAnchorPxState.value
    val loupeContainerSize = holder.loupeContainerSizeState.value
    val previewAxisLock = holder.previewAxisLockState.value
    val transientMutationManager = holder.nodeGraph.transientMutationManager
    val landscapeDrawerBlocking =
        layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE && holder.showLandscapeFxDrawerState.value
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val activeCompForRect = holder.timeline.demoState.activeComposition()
    val letterboxRect =
        if (loupeContainerSize.width > 0f && loupeContainerSize.height > 0f) {
            val lb =
                computeLetterboxViewport(
                    activeCompForRect.settings.width,
                    activeCompForRect.settings.height,
                    loupeContainerSize.width.toInt(),
                    loupeContainerSize.height.toInt(),
                )
            Rect(lb.x.toFloat(), lb.y.toFloat(), (lb.x + lb.width).toFloat(), (lb.y + lb.height).toFloat())
        } else {
            null
        }
    val compositionRect = letterboxRect
    val stage3DCameraAccumulator = holder.nodeGraph.stage3DCameraAccumulator
    // TASK-008A §2: latest POLYGON_PEN enablement for the pointer observer
    // below (plain taps outside POLYGON_PEN must never raise the loupe).
    val currentPolygonPenEnabled by rememberUpdatedState(polygonPenEnabled)
    val currentViewportOverlayMode by rememberUpdatedState(viewportOverlayMode)
    val currentActiveClipIdProvider by rememberUpdatedState(activeClipIdProvider)
    LaunchedEffect(polygonPenEnabled) {
        if (!polygonPenEnabled) holder.loupeActiveState.value = false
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
                    val previewVisible = previewVisibleState.value && !imeVisible && !landscapeDrawerBlocking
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
                    holder.loupeContainerSizeState.value =
                        androidx.compose.ui.geometry
                            .Size(size.width.toFloat(), size.height.toFloat())
                },
    ) {
        AndroidView(
            factory = { ctx ->
                KinetixRenderView(ctx).also { view ->
                    // NEVER call setZOrderOnTop(true)
                    decoderPool?.let { view.setDecoderPool(it) }
                    onRegisterRenderView(view)
                    view.onStats = { stats -> holder.renderStatsState.value = stats }
                    view.onSourceError = { err -> holder.mediaImport.mediaErrorState.value = err }
                    holder.renderViewState.value = view
                    view.setSourcePath(activeSourcePath)
                }
            },
            update = {},
            // CRITICAL: never clip this SurfaceView below API 33.
            modifier = Modifier.fillMaxSize(),
        )
        // FIX-005: calibrated obsidian grid on the empty/error canvas (never pure
        // black). Zero-recomp Canvas, no pointer input, reads no playhead state.
        // Rendered right above AndroidView and below the prompt/recovery card.
        if (previewVisibleState.value && (activeSourcePath == null || mediaError != null)) {
            CalibratedViewportGrid(modifier = Modifier.matchParentSize())
        }
        // Empty-canvas prompt / decode-error pill: non-blocking overlay
        // (no clickable modifier) above the dark preview surface.
        if (mediaError != null && hasPreviewBounds) {
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .background(ObsidianCard, RoundedCornerShape(10.dp))
                        .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).background(KinetixAmberAlias, CircleShape))
                    Text(
                        text = mediaError,
                        color = InkPrimary,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier =
                            Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(KinetixCyan, RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) { onRelinkMedia() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Relink Media",
                            color = KinetixOnCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(ObsidianElevated, RoundedCornerShape(999.dp))
                                .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) { onClearBrokenSource() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Reset",
                            color = InkPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        } else if (activeSourcePath == null && previewVisibleState.value && hasPreviewBounds) {
            // Explicit-size merged wrapper: wrap-content card subtree under this
            // custom-layout container never enters the a11y tree (dump shows only
            // the explicit-size preview_viewport_rect sibling), so surface the card
            // through a matchParentSize semantics node like that sibling.
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .semantics(mergeDescendants = true) { contentDescription = "Import Media" },
            ) {
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .padding(16.dp)
                            .background(ObsidianCard.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
                            .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Import a video or photo to start editing",
                        color = InkSecondary,
                        fontSize = 12.sp,
                    )
                    Box(
                        modifier =
                            Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(KinetixCyan, RoundedCornerShape(999.dp))
                                .semantics(mergeDescendants = true) { contentDescription = "Import Media" }
                                .testTag("empty_import_media_button")
                                .clickable(role = Role.Button) { onRelinkMedia() }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Import Media",
                            color = KinetixOnCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        // Layer-1 matchParentSize overlays above AndroidView (Layer 2 reserved for FullscreenExitOverlay)
        if (previewVisibleState.value) {
            MagneticAxisGuide(
                axisLock = previewAxisLock,
                modifier = Modifier.matchParentSize(),
                compositionRect = compositionRect,
            )
        }
        // Phase 7A: 9:16 creator safe-zone overlay (non-interactive; excluded from export).
        if (previewVisibleState.value) {
            SafeZoneOverlay(
                preset = holder.safeZonePresetState.value,
                modifier = Modifier.matchParentSize(),
                compositionRect = compositionRect,
                clearBottomQuickTools = layoutMode != StudioLayoutMode.COMPACT_PORTRAIT,
                polygonPenEnabled = polygonPenEnabled,
            )
            compositionRect?.let { rect ->
                Box(
                    modifier =
                        Modifier
                            .absoluteOffset { IntOffset(rect.left.toInt(), rect.top.toInt()) }
                            .size(
                                with(LocalDensity.current) {
                                    androidx.compose.ui.unit
                                        .Dp(rect.width / density)
                                },
                                with(LocalDensity.current) {
                                    androidx.compose.ui.unit
                                        .Dp(rect.height / density)
                                },
                            ).semantics { contentDescription = "preview_viewport_rect" },
                )
            }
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
                        com.kinetix3d.model.OverrideKey(stage3DCameraNodeId, "orbitYaw") to camera.yawDeg,
                        com.kinetix3d.model.OverrideKey(stage3DCameraNodeId, "orbitPitch") to camera.pitchDeg,
                        com.kinetix3d.model.OverrideKey(stage3DCameraNodeId, "dolly") to camera.dolly,
                        com.kinetix3d.model.OverrideKey(stage3DCameraNodeId, "fov") to camera.fovDeg,
                    ),
                )
                holder.renderViewState.value?.setTransientOverrides(transientMutationManager.snapshot())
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
        // PolygonPenOverlay (seeded from existing mask) — mounted before loupe so loupe draws above
        val penClipId = holder.selectedClipIdState.value ?: currentActiveClipIdProvider() ?: ""
        val penClip =
            holder.timeline.demoState
                .activeComposition()
                .clips[penClipId]
        val existingShape: com.kinetix3d.model.PolygonShape? =
            run {
                val polyNode =
                    penClip
                        ?.nodeGraph
                        ?.nodes
                        ?.values
                        ?.firstOrNull { it.schemaId == "kinetix.polygon" }
                val targetId =
                    (
                        polyNode?.inputs?.get(
                            "targetPolygonId",
                        ) as? com.kinetix3d.model.NodeInput.Literal
                    )?.value
                if (targetId != null) {
                    holder.timeline.demoState
                        .activeComposition()
                        .polygons[targetId]
                } else {
                    holder.timeline.demoState
                        .activeComposition()
                        .polygons.values
                        .firstOrNull()
                }
            }
        // Passive dashed contour preview when mask exists and not in pen mode
        if (!polygonPenEnabled && existingShape != null && compositionRect != null && previewVisibleState.value) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val pts =
                    PolygonMaskMath.toViewportPoints(
                        existingShape,
                        compositionRect!!.left,
                        compositionRect.top,
                        compositionRect.width,
                        compositionRect.height,
                    )
                if (pts.size >= 2) {
                    val path =
                        androidx.compose.ui.graphics
                            .Path()
                    path.moveTo(pts.first().x, pts.first().y)
                    for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
                    if (existingShape.closed) path.close()
                    drawPath(
                        path,
                        KinetixCyan,
                        style =
                            androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 1.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)),
                            ),
                    )
                }
            }
        }
        PolygonPenOverlay(
            modifier = Modifier.matchParentSize(),
            enabled = polygonPenEnabled && !previewFullscreen && previewVisibleState.value && !viewerSplitEnabled,
            initialVertices =
                if (existingShape != null && compositionRect != null) {
                    PolygonMaskMath
                        .toViewportPoints(
                            existingShape,
                            compositionRect!!.left,
                            compositionRect.top,
                            compositionRect.width,
                            compositionRect.height,
                        ).map { vp ->
                            PenVertex(
                                position = Offset(vp.x, vp.y),
                                inHandle = Offset(vp.inX, vp.inY),
                                outHandle = Offset(vp.outX, vp.outY),
                            )
                        }
                } else {
                    emptyList()
                },
            initialClosed = existingShape?.closed ?: false,
            seedKey = if (penClipId.isNotEmpty()) "$penClipId:${existingShape?.polygonId ?: ""}" else "",
            compositionRect = compositionRect,
            onPointerPositionChanged = { active, posPx ->
                holder.loupeActiveState.value = active
                if (active) holder.loupeAnchorPxState.value = posPx
            },
            onContourChanged = { verts, closedFlag ->
                if (compositionRect != null && penClipId.isNotEmpty()) {
                    val polygonId = existingShape?.polygonId ?: "mask-$penClipId"
                    val vps =
                        verts.map { v ->
                            ViewportPoint2D(
                                v.position.x,
                                v.position.y,
                                v.inHandle.x,
                                v.inHandle.y,
                                v.outHandle.x,
                                v.outHandle.y,
                            )
                        }
                    val shape =
                        PolygonMaskMath.toNormalizedPolygon(
                            polygonId,
                            vps,
                            compositionRect!!.left,
                            compositionRect.top,
                            compositionRect.width,
                            compositionRect.height,
                            closed = closedFlag,
                            feather =
                                existingShape?.feather ?: 0f,
                        )
                    holder.renderViewState.value?.setPolygons(mapOf(polygonId to shape))
                }
            },
            onContourCommit = { verts, closedFlag ->
                if (compositionRect != null && penClipId.isNotEmpty()) {
                    val polygonId = existingShape?.polygonId ?: "mask-$penClipId"
                    val vps =
                        verts.map { v ->
                            ViewportPoint2D(
                                v.position.x,
                                v.position.y,
                                v.inHandle.x,
                                v.inHandle.y,
                                v.outHandle.x,
                                v.outHandle.y,
                            )
                        }
                    val shape =
                        PolygonMaskMath.toNormalizedPolygon(
                            polygonId,
                            vps,
                            compositionRect!!.left,
                            compositionRect.top,
                            compositionRect.width,
                            compositionRect.height,
                            closed = closedFlag,
                            feather =
                                existingShape?.feather ?: 0f,
                        )
                    val committedOk = holder.timeline.commitPolygonContour(penClipId, shape)
                    if (committedOk) {
                        holder.renderViewState.value?.setPolygons(emptyMap())
                        val updatedClip =
                            holder.timeline.demoState
                                .activeComposition()
                                .clips[penClipId]
                        if (updatedClip != null && penClipId == holder.selectedClipIdState.value) {
                            syncNodeGraphFromClip(holder.nodeGraph, updatedClip.nodeGraph)
                        }
                    }
                }
                holder.viewportOverlayModeState.value = ViewportOverlayMode.NONE
                holder.renderViewState.value?.setPolygons(emptyMap())
            },
        )
        OffsetLoupeOverlay(
            anchorXPx = loupeAnchorPx.x,
            anchorYPx = loupeAnchorPx.y,
            containerWidthPx = loupeContainerSize.width,
            containerHeightPx = loupeContainerSize.height,
            modifier = Modifier.zIndex(2f),
            visible = polygonPenEnabled && loupeActive && !viewerSplitEnabled && previewVisibleState.value,
            active = polygonPenEnabled && loupeActive && !viewerSplitEnabled,
            onLoupeStateChanged = { loupeState ->
                holder.renderViewState.value?.setLoupeSpec(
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
                    holder.splitFractionState.floatValue = fraction
                    // imperative forward; KinetixRecomp==0
                    holder.renderViewState.value?.setViewerSplit(activeCompareNodeId, fraction)
                },
            )
        }
        if (viewportOverlayMode == ViewportOverlayMode.NONE &&
            !previewFullscreen &&
            previewVisibleState.value &&
            !imeVisible &&
            !landscapeDrawerBlocking &&
            activeSourcePath != null &&
            mediaError == null &&
            compositionRect != null
        ) {
            val gizmoClipId = holder.selectedClipIdState.value ?: currentActiveClipIdProvider() ?: ""
            val gizmoClip =
                holder.timeline.demoState
                    .activeComposition()
                    .clips[gizmoClipId]
            if (gizmoClip != null) {
                ViewportTransformGizmoOverlay(
                    compRect = compositionRect!!,
                    viewportBounds = Rect(0f, 0f, loupeContainerSize.width, loupeContainerSize.height),
                    clipTransform = gizmoClip.transform,
                    clipId = gizmoClipId,
                    transientMutationManager = transientMutationManager,
                    playheadUsProvider = {
                        val c =
                            holder.timeline.demoState
                                .activeComposition()
                                .clips[gizmoClipId]
                        if (c != null) {
                            // playhead read only inside pointer/draw scopes via provider invocation there;
                            // provider itself is invoked from those scopes, not composition.
                            (holder.playheadUsState.longValue - c.timelineInUs).coerceIn(0L, c.durationUs)
                        } else {
                            0L
                        }
                    },
                    allowAnchorDrag = holder.activeTrackpadModeState.value == OmniTrackpadMode.PIVOT,
                    onCommit = { updatedTransform, clipLocalUs ->
                        // Commit via updateClipTransform with a constructed override map is complex;
                        // gizmo already committed transient manager internally via onCommit(updatedTransform).
                        // Persist updatedTransform directly in 1 Undo step:
                        val before = holder.timeline.demoState
                        val compBefore = before.activeComposition()
                        val clipBefore = compBefore.clips[gizmoClipId]
                        if (clipBefore != null) {
                            val updatedComp =
                                compBefore.copy(
                                    clips =
                                        compBefore.clips.putting(
                                            gizmoClipId,
                                            clipBefore.copy(transform = updatedTransform),
                                        ),
                                )
                            val updatedState =
                                before.copy(
                                    compositions = before.compositions.putting(compBefore.compositionId, updatedComp),
                                )
                            holder.timeline.applyEdit(updatedState)
                            holder.timeline.onPersist(updatedState, "clip transform saved")
                            runCatching { Log.i("KinetixWorkflow", "event=transform_commit clipId=$gizmoClipId") }
                        }
                        holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
                    },
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        if (!previewFullscreen && previewVisibleState.value) {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .border(1.dp, ObsidianHairline),
            )
        }
        // COMPACT_LANDSCAPE FX drawer trigger (single unoccluded, inside container above shell)
        if (layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE && !previewFullscreen && previewVisibleState.value &&
            !landscapeDrawerBlocking
        ) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .background(ObsidianPanel.copy(alpha = 0.9f), RoundedCornerShape(999.dp))
                        .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) { holder.showLandscapeFxDrawerState.value = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "FX",
                    color = InkPrimary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        // Landscape/Foldable/Tablet/Desktop quick tools
        if (layoutMode != StudioLayoutMode.COMPACT_PORTRAIT && !previewFullscreen && previewVisibleState.value &&
            !landscapeDrawerBlocking &&
            !polygonPenEnabled
        ) {
            ViewportQuickToolsBar(
                holder = holder,
                layoutMode = layoutMode,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
            )
        }
    }

    LaunchedEffect(activeCompForRect.polygons, polygonPenEnabled) {
        if (!polygonPenEnabled) {
            holder.renderViewState.value?.setPolygons(emptyMap())
        }
    }

    // Layer 2: fullscreen exit overlay
    if (previewFullscreen) {
        FullscreenExitOverlay(onExit = { holder.previewFullscreenState.value = false })
    }
}

/** Amber alias kept local so the theme stays the single source of truth. */
private val KinetixAmberAlias = com.kinetix3d.ui.theme.KinetixAmber

/**
 * FIX-005 calibrated obsidian technical grid for the empty/error viewport.
 * Pure-Compose Canvas: zero pointer input / clickable (touches pass through to
 * the layer below), never reads playhead state, zero-size guarded.
 */
@Composable
private fun CalibratedViewportGrid(modifier: Modifier = Modifier) {
    val baseColor = Color(0xFF0B0D12)
    val gridColor = Color(0xFF1A202C)
    val frameColor = Color(0xFF263042)
    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        drawRect(baseColor)
        val stepPx = 24.dp.toPx()
        if (stepPx > 0f) {
            var x = stepPx
            while (x < size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                x += stepPx
            }
            var y = stepPx
            while (y < size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += stepPx
            }
        }
        val centerX = size.width / 2f
        val centerY = size.height / 2f
        val reticlePx = 24.dp.toPx()
        drawLine(
            frameColor,
            Offset(centerX - reticlePx, centerY),
            Offset(centerX + reticlePx, centerY),
            strokeWidth = 1f,
        )
        drawLine(
            frameColor,
            Offset(centerX, centerY - reticlePx),
            Offset(centerX, centerY + reticlePx),
            strokeWidth = 1f,
        )
        drawCircle(
            frameColor,
            radius = 6.dp.toPx(),
            center = Offset(centerX, centerY),
            style =
                androidx.compose.ui.graphics.drawscope
                    .Stroke(width = 1f),
        )
        val insetPx = 16.dp.toPx()
        val armPx = 24.dp.toPx()
        // Corner framing brackets.
        drawLine(frameColor, Offset(insetPx, insetPx), Offset(insetPx + armPx, insetPx), strokeWidth = 1f)
        drawLine(frameColor, Offset(insetPx, insetPx), Offset(insetPx, insetPx + armPx), strokeWidth = 1f)
        drawLine(
            frameColor,
            Offset(size.width - insetPx - armPx, insetPx),
            Offset(size.width - insetPx, insetPx),
            strokeWidth = 1f,
        )
        drawLine(
            frameColor,
            Offset(size.width - insetPx, insetPx),
            Offset(size.width - insetPx, insetPx + armPx),
            strokeWidth = 1f,
        )
        drawLine(
            frameColor,
            Offset(insetPx, size.height - insetPx - armPx),
            Offset(insetPx, size.height - insetPx),
            strokeWidth = 1f,
        )
        drawLine(
            frameColor,
            Offset(insetPx, size.height - insetPx),
            Offset(insetPx + armPx, size.height - insetPx),
            strokeWidth = 1f,
        )
        drawLine(
            frameColor,
            Offset(size.width - insetPx, size.height - insetPx - armPx),
            Offset(
                size.width - insetPx,
                size.height - insetPx,
            ),
            strokeWidth = 1f,
        )
        drawLine(
            frameColor,
            Offset(size.width - insetPx - armPx, size.height - insetPx),
            Offset(
                size.width - insetPx,
                size.height - insetPx,
            ),
            strokeWidth = 1f,
        )
    }
}

/** Cyan `#22D3EE` magnetic axis guide rendered inside Layer-1's `(w, h)` preview Box. */
@Composable
private fun MagneticAxisGuide(
    axisLock: AxisLock,
    modifier: Modifier = Modifier,
    compositionRect: Rect? = null,
) {
    if (axisLock == AxisLock.NONE) return
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val left = compositionRect?.left ?: 0f
        val top = compositionRect?.top ?: 0f
        val right = compositionRect?.right ?: w
        val bottom = compositionRect?.bottom ?: h
        val guide = KinetixCyan.copy(alpha = 0.85f)
        when (axisLock) {
            AxisLock.LOCKED_X -> {
                drawLine(
                    guide,
                    Offset(left, (top + bottom) / 2f),
                    Offset(right, (top + bottom) / 2f),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            AxisLock.LOCKED_Y -> {
                drawLine(
                    guide,
                    Offset((left + right) / 2f, top),
                    Offset((left + right) / 2f, bottom),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            AxisLock.NONE -> {}
        }
    }
}

/** Studio top bar (logo/project pill/undo/redo/settings/workspace/search/presets/export). */
@Composable
internal fun StudioTopBar(
    modifier: Modifier,
    holder: StudioStateHolder,
    layoutMode: StudioLayoutMode,
    minTouchTarget: Dp,
    thermalStatusFlow: StateFlow<ThermalStatus>? = null,
) {
    val timeline = holder.timeline
    val isCompactPortrait = layoutMode == StudioLayoutMode.COMPACT_PORTRAIT
    val isCompactLandscape = layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE
    // Bounded, non-scrolling row tiered by the actual available width. The old
    // horizontalScroll + weight(1f) leading row collapsed the project pill to a
    // sliver on foldable (weighted child measured in infinite width) and pushed
    // redo/settings/audio off-screen at 320.dp. Secondary actions move to the
    // overflow menu instead; the pill keeps a 120.dp floor (text ellipsizes).
    BoxWithConstraints(modifier = modifier) {
        val availableWidth = maxWidth
        val topBarMaxHeight = maxHeight
        val fallbackThermalFlow = remember { MutableStateFlow(ThermalStatus.NONE) }
        val effectiveThermalFlow = thermalStatusFlow ?: fallbackThermalFlow
        val liveThermalStatus by effectiveThermalFlow.collectAsState()
        val thermalOverrideLevel = holder.thermalOverrideForDebugState.value
        val thermalLevel =
            thermalOverrideLevel?.let { ThermalThrottlePolicy.fromStatusName(it) }
                ?: ThermalThrottlePolicy.fromStatusName(liveThermalStatus.name)
        val thermalPreviewProfile = ThermalThrottlePolicy.previewProfileFor(thermalLevel)
        val showThermalBadge = thermalPreviewProfile.showAmberBadge
        val compactThermalBadge =
            availableWidth < 960.dp ||
                isCompactPortrait ||
                isCompactLandscape ||
                layoutMode == StudioLayoutMode.MEDIUM_FOLDABLE
        val thermalBadgeWidth =
            if (!showThermalBadge) {
                0.dp
            } else if (compactThermalBadge) {
                48.dp
            } else {
                108.dp
            }
        val fullTier = availableWidth >= 840.dp
        // Wordmark yields only on portrait phones (< 600.dp); segmented at >= 660.dp
        // so wordmark + pill(120.dp) + actions always fit (673.dp foldable included).
        // The amber thermal badge yields the wordmark below 860.dp when active.
        val showWordmark = availableWidth >= 600.dp && !(showThermalBadge && availableWidth < 860.dp)
        val showSegmentedBar = availableWidth >= 660.dp
        val showSettings = fullTier
        val showInspector = isCompactPortrait && availableWidth >= 480.dp
        val showSearch = fullTier
        val showPresets = fullTier
        // Audio Mixer stays omitted on COMPACT_LANDSCAPE (32.dp bar; FX drawer Audio tab there).
        val showAudioMixer = fullTier && !isCompactLandscape
        val showOverflow =
            !showSegmentedBar ||
                !showSettings ||
                !showSearch ||
                !showPresets ||
                (isCompactPortrait && !showInspector) ||
                (!isCompactLandscape && !showAudioMixer)
        val ultraCompact = availableWidth < 360.dp
        // 32.dp here still renders a 36.dp button (20.dp icon + 8.dp padding); never below the 24.dp floor.
        val iconTouchTarget = if (ultraCompact) 32.dp else minTouchTarget.coerceAtLeast(32.dp)
        val rowSpacing =
            when {
                ultraCompact -> 2.dp
                fullTier -> 6.dp
                else -> 4.dp
            }
        val horizontalPadding =
            when {
                ultraCompact -> 6.dp
                fullTier -> 10.dp
                else -> 8.dp
            }
        val exportHorizontalPadding = if (availableWidth < 600.dp) 10.dp else 14.dp
        val visibleIconCount =
            listOf(showSettings, showInspector, showOverflow, showSearch, showPresets, showAudioMixer)
                .count { it } + 2 // undo + redo are always visible
        val childCount =
            visibleIconCount +
                (if (showSegmentedBar) 1 else 0) +
                (if (showThermalBadge) 1 else 0) +
                1 + // Export
                1 + // project pill
                1 + // spacer
                (if (showWordmark) 1 else 0)
        val iconActualWidth = maxOf(iconTouchTarget, 36.dp)
        // Reserve room for every always-visible action (76.dp is a generous Export
        // allowance) so the pill cap never pushes a sibling off the right edge.
        val reservedWidth =
            horizontalPadding * 2 +
                rowSpacing * (childCount - 1) +
                iconActualWidth * visibleIconCount +
                76.dp +
                (if (showSegmentedBar) 200.dp else 0.dp) +
                (if (showWordmark) 112.dp else 0.dp) +
                thermalBadgeWidth
        val pillMinWidth =
            if (showThermalBadge) {
                (availableWidth - reservedWidth).coerceIn(48.dp, 120.dp)
            } else {
                120.dp
            }
        val projectPillMaxWidth = (availableWidth - reservedWidth).coerceIn(pillMinWidth, 260.dp)
        var overflowOpen by remember { mutableStateOf(false) }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            if (showWordmark) {
                Text(
                    text = "Kinetix3D",
                    color = KinetixCyan,
                    fontSize = 18.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Box(
                modifier =
                    Modifier
                        .widthIn(min = pillMinWidth, max = projectPillMaxWidth)
                        .background(ObsidianCard, RoundedCornerShape(999.dp))
                        .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                        .clickable { holder.showProjectsState.value = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "${timeline.demoState.activeComposition().name} ▾",
                    color = InkPrimary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if (showThermalBadge) {
                Box(
                    modifier =
                        Modifier
                            .defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = minTouchTarget.coerceAtMost(topBarMaxHeight),
                            ).widthIn(max = thermalBadgeWidth)
                            .background(Color(0x33F59E0B), RoundedCornerShape(999.dp))
                            .border(1.dp, KinetixAmber, RoundedCornerShape(999.dp))
                            .clickable {
                                holder.postStatusBanner(
                                    "Thermal throttling active: ${thermalPreviewProfile.badgeLabel ?: "Thermal"}",
                                )
                            }.semantics(mergeDescendants = true) {
                                contentDescription =
                                    "Thermal throttling active: ${thermalPreviewProfile.badgeLabel ?: "Thermal"}"
                            }.testTag("studio_top_bar_thermal_badge")
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (compactThermalBadge) {
                        Icon(
                            imageVector = StudioIcons.Warning,
                            contentDescription = null,
                            tint = KinetixAmber,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Text(
                            text = thermalPreviewProfile.badgeLabel ?: "Thermal",
                            color = KinetixAmber,
                            fontSize = 10.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style =
                                MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            ObsidianIconButton(
                icon = StudioIcons.Undo,
                contentDescription = "Undo",
                onClick = { timeline.undo() },
                minTouchTarget = iconTouchTarget,
                enabled = timeline.canUndo,
                tint = InkSecondary,
            )
            ObsidianIconButton(
                icon = StudioIcons.Redo,
                contentDescription = "Redo",
                onClick = { timeline.redo() },
                minTouchTarget = iconTouchTarget,
                enabled = timeline.canRedo,
                tint = InkSecondary,
            )
            if (showSettings) {
                ObsidianIconButton(
                    icon = StudioIcons.Settings,
                    contentDescription = "Settings",
                    onClick = { holder.showSettingsState.value = true },
                    minTouchTarget = iconTouchTarget,
                    tint = InkSecondary,
                )
            }
            if (showInspector) {
                ObsidianIconButton(
                    icon = StudioIcons.Sliders,
                    contentDescription = "Inspector",
                    onClick = { holder.showPortraitSheetState.value = true },
                    minTouchTarget = iconTouchTarget,
                    tint = InkSecondary,
                )
            }
            // Phase 5D: TIMELINE <-> NODE_STUDIO workspace toggle (clock stays hoisted).
            // Bounded width keeps its natural ~188.dp size finite inside this row.
            if (showSegmentedBar) {
                ObsidianSegmentedBar(
                    modifier = Modifier.widthIn(max = 200.dp),
                    items = listOf("Timeline", "Node Studio"),
                    selectedIndex =
                        if (holder.workspaceModeState.value == StudioWorkspaceMode.NODE_STUDIO) {
                            1
                        } else {
                            0
                        },
                    onSelect = { idx ->
                        holder.workspaceModeState.value =
                            if (idx == 1) StudioWorkspaceMode.NODE_STUDIO else StudioWorkspaceMode.TIMELINE
                    },
                    minTouchTarget = iconTouchTarget,
                )
            }
            if (showSearch) {
                ObsidianIconButton(
                    icon = StudioIcons.Search,
                    contentDescription = "Operator search",
                    onClick = { holder.showOperatorSearchState.value = true },
                    minTouchTarget = iconTouchTarget,
                    tint = InkSecondary,
                )
            }
            if (showPresets) {
                ObsidianIconButton(
                    icon = StudioIcons.Sliders,
                    contentDescription = "Presets",
                    onClick = { holder.nodeGraph.showPresetManagerState.value = true },
                    minTouchTarget = iconTouchTarget,
                    tint = InkSecondary,
                )
            }
            if (showAudioMixer) {
                ObsidianIconButton(
                    icon = StudioIcons.DetachAudio,
                    contentDescription = "Audio Mixer",
                    onClick = { holder.showEqState.value = true },
                    minTouchTarget = iconTouchTarget.coerceAtLeast(44.dp),
                    tint = InkSecondary,
                )
            }
            if (showOverflow) {
                Box {
                    ObsidianIconButton(
                        icon = StudioIcons.MoreVert,
                        contentDescription = "More actions",
                        onClick = { overflowOpen = true },
                        minTouchTarget = iconTouchTarget,
                        tint = InkSecondary,
                    )
                    DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                        if (!showSettings) {
                            DropdownMenuItem(
                                text = { Text("Settings", maxLines = 1) },
                                onClick = {
                                    overflowOpen = false
                                    holder.showSettingsState.value = true
                                },
                            )
                        }
                        if (isCompactPortrait && !showInspector) {
                            DropdownMenuItem(
                                text = { Text("Inspector", maxLines = 1) },
                                onClick = {
                                    overflowOpen = false
                                    holder.showPortraitSheetState.value = true
                                },
                            )
                        }
                        if (!showSegmentedBar) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (holder.workspaceModeState.value == StudioWorkspaceMode.TIMELINE) {
                                            "✓ Timeline"
                                        } else {
                                            "Timeline"
                                        },
                                        maxLines = 1,
                                    )
                                },
                                onClick = {
                                    overflowOpen = false
                                    holder.workspaceModeState.value = StudioWorkspaceMode.TIMELINE
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (holder.workspaceModeState.value == StudioWorkspaceMode.NODE_STUDIO) {
                                            "✓ Node Studio"
                                        } else {
                                            "Node Studio"
                                        },
                                        maxLines = 1,
                                    )
                                },
                                onClick = {
                                    overflowOpen = false
                                    holder.workspaceModeState.value = StudioWorkspaceMode.NODE_STUDIO
                                },
                            )
                        }
                        if (!showSearch) {
                            DropdownMenuItem(
                                text = { Text("Operator search", maxLines = 1) },
                                onClick = {
                                    overflowOpen = false
                                    holder.showOperatorSearchState.value = true
                                },
                            )
                        }
                        if (!showPresets) {
                            DropdownMenuItem(
                                text = { Text("Presets", maxLines = 1) },
                                onClick = {
                                    overflowOpen = false
                                    holder.nodeGraph.showPresetManagerState.value = true
                                },
                            )
                        }
                        if (!isCompactLandscape && !showAudioMixer) {
                            DropdownMenuItem(
                                text = { Text("Audio Mixer", maxLines = 1) },
                                onClick = {
                                    overflowOpen = false
                                    holder.showEqState.value = true
                                },
                            )
                        }
                    }
                }
            }
            Box(
                modifier =
                    Modifier
                        .defaultMinSize(minHeight = iconTouchTarget)
                        .background(KinetixCyan, RoundedCornerShape(999.dp))
                        .clickable {
                            // Unified Export: opens ExportStudioSheet on all 5 form factors.
                            holder.export.showExportSheetState.value = true
                        }.padding(horizontal = exportHorizontalPadding, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Export",
                    color = KinetixOnCyan,
                    fontSize = 12.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun TelemetryStatusPillLeaf(
    holder: StudioStateHolder,
    displayName: String,
    isProxy: Boolean,
) {
    val stats = holder.renderStatsState.value
    val fps = stats.fps.toInt().coerceAtLeast(0)
    val quality = if (isProxy) "PROXY" else "LIVE"
    val label = "${displayName.take(22)} · $fps fps · $quality"
    val statusColor =
        if (fps >= 50) {
            KinetixCyan
        } else if (fps > 0) {
            com.kinetix3d.ui.theme.KinetixAmber
        } else {
            InkSecondary
        }
    Box(
        modifier =
            Modifier
                .heightIn(min = 44.dp)
                .widthIn(max = 120.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) {
                    holder.sidePanelTabState.intValue = 3
                    holder.showPortraitSheetState.value = true
                },
        contentAlignment = Alignment.Center,
    ) {
        ObsidianPillBadge(text = label, statusColor = statusColor, onClick = null)
    }
}

@Composable
internal fun ViewportToolPill(
    text: String,
    selected: Boolean,
    minHeight: Dp,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = minHeight)
                .clip(RoundedCornerShape(999.dp))
                .background(ObsidianElevated, RoundedCornerShape(999.dp))
                .border(1.dp, if (selected) KinetixCyan else ObsidianHairline, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) { onClick() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) KinetixCyan else InkPrimary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
        )
    }
}

internal fun toggleABMode(holder: StudioStateHolder) {
    val enabling = holder.viewportOverlayModeState.value != ViewportOverlayMode.VIEWER_SPLIT
    if (enabling) {
        holder.viewportOverlayModeState.value = ViewportOverlayMode.VIEWER_SPLIT
        if (holder.compareNodeIdState.value ==
            null
        ) {
            holder.compareNodeIdState.value = com.kinetix3d.model.NodeSchemaIds.GROUP_INPUT
        }
    } else {
        holder.viewportOverlayModeState.value = ViewportOverlayMode.NONE
    }
    runCatching { Log.i("KinetixWorkflow", "event=viewport_toggle tool=ab_split enabled=$enabling") }
}

internal fun toggleOnion(holder: StudioStateHolder) {
    holder.onionSkinEnabledState.value = !holder.onionSkinEnabledState.value
    runCatching {
        Log.i("KinetixWorkflow", "event=viewport_toggle tool=onion_skin enabled=${holder.onionSkinEnabledState.value}")
    }
}

internal fun toggleMaskViewport(
    holder: StudioStateHolder,
    layoutMode: StudioLayoutMode,
) {
    if (layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE) {
        holder.sidePanelTabState.intValue = MASK_TAB
        holder.showLandscapeFxDrawerState.value = true
        runCatching { Log.i("KinetixWorkflow", "event=viewport_toggle tool=mask enabled=true") }
        return
    }
    val enabling = holder.viewportOverlayModeState.value != ViewportOverlayMode.POLYGON_PEN
    holder.viewportOverlayModeState.value = if (enabling) ViewportOverlayMode.POLYGON_PEN else ViewportOverlayMode.NONE
    if (enabling) {
        when (layoutMode) {
            StudioLayoutMode.COMPACT_PORTRAIT -> holder.lowerDeckTabState.intValue = LOWER_DECK_MASK
            else -> holder.sidePanelTabState.intValue = MASK_TAB
        }
    }
    runCatching { Log.i("KinetixWorkflow", "event=viewport_toggle tool=mask enabled=$enabling") }
}

internal fun toggleSafeZone(holder: StudioStateHolder) {
    holder.safeZonePresetState.value = SafeZoneMath.nextPreset(holder.safeZonePresetState.value)
    runCatching {
        Log.i(
            "KinetixWorkflow",
            "event=viewport_toggle tool=safe_zone enabled=${holder.safeZonePresetState.value != SafeZonePreset.OFF}",
        )
    }
}

@Composable
internal fun ViewportQuickToolsBar(
    holder: StudioStateHolder,
    layoutMode: StudioLayoutMode,
    modifier: Modifier = Modifier,
) {
    val minH = if (layoutMode == StudioLayoutMode.COMPACT_LANDSCAPE) 32.dp else 44.dp
    val viewportOverlayMode = holder.viewportOverlayModeState.value
    Row(
        modifier =
            modifier
                .horizontalScroll(
                    rememberScrollState(),
                ).background(
                    ObsidianPanel.copy(alpha = 0.92f),
                    RoundedCornerShape(999.dp),
                ).border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ViewportToolPill("A/B", viewportOverlayMode == ViewportOverlayMode.VIEWER_SPLIT, minH) { toggleABMode(holder) }
        ViewportToolPill("Onion", holder.onionSkinEnabledState.value, minH) { toggleOnion(holder) }
        ViewportToolPill("Mask", viewportOverlayMode == ViewportOverlayMode.POLYGON_PEN, minH) {
            toggleMaskViewport(holder, layoutMode)
        }
        ViewportToolPill(
            "Safe",
            holder.safeZonePresetState.value != SafeZonePreset.OFF,
            minH,
        ) { toggleSafeZone(holder) }
        ViewportToolPill(
            CanvasAspectPreset
                .fromDimensions(
                    holder.timeline.demoState.settings.width,
                    holder.timeline.demoState.settings.height,
                ).label,
            false,
            minH,
        ) {
            val s = holder.timeline.demoState.settings
            val next = CanvasAspectPreset.nextPreset(CanvasAspectPreset.fromDimensions(s.width, s.height))
            holder.timeline.applySettings(next.width, next.height, s.fps)
        }
        ViewportToolPill(
            "Full",
            holder.previewFullscreenState.value,
            minH,
        ) { holder.previewFullscreenState.value = true }
    }
}

/** Preview telemetry strip (renders in a leaf scope). */
@Composable
internal fun StudioTelemetryBar(
    modifier: Modifier,
    holder: StudioStateHolder,
    originalSourcePathProvider: () -> String?,
    activeSourcePathProvider: () -> String?,
    minTouchTarget: Dp,
) {
    val originalSourcePath = originalSourcePathProvider()
    val activeSourcePath = activeSourcePathProvider()
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val demoState = holder.timeline.demoState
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
        TelemetryStatusPillLeaf(holder = holder, displayName = cleanDisplayName, isProxy = isProxy)
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val currentPreset = CanvasAspectPreset.fromDimensions(demoState.settings.width, demoState.settings.height)
            // A/B
            ViewportToolPill("A/B", holder.viewportOverlayModeState.value == ViewportOverlayMode.VIEWER_SPLIT, 44.dp) {
                toggleABMode(holder)
            }
            ViewportToolPill("Onion", holder.onionSkinEnabledState.value, 44.dp) { toggleOnion(holder) }
            ViewportToolPill("Mask", holder.viewportOverlayModeState.value == ViewportOverlayMode.POLYGON_PEN, 44.dp) {
                toggleMaskViewport(holder, StudioLayoutMode.COMPACT_PORTRAIT)
            }
            ViewportToolPill(currentPreset.label, false, 44.dp) {
                val settings = holder.timeline.demoState.settings
                val next =
                    CanvasAspectPreset.nextPreset(
                        CanvasAspectPreset.fromDimensions(settings.width, settings.height),
                    )
                holder.timeline.applySettings(next.width, next.height, settings.fps)
            }
            ViewportToolPill(
                holder.safeZonePresetState.value.label,
                holder.safeZonePresetState.value != SafeZonePreset.OFF,
                44.dp,
            ) { toggleSafeZone(holder) }
            ObsidianIconButton(
                icon = StudioIcons.Fullscreen,
                contentDescription = "Fullscreen",
                onClick = { holder.previewFullscreenState.value = true },
                minTouchTarget = minTouchTarget,
            )
        }
    }
}

/** Locale-stable seconds formatting used by marker rows and export labels. */
internal fun formatSeconds(us: Long): String = String.format(Locale.US, "%.1fs", us / 1_000_000.0)

/** Snapshot pushed to the render view; keeps playhead reads out of the root. */
private data class PlaybackPushState(
    val playheadUs: Long,
    val overlayPtsUs: Long,
    val playing: Boolean,
)

/** Overlay-source snapshot pushed to the render view (TASK-007I-C §1.2). */
private data class OverlaySourcePushState(
    val compositeSelected: Boolean,
    val hasOverlayClip: Boolean,
    val overlaySourcePath: String?,
)

/**
 * Render-view wiring effects (GLSL diagnostics, project/playback push). Extracted
 * verbatim from KinetixStudioApp so the root stays a thin composition.
 */
@Composable
internal fun StudioRenderViewEffects(
    holder: StudioStateHolder,
    deviceProfile: DeviceCapabilityProfile?,
    effectiveNodeGraph: NodeGraph,
    previewScale: Float,
    activeCompareNodeId: String?,
    activeSourcePathProvider: () -> String?,
    overlayClipProvider: () -> TimelineClipUi?,
    overlaySourcePathProvider: () -> String?,
) {
    val renderView = holder.renderViewState.value
    val playheadUsState = holder.playheadUsState
    val splitFractionState = holder.splitFractionState
    val onionSkinEnabled = holder.onionSkinEnabledState.value
    // TASK-007I-C §1.2: providers are read ONLY inside snapshotFlow collectors
    // below (setSourcePath / setOverlaySourcePath / setPlaybackState), never
    // in this composable's body, so playhead-derived changes cannot
    // recompose the studio root.
    val currentActiveSourcePathProvider by rememberUpdatedState(activeSourcePathProvider)
    val currentOverlayClipProvider by rememberUpdatedState(overlayClipProvider)
    val currentOverlaySourcePathProvider by rememberUpdatedState(overlaySourcePathProvider)
    // TASK-009A §2.2: pasted/restored composite NodeGraphs must activate the V2
    // overlay push exactly like an explicit FX Rack composite selection does.
    val currentEffectiveNodeGraph by rememberUpdatedState(effectiveNodeGraph)

    LaunchedEffect(renderView) {
        val view = renderView ?: return@LaunchedEffect
        view.glslErrors.collect { errors ->
            holder.nodeGraph.glslCompileErrorState.value =
                errors.firstOrNull()?.let { GlslCompileErrorUi(it.line, it.message) }
        }
    }
    LaunchedEffect(renderView, deviceProfile) {
        val view = renderView ?: return@LaunchedEffect
        view.setDeviceProfile(deviceProfile ?: DeviceCapabilityProfile.tier2Default())
    }
    LaunchedEffect(renderView, holder.selectedClipIdState.value) {
        renderView?.setSelectedClipId(holder.selectedClipIdState.value)
    }
    // Phase 5D: Node Studio edits flow into the same render graph; workspace swaps never reset it.
    LaunchedEffect(renderView, holder.timeline.demoState, effectiveNodeGraph) {
        val view = renderView ?: return@LaunchedEffect
        view.setProjectState(holder.timeline.demoState, effectiveNodeGraph)
    }
    // Phase 5D A/B viewer split: imperative forward, KinetixRecomp stays 0.
    LaunchedEffect(renderView, holder.viewerSplitEnabled, activeCompareNodeId, effectiveNodeGraph) {
        val view = renderView ?: return@LaunchedEffect
        view.setViewerSplit(
            compareNodeId = if (holder.viewerSplitEnabled) activeCompareNodeId else null,
            splitFraction = splitFractionState.floatValue,
        )
    }
    LaunchedEffect(renderView) {
        val view = renderView ?: return@LaunchedEffect
        snapshotFlow { currentActiveSourcePathProvider() }.distinctUntilChanged().collect { path ->
            view.setSourcePath(path)
        }
    }
    LaunchedEffect(renderView, onionSkinEnabled) {
        renderView?.setOnionSkinConfig(OnionSkinConfig(enabled = onionSkinEnabled))
    }
    LaunchedEffect(renderView) {
        val view = renderView ?: return@LaunchedEffect
        snapshotFlow {
            OverlaySourcePushState(
                compositeSelected =
                    holder.nodeGraph.selectedEffectsState.value == listOf("composite") ||
                        currentEffectiveNodeGraph.nodes.values.any { it.schemaId == "kinetix.composite" },
                hasOverlayClip = currentOverlayClipProvider() != null,
                overlaySourcePath = currentOverlaySourcePathProvider(),
            )
        }.distinctUntilChanged().collect { push ->
            view.setOverlaySourcePath(
                if (push.compositeSelected && push.hasOverlayClip) {
                    push.overlaySourcePath
                } else {
                    null
                },
            )
        }
    }
    LaunchedEffect(renderView) {
        val view = renderView ?: return@LaunchedEffect
        snapshotFlow {
            val pts = playheadUsState.longValue
            val overlayPts =
                currentOverlayClipProvider()?.let { clip ->
                    clip.sourceInUs + (pts - clip.startUs)
                } ?: 0L
            PlaybackPushState(pts, overlayPts, holder.playback.isPlayingState.value)
        }.collect { state ->
            view.setPlaybackState(state.playheadUs, state.overlayPtsUs, state.playing)
        }
    }
}
