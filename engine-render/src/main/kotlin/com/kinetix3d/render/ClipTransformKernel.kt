/*
 * Kinetix3D Studio — engine-render
 * ES 3.00 clip-transform pass: inverse-UV samples the source texture, black
 * outside [0,1]^2. Uses FullscreenQuadEs3 (that file stays untouched).
 */

package com.kinetix3d.render

import android.opengl.GLES20

class ClipTransformKernel {
    private val quad = FullscreenQuadEs3()

    private var uTextureLoc = -1
    private var uUvMatrixLoc = -1
    private var uOpacityLoc = -1
    private var uEdgeModeLoc = -1

    fun initialize(): Boolean {
        val ok = quad.create(FRAGMENT_SHADER)
        if (!ok) return false
        uTextureLoc = GLES20.glGetUniformLocation(quad.programId, "uTexture")
        uUvMatrixLoc = GLES20.glGetUniformLocation(quad.programId, "uUvMatrix")
        uOpacityLoc = GLES20.glGetUniformLocation(quad.programId, "uOpacity")
        uEdgeModeLoc = GLES20.glGetUniformLocation(quad.programId, "uEdgeMode")
        return uTextureLoc >= 0 && uUvMatrixLoc >= 0
    }

    fun draw(
        sourceTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        uvMatrix: FloatArray,
        opacity: Float = 1f,
        edgeMode: Int = 0,
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(quad.programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTexture)
        GLES20.glUniform1i(uTextureLoc, 0)
        GLES20.glUniformMatrix3fv(uUvMatrixLoc, 1, false, uvMatrix, 0)
        if (uOpacityLoc >= 0) GLES20.glUniform1f(uOpacityLoc, opacity.coerceIn(0f, 1f))
        if (uEdgeModeLoc >= 0) GLES20.glUniform1i(uEdgeModeLoc, edgeMode.coerceIn(0, 3))
        quad.draw()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun release() {
        quad.release()
    }

    companion object {
        const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTexture;
uniform mat3 uUvMatrix;
uniform float uOpacity;
uniform int uEdgeMode;
out vec4 fragColor;
void main() {
    vec3 src = uUvMatrix * vec3(vUv, 1.0);
    float a = clamp(uOpacity, 0.0, 1.0);
    if (uEdgeMode == 1) {
        vec2 clamped = clamp(src.xy, 0.0, 1.0);
        vec4 c = texture(uTexture, clamped);
        fragColor = vec4(c.rgb * a, c.a * a);
    } else if (uEdgeMode == 2) {
        vec2 mirrored = 1.0 - abs(mod(src.xy, 2.0) - 1.0);
        vec4 c = texture(uTexture, mirrored);
        fragColor = vec4(c.rgb * a, c.a * a);
    } else if (uEdgeMode == 3) {
        vec2 repeated = fract(src.xy);
        vec4 c = texture(uTexture, repeated);
        fragColor = vec4(c.rgb * a, c.a * a);
    } else {
        if (src.x < 0.0 || src.x > 1.0 || src.y < 0.0 || src.y > 1.0) {
            fragColor = vec4(0.0, 0.0, 0.0, 0.0);
        } else {
            vec4 c = texture(uTexture, src.xy);
            fragColor = vec4(c.rgb * a, c.a * a);
        }
    }
}
"""
    }
}
