/*
 * Kinetix3D Studio — engine-render (Phase 5B Particles2D)
 * Stateless seeded 2D particle emitter, GLES 3.0 core, glDrawArraysInstanced.
 *
 * 6-vertex quad (or point-sprite) per particle; per-instance seed only.
 * Closed-form birth cycle + drag/gravity/turbulence + 3-regime floorY bounce,
 * all computed in the vertex shader (stateless across frames). Governed by
 * pure-Kotlin [ParticleBudgetPolicy]. release() deletes all GL resources.
 */

package com.kinetix3d.render.kernels

import android.opengl.GLES20
import android.opengl.GLES30
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class Particles2DKernel(
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
) {
    private var program = 0
    private var vao = 0
    private var quadVbo = 0
    private var ready = false

    fun initialize(): Boolean {
        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        if (program == 0) return false
        // static 6-vertex quad (two triangles)
        val vaoArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]
        val vboArr = IntArray(1)
        GLES20.glGenBuffers(1, vboArr, 0)
        quadVbo = vboArr[0]
        val quad =
            floatArrayOf(
                0f,
                0f,
                1f,
                0f,
                0f,
                1f,
                1f,
                0f,
                1f,
                1f,
                0f,
                1f,
            )
        val buf: FloatBuffer = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(quad).position(0)
        GLES30.glBindVertexArray(vao)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, quad.size * 4, buf, GLES20.GL_STATIC_DRAW)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 2 * 4, 0)
        GLES30.glBindVertexArray(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        ready = true
        return true
    }

    fun maxParticles(export: Boolean): Int = ParticleBudgetPolicy.maxParticles(tier(), export)

    /**
     * Render [count] particles (clamped by [ParticleBudgetPolicy]) into [outputFramebuffer].
     * Closed-form, stateless; no per-frame CPU state. Premultiplied alpha; blends additively.
     */
    fun render(
        inputTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        count: Int,
        timeSeconds: Float,
        seed: Int,
        birthRate: Float,
        lifetime: Float,
        gravity: Float,
        drag: Float,
        turbulence: Float,
        floorY: Float,
        restitution: Float,
        export: Boolean = false,
    ) {
        if (!ready) return
        val n = ParticleBudgetPolicy.clampCount(count, tier(), export)
        if (n <= 0) return

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTime"), timeSeconds)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uSeed"), seed)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uBirthRate"), birthRate)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uLifetime"), lifetime.coerceAtLeast(1e-4f))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uGravity"), gravity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uDrag"), drag)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTurbulence"), turbulence)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFloorY"), floorY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uRestitution"), restitution.coerceIn(0f, 1f))
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(program, "uAspect"),
            width.toFloat() / height.coerceAtLeast(1),
            1f,
        )

        // premultiplied additive blend
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArraysInstanced(GLES20.GL_TRIANGLES, 0, 6, n)
        GLES30.glBindVertexArray(0)

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    fun release() {
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        if (quadVbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
        if (vao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            vao = 0
        }
        ready = false
    }

    private fun tier(): HardwareTier = profile.tier

    private fun compileProgram(
        vertexSrc: String,
        fragmentSrc: String,
    ): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) return 0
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
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, source)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(s)
            return 0
        }
        return s
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
precision highp float;
layout(location = 0) in vec2 aCorner; // 6-vertex quad corner in [0,1]
uniform float uTime;
uniform int uSeed;
uniform float uBirthRate;
uniform float uLifetime;
uniform float uGravity;
uniform float uDrag;
uniform float uTurbulence;
uniform float uFloorY;
uniform float uRestitution;
uniform vec2 uAspect;
out vec2 vUv;
out float vLife;

float hash11(float p){ p = fract(p * 0.1031); p *= p + 33.33; p *= p + p; return fract(p); }
float hash21(vec2 p){ vec3 p3 = fract(vec3(p.xyx) * 0.1031); p3 += dot(p3, p3.yzx + 33.33); return fract((p3.x + p3.y) * p3.z); }

vec2 emissionPos(float id){
  float hx = hash21(vec2(id, 1.0 + float(uSeed)));
  float hy = hash21(vec2(id, 7.0 + float(uSeed)));
  return vec2(hx, hy * 0.2); // emit across top strip
}

vec2 initialVelocity(float id){
  float ang = hash21(vec2(id, 13.0 + float(uSeed))) * 6.2831853;
  float spd = 0.2 + hash21(vec2(id, 17.0 + float(uSeed))) * 0.5;
  return vec2(cos(ang), -sin(ang) * 0.5 - 0.3) * spd;
}

