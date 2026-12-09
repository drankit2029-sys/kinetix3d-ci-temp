package com.kinetix3d.render

import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.TextClipPayload
import com.kinetix3d.model.TextSource
import com.kinetix3d.model.TimeRemapSpec
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.VideoClipPayload
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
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
    fun selectBaseVideoClipIgnoresV2TextOverlayAheadOfV1InMapOrder() {
        // TASK-007I-C §1.1: the V2 TextClipPayload "Title" (2s..6s) sits ahead of
        // the V1 VideoClipPayload "Winter Olympics" (0s..8s) in map order; the
        // base-video selection must stay pinned to Winter Olympics at t=3s so
        // the preview source never rewinds to 20ms / jumps to 6020ms.
        val settings = CompSettings(width = 3840, height = 2160, fps = 60.0)
        val comp =
            CompositionGraph(
                compositionId = "main",
                name = "Demo Edit",
                settings = settings,
                clips =
                    persistentMapOf(
                        "Title" to
                            ClipNode(
                                clipId = "Title",
                                trackId = "V2",
                                timelineInUs = 2_000_000L,
                                timelineOutUs = 6_000_000L,
                                payload = TextClipPayload(TextSource("Title")),
                            ),
                        "Winter Olympics" to
                            ClipNode(
                                clipId = "Winter Olympics",
                                trackId = "V1",
                                timelineInUs = 0L,
                                timelineOutUs = 8_000_000L,
                                payload = VideoClipPayload,
                            ),
                    ),
                tracks =
                    persistentListOf(
                        TrackNode("V2", TrackType.VIDEO),
                        TrackNode("V1", TrackType.VIDEO),
                    ),
            )
        val activeClip = selectBaseVideoClip(comp, 3_000_000L)
        assertEquals("Winter Olympics", activeClip?.clipId)
        assertEquals(
            3_000_000L,
            ClipTimeRemapEvaluator.evaluateSourcePtsUs(activeClip!!, 3_000_000L),
        )
    }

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
    fun repeatedVelocityCallsWithSameCurveReturnIdenticalCachedResults() {
        // FIX-004 §0.2.4: the lock-free cached SpeedRampIntegrator must make
        // repeated 60 fps evaluations with the same curve identical and clean.
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0.5f, Easing.Linear),
                    Keyframe(1_000_000L, 2f, Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)),
                    Keyframe(2_000_000L, 1f, Easing.Linear),
                ),
            )
        val c = clip(timeRemap = TimeRemapSpec.VelocityBezierCurve(curve))
        val playheads = listOf(1_000_000L, 1_250_000L, 1_500_000L, 2_000_000L, 2_500_000L, 3_000_000L)
        val firstPass = playheads.map { ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, it) }
        // Second pass hits the cached integrator: results must be identical.
        val secondPass = playheads.map { ClipTimeRemapEvaluator.evaluateSourcePtsUs(c, it) }
        assertEquals(firstPass, secondPass)
        // A fresh clip carrying an equal curve also resolves through the cache.
        val equalCurveClip = clip(timeRemap = TimeRemapSpec.VelocityBezierCurve(curve.copy()))
        assertEquals(
            firstPass,
            playheads.map { ClipTimeRemapEvaluator.evaluateSourcePtsUs(equalCurveClip, it) },
        )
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
