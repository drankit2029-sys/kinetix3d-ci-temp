package com.kinetix3d.render

import com.kinetix3d.evaluator.KeyframeEvaluator
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannelSource
import com.kinetix3d.model.ParamSpec
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.TransientOverrideMap

/**
 * Pure-Kotlin parameter resolution for [DagRenderExecutor].
 *
 * Precedence (per spec 2.5):
 * 1. Transient override [OverrideKey(nodeId, key)] / [OverrideKey(nodeId, "$key.y")]
 * 2. ParamChannel.curve evaluated at ptsUs when source is CURVE
 * 3. ParamChannel.value / valueY
 * 4. Catalog default from [KinetixOperatorCatalog]
 * 5. Caller fallback
 */
object DagParamResolver {
    fun resolve(
        graph: NodeGraph,
        nodeId: String,
        key: String,
        fallback: Float,
        ptsUs: Long,
        overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
    ): Float {
        val override = overrides[OverrideKey(targetId = nodeId, propertyPath = key)]
        if (override != null) return override

        val node = graph.nodes[nodeId]
        val channel = node?.params?.get(key)
        if (channel != null) {
            val curve = channel.curve
            if (channel.source() == ParamChannelSource.CURVE && curve != null) {
                return KeyframeEvaluator.evaluateFloat(curve, ptsUs)
            }
            // STATIC (or EXPRESSION not supported in executor yet / empty curve) -> value
            if (channel.source() != ParamChannelSource.CURVE) {
                return channel.value
            }
            // CURVE source but null/empty curve guard
            return channel.value
        }

        return catalogDefault(node, key, fallback)
    }

    fun resolveY(
        graph: NodeGraph,
        nodeId: String,
        key: String,
        fallback: Float,
        ptsUs: Long,
        overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
    ): Float {
        val override = overrides[OverrideKey(targetId = nodeId, propertyPath = "$key.y")]
        if (override != null) return override

        val node = graph.nodes[nodeId]
        val channel = node?.params?.get(key)
        if (channel != null) {
            // Y has no independent curve in ParamChannel; use static valueY.
            return channel.valueY
        }

        return catalogDefaultY(node, key, fallback)
    }

    fun resolveTargetPolygonId(node: GraphNode?): String? =
        (node?.inputs?.get("targetPolygonId") as? NodeInput.Literal)?.value

    fun resolveTargetPolygon(
        node: GraphNode?,
        polygons: Map<String, PolygonShape>,
    ): PolygonShape? {
        val id = resolveTargetPolygonId(node) ?: return null
        return polygons[id]
    }

    private fun catalogDefault(
        node: GraphNode?,
        key: String,
        fallback: Float,
    ): Float {
        val schema = node?.let { KinetixOperatorCatalog.byId(it.schemaId) } ?: return fallback
        val spec = schema.params.firstOrNull { it.key == key } ?: return fallback
        return when (spec) {
            is ParamSpec.FloatParam -> spec.default
            is ParamSpec.IntParam -> spec.default.toFloat()
            is ParamSpec.BoolParam -> if (spec.default) 1f else 0f
            is ParamSpec.Vec2Param -> spec.defaultX
            is ParamSpec.Vec3Param -> spec.defaultX
            is ParamSpec.Color4fParam -> spec.defaultR
            is ParamSpec.QuaternionParam -> 0f
            is ParamSpec.SplineVerticesParam -> fallback
        }
    }

    private fun catalogDefaultY(
        node: GraphNode?,
        key: String,
        fallback: Float,
    ): Float {
        val schema = node?.let { KinetixOperatorCatalog.byId(it.schemaId) } ?: return fallback
        val spec = schema.params.firstOrNull { it.key == key } ?: return fallback
        return when (spec) {
            is ParamSpec.Vec2Param -> spec.defaultY

            is ParamSpec.Vec3Param -> spec.defaultY

            is ParamSpec.Color4fParam -> spec.defaultG

            is ParamSpec.FloatParam,
            is ParamSpec.IntParam,
            is ParamSpec.BoolParam,
            is ParamSpec.QuaternionParam,
            is ParamSpec.SplineVerticesParam,
            -> fallback
        }
    }
}
