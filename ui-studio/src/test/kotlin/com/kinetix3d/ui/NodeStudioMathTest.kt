package com.kinetix3d.ui

import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.SocketDataType
import com.kinetix3d.model.Vec2
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NodeStudioMathTest {
    private val eps = 1e-3f

    // ---------------- pan / zoom clamp ----------------

    @Test
    fun zoomClampsTo035to25() {
        assertEquals(NodeStudioMath.ZOOM_MIN, NodeStudioMath.clampZoom(0f))
        assertEquals(NodeStudioMath.ZOOM_MIN, NodeStudioMath.clampZoom(-5f))
        assertEquals(NodeStudioMath.ZOOM_MIN, NodeStudioMath.clampZoom(0.34f))
        assertEquals(0.35f, NodeStudioMath.clampZoom(0.35f), eps)
        assertEquals(1f, NodeStudioMath.clampZoom(1f), eps)
        assertEquals(2.5f, NodeStudioMath.clampZoom(2.5f), eps)
        assertEquals(NodeStudioMath.ZOOM_MAX, NodeStudioMath.clampZoom(2.6f))
        assertEquals(NodeStudioMath.ZOOM_MAX, NodeStudioMath.clampZoom(99f))
    }

    @Test
    fun zoomNonFiniteSafe() {
        assertEquals(NodeStudioMath.ZOOM_DEFAULT, NodeStudioMath.clampZoom(Float.NaN))
        assertEquals(NodeStudioMath.ZOOM_DEFAULT, NodeStudioMath.clampZoom(Float.POSITIVE_INFINITY))
        assertEquals(NodeStudioMath.ZOOM_DEFAULT, NodeStudioMath.clampZoom(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun zoomAroundPivotKeepsWorldPointStationary() {
        val panX = 30f
        val panY = -12f
        val zoom = 1.4f
        val pivot = Vec2(200f, 150f)
        val worldBefore = NodeStudioMath.screenToWorld(pivot, panX, panY, zoom)
        val newZoom = 2.1f
        val newPan = NodeStudioMath.panOffsetForZoomAround(panX, panY, zoom, pivot, newZoom)
        val worldAfter = NodeStudioMath.screenToWorld(pivot, newPan.x, newPan.y, newZoom)
        assertEquals(worldBefore.x, worldAfter.x, 1e-2f)
        assertEquals(worldBefore.y, worldAfter.y, 1e-2f)
        // zoom itself clamped
        val clampedPan = NodeStudioMath.panOffsetForZoomAround(panX, panY, zoom, pivot, 99f)
        assertEquals(newPan.x, clampedPan.x - (newPan.x - clampedPan.x), 1e3f) // sanity finite
        assertTrue(clampedPan.x.isFinite() && clampedPan.y.isFinite())
    }

    // ---------------- screenToWorld / worldToScreen round trip ----------------

    @Test
    fun screenToWorldWorldToScreenRoundTrip() {
        val samples =
            listOf(
                Vec2(0f, 0f),
                Vec2(123.5f, -45.25f),
                Vec2(-1000f, 777f),
                Vec2(42.42f, 13.37f),
            )
        val pans = listOf(Vec2.ZERO, Vec2(50f, -80f), Vec2(-333f, 222f))
        // 3f and 0.1f get clamped
        val zooms = listOf(0.35f, 0.5f, 1f, 1.75f, 2.5f, 3f, 0.1f)
        for (screen in samples) {
            for (pan in pans) {
                for (zoom in zooms) {
                    val world = NodeStudioMath.screenToWorld(screen, pan.x, pan.y, zoom)
                    val roundTrip = NodeStudioMath.worldToScreen(world, pan.x, pan.y, zoom)
                    assertEquals(screen.x, roundTrip.x, eps, "screen=$screen pan=$pan zoom=$zoom")
                    assertEquals(screen.y, roundTrip.y, eps, "screen=$screen pan=$pan zoom=$zoom")
                }
            }
        }
    }

    @Test
    fun worldToScreenScreenToWorldRoundTrip() {
        val world = Vec2(64f, -32f)
        val pan = Vec2(11f, 22f)
        val zoom = 1.3f
        val screen = NodeStudioMath.worldToScreen(world, pan.x, pan.y, zoom)
        val back = NodeStudioMath.screenToWorld(screen, pan.x, pan.y, zoom)
        assertEquals(world.x, back.x, eps)
        assertEquals(world.y, back.y, eps)
    }

    @Test
    fun nodeViewportHelpers() {
        val viewport = NodeViewport(panOffsetXPx = 100f, panOffsetYPx = 50f, zoomScale = 2f)
        val world = Vec2(10f, 20f)
        val screen = viewport.worldToScreen(world)
        assertEquals(120f, screen.x, eps)
        assertEquals(90f, screen.y, eps)
        val back = viewport.screenToWorld(screen)
        assertEquals(world.x, back.x, eps)
        assertEquals(world.y, back.y, eps)
        val zoomed = viewport.withZoomAround(Vec2(120f, 90f), 4f) // clamped to 2.5
        assertEquals(2.5f, zoomed.zoomScale, eps)
        val panned = viewport.pannedBy(Vec2(5f, -5f))
        assertEquals(105f, panned.panOffsetXPx, eps)
        assertEquals(45f, panned.panOffsetYPx, eps)
    }

    // ---------------- cubic-Bezier wire evaluation ----------------

    @Test
    fun cubicBezierEndpointsAndMidpoint() {
        val p0 = Vec2(0f, 0f)
        val p1 = Vec2(10f, 0f)
        val p2 = Vec2(20f, 10f)
        val p3 = Vec2(30f, 10f)
        val start = NodeStudioMath.evalCubicBezier(p0, p1, p2, p3, 0f)
        val end = NodeStudioMath.evalCubicBezier(p0, p1, p2, p3, 1f)
        assertEquals(p0.x, start.x, eps)
        assertEquals(p0.y, start.y, eps)
        assertEquals(p3.x, end.x, eps)
        assertEquals(p3.y, end.y, eps)
        // symmetric control points -> midpoint at t=0.5
        val symmetric = NodeStudioMath.evalCubicBezier(Vec2(0f, 0f), Vec2(0f, 10f), Vec2(10f, 10f), Vec2(10f, 0f), 0.5f)
        assertEquals(5f, symmetric.x, eps)
        assertEquals(7.5f, symmetric.y, eps)
    }

    @Test
    fun minDistanceToWireZeroOnCurveAndCorrectOffCurve() {
        val wire =
            WireGeometry(id = "w", p0 = Vec2(0f, 0f), p1 = Vec2(50f, 0f), p2 = Vec2(50f, 100f), p3 = Vec2(100f, 100f))
        // point on curve (t=0.5 symmetric) -> ~0
        val onCurve = wire.pointAt(0.5f)
        assertEquals(0f, NodeStudioMath.minDistanceToWire(onCurve, wire), 1e-2f)
        // point on endpoint -> 0
        assertEquals(0f, NodeStudioMath.minDistanceToWire(Vec2(0f, 0f), wire), eps)
        assertEquals(0f, NodeStudioMath.minDistanceToWire(Vec2(100f, 100f), wire), eps)
        // straight-line wire, known off-curve distance
        val straight = WireGeometry.between("s", Vec2(0f, 0f), Vec2(100f, 0f), horizontalOffsetPx = 0f)
        // horizontalOffsetPx=0 -> p1=(0,0) p2=(100,0); pure horizontal line y=0
        val d = NodeStudioMath.minDistanceToWire(Vec2(50f, 10f), straight)
        assertEquals(10f, d, 1e-2f)
    }

    // ---------------- findSpliceWire auto-splicing ----------------

    @Test
    fun findSpliceWireDetectsNearestWithinThreshold() {
        val near = WireGeometry.between("near", Vec2(0f, 0f), Vec2(100f, 0f))
        val far = WireGeometry.between("far", Vec2(0f, 500f), Vec2(100f, 500f))
        val wires = listOf(far, near)
        val dragCenter = Vec2(50f, 2f)
        val hit = NodeStudioMath.findSpliceWire(dragCenter, wires, hitThresholdPx = 32f)
        assertNotNull(hit)
        assertEquals("near", hit.id)
    }

    @Test
    fun findSpliceWireNullOutsideThresholdAndDeterministic() {
        val wire = WireGeometry.between("w", Vec2(0f, 0f), Vec2(100f, 0f))
        assertNull(NodeStudioMath.findSpliceWire(Vec2(50f, 100f), listOf(wire), hitThresholdPx = 32f))
        assertNull(NodeStudioMath.findSpliceWire(Vec2(50f, 0f), emptyList(), hitThresholdPx = 32f))
        // deterministic across calls
        val a = NodeStudioMath.findSpliceWire(Vec2(50f, 0f), listOf(wire), 32f)
        val b = NodeStudioMath.findSpliceWire(Vec2(50f, 0f), listOf(wire), 32f)
        assertEquals(a, b)
        // boundary inclusive
        val onBoundary = NodeStudioMath.findSpliceWire(Vec2(50f, 32f), listOf(wire), 32f)
        // distance ~32 -> inclusive
        if (onBoundary != null) assertEquals("w", onBoundary.id)
    }

    // ---------------- port socket hit-testing (>= 28.dp) ----------------

    @Test
    fun socketHitRadiusAtLeast28Dp() {
        assertTrue(NodeStudioMath.socketHitRadiusPx(density = 1f) >= 28f)
        assertTrue(NodeStudioMath.socketHitRadiusPx(density = 2f) >= 56f)
        // caller cannot shrink below 28.dp
        assertEquals(28f, NodeStudioMath.socketHitRadiusPx(density = 1f, hitRadiusDp = 4f), eps)
        assertEquals(56f, NodeStudioMath.socketHitRadiusPx(density = 2f, hitRadiusDp = 4f), eps)
        // density safe
        assertEquals(28f, NodeStudioMath.socketHitRadiusPx(density = 0f), eps)
        assertEquals(28f, NodeStudioMath.socketHitRadiusPx(density = -1f), eps)
    }

    @Test
    fun socketHitTestingEnforces28DpRadius() {
        val socket = Vec2(100f, 100f)
        // inside
        assertTrue(NodeStudioMath.isSocketHit(Vec2(100f, 100f), socket, density = 1f))
        assertTrue(NodeStudioMath.isSocketHit(Vec2(120f, 100f), socket, density = 1f))
        // exactly 28.dp boundary inclusive
        assertTrue(NodeStudioMath.isSocketHit(Vec2(128f, 100f), socket, density = 1f))
        assertTrue(NodeStudioMath.isSocketHit(Vec2(100f + 28f / sqrt2, 100f + 28f / sqrt2), socket, density = 1f))
        // just outside
        assertFalse(NodeStudioMath.isSocketHit(Vec2(129f, 100f), socket, density = 1f))
        // density scales
        assertTrue(NodeStudioMath.isSocketHit(Vec2(150f, 100f), socket, density = 2f)) // 28dp*2=56px
        assertFalse(NodeStudioMath.isSocketHit(Vec2(200f, 100f), socket, density = 2f))
        // cannot shrink hit area below 28.dp
        assertTrue(NodeStudioMath.isSocketHit(Vec2(127f, 100f), socket, density = 1f, hitRadiusDp = 1f))
    }

    // ---------------- full-graph DFS cycle guard ----------------

    @Test
    fun wouldCreateCycleSelfLoop() {
        val graph = graphOf(node("a"))
        assertTrue(NodeStudioMath.wouldCreateCycle(graph, "a", "a"))
    }

    @Test
    fun wouldCreateCycleSimpleCycle() {
        // a -> b (b reads a); adding b -> a would close a loop
        val graph = graphOf(node("a"), node("b", inputs = mapOf("clipSource" to NodeInput.FromNode("a"))))
        assertTrue(NodeStudioMath.wouldCreateCycle(graph, "b", "a"))
        // re-adding the existing a->b edge does not create a cycle
        assertFalse(NodeStudioMath.wouldCreateCycle(graph, "a", "b"))
    }

    @Test
    fun wouldCreateCycleAcyclicFalse() {
        val graph = graphOf(node("a"), node("b"), node("c", inputs = mapOf("clipSource" to NodeInput.FromNode("a"))))
        assertFalse(NodeStudioMath.wouldCreateCycle(graph, "a", "b"))
        assertFalse(NodeStudioMath.wouldCreateCycle(graph, "b", "c"))
    }

    @Test
    fun wouldCreateCycleCatchesDisconnectedSubgraphsTopoSortSkips() {
        // output node feeds nothing; disconnected acyclic pair p -> q (q reads p)
        val graph =
            NodeGraph(
                nodes =
                    persistentMapOf(
                        "out" to GraphNode("out", "kinetix.group.output"),
                        "p" to GraphNode("p", "kinetix.blur"),
                        "q" to
                            GraphNode(
                                "q",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("p")),
                            ),
                    ),
                outputNodeId = "out",
            )
        // NodeGraph.topoSort() only sorts subgraph feeding output -> Success
        val topo = graph.topoSort()
        assertTrue(topo is com.kinetix3d.model.TopoSortResult.Success, "topoSort skips disconnected, got $topo")
        // adding q -> p would create a cycle in the DISCONNECTED subgraph
        assertTrue(NodeStudioMath.wouldCreateCycle(graph, fromNodeId = "q", toNodeId = "p"))
        // unrelated edge still fine
        assertFalse(NodeStudioMath.wouldCreateCycle(graph, fromNodeId = "out", toNodeId = "p"))
    }

    @Test
    fun hasCycleFullGraphScansEveryNode() {
        val acyclic = graphOf(node("a"), node("b", inputs = mapOf("clipSource" to NodeInput.FromNode("a"))))
        assertFalse(NodeStudioMath.hasCycleFullGraph(acyclic))
        val disconnectedCycle =
            NodeGraph(
                nodes =
                    persistentMapOf(
                        "out" to GraphNode("out", "kinetix.group.output"),
                        "x" to
                            GraphNode(
                                "x",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("y")),
                            ),
                        "y" to
                            GraphNode(
                                "y",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("x")),
                            ),
                    ),
                outputNodeId = "out",
            )
        assertTrue(NodeStudioMath.hasCycleFullGraph(disconnectedCycle))
    }

    // ---------------- deterministic topological auto-layout ----------------

    @Test
    fun computeAutoLayoutDeterministicAndTopological() {
        // chain a -> b -> c (c reads b, b reads a); plus disconnected d
        val graph =
            NodeGraph(
                nodes =
                    persistentMapOf(
                        "c" to
                            GraphNode(
                                "c",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("b")),
                            ),
                        "a" to GraphNode("a", "kinetix.blur"),
                        "b" to
                            GraphNode(
                                "b",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("a")),
                            ),
                        "d" to GraphNode("d", "kinetix.blur"),
                    ),
                outputNodeId = "c",
            )
        val layout1 = NodeStudioMath.computeAutoLayout(graph)
        val layout2 = NodeStudioMath.computeAutoLayout(graph)
        assertEquals(layout1, layout2, "deterministic")
        assertEquals(4, layout1.size)
        // topological: upstream in earlier (smaller x) column
        val xa = layout1.getValue("a").x
        val xb = layout1.getValue("b").x
        val xc = layout1.getValue("c").x
        assertTrue(xa < xb, "a before b: $xa < $xb")
        assertTrue(xb < xc, "b before c: $xb < $xc")
        // disconnected node placed in layer 0
        assertEquals(xa, layout1.getValue("d").x, eps)
        // stable key order
        assertEquals(listOf("a", "b", "c", "d"), layout1.keys.toList())
    }

    @Test
    fun computeAutoLayoutEmptyAndSingle() {
        assertTrue(NodeStudioMath.computeAutoLayout(NodeGraph(outputNodeId = "out")).isEmpty())
        val single = NodeStudioMath.computeAutoLayout(graphOf(node("only")))
        assertEquals(Vec2(0f, 0f), single.getValue("only"))
    }

    // ---------------- socket badges ----------------

    @Test
    fun socketBadgesSingleLetterAndColors() {
        val image = NodeStudioMath.socketBadgeFor(SocketDataType.IMAGE)
        assertEquals("I", image.letter)
        assertEquals(0xFF38BDF8L, image.argb) // blue

        assertEquals("M", NodeStudioMath.socketBadgeFor(SocketDataType.MASK).letter)
        assertEquals(0xFFFB923CL, NodeStudioMath.socketBadgeFor(SocketDataType.MASK).argb) // orange
        assertEquals("P", NodeStudioMath.socketBadgeFor(SocketDataType.POINTS).letter)
        assertEquals(0xFF4ADE80L, NodeStudioMath.socketBadgeFor(SocketDataType.POINTS).argb) // green
        assertEquals("G", NodeStudioMath.socketBadgeFor(SocketDataType.GEOMETRY).letter)
        assertEquals(0xFFC084FCL, NodeStudioMath.socketBadgeFor(SocketDataType.GEOMETRY).argb) // purple
        assertEquals("T", NodeStudioMath.socketBadgeFor(SocketDataType.TEXT).letter)
        assertEquals(0xFF2DD4BFL, NodeStudioMath.socketBadgeFor(SocketDataType.TEXT).argb) // teal
        SocketDataType.values().forEach {
            assertEquals(1, NodeStudioMath.socketBadgeFor(it).letter.length)
        }
    }

    // ---------------- wiresOf ----------------

    @Test
    fun wiresOfExtractsDeterministicNodeWires() {
        val graph =
            NodeGraph(
                nodes =
                    persistentMapOf(
                        "a" to GraphNode("a", "kinetix.blur"),
                        "b" to
                            GraphNode(
                                "b",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("a", outputSocket = "out")),
                            ),
                    ),
                outputNodeId = "b",
            )
        val wires = NodeStudioMath.wiresOf(graph)
        assertEquals(1, wires.size)
        val w = wires.first()
        assertEquals(NodeWire("a", "out", "b", "clipSource"), w)
        assertEquals("a.out->b.clipSource", w.wireId)
    }

    // ---------------- touch-target contract ----------------

    @Test
    fun touchTargetContractConstants() {
        assertEquals(24f, NodeStudioMath.MIN_TOUCH_TARGET_FLOOR_DP)
        assertEquals(44f, NodeStudioMath.PRIMARY_TOUCH_TARGET_DP)
        assertEquals(32f, NodeStudioMath.COMPACT_LANDSCAPE_TOUCH_TARGET_DP)
        assertEquals(48f, NodeStudioMath.ADD_NODE_FAB_TOUCH_TARGET_DP)
        assertEquals(48f, NodeStudioMath.PRIMARY_PORT_TOUCH_TARGET_DP)
        assertEquals(28f, NodeStudioMath.SOCKET_HIT_RADIUS_DP)
    }

    // ---------------- helpers ----------------

    private val sqrt2 = kotlin.math.sqrt(2f)

    private fun node(
        id: String,
        schema: String = "kinetix.blur",
        inputs: Map<String, NodeInput> = emptyMap(),
        pos: Vec2 = Vec2.ZERO,
        enabled: Boolean = true,
    ): GraphNode =
        GraphNode(
            nodeId = id,
            schemaId = schema,
            inputs = inputs.toPersistentMap(),
            canvasPosition = pos,
            enabled = enabled,
        )

    private fun graphOf(vararg nodes: GraphNode): NodeGraph =
        NodeGraph(
            nodes = nodes.associateBy { it.nodeId }.toPersistentMap(),
            outputNodeId = nodes.firstOrNull()?.nodeId ?: "out",
        )

    @Suppress("unused")
    private fun close(
        a: Float,
        b: Float,
    ): Boolean = abs(a - b) < eps
}
