package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientMutationManager
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.platform.api.HapticsAndInputApiManager
import com.kinetix3d.render.ClipTransformMath
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixTimecodeStyle
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPillBadge
import com.kinetix3d.ui.theme.ObsidianSegmentedBar

/** Full 6-mode OmniTrackpad deck. */
enum class OmniTrackpadMode { MOVE, PIVOT, ROTATE, SCALE, CAMERA, PEN }

/** Right-side 3rd-axis mapping per mode. */
data class OmniThirdAxis(
    val label: String,
    val propertyPath: String,
)

/** Per-mode 3rd-axis mapping shown on the right of the mode strip. */
val OmniTrackpadThirdAxis: Map<OmniTrackpadMode, OmniThirdAxis> =
    mapOf(
        OmniTrackpadMode.MOVE to OmniThirdAxis("Z-Position", "transform.pos.z"),
        OmniTrackpadMode.PIVOT to OmniThirdAxis("Z-Anchor", "transform.anchor.z"),
        OmniTrackpadMode.ROTATE to OmniThirdAxis("Z-Roll°", "transform.rotation.z"),
        OmniTrackpadMode.SCALE to OmniThirdAxis("Z-Scale", "transform.scale.z"),
        OmniTrackpadMode.CAMERA to OmniThirdAxis("Camera FOV/Dolly", "camera.fov"),
        OmniTrackpadMode.PEN to OmniThirdAxis("Vertex Feather", "vertex.feather"),
    )

/** 3rd-axis mapping label for [mode]. */
fun thirdAxisLabel(mode: OmniTrackpadMode): String = OmniTrackpadThirdAxis.getValue(mode).label

/** Touch-target floors (StudioWindowLayout parity). */
object OmniTrackpadTouchTargets {
    /** Absolute floor. */
    val ABSOLUTE_FLOOR = 24.dp

    /** Primary target: COMPACT_PORTRAIT / MEDIUM_FOLDABLE / EXPANDED_DESKTOP. */
    val PRIMARY = 44.dp

    /** COMPACT_LANDSCAPE. */
    val COMPACT_LANDSCAPE = 32.dp

    /** VernierDrumRoller min touch target. */
    val DRUM_MIN = 48.dp

    /** PolygonPenOverlay action-pad min touch target. */
    val PEN_ACTION_PAD_MIN = 48.dp

    /** Draggable vertex / handle hit radius. */
    val VERTEX_HIT_RADIUS = 28.dp

    /** Graph Bezier handle hit radius. */
    val GRAPH_HANDLE_HIT_RADIUS = 28.dp
}

/**
 * Obsidian NLE OmniTrackpadDeck.
 *
 * - Full 6-mode [OmniTrackpadMode] [ObsidianSegmentedBar] strip, active cyan
 *   indicator, right 3rd-axis mapping per mode.
 * - Subtle [KinetixAmber] `"0.1x VERNIER"` [ObsidianPillBadge] while 2-finger
 *   fine precision gear is active.
 * - Exposes imperative [onTransientOverridesChanged] (so `4C` pushes
 *   `TransientMutationManager.snapshot()` to `renderView?.setTransientOverrides`
 *   with **zero 120 Hz Compose recomposition**), [onAxisLockChanged], and
 *   [onTextInputOrModalActiveChange] (forwarded from [PrecisionValuePill]).
 */
