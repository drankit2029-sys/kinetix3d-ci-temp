/*
 * Kinetix3D Studio — engine-render (Phase 5B Text2D)
 * Skyline/shelf bin-packed GL_R8 1024x1024 (1 MB/page) LRU glyph atlas.
 *
 * GlyphAtlasPolicy is pure Kotlin (JVM-testable). GlyphAtlasCache holds GL_R8
 * textures; release() deletes all textures on EGL teardown; trim() evicts pages
 * on LOW_MEMORY.
 */

package com.kinetix3d.render.text

import android.opengl.GLES20
import android.opengl.GLES30
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier

/** Pure-Kotlin VRAM policy for the glyph atlas. */
object GlyphAtlasPolicy {
    /** Atlas page edge in texels. */
    const val PAGE_SIZE: Int = 1024

    /** Bytes per GL_R8 page (1 byte/texel). */
    const val PAGE_BYTES: Int = PAGE_SIZE * PAGE_SIZE

    /** Tight pages (4 MB). */
    const val MAX_PAGES_TIGHT: Int = 4

    /** Relaxed pages (16 MB). */
    const val MAX_PAGES_RELAXED: Int = 16

    /** <= 4 pages (4 MB) on TIER_3 or low large-memory-class; else <= 16 pages (16 MB). */
    fun maxPages(profile: DeviceCapabilityProfile): Int =
        if (profile.tier == HardwareTier.TIER_3 || profile.largeMemoryClassMb in 1..191) {
            MAX_PAGES_TIGHT
        } else {
            MAX_PAGES_RELAXED
        }

    /** Max atlas VRAM in bytes. */
    fun maxBytes(profile: DeviceCapabilityProfile): Int = maxPages(profile) * PAGE_BYTES
}

/** One placed glyph in the atlas. */
data class AtlasGlyph(
    val page: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val pageTextureId: Int,
    val u0: Float,
    val v0: Float,
    val u1: Float,
    val v1: Float,
)

