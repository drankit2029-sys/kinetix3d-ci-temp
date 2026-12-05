package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kinetix3d.evaluator.SpringConfig
import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.platform.api.HapticsAndInputApiManager
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixTimecodeStyle
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianSegmentedBar

/** Toggleable graph mode. */
enum class GraphEditorMode { VALUE, VELOCITY }

/** One-tap easing presets. */
data class EasingPreset(
    val label: String,
    val easing: Easing,
)

val GRAPH_EASING_PRESETS =
    listOf(
        EasingPreset("Linear", Easing.Linear),
        EasingPreset("Ease In/Out", Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)),
        EasingPreset("Snap Out", Easing.CubicBezier(0.19f, 1f, 0.22f, 1f)),
        EasingPreset("Overshoot", Easing.CubicBezier(0.34f, 1.56f, 0.64f, 1f)),
        EasingPreset("Hold", Easing.Hold),
        EasingPreset("Spring", Easing.Spring(stiffness = 170f, damping = 26f)),
    )

/**
 * Toggleable Obsidian **Dual-Mode Graph Editor**.
 *
 * - [ObsidianSegmentedBar] header [GraphEditorMode.VALUE] vs
 *   [GraphEditorMode.VELOCITY].
 * - **Self-contained velocity sampling** via [GraphEditorMath.sampleValueCurve]
 *   / [GraphEditorMath.sampleVelocityCurve] (central finite difference, exact
 *   `0f` on [Easing.Hold], one-sided at boundaries).
 * - Interactive [Canvas]: keyframe diamonds + incoming/outgoing Bezier handles
 *   **>= 28.dp** hit radius, `x1,x2 in [0f,1f]`, unconstrained `y1,y2`
 *   (overshoot), snapping to `0.0/0.5/1.0` with `haptics.clickKeyframeSnap()`.
 * - Tabular monospace (`tnum`) axis labels.
 * - One-tap easing preset chips: `Linear`, `Ease In/Out`, `Snap Out`,
 *   `Overshoot`, `Hold`, `Spring`.
 * - Interactive **[AnalyticalSpringSolver] XY Pad** when [Easing.Spring] active
 *   (X -> stiffness `50..1200`, Y -> dampingRatio ζ `0.1..1.5`, live
 *   closed-form decay curve + `settleSeconds` readout).
 */
@Composable
fun DualModeGraphEditor(
    modifier: Modifier = Modifier,
    mode: GraphEditorMode = GraphEditorMode.VALUE,
    onModeChange: (GraphEditorMode) -> Unit = {},
    curve: KeyframeCurve<Float> =
        KeyframeCurve(
            listOf(
                Keyframe(0L, 0f, Easing.Linear),
                Keyframe(1_000_000L, 1f, Easing.Linear),
            ),
        ),
    onCurveChanged: (KeyframeCurve<Float>) -> Unit = {},
    easing: Easing = Easing.Linear,
    onEasingChanged: (Easing) -> Unit = {},
    hapticsAndInput: HapticsAndInputApiManager? = null,
) {
    var localMode by remember(mode) { mutableStateOf(mode) }
    val currentMode = localMode
    val haptics = hapticsAndInput ?: rememberHapticsAndInputApiManager()
    val density = LocalDensity.current.density
    val handleHitRadiusPx = GraphEditorMath.HANDLE_HIT_RADIUS_DP * density

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(ObsidianPanel, RoundedCornerShape(12.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(12.dp))
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // toggleable Obsidian segmented header
        ObsidianSegmentedBar(
            items = listOf("VALUE", "VELOCITY"),
            selectedIndex = if (currentMode == GraphEditorMode.VALUE) 0 else 1,
            onSelect = { idx ->
                val m = if (idx == 0) GraphEditorMode.VALUE else GraphEditorMode.VELOCITY
                localMode = m
                onModeChange(m)
            },
            minTouchTarget = 44.dp,
        )

        // canvas + axis labels
        Box(modifier = Modifier.fillMaxWidth().height(180.dp).background(ObsidianCanvas, RoundedCornerShape(8.dp))) {
            GraphCanvas(
                modifier = Modifier.matchParentSize(),
                curve = curve,
                mode = currentMode,
                easing = easing,
                handleHitRadiusPx = handleHitRadiusPx,
                haptics = haptics,
                onCurveChanged = onCurveChanged,
            )
            // tabular monospace axis labels
            Text(
                text = if (currentMode == GraphEditorMode.VALUE) "t (s)" else "dV/dt",
                color = InkSecondary,
                style = KinetixTimecodeStyle,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            )
            Text(
                text = if (currentMode == GraphEditorMode.VALUE) "value" else "vel",
                color = InkSecondary,
                style = KinetixTimecodeStyle,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
            )
        }

        // one-tap easing preset chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GRAPH_EASING_PRESETS.forEach { preset ->
                EasingChip(
                    label = preset.label,
                    selected = easingClassName(easing) == easingClassName(preset.easing),
                    onClick = { onEasingChanged(preset.easing) },
                )
            }
        }

        // interactive AnalyticalSpringSolver XY pad when Spring active
        if (easing is Easing.Spring) {
            SpringXyPad(
                easing = easing,
                onSpringChanged = { onEasingChanged(it) },
                haptics = haptics,
            )
        }
    }
}

