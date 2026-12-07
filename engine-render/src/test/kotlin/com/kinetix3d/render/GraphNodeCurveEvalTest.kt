package com.kinetix3d.render

import com.kinetix3d.model.Easing
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.TransientMutationManager
import com.kinetix3d.model.TransientOverrideMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GraphNodeCurveEvalTest {
    private fun graphWithCurve(): NodeGraph {
        // Ease-in-out curve 0 -> 10 over 1s: nonlinear at both quarters.
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)),
                    Keyframe(1_000_000L, 10f, Easing.Linear),
                ),
            )
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel(value = 3f, curve = curve)),
            )
        val entries = linkedMapOf<String, GraphNode>()
        entries[NodeSchemaIds.GROUP_INPUT] = GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)
        entries[node.nodeId] = node
        entries[NodeSchemaIds.GROUP_OUTPUT] =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(node.nodeId)),
            )
        return NodeGraph(nodes = entries.toPersistentHashMap())
    }

    @Test
    fun paramCurveEvaluatesNonlinearlyAcrossPts() {
        val graph = graphWithCurve()
        val atQuarter = DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 250_000L)
        val atThreeQuarter =
            DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 750_000L)
        val atMid = DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 500_000L)

        // Linear interpolation would give exactly 2.5 / 7.5; ease-in-out lags
        // early and leads late, so the resolved values must differ from linear.
        assertTrue(atQuarter < 2.5f, "quarter $atQuarter should lag linear 2.5")
        assertTrue(atThreeQuarter > 7.5f, "three-quarter $atThreeQuarter should lead linear 7.5")
        assertEquals(5f, atMid, 1e-3f)
        assertTrue(atQuarter < atMid && atMid < atThreeQuarter)
    }

    @Test
    fun transientOverrideTakesPrecedenceOverCurveDuringLiveDrag() {
        val graph = graphWithCurve()
        val manager = TransientMutationManager()
        manager.set(OverrideKey("n1", "radius"), 99f)
        val overrides: TransientOverrideMap = manager.snapshot()

        val resolved =
            DagParamResolver.resolve(
                graph,
                "n1",
                "radius",
                fallback = 0f,
                ptsUs = 250_000L,
                overrides = overrides,
            )
        assertEquals(99f, resolved)
        // Without the override the same timestamp resolves from the curve.
        val curved = DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 250_000L)
        assertEquals(99f, resolved)
        assertTrue(curved < 2.5f, "curve value $curved should not be the override")
    }
}
