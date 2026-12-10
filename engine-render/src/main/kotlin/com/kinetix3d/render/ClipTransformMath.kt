/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM clip-transform resolution and inverse UV matrix math.
 * Zero android.* imports so this file is unit-testable on the JVM.
 */

package com.kinetix3d.render

import com.kinetix3d.evaluator.KeyframeEvaluator
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.Quaternion
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransformEdgeMode
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.model.Vec3
import com.kinetix3d.model.VideoClipPayload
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
    val opacity: Float = 1f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val edgeMode: Int = 0, // TransformEdgeMode.ordinal: 0=TRANSPARENT, 1=CLAMP, 2=MIRROR, 3=REPEAT
)

object TransformCurveKeys {
    const val POS_X = "posX"
    const val POS_Y = "posY"
    const val SCALE_X = "scaleX"
    const val SCALE_Y = "scaleY"
    const val ROTATION_DEG = "rotationDeg"
    const val ANCHOR_X = "anchorX"
    const val ANCHOR_Y = "anchorY"
    const val OPACITY = "opacity"
    val ALL = listOf(POS_X, POS_Y, SCALE_X, SCALE_Y, ROTATION_DEG, ANCHOR_X, ANCHOR_Y, OPACITY)

    fun toOverridePropertyPath(key: String): String? =
        when (key) {
            POS_X -> ClipTransformMath.PROP_POS_X
            POS_Y -> ClipTransformMath.PROP_POS_Y
            SCALE_X -> ClipTransformMath.PROP_SCALE_X
            SCALE_Y -> ClipTransformMath.PROP_SCALE_Y
            ROTATION_DEG -> ClipTransformMath.PROP_ROTATION_Z
            ANCHOR_X -> ClipTransformMath.PROP_ANCHOR_X
            ANCHOR_Y -> ClipTransformMath.PROP_ANCHOR_Y
            OPACITY -> ClipTransformMath.PROP_OPACITY
            else -> null
        }
}

fun selectOverlayVideoClip(
    comp: CompositionGraph,
    playheadUs: Long,
    selectedClipId: String? = null,
): ClipNode? {
    val overlayVideoTrackIds =
        comp.tracks
            .filter { it.type == TrackType.VIDEO && it.trackId != "V1" }
            .map { it.trackId }
            .toSet()
    val overlayClips =
        comp.clips.values.filter { clip ->
            clip.trackId != "V1" &&
                (clip.trackId in overlayVideoTrackIds || comp.trackById(clip.trackId)?.type == TrackType.VIDEO)
        }
    val covering =
        overlayClips.filter { c ->
            playheadUs >= c.timelineInUs && playheadUs < c.timelineInUs + c.durationUs
        }
    val coveringVideo =
        covering.filter { it.payload is VideoClipPayload || it.assetId != null }
    return coveringVideo.lastOrNull()
        ?: covering.lastOrNull()
        ?: selectedClipId?.let { id -> overlayClips.firstOrNull { it.clipId == id } }
        ?: overlayClips.lastOrNull { it.payload is VideoClipPayload || it.assetId != null }
        ?: overlayClips.lastOrNull()
}

object ClipTransformMath {
    const val MIN_SAFE_SCALE: Float = 0.05f
    const val MAX_SAFE_SCALE: Float = 16.0f

    const val PROP_POS_X = "transform.pos.x"
    const val PROP_POS_Y = "transform.pos.y"
    const val PROP_POS_Z = "transform.pos.z"
    const val PROP_SCALE_X = "transform.scale.x"
    const val PROP_SCALE_Y = "transform.scale.y"
    const val PROP_SCALE_Z = "transform.scale.z"
    const val PROP_ROTATION_Z = "transform.rotation.z"
    const val PROP_ANCHOR_X = "transform.anchor.x"
    const val PROP_ANCHOR_Y = "transform.anchor.y"
    const val PROP_ANCHOR_Z = "transform.anchor.z"
    const val PROP_OPACITY = "transform.opacity"

    fun selectOverlayVideoClip(
        comp: CompositionGraph,
        playheadUs: Long,
        selectedClipId: String? = null,
    ): ClipNode? = com.kinetix3d.render.selectOverlayVideoClip(comp, playheadUs, selectedClipId)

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
            abs(t.anchorY) <= eps &&
            abs(t.opacity - 1f) <= eps &&
            !t.flipH &&
            !t.flipV &&
            t.edgeMode == TransformEdgeMode.TRANSPARENT.ordinal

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
        timeUs: Long = 0L,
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
        var opacity = sanitize(base.opacity, 1f).coerceIn(0f, 1f)

