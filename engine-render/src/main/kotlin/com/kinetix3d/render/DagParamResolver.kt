package com.kinetix3d.render

import com.kinetix3d.evaluator.DagExpressionContext
import com.kinetix3d.evaluator.ExpressionRuntimeCache
import com.kinetix3d.evaluator.KeyframeEvaluator
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.ParamChannelSource
import com.kinetix3d.model.ParamSpec
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.TransientOverrideMap

/**
 * Pure-Kotlin parameter resolution for [DagRenderExecutor].
 *
 * Precedence (per spec 2.5 as extended for TASK-012A WS-B):
 * 1. Transient override [OverrideKey(nodeId, key)] / [OverrideKey(nodeId, "$key.y")]
 * 2. ParamChannel expression evaluated via [ExpressionRuntimeCache] when source is
 *    EXPRESSION (base value is the curve value when a curve is present, else the
 *    static value; NaN/Inf/compile failures fall back to that base value)
 * 3. ParamChannel.curve evaluated at ptsUs when source is CURVE
 * 4. ParamChannel.value / valueY (or the "$key.y" companion channel, when present)
 * 5. Catalog default from [KinetixOperatorCatalog]
 * 6. Caller fallback
 */
object DagParamResolver {
    fun resolve(
        graph: NodeGraph,
        nodeId: String,
        key: String,
        fallback: Float,
        ptsUs: Long,
        overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
        expressionContext: DagExpressionContext? = null,
    ): Float {
        val override = overrides[OverrideKey(targetId = nodeId, propertyPath = key)]
        if (override != null) return override

        val node = graph.nodes[nodeId]
        val channel = node?.params?.get(key)
        if (channel != null) {
            return resolveChannel(channel, ptsUs, expressionContext)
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
        expressionContext: DagExpressionContext? = null,
    ): Float {
        val override = overrides[OverrideKey(targetId = nodeId, propertyPath = "$key.y")]
        if (override != null) return override

        val node = graph.nodes[nodeId]
        // Optional independent "$key.y" companion channel (x/y split params such as
        // corner-pin offsets) wins over the legacy packed valueY field.
        val yChannel = node?.params?.get("$key.y")
        if (yChannel != null) {
            return resolveChannel(yChannel, ptsUs, expressionContext)
        }

        val channel = node?.params?.get(key)
        if (channel != null) {
            // Legacy packed Vec2 channel: Y is the static valueY companion field.
            return channel.valueY
        }

        return catalogDefaultY(node, key, fallback)
    }

    /**
     * Evaluates one channel with EXPRESSION > CURVE > STATIC precedence. The
     * expression's `value` variable (and its fallback) is the curve value when the
     * channel carries a non-empty curve, otherwise the static value.
     */
    private fun resolveChannel(
        channel: ParamChannel,
        ptsUs: Long,
        expressionContext: DagExpressionContext?,
    ): Float {
        val curve = channel.curve
        val baseValue =
            if (curve != null && !curve.isEmpty) {
                KeyframeEvaluator.evaluateFloat(curve, ptsUs)
            } else {
                channel.value
            }
        return when (channel.source()) {
            ParamChannelSource.EXPRESSION -> {
                val ctx =
                    (expressionContext ?: DagExpressionContext()).update(
                        timeSeconds = ptsUs / 1_000_000f,
                        baseValue = baseValue,
                    )
                ExpressionRuntimeCache.shared.evaluateOrFallback(
                    channel.expression.orEmpty(),
                    ctx,
                    baseValue,
                )
            }

            ParamChannelSource.CURVE,
            ParamChannelSource.STATIC,
            -> {
                baseValue
            }
        }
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
