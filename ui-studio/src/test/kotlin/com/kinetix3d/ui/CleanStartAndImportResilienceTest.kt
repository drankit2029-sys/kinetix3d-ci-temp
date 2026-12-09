/*
 * Kinetix3D Studio — :ui-studio
 * TASK-008E P0-1/P0-2 pure-JVM tests: clean blank start (zero fake clips),
 * empty-V1 rebind exact spans + mediaPool upsert, and the display-name-first
 * SAF import extension resolver.
 */

package com.kinetix3d.ui

import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.TrackType
import com.kinetix3d.ui.state.MediaImportCoordinator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CleanStartAndImportResilienceTest {
    private fun videoAsset(durationUs: Long = 8_000_000L) =
        MediaAssetDescriptor(
            assetId = "asset-real-video",
            uri = "/tmp/real.mp4",
            mimeType = "video/mp4",
            sizeBytes = 2048,
            kind = AssetKind.VIDEO,
            fastFingerprint = "fp-real",
            durationUs = durationUs,
            width = 1920,
            height = 1080,
            name = "real.mp4",
        )

    @Test
    fun `empty project starts with zero fake clips and real V1 A1 tracks`() {
        val state = emptyProjectState()
        val comp = state.activeComposition()
        assertEquals("untitled", state.projectId)
        assertEquals("Untitled Edit", comp.name)
        assertEquals(1920, state.settings.width)
        assertEquals(1080, state.settings.height)
        assertEquals(30.0, state.settings.fps, 0.0001)
        assertTrue(comp.clips.isEmpty())
        assertTrue(state.mediaPool.isEmpty())
        assertEquals(
            listOf("V1" to TrackType.VIDEO, "A1" to TrackType.AUDIO),
            comp.tracks.map { it.trackId to it.type },
        )
    }

    @Test
    fun `empty project honours explicit id and comp name`() {
        val state = emptyProjectState(projectId = "project-42", compName = "My Edit")
        assertEquals("project-42", state.projectId)
        assertEquals("My Edit", state.activeComposition().name)
    }

    @Test
    fun `rebinding into an empty V1 creates exact spans at playhead zero and upserts mediaPool`() {
        val asset = videoAsset(durationUs = 8_000_000L)
        val (updated, playhead) = rebindV1ClipForAsset(emptyProjectState(), asset, playheadUs = 5_000_000L)
        assertEquals(0L, playhead)
        assertEquals(asset, updated.mediaPool[asset.assetId])
        val clip =
            updated
                .activeComposition()
                .clips.values
                .single()
        assertEquals(0L, clip.timelineInUs)
        assertEquals(8_000_000L, clip.timelineOutUs)
        assertEquals(0L, clip.sourceInUs)
        assertEquals(8_000_000L, clip.sourceOutUs)
        assertEquals(asset.assetId, clip.assetId)
        assertEquals("V1", clip.trackId)
    }

    @Test
    fun `rebinding an image into empty V1 keeps a non-zero minimum duration`() {
        val image =
            MediaAssetDescriptor(
                assetId = "asset-image",
                uri = "/tmp/real.png",
                mimeType = "image/png",
                sizeBytes = 512,
                kind = AssetKind.IMAGE,
                fastFingerprint = "fp-image",
                durationUs = 0L,
                width = 1920,
                height = 1080,
                name = "real.png",
            )
        val (updated, playhead) = rebindV1ClipForAsset(emptyProjectState(), image, playheadUs = 0L)
        assertEquals(0L, playhead)
        val clip =
            updated
                .activeComposition()
                .clips.values
                .single()
        assertTrue(clip.durationUs > 0L)
        assertEquals(clip.timelineInUs + clip.durationUs, clip.timelineOutUs)
        assertEquals(image.assetId, updated.mediaPool[image.assetId]?.assetId)
    }

    @Test
    fun `display name extension wins over mime and unknown names fall back to mime table`() {
        val coordinator = MediaImportCoordinator(null)
        assertEquals("mov", coordinator.resolveImportExtension("IMG_0001.MOV", "video/mp4"))
        assertEquals("heic", coordinator.resolveImportExtension("photo.HEIC", null))
        assertEquals("mp4", coordinator.resolveImportExtension("clip.unknownext", "video/mp4"))
        assertEquals("mkv", coordinator.resolveImportExtension(null, "video/x-matroska"))
        assertEquals("webm", coordinator.resolveImportExtension("clip", "video/webm"))
        assertEquals("3gp", coordinator.resolveImportExtension(null, "video/3gpp"))
        assertEquals("mov", coordinator.resolveImportExtension(null, "video/quicktime"))
        assertEquals("png", coordinator.resolveImportExtension(null, "image/png"))
        assertEquals("jpg", coordinator.resolveImportExtension(null, "image/jpeg"))
        assertEquals("webp", coordinator.resolveImportExtension(null, "image/webp"))
        assertEquals("heic", coordinator.resolveImportExtension(null, "image/heif"))
        assertEquals("mp4", coordinator.resolveImportExtension(null, null))
        assertNull(coordinator.importedSourceVideoMimeState.value)
    }
}
