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

    fun initialize(): Boolean {
        val ok = quad.create(FRAGMENT_SHADER)
        if (!ok) return false
        uTextureLoc = GLES20.glGetUniformLocation(quad.programId, "uTexture")
        uUvMatrixLoc = GLES20.glGetUniformLocation(quad.programId, "uUvMatrix")
        return uTextureLoc >= 0 && uUvMatrixLoc >= 0
    }

    fun draw(
        sourceTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        uvMatrix: FloatArray,
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(quad.programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTexture)
        GLES20.glUniform1i(uTextureLoc, 0)
        GLES20.glUniformMatrix3fv(uUvMatrixLoc, 1, false, uvMatrix, 0)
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
out vec4 fragColor;
void main() {
    vec3 src = uUvMatrix * vec3(vUv, 1.0);
    if (src.x < 0.0 || src.x > 1.0 || src.y < 0.0 || src.y > 1.0) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
    } else {
        fragColor = texture(uTexture, src.xy);
    }
}
"""
    }
}
