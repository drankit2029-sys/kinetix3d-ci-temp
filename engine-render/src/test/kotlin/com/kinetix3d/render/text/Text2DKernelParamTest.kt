package com.kinetix3d.render.text

import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.TextRangeMode
import com.kinetix3d.model.TextSource
import com.kinetix3d.model.TransientOverrideMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlin.test.Test
import kotlin.test.assertEquals

class Text2DKernelParamTest {
    private fun graphWith(params: Map<String, ParamChannel> = emptyMap()): Pair<NodeGraph, String> {
        val nodeId = "text2d_0"
        val graph =
            NodeGraph(
                nodes =
                    persistentMapOf(
                        NodeSchemaIds.GROUP_INPUT to
                            GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT),
                        nodeId to
                            GraphNode(
                                nodeId = nodeId,
                                schemaId = "kinetix.text2d",
                                params = params.toPersistentMap(),
                            ),
                        NodeSchemaIds.GROUP_OUTPUT to
                            GraphNode(NodeSchemaIds.GROUP_OUTPUT, NodeSchemaIds.GROUP_OUTPUT),
                    ),
            )
        return graph to nodeId
    }

    private val source =
        TextSource(
            text = "Title",
            fontSizeSp = 72f,
            rangeStart = 0.2f,
            rangeEnd = 0.8f,
            rangeMode = TextRangeMode.WORD,
        )

    @Test
    fun `static TextSource wins over catalog defaults when no params exist`() {
        val (graph, nodeId) = graphWith()
        val p = Text2DKernel.resolveTextParams(graph, nodeId, source, ptsUs = 0L)
        assertEquals(72f, p.fontSizeSp)
        assertEquals(0.2f, p.selectorStart)
        assertEquals(0.8f, p.selectorEnd)
        assertEquals(TextRangeMode.WORD, p.rangeMode)
    }

    @Test
    fun `explicit node param overrides static TextSource`() {
        val (graph, nodeId) = graphWith(mapOf("fontSizeSp" to ParamChannel.constant(90f)))
        val p = Text2DKernel.resolveTextParams(graph, nodeId, source, ptsUs = 0L)
        assertEquals(90f, p.fontSizeSp)
        assertEquals(0.2f, p.selectorStart)
    }

    @Test
    fun `transient override overrides static TextSource`() {
        val (graph, nodeId) = graphWith()
        val overrides =
            TransientOverrideMap.of(mapOf(OverrideKey(nodeId, "fontSizeSp") to 33f))
        val p = Text2DKernel.resolveTextParams(graph, nodeId, source, ptsUs = 0L, overrides = overrides)
        assertEquals(33f, p.fontSizeSp)
    }

    @Test
    fun `keyframed node param evaluates through DagParamResolver`() {
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 10f),
                    Keyframe(1_000_000L, 20f),
                ),
            )
        val (graph, nodeId) = graphWith(mapOf("fontSizeSp" to ParamChannel(curve = curve)))
        val p = Text2DKernel.resolveTextParams(graph, nodeId, source, ptsUs = 500_000L)
        assertEquals(15f, p.fontSizeSp)
    }
}
