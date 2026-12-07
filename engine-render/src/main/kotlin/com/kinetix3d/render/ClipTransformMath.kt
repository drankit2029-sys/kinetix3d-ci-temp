/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM clip-transform resolution and inverse UV matrix math.
 * Zero android.* imports so this file is unit-testable on the JVM.
 */

package com.kinetix3d.render

import com.kinetix3d.model.Quaternion
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.model.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Resolved 2D clip transform in UV/normalized units (rotation in degrees). */
data class ResolvedClipTransform(
    val posX: Float = 0f,
    val posY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationZDeg: Float = 0f,
    val anchorX: Float = 0f,
    val anchorY: Float = 0f,
)

object ClipTransformMath {
    const val MIN_SAFE_SCALE: Float = 0.05f
    const val MAX_SAFE_SCALE: Float = 16.0f

    private const val PROP_POS_X = "transform.pos.x"
    private const val PROP_POS_Y = "transform.pos.y"
    private const val PROP_POS_Z = "transform.pos.z"
    private const val PROP_SCALE_X = "transform.scale.x"
    private const val PROP_SCALE_Y = "transform.scale.y"
    private const val PROP_SCALE_Z = "transform.scale.z"
    private const val PROP_ROTATION_Z = "transform.rotation.z"
    private const val PROP_ANCHOR_X = "transform.anchor.x"
    private const val PROP_ANCHOR_Y = "transform.anchor.y"
    private const val PROP_ANCHOR_Z = "transform.anchor.z"

    fun isIdentity(
        t: ResolvedClipTransform,
        eps: Float = 1e-4f,
    ): Boolean =
        abs(t.posX) <= eps &&
            abs(t.posY) <= eps &&
            abs(t.scaleX - 1f) <= eps &&
            abs(t.scaleY - 1f) <= eps &&
            abs(t.rotationZDeg) <= eps &&
            abs(t.anchorX) <= eps &&
            abs(t.anchorY) <= eps

    /**
     * Inverse of Z-axis quaternion construction: for a quaternion built as
     * `fromAxisAngle(Vec3(0,0,1), thetaRad)`, `z = sin(theta/2)` and
     * `w = cos(theta/2)`, so `thetaDeg = 2 * atan2(z, w)` in degrees.
     */
    fun extractRotationZDeg(q: Quaternion): Float {
        if (!q.x.isFinite() || !q.y.isFinite() || !q.z.isFinite() || !q.w.isFinite()) return 0f
        val n = q.normalized()
        return Math.toDegrees(2.0 * atan2(n.z.toDouble(), n.w.toDouble())).toFloat()
    }

    fun resolveTransform(
        base: TransformBlock = TransformBlock(),
        overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
        targetId: String = "",
    ): ResolvedClipTransform {
        var posX = sanitize(base.position.x, 0f)
        var posY = sanitize(base.position.y, 0f)
        var scaleX = clampScale(base.scale.x)
        var scaleY = clampScale(base.scale.y)
        var rotationZDeg =
            if (
                base.rotation.x.isFinite() && base.rotation.y.isFinite() &&
                base.rotation.z.isFinite() && base.rotation.w.isFinite()
            ) {
                extractRotationZDeg(base.rotation)
            } else {
                0f
            }
        var anchorX = sanitize(base.anchor.x, 0f)
        var anchorY = sanitize(base.anchor.y, 0f)

        lookup(overrides, targetId, PROP_POS_X)?.let { posX = sanitize(it, 0f) }
        lookup(overrides, targetId, PROP_POS_Y)?.let { posY = sanitize(it, 0f) }
        lookup(overrides, targetId, PROP_SCALE_X)?.let { scaleX = clampScale(it) }
        lookup(overrides, targetId, PROP_SCALE_Y)?.let { scaleY = clampScale(it) }
        // Uniform Z scale applied only to the resolved output (never baked back
        // into scale.x/scale.y on commit, so repeated commits cannot run away).
        val scaleZ =
            lookup(overrides, targetId, PROP_SCALE_Z)?.let { clampScale(it) }
                ?: clampScale(base.scale.z)
        scaleX = clampScale(scaleX * scaleZ)
        scaleY = clampScale(scaleY * scaleZ)
        lookup(overrides, targetId, PROP_ROTATION_Z)?.let { rotationZDeg = sanitize(it, 0f) }
        lookup(overrides, targetId, PROP_ANCHOR_X)?.let { anchorX = sanitize(it, 0f) }
        lookup(overrides, targetId, PROP_ANCHOR_Y)?.let { anchorY = sanitize(it, 0f) }

        return ResolvedClipTransform(
            posX = posX,
            posY = posY,
            scaleX = scaleX,
            scaleY = scaleY,
            rotationZDeg = sanitize(rotationZDeg, 0f),
            anchorX = anchorX,
            anchorY = anchorY,
        )
    }

