package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.TransientMutationManager
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.platform.api.AndroidHapticsAndInputApiManager
import com.kinetix3d.platform.api.HapticsAndInputApiManager
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianHairline

/** Remember a platform [HapticsAndInputApiManager] (falls back to a no-op off-device). */
@Composable
fun rememberHapticsAndInputApiManager(): HapticsAndInputApiManager {
    val context = LocalContext.current
    return remember {
        runCatching { AndroidHapticsAndInputApiManager(context.applicationContext) }
            .getOrElse { NoopHapticsAndInputApiManager }
    }
}

/** No-op haptics for previews / JVM. */
object NoopHapticsAndInputApiManager : HapticsAndInputApiManager {
    override fun tickVernierDetent(intensity: Float) {}

    override fun clickKeyframeSnap() {}
}

/** Gesture-local mutable state; plain holder (no recomposition per 120 Hz move). */
private class PadState {
    var anchorX = 0f
    var anchorY = 0f
    var downRawX = 0f
    var downRawY = 0f
    var rawAccumDxPx = 0f
    var rawAccumDyPx = 0f
    var accX = 0f
    var accY = 0f
    var lastCount = 0
    var axisLock = AxisLock.NONE
    var lockHapticFired = false
    var twoFinger = false
}

/**
 * Multi-touch planar pad.
 *
 * - 1-finger drag: `1.0f / canvasZoom.coerceAtLeast(0.1f)` sensitivity.
 * - Adding/releasing a 2nd finger engages/releases the **0.1x Vernier** gear
 *   seamlessly by re-anchoring pointer deltas on pointer-count transitions with
 *   **zero anchor jump**.
 * - ±8° **magnetic axis lock** once travel reaches 12.dp; breaks out to
 *   [AxisLock.NONE] past 28.dp perpendicular excursion; cyan `#22D3EE` axis
 *   guide while locked; `haptics.clickKeyframeSnap()` on engage.
 * - Emits **2-arg** [OverrideKey]s via [TransientMutationManager.setBatch]
 *   (`transform.pos.x`/`transform.pos.y` for clips, `paramKey` + `"$paramKey.y"`
 *   for Vec2 node params), invokes [onTransientOverridesChanged] imperatively,
 *   and commits **one** undo/WAL mutation on pointer up via
 *   [TransientMutationManager.commit].
 *
 * `x`, `y`, `onDelta`, `modifier` remain source-compatible with the skeleton;
 * everything new is optional.
 */
