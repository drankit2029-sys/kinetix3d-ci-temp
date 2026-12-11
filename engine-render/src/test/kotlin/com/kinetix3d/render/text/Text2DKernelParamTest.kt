package com.kinetix3d.render.text

import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.TextAlignment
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

    @Test
    fun `pixel to ndc scale is independent of font size`() {
        // A7.1 regression: the old code used fontSizePx/(height/2), double-applying
        // the font size and pushing every glyph quad off-screen.
        assertEquals(2f / 540f, Text2DKernel.ndcScaleForHeight(540))
        assertEquals(2f / 1080f, Text2DKernel.ndcScaleForHeight(1080))
        assertEquals(2f, Text2DKernel.ndcScaleForHeight(1))
    }

    @Test
    fun `horizontal alignment maps into unit space`() {
        assertEquals(0f, Text2DKernel.alignedX(TextAlignment.LEFT, 0.4f), 1e-6f)
        assertEquals(0.3f, Text2DKernel.alignedX(TextAlignment.CENTER, 0.4f), 1e-6f)
        assertEquals(0.6f, Text2DKernel.alignedX(TextAlignment.RIGHT, 0.4f), 1e-6f)
    }

    @Test
    fun `text block is vertically centered`() {
        assertEquals(0.5f, Text2DKernel.centeredBlockTop(1, 0f), 1e-6f)
        assertEquals(0.35f, Text2DKernel.centeredBlockTop(1, 0.3f), 1e-6f)
        assertEquals(0.2f, Text2DKernel.centeredBlockTop(2, 0.3f), 1e-6f)
    }
}
