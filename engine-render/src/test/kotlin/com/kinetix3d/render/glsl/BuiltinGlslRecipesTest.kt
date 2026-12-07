/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM tests for Phase 7A built-in MIT/CC0 GLSL recipes.
 */

package com.kinetix3d.render.glsl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BuiltinGlslRecipesTest {
    private val expectedIds =
        listOf(
            "crt_scanlines",
            "chromatic_split",
            "vignette_film",
            "halftone_dots",
            "vhs_tracking",
            "kaleidoscope",
            "neon_edge",
            "thermal_vision",
            "radial_zoom_blur",
            "pixelate_mosaic",
        )

    private val uniformSourceRegex = Regex("""\buniform\s+sampler2D\s+uSource\s*;""")
    private val uniformTimeRegex = Regex("""\buniform\s+float\s+uTime\s*;""")
    private val uniformResolutionRegex = Regex("""\buniform\s+vec2\s+uResolution\s*;""")

    @Test
    fun `exactly ten original recipes with unique non-blank ids and names`() {
        val all = BuiltinGlslRecipes.ALL
        assertEquals(10, all.size, "BuiltinGlslRecipes.ALL.size == 10")
        assertEquals(expectedIds, all.map { it.id }, "expected ids in order")
        assertEquals(all.size, all.map { it.id }.toSet().size, "ids unique")
        assertEquals(all.size, all.map { it.name }.toSet().size, "names unique")
        for (r in all) {
            assertTrue(r.id.isNotBlank(), "id non-blank")
            assertTrue(r.name.isNotBlank(), "name non-blank")
            assertTrue(r.source.isNotBlank(), "source non-blank")
            assertTrue(r.category.isNotBlank(), "category non-blank")
        }
    }

    @Test
    fun `all recipes are MIT or CC0-1_0 licensed`() {
        for (r in BuiltinGlslRecipes.ALL) {
            assertTrue(r.license == "MIT" || r.license == "CC0-1.0", "${r.id} license=${r.license}")
        }
    }

    @Test
    fun `every recipe passes SafeGlslPreprocessor and GlslSandboxValidator with zero errors`() {
        for (r in BuiltinGlslRecipes.ALL) {
            val pre = SafeGlslPreprocessor.preprocess(r.source)
            assertIs<SafeGlslPreprocessResult.Ok>(pre, "${r.id}: SafeGlslPreprocessor Ok")
            val validation = GlslSandboxValidator.validate(r.source)
            val valid = assertIs<GlslValidationResult.Valid>(validation, "${r.id}: GlslSandboxValidator.validate Valid")
            // zero errors implied by Valid; assert wrapped contract.
            assertTrue(valid.wrappedSource.startsWith("#version 300 es"))
            assertTrue(valid.wrappedSource.contains("in vec2 vUv;"))
            assertTrue(valid.wrappedSource.contains("out vec4 fragColor;"))
        }
    }

    @Test
    fun `every recipe explicitly declares uSource and uTime-uResolution when referenced`() {
        for (r in BuiltinGlslRecipes.ALL) {
            val src = r.source
            // wrap() emits no sampler; recipes must self-declare.
            assertTrue(uniformSourceRegex.containsMatchIn(src), "${r.id}: declares uniform sampler2D uSource;")

            // Declarations + body scan with declaration removed.
            val declaresTime = uniformTimeRegex.containsMatchIn(src)
            val declaresResolution = uniformResolutionRegex.containsMatchIn(src)
            val bodyNoDecl =
                src
                    .replace(uniformTimeRegex, "")
                    .replace(uniformResolutionRegex, "")
            val referencesTime = Regex("""\buTime\b""").containsMatchIn(bodyNoDecl)
            val referencesResolution = Regex("""\buResolution\b""").containsMatchIn(bodyNoDecl)

            if (referencesTime) {
                assertTrue(declaresTime, "${r.id}: references uTime -> must declare uniform float uTime;")
            }
            if (referencesResolution) {
                assertTrue(
                    declaresResolution,
                    "${r.id}: references uResolution -> must declare uniform vec2 uResolution;",
                )
            }
        }
    }

    @Test
    fun `recipes are Mali-safe no dynamic sampler indexing no unbounded loops`() {
        for (r in BuiltinGlslRecipes.ALL) {
            val noComments = GlslSandboxValidator.stripComments(r.source)
            // No dynamic sampler indexing: only uSource sampled.
            assertTrue(
                !Regex("""\buSource\s*\+""").containsMatchIn(noComments),
                "${r.id}: no dynamic sampler indexing",
            )
            // No unbounded loops (validator already enforces; belt & braces).
            assertTrue(!Regex("""\bwhile\s*\(""").containsMatchIn(noComments), "${r.id}: no while")
            assertTrue(!Regex("""\bdo\s*\{""").containsMatchIn(noComments), "${r.id}: no do")
        }
    }

    @Test
    fun `radial_zoom_blur uses bounded for i 0 less-than 8`() {
        val r = BuiltinGlslRecipes.ALL.first { it.id == "radial_zoom_blur" }
        assertTrue(
            Regex("""for\s*\(\s*int\s+i\s*=\s*0\s*;\s*i\s*<\s*8\s*;\s*i\+\+\s*\)""")
                .containsMatchIn(GlslSandboxValidator.stripComments(r.source)),
            "bounded for (int i = 0; i < 8; i++)",
        )
    }
}
