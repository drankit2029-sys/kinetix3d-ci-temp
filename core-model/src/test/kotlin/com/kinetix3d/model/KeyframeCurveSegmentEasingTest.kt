package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals

class KeyframeCurveSegmentEasingTest {
    @Test
    fun threeKeyframeNonFinalLinearDoesNotInherit() {
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.Linear),
                    Keyframe(1_000_000L, 1f, Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)),
                    Keyframe(2_000_000L, 2f, Easing.Linear),
                ),
            )
        assertEquals(Easing.Linear, curve.segmentEasing(0))
        assertEquals(Easing.CubicBezier(0.42f, 0f, 0.58f, 1f), curve.segmentEasing(1))
    }

    @Test
    fun legacyTwoKeyframePreservesTargetEasing() {
        val bezier = Easing.CubicBezier(0.19f, 1f, 0.22f, 1f)
        val curve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.Linear),
                    Keyframe(1_000_000L, 1f, bezier),
                ),
            )
        assertEquals(bezier, curve.segmentEasing(0))
    }
}
