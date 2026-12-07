package com.kinetix3d.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaSourcePathValidatorTest {
    @Test
    fun `null and blank strings are Blank`() {
        assertEquals(MediaSourceValidation.Blank, MediaSourcePathValidator.validateLocalPath(null))
        assertEquals(MediaSourceValidation.Blank, MediaSourcePathValidator.validateLocalPath(""))
        assertEquals(MediaSourceValidation.Blank, MediaSourcePathValidator.validateLocalPath("   "))
        assertNull(MediaSourcePathValidator.userMessageFor(MediaSourceValidation.Blank, "clip.mp4"))
    }

    @Test
    fun `content uri is classified and asks for re-import`() {
        val uri = "content://media/external/video/media/42"
        val validation = MediaSourcePathValidator.validateLocalPath(uri)
        assertEquals(MediaSourceValidation.ContentUri(uri), validation)
        assertEquals(
            "Please re-import media link before playback",
            MediaSourcePathValidator.userMessageFor(validation, "clip.mp4"),
        )
        assertEquals(
            MediaSourceValidation.ContentUri("CONTENT://media/external/video/media/42"),
            MediaSourcePathValidator.validateLocalPath("CONTENT://media/external/video/media/42"),
        )
    }

    @Test
    fun `nonexistent path is Missing with not-found message`() {
        val missing =
            File(
                System.getProperty("java.io.tmpdir"),
                "kinetix-fix001-missing-${System.nanoTime()}.mp4",
            ).absolutePath
        val validation = MediaSourcePathValidator.validateLocalPath(missing)
        assertEquals(MediaSourceValidation.Missing(missing), validation)
        assertEquals(
            "Media file not found: fixture_rk60_cfr.mp4",
            MediaSourcePathValidator.userMessageFor(validation, "fixture_rk60_cfr.mp4"),
        )
    }

    @Test
    fun `zero byte file is EmptyFile with empty message`() {
        val file = File.createTempFile("kinetix-fix001-empty-", ".mp4")
        try {
            assertEquals(0L, file.length())
            val validation = MediaSourcePathValidator.validateLocalPath(file.absolutePath)
            assertEquals(MediaSourceValidation.EmptyFile(file.absolutePath), validation)
            val message = MediaSourcePathValidator.userMessageFor(validation, file.name)
            assertTrue(message != null && message.contains("empty (0 B)"), "message=$message")
        } finally {
            file.delete()
        }
    }

    @Test
    fun `valid readable file and file uri variant normalize with exact size`() {
        val file = File.createTempFile("kinetix-fix001-valid-", ".mp4")
        try {
            file.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            val validation = MediaSourcePathValidator.validateLocalPath(file.absolutePath)
            assertEquals(MediaSourceValidation.Valid(file.absolutePath, 5L), validation)
            assertNull(MediaSourcePathValidator.userMessageFor(validation, file.name))

            val fileUriValidation = MediaSourcePathValidator.validateLocalPath("file://" + file.absolutePath)
            assertEquals(MediaSourceValidation.Valid(file.absolutePath, 5L), fileUriValidation)
            assertNull(
                MediaSourcePathValidator.userMessageFor(fileUriValidation, file.name),
            )
        } finally {
            file.delete()
        }
    }
}