        fun curveValue(key: String): Float? {
            val curve = base.curves[key] ?: return null
            if (curve.isEmpty) return null
            return runCatching { KeyframeEvaluator.evaluateFloat(curve, timeUs) }.getOrNull()
        }
        curveValue(TransformCurveKeys.POS_X)?.let { posX = sanitize(it, 0f) }
        curveValue(TransformCurveKeys.POS_Y)?.let { posY = sanitize(it, 0f) }
        curveValue(TransformCurveKeys.SCALE_X)?.let { scaleX = clampScale(it) }
        curveValue(TransformCurveKeys.SCALE_Y)?.let { scaleY = clampScale(it) }
        curveValue(TransformCurveKeys.ROTATION_DEG)?.let { rotationZDeg = sanitize(it, 0f) }
        curveValue(TransformCurveKeys.ANCHOR_X)?.let { anchorX = sanitize(it, 0f) }
        curveValue(TransformCurveKeys.ANCHOR_Y)?.let { anchorY = sanitize(it, 0f) }
        curveValue(TransformCurveKeys.OPACITY)?.let { opacity = sanitize(it, 1f).coerceIn(0f, 1f) }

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
        lookup(overrides, targetId, PROP_OPACITY)?.let { opacity = sanitize(it, 1f).coerceIn(0f, 1f) }

        return ResolvedClipTransform(
            posX = posX,
            posY = posY,
            scaleX = scaleX,
            scaleY = scaleY,
            rotationZDeg = sanitize(rotationZDeg, 0f),
            anchorX = anchorX,
            anchorY = anchorY,
            opacity = opacity.coerceIn(0f, 1f),
            flipH = base.flipH,
            flipV = base.flipV,
            edgeMode = base.edgeMode.ordinal,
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
        sourceIsFullFrame: Boolean = false,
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
        val invScaleX = (if (t.flipH) -1f else 1f) / scaleX
        val invScaleY = (if (t.flipV) -1f else 1f) / scaleY
        val invScale = scale(invScaleX, invScaleY)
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
            m = if (sourceIsFullFrame) multiply(m, toFull) else multiply(fromFull, multiply(m, toFull))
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
    fun upsertCurveKeyframe(
        curve: KeyframeCurve<Float>,
        timeUs: Long,
        value: Float,
        snapWindowUs: Long = 16_667L,
    ): KeyframeCurve<Float> {
        val t = timeUs.coerceAtLeast(0L)
        val v = if (value.isFinite()) value else 0f
        val existingIdx = curve.keyframes.indexOfFirst { abs(it.timeUs - t) <= snapWindowUs }
        val keys = curve.keyframes.toMutableList()
        if (existingIdx >= 0) {
            keys[existingIdx] = keys[existingIdx].copy(value = v)
            return curve.copy(keyframes = keys)
        }
        val insertAt = keys.indexOfFirst { it.timeUs > t }.let { if (it < 0) keys.size else it }
        keys.add(insertAt, Keyframe(t, v, Easing.Linear))
        // Ensure strict monotonicity by nudging duplicates apart by 1us if needed.
        for (i in 1 until keys.size) {
            if (keys[i].timeUs <= keys[i - 1].timeUs) {
                keys[i] = keys[i].copy(timeUs = keys[i - 1].timeUs + 1L)
            }
        }
        return curve.copy(keyframes = keys)
    }

    fun applyCommittedOverrides(
        base: TransformBlock,
        committed: TransientOverrideMap,
        targetId: String,
        clipLocalTimeUs: Long = 0L,
        autoKeyframe: Boolean = true,
    ): TransformBlock {
        val resolved = resolveTransform(base, committed, targetId, clipLocalTimeUs)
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
        val newOpacity =
            lookup(committed, targetId, PROP_OPACITY)?.let { sanitize(it, 1f).coerceIn(0f, 1f) }
                ?: sanitize(base.opacity, 1f).coerceIn(0f, 1f)
        var newCurves = base.curves
        if (autoKeyframe) {
            val channelValues =
                mapOf(
                    TransformCurveKeys.POS_X to (PROP_POS_X to resolved.posX),
                    TransformCurveKeys.POS_Y to (PROP_POS_Y to resolved.posY),
                    TransformCurveKeys.SCALE_X to (PROP_SCALE_X to newScaleX),
                    TransformCurveKeys.SCALE_Y to (PROP_SCALE_Y to newScaleY),
                    TransformCurveKeys.ROTATION_DEG to (PROP_ROTATION_Z to resolved.rotationZDeg),
                    TransformCurveKeys.ANCHOR_X to (PROP_ANCHOR_X to resolved.anchorX),
                    TransformCurveKeys.ANCHOR_Y to (PROP_ANCHOR_Y to resolved.anchorY),
                    TransformCurveKeys.OPACITY to (PROP_OPACITY to newOpacity),
                )
            for ((channel, pair) in channelValues) {
                val (prop, value) = pair
                if (lookup(committed, targetId, prop) != null) {
                    val existing = newCurves[channel]
                    if (existing != null && !existing.isEmpty) {
                        newCurves =
                            newCurves +
                            (channel to upsertCurveKeyframe(existing, clipLocalTimeUs.coerceAtLeast(0L), value))
                    }
                }
            }
        }
        return base.copy(
            position = Vec3(resolved.posX, resolved.posY, posZ),
            anchor = Vec3(resolved.anchorX, resolved.anchorY, anchorZ),
            rotation = Quaternion.fromAxisAngle(Vec3(0f, 0f, 1f), rotationRad),
            scale = Vec3(newScaleX, newScaleY, newScaleZ),
            opacity = newOpacity,
            curves = newCurves,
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
