package com.kinetix3d.ui.state

import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.AudioClipPayload
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.TrackType
import com.kinetix3d.ui.demoProjectState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimelineEditCoordinatorMultiTrackTest {
    @Test
    fun `addTrack appends numbered track as one undoable edit`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val persisted = mutableListOf<String>()
        coordinator.onPersist = { _, status -> persisted += status }
        coordinator.addTrack(TrackType.AUDIO)
        assertEquals(
            listOf("V2", "V1", "A1", "A2"),
            coordinator.demoState
                .activeComposition()
                .tracks
                .map { it.trackId },
        )
        assertEquals(listOf("track added"), persisted)
        coordinator.undo()
        assertEquals(
            listOf("V2", "V1", "A1"),
            coordinator.demoState
                .activeComposition()
                .tracks
                .map { it.trackId },
        )
    }

    @Test
    fun `audio asset routes to audio track with audio payload`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val asset =
            MediaAssetDescriptor(
                assetId = "audio-1",
                uri = "/tmp/music.mp3",
                mimeType = "audio/mpeg",
                sizeBytes = 1024,
                kind = AssetKind.AUDIO,
                durationUs = 4_000_000L,
            )
        coordinator.addAssetToTimeline(asset, playheadUs = 30_000_000L)
        val clip =
            coordinator.demoState
                .activeComposition()
                .clips.values
                .first { it.assetId == "audio-1" }
        assertEquals(AudioClipPayload, clip.payload)
        assertEquals("A1", clip.trackId)
        assertEquals(30_000_000L, clip.timelineInUs)
    }

    @Test
    fun `second video asset at same playhead spills to a new track in one undo step`() {
        val coordinator = TimelineEditCoordinator(demoProjectState())

        fun videoAsset(id: String) =
            MediaAssetDescriptor(
                assetId = id,
                uri = "/tmp/$id.mp4",
                mimeType = "video/mp4",
                sizeBytes = 1024,
                kind = AssetKind.VIDEO,
                durationUs = 2_000_000L,
            )
        // Playhead 30s is past every demo clip, so both land on V1/V2 free tracks:
        // first prefers V1 (free at 30s), second overlaps it there and spills.
        coordinator.addAssetToTimeline(videoAsset("v-a"), playheadUs = 30_000_000L)
        coordinator.addAssetToTimeline(videoAsset("v-b"), playheadUs = 30_000_000L)
        val composition = coordinator.demoState.activeComposition()
        val videoClips = composition.clips.values.filter { it.trackId.startsWith("V") && it.assetId != null }
        assertEquals(setOf("V1", "V2"), videoClips.map { it.trackId }.toSet())
        // No same-track overlap among the inserted clips.
        videoClips.groupBy { it.trackId }.values.forEach { clips ->
            val sorted = clips.sortedBy { it.timelineInUs }
            for (i in 1 until sorted.size) {
                assertTrue(sorted[i].timelineInUs >= sorted[i - 1].timelineOutUs)
            }
        }
        assertTrue(coordinator.canUndo)
    }
}
