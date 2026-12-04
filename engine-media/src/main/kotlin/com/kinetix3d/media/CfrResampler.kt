/*
 * Kinetix3D Studio — :engine-media
 * Pure-JVM causal single-frame VFR->CFR resampler (no lookahead).
 */

package com.kinetix3d.media

import kotlin.math.abs
import kotlin.math.roundToInt

class CfrResampler {
    sealed interface Decision {
        data object Drop : Decision

        data class Emit(
            val ptsUsList: List<Long>,
        ) : Decision
    }

    private var firstSourcePtsUs: Long = Long.MIN_VALUE
    private var cfrIndex: Int = 0

    fun evaluate(
        sourcePtsUs: Long,
        cfrFps: Int,
    ): Decision {
        if (firstSourcePtsUs == Long.MIN_VALUE) {
            firstSourcePtsUs = sourcePtsUs
        }
        val relPtsUs = (sourcePtsUs - firstSourcePtsUs).coerceAtLeast(0L)
        val rate = cfrFps.coerceAtLeast(1)
        val frameStepUs = 1_000_000.0 / rate
        val halfStepUs = Math.round(frameStepUs / 2.0)
        var nextCfrPtsUs = ProxyDecisionPolicy.cfrTimestamp(cfrIndex, rate)
        if (relPtsUs < nextCfrPtsUs - halfStepUs) {
            return Decision.Drop
        }
        val slots = ArrayList<Long>(2)
        while (nextCfrPtsUs <= relPtsUs + halfStepUs && slots.size < MAX_DUPLICATE_FRAMES_PER_GAP) {
            slots.add(nextCfrPtsUs)
            cfrIndex++
            nextCfrPtsUs = ProxyDecisionPolicy.cfrTimestamp(cfrIndex, rate)
        }
        if (slots.isEmpty()) {
            // Should not happen given the guard above, but be safe: emit next slot.
            slots.add(nextCfrPtsUs)
            cfrIndex++
        }
        if (slots.size == MAX_DUPLICATE_FRAMES_PER_GAP && nextCfrPtsUs <= relPtsUs + halfStepUs) {
            val fastForward = (relPtsUs / frameStepUs).roundToInt().coerceAtLeast(cfrIndex)
            cfrIndex = fastForward
        }
        return Decision.Emit(slots)
    }

    companion object {
        const val MAX_DUPLICATE_FRAMES_PER_GAP: Int = 10
    }
}
