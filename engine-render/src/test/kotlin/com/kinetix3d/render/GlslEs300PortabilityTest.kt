package com.kinetix3d.render

import com.kinetix3d.render.kernels.ColorAndTimeKernels
import com.kinetix3d.render.kernels.DistortAndStyleKernels
import com.kinetix3d.render.sim.Particles3DKernel
import com.kinetix3d.render.stage3d.AlphaOverCompositePass
import com.kinetix3d.render.stage3d.CompositeQuad
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlslEs300PortabilityTest {
    @Test
    fun `history sampler budget fits GLES 3_0 minimum`() {
        assertEquals(15, ColorAndTimeKernels.MAX_HISTORY_UNITS)
        assertTrue(ColorAndTimeKernels.MAX_HISTORY_UNITS <= 15)
        assertTrue(1 + ColorAndTimeKernels.MAX_HISTORY_UNITS <= 16)
    }

    @Test
    fun `TIME_FX_FRAG is ES 3_00 portable`() {
        val shader = ColorAndTimeKernels.TIME_FX_FRAG
        assertTrue(shader.contains("uHistory[15]"))
        assertTrue(shader.contains("precision highp sampler2D;"))
        assertTrue(shader.contains("float stepSec ="))
        assertFalse(shader.contains("float step ="))
    }

    @Test
    fun `Particles3D fragment shaders use highp float`() {
        assertTrue(Particles3DKernel.FRAGMENT_SHADER.contains("precision highp float;"))
        assertFalse(Particles3DKernel.FRAGMENT_SHADER.contains("precision mediump float;"))
        assertTrue(Particles3DKernel.WBOIT_FRAGMENT_SHADER.contains("precision highp float;"))
        assertFalse(Particles3DKernel.WBOIT_FRAGMENT_SHADER.contains("precision mediump float;"))
    }

    @Test
    fun `CompositeQuad clamps revealage and guards accum divide`() {
        val shader = CompositeQuad.FRAGMENT_SHADER
        assertTrue(shader.contains("precision highp float;"))
        assertTrue(shader.contains("precision highp sampler2D;"))
        assertTrue(shader.contains("clamp(texture(uRevealage, vUv).r, 0.0, 1.0)"))
        assertTrue(shader.contains("max(accum.a, 1e-4)"))
    }

    @Test
    fun `CURVE_DEFORM_VERT declares sampler precision and avoids tan shadow`() {
        val shader = Phase4Shaders.CURVE_DEFORM_VERT
        assertTrue(shader.contains("precision highp float;"))
        assertTrue(shader.contains("precision highp sampler2D;"))
        assertTrue(shader.contains("vec4 tangent ="))
        assertFalse(shader.contains("vec4 tan ="))
    }

    @Test
    fun `COPY_BACKGROUND_FRAG avoids refract shadow`() {
        val shader = DistortAndStyleKernels.COPY_BACKGROUND_FRAG
        assertTrue(shader.contains("vec2 refractOffset"))
        assertFalse(shader.contains("vec2 refract ="))
    }

    @Test
    fun `AlphaOverCompositePass shaders are ES 3_00 compliant`() {
        assertTrue(AlphaOverCompositePass.VERTEX_SHADER.contains("#version 300 es"))
        assertTrue(AlphaOverCompositePass.VERTEX_SHADER.contains("gl_Position"))
        assertTrue(AlphaOverCompositePass.FRAGMENT_SHADER.contains("#version 300 es"))
        assertTrue(
            Regex("precision\\s+(highp|mediump)\\s+float;").containsMatchIn(AlphaOverCompositePass.FRAGMENT_SHADER),
        )
    }
}