@Composable
fun OmniTrackpadDeck(
    modifier: Modifier = Modifier,
    onTransientOverridesChanged: (TransientOverrideMap) -> Unit = {},
    onAxisLockChanged: (AxisLock) -> Unit = {},
    onTextInputOrModalActiveChange: (Boolean) -> Unit = {},
    canvasZoom: Float = 1f,
    targetId: String = "",
    hapticsAndInput: HapticsAndInputApiManager? = null,
    transientMutationManager: TransientMutationManager = remember { TransientMutationManager() },
    initialTransform: TransformBlock = TransformBlock(),
    onCommitOverrides: (TransientOverrideMap) -> Unit = {},
) {
    var mode by remember { mutableStateOf(OmniTrackpadMode.MOVE) }
    var twoFinger by remember { mutableStateOf(false) }
    var axisLock by remember { mutableStateOf(AxisLock.NONE) }

    val seedX: Float
    val seedY: Float
    val seedThirdAxis: Float
    val deltaScale: Float
    val xPropertyPath: String
    val yPropertyPath: String
    when (mode) {
        OmniTrackpadMode.MOVE -> {
            seedX = initialTransform.position.x
            seedY = initialTransform.position.y
            seedThirdAxis = initialTransform.position.z
            deltaScale = 1f / 400f
            xPropertyPath = "transform.pos.x"
            yPropertyPath = "transform.pos.y"
        }

        OmniTrackpadMode.PIVOT -> {
            seedX = initialTransform.anchor.x
            seedY = initialTransform.anchor.y
            seedThirdAxis = initialTransform.anchor.z
            deltaScale = 1f / 400f
            xPropertyPath = "transform.anchor.x"
            yPropertyPath = "transform.anchor.y"
        }

        OmniTrackpadMode.ROTATE -> {
            seedX = 0f
            seedY = 0f
            seedThirdAxis = ClipTransformMath.extractRotationZDeg(initialTransform.rotation)
            deltaScale = 0.5f
            xPropertyPath = "transform.rotation.x"
            yPropertyPath = "transform.rotation.y"
        }

        OmniTrackpadMode.SCALE -> {
            seedX = initialTransform.scale.x
            seedY = initialTransform.scale.y
            seedThirdAxis = initialTransform.scale.z
            deltaScale = 1f / 400f
            xPropertyPath = "transform.scale.x"
            yPropertyPath = "transform.scale.y"
        }

        OmniTrackpadMode.CAMERA -> {
            seedX = 0f
            seedY = 0f
            seedThirdAxis = 0f
            deltaScale = 1f / 400f
            xPropertyPath = "camera.pan.x"
            yPropertyPath = "camera.pan.y"
        }

        OmniTrackpadMode.PEN -> {
            seedX = 0f
            seedY = 0f
            seedThirdAxis = 0f
            deltaScale = 1f / 400f
            xPropertyPath = "vertex.pos.x"
            yPropertyPath = "vertex.pos.y"
        }
    }

    // real 3rd-axis state (per-mode property), committed once on pointer up / pill commit;
    // keyed on (targetId, mode, initialTransform) so mode/clip switches and Undo re-seed cleanly
    var thirdAxisValue by remember(targetId, mode, initialTransform) { mutableFloatStateOf(seedThirdAxis) }

    val haptics = hapticsAndInput ?: rememberHapticsAndInputApiManager()
    val thirdAxis = OmniTrackpadThirdAxis.getValue(mode)

    fun emitThirdAxisUpdate(
        value: Float,
        commit: Boolean,
    ) {
        thirdAxisValue = value
        if (targetId.isNotEmpty()) {
            val key = OverrideKey(targetId, thirdAxis.propertyPath)
            transientMutationManager.set(key, value)
            if (commit) {
                val committedMap = transientMutationManager.commit()
                onCommitOverrides(TransientOverrideMap.of(committedMap))
                onTransientOverridesChanged(TransientOverrideMap.EMPTY)
            } else {
                // emit 2-arg OverrideKey update imperatively (zero recomposition)
                onTransientOverridesChanged(transientMutationManager.snapshot())
            }
        }
    }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(Color(0xFF1A202C), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF2E3A4E), RoundedCornerShape(12.dp))
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header row: title + 0.1x VERNIER badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "OMNI TRACKPAD",
                color = InkPrimary,
                fontWeight = FontWeight.SemiBold,
                style = KinetixTimecodeStyle.copy(fontFeatureSettings = "tnum"),
            )
            if (twoFinger) {
                ObsidianPillBadge(text = "0.1x VERNIER", statusColor = KinetixAmber)
            }
        }

        // Mode strip + right 3rd-axis mapping
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ObsidianSegmentedBar(
                items =
                    OmniTrackpadMode.entries.map { m ->
                        when (m) {
                            OmniTrackpadMode.MOVE -> "MOVE"
                            OmniTrackpadMode.PIVOT -> "PIVOT"
                            OmniTrackpadMode.ROTATE -> "ROT"
                            OmniTrackpadMode.SCALE -> "SCALE"
                            OmniTrackpadMode.CAMERA -> "CAM"
                            OmniTrackpadMode.PEN -> "PEN"
                        }
                    },
                selectedIndex = mode.ordinal,
                onSelect = { idx -> mode = OmniTrackpadMode.entries[idx] },
                modifier = Modifier.weight(1f),
                minTouchTarget = OmniTrackpadTouchTargets.PRIMARY,
            )
            ThirdAxisChip(label = thirdAxis.label)
        }

        // Planar pad
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 88.dp)
                    .defaultMinSize(minHeight = 44.dp),
            contentAlignment = Alignment.Center,
        ) {
            OmniPlanarPad(
                x = seedX,
                y = seedY,
                modifier = Modifier.fillMaxSize(),
                targetId = targetId,
                xPropertyPath = xPropertyPath,
                yPropertyPath = yPropertyPath,
                canvasZoom = canvasZoom,
                transientMutationManager = transientMutationManager,
                hapticsAndInput = haptics,
                onTransientOverridesChanged = onTransientOverridesChanged,
                onAxisLockChanged = { lock ->
                    axisLock = lock
                    onAxisLockChanged(lock)
                },
                onTwoFingerGearChanged = { twoFinger = it },
                onCommit = { committedMap ->
                    if (committedMap.isNotEmpty()) {
                        onCommitOverrides(TransientOverrideMap.of(committedMap))
                        onTransientOverridesChanged(TransientOverrideMap.EMPTY)
                    }
                },
                deltaScale = deltaScale,
            )
        }

        // Right-3rd-axis drum + numeric pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VernierDrumRoller(
                value = thirdAxisValue,
                onValueChange = { emitThirdAxisUpdate(it, commit = false) },
                onCommit = { emitThirdAxisUpdate(it, commit = true) },
                label = thirdAxis.label,
                // TASK-008C §0B.1: fixed 52.dp (>= 48.dp touch target) so the drum
                // can never expand vertically and crush OmniPlanarPad into a slit.
                modifier = Modifier.weight(1f).height(52.dp),
                hapticsAndInput = haptics,
            )
            PrecisionValuePill(
                label = thirdAxis.label,
                valueText = "%.2f".format(thirdAxisValue),
                onCommit = { text ->
                    text.toFloatOrNull()?.let { emitThirdAxisUpdate(it, commit = true) }
                },
                onTextInputOrModalActiveChange = onTextInputOrModalActiveChange,
            )
        }

        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun ThirdAxisChip(label: String) {
    Box(
        modifier =
            Modifier
                .defaultMinSize(
                    minWidth = OmniTrackpadTouchTargets.ABSOLUTE_FLOOR,
                    minHeight = OmniTrackpadTouchTargets.ABSOLUTE_FLOOR,
                ).background(ObsidianCard, RoundedCornerShape(6.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (axisIsCyan(label)) KinetixCyan else InkSecondary,
            style = KinetixTimecodeStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

private fun axisIsCyan(label: String): Boolean = label.isNotEmpty()
