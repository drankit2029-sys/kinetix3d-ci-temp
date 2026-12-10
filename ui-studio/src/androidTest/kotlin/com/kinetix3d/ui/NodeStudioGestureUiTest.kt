package com.kinetix3d.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeGraphTopologyHelper
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.Vec2
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NodeStudioGestureUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun node(
        id: String,
        schema: String,
        vararg inputs: Pair<String, String>,
        pos: Vec2,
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

    private fun testGraph(): NodeGraph =
        NodeGraph(
            nodes =
                persistentMapOf(
                    NodeSchemaIds.GROUP_INPUT to
                        node(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT, pos = Vec2(-500f, 100f)),
                    "a" to node("a", "kinetix.blur", "clipSource" to NodeSchemaIds.GROUP_INPUT, pos = Vec2(100f, 100f)),
                    "b" to node("b", "kinetix.glow", "clipSource" to "a", pos = Vec2(700f, 100f)),
                    "s" to node("s", "kinetix.vectorify", pos = Vec2(100f, 420f)),
                    NodeSchemaIds.GROUP_OUTPUT to
                        node(
                            NodeSchemaIds.GROUP_OUTPUT,
                            NodeSchemaIds.GROUP_OUTPUT,
                            "clipSource" to "b",
                            pos = Vec2(1300f, 100f),
                        ),
                ),
        )

    private class Harness(
        var graph: NodeGraph,
    ) {
        var inspected: String? = null
        var splicedWithMove = false
    }

    private fun hostGraph(harness: Harness) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                NodeStudioCanvas(
                    graph = harness.graph,
                    modifier = Modifier.size(1000.dp, 420.dp),
                    selectedNodeId = null,
                    layoutMode = StudioLayoutMode.EXPANDED_DESKTOP,
                    onSelectNode = {},
                    onConnectNodes = { from, fromSock, to, toSock ->
                        val target = harness.graph.nodes[to] ?: return@NodeStudioCanvas
                        val candidate =
                            harness.graph.copy(
                                nodes =
                                    harness.graph.nodes.put(
                                        to,
                                        target.copy(
                                            inputs =
                                                target.inputs.put(
                                                    toSock,
                                                    NodeInput.FromNode(from, fromSock),
                                                ),
                                        ),
                                    ),
                            )
                        if (!NodeGraphTopologyHelper.hasAnyCycle(candidate)) {
                            harness.graph = candidate
                        }
                    },
                    onSpliceNode = { wire, nodeId ->
                        harness.graph =
                            NodeGraphTopologyHelper.spliceNodePreservingUpstream(
                                harness.graph,
                                wire.toNodeId,
                                wire.toSocket,
                                nodeId,
                            )
                    },
                    onSpliceAndMoveNode = { nodeId, wire, pos ->
                        harness.splicedWithMove = true
                        harness.graph =
                            NodeGraphTopologyHelper.spliceNodePreservingUpstream(
                                harness.graph,
                                wire.toNodeId,
                                wire.toSocket,
                                nodeId,
                                newPosition = pos,
                            )
                    },
                    onInspectNode = { harness.inspected = it },
                    onDeleteNode = {},
                    onNodeMoved = { nodeId, pos ->
                        val node = harness.graph.nodes[nodeId] ?: return@NodeStudioCanvas
                        harness.graph =
                            harness.graph.copy(
                                nodes = harness.graph.nodes.put(nodeId, node.copy(canvasPosition = pos)),
                            )
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun upstreamId(
        graph: NodeGraph,
        nodeId: String,
    ): String? = (graph.nodes[nodeId]?.inputs?.get("clipSource") as? NodeInput.FromNode)?.nodeId

    @Test
    fun dragUnconnectedNodeOntoWireSplicesPreservingUpstream() {
        val harness = Harness(testGraph())
        hostGraph(harness)
        // Node S center (~320, 520) -> wire midpoint between A(out) and B(in) (~620, 210).
        composeRule.onNodeWithContentDescription("Node Studio canvas").performTouchInput {
            down(Offset(320f, 520f))
            moveBy(Offset(620f - 320f, 210f - 520f))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("splice+move callback not fired", harness.splicedWithMove)
        assertEquals("a", upstreamId(harness.graph, "s"))
        assertEquals("s", upstreamId(harness.graph, "b"))
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(harness.graph))
    }

    @Test
    fun cleanTapUpFiresInspect() {
        val harness = Harness(testGraph())
        hostGraph(harness)
        // Tap inside node A (no drag beyond touch slop).
        composeRule.onNodeWithContentDescription("Node Studio canvas").performTouchInput {
            down(Offset(300f, 180f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("a", harness.inspected)
    }

    @Test
    fun cycleWireDragIsRejected() {
        val harness = Harness(testGraph())
        hostGraph(harness)
        // Drag B's output socket (~1140, 210) back onto A's input socket (~100, 210).
        composeRule.onNodeWithContentDescription("Node Studio canvas").performTouchInput {
            down(Offset(1140f, 210f))
            moveBy(Offset(100f - 1140f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(NodeSchemaIds.GROUP_INPUT, upstreamId(harness.graph, "a"))
        assertFalse(NodeGraphTopologyHelper.hasAnyCycle(harness.graph))
    }

    @Test
    fun addNodeFabOpensViaClick() {
        val harness = Harness(testGraph())
        hostGraph(harness)
        // FAB exists and is clickable (host wiring exercised in app-level flows).
        composeRule.onNodeWithContentDescription("Add Node").performClick()
        composeRule.waitForIdle()
    }
}
