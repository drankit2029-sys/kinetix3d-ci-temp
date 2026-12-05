package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.StudioIcons
import kotlin.math.hypot

/** Draggable vertex / handle hit radius (>= 28.dp). */
val PEN_VERTEX_HIT_RADIUS: Dp = 28.dp

/** Tactile action-pad min touch target (>= 48.dp). */
val PEN_ACTION_PAD_MIN_TOUCH_TARGET: Dp = 48.dp

/** A pen contour vertex with Bezier tangent handles (offsets relative to [position]). */
data class PenVertex(
    val position: Offset,
    val inHandle: Offset = Offset.Zero,
    val outHandle: Offset = Offset.Zero,
)

/**
 * Interactive vector pen overlay. Mount with `Modifier.matchParentSize()` inside
 * Layer 1's `(w, h)` preview `Box`.
 *
 * - Renders live closed/open contour path.
 * - [KinetixCyan] Bezier tangent handles.
 * - Draggable vertex / handle dots with **>= 28.dp** hit radius.
 * - Tactile **>= 48.dp** Obsidian action pads: **Drop Corner**, press-and-drag
 *   **Bezier Handles**, **Close Path**, **Undo Vertex**.
 */
@Composable
fun PolygonPenOverlay(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    initialVertices: List<PenVertex> = emptyList(),
    onContourChanged: (vertices: List<PenVertex>, closed: Boolean) -> Unit = { _, _ -> },
) {
    if (!enabled) return

    val density = LocalDensity.current.density
    val hitRadiusPx = PEN_VERTEX_HIT_RADIUS.value * density

    val vertices = remember { mutableStateListOf<PenVertex>().apply { addAll(initialVertices) } }
    var closed by remember { mutableStateOf(false) }
    var bezierHandles by remember { mutableStateOf(false) }

    // drag target: (vertexIndex, kind)
    val drag =
        remember {
            object {
                var index = -1
                var kind = DragKind.NONE
            }
        }

    fun emit() = onContourChanged(vertices.toList(), closed)

    Box(modifier = modifier) {
        Canvas(
            modifier =
                Modifier
                    .matchParentSize()
                    .pointerInput(bezierHandles, closed, hitRadiusPx) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                val pos = change.position
                                when (event.type) {
                                    PointerEventType.Press -> {
                                        // hit-test vertices + handles (>= 28.dp)
                                        val hit = hitTest(vertices, pos, hitRadiusPx, bezierHandles)
                                        drag.index = hit.first
                                        drag.kind = hit.second
                                        if (drag.index < 0) {
                                            if (bezierHandles && vertices.isNotEmpty()) {
                                                // start a new bezier vertex at tap
                                                vertices.add(PenVertex(pos))
                                                drag.index = vertices.lastIndex
                                                drag.kind = DragKind.OUT_HANDLE
                                            } else {
                                                // drop corner
                                                vertices.add(PenVertex(pos))
                                                drag.index = vertices.lastIndex
                                                drag.kind = DragKind.VERTEX
                                            }
                                            emit()
                                        }
                                    }

                                    PointerEventType.Move -> {
                                        val i = drag.index
                                        if (i in vertices.indices) {
                                            val v = vertices[i]
                                            val updated =
                                                when (drag.kind) {
                                                    DragKind.VERTEX -> v.copy(position = pos)
                                                    DragKind.IN_HANDLE -> v.copy(inHandle = pos - v.position)
                                                    DragKind.OUT_HANDLE -> v.copy(outHandle = pos - v.position)
                                                    DragKind.NONE -> v
                                                }
                                            vertices[i] = updated
                                            emit()
                                        }
                                    }

                                    PointerEventType.Release -> {
                                        drag.index = -1
                                        drag.kind = DragKind.NONE
                                    }

                                    else -> {}
                                }
                            }
                        }
                    },
        ) {
            val w = size.width
            val h = size.height

            // contour path
            if (vertices.isNotEmpty()) {
                val path = Path()
                val first = vertices.first().position
                path.moveTo(first.x, first.y)
                for (i in 1 until vertices.size) {
                    val prev = vertices[i - 1]
                    val cur = vertices[i]
                    val c1 = prev.position + prev.outHandle
                    val c2 = cur.position + cur.inHandle
                    path.cubicTo(c1.x, c1.y, c2.x, c2.y, cur.position.x, cur.position.y)
                }
                if (closed && vertices.size > 1) {
                    val prev = vertices.last()
                    val cur = vertices.first()
                    val c1 = prev.position + prev.outHandle
                    val c2 = cur.position + cur.inHandle
                    path.cubicTo(c1.x, c1.y, c2.x, c2.y, cur.position.x, cur.position.y)
                    path.close()
                }
                drawPath(path, KinetixCyan, style = Stroke(width = 2.dp.toPx()))
            }

            // Bezier tangent handles + dots
            val dotR = 5.dp.toPx()
            val handleR = 4.dp.toPx()
            vertices.forEach { v ->
                // incoming handle
                if (v.inHandle != Offset.Zero) {
                    val hp = v.position + v.inHandle
                    drawLine(KinetixCyan.copy(alpha = 0.6f), v.position, hp, strokeWidth = 1.5.dp.toPx())
                    drawCircle(KinetixCyan, handleR, hp)
                }
                // outgoing handle
                if (v.outHandle != Offset.Zero) {
                    val hp = v.position + v.outHandle
                    drawLine(KinetixCyan.copy(alpha = 0.6f), v.position, hp, strokeWidth = 1.5.dp.toPx())
                    drawCircle(KinetixCyan, handleR, hp)
                }
                // vertex dot
                drawCircle(ObsidianCard, dotR + 1.5.dp.toPx(), v.position)
                drawCircle(KinetixCyan, dotR, v.position)
            }

            // transparent full-bleed background sink
            drawRect(
                Color.Transparent,
                size =
                    androidx.compose.ui.geometry
                        .Size(w, h),
            )
        }

        PenActionPads(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
            bezierHandles = bezierHandles,
            closed = closed,
            onDropCorner = {
                // drop a corner at center-ish next slot
                vertices.add(PenVertex(Offset(vertices.size * 24f + 24f, 24f)))
                emit()
            },
            onToggleBezierHandles = { bezierHandles = !bezierHandles },
            onClosePath = {
                closed = !closed
                emit()
            },
            onUndoVertex = {
                if (vertices.isNotEmpty()) {
                    vertices.removeAt(vertices.lastIndex)
                    emit()
                }
            },
        )
    }
}

