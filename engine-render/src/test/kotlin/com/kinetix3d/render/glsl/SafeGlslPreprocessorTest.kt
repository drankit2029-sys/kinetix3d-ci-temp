package com.kinetix3d.render.glsl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SafeGlslPreprocessorTest {
    private fun errors(source: String): List<GlslError> =
        when (val r = SafeGlslPreprocessor.preprocess(source)) {
            is SafeGlslPreprocessResult.Error -> r.errors
            is SafeGlslPreprocessResult.Ok -> emptyList()
        }

    private fun ok(source: String): String {
        val result = SafeGlslPreprocessor.preprocess(source)
        assertTrue(
            result is SafeGlslPreprocessResult.Ok,
            (result as? SafeGlslPreprocessResult.Error)?.errors.toString(),
        )
        return result.source
    }

    @Test
    fun `safe constant define is expanded`() {
        val out = ok("#define GAIN 1.5\nvoid main(){ float x = GAIN; }")
        assertTrue(out.contains("float x = 1.5;"))
        // Depth-2 chain is allowed.
        val chained = ok("#define A B\n#define B 2.0\nvoid main(){ float x = A; }")
        assertTrue(chained.contains("float x = 2.0;"))
    }

    @Test
    fun `include is rejected`() {
        assertTrue(errors("#include \"evil.glsl\"\nvoid main(){}").any { it.message.contains("#include") })
    }

    @Test
    fun `token pasting is rejected`() {
        assertTrue(errors("#define CAT(a, b) a ## b\nvoid main(){}").any { it.message.contains("##") })
    }

    @Test
    fun `self recursive define is rejected`() {
        assertTrue(errors("#define A A\nvoid main(){ float x = A; }").any { it.message.contains("depth") })
    }

    @Test
    fun `chained define beyond depth two is rejected`() {
        val source = "#define A B\n#define B C\n#define C 1.0\nvoid main(){ float x = A; }"
        assertTrue(errors(source).any { it.message.contains("depth") })
    }

    @Test
    fun `billion laughs define bomb is rejected quickly`() {
        val sb = StringBuilder("#define LOL0 x\n")
        for (i in 1..9) {
            sb.append("#define LOL$i ")
            sb.append((1..10).joinToString(" ") { "LOL${i - 1}" })
            sb.append('\n')
        }
        sb.append("void main(){ float v = LOL9; }\n")
        val started = System.nanoTime()
        val errs = errors(sb.toString())
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(errs.isNotEmpty())
        assertTrue(elapsedMs < 1000, "bomb took ${elapsedMs}ms")
    }

    @Test
    fun `oversized source is rejected`() {
        assertTrue(
            errors("a".repeat(SafeGlslPreprocessor.MAX_SOURCE_BYTES + 1))
                .any { it.message.contains("32 KB") },
        )
    }

    @Test
    fun `more than 64 defines is rejected`() {
        val source = (0..64).joinToString("\n") { "#define D$it $it" }
        assertTrue(errors(source).any { it.message.contains("#define") })
        val atCap = (0..63).joinToString("\n") { "#define D$it $it" }
        ok(atCap)
    }

    @Test
    fun `expanded output beyond 64 KB is rejected`() {
        val literal = "x".repeat(20_000)
        val source =
            "#define BIG $literal\n" +
                "void main(){ float a = BIG; float b = BIG; float c = BIG; float d = BIG; }"
        assertTrue(errors(source).any { it.message.contains("64 KB") })
    }

    @Test
    fun `banned extension is rejected`() {
        assertTrue(
            errors("#extension GL_EXT_gpu_shader5 : enable\nvoid main(){}")
                .any { it.message.contains("banned") },
        )
    }

    @Test
    fun `defines inside comments are ignored`() {
        val out = ok("// #define A A\n/* #define B B */\nvoid main(){}")
        assertTrue(out.contains("void main(){}"))
    }

    @Test
    fun `uniform declarations survive preprocessing`() {
        val out = ok("uniform float uGain; // @slider(0.0, 2.0, 1.0)\nvoid main(){ fragColor = vec4(uGain); }")
        assertTrue(out.contains("uniform float uGain;"))
    }
}
