package com.kinetix3d.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.kinetix3d.render.ResolvedClipTransform
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class GizmoHandle { NONE, BODY, TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT, ROTATE_STEM, ANCHOR }

data class GizmoGeometry(
    val corners: List<Offset>,
    val topCenter: Offset,
    val rotateKnob: Offset,
    val anchorPos: Offset,
    val rotateStemInward: Boolean,
)

object ViewportGizmoMath {
    fun computeGizmoGeometry(
        compRect: Rect,
        transform: ResolvedClipTransform,
        rotateStemLengthPx: Float,
        minEdgeInsetPx: Float,
        viewportBounds: Rect = compRect,
    ): GizmoGeometry {
        val aspect = if (compRect.height > 0f) compRect.width / compRect.height else 1f
        val cornersGl =
            listOf(
                0f to 1f, // TL
                1f to 1f, // TR
                1f to 0f, // BR
                0f to 0f, // BL
            )
        val corners =
            cornersGl.map { (gx, gy) ->
                val (ox, oy) = forwardMap(gx, gy, transform, aspect)
                glToScreen(ox, oy, compRect)
            }
        val pivotX = 0.5f + transform.anchorX
        val pivotY = 0.5f + transform.anchorY
        val (anchorGlX, anchorGlY) = forwardMap(pivotX, pivotY, transform, aspect)
        val anchorPos = glToScreen(anchorGlX, anchorGlY, compRect)
        // topCenter = midpoint TL-TR
        val topCenter = Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f)
        // outward normal (screen Y-down): from anchor toward topCenter
        val dx = topCenter.x - anchorPos.x
        val dy = topCenter.y - anchorPos.y
        val len =
            kotlin.math
                .hypot(dx.toDouble(), dy.toDouble())
                .toFloat()
                .coerceAtLeast(1e-4f)
        val outwardX = dx / len
        val outwardY = dy / len
        val outwardKnob =
            Offset(
                topCenter.x + outwardX * rotateStemLengthPx,
                topCenter.y + outwardY * rotateStemLengthPx,
            )
        val insetLeft = viewportBounds.left + minEdgeInsetPx
        val insetTop = viewportBounds.top + minEdgeInsetPx
        val insetRight = viewportBounds.right - minEdgeInsetPx
        val insetBottom = viewportBounds.bottom - minEdgeInsetPx
        val outside =
            outwardKnob.x < insetLeft || outwardKnob.x > insetRight || outwardKnob.y < insetTop ||
                outwardKnob.y > insetBottom
        val rotateKnob =
            if (outside) {
                val inward =
                    Offset(
                        (topCenter.x - outwardX * rotateStemLengthPx).coerceIn(
                            insetLeft,
                            insetRight.coerceAtLeast(insetLeft),
                        ),
                        (topCenter.y - outwardY * rotateStemLengthPx).coerceIn(
                            insetTop,
                            insetBottom.coerceAtLeast(insetTop),
                        ),
                    )
                inward
            } else {
                outwardKnob
            }
        return GizmoGeometry(corners, topCenter, rotateKnob, anchorPos, outside)
    }

    private fun forwardMap(
        gx: Float,
        gy: Float,
        t: ResolvedClipTransform,
        aspect: Float,
    ): Pair<Float, Float> {
        val pivotX = 0.5f + t.anchorX
        val pivotY = 0.5f + t.anchorY
        // src relative to pivot
        var x = gx - pivotX
        var y = gy - pivotY
        // scale with flip signs
        val sx = t.scaleX * (if (t.flipH) -1f else 1f)
        val sy = t.scaleY * (if (t.flipV) -1f else 1f)
        x *= sx
        y *= sy
        // aspect-corrected rotation: S(aspect,1)*R(+rot)*S(1/aspect,1) ??? Need inverse of buildUvMatrix.
        // buildUvMatrix invRotation = S(1/a,1)*R(-rot)*S(a,1). Forward is inverse: S(1/a? ) Let's derive:
        // Inverse matrix M_inv = T(piv)*Sinv*Rinv_aspect*T(-pos)*T(-piv)
        // Forward M_fwd = inverse(M_inv) ignoring translation sign conventions = T(piv)*T(pos)*R_aspect_fwd*S*T(-piv) where R_aspect_fwd = S(a,1)*R(rot)*S(1/a,1) ??? Wait inverse of S(1/a,1)*R(-r)*S(a,1) is S(1/a,1)*R(r)*S(a,1)? Compute: (ABC)^-1 = C^-1 B^-1 A^-1. A=S(1/a,1), B=R(-r), C=S(a,1). Inverse = S(1/a,1)*R(r)*S(a,1). Hmm same form with +r.
        // So forward rotation: first scale x by a, rotate, scale x by 1/a.
        val safeAspect = if (aspect.isFinite() && aspect > 0f) aspect else 1f
        x *= safeAspect
        val rad = Math.toRadians(t.rotationZDeg.toDouble()).toFloat()
        val c = cos(rad)
        val s = sin(rad)
        // Rotation matrix in buildUvMatrix: rotation(cosInv, sinInv) column-major [c, s,0, -s,c] => for vector: x' = c*x - s*y? Wait column-major: mat * vec: x' = m[0]*x + m[3]*y ; y' = m[1]*x + m[4]*y. With m0=c, m3=-s, m1=s, m4=c => x'=c x - s y, y'= s x + c y. That's R(+theta) in standard math (y-up). For invRad=-rad, cos same, sin(-)= -s => x'=c x + s y, y'=-s x + c y = R(-).
        val xr = c * x - s * y
        val yr = s * x + c * y
        x = xr / safeAspect
        y = yr
        // translate pos: GL posY sign: buildUvMatrix invTranslate = translation(-posX, +posY) (Compose Y-down). Forward translation is (+posX, -posY) in GL.
        x += t.posX
        y += -t.posY
        // back to pivot frame
        return (x + pivotX) to (y + pivotY)
    }

    private fun glToScreen(
        gx: Float,
        gy: Float,
        compRect: Rect,
    ): Offset = Offset(compRect.left + gx * compRect.width, compRect.top + (1f - gy) * compRect.height)

    fun compensateAnchorDrag(
        transform: ResolvedClipTransform,
        newAnchorX: Float,
        newAnchorY: Float,
        aspectRatio: Float,
    ): Pair<Float, Float> {
        val dPivotX = newAnchorX - transform.anchorX
        val dPivotY = newAnchorY - transform.anchorY
        // M = R_aspect(+rot) * S(scaleX*flipH, scaleY*flipV)
        val sx = transform.scaleX * (if (transform.flipH) -1f else 1f)
        val sy = transform.scaleY * (if (transform.flipV) -1f else 1f)
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
        val rad = Math.toRadians(transform.rotationZDeg.toDouble()).toFloat()
        val c = cos(rad)
        val s = sin(rad)
        // Apply S then R_aspect: x1 = dPivot.x*sx, y1=dPivot.y*sy ; rotated aspect: S(1/a)*R*S(a) applied? Use same forward rotation helper logic: x*=a; rotate; x/=a
        var x = dPivotX * sx * safeAspect
        var y = dPivotY * sy
        val xr = c * x - s * y
        val yr = s * x + c * y
        x = xr / safeAspect
        y = yr
        // M * dPivot
        val mx = x
        val my = y
        val dPosGlX = mx - dPivotX
        val dPosGlY = my - dPivotY
        return (transform.posX + dPosGlX) to (transform.posY - dPosGlY)
    }

    fun hitTestGizmo(
        touch: Offset,
        geom: GizmoGeometry,
        handleHitRadiusPx: Float,
        minBodyWidthForDirectAnchorPx: Float,
        allowAnchorDrag: Boolean = false,
    ): GizmoHandle {
        fun dist(
            a: Offset,
            b: Offset,
        ): Float = kotlin.math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
        if (dist(touch, geom.rotateKnob) <= handleHitRadiusPx) return GizmoHandle.ROTATE_STEM
        val corners = geom.corners
        val names =
            listOf(GizmoHandle.TOP_LEFT, GizmoHandle.TOP_RIGHT, GizmoHandle.BOTTOM_RIGHT, GizmoHandle.BOTTOM_LEFT)
        for (i in corners.indices) {
            if (dist(touch, corners[i]) <= handleHitRadiusPx) return names[i]
        }
        val quadWidth = dist(corners[0], corners[1])
        if (allowAnchorDrag || quadWidth >= minBodyWidthForDirectAnchorPx) {
            val radius = if (allowAnchorDrag) handleHitRadiusPx else handleHitRadiusPx * 0.65f
            if (dist(touch, geom.anchorPos) <= radius) {
                if (allowAnchorDrag || quadWidth >= minBodyWidthForDirectAnchorPx) return GizmoHandle.ANCHOR
            }
        }
        if (pointInQuad(touch, corners)) return GizmoHandle.BODY
        return GizmoHandle.NONE
    }

    private fun pointInQuad(
        p: Offset,
        corners: List<Offset>,
    ): Boolean {
        // convex quad ray casting / winding via cross signs
        var sign = 0
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val cross = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
            val s =
                when {
                    cross > 0f -> 1
                    cross < 0f -> -1
                    else -> 0
                }
            if (s != 0) {
                if (sign == 0) {
                    sign = s
                } else if (sign != s) {
                    return false
                }
            }
        }
        return true
    }

    fun applyGizmoSnap(
        value: Float,
        isRotation: Boolean,
    ): Float {
        if (isRotation) {
            val targets = listOf(0f, 45f, -45f, 90f, -90f, 135f, -135f, 180f, -180f)
            for (t in targets) if (abs(value - t) <= 3f) return t
            return value
        }
        for (t in listOf(0f, 0.5f, -0.5f, 1f / 6f, -1f / 6f)) {
            if (abs(value - t) <= 0.025f) return t
        }
        return value
    }

    // Convenience overloads used by overlay/tests
    fun snapPosition(value: Float): Float = applyGizmoSnap(value, false)

    fun snapRotation(value: Float): Float = applyGizmoSnap(value, true)
}
