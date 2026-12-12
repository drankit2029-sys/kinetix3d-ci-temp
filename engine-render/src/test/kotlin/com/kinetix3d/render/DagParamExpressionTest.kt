package com.kinetix3d.render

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
import com.kinetix3d.render.glsl.GlslSandboxValidator
import com.kinetix3d.render.glsl.GlslValidationResult
import com.kinetix3d.render.glsl.ShaderToyAdaptResult
import com.kinetix3d.render.glsl.ShaderToyAdapter
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DagParamExpressionTest {
    @Test
    fun drivenExpressionEvaluatesWithTimeAndStaticValue() {
        val drivenNode =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel.driven("value + time * 10")),
            )
        val basedNode =
            GraphNode(
                nodeId = "n2",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 3f, expression = "value + 100"),
                    ),
            )
        val graph = graphWith(drivenNode, basedNode)

        val driven = DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 500_000L)
        val based = DagParamResolver.resolve(graph, "n2", "radius", fallback = 0f, ptsUs = 500_000L)

        assertEquals(5f, driven, 1e-4f)
        assertEquals(103f, based, 1e-4f)
    }

    @Test
    fun expressionBeatsCurveAndUsesCurveAsBaseValue() {
        val curve = linearCurve(from = 0f, to = 10f)
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 3f, curve = curve, expression = "value + 100"),
                    ),
            )
        val constantNode =
            GraphNode(
                nodeId = "n2",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 3f, curve = curve, expression = "42"),
                    ),
            )
        val graph = graphWith(node, constantNode)

        // Curve at 500ms is 5, so the expression base value is 5 (not static 3).
        assertEquals(
            105f,
            DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 500_000L),
            1e-4f,
        )
        assertEquals(
            42f,
            DagParamResolver.resolve(graph, "n2", "radius", fallback = 0f, ptsUs = 500_000L),
        )
    }

    @Test
    fun transientOverrideBeatsExpression() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel.driven("42")),
            )
        val graph = graphWith(node)
        val overrides = overridesOf(OverrideKey("n1", "radius") to 99f)

        val resolved =
            DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 0L, overrides = overrides)

        assertEquals(99f, resolved)
    }

    @Test
    fun curveAndStaticStillResolveWithoutExpression() {
        val curveNode =
            GraphNode(
                nodeId = "curveNode",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 3f, curve = linearCurve(from = 0f, to = 10f)),
                    ),
            )
        val staticNode =
            GraphNode(
                nodeId = "staticNode",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel(value = 3f)),
            )
        val graph = graphWith(curveNode, staticNode)

        assertEquals(5f, DagParamResolver.resolve(graph, "curveNode", "radius", fallback = 0f, ptsUs = 500_000L))
        assertEquals(3f, DagParamResolver.resolve(graph, "staticNode", "radius", fallback = 0f, ptsUs = 500_000L))
    }

    @Test
    fun expressionFailureFallsBackToBaseValue() {
        val staticBaseNode =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 3f, expression = "1 / 0"),
                    ),
            )
        val curveBaseNode =
            GraphNode(
                nodeId = "n2",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to
                            ParamChannel(
                                value = 3f,
                                curve = linearCurve(from = 0f, to = 10f),
                                expression = "unknownFn(1)",
                            ),
                    ),
            )
        val syntaxNode =
            GraphNode(
                nodeId = "n3",
                schemaId = "kinetix.blur",
                params =
                    persistentMapOf(
                        "radius" to ParamChannel(value = 4f, expression = "1 +"),
                    ),
            )
        val graph = graphWith(staticBaseNode, curveBaseNode, syntaxNode)

        assertEquals(3f, DagParamResolver.resolve(graph, "n1", "radius", fallback = 0f, ptsUs = 0L))
        // Curve base at 500ms is 5, so the failing expression falls back to 5.
        assertEquals(5f, DagParamResolver.resolve(graph, "n2", "radius", fallback = 0f, ptsUs = 500_000L))
        assertEquals(4f, DagParamResolver.resolve(graph, "n3", "radius", fallback = 0f, ptsUs = 0L))
    }

    @Test
    fun resolveYCompanionCurveBeatsLegacyValueY() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.corner-pin",
                params =
                    persistentMapOf(
                        "topLeft" to ParamChannel(value = 1f, valueY = 2f),
                        "topLeft.y" to ParamChannel(value = 99f, curve = linearCurve(from = 0f, to = 10f)),
                    ),
            )
        val graph = graphWith(node)

        val y = DagParamResolver.resolveY(graph, "n1", "topLeft", fallback = 0f, ptsUs = 500_000L)

        assertEquals(5f, y, 1e-4f)
    }

    @Test
    fun resolveYCompanionExpressionUsesCompanionBaseValues() {
        val staticNode =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.corner-pin",
                params =
                    persistentMapOf(
                        "topLeft" to ParamChannel(value = 1f, valueY = 2f),
                        "topLeft.y" to ParamChannel(value = 5f, expression = "value + 10"),
                    ),
            )
        val curveNode =
            GraphNode(
                nodeId = "n2",
                schemaId = "kinetix.corner-pin",
                params =
                    persistentMapOf(
                        "topLeft" to ParamChannel(value = 1f, valueY = 2f),
                        "topLeft.y" to
                            ParamChannel(
                                value = 1f,
                                curve = linearCurve(from = 2f, to = 10f),
                                expression = "value * 2",
                            ),
                    ),
            )
        val graph = graphWith(staticNode, curveNode)

        // Static companion base is its own value (5), not the packed valueY (2).
        assertEquals(15f, DagParamResolver.resolveY(graph, "n1", "topLeft", fallback = 0f, ptsUs = 0L), 1e-4f)
        // Curve companion base at 500ms is 6.
        assertEquals(
            12f,
            DagParamResolver.resolveY(graph, "n2", "topLeft", fallback = 0f, ptsUs = 500_000L),
            1e-4f,
        )
    }

    @Test
    fun resolveYFallsBackToLegacyValueYWithoutCompanion() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.corner-pin",
                params = persistentMapOf("topLeft" to ParamChannel(value = 1f, valueY = 2f)),
            )
        val graph = graphWith(node)

        assertEquals(2f, DagParamResolver.resolveY(graph, "n1", "topLeft", fallback = 0f, ptsUs = 0L))
    }

    @Test
    fun resolveYOverrideBeatsCompanionExpression() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.corner-pin",
                params =
                    persistentMapOf(
                        "topLeft" to ParamChannel(value = 1f, valueY = 2f),
                        "topLeft.y" to ParamChannel.driven("100"),
                    ),
            )
        val graph = graphWith(node)
        val overrides = overridesOf(OverrideKey("n1", "topLeft.y") to 8f)

        val y =
            DagParamResolver.resolveY(
                graph,
                "n1",
                "topLeft",
                fallback = 0f,
                ptsUs = 0L,
                overrides = overrides,
            )

        assertEquals(8f, y)
    }

    @Test
    fun resolveYUsesCallerFallbackForUnknownKeys() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.blur",
                params = persistentMapOf("radius" to ParamChannel(value = 3f)),
            )
        val graph = graphWith(node)

        assertEquals(33f, DagParamResolver.resolveY(graph, "n1", "nope", fallback = 33f, ptsUs = 0L))
        assertEquals(33f, DagParamResolver.resolve(graph, "n1", "nope", fallback = 33f, ptsUs = 0L))
    }

    @Test
    fun nodePassContextSyncsAudioBandsIntoExpressions() {
        val node =
            GraphNode(
                nodeId = "n1",
                schemaId = "kinetix.optics",
                params =
                    persistentMapOf(
                        "strength" to ParamChannel.driven("audioBand(\"bass\") * 100"),
                        "offset.y" to ParamChannel.driven("audioBand(\"high\") * 100"),
                    ),
            )
        val graph = graphWith(node)
        val ctx = NodePassContext()
        ctx.graph = graph
        ctx.clipLocalPtsUs = 0L
        ctx.audioBass = 0.8f
        ctx.audioHigh = 0.3f

        val strength = ctx.param("n1", "strength", default = 0f)
        val offsetY = ctx.paramY("n1", "offset", default = 0f)

        assertEquals(80f, strength, 1e-4f)
        assertEquals(30f, offsetY, 1e-4f)
        assertEquals(0.8f, ctx.expressionContext.audioBass)
        assertEquals(0.3f, ctx.expressionContext.audioHigh)
    }

    @Test
    fun shaderToyAudioTokensRewriteToUniforms() {
        val src =
            """
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                float pulse = iAudioBass * 0.5 + iAudioMid * 0.3;
                float shimmer = iAudioHigh + iAudioRms;
                fragColor = vec4(pulse + shimmer);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertTrue(ok.wasShaderToy)
        val adapted = ok.source

        assertFalse(Regex("""\biAudio(Bass|Mid|High|Rms)\b""").containsMatchIn(adapted), "iAudio* must be rewritten")
        assertEquals(1, Regex("""\buniform\s+float\s+uAudioBass\s*;""").findAll(adapted).count())
        assertEquals(1, Regex("""\buniform\s+float\s+uAudioMid\s*;""").findAll(adapted).count())
        assertEquals(1, Regex("""\buniform\s+float\s+uAudioHigh\s*;""").findAll(adapted).count())
        assertEquals(1, Regex("""\buniform\s+float\s+uAudioRms\s*;""").findAll(adapted).count())
        assertTrue(adapted.contains("uAudioBass * 0.5"))
        assertEquals(7, ok.prependedLineCount, "3 standard + 4 audio uniforms prepended")
        assertIs<GlslValidationResult.Valid>(GlslSandboxValidator.validate(src))
    }

    @Test
    fun shaderToyWithoutAudioTokensStaysFreeOfAudioUniforms() {
        val src =
            """
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                fragColor = vec4(iTime * 0.1);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertTrue(ok.wasShaderToy)
        assertFalse(ok.source.contains("uAudio"), "no audio uniforms without iAudio* tokens")
        assertEquals(3, ok.prependedLineCount, "only the 3 standard uniforms are prepended")
        assertTrue(
            ok.source.startsWith(
                "uniform sampler2D uSource;\nuniform float uTime;\nuniform vec2 uResolution;\n",
            ),
        )

        // Native (non-mainImage) GLSL is returned verbatim, audio tokens included.
        val native =
            """
            uniform sampler2D uSource;
            void main() {
                fragColor = texture(uSource, vUv) * iAudioBass;
            }
            """.trimIndent()
        val nativeOk = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(native))
        assertFalse(nativeOk.wasShaderToy)
        assertEquals(native, nativeOk.source, "native GLSL returned verbatim")
    }

    @Test
    fun shaderToyAudioUniformIsNotRedeclaredWhenAlreadyDeclared() {
        val src =
            """
            uniform float uAudioBass;
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                fragColor = vec4(iAudioBass);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))

        assertEquals(1, Regex("""\buniform\s+float\s+uAudioBass\s*;""").findAll(ok.source).count())
        assertFalse(ok.source.contains("uniform float uAudioMid;"))
        assertIs<GlslValidationResult.Valid>(GlslSandboxValidator.validate(src))
    }

    @Test
    fun shaderToyAudioRewriteRespectsTokenBoundaries() {
        val src =
            """
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                float iAudioBassGlow = iAudioBass * 2.0;
                fragColor = vec4(iAudioBassGlow);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))

        assertTrue(ok.source.contains("iAudioBassGlow = uAudioBass * 2.0"), "only standalone token rewritten")
        assertTrue(ok.source.contains("uniform float uAudioBass;"))
        assertFalse(Regex("""\biAudioBass\b""").containsMatchIn(ok.source))
    }

    private fun linearCurve(
        from: Float,
        to: Float,
    ): KeyframeCurve<Float> =
        KeyframeCurve(
            keyframes =
                listOf(
                    Keyframe(timeUs = 0L, value = from),
                    Keyframe(timeUs = 1_000_000L, value = to),
                ),
        )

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