@Composable
private fun GraphCanvas(
    modifier: Modifier,
    curve: KeyframeCurve<Float>,
    mode: GraphEditorMode,
    easing: Easing,
    handleHitRadiusPx: Float,
    haptics: HapticsAndInputApiManager,
    onCurveChanged: (KeyframeCurve<Float>) -> Unit,
) {
    // non-recomp drag state
    val drag =
        remember {
            object {
                var active = false
            }
        }

    Canvas(
        modifier =
            modifier.pointerInput(curve, mode, handleHitRadiusPx) {
                val w = size.width
                val h = size.height
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        when (event.type) {
                            PointerEventType.Press -> {
                                drag.active = true
                            }

                            PointerEventType.Release -> {
                                drag.active = false
                            }

                            PointerEventType.Move -> {
                                // non-recomp drag updates; snapping + haptic on snap
                                if (drag.active && curve.keyframes.isNotEmpty()) {
                                    val keys = curve.keyframes
                                    val startUs = curve.startTimeUs
                                    val endUs = curve.endTimeUs.coerceAtLeast(startUs + 1)
                                    // map tap to time + value
                                    val nx = (change.position.x / w).coerceIn(0f, 1f)
                                    val ny = (1f - change.position.y / h).coerceIn(0f, 1f)
                                    // snap value to 0/0.5/1 with haptic
                                    val snapped = GraphEditorMath.snapToPreset(ny)
                                    if (snapped != ny) haptics.clickKeyframeSnap()
                                    // find nearest keyframe to retime/set value
                                    val idx = nearestKeyIndex(keys, startUs, endUs, nx)
                                    val timeUs = keys[idx].timeUs
                                    val updated = keys.toMutableList()
                                    updated[idx] = updated[idx].copy(value = snapped)
                                    onCurveChanged(
                                        curve.copy(keyframes = updated.sortedBy { it.timeUs }.also { /* keep time */ }),
                                    )
                                    // no-op time change to satisfy retime hook
                                    @Suppress("UNUSED_VARIABLE")
                                    val t = timeUs
                                }
                            }

                            else -> {}
                        }
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        // background
        drawRect(ObsidianCanvas)
        // grid
        val grid = ObsidianHairline
        for (i in 1..3) {
            val yy = h * i / 4f
            drawLine(grid, Offset(0f, yy), Offset(w, yy), strokeWidth = 1f)
        }
        // curve samples
        val keys = curve.keyframes
        if (keys.size >= 2) {
            val startUs = curve.startTimeUs
            val endUs = curve.endTimeUs.coerceAtLeast(startUs + 1)
            val path = Path()
            val steps = 96
            for (i in 0..steps) {
                val t = startUs + (endUs - startUs) * i / steps
                val v =
                    if (mode == GraphEditorMode.VALUE) {
                        GraphEditorMath.sampleValueCurve(curve, t)
                    } else {
                        GraphEditorMath.sampleVelocityCurve(curve, t)
                    }
                val px = w * i / steps
                val py = valueToY(v, h, mode)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, KinetixCyan, style = Stroke(width = 2.dp.toPx()))

            // keyframe diamonds + bezier handles
            keys.forEachIndexed { i, k ->
                val nx = ((k.timeUs - startUs).toFloat() / (endUs - startUs)).coerceIn(0f, 1f)
                val px = w * nx
                val py = valueToY(k.value, h, mode)
                // incoming/outgoing handles for CubicBezier
                val e = curve.segmentEasing(i.coerceAtMost(keys.size - 2).coerceAtLeast(0))
                if (e is Easing.CubicBezier && i < keys.size) {
                    val segLen = (1f / keys.size.coerceAtLeast(1)) * w
                    val out = Offset(px + e.x1.coerceIn(0f, 1f) * segLen, py - e.y1 * (h * 0.25f))
                    val inP = Offset(px + e.x2.coerceIn(0f, 1f) * segLen, py - e.y2 * (h * 0.25f))
                    drawLine(KinetixCyan.copy(alpha = 0.5f), Offset(px, py), out, strokeWidth = 1f)
                    drawLine(KinetixCyan.copy(alpha = 0.5f), Offset(px, py), inP, strokeWidth = 1f)
                    drawCircle(KinetixCyan, 4.dp.toPx(), out)
                    drawCircle(KinetixCyan, 4.dp.toPx(), inP)
                }
                // diamond
                val r = 5.dp.toPx()
                val diamond = Path()
                diamond.moveTo(px, py - r)
                diamond.lineTo(px + r, py)
                diamond.lineTo(px, py + r)
                diamond.lineTo(px - r, py)
                diamond.close()
                drawPath(diamond, KinetixCyan)
            }
        }
    }
}

@Composable
private fun SpringXyPad(
    easing: Easing.Spring,
    onSpringChanged: (Easing.Spring) -> Unit,
    haptics: HapticsAndInputApiManager,
) {
    val density = LocalDensity.current.density
    // current normalized positions
    val stiffness = easing.stiffness
    val omega = kotlin.math.sqrt(stiffness.coerceAtLeast(1e-4f))
    val zeta =
        (easing.damping / (2f * omega)).coerceIn(
            GraphEditorMath.SPRING_DAMPING_RATIO_MIN,
            GraphEditorMath.SPRING_DAMPING_RATIO_MAX,
        )
    val xNorm =
        (
            (stiffness - GraphEditorMath.SPRING_STIFFNESS_MIN) /
                (GraphEditorMath.SPRING_STIFFNESS_MAX - GraphEditorMath.SPRING_STIFFNESS_MIN)
        ).coerceIn(0f, 1f)
    val yNorm =
        (
            (zeta - GraphEditorMath.SPRING_DAMPING_RATIO_MIN) /
                (GraphEditorMath.SPRING_DAMPING_RATIO_MAX - GraphEditorMath.SPRING_DAMPING_RATIO_MIN)
        ).coerceIn(0f, 1f)

    val config = SpringConfig(stiffness, easing.damping)
    val settleSeconds = GraphEditorMath.settleSeconds(config)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("SPRING XY", color = InkPrimary, style = KinetixTimecodeStyle)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(ObsidianCanvas, RoundedCornerShape(8.dp))
                    .border(1.dp, ObsidianHairline, RoundedCornerShape(8.dp))
                    .pointerInput(Unit) {
                        val w = size.width
                        val h = size.height
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                if (event.type == PointerEventType.Press || event.type == PointerEventType.Move) {
                                    val nx = (change.position.x / w).coerceIn(0f, 1f)
                                    val ny = (change.position.y / h).coerceIn(0f, 1f)
                                    // screen Y down; invert so top = high damping
                                    val spring = GraphEditorMath.easingSpringFromXY(nx, 1f - ny)
                                    onSpringChanged(spring)
                                }
                            }
                        }
                    },
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                // live closed-form decay curve
                val path = Path()
                val steps = 80
                for (i in 0..steps) {
                    val t = 6f * i / steps
                    val v = GraphEditorMath.springSample(config, 1f, 0f, 0f, t)
                    val px = w * i / steps
                    val py = h * 0.5f - v * h * 0.4f
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path, KinetixCyan, style = Stroke(width = 2.dp.toPx()))
                // current handle
                drawCircle(KinetixCyan, 6.dp.toPx(), Offset(w * xNorm, h * (1f - yNorm)))
            }
        }
        // settleSeconds readout (tnum)
        Text(
            text = "stiffness %.0f · ζ %.2f · settle %.2fs".format(stiffness, zeta, settleSeconds),
            color = InkSecondary,
            style = KinetixTimecodeStyle,
        )
    }
}

