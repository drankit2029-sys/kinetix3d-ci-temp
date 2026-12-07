/*
 * Kinetix3D Studio — :ui-studio
 * Pure-JVM binding between the curve/graph editor and the real data model:
 * editable node parameters (ParamChannel curves in the NodeGraph) and clip
 * speed curves (TimeRemapSpec.VelocityBezierCurve on a ClipNode).
 * Zero Compose/Android imports so this is unit-testable on the JVM.
 */

package com.kinetix3d.ui

import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.ParamSpec
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TimeRemapSpec

data class CurveParamTarget(
    val nodeId: String,
    val paramKey: String,
    val label: String,
)

object CurveGraphBinding {
    /**
     * Every editable float parameter of every non-IO node, in graph order.
     * Nodes with no authored params fall back to their catalog FloatParam
     * defaults so a freshly added operator is still keyframable.
     */
    fun listEditableParams(graph: NodeGraph): List<CurveParamTarget> {
        val out = mutableListOf<CurveParamTarget>()
        for (node in graph.nodes.values) {
            if (node.schemaId == NodeSchemaIds.GROUP_INPUT || node.schemaId == NodeSchemaIds.GROUP_OUTPUT) {
                continue
            }
            val schema = KinetixOperatorCatalog.byId(node.schemaId)
            val displayName = schema?.displayName ?: node.schemaId
            if (node.params.isNotEmpty()) {
                for (key in node.params.keys) {
                    out += CurveParamTarget(node.nodeId, key, "$displayName · $key")
                }
            } else if (schema != null) {
                for (spec in schema.params) {
                    if (spec is ParamSpec.FloatParam) {
                        out += CurveParamTarget(node.nodeId, spec.key, "$displayName · ${spec.key}")
                    }
                }
            }
        }
        return out
    }

    /**
     * The authored curve for [target] when it has at least two keyframes,
     * otherwise a flat two-keyframe curve seeded from the channel's static
     * value (or its catalog FloatParam default, else 0).
     */
    fun resolveValueCurve(
        graph: NodeGraph,
        target: CurveParamTarget,
        clipDurationUs: Long,
    ): KeyframeCurve<Float> {
        val node = graph.nodes[target.nodeId]
        val channel = node?.params?.get(target.paramKey)
        val curve = channel?.curve
        if (curve != null && curve.keyframes.size >= 2) return curve
        val staticVal =
            channel?.value ?: catalogFloatDefault(node?.schemaId, target.paramKey) ?: 0f
        val safeStatic = if (staticVal.isFinite()) staticVal else 0f
        val endUs = clipDurationUs.coerceAtLeast(1_000_000L)
        return KeyframeCurve(
            listOf(
                Keyframe(0L, safeStatic, Easing.Linear),
                Keyframe(endUs, safeStatic, Easing.Linear),
            ),
        )
    }

    /**
     * The speed-multiplier curve for [clip]: the authored velocity curve when
     * active, otherwise a flat curve synthesised from the constant rate.
     */
    fun resolveSpeedCurve(clip: ClipNode): KeyframeCurve<Float> =
        when (val remap = clip.timeRemap) {
            is TimeRemapSpec.VelocityBezierCurve -> {
                if (remap.curve.keyframes.size >= 2) {
                    remap.curve
                } else {
                    val rate =
                        remap.curve.keyframes
                            .firstOrNull()
                            ?.value
                            ?.let { sanitizeRate(it) } ?: 1f
                    flatSpeedCurve(rate, clip.durationUs)
                }
            }

            is TimeRemapSpec.ConstantRate -> {
                flatSpeedCurve(sanitizeRate(remap.rate), clip.durationUs)
            }
        }

    /** Returns a copy of [curve] with every keyframe carrying [easing]. */
    fun applyEasingToCurve(
        curve: KeyframeCurve<Float>,
        easing: Easing,
    ): KeyframeCurve<Float> = curve.copy(keyframes = curve.keyframes.map { it.copy(easing = easing) })

    /**
     * The easing shaping the curve: the first segment's easing when the curve
     * has at least two keyframes, else the sole keyframe's easing, else Linear.
     */
    fun activeEasingOf(curve: KeyframeCurve<Float>): Easing {
        if (curve.keyframes.size >= 2) return curve.segmentEasing(0)
        return curve.keyframes.firstOrNull()?.easing ?: Easing.Linear
    }

    /**
     * Writes [curve] into [target]'s ParamChannel as an animated channel whose
     * static value mirrors the curve's first keyframe (DagParamResolver falls
     * back to it for empty/STATIC reads). Unknown nodes leave [graph] unchanged.
     */
    fun commitValueCurve(
        graph: NodeGraph,
        target: CurveParamTarget,
        curve: KeyframeCurve<Float>,
    ): NodeGraph {
        val node = graph.nodes[target.nodeId] ?: return graph
        val channel =
            ParamChannel.animated(curve).copy(value = curve.keyframes.firstOrNull()?.value ?: 0f)
        val updatedNode = node.copy(params = node.params.putting(target.paramKey, channel))
        return graph.copy(nodes = graph.nodes.putting(target.nodeId, updatedNode))
    }

    /** Replaces the clip's time remap with a velocity curve over [curve]. */
    fun commitSpeedCurve(
        state: ProjectState,
        clipId: String,
        curve: KeyframeCurve<Float>,
    ): ProjectState = updateClip(state, clipId) { it.copy(timeRemap = TimeRemapSpec.VelocityBezierCurve(curve)) }

    /** Resets the clip's time remap to a sanitised constant playback rate. */
    fun resetSpeedToConstant(
        state: ProjectState,
        clipId: String,
        rate: Float = 1f,
    ): ProjectState = updateClip(state, clipId) { it.copy(timeRemap = TimeRemapSpec.ConstantRate(sanitizeRate(rate))) }

    private fun flatSpeedCurve(
        rate: Float,
        durationUs: Long,
    ): KeyframeCurve<Float> {
        val endUs = durationUs.coerceAtLeast(1_000_000L)
        return KeyframeCurve(
            listOf(
                Keyframe(0L, rate, Easing.Linear),
                Keyframe(endUs, rate, Easing.Linear),
            ),
        )
    }

    private fun sanitizeRate(rate: Float): Float = if (rate.isFinite() && rate > 0f) rate else 1f

    private fun catalogFloatDefault(
        schemaId: String?,
        paramKey: String,
    ): Float? {
        val schema = schemaId?.let { KinetixOperatorCatalog.byId(it) } ?: return null
        return (schema.params.firstOrNull { it.key == paramKey } as? ParamSpec.FloatParam)?.default
    }

    private fun updateClip(
        state: ProjectState,
        clipId: String,
        block: (ClipNode) -> ClipNode,
    ): ProjectState {
        val composition = state.activeComposition()
        val clip = composition.clips[clipId] ?: return state
        val updatedComposition = composition.copy(clips = composition.clips.putting(clipId, block(clip)))
        return state.copy(
            compositions = state.compositions.putting(composition.compositionId, updatedComposition),
        )
    }
}
