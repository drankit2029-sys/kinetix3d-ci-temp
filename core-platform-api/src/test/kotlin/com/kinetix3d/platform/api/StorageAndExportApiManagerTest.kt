package com.kinetix3d.platform.api

import kotlin.test.Test
import kotlin.test.assertEquals

class StorageAndExportApiManagerTest {
    @Test
    fun `zip mime routes to ARCHIVE`() {
        assertEquals("ARCHIVE", AndroidStorageAndExportApiManager.kindNameForMimeType("application/zip"))
        assertEquals(
            "ARCHIVE",
            AndroidStorageAndExportApiManager.kindNameForMimeType("application/x-zip-compressed"),
        )
    }

    @Test
    fun `media mimes route to their kinds`() {
        assertEquals("VIDEO", AndroidStorageAndExportApiManager.kindNameForMimeType("video/mp4"))
        assertEquals("IMAGE", AndroidStorageAndExportApiManager.kindNameForMimeType("image/png"))
        assertEquals("AUDIO", AndroidStorageAndExportApiManager.kindNameForMimeType("audio/wav"))
        assertEquals("UNKNOWN", AndroidStorageAndExportApiManager.kindNameForMimeType("text/plain"))
    }
}
