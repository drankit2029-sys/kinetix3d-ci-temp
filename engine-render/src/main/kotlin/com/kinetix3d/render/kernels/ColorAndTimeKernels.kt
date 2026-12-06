/*
 * Kinetix3D Studio — engine-render (Phase 5B)
 * Polymorphic #version 300 es color & time kernels.
 *
 * color-suite (duotone shadowColor/highlightColor), keyer (difference,
 * color_range, choke), time-fx (motion_blur, strobe, slit_scan, shutterAngle)
 * + datamosh, backed by pure-Kotlin [TimeFxBudgetPolicy].
 *
 * Inline shaders, reuse FullscreenQuadEs3, premultiplied alpha (un-premultiply
 * max(a,1e-5), re-multiply on exit), release() deletes all GL resources,
 * trimCaches() flushes TimeFX ring buffer + datamosh FBOs.
 */

package com.kinetix3d.render.kernels

import android.opengl.GLES20
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.render.FullscreenQuadEs3

class ColorAndTimeKernels(
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
) {
    // color-suite
    private val colorSuiteQuad = FullscreenQuadEs3()

    // keyer
    private val keyerQuad = FullscreenQuadEs3()

    // time-fx + datamosh
    private val timeFxQuad = FullscreenQuadEs3()
    private val datamoshQuad = FullscreenQuadEs3()
    private val copyQuad = FullscreenQuadEs3()

    // ---- TimeFX temporal ring buffer (RGBA8 history) ----
    private val history = ArrayList<Int>() // texture ids, oldest first
    private var ringWidth = 0
    private var ringHeight = 0
    private var historyFbo = 0

    // ---- datamosh persistent FBO ----
    private var datamoshFbo = 0
    private var datamoshTexture = 0
    private var datamoshW = 0
    private var datamoshH = 0

    fun initialize(): Boolean =
        colorSuiteQuad.create(COLOR_SUITE_FRAG) &&
            keyerQuad.create(KEYER_FRAG) &&
            timeFxQuad.create(TIME_FX_FRAG) &&
            datamoshQuad.create(DATA_MOSH_FRAG) &&
            copyQuad.create(COPY_FRAG)

    // ===================== color-suite =====================
    enum class ColorSuiteMode { CDL, CURVES, LUT, HSL, DUOTONE }

    fun renderColorSuite(
        inputTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        exposure: Float,
        mode: ColorSuiteMode,
        shadowColorR: Float = 0f,
        shadowColorG: Float = 0f,
        shadowColorB: Float = 0f,
        shadowColorA: Float = 1f,
        highlightColorR: Float = 1f,
        highlightColorG: Float = 1f,
        highlightColorB: Float = 1f,
        highlightColorA: Float = 1f,
    ) {
        bind(inputTexture, outputFramebuffer, width, height, colorSuiteQuad)
        val p = colorSuiteQuad.programId
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uTexture"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uContrast"), contrast)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uSaturation"), saturation)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uTemperature"), temperature)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uExposure"), exposure)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uMode"), mode.ordinal)
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(p, "uShadowColor"),
            shadowColorR,
            shadowColorG,
            shadowColorB,
            shadowColorA,
        )
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(p, "uHighlightColor"),
            highlightColorR,
            highlightColorG,
            highlightColorB,
            highlightColorA,
        )
        colorSuiteQuad.draw()
        unbind()
    }

    // ===================== keyer =====================
    enum class KeyerMode { CHROMA, POLYHEDRAL, LUMA, DIFFERENCE, COLOR_RANGE }

    fun renderKeyer(
        inputTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        keyColorR: Float,
        keyColorG: Float,
        keyColorB: Float,
        keyColorA: Float,
        tolerance: Float,
        softness: Float,
        despill: Float,
        choke: Float,
        mode: KeyerMode,
    ) {
        bind(inputTexture, outputFramebuffer, width, height, keyerQuad)
        val p = keyerQuad.programId
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uTexture"), 0)
        GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "uKeyColor"), keyColorR, keyColorG, keyColorB, keyColorA)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uTolerance"), tolerance)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uSoftness"), softness)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uDespill"), despill)
        // choke in texels
        GLES20.glUniform2f(GLES20.glGetUniformLocation(p, "uTexel"), 1f / width, 1f / height)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uChoke"), choke)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uMode"), mode.ordinal)
        keyerQuad.draw()
        unbind()
    }

    // ===================== time-fx =====================
    enum class TimeFxMode { ECHO, FREEZE, MOTION_BLUR, STROBE, SLIT_SCAN }

    fun renderTimeFx(
        inputTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        mode: TimeFxMode,
        shutterAngle: Float,
        stepSeconds: Float,
        echoCount: Int,
        timeSeconds: Float,
        tier: HardwareTier = profile.tier,
    ) {
        // maintain temporal history ring
        ensureRing(width, height, tier)
        pushHistory(inputTexture, width, height, tier)

        val slots =
            TimeFxBudgetPolicy.maxSlots(
                tier = tier,
                export = false,
                width = width,
                height = height,
            )

        bind(inputTexture, outputFramebuffer, width, height, timeFxQuad)
        val p = timeFxQuad.programId
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uTexture"), 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uMode"), mode.ordinal)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uShutterAngle"), shutterAngle)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uStepSeconds"), stepSeconds)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uEchoCount"), echoCount.coerceIn(1, slots))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uTime"), timeSeconds)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uSlots"), slots)
        // bind history frames to texture units 1..
        val historyCount = history.size.coerceAtMost(slots)
        for (i in 0 until historyCount) {
            val unit = 1 + i
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, history[history.size - 1 - i])
        }
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uHistoryCount"), historyCount)
        // uHistory sampler array -> contiguous units
        val units = IntArray(MAX_HISTORY_UNITS) { if (it < historyCount) it + 1 else 0 }
        GLES20.glUniform1iv(GLES20.glGetUniformLocation(p, "uHistory"), units.size, units, 0)
        timeFxQuad.draw()
        // unbind history
        for (i in 0 until historyCount) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + 1 + i)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        unbind()
    }

    // ===================== datamosh =====================
    fun renderDatamosh(
        inputTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        intensity: Float,
        seed: Float,
    ) {
        ensureDatamosh(width, height)
        // draw into datamosh persistent FBO combining current + previous
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, datamoshFbo)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexture)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, datamoshTexture)
        val dp = datamoshQuad.programId
        GLES20.glUseProgram(dp)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(dp, "uCurrent"), 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(dp, "uPrevious"), 1)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dp, "uIntensity"), intensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dp, "uSeed"), seed)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(dp, "uTexel"), 1f / width, 1f / height)
        datamoshQuad.draw()

        // copy datamosh result to output
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, datamoshTexture)
        val cp = copyQuad.programId
        GLES20.glUseProgram(cp)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(cp, "uTexture"), 0)
        copyQuad.draw()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    // ===================== trim / release =====================

    /** Flush TimeFX ring buffer + datamosh FBOs. */
    fun trimCaches() {
        clearHistory()
        deleteDatamosh()
    }

    fun release() {
        trimCaches()
        colorSuiteQuad.release()
        keyerQuad.release()
        timeFxQuad.release()
        datamoshQuad.release()
        copyQuad.release()
    }

    // ===================== internals =====================
    private fun ensureRing(
        width: Int,
        height: Int,
        tier: HardwareTier = profile.tier,
    ) {
        val (w, h) = TimeFxBudgetPolicy.clampFrame(tier, width, height)
        if (ringWidth == w && ringHeight == h && historyFbo != 0) return
        clearHistory()
        ringWidth = w
        ringHeight = h
        // scratch FBO used to snapshot incoming frames into ring textures
        val fbos = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        historyFbo = fbos[0]
    }

    private fun pushHistory(
        inputTexture: Int,
        width: Int,
        height: Int,
        tier: HardwareTier = profile.tier,
    ) {
        val slots =
            TimeFxBudgetPolicy.maxSlots(tier, export = false, width = ringWidth, height = ringHeight)
        // copy current frame into a new ring texture
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            ringWidth,
            ringHeight,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        // render input into ring texture at ring resolution
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, historyFbo)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            tex[0],
            0,
        )
        GLES20.glViewport(0, 0, ringWidth, ringHeight)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexture)
        val cp = copyQuad.programId
        GLES20.glUseProgram(cp)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(cp, "uTexture"), 0)
        copyQuad.draw()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        history += tex[0]
        while (history.size > slots.coerceAtLeast(1)) {
            GLES20.glDeleteTextures(1, intArrayOf(history.removeAt(0)), 0)
        }
    }

    private fun clearHistory() {
        for (t in history) GLES20.glDeleteTextures(1, intArrayOf(t), 0)
        history.clear()
        if (historyFbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(historyFbo), 0)
            historyFbo = 0
        }
        ringWidth = 0
        ringHeight = 0
    }

    private fun ensureDatamosh(
        width: Int,
        height: Int,
    ) {
        if (datamoshFbo != 0 && datamoshW == width && datamoshH == height) return
        deleteDatamosh()
        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        GLES20.glGenTextures(1, texs, 0)
        datamoshFbo = fbos[0]
        datamoshTexture = texs[0]
        datamoshW = width
        datamoshH = height
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, datamoshTexture)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            width,
            height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, datamoshFbo)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            datamoshTexture,
            0,
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun deleteDatamosh() {
        if (datamoshFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(datamoshFbo), 0)
        if (datamoshTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(datamoshTexture), 0)
        datamoshFbo = 0
        datamoshTexture = 0
        datamoshW = 0
        datamoshH = 0
    }

    private fun bind(
        inputTexture: Int,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        quad: FullscreenQuadEs3,
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexture)
        GLES20.glUseProgram(quad.programId)
    }

    private fun unbind() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    companion object {
        private const val MAX_HISTORY_UNITS = 32

        private const val COMMON = """precision highp float;
in vec2 vUv;
out vec4 fragColor;
vec4 unpremul(vec4 c){ return vec4(c.rgb / max(c.a, 1e-5), c.a); }
vec4 premul(vec3 rgb, float a){ return vec4(rgb * a, a); }
"""

        private const val COPY_FRAG = """#version 300 es
$COMMON
uniform sampler2D uTexture;
void main(){ fragColor = texture(uTexture, vUv); }
"""

        // ---- color-suite ----
        private const val COLOR_SUITE_FRAG = """#version 300 es
$COMMON
uniform sampler2D uTexture;
uniform float uContrast;
uniform float uSaturation;
uniform float uTemperature;
uniform float uExposure;
uniform int uMode;
uniform vec4 uShadowColor;
uniform vec4 uHighlightColor;
float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
void main(){
  vec4 src = unpremul(texture(uTexture, vUv));
  vec3 rgb = src.rgb;
  float a = src.a;
  // exposure (stops)
  rgb *= pow(2.0, uExposure);
  // contrast around 0.5
  rgb = (rgb - 0.5) * uContrast + 0.5;
  // temperature
  rgb += vec3(uTemperature * 0.1, 0.0, -uTemperature * 0.1);
  // saturation
  float l = luma(rgb);
  rgb = mix(vec3(l), rgb, uSaturation);
  if (uMode == 4) { // DUOTONE
    float t = clamp(luma(rgb), 0.0, 1.0);
    vec3 shadow = uShadowColor.rgb;
    vec3 highlight = uHighlightColor.rgb;
    rgb = mix(shadow, highlight, t);
    a = a * mix(uShadowColor.a, uHighlightColor.a, t);
  }
  fragColor = premul(clamp(rgb, 0.0, 1.0), clamp(a, 0.0, 1.0));
}
"""

        // ---- keyer ----
        private const val KEYER_FRAG = """#version 300 es
$COMMON
uniform sampler2D uTexture;
uniform vec4 uKeyColor;
uniform float uTolerance;
uniform float uSoftness;
uniform float uDespill;
uniform vec2 uTexel;
uniform float uChoke;
uniform int uMode;
float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
void main(){
  vec4 src = unpremul(texture(uTexture, vUv));
  vec3 rgb = src.rgb;
  float a = src.a;
  float d;
  if (uMode == 3) {         // DIFFERENCE
    d = distance(rgb, uKeyColor.rgb);
  } else if (uMode == 4) {  // COLOR_RANGE
    d = distance(rgb, uKeyColor.rgb);
  } else if (uMode == 2) {  // LUMA
    d = abs(luma(rgb) - luma(uKeyColor.rgb));
  } else {                  // CHROMA / POLYHEDRAL
    d = distance(rgb, uKeyColor.rgb);
  }
  float soft = max(uSoftness, 1e-4);
  float alpha = smoothstep(uTolerance, uTolerance + soft, d);
  // choke erodes keyed edges
  if (uChoke > 0.0) {
    float neigh = 0.0;
    neigh += texture(uTexture, vUv + vec2(uTexel.x, 0.0)).a;
    neigh += texture(uTexture, vUv - vec2(uTexel.x, 0.0)).a;
    neigh += texture(uTexture, vUv + vec2(0.0, uTexel.y)).a;
    neigh += texture(uTexture, vUv - vec2(0.0, uTexel.y)).a;
    neigh *= 0.25;
    float chokePx = uChoke * 100.0;
    alpha = clamp(alpha + (neigh - a) * clamp(chokePx, 0.0, 1.0), 0.0, 1.0);
  }
  // despill
  if (uDespill > 0.0) {
    float green = rgb.g - max(rgb.r, rgb.b);
    rgb.g -= max(green, 0.0) * uDespill;
  }
  float outA = clamp(a * alpha, 0.0, 1.0);
  fragColor = vec4(rgb * outA, outA);
}
"""

        // ---- time-fx ----
        // Strict drivers (e.g. c2.exynos on SM-M366B) only allow sampler arrays to be
        // indexed by a constant integral expression, so dynamic indices go through
        // this unrolled helper instead of texture(uHistory[i], uv).
        private val HISTORY_SAMPLER_FN: String =
            buildString {
                appendLine("vec4 sampleHistory(int idx, vec2 uv) {")
                for (i in 0 until 32) {
                    appendLine("  if (idx == $i) return texture(uHistory[$i], uv);")
                }
                appendLine("  return vec4(0.0);")
                append("}")
            }

        private val TIME_FX_FRAG = """#version 300 es
$COMMON
uniform sampler2D uTexture;
uniform int uMode;
uniform float uShutterAngle;
uniform float uStepSeconds;
uniform int uEchoCount;
uniform float uTime;
uniform int uSlots;
uniform int uHistoryCount;
uniform sampler2D uHistory[32];
$HISTORY_SAMPLER_FN
void main(){
  vec4 cur = texture(uTexture, vUv);
  int hist = clamp(uHistoryCount, 0, 32);
  if (uMode == 0) { // ECHO
    vec4 acc = cur; float total = 1.0;
    int n = clamp(uEchoCount, 1, hist + 1);
    for (int i = 0; i < 32; i++){
      if (i >= n - 1) break;
      if (i < hist) { acc += sampleHistory(i, vUv); total += 1.0; }
    }
    fragColor = acc / total;
    return;
  } else if (uMode == 1) { // FREEZE
    fragColor = hist > 0 ? texture(uHistory[0], vUv) : cur;
    return;
  } else if (uMode == 2) { // MOTION_BLUR (shutterAngle)
    vec4 acc = cur; float total = 1.0;
    float shutter = clamp(uShutterAngle / 360.0, 0.0, 1.0);
    int n = clamp(int(ceil(shutter * float(max(hist, 1)))) + 1, 1, hist + 1);
    for (int i = 0; i < 32; i++){
      if (i >= n - 1) break;
      if (i < hist) { acc += sampleHistory(i, vUv); total += 1.0; }
    }
    fragColor = acc / total;
    return;
  } else if (uMode == 3) { // STROBE
    float step = max(uStepSeconds, 1e-4);
    bool on = mod(floor(uTime / step), 2.0) < 0.5;
    fragColor = on ? cur : (hist > 0 ? texture(uHistory[0], vUv) : vec4(0.0, 0.0, 0.0, cur.a));
    return;
  }
  // SLIT_SCAN
  float y = vUv.y;
  int idx = clamp(int(y * float(max(hist, 1))), 0, max(hist - 1, 0));
  fragColor = hist > 0 ? sampleHistory(idx, vUv) : cur;
}
"""

        // ---- datamosh ----
        private const val DATA_MOSH_FRAG = """#version 300 es
$COMMON
uniform sampler2D uCurrent;
uniform sampler2D uPrevious;
uniform float uIntensity;
uniform float uSeed;
uniform vec2 uTexel;
float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7)) + uSeed) * 43758.5453); }
void main(){
  vec4 cur = texture(uCurrent, vUv);
  vec4 prev = texture(uPrevious, vUv);
  // residual (motion vector proxy) drives smearing; keep P-frame smear
  vec2 motion = (cur.rg - prev.rg);
  float smear = clamp(uIntensity, 0.0, 1.0);
  vec2 uv = vUv - motion * smear * 0.5;
  vec4 smeared = texture(uPrevious, clamp(uv, 0.0, 1.0));
  // datamosh: retain previous P-frame data, blend current partially
  vec4 outColor = mix(smeared, cur, 1.0 - smear * 0.5);
  // residual artifact noise
  float n = hash(vUv * 100.0 + uSeed) * smear * 0.05;
  outColor.rgb += vec3(n);
  fragColor = outColor;
}
"""
    }
}