    /**
     * 9-element column-major 3x3 inverse UV transform mapping output UV
     * through inverse translation (-pos), inverse rotation (-rotationZ),
     * and inverse scale (1/scale) around pivot (0.5 + anchorX, 0.5 + anchorY)
     * into source UV space.
     *
     * Forward: `src -> T(pivot) * T(pos) * R(rot) * S(scale) * T(-pivot) * src`
     * Inverse: `out -> T(pivot) * S(1/scale) * R(-rot) * T(-pos) * T(-pivot) * out`
     */
    fun buildUvMatrix(
        t: ResolvedClipTransform,
        aspectRatio: Float = 1f,
        tileOffsetX: Float = 0f,
        tileOffsetY: Float = 0f,
        tileScaleX: Float = 1f,
        tileScaleY: Float = 1f,
    ): FloatArray {
        val posX = sanitize(t.posX, 0f)
        val posY = sanitize(t.posY, 0f)
        val scaleX = clampScale(t.scaleX)
        val scaleY = clampScale(t.scaleY)
        val rotationZDeg = sanitize(t.rotationZDeg, 0f)
        val pivotX = 0.5f + sanitize(t.anchorX, 0f)
        val pivotY = 0.5f + sanitize(t.anchorY, 0f)
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
        val safeTileScaleX = if (tileScaleX.isFinite() && tileScaleX > 0f) tileScaleX else 1f
        val safeTileScaleY = if (tileScaleY.isFinite() && tileScaleY > 0f) tileScaleY else 1f
        val safeTileOffsetX = sanitize(tileOffsetX, 0f)
        val safeTileOffsetY = sanitize(tileOffsetY, 0f)

        val rad = Math.toRadians(rotationZDeg.toDouble()).toFloat()
        val invRad = -rad
        val cosInv = cos(invRad)
        val sinInv = sin(invRad)

        val toPivot = translation(pivotX, pivotY)
        val invScale = scale(1f / scaleX, 1f / scaleY)
        // Aspect-corrected inverse rotation: S(1/aspect,1) * R(-rot) * S(aspect,1)
        // so 16:9 / 9:16 frames rotate in physical space with zero shear.
        val invRotationRaw = rotation(cosInv, sinInv)
        val invRotation =
            multiply(
                scale(1f / safeAspect, 1f),
                multiply(invRotationRaw, scale(safeAspect, 1f)),
            )
        // GL vUv.y = 0 is the bottom of the screen while Compose drag dy is
        // positive downwards, so +posY must sample higher src.y (image moves down).
        val invTranslate = translation(-posX, posY)
        val fromPivot = translation(-pivotX, -pivotY)

        var m = toPivot
        m = multiply(m, invScale)
        m = multiply(m, invRotation)
        m = multiply(m, invTranslate)
        m = multiply(m, fromPivot)

        // Multi-tile: tile-local UV -> full composition UV before the inverse
        // transform around the composition pivot, then back to tile UV for sampling.
        if (tileScaleX != 1f || tileScaleY != 1f || tileOffsetX != 0f || tileOffsetY != 0f) {
            val toFull =
                multiply(
                    translation(safeTileOffsetX, safeTileOffsetY),
                    scale(safeTileScaleX, safeTileScaleY),
                )
            val fromFull =
                multiply(
                    scale(1f / safeTileScaleX, 1f / safeTileScaleY),
                    translation(-safeTileOffsetX, -safeTileOffsetY),
                )
            m = multiply(fromFull, multiply(m, toFull))
        }
        return m
    }

