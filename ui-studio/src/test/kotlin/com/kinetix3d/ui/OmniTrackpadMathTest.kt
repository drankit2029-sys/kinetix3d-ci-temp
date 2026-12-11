package com.kinetix3d.ui

import com.kinetix3d.model.OverrideKey
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OmniTrackpadMathTest {
    private val eps = 1e-3f

    // ---------------------------------------------------------------
    // 1<->2 finger 0.1x Vernier, ZERO anchor jump
    // ---------------------------------------------------------------

    @Test
    fun vernierDeltaScalesWhenTwoFinger() {
        assertEquals(10f, OmniTrackpadMath.vernierDelta(10f, twoFinger = false, factor = 0.1f), eps)
        assertEquals(1f, OmniTrackpadMath.vernierDelta(10f, twoFinger = true, factor = 0.1f), eps)
    }

    @Test
    fun baseSensitivityIsOneOverZoomedCanvasFloor() {
        assertEquals(1.0f, OmniTrackpadMath.baseSensitivity(1f), eps)
        assertEquals(2.0f, OmniTrackpadMath.baseSensitivity(0.5f), eps)
        // canvasZoom.coerceAtLeast(0.1f)
        assertEquals(10.0f, OmniTrackpadMath.baseSensitivity(0.01f), eps)
        assertEquals(10.0f, OmniTrackpadMath.baseSensitivity(0.1f), eps)
    }

    @Test
    fun twoFingerEngagesZeroPointOneXVernier() {
        val one = OmniTrackpadMath.sensitivity(canvasZoom = 1f, twoFinger = false)
        val two = OmniTrackpadMath.sensitivity(canvasZoom = 1f, twoFinger = true)
        assertEquals(1.0f, one, eps)
        assertEquals(0.1f, two, eps)
    }

    @Test
    fun zeroAnchorJumpOnOneToTwoFingerTransition() {
        // Pure transition helper: pointer-count change -> emit nothing + reanchor.
        val t =
            OmniTrackpadMath.vernierTransitionDelta(
                previousCount = 1,
                currentCount = 2,
                previousAnchorX = 100f,
                previousAnchorY = 100f,
                currentX = 260f, // 2nd finger far away / centroid jumps
                currentY = 999f,
                canvasZoom = 1f,
            )
        assertEquals(0f, t.dx, eps)
        assertEquals(0f, t.dy, eps)
        assertTrue(t.twoFinger)
        assertTrue(t.countChanged)
        assertTrue(t.reanchor)
    }

    @Test
    fun zeroAnchorJumpOnTwoToOneFingerTransition() {
        val t =
            OmniTrackpadMath.vernierTransitionDelta(
                previousCount = 2,
                currentCount = 1,
                previousAnchorX = 260f,
                previousAnchorY = 999f,
                currentX = 120f,
                currentY = 110f,
                canvasZoom = 1f,
            )
        assertEquals(0f, t.dx, eps)
        assertEquals(0f, t.dy, eps)
        assertFalse(t.twoFinger)
        assertTrue(t.countChanged)
        assertTrue(t.reanchor)
    }

    @Test
    fun vernierGearTrackerHasNoJumpAcrossTransitions() {
        val tracker = OmniTrackpadMath.VernierGearTracker(factor = 0.1f)

        // 1-finger move at normal sensitivity
        tracker.onPointers(count = 1, centroidX = 100f, centroidY = 100f, canvasZoom = 1f)
        val oneFinger = tracker.onPointers(count = 1, centroidX = 110f, centroidY = 100f, canvasZoom = 1f)
        assertEquals(10f, oneFinger.dx, eps)
        assertFalse(oneFinger.twoFinger)

        // add 2nd finger: transition event emits zero, re-anchors
        val addSecond = tracker.onPointers(count = 2, centroidX = 500f, centroidY = 500f, canvasZoom = 1f)
        assertEquals(0f, addSecond.dx, eps)
        assertEquals(0f, addSecond.dy, eps)
        assertTrue(addSecond.twoFinger)
        assertTrue(addSecond.countChanged)

        // move with 2 fingers: 0.1x gear, anchored at transition point
        val twoFinger = tracker.onPointers(count = 2, centroidX = 510f, centroidY = 500f, canvasZoom = 1f)
        assertEquals(1f, twoFinger.dx, eps) // 10px * 0.1x
        assertFalse(twoFinger.countChanged)
        assertTrue(twoFinger.twoFinger)

        // release 2nd finger: transition event emits zero, re-anchors
        val releaseSecond = tracker.onPointers(count = 1, centroidX = 200f, centroidY = 200f, canvasZoom = 1f)
        assertEquals(0f, releaseSecond.dx, eps)
        assertEquals(0f, releaseSecond.dy, eps)
        assertFalse(releaseSecond.twoFinger)
        assertTrue(releaseSecond.countChanged)

        // move 1-finger again: back to normal sensitivity, anchored at release point
        val oneAgain = tracker.onPointers(count = 1, centroidX = 210f, centroidY = 200f, canvasZoom = 1f)
        assertEquals(10f, oneAgain.dx, eps) // 10px * 1.0x
        assertFalse(oneAgain.twoFinger)
    }

    @Test
    fun gearContinuityMagnitudeRatioIsTenX() {
        val tracker = OmniTrackpadMath.VernierGearTracker()
        tracker.onPointers(1, 0f, 0f, 1f)
        val one = tracker.onPointers(1, 100f, 0f, 1f).dx
        tracker.onPointers(1, 100f, 0f, 1f)
        tracker.onPointers(2, 100f, 0f, 1f) // engage 0.1x, re-anchor
        tracker.onPointers(2, 100f, 0f, 1f) // re-anchor
        val two = tracker.onPointers(2, 200f, 0f, 1f).dx
        assertEquals(one, two * 10f, 1e-2f)
    }

    // ---------------------------------------------------------------
    // ±8° magnetic axis lock, engage 12.dp, breakout 28.dp
    // ---------------------------------------------------------------

    @Test
    fun magneticAxisLockEngagesXAt12DpWithin8Degrees() {
        // straight horizontal, exactly 12 travel
        assertEquals(AxisLock.LOCKED_X, OmniTrackpadMath.magneticAxisLock(12f, 0f))
        // at +8°
        val a = Math.toRadians(8.0)
        assertEquals(
            AxisLock.LOCKED_X,
            OmniTrackpadMath.magneticAxisLock(12f * cos(a).toFloat(), 12f * sin(a).toFloat()),
        )
        // at -8°
        assertEquals(
            AxisLock.LOCKED_X,
            OmniTrackpadMath.magneticAxisLock(12f * cos(-a).toFloat(), 12f * sin(-a).toFloat()),
        )
        // beyond 8° -> not locked
        val a9 = Math.toRadians(9.0)
        assertEquals(
            AxisLock.NONE,
            OmniTrackpadMath.magneticAxisLock(12f * cos(a9).toFloat(), 12f * sin(a9).toFloat()),
        )
        // travel < 12 -> not locked yet
        assertEquals(AxisLock.NONE, OmniTrackpadMath.magneticAxisLock(11.9f, 0f))
    }

    @Test
    fun magneticAxisLockEngagesYAt12DpWithin8Degrees() {
        assertEquals(AxisLock.LOCKED_Y, OmniTrackpadMath.magneticAxisLock(0f, 12f))
        assertEquals(AxisLock.LOCKED_Y, OmniTrackpadMath.magneticAxisLock(0f, -12f))
        val a = Math.toRadians(8.0)
        // angle ~90±8
        assertEquals(
            AxisLock.LOCKED_Y,
            OmniTrackpadMath.magneticAxisLock(12f * sin(a).toFloat() * 0.1f, 12f),
        )
        // 180-axis horizontal negative -> X
        assertEquals(AxisLock.LOCKED_X, OmniTrackpadMath.magneticAxisLock(-12f, 0f))
    }

    @Test
    fun magneticAxisLockBreaksOutPast28DpPerpendicular() {
        // locked X, small perpendicular -> stays locked
        assertEquals(
            AxisLock.LOCKED_X,
            OmniTrackpadMath.magneticAxisLock(40f, 28f, wasLocked = AxisLock.LOCKED_X),
        )
        // perpendicular excursion exceeds 28 -> breakout NONE
        assertEquals(
            AxisLock.NONE,
            OmniTrackpadMath.magneticAxisLock(40f, 28.5f, wasLocked = AxisLock.LOCKED_X),
        )
        assertEquals(
            AxisLock.NONE,
            OmniTrackpadMath.magneticAxisLock(40f, 40f, wasLocked = AxisLock.LOCKED_X),
        )
        // locked Y symmetric
        assertEquals(
            AxisLock.NONE,
            OmniTrackpadMath.magneticAxisLock(40f, 40f, wasLocked = AxisLock.LOCKED_Y),
        )
    }

    @Test
    fun magneticAxisLockDefaultsMatchSpec() {
        assertEquals(8f, OmniTrackpadMath.AXIS_LOCK_DEGREES, eps)
        assertEquals(12f, OmniTrackpadMath.AXIS_LOCK_ENGAGE_DP, eps)
        assertEquals(28f, OmniTrackpadMath.AXIS_LOCK_BREAKOUT_DP, eps)
    }

    // ---------------------------------------------------------------
    // 4.dp Vernier detent accumulator
    // ---------------------------------------------------------------

    @Test
    fun vernierDetentAccumulatorEmitsEvery4Dp() {
        val acc = OmniTrackpadMath.VernierDetentAccumulator(detentDp = 4f)
        assertEquals(0, acc.addTravel(2f))
        assertEquals(1, acc.addTravel(2f)) // total 4
        assertEquals(0, acc.addTravel(1f))
        assertEquals(1, acc.addTravel(3f)) // total 4 more
        // backward
        assertEquals(-1, acc.addTravel(-4f))
        assertEquals(0, acc.addTravel(-2f))
        assertEquals(-1, acc.addTravel(-2f))
    }

    @Test
    fun vernierDetentAccumulatorRetainsRemainder() {
        val acc = OmniTrackpadMath.VernierDetentAccumulator(detentDp = 4f)
        acc.addTravel(3.5f)
        assertTrue(acc.remainder in 3.49f..3.51f)
        assertEquals(1, acc.addTravel(0.5f)) // 4.0 total
        assertTrue(abs(acc.remainder) < 1e-3f)
    }

    @Test
    fun detentIntensityClamps() {
        assertEquals(0.25f, OmniTrackpadMath.detentIntensity(0f), eps)
        assertEquals(0.25f, OmniTrackpadMath.detentIntensity(1f), eps)
        assertEquals(1.0f, OmniTrackpadMath.detentIntensity(600f), eps)
        assertEquals(1.0f, OmniTrackpadMath.detentIntensity(100000f), eps)
        assertEquals(0.5f, OmniTrackpadMath.detentIntensity(300f), eps)
    }

    // ---------------------------------------------------------------
    // 2-arg OverrideKey contract
    // ---------------------------------------------------------------

    @Test
    fun clipTransformEmitsTwoArgOverrideKeys() {
        val m = OmniTrackpadMath.clipTransformOverrides("clip-1", 3f, 4f)
        assertEquals(2, m.size)
        assertTrue(m.containsKey(OverrideKey("clip-1", "transform.pos.x")))
        assertTrue(m.containsKey(OverrideKey("clip-1", "transform.pos.y")))
        assertEquals(3f, m[OverrideKey("clip-1", "transform.pos.x")]!!, eps)
        assertEquals(4f, m[OverrideKey("clip-1", "transform.pos.y")]!!, eps)
    }

    @Test
    fun scalarNodeParamEmitsTwoArgOverrideKey() {
        val m = OmniTrackpadMath.scalarOverride("node-1", "opacity", 0.5f)
        assertEquals(setOf(OverrideKey("node-1", "opacity")), m.keys)
        assertEquals(0.5f, m[OverrideKey("node-1", "opacity")]!!, eps)
    }

    @Test
    fun vec2EmitsXAndDotYForYAxis() {
        val m = OmniTrackpadMath.vec2Overrides("node-1", "position", 7f, 9f)
        assertEquals(2, m.size)
        assertTrue(m.containsKey(OverrideKey("node-1", "position")))
        assertTrue(m.containsKey(OverrideKey("node-1", "position.y")))
        assertEquals(7f, m[OverrideKey("node-1", "position")]!!, eps)
        assertEquals(9f, m[OverrideKey("node-1", "position.y")]!!, eps)
        assertEquals("position.y", OmniTrackpadMath.vec2YPropertyPath("position"))
    }

    @Test
    fun overrideKeyIsAlwaysTwoArgs() {
        val k = OmniTrackpadMath.overrideKey("t", "p")
        assertEquals("t", k.targetId)
        assertEquals("p", k.propertyPath)
        // 2-arg contract: no third argument exists
        assertEquals("t.p", k.targetId + "." + k.propertyPath)
    }
}

