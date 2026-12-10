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
        // GL vUv.y = 0 is the bottom: +posY (Compose downward drag) samples
        // higher src.y, so -0.1 (drag up) samples lower src.y.
        assertNear(0.25f, 0.4f, apply(m, 0.5f, 0.5f))
        assertNear(-0.25f, -0.1f, apply(m, 0f, 0f))
    }

    @Test
    fun buildUvMatrixPositivePosYShiftsImageDownInGlSpace() {
        val m = ClipTransformMath.buildUvMatrix(ResolvedClipTransform(posY = 0.25f))
        // src.y = out.y + 0.25: content moves down on screen (+posY drag down).
        assertNear(0.5f, 0.75f, apply(m, 0.5f, 0.5f))
        assertNear(0.5f, 0.25f, apply(m, 0.5f, 0f))
        assertNear(0.25f, 0.5f, apply(m, 0.25f, 0.25f))
    }

    @Test
    fun buildUvMatrixAspectCorrectedRotationPreservesPhysicalDistances() {
        val aspect = 16f / 9f
        val m =
            ClipTransformMath.buildUvMatrix(
                ResolvedClipTransform(rotationZDeg = 90f),
                aspectRatio = aspect,
            )
        // Physical vector (0.5*aspect, 0) rotates to (0, -0.5*aspect) in UV.
        assertNear(0.5f, 0.5f - 0.5f * aspect, apply(m, 1f, 0.5f))
        // Physical vector (0, 0.5) rotates to (0.5, 0) i.e. 0.5/aspect in UV x.
        assertNear(0.5f + 0.5f / aspect, 0.5f, apply(m, 0.5f, 1f))
        assertNear(0.5f, 0.5f, apply(m, 0.5f, 0.5f))

        // Zero shear: physical distance between the two points above is preserved.
        val p1 = apply(m, 1f, 0.5f)
        val p2 = apply(m, 0.5f, 1f)

        fun physicalDistance(
            a: Pair<Float, Float>,
            b: Pair<Float, Float>,
        ): Float {
            val dx = (b.first - a.first) * aspect
            val dy = b.second - a.second
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }
        val before = physicalDistance(1f to 0.5f, 0.5f to 1f)
        val after = physicalDistance(p1, p2)
        assertTrue(abs(before - after) < 1e-4f, "physical distance $before vs $after")
    }

    @Test
    fun buildUvMatrixMultiTileCentersOnCompositionPivot() {
        // Tile covering the bottom-right quadrant of the composition:
        // local (0,0) is the composition centre (0.5, 0.5) in full UV.
        val m =
            ClipTransformMath.buildUvMatrix(
                ResolvedClipTransform(scaleX = 2f, scaleY = 2f),
                tileOffsetX = 0.5f,
                tileOffsetY = 0.5f,
                tileScaleX = 0.5f,
                tileScaleY = 0.5f,
            )
        // Composition centre is the pivot: it maps to itself in tile UV.
        assertNear(0f, 0f, apply(m, 0f, 0f))
        // Full (1,1) -> inverse-scale around (0.5,0.5) -> full (0.75,0.75)
        // -> tile-local ((0.75-0.5)/0.5, ...) = (0.5, 0.5).
        assertNear(0.5f, 0.5f, apply(m, 1f, 1f))
        assertNear(0.5f, 0f, apply(m, 1f, 0f))
        assertNear(0f, 0.5f, apply(m, 0f, 1f))
        // Tile identity round-trips when the clip transform is identity.
        val identityTile =
            ClipTransformMath.buildUvMatrix(
                ResolvedClipTransform(),
                tileOffsetX = 0.25f,
                tileOffsetY = 0.5f,
                tileScaleX = 0.25f,
                tileScaleY = 0.5f,
            )
        assertNear(0.3f, 0.7f, apply(identityTile, 0.3f, 0.7f))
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
    fun committingScaleZTwiceDoesNotRunAwayExponentially() {
        val overrides =
            TransientOverrideMap.of(
                mapOf(OverrideKey("clip1", "transform.scale.z") to 2f),
            )
        val first = ClipTransformMath.applyCommittedOverrides(TransformBlock(), overrides, "clip1")
        assertEquals(Vec3(1f, 1f, 2f), first.scale)
        // Committing the same scale.z a second time must keep Vec3(1,1,2):
        // scale.z is stored independently, never baked into scale.x/y.
        val second = ClipTransformMath.applyCommittedOverrides(first, overrides, "clip1")
        assertEquals(Vec3(1f, 1f, 2f), second.scale)

        val resolved = ClipTransformMath.resolveTransform(second, TransientOverrideMap.EMPTY, "clip1")
        assertFloatNear(2f, resolved.scaleX)
        assertFloatNear(2f, resolved.scaleY)
    }

    @Test
    fun applyCommittedOverridesStoresScaleAxesIndependently() {
        val base = TransformBlock(scale = Vec3(1f, 1f, 3f))
        val committed =
            TransientOverrideMap.of(
                mapOf(OverrideKey("clip1", "transform.scale.x") to 2f),
            )
        val updated = ClipTransformMath.applyCommittedOverrides(base, committed, "clip1")
        // scale.x committed independently; stored scale.z stays 3 and is only
        // applied to the resolved output (2 * 3), not rewritten into scale.x.
        assertEquals(Vec3(2f, 1f, 3f), updated.scale)
        val resolved = ClipTransformMath.resolveTransform(updated, TransientOverrideMap.EMPTY, "clip1")
        assertFloatNear(6f, resolved.scaleX)
        assertFloatNear(3f, resolved.scaleY)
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

    @Test
    fun animatedCurvesEvaluateAndOverridePrecedence() {
        val base =
            TransformBlock(
                curves =
                    mapOf(
                        "posX" to
                            com.kinetix3d.model.KeyframeCurve(
                                listOf(
                                    com.kinetix3d.model.Keyframe(0L, 0f),
                                    com.kinetix3d.model.Keyframe(2_000_000L, 1f),
                                ),
                            ),
                        "opacity" to
                            com.kinetix3d.model.KeyframeCurve(
                                listOf(
                                    com.kinetix3d.model.Keyframe(0L, 1f),
                                    com.kinetix3d.model.Keyframe(2_000_000L, 0f),
                                ),
                            ),
                        "scaleX" to
                            com.kinetix3d.model.KeyframeCurve(
                                listOf(
                                    com.kinetix3d.model.Keyframe(0L, 1f),
                                    com.kinetix3d.model.Keyframe(2_000_000L, 2f),
                                ),
                            ),
                    ),
            )
        val atMid = ClipTransformMath.resolveTransform(base, TransientOverrideMap.EMPTY, "c", 1_000_000L)
        assertFloatNear(0.5f, atMid.posX)
        assertFloatNear(0.5f, atMid.opacity)
        assertFloatNear(1.5f, atMid.scaleX)
        val overridden =
            ClipTransformMath.resolveTransform(
                base,
                TransientOverrideMap.of(
                    mapOf(OverrideKey("c", ClipTransformMath.PROP_POS_X) to 0.9f),
                ),
                "c",
                1_000_000L,
            )
        assertFloatNear(0.9f, overridden.posX)
        assertFalse(ClipTransformMath.isIdentity(atMid))
    }

    @Test
    fun identityFalseForOpacityFlipEdge() {
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(opacity = 0.5f)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(flipH = true)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(flipV = true)))
        assertFalse(ClipTransformMath.isIdentity(ResolvedClipTransform(edgeMode = 2)))
    }

    @Test
    fun flipMirrorsWithoutCollapsingScale() {
        val m = ClipTransformMath.buildUvMatrix(ResolvedClipTransform(scaleX = 2f, flipH = true))
        // center maps to center; left/right mirrored
        assertNear(0.5f, 0.5f, apply(m, 0.5f, 0.5f))
        val left = apply(m, 0f, 0.5f)
        val right = apply(m, 1f, 0.5f)
        assertTrue(kotlin.math.abs(left.first - right.first) > 0.4f)
    }

    @Test
    fun fullFrameTileSamplesExactSubregion() {
        val t = ResolvedClipTransform()
        val full = ClipTransformMath.buildUvMatrix(t, tileOffsetX = 0.5f, tileScaleX = 0.5f, sourceIsFullFrame = true)
        // tile-local (0,0) -> full (0.5,0)
        assertNear(0.5f, 0f, apply(full, 0f, 0f))
        assertNear(1f, 1f, apply(full, 1f, 1f))
    }

    @Test
    fun applyCommittedOpacityClampAndAutoKeyframe() {
        val base =
            TransformBlock(
                curves =
                    mapOf(
                        "posX" to
                            com.kinetix3d.model.KeyframeCurve(
                                listOf(
                                    com.kinetix3d.model.Keyframe(0L, 0f),
                                    com.kinetix3d.model.Keyframe(2_000_000L, 0f),
                                ),
                            ),
                    ),
            )
        val committed =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey("c", ClipTransformMath.PROP_POS_X) to 0.3f,
                    OverrideKey("c", ClipTransformMath.PROP_OPACITY) to 1.5f,
                ),
            )
        val out = ClipTransformMath.applyCommittedOverrides(base, committed, "c", 1_000_000L)
        assertFloatNear(1f, out.opacity)
        val curve = out.curves["posX"]!!
        assertTrue(curve.keyframes.any { it.timeUs == 1_000_000L && kotlin.math.abs(it.value - 0.3f) < 1e-4f })
        assertTrue(curve.keyframes.zipWithNext().all { it.second.timeUs > it.first.timeUs })
    }

    @Test
    fun selectOverlaySpillsToV3() {
        fun clip(
            id: String,
            track: String,
            start: Long,
            dur: Long,
            payload: com.kinetix3d.model.ClipPayload,
            asset: String?,
        ) = com.kinetix3d.model.ClipNode(
            clipId = id,
            trackId = track,
            timelineInUs = start,
            timelineOutUs = start + dur,
            assetId = asset,
            payload = payload,
        )

        fun track(id: String) = com.kinetix3d.model.TrackNode(trackId = id, type = com.kinetix3d.model.TrackType.VIDEO)
        val comp =
            com.kinetix3d.model.CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = com.kinetix3d.model.CompSettings(1280, 720, 30.0),
                clips =
                    kotlinx.collections.immutable.persistentMapOf(
                        "v1" to clip("v1", "V1", 0L, 6_000_000L, com.kinetix3d.model.VideoClipPayload, "a1"),
                        "title" to
                            clip(
                                "title",
                                "V2",
                                2_000_000L,
                                4_000_000L,
                                com.kinetix3d.model.TextClipPayload(com.kinetix3d.model.TextSource("T")),
                                null,
                            ),
                        "vid" to clip("vid", "V3", 2_000_000L, 3_000_000L, com.kinetix3d.model.VideoClipPayload, "a2"),
                    ),
                tracks = kotlinx.collections.immutable.persistentListOf(track("V1"), track("V2"), track("V3")),
            )
        assertEquals("vid", selectOverlayVideoClip(comp, 3_000_000L)?.clipId)
        assertEquals("title", selectOverlayVideoClip(comp, 5_500_000L)?.clipId)
        assertEquals("title", selectOverlayVideoClip(comp, 10_000_000L, "title")?.clipId)
    }
}