private enum class DragKind { NONE, VERTEX, IN_HANDLE, OUT_HANDLE }

private fun hitTest(
    vertices: List<PenVertex>,
    pos: Offset,
    hitRadiusPx: Float,
    includeHandles: Boolean,
): Pair<Int, DragKind> {
    var best = -1 to DragKind.NONE
    var bestDist = hitRadiusPx
    vertices.forEachIndexed { i, v ->
        val dVertex = dist(v.position, pos)
        if (dVertex <= bestDist) {
            bestDist = dVertex
            best = i to DragKind.VERTEX
        }
        if (includeHandles) {
            val dIn = dist(v.position + v.inHandle, pos)
            if (dIn <= bestDist) {
                bestDist = dIn
                best = i to DragKind.IN_HANDLE
            }
            val dOut = dist(v.position + v.outHandle, pos)
            if (dOut <= bestDist) {
                bestDist = dOut
                best = i to DragKind.OUT_HANDLE
            }
        }
    }
    return best
}

private fun dist(
    a: Offset,
    b: Offset,
): Float = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()

@Composable
private fun BoxScope.PenActionPads(
    modifier: Modifier = Modifier,
    bezierHandles: Boolean,
    closed: Boolean,
    onDropCorner: () -> Unit,
    onToggleBezierHandles: () -> Unit,
    onClosePath: () -> Unit,
    onUndoVertex: () -> Unit,
) {
    Row(
        modifier =
            modifier
                .background(ObsidianPanel.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PenActionPad(label = "Drop Corner", icon = PenIcons.DropCorner, onClick = onDropCorner)
        PenActionPad(
            label = "Bezier Handles",
            icon = PenIcons.BezierHandles,
            active = bezierHandles,
            onClick = onToggleBezierHandles,
        )
        PenActionPad(label = "Close Path", icon = PenIcons.ClosePath, active = closed, onClick = onClosePath)
        PenActionPad(label = "Undo Vertex", icon = StudioIcons.Undo, onClick = onUndoVertex)
    }
}

@Composable
private fun PenActionPad(
    label: String,
    icon: ImageVector,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .defaultMinSize(minWidth = PEN_ACTION_PAD_MIN_TOUCH_TARGET, minHeight = PEN_ACTION_PAD_MIN_TOUCH_TARGET)
                .background(if (active) ObsidianCard else Color.Transparent, RoundedCornerShape(8.dp))
                .border(1.dp, if (active) KinetixCyan else ObsidianHairline, RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        androidx.compose.material3.Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) KinetixCyan else InkPrimary,
            modifier = Modifier.padding(0.dp),
        )
        Text(label, color = if (active) KinetixCyan else InkPrimary, maxLines = 1)
    }
}

/** Custom `by lazy` pen glyphs (no material-icons-extended). */
private object PenIcons {
    val DropCorner: ImageVector by lazy { penIcon("DropCorner") { /* corner */ } }

    val BezierHandles: ImageVector by lazy { penIcon("BezierHandles") { /* handles */ } }

    val ClosePath: ImageVector by lazy { penIcon("ClosePath") { /* closed loop */ } }

    private fun penIcon(
        name: String,
        extra: ImageVector.Builder.() -> Unit,
    ): ImageVector =
        ImageVector
            .Builder(
                name = name,
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            ).apply {
                path(stroke = SolidColor(KinetixCyan), strokeLineWidth = 1.6f) {
                    moveTo(4f, 4f)
                    lineTo(20f, 4f)
                    lineTo(20f, 20f)
                    lineTo(4f, 20f)
                    close()
                }
                extra()
            }.build()
}
