package com.kinetix3d.render

import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.ParamChannelSource
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.TransientMutationManager
import com.kinetix3d.model.TransientOverrideMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DagParamOverrideTest {
    @Test
    fun overrideTakesPrecedenceOverCurveValueAndDefault() {
        val curve =
            KeyframeCurve(
                keyframes =
                    listOf(
                        Keyframe(timeUs = 0L, value = 10f),
                        Keyframe(timeUs = 1_000_000L, value = 20f),
                    ),
            )
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 5f, curve = curve),
                    ),
            )
        val graph = graphWith(node)
        val overrides = overridesOf(OverrideKey("n1", "radius") to 99f)

        val resolved =
            DagParamResolver.resolve(
                graph = graph,
                nodeId = "n1",
                key = "radius",
                fallback = 0f,
                ptsUs = 500_000L,
                overrides = overrides,
            )

        assertEquals(99f, resolved)
    }

    @Test
    fun paramYReadsIndependentOverrideKey() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.corner-pin",
                params =
                    persistentMapOf(
                        "topLeft" to ParamChannel(value = 1f, valueY = 2f),
                    ),
            )
        val graph = graphWith(node)
        val overrides =
            overridesOf(
                OverrideKey("n1", "topLeft") to 7f,
                OverrideKey("n1", "topLeft.y") to 8f,
            )

        val x = DagParamResolver.resolve(graph, "n1", "topLeft", fallback = 0f, ptsUs = 0L, overrides = overrides)
        val y = DagParamResolver.resolveY(graph, "n1", "topLeft", fallback = 0f, ptsUs = 0L, overrides = overrides)

        assertEquals(7f, x)
        assertEquals(8f, y)
    }

    @Test
    fun curveSourceEvaluatesAndStaticFallsBackToValue() {
        val curve =
            KeyframeCurve(
                keyframes =
                    listOf(
                        Keyframe(timeUs = 0L, value = 0f),
                        Keyframe(timeUs = 1_000_000L, value = 10f),
                    ),
            )
        val curveNode =
            GraphNode(
                nodeId = "curveNode",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel(value = 3f, curve = curve)),
            )
        val staticNode =
            GraphNode(
                nodeId = "staticNode",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel(value = 3f, curve = null)),
            )
        val graph = graphWith(curveNode, staticNode)

        assertEquals(ParamChannelSource.CURVE, curveNode.params.getValue("radius").source())
        assertEquals(ParamChannelSource.STATIC, staticNode.params.getValue("radius").source())

        val curved = DagParamResolver.resolve(graph, "curveNode", "radius", fallback = 0f, ptsUs = 500_000L)
        val staticValue = DagParamResolver.resolve(graph, "staticNode", "radius", fallback = 0f, ptsUs = 500_000L)

        assertEquals(5f, curved)
        assertEquals(3f, staticValue)
    }

    @Test
    fun targetPolygonIdLiteralResolvesAgainstPolygons() {
        val node =
            GraphNode(
                nodeId = "polyNode",
                schemaId = "kinetix.polygon",
                inputs = persistentMapOf("targetPolygonId" to NodeInput.Literal("p1")),
            )
        val shape = PolygonShape(polygonId = "p1", name = "P1")
        val polygons = mapOf("p1" to shape)

        val resolved = DagParamResolver.resolveTargetPolygon(node, polygons)
        val missing = DagParamResolver.resolveTargetPolygon(node, emptyMap())

        assertEquals("p1", DagParamResolver.resolveTargetPolygonId(node))
        assertEquals(shape, resolved)
        assertNull(missing)
    }

    private fun graphWith(vararg nodes: GraphNode): NodeGraph {
        val entries = linkedMapOf<String, GraphNode>()
        entries[NodeSchemaIds.GROUP_INPUT] = GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)
        nodes.forEach { entries[it.nodeId] = it }
        val last = nodes.lastOrNull()?.nodeId ?: NodeSchemaIds.GROUP_INPUT
        entries[NodeSchemaIds.GROUP_OUTPUT] =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(last)),
            )
        return NodeGraph(nodes = entries.toPersistentHashMap())
    }

    private fun overridesOf(vararg pairs: Pair<OverrideKey, Float>): TransientOverrideMap {
        val mgr = TransientMutationManager()
        pairs.forEach { (k, v) -> mgr.set(k, v) }
        return mgr.snapshot()
    }
}
