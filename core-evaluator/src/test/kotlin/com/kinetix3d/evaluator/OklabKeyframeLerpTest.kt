package com.kinetix3d.evaluator

import com.kinetix3d.model.Color4f
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.OklabColor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OklabKeyframeLerpTest {
    private val colorCurve =
        KeyframeCurve(
            listOf(
                Keyframe(0L, Color4f(0f, 0f, 0f, 0f)),
                Keyframe(1_000_000L, Color4f(1f, 0.5f, 0.25f, 1f)),
            ),
        )

    @Test
    fun `evaluateColor default equals LINEAR_RGBA (KeyframeEvaluatorTest invariant)`() {
        // KeyframeEvaluatorTest.kt:141 invariant preserved.
        val linearCurve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, Color4f(0f, 0f, 0f, 0f)),
                    Keyframe(1_000_000L, Color4f(1f, 0.5f, 0.25f, 1f)),
                ),
            )
        assertEquals(Color4f(0.5f, 0.25f, 0.125f, 0.5f), KeyframeEvaluator.evaluateColor(linearCurve, 500_000L))

        // 2-arg overload == explicit LINEAR_RGBA == Color4fKeyframeLerp
        assertEquals(
            KeyframeEvaluator.evaluateColor(colorCurve, 500_000L),
            KeyframeEvaluator.evaluateColor(colorCurve, 500_000L, ColorInterpolationSpace.LINEAR_RGBA),
        )
        assertEquals(
            KeyframeEvaluator.evaluate(colorCurve, 500_000L, Color4fKeyframeLerp),
            KeyframeEvaluator.evaluateColor(colorCurve, 500_000L),
        )
    }

    @Test
    fun `OKLAB space matches OklabColor lerpOklab`() {
        val from = Color4f(0f, 0f, 0f, 0f)
        val to = Color4f(1f, 0.5f, 0.25f, 1f)
        val t = 0.5f
        val curve = KeyframeCurve(listOf(Keyframe(0L, from), Keyframe(1_000_000L, to)))

        val viaEvaluator = KeyframeEvaluator.evaluateColor(curve, 500_000L, ColorInterpolationSpace.OKLAB)
        val viaLerp = OklabColor.lerpOklab(from, to, t)
        val viaObject = OklabColor4fKeyframeLerp.lerp(from, to, t)

        assertEquals(viaLerp, viaEvaluator)
        assertEquals(viaLerp, viaObject)
        assertTrue(
            abs(viaEvaluator.r - viaLerp.r) < 1e-6f &&
                abs(viaEvaluator.g - viaLerp.g) < 1e-6f &&
                abs(viaEvaluator.b - viaLerp.b) < 1e-6f &&
                abs(viaEvaluator.a - viaLerp.a) < 1e-6f,
        )
    }

    @Test
    fun `ColorInterpolationSpace entries`() {
        assertEquals(
            setOf(ColorInterpolationSpace.LINEAR_RGBA, ColorInterpolationSpace.OKLAB),
            ColorInterpolationSpace.entries.toSet(),
        )
    }

    @Test
    fun `OKLAB differs from LINEAR_RGBA on saturated endpoints`() {
        val curve =
            KeyframeCurve(listOf(Keyframe(0L, Color4f(1f, 0f, 0f, 1f)), Keyframe(1_000_000L, Color4f(0f, 1f, 1f, 1f))))
        val linear = KeyframeEvaluator.evaluateColor(curve, 500_000L, ColorInterpolationSpace.LINEAR_RGBA)
        val oklab = KeyframeEvaluator.evaluateColor(curve, 500_000L, ColorInterpolationSpace.OKLAB)
        assertTrue(linear != oklab)
    }
}
