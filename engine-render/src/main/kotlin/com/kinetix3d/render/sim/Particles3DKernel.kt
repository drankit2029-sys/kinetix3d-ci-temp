/*
 * Kinetix3D Studio — engine-render
 * Phase 6B 3D particle rendering. `#version 300 es` GLES 3.0 instanced draw.
 * Pure-CPU simulation lives in [Particles3DSolver]; this kernel uploads
 * per-instance transforms and draws a camera-facing quad per particle.
 * trimCaches() frees transient buffers; release() deletes all GL resources.
 */

package com.kinetix3d.render.sim

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class Particles3DKernel {
    private var program = 0
    private var wboitProgram = 0
    private var vao = 0
    private var quadVbo = 0
    private var instanceVbo = 0
    private var instanceCapacityFloats = 0
    private var instanceBuffer: FloatBuffer? = null
    private var ready = false

    /** Compile program + build instanced quad. Must run on the GL thread. */
    fun initialize(): Boolean {
        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        if (program == 0) return false
        wboitProgram = compileProgram(VERTEX_SHADER, WBOIT_FRAGMENT_SHADER)
        val vaoArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]
        val vboArr = IntArray(2)
        GLES20.glGenBuffers(2, vboArr, 0)
        quadVbo = vboArr[0]
        instanceVbo = vboArr[1]

        val quad =
            floatArrayOf(
                -0.5f,
                -0.5f,
                0.5f,
                -0.5f,
                -0.5f,
                0.5f,
                0.5f,
                0.5f,
            )
        val quadBuf =
            ByteBuffer
                .allocateDirect(
                    quad.size * Float.SIZE_BYTES,
                ).order(ByteOrder.nativeOrder())
                .asFloatBuffer()
        quadBuf.put(quad).position(0)

        GLES30.glBindVertexArray(vao)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, quad.size * Float.SIZE_BYTES, quadBuf, GLES20.GL_STATIC_DRAW)
        GLES20.glEnableVertexAttribArray(ATTR_QUAD)
        GLES20.glVertexAttribPointer(ATTR_QUAD, 2, GLES20.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0)

        // Per-instance: position (xyz) + size + color (rgba) = 8 floats.
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, instanceVbo)
        GLES20.glEnableVertexAttribArray(ATTR_INSTANCE_POS)
        GLES20.glVertexAttribPointer(ATTR_INSTANCE_POS, 3, GLES20.GL_FLOAT, false, INSTANCE_STRIDE_BYTES, 0)
        GLES30.glVertexAttribDivisor(ATTR_INSTANCE_POS, 1)
        GLES20.glEnableVertexAttribArray(ATTR_INSTANCE_SIZE)
        GLES20.glVertexAttribPointer(
            ATTR_INSTANCE_SIZE,
            1,
            GLES20.GL_FLOAT,
            false,
            INSTANCE_STRIDE_BYTES,
            3 * Float.SIZE_BYTES,
        )
        GLES30.glVertexAttribDivisor(ATTR_INSTANCE_SIZE, 1)
        GLES20.glEnableVertexAttribArray(ATTR_INSTANCE_COLOR)
        GLES20.glVertexAttribPointer(
            ATTR_INSTANCE_COLOR,
            4,
            GLES20.GL_FLOAT,
            false,
            INSTANCE_STRIDE_BYTES,
            4 * Float.SIZE_BYTES,
        )
        GLES30.glVertexAttribDivisor(ATTR_INSTANCE_COLOR, 1)

        GLES30.glBindVertexArray(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        ready = true
        return true
    }

    /**
     * Draw [count] instances. [instanceData] = 8 floats/instance
     * (x,y,z,size,r,g,b,a). Writes into [outputFramebuffer]. Camera matrices
     * are column-major; particles billboard toward the camera.
     */
    fun render(
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        instanceData: FloatArray,
        count: Int,
        viewMatrix: FloatArray,
        projectionMatrix: FloatArray,
        sizeScale: Float = 1f,
        wboitMode: Boolean = false,
    ) {
        if (!ready || count <= 0) return
        val needed = count * INSTANCE_FLOATS
        ensureInstanceCapacity(needed)
        val buf = instanceBuffer ?: return
        buf.position(0)
        buf.put(instanceData, 0, needed)
        buf.position(0)

        val activeProgram = if (wboitMode && wboitProgram != 0) wboitProgram else program
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(activeProgram)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, instanceVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, needed * Float.SIZE_BYTES, buf, GLES20.GL_DYNAMIC_DRAW)

        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(activeProgram, "uView"), 1, false, viewMatrix, 0)
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(activeProgram, "uProjection"),
            1,
            false,
            projectionMatrix,
            0,
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(activeProgram, "uSizeScale"), sizeScale)

        if (wboitMode) {
            // Dual-MRT: per-attachment blend state from WboitPass.begin() must survive.
            GLES30.glDrawBuffers(
                2,
                intArrayOf(GLES20.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1),
                0,
            )
        } else {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDrawBuffers(1, intArrayOf(GLES20.GL_COLOR_ATTACHMENT0), 0)
        }

        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArraysInstanced(GLES20.GL_TRIANGLE_STRIP, 0, 4, count)
        GLES30.glBindVertexArray(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        if (wboitMode) {
            GLES30.glDrawBuffers(1, intArrayOf(GLES20.GL_COLOR_ATTACHMENT0), 0)
        }
    }

    /** Drop transient CPU/instance caches. */
    fun trimCaches() {
        instanceCapacityFloats = 0
        instanceBuffer = null
    }

    /** Delete all GL resources. */
    fun release() {
        if (instanceVbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(instanceVbo), 0)
        if (quadVbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
        if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        if (wboitProgram != 0) GLES20.glDeleteProgram(wboitProgram)
        wboitProgram = 0
        if (program != 0) GLES20.glDeleteProgram(program)
        instanceVbo = 0
        quadVbo = 0
        vao = 0
        program = 0
        ready = false
        trimCaches()
    }

    private fun ensureInstanceCapacity(floats: Int) {
        if (instanceCapacityFloats >= floats && instanceBuffer != null) return
        val capacity = floats.coerceAtLeast(INSTANCE_FLOATS)
        instanceBuffer =
            ByteBuffer.allocateDirect(capacity * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()
        instanceCapacityFloats = capacity
    }

    private fun compileProgram(
        vertexSrc: String,
        fragmentSrc: String,
    ): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES20.glDeleteShader(vs)
            if (fs != 0) GLES20.glDeleteShader(fs)
            return 0
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] == 0) {
            GLES20.glDeleteProgram(p)
            return 0
        }
        return p
    }

    private fun compileShader(
        type: Int,
        source: String,
    ): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    companion object {
        const val INSTANCE_FLOATS: Int = 8
        private const val INSTANCE_STRIDE_BYTES: Int = INSTANCE_FLOATS * Float.SIZE_BYTES
        private const val ATTR_QUAD: Int = 0
        private const val ATTR_INSTANCE_POS: Int = 1
        private const val ATTR_INSTANCE_SIZE: Int = 2
        private const val ATTR_INSTANCE_COLOR: Int = 3

        const val VERTEX_SHADER: String = """#version 300 es
layout(location = 0) in vec2 aQuad;
layout(location = 1) in vec3 aInstancePos;
layout(location = 2) in float aInstanceSize;
layout(location = 3) in vec4 aInstanceColor;
uniform mat4 uView;
uniform mat4 uProjection;
uniform float uSizeScale;
out vec4 vColor;
void main() {
  vec3 right = vec3(uView[0][0], uView[1][0], uView[2][0]);
  vec3 up = vec3(uView[0][1], uView[1][1], uView[2][1]);
  float size = aInstanceSize * uSizeScale;
  vec3 worldPos = aInstancePos + (right * aQuad.x + up * aQuad.y) * size;
  vColor = aInstanceColor;
  gl_Position = uProjection * uView * vec4(worldPos, 1.0);
}
"""

        const val FRAGMENT_SHADER: String = """#version 300 es
precision mediump float;
in vec4 vColor;
out vec4 fragColor;
void main() {
  fragColor = vColor;
}
"""

        const val WBOIT_FRAGMENT_SHADER: String = """#version 300 es
precision mediump float;
in vec4 vColor;
layout(location = 0) out vec4 fragAccum;
layout(location = 1) out vec4 fragRevealage;
void main() {
  float alpha = clamp(vColor.a, 0.0, 1.0);
  float w = clamp(pow(min(1.0, alpha * 10.0) + 0.01, 3.0) * 1e8 * pow(1.0 - gl_FragCoord.z * 0.9, 3.0), 1e-2, 3e3);
  fragAccum = vec4(vColor.rgb * alpha, alpha) * w;
  fragRevealage = vec4(alpha, alpha, alpha, alpha);
}
"""
    }
}
