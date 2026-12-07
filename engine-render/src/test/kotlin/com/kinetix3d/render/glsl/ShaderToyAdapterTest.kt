/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM tests for Phase 7A ShaderToy adaptation + canonical pipeline.
 */

package com.kinetix3d.render.glsl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ShaderToyAdapterTest {
    private val shaderToySample =
        """
        // Classic ShaderToy-style single-pass shader.
        void mainImage(out vec4 fragColor, in vec2 fragCoord) {
            vec2 uv = fragCoord / iResolution.xy;
            float t = iTime;
            vec4 tex = texture(iChannel0, uv);
            vec2 shifted = uv + vec2(sin(t * iTimeDelta), 0.0);
            float frameFlash = float(iFrame % 60) / 60.0;
            fragColor = texture(iChannel0, shifted) + tex + vec4(frameFlash * 0.01);
        }
        """.trimIndent()

    @Test
    fun `adapts mainImage shader with iTime iResolution iChannel0 iFrame iTimeDelta`() {
        val result = ShaderToyAdapter.adapt(shaderToySample)
        val ok = assertIs<ShaderToyAdaptResult.Ok>(result)
        assertTrue(ok.wasShaderToy, "mainImage shader must be flagged wasShaderToy")
        val src = ok.source

        // Token-boundary substitutions applied.
        assertFalse(Regex("""\biTime\b""").containsMatchIn(src), "iTime must be substituted")
        assertFalse(Regex("""\biTimeDelta\b""").containsMatchIn(src))
        assertFalse(Regex("""\biResolution\b""").containsMatchIn(src))
        assertFalse(Regex("""\biChannel0\b""").containsMatchIn(src))
        assertFalse(Regex("""\biFrame\b""").containsMatchIn(src))
        assertTrue(src.contains("uTime"))
        assertTrue(src.contains("vec3(uResolution, 1.0)"), "iResolution -> vec3(uResolution, 1.0)")
        assertTrue(src.contains("uSource"), "iChannel0 -> uSource")
        assertTrue(src.contains("int(uTime * 60.0)"), "iFrame -> int(uTime * 60.0)")
        assertTrue(src.contains("(1.0 / 60.0)"), "iTimeDelta -> (1.0 / 60.0)")

        // Standard uniforms prepended when missing.
        assertTrue(src.contains("uniform sampler2D uSource;"))
        assertTrue(src.contains("uniform float uTime;"))
        assertTrue(src.contains("uniform vec2 uResolution;"))

        // Appended fullscreen-quad main calling mainImage(fragColor, vUv * uResolution).
        assertTrue(
            Regex("""void\s+main\s*\(\s*\)\s*\{[^}]*mainImage\s*\(\s*fragColor\s*,\s*vUv\s*\*\s*uResolution\s*\)""")
                .containsMatchIn(src.replace("\n", " ")),
            "appended void main() must call mainImage(fragColor, vUv * uResolution); got:\n$src",
        )

        // And it validates as Kinetix GLSL.
        assertIs<GlslValidationResult.Valid>(GlslSandboxValidator.validate(src))
    }

    @Test
    fun `preserves native Kinetix GLSL verbatim when no mainImage`() {
        val native =
            """
            uniform sampler2D uSource;
            void main() {
                fragColor = texture(uSource, vUv);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(native))
        assertFalse(ok.wasShaderToy)
        assertEquals(native, ok.source, "native GLSL returned verbatim")

        // Unrelated source with no mainImage at all.
        val snippet = "fragColor = vec4(1.0);"
        val ok2 = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(snippet))
        assertFalse(ok2.wasShaderToy)
        assertEquals(snippet, ok2.source)
    }

    @Test
    fun `mainImage inside comments is not detected`() {
        val commented = "// void mainImage(out vec4 c, in vec2 f) {}\nvoid main() { fragColor = vec4(1.0); }"
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(commented))
        assertFalse(ok.wasShaderToy)
        assertEquals(commented, ok.source)
    }

    @Test
    fun `rejects iChannel1 iChannel2 iChannel3 with structured GlslError`() {
        for (channel in listOf(1, 2, 3)) {
            val src =
                """
                void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                    fragColor = texture(iChannel$channel, fragCoord) + texture(iChannel0, fragCoord);
                }
                """.trimIndent()
            val unsupported =
                assertIs<ShaderToyAdaptResult.Unsupported>(ShaderToyAdapter.adapt(src), "iChannel$channel")
            assertTrue(unsupported.errors.isNotEmpty())
            val err = unsupported.errors.first()
            assertTrue(err.message.contains("not supported in single-pass mode"), "clear message: ${err.message}")
            assertTrue(err.line >= 1, "line-numbered")
            assertTrue(err.source.isNotBlank(), "trimmed source line present")
            // Canonical pipeline also rejects.
            assertIs<GlslValidationResult.Invalid>(GlslSandboxValidator.validate(src))
        }
    }

    @Test
    fun `rejects Buffer A-D marker comments`() {
        for (buffer in listOf("A", "B", "C", "D")) {
            val src =
                """
                // Buffer $buffer
                void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                    fragColor = texture(iChannel0, fragCoord);
                }
                """.trimIndent()
            val unsupported = assertIs<ShaderToyAdaptResult.Unsupported>(ShaderToyAdapter.adapt(src), "Buffer $buffer")
            assertTrue(
                unsupported.errors
                    .first()
                    .message
                    .contains("not supported in single-pass mode"),
            )
            assertIs<GlslValidationResult.Invalid>(GlslSandboxValidator.validate(src))
        }
    }

    @Test
    fun `iChannel1-3 inside comments does not trigger multi-buffer rejection`() {
        val src =
            """
            // this uses iChannel1 in a comment only
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                fragColor = texture(iChannel0, fragCoord);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertTrue(ok.wasShaderToy)
    }

    @Test
    fun `oversized source passes through untouched for canonical oversize error`() {
        val big =
            "void mainImage(out vec4 c, in vec2 f){ c = vec4(1.0); }\n" +
                "//".padEnd(SafeGlslPreprocessor.MAX_SOURCE_BYTES + 100, 'x')
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(big))
        assertFalse(ok.wasShaderToy)
        assertEquals(big, ok.source, "oversized input untouched")
        // Canonical pipeline emits oversize error.
        assertIs<GlslValidationResult.Invalid>(GlslSandboxValidator.validate(big))
    }

    @Test
    fun `adapted ShaderToy still obeys unbounded while rejection`() {
        val src =
            """
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                fragColor = vec4(0.0);
                while (true) { fragColor += vec4(0.001); }
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertTrue(ok.wasShaderToy)
        assertTrue(Regex("""\bwhile\s*\(\s*true\s*\)""").containsMatchIn(ok.source))
        assertIs<GlslValidationResult.Invalid>(GlslSandboxValidator.validate(src))
    }

    @Test
    fun `adapted ShaderToy still obeys nested loop product ceiling`() {
        val src =
            """
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                fragColor = vec4(0.0);
                for (int i = 0; i < 20; i++) {
                    for (int j = 0; j < 20; j++) {
                        fragColor += vec4(0.001);
                    }
                }
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertTrue(ok.wasShaderToy)
        assertIs<GlslValidationResult.Invalid>(
            GlslSandboxValidator.validate(src),
            "400-iteration product > 256 rejected",
        )
    }

    @Test
    fun `texture2D and iMouse substitutions`() {
        val src =
            """
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                vec4 a = texture2D(iChannel0, fragCoord / iResolution.xy);
                vec4 m = iMouse;
                fragColor = a + m * 0.0 + vec4(iMouse.xy, 0.0, 0.0) * 0.0;
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertFalse(Regex("""\btexture2D\b""").containsMatchIn(ok.source))
        assertFalse(Regex("""\biMouse\b""").containsMatchIn(ok.source))
        assertTrue(ok.source.contains("texture(uSource"))
        assertTrue(ok.source.contains("vec4(0.0)"))
        assertIs<GlslValidationResult.Valid>(GlslSandboxValidator.validate(src))
    }

    @Test
    fun `does not redeclare uniforms already present`() {
        val src =
            """
            uniform sampler2D uSource;
            uniform float uTime;
            uniform vec2 uResolution;
            void mainImage(out vec4 fragColor, in vec2 fragCoord) {
                fragColor = texture(uSource, fragCoord / uResolution) * sin(uTime);
            }
            """.trimIndent()
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        val count = Regex("""\buniform\s+sampler2D\s+uSource\s*;""").findAll(ok.source).count()
        assertEquals(1, count, "uSource not redeclared")
        assertEquals(1, Regex("""\buniform\s+float\s+uTime\s*;""").findAll(ok.source).count())
        assertEquals(1, Regex("""\buniform\s+vec2\s+uResolution\s*;""").findAll(ok.source).count())
        assertIs<GlslValidationResult.Valid>(GlslSandboxValidator.validate(src))
    }

    @Test
    fun `mainImage without in keyword on vec2 is detected`() {
        val src = "void mainImage(out vec4 color, vec2 fragCoord) { color = vec4(1.0); }"
        val ok = assertIs<ShaderToyAdaptResult.Ok>(ShaderToyAdapter.adapt(src))
        assertTrue(ok.wasShaderToy)
    }
}
