package com.kinetix3d.model

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

class TimelineInvariantFuzzTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun baseState(): ProjectState {
        val assets =
            persistentMapOf(
                "asset-video" to
                    MediaAssetDescriptor(
                        assetId = "asset-video",
                        uri = "/tmp/video.mp4",
                        mimeType = "video/mp4",
                        sizeBytes = 1024,
                        kind = AssetKind.VIDEO,
                        durationUs = 8_000_000L,
                    ),
                "asset-short" to
                    MediaAssetDescriptor(
                        assetId = "asset-short",
                        uri = "/tmp/short.mp4",
                        mimeType = "video/mp4",
                        sizeBytes = 1024,
                        kind = AssetKind.VIDEO,
                        durationUs = 600_000L,
                    ),
                "asset-audio" to
                    MediaAssetDescriptor(
                        assetId = "asset-audio",
                        uri = "/tmp/audio.wav",
                        mimeType = "audio/wav",
                        sizeBytes = 1024,
                        kind = AssetKind.AUDIO,
                        durationUs = 6_000_000L,
                    ),
                "asset-image" to
                    MediaAssetDescriptor(
                        assetId = "asset-image",
                        uri = "/tmp/image.png",
                        mimeType = "image/png",
                        sizeBytes = 1024,
                        kind = AssetKind.IMAGE,
                        durationUs = 0L,
                    ),
            )
        val slowMo =
            ClipNode(
                clipId = "slow-1",
                trackId = "V1",
                timelineInUs = 0L,
                timelineOutUs = 4_000_000L,
                sourceInUs = 0L,
                sourceOutUs = 1_000_000L,
                assetId = "asset-video",
                payload = VideoClipPayload,
            )
        val shortClip =
            ClipNode(
                clipId = "short-1",
                trackId = "V2",
                timelineInUs = 0L,
                timelineOutUs = 600_000L,
                sourceInUs = 0L,
                sourceOutUs = 600_000L,
                assetId = "asset-short",
                payload = VideoClipPayload,
            )
        val imageClip =
            ClipNode(
                clipId = "image-1",
                trackId = "V2",
                timelineInUs = 1_000_000L,
                timelineOutUs = 3_000_000L,
                sourceInUs = 0L,
                sourceOutUs = 2_000_000L,
                assetId = "asset-image",
                payload = VideoClipPayload,
            )
        val composition =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips =
                    persistentMapOf(
                        slowMo.clipId to slowMo,
                        shortClip.clipId to shortClip,
                        imageClip.clipId to imageClip,
                    ),
                tracks =
                    persistentListOf(
                        TrackNode("V1", TrackType.VIDEO),
                        TrackNode("V2", TrackType.VIDEO),
                        TrackNode("A1", TrackType.AUDIO),
                    ),
            )
        return ProjectState(
            projectId = "fuzz",
            settings = settings,
            compositions = persistentMapOf("main" to composition),
            activeCompId = "main",
            mediaPool = assets,
        )
    }

    private fun assertNoSameTrackOverlaps(state: ProjectState) {
        val clips = state.activeComposition().clips.values
        val byTrack = clips.groupBy { it.trackId }
        for ((trackId, trackClips) in byTrack) {
            val sorted = trackClips.sortedBy { it.timelineInUs }
            for (i in 0 until sorted.size - 1) {
                assertTrue(
                    sorted[i].timelineOutUs <= sorted[i + 1].timelineInUs,
                    "overlap on $trackId: ${sorted[i].clipId} ${sorted[i].timelineInUs}.." +
                        "${sorted[i].timelineOutUs} vs ${sorted[i + 1].clipId} " +
                        "${sorted[i + 1].timelineInUs}..${sorted[i + 1].timelineOutUs}",
                )
            }
        }
    }

    private fun assertTimelineInvariants(state: ProjectState) {
        assertNoSameTrackOverlaps(state)
        val comp = state.activeComposition()
        for (clip in comp.clips.values) {
            assertTrue(clip.timelineInUs >= 0L, "negative timelineIn ${clip.clipId}")
            assertTrue(
                clip.durationUs >= MIN_CLIP_DURATION_US,
                "duration ${clip.durationUs} < MIN for ${clip.clipId} ${clip.timelineInUs}..${clip.timelineOutUs}",
            )
            assertTrue(
                clip.timelineOutUs == clip.timelineInUs + clip.durationUs,
                "out != in+dur for ${clip.clipId}",
            )
            assertTrue(clip.sourceInUs >= 0L, "negative sourceIn ${clip.clipId}")
            assertTrue(
                clip.sourceInUs < clip.sourceOutUs,
                "source ${clip.sourceInUs}..${clip.sourceOutUs} for ${clip.clipId}",
            )
            val assetId = clip.assetId
            if (assetId != null && (clip.payload is VideoClipPayload || clip.payload is AudioClipPayload)) {
                val asset = state.mediaPool[assetId]
                if (asset != null && asset.kind != AssetKind.IMAGE && asset.durationUs > 0L) {
                    assertTrue(
                        clip.sourceOutUs <= asset.durationUs,
                        "sourceOut ${clip.sourceOutUs} > asset ${asset.durationUs} for ${clip.clipId}",
                    )
                }
            }
        }
        val linkKeys =
            comp.clips.values
                .filter { it.linkGroupId != null }
                .groupBy { it.trackId to it.linkGroupId }
        for ((key, group) in linkKeys) {
            assertTrue(group.size <= 1, "linkGroup $key shared on same track: ${group.map { it.clipId }}")
        }
    }

    @Test
    fun fuzz500SequencesPreserveInvariants() {
        val rnd = Random(20261210L)
        repeat(500) { seq ->
            var state = baseState()
            assertTimelineInvariants(state)
            val steps = rnd.nextInt(20, 41)
            repeat(steps) { step ->
                val comp = state.activeComposition()
                val ids = comp.clips.keys.toList()
                val op = if (ids.isEmpty()) 0 else rnd.nextInt(0, 13)
                try {
                    state =
                        when (op) {
                            0 -> {
                                ProjectEditor.addClip(
                                    state,
                                    trackId = listOf("V1", "V2").random(rnd),
                                    startUs = rnd.nextLong(0L, 10_000_001L),
                                    durationUs = rnd.nextLong(100_000L, 3_000_001L),
                                    sourceInUs = rnd.nextLong(0L, 1_000_001L),
                                    assetId = listOf("asset-video", "asset-short", null).random(rnd),
                                )
                            }

                            1 -> {
                                val audio = rnd.nextBoolean()
                                ProjectEditor.addClipNonOverlapping(
                                    state,
                                    preferredTrackId = if (audio) "A1" else "V1",
                                    startUs = rnd.nextLong(0L, 10_000_001L),
                                    durationUs = rnd.nextLong(100_000L, 3_000_001L),
                                    sourceInUs = rnd.nextLong(0L, 500_001L),
                                    assetId =
                                        if (audio) {
                                            "asset-audio"
                                        } else {
                                            listOf("asset-video", "asset-short", "asset-image", null)
                                                .random(rnd)
                                        },
                                    isAudio = audio,
                                )
                            }

                            2 -> {
                                val id = ids.random(rnd)
                                val clip = comp.clips.getValue(id)
                                ProjectEditor.trimClip(
                                    state,
                                    id,
                                    newInUs = (clip.timelineInUs + rnd.nextLong(-2_000_000L, 2_000_001L)),
                                    newOutUs = (clip.timelineOutUs + rnd.nextLong(-2_000_000L, 2_000_001L)),
                                )
                            }

                            3 -> {
                                val id = ids.random(rnd)
                                ProjectEditor.moveClip(state, id, rnd.nextLong(0L, 10_000_001L))
                            }

                            4 -> {
                                val id = ids.random(rnd)
                                ProjectEditor.splitClip(state, id, rnd.nextLong(0L, 10_000_001L))
                            }

                            5 -> {
                                ProjectEditor.splitAll(state, rnd.nextLong(0L, 10_000_001L))
                            }

                            6 -> {
                                ProjectEditor.slideClip(state, ids.random(rnd), rnd.nextLong(-2_000_000L, 2_000_001L))
                            }

                            7 -> {
                                ProjectEditor.slipClip(state, ids.random(rnd), rnd.nextLong(-2_000_000L, 2_000_001L))
                            }

                            8 -> {
                                val id = ids.random(rnd)
                                ProjectEditor.rippleTrimOut(state, id, rnd.nextLong(0L, 10_000_001L))
                            }

                            9 -> {
                                ProjectEditor.rippleDelete(
                                    state,
                                    ids.random(rnd),
                                    syncAllTracks = rnd.nextBoolean(),
                                )
                            }

                            10 -> {
                                ProjectEditor.removeClip(state, ids.random(rnd))
                            }

                            11 -> {
                                ProjectEditor.detachAudio(state, ids.random(rnd))
                            }

                            else -> {
                                ProjectEditor.addTrack(
                                    state,
                                    if (rnd.nextBoolean()) TrackType.VIDEO else TrackType.AUDIO,
                                )
                            }
                        }
                } catch (t: Throwable) {
                    fail("seq=$seq step=$step op=$op threw ${t.message}", t)
                }
                try {
                    assertTimelineInvariants(state)
                } catch (t: Throwable) {
                    fail(
                        "seq=$seq step=$step op=$op invariant: ${t.message}\nstate=${state.activeComposition().clips.values}",
                        t,
                    )
                }
            }
        }
    }
}