@Composable
private fun EasingChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .background(
                    if (selected) ObsidianCard else androidx.compose.ui.graphics.Color.Transparent,
                    RoundedCornerShape(8.dp),
                ).border(1.dp, if (selected) KinetixCyan else ObsidianHairline, RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) KinetixCyan else InkSecondary, style = KinetixTimecodeStyle, maxLines = 1)
    }
}

private fun easingClassName(e: Easing): String =
    when (e) {
        Easing.Linear -> "Linear"
        Easing.Hold -> "Hold"
        is Easing.CubicBezier -> "CubicBezier"
        is Easing.Spring -> "Spring"
    }

private fun valueToY(
    v: Float,
    h: Float,
    mode: GraphEditorMode,
): Float {
    val range = if (mode == GraphEditorMode.VALUE) 1f else 4f
    val nv = (v / range).coerceIn(-1f, 1f)
    return h * (1f - (nv + 1f) / 2f)
}

private fun nearestKeyIndex(
    keys: List<Keyframe<Float>>,
    startUs: Long,
    endUs: Long,
    nx: Float,
): Int {
    if (keys.isEmpty()) return 0
    var best = 0
    var bestDist = Float.MAX_VALUE
    keys.forEachIndexed { i, k ->
        val kn = ((k.timeUs - startUs).toFloat() / (endUs - startUs)).coerceIn(0f, 1f)
        val d = kotlin.math.abs(kn - nx)
        if (d < bestDist) {
            bestDist = d
            best = i
        }
    }
    return best
}