/** Skyline/shelf bin-packed LRU glyph atlas (GL_R8 pages). */
class GlyphAtlasCache(
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
) {
    /** Shelf bin-packer for one page. */
    private class ShelfPage {
        var textureId: Int = 0
        var nextX: Int = 0
        var nextY: Int = 0
        var shelfHeight: Int = 0

        /** Try to place [w]x[h]; returns top-left or null if it doesn't fit. */
        fun place(
            w: Int,
            h: Int,
        ): Pair<Int, Int>? {
            if (w > GlyphAtlasPolicy.PAGE_SIZE || h > GlyphAtlasPolicy.PAGE_SIZE) return null
            // current shelf
            if (nextX + w <= GlyphAtlasPolicy.PAGE_SIZE &&
                nextY + maxOf(shelfHeight, h) <= GlyphAtlasPolicy.PAGE_SIZE
            ) {
                val px = nextX
                val py = nextY
                nextX += w
                shelfHeight = maxOf(shelfHeight, h)
                return px to py
            }
            // new shelf
            val newY = nextY + shelfHeight
            if (newY + h <= GlyphAtlasPolicy.PAGE_SIZE) {
                nextX = w
                nextY = newY
                shelfHeight = h
                return 0 to newY
            }
            return null
        }

        fun reset() {
            nextX = 0
            nextY = 0
            shelfHeight = 0
        }
    }

    private val pages = ArrayList<ShelfPage>()
    private val keyToGlyph = HashMap<String, AtlasGlyph>()

    /** LRU access order: most-recent at end. */
    private val lruOrder = ArrayList<String>()
    private var released = false

    val maxPages: Int get() = GlyphAtlasPolicy.maxPages(profile)

    val pageCount: Int get() = pages.size

    /** Get or insert a glyph bitmap (single-channel GL_R8, [w]x[h], [pixels] len = w*h). */
    fun obtain(
        key: String,
        w: Int,
        h: Int,
        pixels: ByteArray,
    ): AtlasGlyph? {
        if (released || w <= 0 || h <= 0) return null
        keyToGlyph[key]?.let {
            touch(key)
            return it
        }

        // try existing pages
        for ((pi, page) in pages.withIndex()) {
            val pos = page.place(w, h) ?: continue
            uploadToPage(page.textureId, pos.first, pos.second, w, h, pixels)
            val glyph = makeGlyph(pi, page.textureId, pos.first, pos.second, w, h)
            insert(key, glyph)
            return glyph
        }
        // new page
        if (pages.size >= maxPages) evictOnePage()
        val page = ShelfPage()
        page.textureId = createPageTexture()
        pages += page
        val pos = page.place(w, h) ?: return null
        uploadToPage(page.textureId, pos.first, pos.second, w, h, pixels)
        val glyph = makeGlyph(pages.size - 1, page.textureId, pos.first, pos.second, w, h)
        insert(key, glyph)
        return glyph
    }

    fun get(key: String): AtlasGlyph? {
        val g = keyToGlyph[key] ?: return null
        touch(key)
        return g
    }

    /** Cache-hit probe without LRU promotion (zero-churn steady-state checks). */
    fun contains(key: String): Boolean = key in keyToGlyph

    /** Distinct live page texture ids — multi-page batching metadata. */
    fun pageTextureIds(): Set<Int> = pages.mapNotNull { it.textureId.takeIf { id -> id != 0 } }.toSet()

    /** Evict all pages on LOW_MEMORY. */
    fun trim() {
        keyToGlyph.clear()
        lruOrder.clear()
        for (page in pages) {
            if (page.textureId != 0) GLES20.glDeleteTextures(1, intArrayOf(page.textureId), 0)
        }
        pages.clear()
    }

    /** Delete all GL_R8 textures on EGL teardown. */
    fun release() {
        if (released) return
        trim()
        released = true
    }

    private fun insert(
        key: String,
        glyph: AtlasGlyph,
    ) {
        keyToGlyph[key] = glyph
        touch(key)
    }

    private fun touch(key: String) {
        lruOrder.remove(key)
        lruOrder += key
    }

    private fun evictOnePage() {
        // drop the page holding the least-recently-used glyph key
        val victimKey = lruOrder.firstOrNull()
        val victimPage = victimKey?.let { keyToGlyph[it]?.page }
        if (victimPage != null && victimPage in pages.indices) {
            val page = pages.removeAt(victimPage)
            if (page.textureId != 0) GLES20.glDeleteTextures(1, intArrayOf(page.textureId), 0)
            // remove keys referencing victim page; reindex pages after victimPage
            val keys = keyToGlyph.keys.toList()
            for (k in keys) {
                val g = keyToGlyph[k] ?: continue
                when {
                    g.page == victimPage -> {
                        keyToGlyph.remove(k)
                        lruOrder.remove(k)
                    }

                    g.page > victimPage -> {
                        keyToGlyph[k] = g.copy(page = g.page - 1)
                    }
                }
            }
            // page texture ids for shifted pages are preserved in ShelfPage objects
        }
    }

    private fun makeGlyph(
        page: Int,
        textureId: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
    ): AtlasGlyph {
        val size = GlyphAtlasPolicy.PAGE_SIZE.toFloat()
        return AtlasGlyph(
            page = page,
            x = x,
            y = y,
            width = w,
            height = h,
            pageTextureId = textureId,
            u0 = x / size,
            v0 = y / size,
            u1 = (x + w) / size,
            v1 = (y + h) / size,
        )
    }

    private fun createPageTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val tex = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES30.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            GlyphAtlasPolicy.PAGE_SIZE,
            GlyphAtlasPolicy.PAGE_SIZE,
            0,
            GLES30.GL_RED,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return tex
    }

    private fun uploadToPage(
        textureId: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        pixels: ByteArray,
    ) {
        val buf =
            java.nio.ByteBuffer
                .allocateDirect(w * h)
                .order(java.nio.ByteOrder.nativeOrder())
        buf.put(pixels, 0, minOf(pixels.size, w * h))
        buf.position(0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES30.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            x,
            y,
            w,
            h,
            GLES30.GL_RED,
            GLES20.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }
}
