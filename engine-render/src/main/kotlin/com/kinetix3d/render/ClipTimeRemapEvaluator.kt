/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM clip time-remap evaluation: maps a timeline playhead to the source
 * timestamp for a clip, honouring ConstantRate / VelocityBezierCurve remaps
 * and reversed playback. Zero android.* imports so this is unit-testable.
 */

package com.kinetix3d.render

import com.kinetix3d.evaluator.SpeedRampIntegrator
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.TimeRemapSpec

object ClipTimeRemapEvaluator {
    /**
     * Lock-free single-entry cache of the last (curve, integrator) pair so the
     * 60 fps UI path does not rebuild a [SpeedRampIntegrator] per frame.
     * A stale-pair race only ever rebuilds the integrator; evaluation stays pure.
     */
    @Volatile private var cachedRamp: Pair<KeyframeCurve<Float>, SpeedRampIntegrator>? = null

    fun evaluateSourcePtsUs(
        clip: ClipNode,
        playheadUs: Long,
    ): Long {
        val progress =
            ((playheadUs - clip.timelineInUs).toDouble() / clip.durationUs.coerceAtLeast(1L).toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        val sourceSpanUs = (clip.sourceOutUs - clip.sourceInUs).coerceAtLeast(0L)
        val mappedOffsetUs =
            when (val remap = clip.timeRemap) {
                is TimeRemapSpec.ConstantRate -> {
                    val safeRate = if (remap.rate.isFinite() && remap.rate > 0f) remap.rate.toDouble() else 1.0
                    ((playheadUs - clip.timelineInUs).coerceAtLeast(0L) * safeRate)
                        .toLong()
                        .coerceIn(0L, sourceSpanUs)
                }

                is TimeRemapSpec.VelocityBezierCurve -> {
                    val curve = remap.curve
                    if (curve.keyframes.size < 2) {
                        (progress.toDouble() * sourceSpanUs.toDouble()).toLong().coerceIn(0L, sourceSpanUs)
                    } else {
                        val cached = cachedRamp
                        val integrator =
                            if (cached != null && cached.first == curve) {
                                cached.second
                            } else {
                                SpeedRampIntegrator.fromCurve(curve).also { cachedRamp = curve to it }
                            }
                        integrator.sourceTimeUs(progress, sourceSpanUs)
                    }
                }
            }
        return if (clip.reversed) {
            (clip.sourceOutUs - mappedOffsetUs).coerceIn(clip.sourceInUs, clip.sourceOutUs)
        } else {
            (clip.sourceInUs + mappedOffsetUs).coerceIn(clip.sourceInUs, clip.sourceOutUs)
        }
    }
}
