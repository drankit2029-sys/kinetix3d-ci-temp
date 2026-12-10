package com.kinetix3d.model

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProjectEditorRippleDeleteTest {
    private fun clip(
        id: String,
        trackId: String,
        inUs: Long,
        outUs: Long,
    ): ClipNode =
        ClipNode(
            clipId = id,
            trackId = trackId,
            timelineInUs = inUs,
            timelineOutUs = outUs,
            sourceInUs = inUs,
            sourceOutUs = outUs,
            payload = VideoClipPayload,
        )

    private fun state(): ProjectState {
        val clips =
            persistentMapOf(
                "v1a" to clip("v1a", "V1", 0L, 2_000_000L),
                "v1b" to clip("v1b", "V1", 2_000_000L, 5_000_000L),
                "v1c" to clip("v1c", "V1", 5_000_000L, 8_000_000L),
                "v2a" to clip("v2a", "V2", 0L, 4_000_000L),
                "v2b" to clip("v2b", "V2", 5_000_000L, 9_000_000L),
                "a1a" to clip("a1a", "A1", 0L, 4_000_000L),
                "a1b" to clip("a1b", "A1", 6_000_000L, 10_000_000L),
            )
        val composition =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = CompSettings(width = 1920, height = 1080, fps = 30.0),
                tracks =
                    persistentListOf(
                        TrackNode("V1", TrackType.VIDEO),
                        TrackNode("V2", TrackType.VIDEO),
                        TrackNode("A1", TrackType.AUDIO),
                    ),
                clips = clips,
            )
        return ProjectState(
            projectId = "demo",
            settings = composition.settings,
            compositions = persistentMapOf("main" to composition),
            activeCompId = "main",
        )
    }

    @Test
    fun rippleDeleteShiftsDownstreamSameTrackOnly() {
        val updated = ProjectEditor.rippleDelete(state(), "v1b")
        val clips = updated.activeComposition().clips
        assertTrue("v1b" !in clips)
        // v1c (5s..8s, downstream of v1b out=5s) shifts left by v1b duration 3s.
        assertEquals(2_000_000L, clips.getValue("v1c").timelineInUs)
        assertEquals(5_000_000L, clips.getValue("v1c").timelineOutUs)
        assertEquals(3_000_000L, clips.getValue("v1c").durationUs)
        // Upstream V1 untouched.
        assertEquals(0L, clips.getValue("v1a").timelineInUs)
        assertEquals(2_000_000L, clips.getValue("v1a").timelineOutUs)
        // Other tracks untouched (syncAllTracks=false).
        assertEquals(5_000_000L, clips.getValue("v2b").timelineInUs)
        assertEquals(9_000_000L, clips.getValue("v2b").timelineOutUs)
        assertEquals(6_000_000L, clips.getValue("a1b").timelineInUs)
        assertEquals(10_000_000L, clips.getValue("a1b").timelineOutUs)
    }

    @Test
    fun rippleDeleteSyncAllTracksShiftsEveryDownstreamTrack() {
        val updated = ProjectEditor.rippleDelete(state(), "v1b", syncAllTracks = true)
        val clips = updated.activeComposition().clips
        assertTrue("v1b" !in clips)
        // v1b was 2s..5s (3s). Downstream on every track shifts left by 3s.
        assertEquals(2_000_000L, clips.getValue("v1c").timelineInUs)
        // v2b 5s..9s shifts left 3s to 2s..6s but clamps flush against v2a (0..4s): 4s..8s.
        assertEquals(4_000_000L, clips.getValue("v2b").timelineInUs)
        assertEquals(8_000_000L, clips.getValue("v2b").timelineOutUs)
        assertEquals(4_000_000L, clips.getValue("v2b").durationUs)
        // a1b 6s..10s shifts left 3s to 3s..7s but clamps flush against a1a (0..4s): 4s..8s.
        assertEquals(4_000_000L, clips.getValue("a1b").timelineInUs)
        assertEquals(8_000_000L, clips.getValue("a1b").timelineOutUs)
        assertEquals(4_000_000L, clips.getValue("a1b").durationUs)
        // Upstream / non-downstream clips untouched.
        assertEquals(0L, clips.getValue("v2a").timelineInUs)
        assertEquals(4_000_000L, clips.getValue("v2a").timelineOutUs)
        assertEquals(0L, clips.getValue("a1a").timelineInUs)
    }

    @Test
    fun rippleDeleteMissingClipReturnsIdenticalState() {
        val before = state()
        assertSame(before, ProjectEditor.rippleDelete(before, "missing"))
        assertSame(before, ProjectEditor.rippleDelete(before, "missing", syncAllTracks = true))
    }
}
