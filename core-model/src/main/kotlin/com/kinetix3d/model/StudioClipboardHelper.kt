/*
 * Kinetix3D Studio — core-model
 *
 * TASK-009A §2.1: per-clip FX / transform / curve clipboard. Uses ONLY
 * :core-model types (zero reverse dependency on :ui-studio).
 */

package com.kinetix3d.model

import kotlin.math.abs
import kotlin.math.roundToLong

data class CopiedFxStack(
    val nodeGraph: NodeGraph?,
    val transform: TransformBlock?,
    val summary: String,
)

enum class CurveClipboardKind { VALUE, VELOCITY }

data class CopiedCurve(
    val kind: CurveClipboardKind,
    val curve: KeyframeCurve<Float>,
)

object StudioClipboardHelper {
    fun isIdentityTransform(
        t: TransformBlock,
        eps: Float = 1e-4f,
    ): Boolean {
        val id = TransformBlock()
        return abs(t.position.x - id.position.x) <= eps &&
            abs(t.position.y - id.position.y) <= eps &&
            abs(t.position.z - id.position.z) <= eps &&
            abs(t.scale.x - id.scale.x) <= eps &&
            abs(t.scale.y - id.scale.y) <= eps &&
            abs(t.scale.z - id.scale.z) <= eps &&
            abs(t.rotation.x - id.rotation.x) <= eps &&
            abs(t.rotation.y - id.rotation.y) <= eps &&
            abs(t.rotation.z - id.rotation.z) <= eps &&
            abs(t.rotation.w - id.rotation.w) <= eps &&
            abs(t.anchor.x - id.anchor.x) <= eps &&
            abs(t.anchor.y - id.anchor.y) <= eps &&
            abs(t.anchor.z - id.anchor.z) <= eps &&
            abs(t.skewDegrees.x - id.skewDegrees.x) <= eps &&
            abs(t.skewDegrees.y - id.skewDegrees.y) <= eps &&
            abs(t.bend - id.bend) <= eps
    }

    fun countEffects(graph: NodeGraph): Int =
        graph.nodes.values.count {
            it.schemaId != NodeSchemaIds.GROUP_INPUT && it.schemaId != NodeSchemaIds.GROUP_OUTPUT
        }

    fun formatSummary(
        effectCount: Int,
        hasTransform: Boolean,
    ): String =
        when {
            effectCount > 0 && hasTransform -> "$effectCount FX · Transform"
            effectCount > 0 -> "$effectCount FX"
            hasTransform -> "Transform"
            else -> "0 FX"
        }

    /**
     * Captures [clipId]'s [NodeGraph] (null when fxCount == 0 so transform-only
     * pastes preserve the target clip's existing FX) and non-identity [TransformBlock].
     * Returns null if clip is missing or has neither FX nor transform.
     */
    fun copyFxFromClip(
        state: ProjectState,
        clipId: String,
    ): CopiedFxStack? {
        val clip = state.activeComposition().clips[clipId] ?: return null
        if (clip.payload is AudioClipPayload) return null
        val fxCount = countEffects(clip.nodeGraph)
        val nonIdentityTransform = clip.transform.takeUnless { isIdentityTransform(it) }
        if (fxCount == 0 && nonIdentityTransform == null) return null
        return CopiedFxStack(
            nodeGraph = clip.nodeGraph.takeIf { fxCount > 0 },
            transform = nonIdentityTransform,
            summary = formatSummary(fxCount, nonIdentityTransform != null),
        )
    }

    /**
     * Applies [copied] to [targetClipId] in ONE pure state transition.
     * When [copied.nodeGraph] is null (Transform-only copy), preserves [target.nodeGraph] intact.
     */
    fun pasteFxToClip(
        state: ProjectState,
        targetClipId: String,
        copied: CopiedFxStack,
    ): ProjectState {
        val composition = state.activeComposition()
        val target = composition.clips[targetClipId] ?: return state
        if (target.payload is AudioClipPayload) return state
        val updatedClip =
            target.copy(
                nodeGraph = copied.nodeGraph ?: target.nodeGraph,
                transform = copied.transform ?: target.transform,
            )
        val updatedComp = composition.copy(clips = composition.clips.putting(targetClipId, updatedClip))
        return state.copy(compositions = state.compositions.putting(composition.compositionId, updatedComp))
    }

    fun copyCurve(
        kind: CurveClipboardKind,
        curve: KeyframeCurve<Float>,
    ): CopiedCurve? {
        if (curve.keyframes.isEmpty()) return null
        return CopiedCurve(kind = kind, curve = curve)
    }

    /**
     * Proportionally remaps [copied] keyframes from `[srcStart, srcEnd]` into `[0L, targetDurationUs]`,
     * preserving each keyframe's individual [Easing], preserving the final endpoint value/easing
     * even on ultra-short clips (`targetDurationUs < srcKeys.size - 1`), and guaranteeing strict
     * monotonicity (`timeUs > prevTimeUs`) so [KeyframeCurve] validation never throws.
     * Returns null on kind mismatch, empty curve, or non-positive [targetDurationUs].
     */
    fun pasteCurve(
        copied: CopiedCurve?,
        targetKind: CurveClipboardKind,
        targetDurationUs: Long,
    ): KeyframeCurve<Float>? {
        if (copied == null || copied.kind != targetKind || copied.curve.keyframes.isEmpty()) return null
        if (targetDurationUs <= 0L) return null
        val srcKeys = copied.curve.keyframes
        if (srcKeys.size == 1) {
            val only = srcKeys.first()
            return copied.curve.copy(
                keyframes = listOf(only.copy(timeUs = only.timeUs.coerceIn(0L, targetDurationUs))),
            )
        }
        val srcStart = srcKeys.first().timeUs
        val srcSpan = (srcKeys.last().timeUs - srcStart).coerceAtLeast(1L)
        val mapped = ArrayList<Keyframe<Float>>(srcKeys.size)
        for (idx in srcKeys.indices) {
            val kf = srcKeys[idx]
            val rawTime =
                when (idx) {
                    0 -> {
                        0L
                    }

                    srcKeys.lastIndex -> {
                        targetDurationUs
                    }

                    else -> {
                        val norm = (kf.timeUs - srcStart).toDouble() / srcSpan.toDouble()
                        (norm * targetDurationUs.toDouble()).roundToLong().coerceIn(0L, targetDurationUs)
                    }
                }
            if (mapped.isEmpty()) {
                mapped.add(kf.copy(timeUs = rawTime))
            } else {
                val prevTime = mapped.last().timeUs
                val remaining = srcKeys.lastIndex - idx
                val maxAllowed = (targetDurationUs - remaining.toLong()).coerceAtLeast(prevTime + 1L)
                val nextTime = rawTime.coerceIn(prevTime + 1L, maxAllowed)
                if (nextTime <= targetDurationUs) {
                    mapped.add(kf.copy(timeUs = nextTime))
                }
            }
        }
        // Guarantee final source endpoint value & easing are preserved at targetDurationUs
        // even when intermediate keys were pruned on ultra-short clips (targetDurationUs < srcKeys.size - 1).
        val lastSrc = srcKeys.last()
        if (mapped.last().timeUs < targetDurationUs) {
            mapped.add(lastSrc.copy(timeUs = targetDurationUs))
        } else if (mapped.size < srcKeys.size) {
            mapped[mapped.lastIndex] = lastSrc.copy(timeUs = targetDurationUs)
        }
        return copied.curve.copy(keyframes = mapped)
    }
}
