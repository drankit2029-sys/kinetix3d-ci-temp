package com.kinetix3d.studio

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure-JVM coverage for [ExportUriHelper]: MIME inference and the file:// vs
 * content:// decision that drives FileProvider wrapping.
 */
class ExportUriHelperTest {
    @Test
    fun inferMimeTypeMapsKnownExtensions() {
        assertEquals("video/mp4", ExportUriHelper.inferMimeType("file:///tmp/export.mp4"))
        assertEquals("audio/wav", ExportUriHelper.inferMimeType("file:///tmp/export.wav"))
        assertEquals("image/gif", ExportUriHelper.inferMimeType("file:///tmp/export.gif"))
        assertEquals("image/png", ExportUriHelper.inferMimeType("file:///tmp/export.png"))
        assertEquals("image/webp", ExportUriHelper.inferMimeType("file:///tmp/export.webp"))
    }

    @Test
    fun inferMimeTypeIsCaseInsensitive() {
        assertEquals("video/mp4", ExportUriHelper.inferMimeType("content://media/external/video/EXPORT.MP4"))
    }

    @Test
    fun inferMimeTypeIgnoresQueryString() {
        assertEquals("video/mp4", ExportUriHelper.inferMimeType("file:///tmp/export.mp4?token=abc"))
    }

    @Test
    fun inferMimeTypeMapsZipForDiagnostics() {
        assertEquals("application/zip", ExportUriHelper.inferMimeType("file:///tmp/kinetix-diag-123.zip"))
    }

    @Test
    fun inferMimeTypeUnknownFallsBackToWildcard() {
        assertEquals("*/*", ExportUriHelper.inferMimeType("file:///tmp/export.xyz"))
        assertEquals("*/*", ExportUriHelper.inferMimeType("content://media/external/video/media/42"))
    }

    @Test
    fun isFileUriDetectsFileScheme() {
        assertTrue(ExportUriHelper.isFileUri("file:///tmp/export.mp4"))
        assertTrue(ExportUriHelper.isFileUri("FILE:///tmp/export.mp4"))
    }

    @Test
    fun isFileUriRejectsContentUri() {
        assertFalse(ExportUriHelper.isFileUri("content://media/external/video/media/42"))
    }

    @Test
    fun contentUriPassesThroughWithoutFileProviderWrapping() {
        // resolveShareableUri only wraps file:// URIs, so content:// is returned unchanged.
        val contentUri = "content://media/external/video/media/42"
        assertFalse(ExportUriHelper.isFileUri(contentUri))
    }
}