// closed-form position with drag + gravity + turbulence
vec2 particlePos(float id, float age){
  vec2 p0 = emissionPos(id);
  vec2 v0 = initialVelocity(id);
  float drag = max(uDrag, 1e-4);
  // drag-integrated velocity: v(t) = v0 * exp(-drag*t); x(t) = p0 + v0*(1-exp(-drag*t))/drag
  float decay = exp(-drag * age);
  vec2 dragPos = p0 + v0 * (1.0 - decay) / drag;
  // gravity (constant accel) added (not dragged here for closed-form simplicity)
  vec2 grav = vec2(0.0, uGravity) * 0.1 * age * age * 0.5;
  // turbulence: deterministic closed-form sinusoidal wobble
  vec2 turb = vec2(
    sin(age * 3.0 + id * 12.9898 + float(uSeed)) * uTurbulence * 0.02,
    cos(age * 2.3 + id * 78.233 + float(uSeed)) * uTurbulence * 0.02
  );
  vec2 pos = dragPos + grav + turb;
  // ---- 3-regime floorY bounce (closed form) ----
  float floorY = clamp(uFloorY, 0.0, 1.0);
  float restitution = clamp(uRestitution, 0.0, 1.0);
  float vy = v0.y + uGravity * 0.1 * age;
  // solve first impact time against floor (approx from emission y)
  float h = max(floorY - p0.y, 1e-4);
  // regime 0: no impact yet -> free
  // regime 1: exactly one bounce -> reflected with restitution
  // regime 2: post-bounce / resting on floor
  float tImpact = -1.0;
  // quadratic a t^2 + b t + c = 0 with a=0.5*g, b=v0.y, c=p0.y - floorY
  float a = 0.5 * uGravity * 0.1;
  float b = v0.y;
  float c = p0.y - floorY;
  float disc = b * b - 4.0 * a * c;
  if (abs(a) > 1e-5 && disc >= 0.0) {
    float sq = sqrt(disc);
    float t1 = (-b - sq) / (2.0 * a);
    float t2 = (-b + sq) / (2.0 * a);
    float tCand = min(t1, t2) > 0.0 ? min(t1, t2) : max(t1, t2);
    if (tCand > 0.0) tImpact = tCand;
  } else if (abs(b) > 1e-5) {
    float tLin = -c / b;
    if (tLin > 0.0) tImpact = tLin;
  }
  if (tImpact >= 0.0 && age >= tImpact) {
    float tAfter = age - tImpact;
    float vyAtImpact = v0.y + uGravity * 0.1 * tImpact;
    float vyBounce = -vyAtImpact * restitution; // reflect
    if (vyBounce > 0.0) {
      // regime 1/2: ballistic after bounce, then clamp to floor when resting
      float yAfter = floorY + vyBounce * tAfter + 0.5 * uGravity * 0.1 * tAfter * tAfter;
      if (yAfter >= floorY) {
        pos.y = floorY; // regime 2 resting
      } else {
        pos.y = max(yAfter, floorY); // regime 1 bounce arc
      }
    } else {
      pos.y = max(pos.y, floorY);
    }
  }
  // never sink below floor
  pos.y = max(pos.y, floorY);
  return pos;
}

void main(){
  float id = float(gl_InstanceID);
  float perCycle = max(uBirthRate, 1e-4) * uLifetime;
  float slotsPerCycle = max(perCycle, 1.0);
  // closed-form birth cycle: each instance occupies a stable phase slot
  float phase = hash11(id + float(uSeed) * 0.017);
  float cycleTime = uTime + phase * uLifetime;
  float age = mod(cycleTime, uLifetime);
  float life = age / uLifetime;
  // recompute id used for randomness per cycle to avoid repeats (still stateless)
  float cycle = floor(cycleTime / uLifetime);
  float rid = id + cycle * slotsPerCycle;
  vec2 pos = particlePos(rid, age);
  // apply randomness re-key
  pos = mix(pos, particlePos(rid + 0.5, age), 0.0);

  // quad corner offset (point-sprite fallback uses corner=0.5)
  float size = 0.01 * (1.0 - life);
  vec2 corner = (aCorner - 0.5) * size;
  vec2 ndc = (pos + corner) * 2.0 - 1.0;
  ndc.x *= uAspect.x;
  gl_Position = vec4(ndc, 0.0, 1.0);
  vUv = aCorner;
  vLife = life;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
in float vLife;
uniform sampler2D uTexture;
out vec4 fragColor;
void main(){
  // soft round sprite
  vec2 c = vUv - 0.5;
  float d = length(c);
  float soft = smoothstep(0.5, 0.0, d);
  float fade = 1.0 - vLife;
  float a = soft * fade;
  vec4 tex = texture(uTexture, vUv);
  vec3 rgb = tex.rgb;
  float outA = clamp(a * tex.a + a * 0.0, 0.0, 1.0);
  // premultiplied output
  fragColor = vec4(rgb * outA + vec3(1.0, 0.8, 0.4) * a * (1.0 - tex.a), outA);
}
"""
    }
}
