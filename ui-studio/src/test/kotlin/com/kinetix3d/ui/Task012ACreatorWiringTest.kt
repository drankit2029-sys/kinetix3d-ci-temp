package com.kinetix3d.ui

import com.kinetix3d.evaluator.DagExpressionContext
import com.kinetix3d.evaluator.ExpressionBytecodeVm
import com.kinetix3d.media.AudioEnvelope
import com.kinetix3d.media.ThreeBandEnvelope
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.ParamChannelSource
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TopoSortResult
import com.kinetix3d.ui.state.AudioReactiveEnvelopes
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Task012ACreatorWiringTest {
    private fun graphWithStageNode(): NodeGraph {
        val stage =
            GraphNode(
                nodeId = "my-stage",
                schemaId = Stage3DAndSimSchemas.STAGE3D_ID,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT)),
                params =
                    persistentMapOf(
                        "orbitYaw" to ParamChannel.constant(30f),
                        "fov" to ParamChannel.constant(55f),
                    ),
            )
        val entries = linkedMapOf<String, GraphNode>()
        entries[NodeSchemaIds.GROUP_INPUT] = GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)
        entries[stage.nodeId] = stage
        entries[NodeSchemaIds.GROUP_OUTPUT] =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode("my-stage")),
            )
        return NodeGraph(nodes = entries.toPersistentHashMap())
    }

    private fun evaluateExpression(
        expression: String,
        bass: Float = 0f,
        mid: Float = 0f,
        high: Float = 0f,
        timeSeconds: Float = 0.25f,
    ): Float {
        val compiled = ExpressionBytecodeVm.compile(expression)
        val context =
            DagExpressionContext().update(
                timeSeconds = timeSeconds,
                baseValue = 0f,
                audioBass = bass,
                audioMid = mid,
                audioHigh = high,
                audioRms = (bass + mid + high) / 3f,
            )
        return compiled.evaluate(context)
    }

    @Test
    fun setStage3DModelUriRoundTripsModelUriInput() {
        val updated =
            Stage3DAndParticlesGraphBinding.setStage3DModelUri(
                NodeGraph.passthrough(),
                "/data/models/task012a_cube.glb",
                isTier3 = true,
            )
        assertEquals("/data/models/task012a_cube.glb", Stage3DAndParticlesGraphBinding.readStage3DModelUri(updated))
        val node =
            updated.nodes.values.firstOrNull { it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID }
        assertNotNull(node)
        assertEquals(
            NodeInput.Literal("/data/models/task012a_cube.glb"),
            node.inputs.getValue("modelUri"),
        )
        assertTrue(updated.topoSort() is TopoSortResult.Success, "topo: ${updated.topoSort()}")
    }

    @Test
    fun setStage3DModelUriSeedsEmptyGraphToSuccess() {
        val updated =
            Stage3DAndParticlesGraphBinding.setStage3DModelUri(
                NodeGraph(),
                "/data/models/seeded.glb",
            )
        assertTrue(updated.nodes.containsKey(updated.outputNodeId))
        assertEquals("/data/models/seeded.glb", Stage3DAndParticlesGraphBinding.readStage3DModelUri(updated))
        assertTrue(updated.topoSort() is TopoSortResult.Success, "topo: ${updated.topoSort()}")
    }

    @Test
    fun setStage3DModelUriNullClearsWithoutDeletingCameraParams() {
        val withUri =
            Stage3DAndParticlesGraphBinding.setStage3DModelUri(graphWithStageNode(), "/data/models/a.glb")
        assertEquals("/data/models/a.glb", Stage3DAndParticlesGraphBinding.readStage3DModelUri(withUri))

        val cleared = Stage3DAndParticlesGraphBinding.setStage3DModelUri(withUri, null)
        assertNull(Stage3DAndParticlesGraphBinding.readStage3DModelUri(cleared))
        val node = cleared.nodes.getValue("my-stage")
        assertEquals(55f, node.params.getValue("fov").value)
        assertEquals(30f, node.params.getValue("orbitYaw").value)
        assertTrue(cleared.topoSort() is TopoSortResult.Success, "topo: ${cleared.topoSort()}")
    }

    @Test
    fun bassPulsePresetWritesCompilableExpressionChannel() {
        val updated = AudioReactivePresets.applyPreset(NodeGraph.passthrough(), AudioReactivePresets.BASS_PULSE)
        val node = updated.nodes.values.firstOrNull { it.schemaId == "kinetix.optics" }
        assertNotNull(node)
        assertEquals("barrel", node.modeId)
        val channel = node.params.getValue("strength")
        assertEquals(ParamChannelSource.EXPRESSION, channel.source())
        assertEquals("0.1 + audioBand(\"bass\") * 0.45", channel.expression)
        val result = evaluateExpression(channel.expression.orEmpty(), bass = 0.8f)
        assertTrue(result.isFinite())
        assertEquals(0.46f, result, 1e-5f)
        assertTrue(updated.topoSort() is TopoSortResult.Success, "topo: ${updated.topoSort()}")
    }

    @Test
    fun beatShakePresetWritesCompilableExpressionChannel() {
        val updated = AudioReactivePresets.applyPreset(NodeGraph.passthrough(), AudioReactivePresets.BEAT_SHAKE)
        val node = updated.nodes.values.firstOrNull { it.schemaId == "kinetix.oscillate" }
        assertNotNull(node)
        val channel = node.params.getValue("amplitude")
        assertEquals(ParamChannelSource.EXPRESSION, channel.source())
        assertEquals("wiggle(6, 0.04) * audioBand(\"bass\")", channel.expression)
        val result = evaluateExpression(channel.expression.orEmpty(), bass = 1f, timeSeconds = 0.4f)
        assertTrue(result.isFinite())
        assertTrue(abs(result) <= 0.04f, "wiggle*bass must stay bounded, was $result")
    }

    @Test
    fun highsGlowPresetWritesCompilableExpressionChannel() {
        val updated = AudioReactivePresets.applyPreset(NodeGraph.passthrough(), AudioReactivePresets.HIGHS_GLOW)
        val node = updated.nodes.values.firstOrNull { it.schemaId == "kinetix.glow" }
        assertNotNull(node)
        val channel = node.params.getValue("intensity")
        assertEquals(ParamChannelSource.EXPRESSION, channel.source())
        assertEquals("0.2 + audioBand(\"high\") * 1.4", channel.expression)
        val result = evaluateExpression(channel.expression.orEmpty(), high = 0.5f)
        assertTrue(result.isFinite())
        assertEquals(0.9f, result, 1e-5f)
    }

    @Test
    fun audioPresetsComposeIdempotentlyWithoutClobberingNodes() {
        var graph = NodeGraph.passthrough()
        graph = AudioReactivePresets.applyPreset(graph, AudioReactivePresets.BASS_PULSE)
        graph = AudioReactivePresets.applyPreset(graph, AudioReactivePresets.BEAT_SHAKE)
        graph = AudioReactivePresets.applyPreset(graph, AudioReactivePresets.HIGHS_GLOW)
        graph = AudioReactivePresets.applyPreset(graph, AudioReactivePresets.BASS_PULSE)
        assertEquals(1, graph.nodes.values.count { it.schemaId == "kinetix.optics" })
        assertEquals(1, graph.nodes.values.count { it.schemaId == "kinetix.oscillate" })
        assertEquals(1, graph.nodes.values.count { it.schemaId == "kinetix.glow" })
        assertTrue(graph.topoSort() is TopoSortResult.Success, "topo: ${graph.topoSort()}")
    }

    @Test
    fun unknownAudioPresetLeavesGraphUnchanged() {
        val graph = NodeGraph.passthrough()
        val updated = AudioReactivePresets.applyPreset(graph, "not_a_preset")
        assertEquals(graph.nodes, updated.nodes)
    }

    @Test
    fun cornerPinTranslationUpsertWritesAnimatedChannels() {
        val dx = KeyframeCurve(listOf(Keyframe(0L, 0f), Keyframe(1_000L, 0.1f)))
        val dy = KeyframeCurve(listOf(Keyframe(0L, 0f), Keyframe(1_000L, -0.2f)))
        val updated = AudioReactivePresets.upsertCornerPinTranslation(NodeGraph.passthrough(), dx, dy)
        val node = updated.nodes.values.firstOrNull { it.schemaId == "kinetix.corner-pin" }
        assertNotNull(node)
        assertEquals("corner_pin", node.modeId)
        assertEquals(ParamChannelSource.CURVE, node.params.getValue("topLeft").source())
        assertEquals(ParamChannelSource.CURVE, node.params.getValue("topLeft.y").source())
        assertEquals(ParamChannelSource.CURVE, node.params.getValue("bottomRight").source())
        assertEquals(ParamChannelSource.CURVE, node.params.getValue("bottomRight.y").source())
        assertTrue(updated.topoSort() is TopoSortResult.Success, "topo: ${updated.topoSort()}")
    }

    @Test
    fun keyerMatteUpsertWritesMattePathAndZeroTolerance() {
        val updated =
            AudioReactivePresets.upsertKeyerMatte(NodeGraph.passthrough(), "/data/mattes/clip_1.kmat")
        val node = updated.nodes.values.firstOrNull { it.schemaId == "kinetix.keyer" }
        assertNotNull(node)
        assertEquals(NodeInput.Literal("/data/mattes/clip_1.kmat"), node.inputs.getValue("mattePath"))
        assertEquals(0f, node.params.getValue("tolerance").value)
        assertEquals(0f, node.params.getValue("despill").value)
        assertTrue(updated.topoSort() is TopoSortResult.Success, "topo: ${updated.topoSort()}")
    }

    @Test
    fun audioReactiveEnvelopesBoundarySamplingStaysFiniteInUnitRange() {
        val envelopes =
            AudioReactiveEnvelopes(
                bands =
                    ThreeBandEnvelope(
                        bass = AudioEnvelope(hopUs = 100_000L, values = floatArrayOf(-0.5f, 0.5f, 1.5f)),
                        mid = AudioEnvelope(hopUs = 100_000L, values = floatArrayOf(0.25f)),
                        high = AudioEnvelope(hopUs = 100_000L, values = floatArrayOf()),
                    ),
                rms = AudioEnvelope(hopUs = 100_000L, values = floatArrayOf(0f, 1f)),
            )
        for (ptsUs in listOf(-1L, 0L, 50_000L, 100_000L, 150_000L, 999_999_999L)) {
            val sampled =
                listOf(
                    envelopes.bands.bass.sampleAt(ptsUs),
                    envelopes.bands.mid.sampleAt(ptsUs),
                    envelopes.bands.high.sampleAt(ptsUs),
                    envelopes.rms.sampleAt(ptsUs),
                )
            assertTrue(
                sampled.all { it.isFinite() && it in 0f..1f },
                "samples at $ptsUs must be finite [0,1]: $sampled",
            )
        }
        assertEquals(0f, envelopes.bands.high.sampleAt(123_456L))
        assertEquals(0.25f, envelopes.bands.mid.sampleAt(999_999L))
    }
}