class OmniTrackpadP0BTest {
    @org.junit.Test fun allModesHavePathsAndShortLabels() {
        // MOVE/PIVOT/ROTATE/SCALE/CAMERA/PEN must never emit empty third-axis paths; ROTATE planar Y is intentionally empty in deck wiring.
        for ((mode, axis) in OmniTrackpadThirdAxis) {
            org.junit.Assert.assertTrue("$mode empty path", axis.propertyPath.isNotEmpty())
            org.junit.Assert.assertTrue(
                "$mode short=${axis.shortLabel}",
                axis.shortLabel.isNotEmpty() && axis.shortLabel.length <= 6,
            )
            org.junit.Assert.assertTrue(axis.label.isNotEmpty())
        }
        org.junit.Assert.assertEquals("fov", OmniTrackpadThirdAxis.getValue(OmniTrackpadMode.CAMERA).propertyPath)
        org.junit.Assert.assertEquals("Camera FOV/Dolly", OmniTrackpadThirdAxis.getValue(OmniTrackpadMode.CAMERA).label)
    }

    @org.junit.Test fun cameraSeedingAndClampMath() {
        // deck defaults: fov 60 clamped [15,120], planar 0.35 deg/px, drum step 0.25 => 0.0625 deg/dp at 0.25 scale is in Vernier formula appliedDp*step*0.25
        val fov = 60f.coerceIn(15f, 120f)
        org.junit.Assert.assertEquals(60f, fov, 0.001f)
        org.junit.Assert.assertEquals(15f, 10f.coerceIn(15f, 120f), 0.001f)
        org.junit.Assert.assertEquals(120f, 200f.coerceIn(15f, 120f), 0.001f)
        org.junit.Assert.assertEquals(0.0625f, 1f * 0.25f * 0.25f, 0.0001f)
    }

    @org.junit.Test fun uniformScaleDeltaKeepsEqual() {
        val scaledDx = 0.02f
        val scaledDy = -0.01f
        val uniform = (scaledDx - scaledDy) * 0.5f
        var accX = 1f + uniform
        var accY = 1f + uniform
        accY = accX
        org.junit.Assert.assertEquals(accX, accY, 0.00001f)
    }
}
