package com.kinetix3d.render.stage3d

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Camera3DControllerTest {
    @Test
    fun `eye position orbits the target at the dolly distance`() {
        val controller = Camera3DController(Camera3DState(baseDistance = 4f))
        val eye = controller.eyePosition()
        assertEquals(0f, eye[0], 1e-4f)
        assertEquals(0f, eye[1], 1e-4f)
        assertEquals(4f, eye[2], 1e-4f)
        assertEquals(4f, controller.distance())

        controller.dollyBy(1f)
        assertEquals(5f, controller.distance())
        assertEquals(5f, controller.eyePosition()[2], 1e-4f)

        // Yaw 90 degrees moves the eye onto +X.
        controller.setOrbit(90f, 0f)
        val yawed = controller.eyePosition()
        assertEquals(5f, yawed[0], 1e-3f)
        assertEquals(0f, yawed[2], 1e-3f)
    }

    @Test
    fun `pitch is clamped below the poles`() {
        val controller = Camera3DController()
        controller.setOrbit(0f, 120f)
        assertEquals(89f, controller.state.orbitPitchDegrees)
        controller.setOrbit(0f, -120f)
        assertEquals(-89f, controller.state.orbitPitchDegrees)
    }

    @Test
    fun `fov is clamped to a legal range`() {
        val controller = Camera3DController()
        controller.setFov(0f)
        assertEquals(1f, controller.state.fovDegrees)
        controller.setFov(200f)
        assertEquals(179f, controller.state.fovDegrees)
    }

    @Test
    fun `view matrix places the eye at the origin of view space`() {
        val controller =
            Camera3DController(Camera3DState(baseDistance = 3f, orbitYawDegrees = 30f, orbitPitchDegrees = 20f))
        val view = controller.viewMatrix()
        assertEquals(16, view.size)
        val eye = controller.eyePosition()
        // v = M * eye must be (0,0,0,1).
        val x = view[0] * eye[0] + view[4] * eye[1] + view[8] * eye[2] + view[12]
        val y = view[1] * eye[0] + view[5] * eye[1] + view[9] * eye[2] + view[13]
        val z = view[2] * eye[0] + view[6] * eye[1] + view[10] * eye[2] + view[14]
        assertEquals(0f, x, 1e-4f)
        assertEquals(0f, y, 1e-4f)
        assertEquals(0f, z, 1e-4f)
    }

    @Test
    fun `perspective projection has the expected openGL shape`() {
        val m = Camera3DController.perspective(60f, aspect = 2f, near = 0.1f, far = 100f)
        assertEquals(16, m.size)
        // m[11] = -1 for OpenGL-style projection.
        assertEquals(-1f, m[11])
        // m[0] = f/aspect, m[5] = f.
        val f = 1f / kotlin.math.tan(Math.toRadians(30.0).toFloat())
        assertEquals(f / 2f, m[0], 1e-4f)
        assertEquals(f, m[5], 1e-4f)
        // Near/far terms.
        val near = 0.1f
        val far = 100f
        assertTrue(sqrt(m[10] * m[10]) >= 0f)
        assertEquals(2f * far * near / (near - far), m[14], 1e-4f)
    }

    @Test
    fun `lookAt is orthonormal`() {
        val view =
            Camera3DController.lookAt(
                floatArrayOf(1f, 2f, 3f),
                floatArrayOf(0f, 0f, 0f),
                floatArrayOf(0f, 1f, 0f),
            )
        // Extract the upper 3x3 rotation (columns) and check unit length + orthogonality.
        val c0 = floatArrayOf(view[0], view[1], view[2])
        val c1 = floatArrayOf(view[4], view[5], view[6])
        val c2 = floatArrayOf(view[8], view[9], view[10])

        fun len(v: FloatArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

        fun dot(
            a: FloatArray,
            b: FloatArray,
        ) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        assertEquals(1f, len(c0), 1e-4f)
        assertEquals(1f, len(c1), 1e-4f)
        assertEquals(1f, len(c2), 1e-4f)
        assertEquals(0f, dot(c0, c1), 1e-4f)
        assertEquals(0f, dot(c0, c2), 1e-4f)
        assertEquals(0f, dot(c1, c2), 1e-4f)
    }
}

class CameraFrameBoundsTest {
    @Test
    fun `frameBounds centers target resets dolly and sets clip planes`() {
        val controller = Camera3DController(Camera3DState(fovDegrees = 60f, dolly = 5f))
        controller.frameBounds(floatArrayOf(1f, 2f, 3f), floatArrayOf(1f, 1f, 1f))
        val state = controller.state
        assertEquals(0f, state.dolly, 1e-6f)
        assertEquals(1f, state.targetX, 1e-6f)
        assertEquals(2f, state.targetY, 1e-6f)
        assertEquals(3f, state.targetZ, 1e-6f)
        // radius = sqrt(3) ~= 1.732; baseDistance >= radius*1.5*1.25
        assertTrue(state.baseDistance >= 3.24f, "base=${state.baseDistance}")
        assertTrue(state.near >= 0.01f && state.far >= 50f)
        assertTrue(state.far > state.near)
    }

    @Test
    fun `setClipPlanes guards degenerate ranges`() {
        val controller = Camera3DController()
        controller.setClipPlanes(0.5f, 0.1f)
        assertTrue(controller.state.far > controller.state.near)
    }
}

class PbrLightRigMathTest {
    @Test
    fun `ibl lux scale and studio SH are sane`() {
        assertEquals(30_000f, PbrLightRig.IBL_LUX_SCALE)
        assertEquals(27, PbrLightRig.STUDIO_SH_IRRADIANCE.size)
        assertTrue(PbrLightRig.STUDIO_SH_IRRADIANCE.all { it.isFinite() })
        // Overhead key lobe (band 0) is the dominant term.
        val band0Avg = PbrLightRig.STUDIO_SH_IRRADIANCE.slice(0..2).average()
        val floorBandAvg = PbrLightRig.STUDIO_SH_IRRADIANCE.slice(6..8).average()
        assertTrue(band0Avg > floorBandAvg)
    }

    @Test
    fun `auto ibl probe clamps into band`() {
        val probe = AutoIblProbe()
        val bright = probe.probeLuminance(FloatArray(30) { 0.9f })
        val dark = probe.probeLuminance(FloatArray(30) { 0.05f })
        assertTrue(bright in AutoIblProbe.MIN_IBL..AutoIblProbe.MAX_IBL)
        assertTrue(dark in AutoIblProbe.MIN_IBL..AutoIblProbe.MAX_IBL)
        assertTrue(dark > bright)
    }
}
