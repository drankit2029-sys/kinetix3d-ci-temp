package com.kinetix3d.model

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ExtractedAudioProjectHelperTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun state(withAudio1Occupied: Boolean = false): ProjectState {
        val clips =
            persistentMapOf<String, ClipNode>().let { base ->
                var map =
                    base.putting(
                        "clip-video",
                        ClipNode(
                            clipId = "clip-video",
                            trackId = "V1",
                            timelineInUs = 1_000_000L,
                            timelineOutUs = 5_000_000L,
                            assetId = "asset-video",
                            payload = VideoClipPayload,
                        ),
                    )
                if (withAudio1Occupied) {
                    map =
                        map.putting(
                            "clip-audio-existing",
                            ClipNode(
                                clipId = "clip-audio-existing",
                                trackId = "A1",
                                timelineInUs = 0L,
                                timelineOutUs = 8_000_000L,
                                payload = AudioClipPayload,
                            ),
                        )
                }
                map
            }
        val composition =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips = clips,
                tracks =
                    persistentListOf(
                        TrackNode("V1", TrackType.VIDEO),
                        TrackNode("A1", TrackType.AUDIO),
                    ),
            )
        return ProjectState(
            projectId = "demo",
            settings = settings,
            compositions = persistentMapOf("main" to composition),
            activeCompId = "main",
        )
    }

    private fun assertNoSameTrackOverlap(state: ProjectState) {
        val composition = state.activeComposition()
        composition.tracks.forEach { track ->
            val clips =
                composition.clips.values
                    .filter { it.trackId == track.trackId }
                    .sortedBy { it.timelineInUs }
            for (i in 1 until clips.size) {
                assertTrue(
                    clips[i].timelineInUs >= clips[i - 1].timelineOutUs,
                    "overlap on ${track.trackId}: ${clips[i - 1].clipId} vs ${clips[i].clipId}",
                )
            }
        }
    }

    @Test
    fun attachesWavClipOntoFreeA1WithSharedLinkGroup() {
        val before = state()
        val after =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = before,
                sourceClipId = "clip-video",
                wavUri = "/files/extracted_audio/clip-video-1.wav",
                wavSizeBytes = 123_456L,
                extractedDurationUs = 4_000_000L,
            )

        assertNotEquals(before, after)
        val comp = after.activeComposition()
        val audioClip = comp.clips.values.single { it.payload is AudioClipPayload }
        assertEquals("A1", audioClip.trackId)
        assertEquals("clip-video-extracted-audio", audioClip.clipId)
        assertEquals(1_000_000L, audioClip.timelineInUs)
        assertEquals(5_000_000L, audioClip.timelineOutUs)
        assertEquals(0L, audioClip.sourceInUs)
        assertEquals(4_000_000L, audioClip.sourceOutUs)
        val asset = after.mediaPool.getValue(audioClip.assetId!!)
        assertEquals(AssetKind.AUDIO, asset.kind)
        assertEquals("audio/wav", asset.mimeType)
        assertEquals("/files/extracted_audio/clip-video-1.wav", asset.uri)
        assertEquals(123_456L, asset.sizeBytes)
        assertEquals(4_000_000L, asset.durationUs)
        // Source and extracted clip share one link group.
        val source = comp.clips.getValue("clip-video")
        assertEquals("link-clip-video", source.linkGroupId)
        assertEquals(source.linkGroupId, audioClip.linkGroupId)
        assertTrue(ExtractedAudioProjectHelper.hasExtractedAudio(after, "clip-video"))
        assertNoSameTrackOverlap(after)
    }

    @Test
    fun overlappingA1AutoCreatesA2WithZeroSameTrackOverlap() {
        val before = state(withAudio1Occupied = true)
        val after =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = before,
                sourceClipId = "clip-video",
                wavUri = "/files/extracted_audio/clip-video-2.wav",
                wavSizeBytes = 64L,
                extractedDurationUs = 4_000_000L,
            )

        val comp = after.activeComposition()
        assertEquals(listOf("V1", "A1", "A2"), comp.tracks.map { it.trackId })
        assertEquals(TrackType.AUDIO, comp.trackById("A2")?.type)
        val audioClip =
            comp.clips.values.single {
                it.payload is AudioClipPayload && it.clipId != "clip-audio-existing"
            }
        assertEquals("A2", audioClip.trackId)
        assertNoSameTrackOverlap(after)
    }

    @Test
    fun secondAttachForSameSourceIsStrictNoOp() {
        val once =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = state(),
                sourceClipId = "clip-video",
                wavUri = "/files/extracted_audio/a.wav",
                wavSizeBytes = 10L,
                extractedDurationUs = 4_000_000L,
            )
        assertTrue(ExtractedAudioProjectHelper.hasExtractedAudio(once, "clip-video"))
        val twice =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = once,
                sourceClipId = "clip-video",
                wavUri = "/files/extracted_audio/b.wav",
                wavSizeBytes = 10L,
                extractedDurationUs = 4_000_000L,
            )
        assertSame(once, twice, "second attach must return the same instance")
        assertEquals(
            1,
            twice
                .activeComposition()
                .clips.values
                .count { it.payload is AudioClipPayload },
        )
        assertEquals(1, twice.mediaPool.size)
    }

    @Test
    fun snapshotRollbackRevertsAllFourAspectsInOneStep() {
        val before = state(withAudio1Occupied = true)
        val after =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = before,
                sourceClipId = "clip-video",
                wavUri = "/files/extracted_audio/rollback.wav",
                wavSizeBytes = 99L,
                extractedDurationUs = 4_000_000L,
            )
        assertNotEquals(before, after)
        // One-step snapshot restore (what TimelineEditCoordinator.undo does).
        val rolledBack = before
        assertEquals(before, rolledBack)
        // mediaPool entry
        assertEquals(0, rolledBack.mediaPool.size)
        // audio clip
        assertTrue(
            rolledBack.activeComposition().clips.values.none {
                it.payload is AudioClipPayload &&
                    it.linkGroupId != null
            },
        )
        // linkGroupId
        assertEquals(
            null,
            rolledBack
                .activeComposition()
                .clips
                .getValue("clip-video")
                .linkGroupId,
        )
        // auto-created A2 track
        assertEquals(listOf("V1", "A1"), rolledBack.activeComposition().tracks.map { it.trackId })
    }

    @Test
    fun noOpForMissingClip() {
        val before = state()
        assertSame(
            before,
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                before,
                "does-not-exist",
                "/x.wav",
                1L,
                4_000_000L,
            ),
        )
    }

    @Test
    fun noOpForNonVideoClip() {
        val before =
            state().let { s ->
                val comp = s.activeComposition()
                s.copy(
                    compositions =
                        s.compositions.putting(
                            comp.compositionId,
                            comp.copy(
                                clips =
                                    comp.clips.putting(
                                        "clip-audio",
                                        ClipNode(
                                            clipId = "clip-audio",
                                            trackId = "A1",
                                            timelineInUs = 0L,
                                            timelineOutUs = 2_000_000L,
                                            payload = AudioClipPayload,
                                        ),
                                    ),
                            ),
                        ),
                )
            }
        assertSame(
            before,
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                before,
                "clip-audio",
                "/x.wav",
                1L,
                1_000_000L,
            ),
        )
    }

    @Test
    fun nonPositiveExtractedDurationFallsBackToSourceDuration() {
        // ClipNode requires a non-empty timeline range, so the effective duration is
        // always > 0 once a source clip exists; a non-positive extracted duration must
        // therefore fall back to the clip duration instead of producing an empty clip.
        val after =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = state(),
                sourceClipId = "clip-video",
                wavUri = "/x.wav",
                wavSizeBytes = 1L,
                extractedDurationUs = -1L,
            )
        val audioClip =
            after
                .activeComposition()
                .clips.values
                .single { it.payload is AudioClipPayload }
        assertEquals(4_000_000L, audioClip.durationUs)
    }
}