    /**
     * Pure-Kotlin helper computing the updated [TransformBlock] after a
     * transient commit. Rotation is rebuilt as a pure Z-axis quaternion
     * from the resolved Z rotation. Scale.x/y/z are committed independently
     * (never baking the Z multiplier into x/y), so committing scale.z twice
     * cannot compound into an exponential runaway; [resolveTransform] applies
     * the stored scale.z uniformly only to its resolved output.
     */
    fun applyCommittedOverrides(
        base: TransformBlock,
        committed: TransientOverrideMap,
        targetId: String,
    ): TransformBlock {
        val resolved = resolveTransform(base, committed, targetId)
        val posZ =
            lookup(committed, targetId, PROP_POS_Z)?.let { sanitize(it, 0f) }
                ?: sanitize(base.position.z, 0f)
        val anchorZ =
            lookup(committed, targetId, PROP_ANCHOR_Z)?.let { sanitize(it, 0f) }
                ?: sanitize(base.anchor.z, 0f)
        val newScaleX =
            lookup(committed, targetId, PROP_SCALE_X)?.let { clampScale(it) }
                ?: clampScale(base.scale.x)
        val newScaleY =
            lookup(committed, targetId, PROP_SCALE_Y)?.let { clampScale(it) }
                ?: clampScale(base.scale.y)
        val newScaleZ =
            lookup(committed, targetId, PROP_SCALE_Z)?.let { clampScale(it) }
                ?: clampScale(base.scale.z)
        val rotationRad = Math.toRadians(resolved.rotationZDeg.toDouble()).toFloat()
        return base.copy(
            position = Vec3(resolved.posX, resolved.posY, posZ),
            anchor = Vec3(resolved.anchorX, resolved.anchorY, anchorZ),
            rotation = Quaternion.fromAxisAngle(Vec3(0f, 0f, 1f), rotationRad),
            scale = Vec3(newScaleX, newScaleY, newScaleZ),
        )
    }

    private fun lookup(
        overrides: TransientOverrideMap,
        targetId: String,
        propertyPath: String,
    ): Float? {
        if (targetId.isBlank()) {
            return overrides
                .asMap()
                .entries
                .firstOrNull { it.key.propertyPath == propertyPath }
                ?.value
        }
        return overrides[com.kinetix3d.model.OverrideKey(targetId, propertyPath)]
    }

    private fun sanitize(
        value: Float,
        default: Float,
    ): Float = if (value.isFinite()) value else default

    private fun clampScale(value: Float): Float = sanitize(value, 1f).coerceIn(MIN_SAFE_SCALE, MAX_SAFE_SCALE)

    private fun translation(
        tx: Float,
        ty: Float,
    ): FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, tx, ty, 1f)

    private fun scale(
        sx: Float,
        sy: Float,
    ): FloatArray = floatArrayOf(sx, 0f, 0f, 0f, sy, 0f, 0f, 0f, 1f)

    private fun rotation(
        cosValue: Float,
        sinValue: Float,
    ): FloatArray = floatArrayOf(cosValue, sinValue, 0f, -sinValue, cosValue, 0f, 0f, 0f, 1f)

    /** Column-major 3x3 multiply: returns a * b (b applied first to a vector). */
    private fun multiply(
        a: FloatArray,
        b: FloatArray,
    ): FloatArray {
        val out = FloatArray(9)
        for (col in 0 until 3) {
            for (row in 0 until 3) {
                var sum = 0f
                for (k in 0 until 3) {
                    sum += a[k * 3 + row] * b[col * 3 + k]
                }
                out[col * 3 + row] = sum
            }
        }
        return out
    }
}
