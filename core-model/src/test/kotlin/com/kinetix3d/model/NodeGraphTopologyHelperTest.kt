package com.kinetix3d.model

import kotlinx.collections.immutable.persistentMapOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NodeGraphTopologyHelperTest {
    private fun node(
        id: String,
        schema: String,
        vararg inputs: Pair<String, String>,
        pos: Vec2 = Vec2.ZERO,
    ): GraphNode =
        GraphNode(
            nodeId = id,
            schemaId = schema,
            inputs =
                persistentMapOf(
                    *inputs.map { (socket, upstream) -> socket to NodeInput.FromNode(upstream) }.toTypedArray(),
                ),
            canvasPosition = pos,
        )

    private fun chainGraph(): NodeGraph =
        NodeGraph(
            nodes =
                persistentMapOf(
                    NodeSchemaIds.GROUP_INPUT to
                        node(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT, pos = Vec2(0f, 0f)),
                    "a" to
                        node(
                            "a",
                            "kinetix.blur",
                            "clipSource" to NodeSchemaIds.GROUP_INPUT,
                            pos = Vec2(280f * 2f, 0f),
                        ),
                    "b" to node("b", "kinetix.glow", "clipSource" to "a", pos = Vec2(560f * 2f, 0f)),
                    NodeSchemaIds.GROUP_OUTPUT to
                        node(
                            NodeSchemaIds.GROUP_OUTPUT,
                            NodeSchemaIds.GROUP_OUTPUT,
                            "clipSource" to "b",
                            pos = Vec2(840f * 2f, 0f),
                        ),
                ),
        )

    private fun upstreamId(
        graph: NodeGraph,
        nodeId: String,
        socket: String = "clipSource",
    ): String? = (graph.nodes[nodeId]?.inputs?.get(socket) as? NodeInput.FromNode)?.nodeId

    @Test
    fun `insertOperatorAutoSplice wires upstream newnode downstream`() {
        val g = NodeGraphTopologyHelper.insertOperatorAutoSplice(chainGraph(), "kinetix.warp", null, "w1")
        // Case B (no anchor): splice between the GROUP_OUTPUT tail (b) and GROUP_OUTPUT.
        assertEquals("b", upstreamId(g, "w1"))
        assertEquals("w1", upstreamId(g, NodeSchemaIds.GROUP_OUTPUT))
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(g))
        assertIs<TopoSortResult.Success>(g.topoSort())
    }

    @Test
    fun `five sequential inserts never overlap at pixel scale`() {
        var g = chainGraph()
        val density = NodeGraphTopologyHelper.DEFAULT_WORLD_DENSITY_PX
        val ids = (1..5).map { "n$it" }
        for (id in ids) {
            g = NodeGraphTopologyHelper.insertOperatorAutoSplice(g, "kinetix.blur", null, id, densityPx = density)
        }
        val inserted = ids.map { g.nodes.getValue(it).canvasPosition }
        // Every pair of inserted nodes must be separated beyond collision thresholds
        // (or the output shift preserved separations against pre-existing nodes).
        for (i in inserted.indices) {
            for (j in i + 1 until inserted.lastIndex + 1) {
                val a = inserted[i]
                val b = inserted[j]
                assertTrue(
                    abs(a.x - b.x) >= 240f * density || abs(a.y - b.y) >= 120f * density,
                    "inserted $i/$j collide: $a vs $b",
                )
            }
        }
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(g))
        assertIs<TopoSortResult.Success>(g.topoSort())
    }

    @Test
    fun `insert with anchor splices after the anchor`() {
        val g =
            NodeGraphTopologyHelper.insertOperatorAutoSplice(
                chainGraph(),
                "kinetix.glitch",
                "rgb_split",
                "gl1",
                anchorNodeId = "a",
            )
        assertEquals("a", upstreamId(g, "gl1"))
        assertEquals("gl1", upstreamId(g, "b"))
        assertEquals("rgb_split", g.nodes.getValue("gl1").modeId)
    }

    @Test
    fun `insert into passthrough graph wires group input to output`() {
        val g = NodeGraphTopologyHelper.insertOperatorAutoSplice(NodeGraph.passthrough(), "kinetix.blur", null, "x1")
        assertEquals(NodeSchemaIds.GROUP_INPUT, upstreamId(g, "x1"))
        assertEquals("x1", upstreamId(g, NodeSchemaIds.GROUP_OUTPUT))
    }

    @Test
    fun `spliceNodePreservingUpstream preserves A S B and position`() {
        val base = chainGraph()
        val withFree =
            base.copy(
                nodes =
                    base.nodes.putting(
                        "s",
                        node("s", "kinetix.vectorify", pos = Vec2(10f, 10f)),
                    ),
            )
        val drop = Vec2(999f, 777f)
        val g =
            NodeGraphTopologyHelper.spliceNodePreservingUpstream(
                withFree,
                toNodeId = "b",
                toSocket = "clipSource",
                nodeId = "s",
                newPosition = drop,
            )
        assertEquals("a", upstreamId(g, "s"))
        assertEquals("s", upstreamId(g, "b"))
        assertEquals(drop, g.nodes.getValue("s").canvasPosition)
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(g))
    }

    @Test
    fun `wouldCreateCycle rejects back edges and self loops`() {
        val g = chainGraph()
        assertTrue(NodeGraphTopologyHelper.wouldCreateCycle(g, "b", "a"))
        assertTrue(NodeGraphTopologyHelper.wouldCreateCycle(g, "a", "a"))
        assertFalse(NodeGraphTopologyHelper.wouldCreateCycle(g, "a", "b"))
    }

    @Test
    fun `hasAnyCycle detects disconnected cycle`() {
        val base = chainGraph()
        val cyclic =
            base.copy(
                nodes =
                    base.nodes
                        .putting("x", node("x", "kinetix.blur", "clipSource" to "y"))
                        .putting("y", node("y", "kinetix.glow", "clipSource" to "x")),
            )
        assertTrue(NodeGraphTopologyHelper.hasAnyCycle(cyclic))
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(base))
    }

    @Test
    fun `deleteNodeWithRewire reconnects A to B`() {
        val g = NodeGraphTopologyHelper.deleteNodeWithRewire(chainGraph(), "a")
        assertEquals(NodeSchemaIds.GROUP_INPUT, upstreamId(g, "b"))
        assertTrue("a" !in g.nodes)
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(g))
        // Group nodes are indestructible.
        val intact = NodeGraphTopologyHelper.deleteNodeWithRewire(chainGraph(), NodeSchemaIds.GROUP_INPUT)
        assertTrue(NodeSchemaIds.GROUP_INPUT in intact.nodes)
    }

    @Test
    fun `orderedEffectChain returns topo order without group nodes`() {
        val chain = NodeGraphTopologyHelper.orderedEffectChain(chainGraph())
        assertEquals(listOf("a", "b"), chain.map { it.nodeId })
    }

    @Test
    fun `reorderEffectInChain swaps linear neighbours and x positions`() {
        val g = NodeGraphTopologyHelper.reorderEffectInChain(chainGraph(), "a", 1)
        assertEquals(listOf("b", "a"), NodeGraphTopologyHelper.orderedEffectChain(g).map { it.nodeId })
        assertEquals(NodeSchemaIds.GROUP_INPUT, upstreamId(g, "b"))
        assertEquals("b", upstreamId(g, "a"))
        assertEquals("a", upstreamId(g, NodeSchemaIds.GROUP_OUTPUT))
        assertEquals(
            560f * 2f,
            g.nodes
                .getValue("a")
                .canvasPosition.x,
        )
        assertEquals(
            280f * 2f,
            g.nodes
                .getValue("b")
                .canvasPosition.x,
        )
    }

    @Test
    fun `reorder leaves branched graphs untouched`() {
        val base = chainGraph()
        val branched =
            base.copy(
                nodes =
                    base.nodes.putting(
                        "c",
                        node("c", "kinetix.composite", "base" to "a", "overlay" to "b"),
                    ),
            )
        // b consumes a on clipSource, so a/b are still linear neighbours; use delta 0-like
        // invalid move plus a non-neighbour to assert no mutation occurs.
        assertEquals(branched, NodeGraphTopologyHelper.reorderEffectInChain(branched, "c", 1))
        assertEquals(branched, NodeGraphTopologyHelper.reorderEffectInChain(branched, "a", 5))
    }
}
