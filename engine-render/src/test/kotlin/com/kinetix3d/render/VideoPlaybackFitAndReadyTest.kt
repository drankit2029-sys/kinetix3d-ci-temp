package com.kinetix3d.render

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Playback-aspect + frame-ready hotfix verification (TASK-004C §2.5).
 */
class VideoPlaybackFitAndReadyTest {
    private fun approx(
        a: Float,
        b: Float,
        eps: Float = 0.01f,
    ) = abs(a - b) <= eps

    // ------------------------------------------------------------------
    // computeLetterboxViewport
    // ------------------------------------------------------------------

    @Test
    fun `16 to 9 in 1080x2340 portrait is centered vertical letterbox`() {
        // 16:9 source letterboxed inside 1080x2340 portrait
        val r =
            computeLetterboxViewport(viewportWidth = 16, viewportHeight = 9, windowWidth = 1080, windowHeight = 2340)
        val expectedFit = minOf(1080f / 16f, 2340f / 9f) // width-limited
        assertTrue(approx(r.fit, expectedFit), "fit=${r.fit} expected=$expectedFit")
        assertEquals(0, r.padX, "portrait letterbox padX")
        assertTrue(r.padY > 0, "portrait letterbox padY=${r.padY}")
        assertEquals(1080, r.width, "drawn width fills window width")
        // centered vertically
        assertEquals(r.padY, (2340 - r.height) / 2, "vertical centering")
        assertTrue(approx(r.padY.toFloat(), (2340f - 1080f * 9f / 16f) / 2f, 1f), "padY=${r.padY}")
    }

    @Test
    fun `16 to 9 in 2340x1080 landscape is centered horizontal pillarbox`() {
        val r =
            computeLetterboxViewport(viewportWidth = 16, viewportHeight = 9, windowWidth = 2340, windowHeight = 1080)
        val expectedFit = minOf(2340f / 16f, 1080f / 9f) // height-limited
        assertTrue(approx(r.fit, expectedFit), "fit=${r.fit} expected=$expectedFit")
        assertEquals(0, r.padY, "landscape pillarbox padY")
        assertTrue(r.padX > 0, "landscape pillarbox padX=${r.padX}")
        assertEquals(1080, r.height, "drawn height fills window height")
        assertEquals(r.padX, (2340 - r.width) / 2, "horizontal centering")
    }

    @Test
    fun `exact aspect match has no padding`() {
        val r =
            computeLetterboxViewport(viewportWidth = 16, viewportHeight = 9, windowWidth = 1920, windowHeight = 1080)
        assertEquals(0, r.padX)
        assertEquals(0, r.padY)
        assertTrue(approx(r.fit, 120f))
        assertEquals(1920, r.width)
        assertEquals(1080, r.height)
    }

    // ------------------------------------------------------------------
    // isVideoPath
    // ------------------------------------------------------------------

    @Test
    fun `video extensions are recognized case insensitively`() {
        listOf(
            "clip.mp4",
            "CLIP.MP4",
            "a.mov",
            "b.MOV",
            "c.m4v",
            "D.M4V",
            "e.mkv",
            "F.Mkv",
            "g.webm",
            "H.WEBM",
            "i.3gp",
            "J.3GP",
            "/sdcard/Movies/Kinetix3D/out.mp4",
            "file:///x/y.WebM",
        ).forEach { assertTrue(isVideoPath(it), it) }
    }

    @Test
    fun `non video extensions are rejected`() {
        listOf("a.png", "b.jpg", "c.jpeg", "d.PNG", "e.JPG", "f.gif", "g.webp", "h.txt", "noext", "i.mp4.tmp", "j.mp3")
            .forEach { assertFalse(isVideoPath(it), it) }
    }

    // ------------------------------------------------------------------
    // SourceTexture.isFrameReady default
    // ------------------------------------------------------------------

    @Test
    fun `non external source texture is always frame ready`() {
        val procedural =
            object : SourceTexture {
                override val textureId: Int = 1

                override fun initialize(): Boolean = true

                override fun release() {}
            }
        assertTrue(procedural.isFrameReady)
        assertFalse(procedural.isExternal)
    }
}
