/*
 * Kinetix3D Studio — engine-render
 * Phase 6B live GLSL sandbox kernel. Compiles user snippets safely through
 * [FullscreenQuadEs3] (the Phase 4 ES 3.0 quad contract), capturing structured
 * line-numbered errors while retaining the last-known-good program. On an
 * initial compile error it installs a pass-through fallback.
 *
 * The validator ([GlslSandboxValidator]) runs first; nothing here executes
 * arbitrary user code beyond the shader compiler itself.
 */

package com.kinetix3d.render.glsl

import android.opengl.GLES20
import android.util.Log
import com.kinetix3d.render.FullscreenQuadEs3

class LiveGlslSandboxKernel {
    private var activeQuad: FullscreenQuadEs3? = null
    private var fallbackQuad: FullscreenQuadEs3? = null
    private var lastKnownGoodSource: String? = null

    /** Current program id (0 when nothing compiled). */
    val programId: Int get() = activeQuad?.programId ?: 0

    /** Last successfully compiled wrapped source, or null. */
    val lastGoodSource: String? get() = lastKnownGoodSource

    /** Structured line-numbered compile errors from the last [compile] call. */
    var lastErrors: List<GlslError> = emptyList()
        private set

    /** True when the last compile failed and we're drawing the fallback/last-good. */
    var usingFallback: Boolean = false
        private set

    /**
     * Validate + compile [userSource]. On success installs it as the new
     * last-known-good. On failure keeps the previous program (or compiles a
     * pass-through fallback if none exists yet) and returns false with
     * [lastErrors] populated.
     */
    fun compile(userSource: String): Boolean {
        // Single canonical pipeline: [GlslSandboxValidator.validate] runs
        // ShaderToyAdapter.adapt -> SafeGlslPreprocessor.preprocess -> validation.
        // No redundant SafeGlslPreprocessor call here.
        val validation = GlslSandboxValidator.validate(userSource)
        if (validation is GlslValidationResult.Invalid) {
            lastErrors = validation.errors
            ensureFallbackOrLastGood()
            return false
        }
        val wrapped = (validation as GlslValidationResult.Valid).wrappedSource

        // Pre-flight diagnostics: capture the driver's line-numbered log without
        // touching the forbidden FullscreenQuadEs3.kt.
        val diagnostics = diagnoseCompile(wrapped)
        if (diagnostics.isNotEmpty()) {
            lastErrors = diagnostics
            ensureFallbackOrLastGood()
            return false
        }

        val quad = FullscreenQuadEs3()
        if (!quad.create(wrapped)) {
            // Driver rejected what diagnostics accepted: report a generic error.
            lastErrors = listOf(GlslError(0, "shader program link/compile failed (see logcat '$TAG')"))
            ensureFallbackOrLastGood()
            return false
        }
        // Success: swap in, release the old active program.
        val old = activeQuad
        activeQuad = quad
        lastKnownGoodSource = wrapped
        lastErrors = emptyList()
        usingFallback = false
        old?.release()
        return true
    }

    /**
     * Draw the active (or fallback) program full-screen.
     *
     * Defaulted params preserve 100% backward compatibility. Binds runtime
     * uniforms whenever the linked program declares them:
     * `uSource` (texture unit 0), `uTexture` (texture unit 0),
     * `uTime` ([timeSec]), `uResolution` ([width], [height]).
     */
    fun draw(
        timeSec: Float = 0f,
        width: Int = 1,
        height: Int = 1,
    ) {
        val quad = activeQuad ?: fallbackQuad ?: return
        val program = quad.programId
        if (program != 0) {
            GLES20.glUseProgram(program)
            val uSource = GLES20.glGetUniformLocation(program, "uSource")
            if (uSource >= 0) GLES20.glUniform1i(uSource, 0)
            val uTexture = GLES20.glGetUniformLocation(program, "uTexture")
            if (uTexture >= 0) GLES20.glUniform1i(uTexture, 0)
            val uTime = GLES20.glGetUniformLocation(program, "uTime")
            if (uTime >= 0) GLES20.glUniform1f(uTime, timeSec)
            val uResolution = GLES20.glGetUniformLocation(program, "uResolution")
            if (uResolution >= 0) GLES20.glUniform2f(uResolution, width.toFloat(), height.toFloat())
        }
        quad.draw()
    }

    /** Release all GL programs. */
    fun release() {
        activeQuad?.release()
        fallbackQuad?.release()
        activeQuad = null
        fallbackQuad = null
        lastKnownGoodSource = null
        lastErrors = emptyList()
        usingFallback = false
    }

    /** Keep last-known-good if present, otherwise install a pass-through fallback. */
    private fun ensureFallbackOrLastGood() {
        if (activeQuad != null) {
            usingFallback = true
            return
        }
        if (fallbackQuad == null) {
            val quad = FullscreenQuadEs3()
            if (quad.create(PASS_THROUGH_FRAGMENT)) fallbackQuad = quad
        }
        usingFallback = true
    }

    /**
     * Compile [wrapped] in a disposable program purely to read the info log.
     * Returns parsed line-numbered errors (empty when it compiles).
     */
    private fun diagnoseCompile(wrapped: String): List<GlslError> {
        val shader = GLES20.glCreateShader(GLES20.GL_FRAGMENT_SHADER)
        if (shader == 0) return emptyList()
        try {
            GLES20.glShaderSource(shader, wrapped)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] != 0) return emptyList()
            val log = GLES20.glGetShaderInfoLog(shader).orEmpty()
            Log.w(TAG, "sandbox shader compile failed: $log")
            return parseInfoLog(log)
        } finally {
            GLES20.glDeleteShader(shader)
        }
    }

    companion object {
        private const val TAG = "KinetixGlslSandbox"

        /**
         * Pass-through fallback honoring the FullscreenQuadEs3 contract
         * (`in vec2 vUv; out vec4 fragColor;`), sampling an optional input.
         */
        const val PASS_THROUGH_FRAGMENT: String = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTexture;
out vec4 fragColor;
void main() {
  fragColor = texture(uTexture, vUv);
}
"""

        /** Parse driver logs like `0:12(5): error: ...` into structured errors. */
        fun parseInfoLog(log: String): List<GlslError> {
            val errors = ArrayList<GlslError>()
            val regex = Regex("""(\d+):(\d+)\((\d+)\):\s*(error|warning)\s*:\s*(.*)""")
            for (line in log.lines()) {
                val match = regex.find(line)
                if (match != null) {
                    val shaderIndex = match.groupValues[1].toIntOrNull() ?: 0
                    val lineNo = match.groupValues[2].toIntOrNull() ?: 0
                    val severity = match.groupValues[4]
                    val message = match.groupValues[5]
                    if (severity == "error" || severity == "warning") {
                        errors.add(GlslError(lineNo, message.trim(), "shader#$shaderIndex"))
                    }
                } else if (line.contains("error", ignoreCase = true) && line.isNotBlank()) {
                    errors.add(GlslError(0, line.trim()))
                }
            }
            if (errors.isEmpty() && log.isNotBlank()) {
                errors.add(GlslError(0, log.trim()))
            }
            return errors
        }
    }
}
