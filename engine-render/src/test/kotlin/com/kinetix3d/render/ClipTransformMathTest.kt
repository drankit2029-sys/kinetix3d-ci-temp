package com.kinetix3d.render

import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.Quaternion
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.model.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClipTransformMathTest {
    private fun apply(
        matrix: FloatArray,
        x: Float,
        y: Float,
    ): Pair<Float, Float> {
        val px = matrix[0] * x + matrix[3] * y + matrix[6]
        val py = matrix[1] * x + matrix[4] * y + matrix[7]
        val pw = matrix[2] * x + matrix[5] * y + matrix[8]
        return (px / pw) to (py / pw)
    }

    private fun assertNear(
        expectedX: Float,
        expectedY: Float,
        actual: Pair<Float, Float>,
    ) {
        assertTrue(abs(expectedX - actual.first) < 1e-4f, "x $expectedX vs ${actual.first}")
        assertTrue(abs(expectedY - actual.second) < 1e-4f, "y $expectedY vs ${actual.second}")
    }

    private fun assertFloatNear(
        expected: Float,
        actual: Float,
    ) {
        assertTrue(abs(expected - actual) < 1e-4f, "$expected vs $actual")
    }

    private fun zRotation(deg: Float): Quaternion =
        Quaternion.fromAxisAngle(Vec3(0f, 0f, 1f), Math.toRadians(deg.toDouble()).toFloat())

    @Test
    fun identityDetection() {
        assertTrue(ClipTransformMath.isIdentity(ResolvedClipTransform()))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(posX = 0.25f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(scaleX = 2f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(rotationZDeg = 45f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(anchorX = 0.1f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(posY = -0.1f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(scaleY = 0.5f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(anchorY = 0.1f)))
    }

    @Test
    fun buildUvMatrixIdentityMapsCenterAndCorners() {
        val m = ClipTransformMath.buildUvMatrix(ResolvedClipTransform())
        assertEquals(9, m.size)
        assertNear(0.5f, 0.5f, apply(m, 0.5f, 0.5f))
        assertNear(0f, 0f, apply(m, 0f, 0f))
        assertNear(1f, 1f, apply(m, 1f, 1f))
        assertNear(1f, 0f, apply(m, 1f, 0f))
    }

    @Test
    fun buildUvMatrixTranslationShiftsSourceSampling() {
        val m =
            ClipTransformMath.buildUvMatrix(
                ResolvedClipTransform(posX = 0.25f, posY = -0.1f),
            )
        assertNear(0.25f, 0.6f, apply(m, 0.5f, 0.5f))
        assertNear(-0.25f, 0.1f, apply(m, 0f, 0f))
    }

    @Test
    fun buildUvMatrixScalingZoomsAroundCenter() {
        val m =
            ClipTransformMath.buildUvMatrix(
                ResolvedClipTransform(scaleX = 2f, scaleY = 2f),
            )
        assertNear(0.5f, 0.5f, apply(m, 0.5f, 0.5f))
        assertNear(0.25f, 0.25f, apply(m, 0f, 0f))
        assertNear(0.75f, 0.75f, apply(m, 1f, 1f))
    }

    @Test
    fun buildUvMatrixRotation90And180() {
        val m90 = ClipTransformMath.buildUvMatrix(ResolvedClipTransform(rotationZDeg = 90f))
        assertNear(0.5f, 0.5f, apply(m90, 0.5f, 0.5f))
        assertNear(0.5f, 0f, apply(m90, 1f, 0.5f))
        assertNear(1f, 0.5f, apply(m90, 0.5f, 1f))

        val m180 = ClipTransformMath.buildUvMatrix(ResolvedClipTransform(rotationZDeg = 180f))
        assertNear(0.5f, 0.5f, apply(m180, 0.5f, 0.5f))
        assertNear(0f, 0.5f, apply(m180, 1f, 0.5f))
        assertNear(0.5f, 1f, apply(m180, 0.5f, 0f))
    }

    @Test
    fun resolveTransformOverridesWinOverBase() {
        val base =
            TransformBlock(
                position = Vec3(0.1f, 0.2f, 0f),
                anchor = Vec3(0.05f, -0.05f, 0f),
                rotation = zRotation(10f),
                scale = Vec3(1f, 1f, 1f),
            )
        val overrides =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey("clip1", "transform.pos.x") to 0.5f,
                    OverrideKey("clip1", "transform.rotation.z") to 90f,
                    OverrideKey("clip1", "transform.scale.x") to 3f,
                    OverrideKey("clip1", "transform.anchor.y") to -0.25f,
                ),
            )
        val resolved = ClipTransformMath.resolveTransform(base, overrides, "clip1")
        assertFloatNear(0.5f, resolved.posX)
        assertFloatNear(0.2f, resolved.posY)
        assertFloatNear(3f, resolved.scaleX)
        assertFloatNear(1f, resolved.scaleY)
        assertFloatNear(90f, resolved.rotationZDeg)
        assertFloatNear(0.05f, resolved.anchorX)
        assertFloatNear(-0.25f, resolved.anchorY)
    }

    @Test
    fun resolveTransformBlankTargetFallsBackToFirstMatchingPath() {
        val overrides =
            TransientOverrideMap.of(
                mapOf(OverrideKey("anyTarget", "transform.pos.x") to 0.42f),
            )
        val resolved = ClipTransformMath.resolveTransform(TransformBlock(), overrides, "")
        assertFloatNear(0.42f, resolved.posX)
    }

    @Test
    fun mergeAndOfHelpers() {
        val empty = TransientOverrideMap.of(emptyMap())
        assertTrue(empty.isEmpty)
        assertTrue(empty === TransientOverrideMap.EMPTY)

        val a =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey("clip1", "transform.pos.x") to 1f,
                    OverrideKey("clip1", "transform.pos.y") to 1f,
                ),
            )
        val b =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey("clip1", "transform.pos.x") to 2f,
                    OverrideKey("clip1", "transform.scale.y") to 4f,
                ),
            )
        assertTrue(a.merge(TransientOverrideMap.EMPTY) === a)
        assertTrue(TransientOverrideMap.EMPTY.merge(b) === b)

        val merged = a.merge(b)
        assertEquals(2f, merged[OverrideKey("clip1", "transform.pos.x")])
        assertEquals(1f, merged[OverrideKey("clip1", "transform.pos.y")])
        assertEquals(4f, merged[OverrideKey("clip1", "transform.scale.y")])

        val resolved = ClipTransformMath.resolveTransform(TransformBlock(), merged, "clip1")
        assertFloatNear(2f, resolved.posX)
        assertFloatNear(1f, resolved.posY)
        assertFloatNear(1f, resolved.scaleX)
        assertFloatNear(4f, resolved.scaleY)
    }

    @Test
    fun resolveTransformUniformScaleZMultiplier() {
        val overrides =
            TransientOverrideMap.of(
                mapOf(OverrideKey("clip1", "transform.scale.z") to 2f),
            )
        val resolved = ClipTransformMath.resolveTransform(TransformBlock(), overrides, "clip1")
        assertFloatNear(2f, resolved.scaleX)
        assertFloatNear(2f, resolved.scaleY)
    }

    @Test
    fun nonFiniteAndZeroScaleAreClampedWithoutNaNMatrix() {
        val overrides =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey("clip1", "transform.pos.x") to Float.NaN,
                    OverrideKey("clip1", "transform.pos.y") to Float.POSITIVE_INFINITY,
                    OverrideKey("clip1", "transform.scale.x") to 0f,
                    OverrideKey("clip1", "transform.scale.y") to Float.POSITIVE_INFINITY,
                    OverrideKey("clip1", "transform.rotation.z") to Float.NaN,
                    OverrideKey("clip1", "transform.anchor.x") to Float.NEGATIVE_INFINITY,
                ),
            )
        val resolved = ClipTransformMath.resolveTransform(TransformBlock(), overrides, "clip1")
        assertFloatNear(0f, resolved.posX)
        assertFloatNear(0f, resolved.posY)
        assertEquals(ClipTransformMath.MIN_SAFE_SCALE, resolved.scaleX)
        assertFloatNear(1f, resolved.scaleY)
        assertFloatNear(0f, resolved.rotationZDeg)
        assertFloatNear(0f, resolved.anchorX)
        assertTrue(resolved.scaleX >= ClipTransformMath.MIN_SAFE_SCALE)
        assertTrue(resolved.scaleX <= ClipTransformMath.MAX_SAFE_SCALE)
        assertTrue(resolved.scaleY >= ClipTransformMath.MIN_SAFE_SCALE)
        assertTrue(resolved.scaleY <= ClipTransformMath.MAX_SAFE_SCALE)

        val huge =
            ClipTransformMath.resolveTransform(
                TransformBlock(),
                TransientOverrideMap.of(
                    mapOf(OverrideKey("clip1", "transform.scale.x") to 1000f),
                ),
                "clip1",
            )
        assertEquals(ClipTransformMath.MAX_SAFE_SCALE, huge.scaleX)

        val matrix = ClipTransformMath.buildUvMatrix(resolved)
        assertTrue(matrix.all { it.isFinite() })

        val direct =
            ClipTransformMath.buildUvMatrix(
                ResolvedClipTransform(
                    posX = Float.NaN,
                    scaleX = 0f,
                    scaleY = Float.POSITIVE_INFINITY,
                    rotationZDeg = Float.NaN,
                ),
            )
        assertTrue(direct.all { it.isFinite() })
    }

    @Test
    fun applyCommittedOverridesRoundTrips() {
        val base = TransformBlock()
        val committed =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey("clip1", "transform.pos.x") to 0.25f,
                    OverrideKey("clip1", "transform.pos.y") to -0.1f,
                    OverrideKey("clip1", "transform.pos.z") to 0.7f,
                    OverrideKey("clip1", "transform.scale.x") to 2f,
                    OverrideKey("clip1", "transform.scale.y") to 3f,
                    OverrideKey("clip1", "transform.rotation.z") to 90f,
                    OverrideKey("clip1", "transform.anchor.x") to 0.1f,
                    OverrideKey("clip1", "transform.anchor.y") to -0.2f,
                    OverrideKey("clip1", "transform.anchor.z") to 0.4f,
                ),
            )
        val updated = ClipTransformMath.applyCommittedOverrides(base, committed, "clip1")
        assertFloatNear(0.25f, updated.position.x)
        assertFloatNear(-0.1f, updated.position.y)
        assertFloatNear(0.7f, updated.position.z)
        assertFloatNear(2f, updated.scale.x)
        assertFloatNear(3f, updated.scale.y)
        assertFloatNear(0.1f, updated.anchor.x)
        assertFloatNear(-0.2f, updated.anchor.y)
        assertFloatNear(0.4f, updated.anchor.z)
        assertFloatNear(90f, ClipTransformMath.extractRotationZDeg(updated.rotation))

        val resolved = ClipTransformMath.resolveTransform(updated, TransientOverrideMap.EMPTY, "clip1")
        assertFloatNear(0.25f, resolved.posX)
        assertFloatNear(-0.1f, resolved.posY)
        assertFloatNear(2f, resolved.scaleX)
        assertFloatNear(3f, resolved.scaleY)
        assertFloatNear(90f, resolved.rotationZDeg)
        assertFloatNear(0.1f, resolved.anchorX)
        assertFloatNear(-0.2f, resolved.anchorY)
        assertFalse(ClipTransformMath.isIdentity(resolved))
    }

    @Test
    fun extractRotationZDegInvertsZQuaternionConstruction() {
        assertFloatNear(0f, ClipTransformMath.extractRotationZDeg(Quaternion.IDENTITY))
        assertFloatNear(90f, ClipTransformMath.extractRotationZDeg(zRotation(90f)))
        assertFloatNear(180f, ClipTransformMath.extractRotationZDeg(zRotation(180f)))
        assertFloatNear(-45f, ClipTransformMath.extractRotationZDeg(zRotation(-45f)))
        assertFloatNear(30f, ClipTransformMath.extractRotationZDeg(zRotation(30f)))
    }
}
