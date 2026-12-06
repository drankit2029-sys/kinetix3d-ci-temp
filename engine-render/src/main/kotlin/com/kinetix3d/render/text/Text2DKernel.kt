/*
 * Kinetix3D Studio — engine-render (Phase 5B Text2D)
 * Text2D engine kernel. #version 300 es inline shader. Zero rustybuzz, minSdk 26.
 *
 * Reads text from (node.inputs["text"] as? NodeInput.Literal)?.value; fontSizeSp
 * + range-selector params via DagParamResolver; renders shaped runs in a single
 * batched draw call; premultiplied alpha; trimCaches() + release().
 */

package com.kinetix3d.render.text

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES20
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.render.DagParamResolver
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class Text2DKernel(
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
    private val shaper: GlyphShaper = AndroidGlyphShaper(),
) {
    private var program = 0
    private var vao = 0
    private var vbo = 0
    private val atlas = GlyphAtlasCache(profile)
    private var ready = false

    fun initialize(): Boolean {
        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        if (program == 0) return false
        val vaoArr = IntArray(1)
        android.opengl.GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]
        val vboArr = IntArray(1)
        GLES20.glGenBuffers(1, vboArr, 0)
        vbo = vboArr[0]
        ready = true
        return true
    }

    /**
     * Render a `kinetix.text2d` node. Params resolved via DagParamResolver.
     * [nodeId] identifies the node; [outputFramebuffer]; [width]/[height].
     */
    fun render(
        graph: NodeGraph,
        nodeId: String,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        ptsUs: Long,
        overrides: com.kinetix3d.model.TransientOverrideMap = com.kinetix3d.model.TransientOverrideMap.EMPTY,
        timeSeconds: Float = 0f,
    ) {
        if (!ready) return
        val node = graph.nodes[nodeId]
        val text = (node?.inputs?.get("text") as? NodeInput.Literal)?.value.orEmpty()
        val p = param(graph, nodeId, ptsUs, overrides)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        // clear to transparent (premultiplied)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (text.isNotEmpty()) {
            renderTextBatched(text, p, width, height, timeSeconds)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun param(
        graph: NodeGraph,
        nodeId: String,
        ptsUs: Long,
        overrides: com.kinetix3d.model.TransientOverrideMap,
    ): TextParams {
        fun r(
            key: String,
            def: Float,
        ) = DagParamResolver.resolve(graph, nodeId, key, def, ptsUs, overrides)
        return TextParams(
            fontSizeSp = r("fontSizeSp", 48f),
            selectorStart = r("selectorStart", 0f),
            selectorEnd = r("selectorEnd", 1f),
            selectorOffset = r("selectorOffset", 0f),
            staggerMode = r("staggerMode", 0f).toInt().coerceIn(0, 2),
            charOpacity = r("charOpacity", 1f),
            charOffsetY = r("charOffsetY", 0f),
            charScale = r("charScale", 1f),
            tracking = r("tracking", 0f),
            // which unit mode
            rangeMode = TextRangeMode.CHARACTER,
            // text color (premultiplied output)
            colorR = r("color.r", 1f),
            colorG = r("color.g", 1f),
            colorB = r("color.b", 1f),
            colorA = r("color.a", 1f),
        )
    }

    private data class TextParams(
        val fontSizeSp: Float,
        val selectorStart: Float,
        val selectorEnd: Float,
        val selectorOffset: Float,
        val staggerMode: Int,
        val charOpacity: Float,
        val charOffsetY: Float,
        val charScale: Float,
        val tracking: Float,
        val rangeMode: TextRangeMode,
        val colorR: Float,
        val colorG: Float,
        val colorB: Float,
        val colorA: Float,
    )

    /** Single batched draw call for all shaped glyphs. */
    private fun renderTextBatched(
        text: String,
        p: TextParams,
        width: Int,
        height: Int,
        timeSeconds: Float,
    ) {
        // range-selector transforms per character
        val transforms =
            TextRangeSelector.charTransforms(
                text = text,
                mode = p.rangeMode,
                selectorStart = p.selectorStart,
                selectorEnd = p.selectorEnd,
                selectorOffset = p.selectorOffset,
                staggerMode = p.staggerMode,
                opacityTarget = p.charOpacity,
                offsetYTarget = p.charOffsetY,
                scaleTarget = p.charScale,
                trackingTarget = p.tracking,
            )

        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = p.fontSizeSp
            }

        // Build per-glyph quads into one batch.
        val verts = ArrayList<Float>(text.length * 6 * VERTEX_STRIDE)
        val clusters = shaper.graphemeClusters(text)
        var penX = 0f
        val pxScale = p.fontSizeSp / (height.toFloat() * 0.5f) // rough sp->ndc

        // map cluster index to per-character transform index
        var charCursor = 0
        for ((ci, cluster) in clusters.withIndex()) {
            val clusterText = text.substring(cluster.start, cluster.end)
            // transform for this unit
            val t = transforms.getOrElse(charCursor) { CharTransform() }
            charCursor += (cluster.end - cluster.start)

            // rasterize cluster into a small bitmap, extract alpha (GL_R8)
            val glyphBitmap = rasterizeCluster(clusterText, paint)
            val gw = glyphBitmap.width
            val gh = glyphBitmap.height
            val alphaBytes = extractAlpha(glyphBitmap)
            val atlasGlyph =
                atlas.obtain(
                    key = "cluster:$clusterText:${p.fontSizeSp}",
                    w = gw,
                    h = gh,
                    pixels = alphaBytes,
                )
            glyphBitmap.recycle()

            val advance = paint.measureText(clusterText) * pxScale
            val trackingPx = (t.trackingOffset) * pxScale + p.tracking * pxScale
            val scale = t.scale
            val opacity = t.opacity

            if (atlasGlyph != null) {
                val sizeW = (gw * pxScale) * scale
                val sizeH = (gh * pxScale) * scale
                val x0 = penX + t.offsetX + t.trackingOffset
                val y0 = t.offsetY + 1f - sizeH // baseline-ish
                // quad in NDC
                val l = x0 * 2f - 1f
                val r = (x0 + sizeW) * 2f - 1f
                val tp = 1f - y0 * 2f
                val b = 1f - (y0 + sizeH) * 2f
                // 6 verts: pos(x,y) + uv + opacity + color
                addQuad(verts, l, tp, r, b, atlasGlyph, opacity, p)
            }
            penX += advance + trackingPx
        }

        if (verts.isEmpty()) return

        val floats = FloatArray(verts.size)
        for (i in verts.indices) floats[i] = verts[i]
        val buf: FloatBuffer = ByteBuffer.allocateDirect(floats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(floats).position(0)

        GLES20.glUseProgram(program)
        android.opengl.GLES30.glBindVertexArray(vao)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, floats.size * 4, buf, GLES20.GL_DYNAMIC_DRAW)
        val stride = VERTEX_STRIDE * 4
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, stride, 0)
        GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, stride, 2 * 4)
        GLES20.glEnableVertexAttribArray(2)
        GLES20.glVertexAttribPointer(2, 1, GLES20.GL_FLOAT, false, stride, 4 * 4)
        // atlas page texture (first page); multi-page batches share unit 0 in this single-page path
        val atlasTexLoc = GLES20.glGetUniformLocation(program, "uAtlas")
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lastAtlasTexture)
        GLES20.glUniform1i(atlasTexLoc, 0)
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(program, "uColor"),
            p.colorR,
            p.colorG,
            p.colorB,
            p.colorA,
        )

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, floats.size / VERTEX_STRIDE)
        GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glDisableVertexAttribArray(0)
        GLES20.glDisableVertexAttribArray(1)
        GLES20.glDisableVertexAttribArray(2)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        android.opengl.GLES30.glBindVertexArray(0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    @Volatile private var lastAtlasTexture: Int = 0

    private fun addQuad(
        verts: ArrayList<Float>,
        l: Float,
        tp: Float,
        r: Float,
        b: Float,
        g: AtlasGlyph,
        opacity: Float,
        p: TextParams,
    ) {
        lastAtlasTexture = g.pageTextureId
        // triangle 1
        emit(verts, l, tp, g.u0, g.v0, opacity)
        emit(verts, r, tp, g.u1, g.v0, opacity)
        emit(verts, l, b, g.u0, g.v1, opacity)
        // triangle 2
        emit(verts, r, tp, g.u1, g.v0, opacity)
        emit(verts, r, b, g.u1, g.v1, opacity)
        emit(verts, l, b, g.u0, g.v1, opacity)
    }

    private fun emit(
        verts: ArrayList<Float>,
        x: Float,
        y: Float,
        u: Float,
        v: Float,
        opacity: Float,
    ) {
        verts += x
        verts += y
        verts += u
        verts += v
        verts += opacity
    }

    private fun rasterizeCluster(
        cluster: String,
        paint: Paint,
    ): Bitmap {
        val w = maxOf(1, paint.measureText(cluster).toInt() + 4)
        val h = maxOf(1, (paint.textSize * 1.4f).toInt() + 4)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // rasterize with shaping (context preserved inside single-cluster draw)
        shaper.rasterize(canvas, cluster, paint, x = 2f, y = paint.textSize + 2f, isRtl = false)
        return bmp
    }

    /** Extract alpha channel as GL_R8 single-channel bytes. */
    private fun extractAlpha(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h)
        for (i in pixels.indices) {
            out[i] = ((pixels[i] ushr 24) and 0xFF).toByte()
        }
        return out
    }

    /** Releases transient glyph atlas caches. */
    fun trimCaches() {
        atlas.trim()
    }

    fun release() {
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        if (vbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(vbo), 0)
            vbo = 0
        }
        if (vao != 0) {
            android.opengl.GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            vao = 0
        }
        atlas.release()
        ready = false
    }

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
        private const val VERTEX_STRIDE = 5 // x,y,u,v,opacity

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in float aOpacity;
out vec2 vUv;
out float vOpacity;
void main(){
  gl_Position = vec4(aPos, 0.0, 1.0);
  vUv = aUv;
  vOpacity = aOpacity;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
in float vOpacity;
uniform sampler2D uAtlas; // GL_R8 coverage
uniform vec4 uColor;
out vec4 fragColor;
void main(){
  float cov = texture(uAtlas, vUv).r;
  float a = clamp(cov * vOpacity * uColor.a, 0.0, 1.0);
  // premultiplied alpha
  fragColor = vec4(uColor.rgb * a, a);
}
"""
    }
}
