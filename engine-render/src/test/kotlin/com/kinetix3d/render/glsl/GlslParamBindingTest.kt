package com.kinetix3d.render.glsl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlslParamBindingTest {
    @Test
    fun `parses @param float int bool vec2 color`() {
        val source =
            """
            // @param float uGain 1.5 0.0 3.0
            // @param int uSteps 4 1 16
            // @param bool uOn 1
            // @param vec2 uCenter 0.25 0.75 0.0 1.0
            // @param color uTint 1.0 0.5 0.25
            uniform float uGain;
            void main() { fragColor = vec4(uGain); }
            """.trimIndent()
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        val byName = result.params.associateBy { it.name }
        assertEquals(GlslParamType.FLOAT, byName.getValue("uGain").type)
        assertEquals(listOf(1.5f), byName.getValue("uGain").defaultValue)
        assertEquals(0f, byName.getValue("uGain").min)
        assertEquals(3f, byName.getValue("uGain").max)
        assertEquals(GlslParamType.INT, byName.getValue("uSteps").type)
        assertEquals("int", byName.getValue("uSteps").glslType)
        assertEquals(GlslParamType.BOOL, byName.getValue("uOn").type)
        assertEquals(listOf(0.25f, 0.75f), byName.getValue("uCenter").defaultValue)
        assertEquals("vec2", byName.getValue("uCenter").glslType)
        assertEquals(GlslParamType.COLOR, byName.getValue("uTint").type)
        assertEquals(listOf(1f, 0.5f, 0.25f), byName.getValue("uTint").defaultValue)
    }

    @Test
    fun `legacy slider color point2d annotations still parse`() {
        val source =
            """
            uniform float uGain; // @slider(0.0, 2.0, 1.0)
            uniform vec3 uTint;  // @color(1.0, 0.5, 0.25)
            uniform vec2 uCenter; // @point2d(0.5, 0.5)
            void main() { fragColor = vec4(uTint * uGain, 1.0); }
            """.trimIndent()
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        assertEquals(3, result.params.size)
    }

    @Test
    fun `no duplicate uniforms when user already declares the @param uniform`() {
        val source =
            """
            // @param float uGain 1.0 0.0 3.0
            uniform float uGain;
            void main() { fragColor = vec4(uGain); }
            """.trimIndent()
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        val count = Regex("""uniform\s+float\s+uGain\s*;""").findAll(result.wrappedSource).count()
        assertEquals(1, count, result.wrappedSource)
    }

    @Test
    fun `wrapWithLineMap maps native compile errors to exact user line 4`() {
        val source =
            "#version 300 es\n" +
                "void main() {\n" +
                "  fragColor = vec4(1.0);\n" +
                "  BAD_TOKEN;\n" +
                "}\n"
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        val wrapped = result.wrappedGlsl!!
        assertEquals(4, wrapped.mapWrappedLineToUserLine(wrapped.headerLineCount + 4))
        assertEquals(source.trimEnd().lines().size, wrapped.wrappedToUserLine.size - wrapped.headerLineCount)
    }

    @Test
    fun `wrapWithLineMap maps ShaderToy errors via prependedLineCount`() {
        val source =
            "\n" +
                "// @param float uGain 1.0 0.0 3.0\n" +
                "void mainImage(out vec4 c, in vec2 uv) {\n" +
                "  BAD_TOKEN;\n" +
                "  c = vec4(uGain);\n" +
                "}\n"
        val adapted = ShaderToyAdapter.adapt(source) as ShaderToyAdaptResult.Ok
        assertTrue(adapted.wasShaderToy)
        assertEquals(3, adapted.prependedLineCount)
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        val wrapped = result.wrappedGlsl!!
        // User line 4 sits at adapted line (prepended + 4); wrapped line adds the header.
        val wrappedLine = wrapped.headerLineCount + adapted.prependedLineCount + 4
        assertEquals(4, wrapped.mapWrappedLineToUserLine(wrappedLine))
        // @param survived ShaderToy comment stripping.
        assertTrue(result.params.any { it.name == "uGain" }, result.params.toString())
    }

    @Test
    fun `driver logs from Mesa Mali and Adreno map to user line 4`() {
        val source =
            "// @param float uGain 1.0 0.0 3.0\n" +
                "void main() {\n" +
                "  fragColor = vec4(uGain);\n" +
                "  BAD_TOKEN;\n" +
                "}\n"
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        val wrapped = result.wrappedGlsl!!
        val wrappedLine = wrapped.headerLineCount + 4
        val logs =
            listOf(
                "0:$wrappedLine(5): error: syntax error",
                "ERROR: 0:$wrappedLine: 'BAD_TOKEN' : syntax error",
                "0:$wrappedLine: P0001: syntax error",
                "ERROR: 0:$wrappedLine: syntax error",
            )
        for (log in logs) {
            val errors = LiveGlslSandboxKernel.parseInfoLog(log)
            assertEquals(1, errors.size, log)
            assertEquals(wrappedLine, errors[0].line, log)
            assertEquals(4, wrapped.mapWrappedLineToUserLine(errors[0].line), log)
        }
    }
}
