package com.kinetix3d.render.glsl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlslSandboxValidatorTest {
    private fun errors(source: String): List<GlslError> =
        when (val r = GlslSandboxValidator.validate(source)) {
            is GlslValidationResult.Invalid -> r.errors
            is GlslValidationResult.Valid -> emptyList()
        }

    @Test
    fun `comments are stripped before macro and extension checks`() {
        // A #define hidden inside a comment is harmless.
        val source =
            """
            // #define EVIL 1
            /* #extension GL_EXT_gpu_shader5 : enable */
            void main() { fragColor = vec4(1.0); }
            """.trimIndent()
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        assertTrue(result.wrappedSource.startsWith("#version 300 es"))

        // A safe constant #define is allowed through the bounded preprocessor.
        assertTrue(errors("void main(){ int x = 1; }\n#define EVIL 1\n").isEmpty())
        // #include is blocked.
        assertTrue(errors("#include \"evil.glsl\"\nvoid main(){}\n").any { it.message.contains("#include") })
        // A real banned extension is blocked.
        assertTrue(
            errors("#extension GL_EXT_gpu_shader5 : enable\nvoid main(){}\n").any { it.message.contains("banned") },
        )
    }

    @Test
    fun `line comments do not hide loop bodies`() {
        val source =
            """
            void main() {
              // while (true) { }
              fragColor = vec4(1.0);
            }
            """.trimIndent()
        assertTrue(errors(source).isEmpty())
    }

    @Test
    fun `unbounded while and do loops are rejected`() {
        val whileErr = errors("void main(){ int i = 0; while (i < 10) { i++; } fragColor = vec4(1.0); }")
        assertTrue(whileErr.any { it.message.contains("while") })
        val doErr = errors("void main(){ int i = 0; do { i++; } while (i < 10); fragColor = vec4(1.0); }")
        assertTrue(doErr.any { it.message.contains("do") })
    }

    @Test
    fun `bounded for loops are allowed`() {
        val source =
            """
            void main() {
              float acc = 0.0;
              for (int i = 0; i < 8; i++) { acc += float(i); }
              fragColor = vec4(acc);
            }
            """.trimIndent()
        assertTrue(errors(source).isEmpty())
        assertTrue(GlslSandboxValidator.validate(source) is GlslValidationResult.Valid)
    }

    @Test
    fun `nested for product above 256 is rejected`() {
        // 32 * 32 = 1024 > 256.
        val source =
            """
            void main() {
              float acc = 0.0;
              for (int i = 0; i < 32; i++) {
                for (int j = 0; j < 32; j++) {
                  acc += float(i * j);
                }
              }
              fragColor = vec4(acc);
            }
            """.trimIndent()
        assertTrue(errors(source).any { it.message.contains("iteration product") })
    }

    @Test
    fun `nested for product at the cap is allowed`() {
        // 8 * 32 = 256 (depth 2).
        val source =
            """
            void main() {
              float acc = 0.0;
              for (int i = 0; i < 8; i++) {
                for (int j = 0; j < 32; j++) {
                  acc += float(i * j);
                }
              }
              fragColor = vec4(acc);
            }
            """.trimIndent()
        assertTrue(errors(source).isEmpty())
        // 8 * 33 = 264 > 256 is rejected.
        val above =
            """
            void main() {
              float acc = 0.0;
              for (int i = 0; i < 8; i++) {
                for (int j = 0; j < 33; j++) {
                  acc += float(i * j);
                }
              }
              fragColor = vec4(acc);
            }
            """.trimIndent()
        assertTrue(errors(above).any { it.message.contains("iteration product") })
    }

    @Test
    fun `for nesting deeper than two is rejected`() {
        val source =
            """
            void main() {
              float acc = 0.0;
              for (int i = 0; i < 2; i++) {
                for (int j = 0; j < 2; j++) {
                  for (int k = 0; k < 2; k++) {
                    acc += 1.0;
                  }
                }
              }
              fragColor = vec4(acc);
            }
            """.trimIndent()
        assertTrue(errors(source).any { it.message.contains("depth") })
    }

    @Test
    fun `unbounded for loop is rejected`() {
        val source =
            """
            void main() {
              for (;;) { }
              fragColor = vec4(1.0);
            }
            """.trimIndent()
        assertTrue(errors(source).any { it.message.contains("unbounded") })
        // Non-literal bound.
        val dynamic =
            """
            void main() {
              int n = 10;
              for (int i = 0; i < n; i++) { }
              fragColor = vec4(1.0);
            }
            """.trimIndent()
        assertTrue(errors(dynamic).any { it.message.contains("unbounded") })
    }

    @Test
    fun `slider color and point2d params are parsed with types`() {
        val source =
            """
            uniform float uGain; // @slider(0.0, 2.0, 1.0)
            uniform vec3 uTint;  // @color(1.0, 0.5, 0.25)
            uniform vec2 uCenter; // @point2d(0.5, 0.5)
            void main() { fragColor = vec4(uTint * uGain, 1.0); }
            """.trimIndent()
        val result = GlslSandboxValidator.validate(source) as GlslValidationResult.Valid
        val params = result.params.associateBy { it.name }
        assertEquals(3, params.size)
        assertEquals(GlslParamType.SLIDER, params.getValue("uGain").type)
        assertEquals("float", params.getValue("uGain").glslType)
        assertEquals(0f, params.getValue("uGain").min)
        assertEquals(2f, params.getValue("uGain").max)
        assertEquals(listOf(1f), params.getValue("uGain").defaultValue)
        assertEquals(GlslParamType.COLOR, params.getValue("uTint").type)
        assertEquals("vec3", params.getValue("uTint").glslType)
        assertEquals(listOf(1f, 0.5f, 0.25f), params.getValue("uTint").defaultValue)
        assertEquals(GlslParamType.POINT2D, params.getValue("uCenter").type)
        assertEquals("vec2", params.getValue("uCenter").glslType)
        assertEquals(listOf(0.5f, 0.5f), params.getValue("uCenter").defaultValue)
    }

    @Test
    fun `wrapped shader uses the fullscreenquad es3 contract`() {
        val source = "void main() { fragColor = vec4(vUv, 0.0, 1.0); }"
        val wrapped = GlslSandboxValidator.wrappedSourceOrNull(source)!!
        assertTrue(wrapped.startsWith("#version 300 es"))
        assertTrue(wrapped.contains("in vec2 vUv;"))
        assertTrue(wrapped.contains("out vec4 fragColor;"))
        assertTrue(wrapped.contains("void main()"))
    }

    @Test
    fun `snippet without main is wrapped in a main body`() {
        val wrapped = GlslSandboxValidator.wrappedSourceOrNull("fragColor = vec4(vUv, 0.0, 1.0);")!!
        assertTrue(wrapped.contains("void main() {"))
        assertTrue(wrapped.contains("fragColor = vec4(vUv, 0.0, 1.0);"))
    }

    @Test
    fun `version and extension directives are stripped from the body`() {
        val source =
            """
            #version 300 es
            #extension GL_OES_standard_derivatives : enable
            void main() { fragColor = vec4(1.0); }
            """.trimIndent()
        // Banned extension -> invalid, but the wrapped best-effort body has one #version.
        val result = GlslSandboxValidator.validate(source)
        assertTrue(result is GlslValidationResult.Invalid)
        val wrapped = (result as GlslValidationResult.Invalid).wrappedSource!!
        assertEquals(1, Regex("#version").findAll(wrapped).count())
        assertTrue(!wrapped.contains("#extension"))
    }

    @Test
    fun `invalid result is null from the convenience accessor`() {
        // Safe constant defines now pass through the bounded preprocessor.
        assertNotNull(GlslSandboxValidator.wrappedSourceOrNull("#define X 1\nvoid main(){ float y = X; }"))
        // A recursive define bomb is still rejected.
        assertNull(GlslSandboxValidator.wrappedSourceOrNull("#define A A\nvoid main(){ float y = A; }"))
    }

    @Test
    fun `block comments spanning lines preserve line numbers`() {
        val source =
            "void main() {\n" +
                "/* a comment\n" +
                "   still comment */\n" +
                "  while (true) { }\n" +
                "}"
        val errs = errors(source)
        // The `while` is on original line 4.
        assertEquals(4, errs.first { it.message.contains("while") }.line)
    }

    @Test
    fun `for iteration estimation handles all comparison forms`() {
        assertEquals(10L, GlslSandboxValidator.estimateForCount("int i = 0; i < 10; i++"))
        assertEquals(11L, GlslSandboxValidator.estimateForCount("int i = 0; i <= 10; i++"))
        assertEquals(5L, GlslSandboxValidator.estimateForCount("int i = 10; i > 0; i -= 2"))
        assertEquals(6L, GlslSandboxValidator.estimateForCount("int i = 10; i >= 0; i -= 2"))
        assertNull(GlslSandboxValidator.estimateForCount("int i = 0; i < n; i++"))
        assertNull(GlslSandboxValidator.estimateForCount(";;"))
    }
}
