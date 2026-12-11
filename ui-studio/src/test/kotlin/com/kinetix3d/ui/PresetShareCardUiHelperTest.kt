/*
 * Kinetix3D Studio — :ui-studio
 * Pure-JVM tests for Phase 7B preset share card UI helper (no Compose runtime).
 */

package com.kinetix3d.ui

import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.PresetShareCardCodec
import com.kinetix3d.model.PresetShareCardPayload
import com.kinetix3d.model.TopoSortResult
import com.kinetix3d.model.Vec2
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PresetShareCardUiHelperTest {
    private fun sampleGraph(): NodeGraph {
        val blurId = "blur_node"
        val glowId = "glow_node"
        return NodeGraph(
            nodes =
                persistentMapOf(
                    NodeSchemaIds.GROUP_INPUT to
                        GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT),
                    blurId to
                        GraphNode(
                            nodeId = blurId,
                            schemaId = "kinetix.blur",
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT)),
                            modeId = "gaussian",
                            params = persistentMapOf("radius" to ParamChannel.constant(0.02f)),
                        ),
                    glowId to
                        GraphNode(
                            nodeId = glowId,
                            schemaId = "kinetix.glow",
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode(blurId)),
                            params = persistentMapOf("intensity" to ParamChannel.constant(0.75f)),
                        ),
                    NodeSchemaIds.GROUP_OUTPUT to
                        GraphNode(
                            nodeId = NodeSchemaIds.GROUP_OUTPUT,
                            schemaId = NodeSchemaIds.GROUP_OUTPUT,
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode(glowId)),
                        ),
                ),
        )
    }

    @Test
    fun `normalizeHandle matches codec sanitizeHandle`() {
        assertEquals("@ankit", PresetShareCardUiHelper.normalizeHandle("ankit"))
        assertEquals("@ankit", PresetShareCardUiHelper.normalizeHandle("@ankit"))
        val inputs = listOf("", "   ", "!!!", " ankit ", "@Ankit_09-x.y", "a b", "@@bob", "x".repeat(40))
        inputs.forEach { raw ->
            assertEquals(PresetShareCardCodec.sanitizeHandle(raw), PresetShareCardUiHelper.normalizeHandle(raw))
        }
        assertEquals("", PresetShareCardUiHelper.normalizeHandle(""))
        assertEquals("", PresetShareCardUiHelper.normalizeHandle("!!! ???"))
    }

    @Test
    fun `buildShareCard produces ready https link within payload budget`() {
        val state =
            PresetShareCardUiHelper.buildShareCard(
                title = "Neon Nights",
                creatorHandle = "ankit",
                graph = sampleGraph(),
                remixedFrom = "bob",
            )
        val ready = assertIs<PresetEncodeState.Ready>(state)
        assertTrue(ready.shareUrl.startsWith("https://kx3d.app/p/v1/"))
        assertTrue(ready.payloadBytes <= 600, "payloadBytes=${ready.payloadBytes}")
        assertTrue(ready.payloadBytes <= PresetShareCardCodec.MAX_PAYLOAD_BYTES)
        assertEquals("Neon Nights", ready.payload.title)
        assertEquals("@ankit", ready.payload.creatorHandle)
        assertEquals("@bob", ready.payload.remixedFrom)
        assertEquals(2, ready.payload.nodes.size)
        assertTrue(ready.breakdownText.contains("Neon Nights"))
        assertTrue(ready.breakdownText.contains("@ankit"))
        assertTrue(ready.breakdownText.contains("@bob"))
        assertTrue(ready.breakdownText.contains("Blur"))
        assertTrue(ready.breakdownText.contains("Glow"))
    }

    @Test
    fun `buildShareCard supports app scheme and reports errors`() {
        val appState =
            PresetShareCardUiHelper.buildShareCard(
                title = "Neon Nights",
                creatorHandle = "@ankit",
                graph = sampleGraph(),
                useAppScheme = true,
            )
        val ready = assertIs<PresetEncodeState.Ready>(appState)
        assertTrue(ready.shareUrl.startsWith("kinetix3d://p/v1/"))

        assertIs<PresetEncodeState.Error>(
            PresetShareCardUiHelper.buildShareCard(title = " ", creatorHandle = "ankit", graph = sampleGraph()),
        )
        assertIs<PresetEncodeState.Error>(
            PresetShareCardUiHelper.buildShareCard(title = "T", creatorHandle = " ", graph = sampleGraph()),
        )
        assertIs<PresetEncodeState.Error>(
            PresetShareCardUiHelper.buildShareCard(
                title = "T",
                creatorHandle = "ankit",
                graph = NodeGraph.passthrough(),
            ),
        )
    }

    @Test
    fun `parseImportInput round trips share url`() {
        val ready =
            assertIs<PresetEncodeState.Ready>(
                PresetShareCardUiHelper.buildShareCard(
                    title = "Neon Nights",
                    creatorHandle = "ankit",
                    graph = sampleGraph(),
                    remixedFrom = "bob",
                ),
            )
        val preview = assertIs<PresetDecodeState.Preview>(PresetShareCardUiHelper.parseImportInput(ready.shareUrl))
        assertEquals("Neon Nights", preview.payload.title)
        assertEquals("@ankit", preview.payload.creatorHandle)
        assertEquals("@bob", preview.payload.remixedFrom)
        assertEquals(2, preview.payload.nodes.size)
        assertTrue(preview.summaryLines.any { it.contains("Neon Nights") })
        assertTrue(preview.summaryLines.any { it.contains("@ankit") })
        assertTrue(preview.summaryLines.any { it.contains("Remixed from @bob") })
        assertTrue(preview.summaryLines.any { it.contains("Nodes: 2") })
        assertTrue(preview.summaryLines.any { it.contains("Blur") && it.contains("Glow") })

        val appLink =
            assertIs<PresetEncodeState.Ready>(
                PresetShareCardUiHelper.buildShareCard(
                    title = "Neon Nights",
                    creatorHandle = "ankit",
                    graph = sampleGraph(),
                    useAppScheme = true,
                ),
            ).shareUrl
        assertIs<PresetDecodeState.Preview>(PresetShareCardUiHelper.parseImportInput("  $appLink  "))
    }

    @Test
    fun `parseImportInput blank is idle and invalid is error`() {
        assertEquals(PresetDecodeState.Idle, PresetShareCardUiHelper.parseImportInput(""))
        assertEquals(PresetDecodeState.Idle, PresetShareCardUiHelper.parseImportInput("   "))
        assertIs<PresetDecodeState.Error>(PresetShareCardUiHelper.parseImportInput("not a preset link"))
        assertIs<PresetDecodeState.Error>(
            PresetShareCardUiHelper.parseImportInput("https://kx3d.app/p/v1/!!!invalid!!!"),
        )
        val ready =
            assertIs<PresetEncodeState.Ready>(
                PresetShareCardUiHelper.buildShareCard(
                    title = "Neon Nights",
                    creatorHandle = "ankit",
                    graph = sampleGraph(),
                ),
            )
        val tampered = ready.shareUrl.dropLast(4) + "!!!!"
        assertIs<PresetDecodeState.Error>(PresetShareCardUiHelper.parseImportInput(tampered))
    }

    @Test
    fun `toNodeGraph chains group input through nodes to group output`() {
        val payload =
            assertIs<PresetEncodeState.Ready>(
                PresetShareCardUiHelper.buildShareCard(
                    title = "Neon Nights",
                    creatorHandle = "ankit",
                    graph = sampleGraph(),
                    remixedFrom = "bob",
                ),
            ).payload
        val graph = PresetShareCardUiHelper.toNodeGraph(payload)

        assertEquals(NodeSchemaIds.GROUP_OUTPUT, graph.outputNodeId)
        val input = graph.nodes.getValue(NodeSchemaIds.GROUP_INPUT)
        assertEquals(NodeSchemaIds.GROUP_INPUT, input.schemaId)

        val first = graph.nodes.getValue("preset_node_0")
        assertEquals("kinetix.blur", first.schemaId)
        assertEquals("gaussian", first.modeId)
        assertEquals(ParamChannel.constant(0.02f), first.params.getValue("radius"))
        assertEquals(
            NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT),
            first.inputs.getValue("clipSource"),
        )
        assertTrue(first.enabled)
        assertEquals(Vec2(x = 735f, y = 0f), first.canvasPosition)

        val second = graph.nodes.getValue("preset_node_1")
        assertEquals("kinetix.glow", second.schemaId)
        assertEquals(ParamChannel.constant(0.75f), second.params.getValue("intensity"))
        assertEquals(NodeInput.FromNode("preset_node_0"), second.inputs.getValue("clipSource"))
        assertEquals(Vec2(x = 1470f, y = 0f), second.canvasPosition)

        val output = graph.nodes.getValue(NodeSchemaIds.GROUP_OUTPUT)
        assertEquals(NodeSchemaIds.GROUP_OUTPUT, output.schemaId)
        assertEquals(NodeInput.FromNode("preset_node_1"), output.inputs.getValue("clipSource"))
        assertEquals(Vec2(x = 2205f, y = 0f), output.canvasPosition)

        assertIs<TopoSortResult.Success>(graph.topoSort())
    }

    @Test
    fun `toNodeGraph handles empty node list as passthrough`() {
        val payload =
            PresetShareCardPayload(
                title = "Empty",
                creatorHandle = "@ankit",
                nodes = emptyList(),
            )
        val graph = PresetShareCardUiHelper.toNodeGraph(payload)
        val outputInput =
            graph.nodes
                .getValue(NodeSchemaIds.GROUP_OUTPUT)
                .inputs
                .getValue("clipSource")
        assertEquals(NodeSchemaIds.GROUP_INPUT, (outputInput as NodeInput.FromNode).nodeId)
        assertIs<TopoSortResult.Success>(graph.topoSort())
    }
}
