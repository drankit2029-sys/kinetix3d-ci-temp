/*
 * Kinetix3D Studio — engine-render (Phase 5B Text2D, P0-C rework)
 * Text2D engine kernel. #version 300 es inline shaders. Zero rustybuzz, minSdk 26.
 *
 * Canonical TextSource (P0-0, 21 fields) is decoded from node inputs via
 * TextClipHelper; static fontSize/range fall back to the source unless an
 * explicit node param / transient override exists. Glyph coverage is cached
 * in the GL_R8 atlas (zero Bitmap allocation on cache hits), drawn in
 * painter's order (background pill -> shadow -> stroke -> fill) with
 * per-page texture bucketing, and composited over the input texture when
 * one is supplied by DagRenderExecutor.
 */

package com.kinetix3d.render.text

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLES30
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.TextAlignment
import com.kinetix3d.model.TextClipHelper
import com.kinetix3d.model.TextSource
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.render.DagParamResolver
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil

/** Resolved text-render parameters (see [Text2DKernel.Companion.resolveTextParams]). */
internal data class TextParams(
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

class Text2DKernel(
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
    private val shaper: GlyphShaper = AndroidGlyphShaper(),
) {
    private var program = 0
    private var copyProgram = 0
    private var pillProgram = 0
    private var vao = 0
    private var vbo = 0
    private var quadVao = 0
    private var quadVbo = 0
    private val atlas = GlyphAtlasCache(profile)
    private var ready = false

    fun initialize(): Boolean {
        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        if (program == 0) return false
        copyProgram = compileProgram(COPY_VERTEX_SHADER, COPY_FRAGMENT_SHADER)
        pillProgram = compileProgram(PILL_VERTEX_SHADER, PILL_FRAGMENT_SHADER)
        val vaoArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]
        val vboArr = IntArray(1)
        GLES20.glGenBuffers(1, vboArr, 0)
        vbo = vboArr[0]
        // Static fullscreen quad (pos+uv) shared by the copy + pill programs.
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        quadVao = vaoArr[0]
        GLES20.glGenBuffers(1, vboArr, 0)
        quadVbo = vboArr[0]
        val quad =
            floatArrayOf(
                -1f,
                -1f,
                0f,
                0f,
                1f,
                -1f,
                1f,
                0f,
                -1f,
                1f,
                0f,
                1f,
                1f,
                -1f,
                1f,
                0f,
                1f,
                1f,
                1f,
                1f,
                -1f,
                1f,
                0f,
                1f,
            )
        val buf: FloatBuffer =
            ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(quad).position(0)
        GLES30.glBindVertexArray(quadVao)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, quad.size * 4, buf, GLES20.GL_STATIC_DRAW)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 4 * 4, 0)
        GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 4 * 4, 2 * 4)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        ready = true
        return true
    }

    /**
     * Render a `kinetix.text2d` node. The canonical [TextSource] is decoded from
     * [nodeInputs] (or the graph node's inputs when omitted) so titles composite
     * over [inputTexture] when the executor supplies one.
     */
    fun render(
        graph: NodeGraph,
        nodeId: String,
        outputFramebuffer: Int,
        width: Int,
        height: Int,
        ptsUs: Long,
        overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
        timeSeconds: Float = 0f,
        nodeInputs: Map<String, NodeInput> = emptyMap(),
        inputTexture: Int = 0,
    ) {
        if (!ready) return
        val effectiveInputs = nodeInputs.ifEmpty { graph.nodes[nodeId]?.inputs.orEmpty() }
        val source = TextClipHelper.decodeTextSourceFromInputs(effectiveInputs)
        val p = param(graph, nodeId, source, ptsUs, overrides)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outputFramebuffer)
        GLES20.glViewport(0, 0, width, height)
        if (inputTexture != 0 && copyProgram != 0) {
            blitInputTexture(inputTexture)
        } else {
            // clear to transparent (premultiplied)
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }

        if (source.text.isNotEmpty()) {
            renderTextBatched(source, p, width, height, timeSeconds)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun blitInputTexture(inputTexture: Int) {
        GLES20.glUseProgram(copyProgram)
        GLES30.glBindVertexArray(quadVao)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(copyProgram, "uInput"), 0)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun param(
        graph: NodeGraph,
        nodeId: String,
        source: TextSource,
        ptsUs: Long,
        overrides: TransientOverrideMap,
    ): TextParams = resolveTextParams(graph, nodeId, source, ptsUs, overrides)

    private data class PlacedGlyph(
        val clusterText: String,
        val clusterStart: Int,
        val x0: Float,
        val y0: Float,
        val sizeW: Float,
        val sizeH: Float,
        val transform: CharTransform,
    )

    private fun renderTextBatched(
        source: TextSource,
        p: TextParams,
        width: Int,
        height: Int,
        timeSeconds: Float,
    ) {
        val text = source.text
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
        val fontSizePx = p.fontSizeSp
        val face = typefaceFor(source)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = fontSizePx
                typeface = face
                letterSpacing = source.letterSpacingEm
            }
        val pxScale = ndcScaleForHeight(height)
        val padPx = ceil(source.strokeWidthPx + source.shadowBlurPx * 2f).toInt() + 4
        val padNorm = padPx * pxScale
        val maxLineWidthPx = width * 0.86f

        // ---- layout: split into wrapped lines of clusters ----
        val clusters = shaper.graphemeClusters(text)
        val lines = layoutLines(text, clusters, paint, maxLineWidthPx)
        val lineHeightPx = fontSizePx * source.lineHeightMultiplier
        val lineHeightNorm = lineHeightPx * pxScale

        val placed = ArrayList<PlacedGlyph>()
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        lines.forEachIndexed { lineIndex, lineClusters ->
            val lineWidthPx = lineClusters.sumOf { paint.measureText(it.text).toDouble() }.toFloat()
            val lineWidthNorm = lineWidthPx * pxScale
            var penX = alignedX(source.alignment, lineWidthNorm)
            // Vertically center the text block; lineTop is measured top-down in [0,1].
            val blockTop = centeredBlockTop(lines.size, lineHeightNorm)
            val lineTop = blockTop + lineIndex * lineHeightNorm
            for (cluster in lineClusters) {
                if (cluster.text == "\n") continue
                val cpIndex =
                    transformsIndexFor(text, cluster.start)
                val t = transforms.getOrElse(cpIndex) { CharTransform() }
                val advance = paint.measureText(cluster.text) * pxScale
                val trackingPx = (t.trackingOffset + p.tracking) * pxScale
                val sizeW = advance * t.scale
                val sizeH = fontSizePx * 1.4f * pxScale * t.scale
                val x0 = penX + t.offsetX
                val y0 = lineTop + t.offsetY
                placed.add(PlacedGlyph(cluster.text, cluster.start, x0, y0, sizeW, sizeH, t))
                minX = minOf(minX, x0)
                maxX = maxOf(maxX, x0 + sizeW)
                minY = minOf(minY, y0)
                maxY = maxOf(maxY, y0 + sizeH)
                penX += advance + trackingPx
            }
        }
        if (placed.isEmpty()) return

        // ---- pass 0: background pill (SDF rounded rect) ----
        val bg = source.backgroundColor
        if (bg != null && bg.a > 0f && pillProgram != 0) {
            drawBackgroundPill(source, bg, minX, minY, maxX, maxY, width, height, pxScale)
        }

        // ---- passes 1..3: shadow, stroke, fill (painter's order) ----
        val shadowPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = fontSizePx
                typeface = face
                letterSpacing = source.letterSpacingEm
                style = Paint.Style.FILL
                if (source.shadowBlurPx > 0f) {
                    maskFilter = BlurMaskFilter(source.shadowBlurPx, BlurMaskFilter.Blur.NORMAL)
                }
            }
        if (source.shadowColor.a > 0f &&
            (source.shadowBlurPx > 0f || source.shadowOffset.x != 0f || source.shadowOffset.y != 0f)
        ) {
            drawLayer(
                placed = placed,
                kind = "shadow",
                paint = shadowPaint,
                padPx = padPx,
                padNorm = padNorm,
                offsetX = source.shadowOffset.x * pxScale,
                offsetY = -source.shadowOffset.y * pxScale,
                keySuffix = ":${source.shadowBlurPx}",
                colorR = source.shadowColor.r,
                colorG = source.shadowColor.g,
                colorB = source.shadowColor.b,
                colorA = source.shadowColor.a,
                fontFamily = source.fontFamily,
                fontAssetId = source.fontAssetId,
                bold = source.bold,
                italic = source.italic,
                fontSizePx = fontSizePx,
                pxScale = pxScale,
            )
        }
        if (source.strokeWidthPx > 0f && source.strokeColor.a > 0f) {
            val strokePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = fontSizePx
                    typeface = face
                    letterSpacing = source.letterSpacingEm
                    style = Paint.Style.STROKE
                    strokeWidth = source.strokeWidthPx
                    strokeJoin = Paint.Join.ROUND
                }
            drawLayer(
                placed = placed,
                kind = "stroke",
                paint = strokePaint,
                padPx = padPx,
                padNorm = padNorm,
                offsetX = 0f,
                offsetY = 0f,
                keySuffix = ":${source.strokeWidthPx}",
                colorR = source.strokeColor.r,
                colorG = source.strokeColor.g,
                colorB = source.strokeColor.b,
                colorA = source.strokeColor.a,
                fontFamily = source.fontFamily,
                fontAssetId = source.fontAssetId,
                bold = source.bold,
                italic = source.italic,
                fontSizePx = fontSizePx,
                pxScale = pxScale,
            )
        }
        drawLayer(
            placed = placed,
            kind = "fill",
            paint = paint,
            padPx = padPx,
            padNorm = padNorm,
            offsetX = 0f,
            offsetY = 0f,
            keySuffix = "",
            colorR = p.colorR,
            colorG = p.colorG,
            colorB = p.colorB,
            colorA = p.colorA,
            fontFamily = source.fontFamily,
            fontAssetId = source.fontAssetId,
            bold = source.bold,
            italic = source.italic,
            fontSizePx = fontSizePx,
            pxScale = pxScale,
        )
    }

    private fun transformsIndexFor(
        text: String,
        clusterStart: Int,
    ): Int {
        var index = 0
        var i = 0
        while (i < clusterStart && i < text.length) {
            i +=
                if (Character.isHighSurrogate(text[i]) && i + 1 < text.length &&
                    Character.isLowSurrogate(text[i + 1])
                ) {
                    2
                } else {
                    1
                }
            index++
        }
        return index
    }

    private data class LayoutCluster(
        val text: String,
        val start: Int,
    )

    private fun layoutLines(
        text: String,
        clusters: List<GraphemeCluster>,
        paint: Paint,
        maxLineWidthPx: Float,
    ): List<List<LayoutCluster>> {
        val lines = ArrayList<MutableList<LayoutCluster>>()
        var current = ArrayList<LayoutCluster>()
        var lineWidthPx = 0f

        fun flush() {
            lines.add(current)
            current = ArrayList()
            lineWidthPx = 0f
        }
        for (cluster in clusters) {
            val clusterText = text.substring(cluster.start, cluster.end)
            if (clusterText == "\n") {
                current.add(LayoutCluster(clusterText, cluster.start))
                flush()
                continue
            }
            val w = paint.measureText(clusterText)
            // Word-aware wrap: break before a word that would overflow.
            val isSpace = clusterText == " "
            if (!isSpace && lineWidthPx > 0f && lineWidthPx + w > maxLineWidthPx && current.isNotEmpty()) {
                // Only break at a preceding space boundary when possible.
                val lastSpace = current.indexOfLast { it.text == " " }
                if (lastSpace >= 0) {
                    val tail = current.subList(lastSpace + 1, current.size)
                    val head = ArrayList(current.subList(0, lastSpace))
                    lines.add(head)
                    current = ArrayList(tail)
                    lineWidthPx = current.sumOf { paint.measureText(it.text).toDouble() }.toFloat()
                }
            }
            current.add(LayoutCluster(clusterText, cluster.start))
            lineWidthPx += w
        }
        if (current.isNotEmpty() || lines.isEmpty()) lines.add(current)
        return lines
    }

    private fun drawLayer(
        placed: List<PlacedGlyph>,
        kind: String,
        paint: Paint,
        padPx: Int,
        padNorm: Float,
        offsetX: Float,
        offsetY: Float,
        keySuffix: String,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        colorA: Float,
        fontFamily: String,
        fontAssetId: String?,
        bold: Boolean,
        italic: Boolean,
        fontSizePx: Float,
        pxScale: Float,
    ) {
        val buckets = LinkedHashMap<Int, ArrayList<Float>>()
        for (g in placed) {
            val key =
                "$kind:${g.clusterText}:$fontFamily:$fontAssetId:$bold:$italic:$fontSizePx$keySuffix"
            val glyph =
                atlas.get(key) ?: run {
                    val bmp = rasterizeCluster(g.clusterText, paint, padPx)
                    val bytes = extractAlpha(bmp)
                    val obtained = atlas.obtain(key, bmp.width, bmp.height, bytes)
                    bmp.recycle()
                    obtained
                } ?: continue
            val bucket = buckets.getOrPut(glyph.pageTextureId) { ArrayList() }
            val quadW = glyph.width * pxScale * g.transform.scale
            val quadH = glyph.height * pxScale * g.transform.scale
            val x0 = g.x0 - padNorm + offsetX
            val y0 = g.y0 - padNorm + offsetY
            addQuad(bucket, x0, y0, quadH, quadW, glyph, g.transform.opacity)
        }
        for ((pageTex, verts) in buckets) {
            drawBucket(verts, pageTex, colorR, colorG, colorB, colorA)
        }
    }

    private fun drawBucket(
        verts: ArrayList<Float>,
        pageTextureId: Int,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        colorA: Float,
    ) {
        if (verts.isEmpty()) return
        val floats = FloatArray(verts.size) { verts[it] }
        val buf: FloatBuffer =
            ByteBuffer.allocateDirect(floats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(floats).position(0)

        GLES20.glUseProgram(program)
        GLES30.glBindVertexArray(vao)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, floats.size * 4, buf, GLES20.GL_DYNAMIC_DRAW)
        val stride = VERTEX_STRIDE * 4
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, stride, 0)
        GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, stride, 2 * 4)
        GLES20.glEnableVertexAttribArray(2)
        GLES20.glVertexAttribPointer(2, 1, GLES20.GL_FLOAT, false, stride, 4 * 4)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, pageTextureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uAtlas"), 0)
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(program, "uColor"),
            colorR,
            colorG,
            colorB,
            colorA,
        )
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, floats.size / VERTEX_STRIDE)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisableVertexAttribArray(0)
        GLES20.glDisableVertexAttribArray(1)
        GLES20.glDisableVertexAttribArray(2)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun drawBackgroundPill(
        source: TextSource,
        bg: com.kinetix3d.model.Color4f,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        width: Int,
        height: Int,
        pxScale: Float,
    ) {
        if (!minX.isFinite() || !maxX.isFinite()) return
        val padNorm = source.backgroundPaddingPx * pxScale
        val x0 = minX - padNorm * 2f
        val y0 = minY - padNorm * 2f
        val x1 = maxX + padNorm * 2f
        val y1 = maxY + padNorm * 2f
        // x0/y0 units map to NDC via ndc = unit * 2 - 1 (x) / 1 - unit * 2 (y flip for top).
        val ndcMinX = x0 * 2f - 1f
        val ndcMaxX = x1 * 2f - 1f
        val ndcTop = 1f - y0 * 2f
        val ndcBottom = 1f - y1 * 2f
        GLES20.glUseProgram(pillProgram)
        GLES30.glBindVertexArray(quadVao)
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(pillProgram, "uRect"),
            ndcMinX,
            ndcBottom,
            ndcMaxX,
            ndcTop,
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(pillProgram, "uSize"),
            (x1 - x0).coerceAtLeast(0.001f),
            (y1 - y0).coerceAtLeast(0.001f),
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(pillProgram, "uRadius"),
            source.backgroundCornerRadiusPx * pxScale,
        )
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(pillProgram, "uColor"),
            bg.r,
            bg.g,
            bg.b,
            bg.a,
        )
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES30.glBindVertexArray(0)
    }

    private fun addQuad(
        verts: ArrayList<Float>,
        x0: Float,
        y0: Float,
        heightNorm: Float,
        widthNorm: Float,
        g: AtlasGlyph,
        opacity: Float,
    ) {
        val l = x0 * 2f - 1f
        val r = (x0 + widthNorm) * 2f - 1f
        val tp = 1f - y0 * 2f
        val b = 1f - (y0 + heightNorm) * 2f
        emit(verts, l, tp, g.u0, g.v0, opacity)
        emit(verts, r, tp, g.u1, g.v0, opacity)
        emit(verts, l, b, g.u0, g.v1, opacity)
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
        padPx: Int,
    ): Bitmap {
        val w = maxOf(1, paint.measureText(cluster).toInt() + padPx * 2 + 4)
        val h = maxOf(1, (paint.textSize * 1.4f).toInt() + padPx * 2 + 4)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        shaper.rasterize(canvas, cluster, paint, x = padPx + 2f, y = padPx + paint.textSize + 2f, isRtl = false)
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

    private fun typefaceStyleOf(source: TextSource): Int =
        when {
            source.bold && source.italic -> Typeface.BOLD_ITALIC
            source.bold -> Typeface.BOLD
            source.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

    private fun typefaceFor(source: TextSource): Typeface {
        val style = typefaceStyleOf(source)
        return when (source.fontFamily) {
            "serif" -> Typeface.create(Typeface.SERIF, style)
            "monospace" -> Typeface.create(Typeface.MONOSPACE, style)
            "sans-serif-condensed" -> Typeface.create("sans-serif-condensed", style)
            "sans-serif-black" -> Typeface.create("sans-serif-black", style)
            else -> Typeface.create(Typeface.SANS_SERIF, style)
        }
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
        if (copyProgram != 0) {
            GLES20.glDeleteProgram(copyProgram)
            copyProgram = 0
        }
        if (pillProgram != 0) {
            GLES20.glDeleteProgram(pillProgram)
            pillProgram = 0
        }
        if (vbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(vbo), 0)
            vbo = 0
        }
        if (quadVbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
        if (vao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            vao = 0
        }
        if (quadVao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(quadVao), 0)
            quadVao = 0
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

        /**
         * Pixel -> NDC scale for a [height]-px viewport. Glyph bitmaps are
         * rasterized at their target pixel size, so this must not include the
         * font size (the pre-A7.1 code double-applied it and drew off-screen).
         */
        internal fun ndcScaleForHeight(height: Int): Float = 2f / height.coerceAtLeast(1).toFloat()

        /** Horizontal origin in [0,1] for [alignment] and a [lineWidthNorm] line. */
        internal fun alignedX(
            alignment: TextAlignment,
            lineWidthNorm: Float,
        ): Float =
            when (alignment) {
                TextAlignment.LEFT -> 0f
                TextAlignment.CENTER -> (1f - lineWidthNorm) / 2f
                TextAlignment.RIGHT -> 1f - lineWidthNorm
            }

        /** Top of a vertically centered text block in top-down [0,1] space. */
        internal fun centeredBlockTop(
            lineCount: Int,
            lineHeightNorm: Float,
        ): Float = (1f - lineCount * lineHeightNorm) / 2f

        /**
         * Resolve render params. The three TextSource-backed keys fall back to
         * the static source values unless an explicit transient override or
         * node ParamChannel exists, in which case DagParamResolver evaluates
         * curves/overrides normally (spec §3.2).
         */
        internal fun resolveTextParams(
            graph: NodeGraph,
            nodeId: String,
            source: TextSource,
            ptsUs: Long,
            overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
        ): TextParams {
            fun rTextSource(
                key: String,
                sourceDefault: Float,
            ): Float {
                val hasOverride = overrides[OverrideKey(targetId = nodeId, propertyPath = key)] != null
                val hasChannel = graph.nodes[nodeId]?.params?.containsKey(key) == true
                return if (hasOverride || hasChannel) {
                    DagParamResolver.resolve(graph, nodeId, key, sourceDefault, ptsUs, overrides)
                } else {
                    sourceDefault
                }
            }

            fun r(
                key: String,
                def: Float,
            ) = DagParamResolver.resolve(graph, nodeId, key, def, ptsUs, overrides)

            return TextParams(
                fontSizeSp = rTextSource("fontSizeSp", source.fontSizeSp),
                selectorStart = rTextSource("selectorStart", source.rangeStart),
                selectorEnd = rTextSource("selectorEnd", source.rangeEnd),
                selectorOffset = r("selectorOffset", 0f),
                staggerMode = r("staggerMode", 0f).toInt().coerceIn(0, 2),
                charOpacity = r("charOpacity", 1f),
                charOffsetY = r("charOffsetY", 0f),
                charScale = r("charScale", 1f),
                tracking = rTextSource("tracking", source.letterSpacingEm),
                rangeMode = source.rangeMode,
                colorR = rTextSource("color.r", source.fillColor.r),
                colorG = rTextSource("color.g", source.fillColor.g),
                colorB = rTextSource("color.b", source.fillColor.b),
                colorA = rTextSource("color.a", source.fillColor.a),
            )
        }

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
  fragColor = vec4(uColor.rgb * a, a);
}
"""

        private const val COPY_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main(){
  gl_Position = vec4(aPos, 0.0, 1.0);
  vUv = aUv;
}
"""

        private const val COPY_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uInput;
out vec4 fragColor;
void main(){
  fragColor = texture(uInput, vUv);
}
"""

        private const val PILL_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform vec4 uRect; // min.xy, max.xy in NDC
out vec2 vUv;
void main(){
  vec2 uv = aPos * 0.5 + 0.5;
  gl_Position = vec4(mix(uRect.xy, uRect.zw, uv), 0.0, 1.0);
  vUv = uv;
}
"""

        private const val PILL_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform vec4 uColor;
uniform vec2 uSize;
uniform float uRadius;
out vec4 fragColor;
float roundedBoxSdf(vec2 p, vec2 halfSize, float radius){
  vec2 q = abs(p) - halfSize + radius;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}
void main(){
  vec2 p = (vUv - 0.5) * uSize;
  float r = clamp(uRadius, 0.0, min(uSize.x, uSize.y) * 0.5);
  float d = roundedBoxSdf(p, uSize * 0.5, r);
  float a = clamp(0.5 - d * 2.0, 0.0, 1.0) * uColor.a;
  fragColor = vec4(uColor.rgb * a, a);
}
"""
    }
}
