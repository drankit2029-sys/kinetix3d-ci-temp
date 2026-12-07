package com.kinetix3d.render

import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.TimeRemapSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VelocityTimeRemapEvalTest {
    private fun clip(
        timeRemap: TimeRemapSpec = TimeRemapSpec.ConstantRate(1f),
        reversed: Boolean = false,
        sourceInUs: Long = 500_000L,
        sourceOutUs: Long = 2_500_000L,
    ): ClipNode =
        ClipNode(
            clipId = "c1",
            trackId = "V1",
            timelineInUs = 1_000_000L,
            timelineOutUs = 3_000_000L,
            sourceInUs = sourceInUs,
            sourceOutUs = sourceOutUs,
            timeRemap = timeRemap,
            reversed = reversed,
        )

    @Test
    fun constantRateOneMapsLinearlyFromSourceIn() {
        val c = clip()
        assertEquals(500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 1_000_000L))
        assertEquals(1_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 2_000_000L))
        assertEquals(2_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 3_000_000L))
    }

    @Test
    fun constantRateTwoAdvancesTwiceAsFastAndClampsToSpan() {
        val c = clip(timeRemap = TimeRemapSpec.ConstantRate(2f))
        // 0.5s into the clip at 2x -> 1.0s of source consumed.
        assertEquals(1_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 1_500_000L))
        // 1.5s into the clip at 2x would be 3.0s of source: clamped to span end.
        assertEquals(2_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 2_500_000L))
    }

    @Test
    fun nonFiniteRateFallsBackToUnitRate() {
        val c = clip(timeRemap = TimeRemapSpec.ConstantRate(Float.POSITIVE_INFINITY))
        assertEquals(1_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 2_000_000L))
    }

    @Test
    fun reversedClipWalksSourceBackwards() {
        val c = clip(reversed = true)
        assertEquals(2_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 1_000_000L))
        assertEquals(2_000_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 1_500_000L))
        assertEquals(500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 3_000_000L))
    }

    @Test
    fun velocityBezierMidpointDiffersFromLinear() {
        // Velocity ramps 0.5x -> 2x: early playback is slow, so at the timeline
        // midpoint less than half the source span has been consumed (< linear).
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0.5f, Easing.Linear),
                    Keyframe(2_000_000L, 2f, Easing.Linear),
                ),
            )
        val c = clip(timeRemap = TimeRemapSpec.VelocityBezierCurve(curve))
        val mid = ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 2_000_000L)
        val linearMid = ClipTimeRemapEvaluator.evaluateSourcePtsUs(clip(), 2_000_000L)
        assertTrue(mid < linearMid, "velocity mid $mid should lag linear mid $linearMid")
        assertTrue(mid > 500_000L, "velocity mid $mid should be past sourceIn")
        assertEquals(500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 1_000_000L))
        assertEquals(2_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 3_000_000L))
    }

    @Test
    fun velocityCurveWithFewerThanTwoKeyframesFallsBackToLinear() {
        val curve = KeyframeCurve(listOf(Keyframe(0L, 4f, Easing.Linear)))
        val c = clip(timeRemap = TimeRemapSpec.VelocityBezierCurve(curve))
        assertEquals(1_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 2_000_000L))
    }

    @Test
    fun playheadOutsideClipAndZeroSpanAreSafe() {
        val c = clip()
        assertEquals(500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 0L))
        assertEquals(2_500_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, 9_000_000L))

        val zeroSpan = clip(sourceInUs = 1_000_000L, sourceOutUs = 1_000_000L)
        assertEquals(1_000_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(zeroSpan, 2_000_000L))
        val zeroSpanVelocity =
            clip(
                timeRemap =
                    TimeRemapSpec.VelocityBezierCurve(
                        KeyframeCurve(
                            listOf(
                                Keyframe(0L, 0.5f),
                                Keyframe(2_000_000L, 2f),
                            ),
                        ),
                    ),
                sourceInUs = 1_000_000L,
                sourceOutUs = 1_000_000L,
            )
        assertEquals(1_000_000L, ClipTimeRemapEvaluator.evaluateSourcePtsUs(zeroSpanVelocity, 2_000_000L))
    }
}