@Composable
fun OmniPlanarPad(
    x: Float,
    y: Float,
    onDelta: (dx: Float, dy: Float, twoFinger: Boolean) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
    targetId: String = "",
    xPropertyPath: String = OmniTrackpadMath.CLIP_TRANSFORM_POS_X,
    yPropertyPath: String = OmniTrackpadMath.CLIP_TRANSFORM_POS_Y,
    canvasZoom: Float = 1f,
    transientMutationManager: TransientMutationManager = remember { TransientMutationManager() },
    hapticsAndInput: HapticsAndInputApiManager? = null,
    onTransientOverridesChanged: (TransientOverrideMap) -> Unit = {},
    onAxisLockChanged: (AxisLock) -> Unit = {},
    onTwoFingerGearChanged: (Boolean) -> Unit = {},
    onCommit: (Map<OverrideKey, Float>) -> Unit = {},
    /**
     * When set, target a **Vec2 node param** instead of clip transforms:
     * emits `OverrideKey(targetId, paramKey)` (X) + `OverrideKey(targetId, "$paramKey.y")`
     * (Y), matching `DagRenderExecutor.paramY(...)`. 2-arg keys only.
     */
    vec2ParamKey: String? = null,
) {
    val haptics = hapticsAndInput ?: rememberHapticsAndInputApiManager()
    val s = remember { PadState() }

    // effective 2-arg property paths
    val effXPropertyPath = vec2ParamKey ?: xPropertyPath
    val effYPropertyPath = vec2ParamKey?.let { OmniTrackpadMath.vec2YPropertyPath(it) } ?: yPropertyPath

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(ObsidianCanvas, RoundedCornerShape(10.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                .pointerInput(targetId, effXPropertyPath, effYPropertyPath, canvasZoom, transientMutationManager) {
                    val engagePx = OmniTrackpadMath.AXIS_LOCK_ENGAGE_DP * density
                    val breakoutPx = OmniTrackpadMath.AXIS_LOCK_BREAKOUT_DP * density
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            val count = pressed.size
                            val cx = if (count > 0) pressed.map { it.position.x }.average().toFloat() else s.anchorX
                            val cy = if (count > 0) pressed.map { it.position.y }.average().toFloat() else s.anchorY

                            when (event.type) {
                                PointerEventType.Press -> {
                                    val firstPointerDown = s.lastCount == 0
                                    if (firstPointerDown) {
                                        s.accX = x
                                        s.accY = y
                                        s.downRawX = cx
                                        s.downRawY = cy
                                        s.rawAccumDxPx = 0f
                                        s.rawAccumDyPx = 0f
                                        s.lockHapticFired = false
                                        setAxisLock(s, AxisLock.NONE, onAxisLockChanged)
                                    }
                                    // pointer-count transition -> re-anchor with zero delta
                                    s.anchorX = cx
                                    s.anchorY = cy
                                    if (count != s.lastCount) {
                                        s.downRawX = cx
                                        s.downRawY = cy
                                        s.rawAccumDxPx = 0f
                                        s.rawAccumDyPx = 0f
                                    }
                                    s.lastCount = count
                                    setTwoFinger(s, count >= 2, onTwoFingerGearChanged)
                                }

                                PointerEventType.Move -> {
                                    val transition = count != s.lastCount
                                    if (transition) {
                                        // 1<->2 finger: re-anchor, emit nothing, flip gear (zero anchor jump)
                                        s.anchorX = cx
                                        s.anchorY = cy
                                        s.downRawX = cx
                                        s.downRawY = cy
                                        s.rawAccumDxPx = 0f
                                        s.rawAccumDyPx = 0f
                                        s.lastCount = count
                                        setTwoFinger(s, count >= 2, onTwoFingerGearChanged)
                                    } else if (count > 0) {
                                        val sensitivity = OmniTrackpadMath.sensitivity(canvasZoom, count >= 2)
                                        val rawDxPx = cx - s.anchorX
                                        val rawDyPx = cy - s.anchorY

                                        // accumulated raw displacement from pointer down for magnetic lock
                                        s.rawAccumDxPx = cx - s.downRawX
                                        s.rawAccumDyPx = cy - s.downRawY

                                        s.anchorX = cx
                                        s.anchorY = cy

                                        val outDx = rawDxPx * sensitivity
                                        val outDy = rawDyPx * sensitivity

                                        // magnetic axis lock
                                        val newLock =
                                            OmniTrackpadMath.magneticAxisLock(
                                                accumulatedDxPx = s.rawAccumDxPx,
                                                accumulatedDyPx = s.rawAccumDyPx,
                                                engageDistancePx = engagePx,
                                                breakOutDistancePx = breakoutPx,
                                                wasLocked = s.axisLock,
                                            )
                                        if (newLock != s.axisLock) {
                                            if (newLock != AxisLock.NONE && !s.lockHapticFired) {
                                                haptics.clickKeyframeSnap()
                                                s.lockHapticFired = true
                                            }
                                            if (newLock == AxisLock.NONE) s.lockHapticFired = false
                                            setAxisLock(s, newLock, onAxisLockChanged)
                                        }

                                        val effDx = if (s.axisLock == AxisLock.LOCKED_Y) 0f else outDx
                                        val effDy = if (s.axisLock == AxisLock.LOCKED_X) 0f else outDy

                                        s.accX += effDx
                                        s.accY += effDy

                                        onDelta(effDx, effDy, count >= 2)

                                        if (targetId.isNotEmpty()) {
                                            val overrides =
                                                mapOf(
                                                    OverrideKey(targetId, effXPropertyPath) to s.accX,
                                                    OverrideKey(targetId, effYPropertyPath) to s.accY,
                                                )
                                            transientMutationManager.setBatch(overrides)
                                            onTransientOverridesChanged(transientMutationManager.snapshot())
                                        }
                                    }
                                }

                                PointerEventType.Release -> {
                                    if (count == 0) {
                                        // pointer up: commit ONE undo/WAL mutation
                                        if (targetId.isNotEmpty()) {
                                            val committed = transientMutationManager.commit()
                                            onCommit(committed)
                                            onTransientOverridesChanged(transientMutationManager.snapshot())
                                        }
                                        s.lastCount = 0
                                        setTwoFinger(s, false, onTwoFingerGearChanged)
                                        setAxisLock(s, AxisLock.NONE, onAxisLockChanged)
                                        s.lockHapticFired = false
                                    } else {
                                        // a finger lifted but others remain: re-anchor, zero jump
                                        s.anchorX = cx
                                        s.anchorY = cy
                                        s.downRawX = cx
                                        s.downRawY = cy
                                        s.rawAccumDxPx = 0f
                                        s.rawAccumDyPx = 0f
                                        s.lastCount = count
                                        setTwoFinger(s, count >= 2, onTwoFingerGearChanged)
                                    }
                                }

                                else -> {}
                            }
                        }
                    }
                },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val grid = KinetixCyan.copy(alpha = 0.12f)
            drawLine(grid, Offset(0f, cy), Offset(w, cy), strokeWidth = 1f)
            drawLine(grid, Offset(cx, 0f), Offset(cx, h), strokeWidth = 1f)

            val guide = KinetixCyan.copy(alpha = 0.85f)
            when (s.axisLock) {
                AxisLock.LOCKED_X -> {
                    drawLine(guide, Offset(0f, cy), Offset(w, cy), strokeWidth = 2.dp.toPx())
                }

                AxisLock.LOCKED_Y -> {
                    drawLine(guide, Offset(cx, 0f), Offset(cx, h), strokeWidth = 2.dp.toPx())
                }

                AxisLock.NONE -> {}
            }

            drawCircle(ObsidianCard, radius = 10.dp.toPx(), center = Offset(cx, cy))
            drawCircle(KinetixCyan, radius = 10.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.5.dp.toPx()))
        }
    }
}

private fun setAxisLock(
    s: PadState,
    lock: AxisLock,
    onAxisLockChanged: (AxisLock) -> Unit,
) {
    if (s.axisLock != lock) {
        s.axisLock = lock
        onAxisLockChanged(lock)
    }
}

private fun setTwoFinger(
    s: PadState,
    twoFinger: Boolean,
    onTwoFingerGearChanged: (Boolean) -> Unit,
) {
    if (s.twoFinger != twoFinger) {
        s.twoFinger = twoFinger
        onTwoFingerGearChanged(twoFinger)
    }
}
