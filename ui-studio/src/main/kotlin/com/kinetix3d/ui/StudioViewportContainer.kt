/*
 * Kinetix3D Studio — :ui-studio
 * Layer-1 preview surface container: permanently mounted AndroidView with 0x0
 * parking (including phone IME), the mutually exclusive ViewportOverlayMode
 * overlays and the Layer-2 FullscreenExitOverlay. Also hosts the studio top bar
 * and preview telemetry strip so KinetixStudioApp stays a thin composition root.
 */

package com.kinetix3d.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kinetix3d.media.DecoderPool
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.model.displayName
import com.kinetix3d.render.KinetixRenderView
import com.kinetix3d.render.LoupeSpec
import com.kinetix3d.render.OnionSkinConfig
import com.kinetix3d.render.RenderStats
import com.kinetix3d.ui.state.StudioStateHolder
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianElevated
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianIconButton
import com.kinetix3d.ui.theme.ObsidianSegmentedBar
import com.kinetix3d.ui.theme.PreviewTelemetryPill
import com.kinetix3d.ui.theme.StudioIcons
import com.kinetix3d.ui.theme.sanitizeTelemetryDisplayName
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
) {
    // Leaf read (TASK-007I-C §1.2): the root passes a provider so playhead-
    // derived path changes never recompose KinetixStudioApp.
    val activeSourcePath = activeSourcePathProvider()
    val previewVisibleState = holder.previewVisibleState
    val previewBoundsState = holder.previewBoundsState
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
                    holder.loupeContainerSizeState.value =
                        androidx.compose.ui.geometry
                            .Size(size.width.toFloat(), size.height.toFloat())
                }.pointerInput(Unit) {
                    // non-consuming observer: drive offset-loupe anchor without stealing touch.
                    // TASK-008A §2: loupeActive is gated strictly to POLYGON_PEN —
                    // default/split/stage3d preview taps clear it (never raise LoupeSpec).
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            when (event.type) {
                                PointerEventType.Press, PointerEventType.Move -> {
                                    holder.loupeAnchorPxState.value = change.position
                                    holder.loupeActiveState.value =
                                        shouldActivateLoupe(currentViewportOverlayMode, change.pressed) &&
                                        currentPolygonPenEnabled
                                }

                                PointerEventType.Release -> {
                                    holder.loupeActiveState.value = false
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
        if (mediaError != null) {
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
        } else if (activeSourcePath == null && previewVisibleState.value) {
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
        // Layer-1 matchParentSize overlays above AndroidView (Layer 2 reserved for FullscreenExitOverlay)
        if (previewVisibleState.value) {
            MagneticAxisGuide(
                axisLock = previewAxisLock,
                modifier = Modifier.matchParentSize(),
            )
        }
        // Phase 7A: 9:16 creator safe-zone overlay (non-interactive; excluded from export).
        if (previewVisibleState.value) {
            SafeZoneOverlay(
                preset = holder.safeZonePresetState.value,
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
        // TASK-008A §2: no matchParentSize (it inflated the 110.dp loupe to a
        // stray oversized circle); the overlay's own .offset{}.size(diameterDp)
        // now measures cleanly at 110.dp x 110.dp and tracks the finger.
        OffsetLoupeOverlay(
            anchorXPx = loupeAnchorPx.x,
            anchorYPx = loupeAnchorPx.y,
            containerWidthPx = loupeContainerSize.width,
            containerHeightPx = loupeContainerSize.height,
            modifier = Modifier,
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
            activeSourcePath != null &&
            mediaError == null
        ) {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downPos = down.position
                                val downTimeMs = down.uptimeMillis
                                var lastEventTimeMs = downTimeMs
                                var transformed = false
                                var maxPointers = 1
                                var releasedCleanly = false
                                var transforming = false
                                val clipId = holder.selectedClipIdState.value ?: currentActiveClipIdProvider() ?: ""
                                val initialBlock =
                                    holder.timeline.demoState
                                        .activeComposition()
                                        .clips[clipId]
                                        ?.transform ?: TransformBlock()
                                var state = PreviewCanvasTransformMath.fromTransformBlock(initialBlock)
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        lastEventTimeMs =
                                            event.changes.maxOfOrNull { it.uptimeMillis } ?: lastEventTimeMs
                                        maxPointers = maxOf(maxPointers, event.changes.count { it.pressed })
                                        val firstPos = event.changes.firstOrNull()?.position
                                        if (maxPointers >= 2 ||
                                            (
                                                firstPos != null &&
                                                    (firstPos - downPos).getDistance() > viewConfiguration.touchSlop
                                            )
                                        ) {
                                            transforming = true
                                        }
                                        if (transforming && clipId.isNotEmpty()) {
                                            transformed = true
                                            val pan = event.calculatePan()
                                            val zoom = event.calculateZoom()
                                            val rot = event.calculateRotation()
                                            event.changes.forEach { it.consume() }
                                            val result =
                                                PreviewCanvasTransformMath.applyGestureDelta(
                                                    state,
                                                    pan.x,
                                                    pan.y,
                                                    zoom,
                                                    rot,
                                                    size.width.toFloat(),
                                                    size.height.toFloat(),
                                                )
                                            state = result.state
                                            if (holder.previewAxisLockState.value != result.axisLock) {
                                                holder.previewAxisLockState.value = result.axisLock
                                            }
                                            transientMutationManager.setBatch(
                                                PreviewCanvasTransformMath.toOverrideMap(clipId, state),
                                            )
                                            holder.renderViewState.value?.setTransientOverrides(
                                                transientMutationManager.snapshot(),
                                            )
                                        }
                                        if (event.changes.none { it.pressed }) break
                                    }
                                    releasedCleanly = true
                                } finally {
                                    holder.previewAxisLockState.value = AxisLock.NONE
                                    if (transformed && clipId.isNotEmpty()) {
                                        val committed = TransientOverrideMap.of(transientMutationManager.commit())
                                        holder.timeline.updateClipTransform(clipId, committed)
                                        holder.renderViewState.value?.setTransientOverrides(TransientOverrideMap.EMPTY)
                                    } else if (releasedCleanly && !transformed && maxPointers == 1 &&
                                        (lastEventTimeMs - downTimeMs) < 300L
                                    ) {
                                        holder.playback.isPlayingState.value = !holder.playback.isPlayingState.value
                                    }
                                }
                            }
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
                    Offset(0f, h / 2f),
                    Offset(w, h / 2f),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            AxisLock.LOCKED_Y -> {
                drawLine(
                    guide,
                    Offset(w / 2f, 0f),
                    Offset(w / 2f, h),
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
) {
    val timeline = holder.timeline
    val isCompactPortrait = layoutMode == StudioLayoutMode.COMPACT_PORTRAIT
    // Scrollable top bar on portrait + foldable so 673dp foldable never crushes the Project pill.
    val scrollableTopBar =
        layoutMode == StudioLayoutMode.COMPACT_PORTRAIT || layoutMode == StudioLayoutMode.MEDIUM_FOLDABLE
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .then(
                    if (scrollableTopBar) {
                        Modifier.horizontalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = if (isCompactPortrait) Modifier else Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Kinetix3D",
                color = KinetixCyan,
                fontSize = 18.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1,
            )
            Box(
                modifier =
                    Modifier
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
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        ObsidianIconButton(
            icon = StudioIcons.Undo,
            contentDescription = "Undo",
            onClick = { timeline.undo() },
            minTouchTarget = minTouchTarget,
            enabled = timeline.canUndo,
            tint = InkSecondary,
        )
        ObsidianIconButton(
            icon = StudioIcons.Redo,
            contentDescription = "Redo",
            onClick = { timeline.redo() },
            minTouchTarget = minTouchTarget,
            enabled = timeline.canRedo,
            tint = InkSecondary,
        )
        ObsidianIconButton(
            icon = StudioIcons.Settings,
            contentDescription = "Settings",
            onClick = { holder.showSettingsState.value = true },
            minTouchTarget = minTouchTarget,
            tint = InkSecondary,
        )
        if (layoutMode == StudioLayoutMode.COMPACT_PORTRAIT) {
            ObsidianIconButton(
                icon = StudioIcons.Sliders,
                contentDescription = "Inspector",
                onClick = { holder.showPortraitSheetState.value = true },
                minTouchTarget = minTouchTarget,
                tint = InkSecondary,
            )
        }
        // Phase 5D: TIMELINE <-> NODE_STUDIO workspace toggle (clock stays hoisted)
        // TASK-007I-D portrait crash guard: the segmented bar contains its own
        // horizontalScroll; inside a scrollable top bar it would otherwise be
        // measured with infinite width (IllegalStateException on device). A
        // bounded width keeps its natural ~188.dp size finite. Applies to every
        // scrollable top bar (compact portrait AND medium foldable 673dp).
        ObsidianSegmentedBar(
            modifier = if (scrollableTopBar) Modifier.widthIn(max = 200.dp) else Modifier,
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
            minTouchTarget = minTouchTarget,
        )
        ObsidianIconButton(
            icon = StudioIcons.Search,
            contentDescription = "Operator search",
            onClick = { holder.showOperatorSearchState.value = true },
            minTouchTarget = minTouchTarget,
            tint = InkSecondary,
        )
        ObsidianIconButton(
            icon = StudioIcons.Sliders,
            contentDescription = "Presets",
            onClick = { holder.nodeGraph.showPresetManagerState.value = true },
            minTouchTarget = minTouchTarget,
            tint = InkSecondary,
        )
        // Audio Mixer entry (omitted on COMPACT_LANDSCAPE: top bar clamped to 32.dp there;
        // landscape users open it via the FX drawer Audio tab / Tools EQ).
        if (layoutMode != StudioLayoutMode.COMPACT_LANDSCAPE) {
            ObsidianIconButton(
                icon = StudioIcons.DetachAudio,
                contentDescription = "Audio Mixer",
                onClick = { holder.showEqState.value = true },
                minTouchTarget = minTouchTarget.coerceAtLeast(44.dp),
                tint = InkSecondary,
            )
        }
        Box(
            modifier =
                Modifier
                    .defaultMinSize(minHeight = minTouchTarget)
                    .background(KinetixCyan, RoundedCornerShape(999.dp))
                    .clickable {
                        // Unified Export: opens ExportStudioSheet on all 5 form factors.
                        holder.export.showExportSheetState.value = true
                    }.padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Export",
                color = KinetixOnCyan,
                fontSize = 12.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
        }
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
    // Leaf reads (TASK-007I-C §1.2): providers keep the root recomposition-free.
    val originalSourcePath = originalSourcePathProvider()
    val activeSourcePath = activeSourcePathProvider()
    val renderStatsState = holder.renderStatsState
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Leaf read of renderStatsState to keep KinetixRecomp == 0 at root.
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
        PreviewTelemetryPill(
            statsProvider = { renderStatsState.value },
            displayName = cleanDisplayName,
            isProxy = isProxy,
            onClick = {
                holder.sidePanelTabState.intValue = 3
                holder.showPortraitSheetState.value = true
            },
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.weight(1f))
        val currentPreset = CanvasAspectPreset.fromDimensions(demoState.settings.width, demoState.settings.height)
        Box(
            modifier =
                Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(ObsidianElevated, RoundedCornerShape(999.dp))
                    .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                    .semantics { contentDescription = "Canvas aspect ratio ${currentPreset.label}" }
                    .clickable(role = Role.Button) {
                        val settings = holder.timeline.demoState.settings
                        val next =
                            CanvasAspectPreset.nextPreset(
                                CanvasAspectPreset.fromDimensions(settings.width, settings.height),
                            )
                        holder.timeline.applySettings(next.width, next.height, settings.fps)
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = currentPreset.label,
                color = InkPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        // Phase 7A: compact safe-zone preset toggle pill (>= 44.dp Obsidian).
        Box(
            modifier =
                Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(ObsidianElevated, RoundedCornerShape(999.dp))
                    .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) {
                        holder.safeZonePresetState.value =
                            SafeZoneMath.nextPreset(holder.safeZonePresetState.value)
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = holder.safeZonePresetState.value.label,
                color = InkPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        ObsidianIconButton(
            icon = StudioIcons.Fullscreen,
            contentDescription = "Fullscreen",
            onClick = { holder.previewFullscreenState.value = true },
            minTouchTarget = minTouchTarget,
        )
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
    // Phase 5D: Node Studio edits flow into the same render graph; workspace swaps never reset it.
    LaunchedEffect(renderView, holder.timeline.demoState, effectiveNodeGraph, previewScale) {
        val view = renderView ?: return@LaunchedEffect
        view.setProjectState(holder.timeline.demoState, effectiveNodeGraph)
        view.setPreviewScale(previewScale)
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
