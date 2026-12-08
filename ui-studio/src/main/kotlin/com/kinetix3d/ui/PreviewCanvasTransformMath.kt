/*
 * Kinetix3D Studio — :ui-studio
 * Pure-JVM direct-canvas transform gesture math (TASK-008B §2.1).
 * Zero android.* / Compose UI imports so this file is unit-testable on the JVM.
 */

package com.kinetix3d.ui

import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.render.ClipTransformMath
import kotlin.math.abs

data class CanvasTransformState(
    val posX: Float = 0f,
    val posY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationZDeg: Float = 0f,
)

data class CanvasTransformResult(
    val state: CanvasTransformState,
    val axisLock: AxisLock,
)

object PreviewCanvasTransformMath {
    const val CENTER_SNAP_THRESHOLD: Float = 0.025f
    const val PROP_POS_X: String = "transform.pos.x"
    const val PROP_POS_Y: String = "transform.pos.y"
    const val PROP_SCALE_X: String = "transform.scale.x"
    const val PROP_SCALE_Y: String = "transform.scale.y"
    const val PROP_ROTATION_Z: String = "transform.rotation.z"

    fun fromTransformBlock(block: TransformBlock): CanvasTransformState {
        val resolved = ClipTransformMath.resolveTransform(block)
        return CanvasTransformState(
            posX = resolved.posX,
            posY = resolved.posY,
            scaleX = resolved.scaleX,
            scaleY = resolved.scaleY,
            rotationZDeg = resolved.rotationZDeg,
        )
    }

    fun applyGestureDelta(
        current: CanvasTransformState,
        panDxPx: Float,
        panDyPx: Float,
        zoomFactor: Float,
        rotationDeltaDeg: Float,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        snapThreshold: Float = CENTER_SNAP_THRESHOLD,
    ): CanvasTransformResult {
        val safeCur =
            CanvasTransformState(
                posX = if (current.posX.isFinite()) current.posX else 0f,
                posY = if (current.posY.isFinite()) current.posY else 0f,
                scaleX =
                    if (current.scaleX.isFinite()) {
                        current.scaleX.coerceIn(
                            ClipTransformMath.MIN_SAFE_SCALE,
                            ClipTransformMath.MAX_SAFE_SCALE,
                        )
                    } else {
                        1f
                    },
                scaleY =
                    if (current.scaleY.isFinite()) {
                        current.scaleY.coerceIn(
                            ClipTransformMath.MIN_SAFE_SCALE,
                            ClipTransformMath.MAX_SAFE_SCALE,
                        )
                    } else {
                        1f
                    },
                rotationZDeg = if (current.rotationZDeg.isFinite()) current.rotationZDeg else 0f,
            )
        if (!viewportWidthPx.isFinite() || !viewportHeightPx.isFinite() || viewportWidthPx <= 0f ||
            viewportHeightPx <= 0f
        ) {
            return CanvasTransformResult(safeCur, AxisLock.NONE)
        }
        val dx = if (panDxPx.isFinite()) panDxPx / viewportWidthPx else 0f
        val dy = if (panDyPx.isFinite()) panDyPx / viewportHeightPx else 0f
        val rawPosX = safeCur.posX + dx
        val rawPosY = safeCur.posY + dy
        val safeThresh = if (snapThreshold.isFinite() && snapThreshold >= 0f) snapThreshold else 0f
        val snapX = abs(rawPosX) < safeThresh
        val snapY = abs(rawPosY) < safeThresh
        val posX = if (snapX) 0f else rawPosX
        val posY = if (snapY) 0f else rawPosY
        // Grounded in MagneticAxisGuide (StudioViewportContainer.kt:549-568):
        // LOCKED_Y draws vertical center line (x = w/2 => posX == 0);
        // LOCKED_X draws horizontal center line (y = h/2 => posY == 0).
        val axisLock =
            when {
                snapX -> AxisLock.LOCKED_Y
                snapY -> AxisLock.LOCKED_X
                else -> AxisLock.NONE
            }
        val safeZoom = if (zoomFactor.isFinite() && zoomFactor > 0f) zoomFactor else 1f
        val scaleX =
            (safeCur.scaleX * safeZoom).coerceIn(
                ClipTransformMath.MIN_SAFE_SCALE,
                ClipTransformMath.MAX_SAFE_SCALE,
            )
        val scaleY =
            (safeCur.scaleY * safeZoom).coerceIn(
                ClipTransformMath.MIN_SAFE_SCALE,
                ClipTransformMath.MAX_SAFE_SCALE,
            )
        val safeRot = if (rotationDeltaDeg.isFinite()) rotationDeltaDeg else 0f
        return CanvasTransformResult(
            state = CanvasTransformState(posX, posY, scaleX, scaleY, safeCur.rotationZDeg + safeRot),
            axisLock = axisLock,
        )
    }

    fun toOverrideMap(
        clipId: String,
        state: CanvasTransformState,
    ): Map<OverrideKey, Float> =
        mapOf(
            OverrideKey(clipId, PROP_POS_X) to state.posX,
            OverrideKey(clipId, PROP_POS_Y) to state.posY,
            OverrideKey(clipId, PROP_SCALE_X) to state.scaleX,
            OverrideKey(clipId, PROP_SCALE_Y) to state.scaleY,
            OverrideKey(clipId, PROP_ROTATION_Z) to state.rotationZDeg,
        )
}
