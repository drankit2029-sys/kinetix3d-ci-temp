package com.kinetix3d.model

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectStateInvariantsTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun curveOf(vararg values: Float): KeyframeCurve<Float> =
        KeyframeCurve(
            keyframes = values.mapIndexed { index, value -> Keyframe(index * 1_000_000L, value) },
        )

    private fun clip(
        clipId: String = "c1",
        trackId: String = "V1",
        timelineInUs: Long = 0L,
        timelineOutUs: Long = 4_000_000L,
        sourceInUs: Long = 0L,
        parentClipId: String? = null,
        matteSourceClipId: String? = null,
        payload: ClipPayload = VideoClipPayload,
        transform: TransformBlock = TransformBlock(),
        audio: ClipAudioSpec = ClipAudioSpec(),
    ): ClipNode =
        ClipNode(
            clipId = clipId,
            trackId = trackId,
            timelineInUs = timelineInUs,
            timelineOutUs = timelineOutUs,
            sourceInUs = sourceInUs,
            payload = payload,
            parentClipId = parentClipId,
            matteSourceClipId = matteSourceClipId,
            transform = transform,
            audio = audio,
        )

    private fun composition(
        clips: List<ClipNode> = listOf(clip()),
        tracks: List<TrackNode> = listOf(TrackNode("V1", TrackType.VIDEO)),
        transitions: List<CutTransition> = emptyList(),
        masterAudio: AudioBusSpec = AudioBusSpec(),
        workAreaInUs: Long? = null,
        workAreaOutUs: Long? = null,
    ): CompositionGraph =
        CompositionGraph(
            compositionId = "main",
            name = "Main",
            settings = settings,
            clips = persistentMapOf(*clips.map { it.clipId to it }.toTypedArray()),
            tracks = persistentListOf(*tracks.toTypedArray()),
            transitions = persistentListOf(*transitions.toTypedArray()),
            masterAudio = masterAudio,
            workAreaInUs = workAreaInUs,
            workAreaOutUs = workAreaOutUs,
        )

    private fun transition(
        transitionId: String = "t1",
        outgoingClipId: String = "a",
        incomingClipId: String = "b",
    ): CutTransition =
        CutTransition(
            transitionId = transitionId,
            outgoingClipId = outgoingClipId,
            incomingClipId = incomingClipId,
            durationUs = 500_000L,
        )

    // ---- TransformBlock ----

    @Test
    fun transformBlockDefaultsAreIdentity() {
        val t = TransformBlock()
        assertEquals(1f, t.opacity)
        assertEquals(TransformEdgeMode.TRANSPARENT, t.edgeMode)
        assertFalse(t.isAnimated)
        assertTrue(t.isIdentity())
        assertFalse(t.flipH)
        assertFalse(t.flipV)
        assertTrue(t.curves.isEmpty())
    }

    @Test
    fun transformBlockNonDefaultsBreakIdentity() {
        assertFalse(TransformBlock(opacity = 0.5f).isIdentity())
        assertFalse(TransformBlock(flipH = true).isIdentity())
        assertFalse(TransformBlock(flipV = true).isIdentity())
        assertFalse(TransformBlock(edgeMode = TransformEdgeMode.MIRROR).isIdentity())
        assertFalse(TransformBlock(edgeMode = TransformEdgeMode.CLAMP).isIdentity())
        assertFalse(TransformBlock(edgeMode = TransformEdgeMode.REPEAT).isIdentity())
        val animated =
            TransformBlock(
                curves =
                    mapOf(
                        "posX" to curveOf(0f, 100f),
                        "opacity" to curveOf(1f, 0.5f),
                    ),
            )
        assertTrue(animated.isAnimated)
        assertFalse(animated.isIdentity())
    }

    @Test
    fun transformBlockRejectsNonFiniteAndOutOfRange() {
        assertFailsWith<IllegalArgumentException> { TransformBlock(opacity = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(opacity = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(opacity = -0.1f) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(opacity = 1.1f) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(bend = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(bend = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(position = Vec3(x = Float.NaN)) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(anchor = Vec3(y = Float.POSITIVE_INFINITY)) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(scale = Vec3(z = Float.NaN)) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(skewDegrees = Vec2(x = Float.POSITIVE_INFINITY)) }
        assertFailsWith<IllegalArgumentException> { TransformBlock(rotation = Quaternion(x = Float.NaN)) }
        assertFailsWith<IllegalArgumentException> {
            TransformBlock(curves = mapOf("" to curveOf(0f, 1f)))
        }
        assertFailsWith<IllegalArgumentException> {
            TransformBlock(curves = mapOf("  " to curveOf(0f, 1f)))
        }
        assertFailsWith<IllegalArgumentException> {
            TransformBlock(curves = mapOf("posX" to KeyframeCurve(listOf(Keyframe(0L, Float.NaN)))))
        }
    }

    // ---- TextSource & TextRangeMode ----

    @Test
    fun textSourceDefaultsAreValid() {
        val source = TextSource(text = "Hello")
        assertEquals(0f, source.rangeStart)
        assertEquals(1f, source.rangeEnd)
        assertEquals(TextRangeMode.CHARACTER, source.rangeMode)
        assertEquals("sans-serif", source.fontFamily)
        assertEquals(48f, source.fontSizeSp)
        assertEquals(listOf(TextRangeMode.CHARACTER, TextRangeMode.WORD, TextRangeMode.LINE), TextRangeMode.entries)
    }

    @Test
    fun textSourceRejectsInvalidScalarsAndRanges() {
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", fontSizeSp = 0f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", fontSizeSp = -1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", fontSizeSp = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", letterSpacingEm = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", lineHeightMultiplier = 0f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", lineHeightMultiplier = Float.NaN) }
        assertFailsWith<IllegalArgumentException> {
            TextSource(text = "x", fillColor = Color4f(r = Float.NaN, g = 0f, b = 0f, a = 1f))
        }
        assertFailsWith<IllegalArgumentException> {
            TextSource(text = "x", strokeColor = Color4f(r = Float.POSITIVE_INFINITY, g = 0f, b = 0f, a = 1f))
        }
        assertFailsWith<IllegalArgumentException> {
            TextSource(text = "x", shadowColor = Color4f(r = 0f, g = Float.NaN, b = 0f, a = 1f))
        }
        assertFailsWith<IllegalArgumentException> {
            TextSource(text = "x", backgroundColor = Color4f(r = 0f, g = 0f, b = Float.NaN, a = 1f))
        }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", shadowOffset = Vec2(x = Float.NaN)) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", strokeWidthPx = -1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", shadowBlurPx = -1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", backgroundPaddingPx = -1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", backgroundCornerRadiusPx = -1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", rangeStart = -0.1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", rangeStart = 1.1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", rangeStart = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", rangeEnd = -0.1f) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", rangeEnd = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { TextSource(text = "x", rangeStart = 0.8f, rangeEnd = 0.2f) }
    }

    // ---- Audio specs & ClipNode.withAudio ----

    @Test
    fun clipNodeAudioDelegatesAndWithAudioCopies() {
        val audio =
            ClipAudioSpec(
                volumeDb = -6f,
                pan = 0.25f,
                fadeInUs = 100_000L,
                fadeOutUs = 200_000L,
                isMuted = true,
            )
        val node = clip(audio = audio)
        assertEquals(audio.volumeDb, node.volumeDb)
        assertEquals(audio.pan, node.pan)
        assertEquals(audio.fadeInUs, node.fadeInUs)
        assertEquals(audio.fadeOutUs, node.fadeOutUs)
        assertEquals(audio.isMuted, node.isMuted)

        val updated = node.withAudio { copy(volumeDb = -3f, isMuted = false) }
        assertEquals(-3f, updated.volumeDb)
        assertFalse(updated.isMuted)
        assertEquals(node.clipId, updated.clipId)
        assertEquals(node.timelineInUs, updated.timelineInUs)
        assertEquals(node.timelineOutUs, updated.timelineOutUs)
        assertEquals(node.transform, updated.transform)
        assertEquals(-6f, node.volumeDb, "original clip must be unchanged")
    }

    @Test
    fun audioSpecsRejectOutOfRangeAndNonFinite() {
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(volumeDb = -97f) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(volumeDb = 13f) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(volumeDb = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(volumeDb = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(pan = -1.1f) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(pan = 1.1f) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(fadeInUs = -1L) }
        assertFailsWith<IllegalArgumentException> { ClipAudioSpec(fadeOutUs = -1L) }
        assertFailsWith<IllegalArgumentException> {
            ClipAudioSpec(volumeCurve = KeyframeCurve(listOf(Keyframe(0L, Float.NaN))))
        }
        assertFailsWith<IllegalArgumentException> {
            ClipAudioSpec(panCurve = KeyframeCurve(listOf(Keyframe(0L, Float.POSITIVE_INFINITY))))
        }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(volumeDb = -97f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(volumeDb = 13f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(pan = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(eqLowDb = 25f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(eqMidDb = -25f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(eqHighDb = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(compressorThresholdDb = 1f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(compressorThresholdDb = -61f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(compressorRatio = 0.5f) }
        assertFailsWith<IllegalArgumentException> { AudioBusSpec(compressorRatio = 21f) }
    }

    // ---- Hardened init invariants ----

    @Test
    fun hardenedInitsRejectInvalidValues() {
        assertFailsWith<IllegalArgumentException> {
            CompSettings(width = 1920, height = 1080, fps = Double.POSITIVE_INFINITY)
        }
        assertFailsWith<IllegalArgumentException> { CompSettings(width = 1920, height = 1080, fps = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { TimeRemapSpec.ConstantRate(Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { TimeRemapSpec.ConstantRate(Float.NaN) }
        assertFailsWith<IllegalArgumentException> {
            TimeRemapSpec.VelocityBezierCurve(KeyframeCurve(listOf(Keyframe(0L, Float.NaN))))
        }
        assertFailsWith<IllegalArgumentException> {
            CutTransition(
                transitionId = "t1",
                outgoingClipId = "a",
                incomingClipId = "b",
                durationUs = 500_000L,
                progressCurve = KeyframeCurve(listOf(Keyframe(0L, Float.POSITIVE_INFINITY))),
            )
        }
        assertFailsWith<IllegalArgumentException> { clip(clipId = "self", parentClipId = "self") }
        assertFailsWith<IllegalArgumentException> { clip(clipId = "self", matteSourceClipId = "self") }
        assertFailsWith<IllegalArgumentException> { clip(timelineInUs = -1L) }
        assertFailsWith<IllegalArgumentException> { clip(sourceInUs = -1L) }
        assertFailsWith<IllegalArgumentException> { clip(clipId = "") }
        assertFailsWith<IllegalArgumentException> { clip(trackId = " ") }
        assertFailsWith<IllegalArgumentException> {
            TrackNode(trackId = "F1", type = TrackType.FOLDER, parentFolderId = "F1")
        }
        assertFailsWith<IllegalArgumentException> { TrackNode(trackId = "", type = TrackType.VIDEO) }
        assertFailsWith<IllegalArgumentException> { transition(outgoingClipId = "a", incomingClipId = "a") }
        assertFailsWith<IllegalArgumentException> { transition(transitionId = "") }
        assertFailsWith<IllegalArgumentException> {
            composition(
                tracks = listOf(TrackNode("V1", TrackType.VIDEO), TrackNode("V1", TrackType.AUDIO)),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips = persistentMapOf("wrong-key" to clip(clipId = "c1")),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            composition(workAreaInUs = 2_000_000L, workAreaOutUs = 1_000_000L)
        }
        assertFailsWith<IllegalArgumentException> { composition(workAreaInUs = -1L) }
        assertFailsWith<IllegalArgumentException> { composition(workAreaOutUs = 0L) }
        assertFailsWith<IllegalArgumentException> {
            CompositionGraph(compositionId = "", name = "Main", settings = settings)
        }
        assertFailsWith<IllegalArgumentException> { TimelineMarker(markerId = "m1", ptsUs = -1L) }
        assertFailsWith<IllegalArgumentException> { TimelineMarker(markerId = "", ptsUs = 0L) }
        assertFailsWith<IllegalArgumentException> {
            MediaAssetDescriptor(
                assetId = "a1",
                uri = "/tmp/x.mp4",
                mimeType = "video/mp4",
                sizeBytes = -1L,
                kind = AssetKind.VIDEO,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            MediaAssetDescriptor(
                assetId = "a1",
                uri = "/tmp/x.mp4",
                mimeType = "video/mp4",
                sizeBytes = 1L,
                kind = AssetKind.VIDEO,
                durationUs = -1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            MediaAssetDescriptor(
                assetId = "a1",
                uri = "/tmp/x.mp4",
                mimeType = "video/mp4",
                sizeBytes = 1L,
                kind = AssetKind.VIDEO,
                width = -1,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            MediaAssetDescriptor(
                assetId = "a1",
                uri = "/tmp/x.mp4",
                mimeType = "video/mp4",
                sizeBytes = 1L,
                kind = AssetKind.VIDEO,
                height = -1,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            MediaAssetDescriptor(
                assetId = "",
                uri = "/tmp/x.mp4",
                mimeType = "video/mp4",
                sizeBytes = 1L,
                kind = AssetKind.VIDEO,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ProjectState(
                projectId = "",
                settings = settings,
                compositions = persistentMapOf("main" to composition()),
                activeCompId = "main",
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ProjectState(
                projectId = "p1",
                settings = settings,
                compositions = persistentMapOf("alias" to composition()),
                activeCompId = "alias",
            )
        }
    }

    // ---- validateIntegrity ----

    @Test
    fun validateIntegrityPassesForValidGraph() {
        val comp =
            composition(
                clips =
                    listOf(
                        clip(clipId = "a"),
                        clip(clipId = "b", timelineInUs = 4_000_000L, timelineOutUs = 8_000_000L),
                    ),
                transitions = listOf(transition()),
            )
        assertEquals(emptyList(), comp.validateIntegrity())
    }

    @Test
    fun validateIntegrityReportsOrphansAndDanglingRefs() {
        val orphanTracksEmpty = composition(clips = listOf(clip()), tracks = emptyList())
        assertTrue(
            orphanTracksEmpty.validateIntegrity().any { it.contains("unknown track") },
            orphanTracksEmpty.validateIntegrity().toString(),
        )

        val orphanUnknownTrack = composition(clips = listOf(clip(trackId = "V9")))
        assertTrue(orphanUnknownTrack.validateIntegrity().any { it.contains("unknown track") })

        val danglingParent = composition(clips = listOf(clip(parentClipId = "missing")))
        assertTrue(danglingParent.validateIntegrity().any { it.contains("parentClipId") })

        val danglingMatte = composition(clips = listOf(clip(matteSourceClipId = "missing")))
        assertTrue(danglingMatte.validateIntegrity().any { it.contains("matteSourceClipId") })

        val danglingFolder =
            composition(
                tracks = listOf(TrackNode("V1", TrackType.VIDEO, parentFolderId = "missing-folder")),
            )
        assertTrue(danglingFolder.validateIntegrity().any { it.contains("parentFolderId") })

        val danglingTransition =
            composition(
                clips = listOf(clip(clipId = "a")),
                transitions = listOf(transition(outgoingClipId = "a", incomingClipId = "missing")),
            )
        assertTrue(danglingTransition.validateIntegrity().any { it.contains("missing clip") })
    }

    @Test
    fun validateIntegrityReportsDuplicateTransitionId() {
        val comp =
            composition(
                clips = listOf(clip(clipId = "a"), clip(clipId = "b")),
                transitions = listOf(transition(), transition()),
            )
        assertTrue(comp.validateIntegrity().any { it.contains("Duplicate transitionId") })
    }

    @Test
    fun validateIntegrityDetectsMultiHopCycles() {
        val twoHopParent =
            composition(
                clips =
                    listOf(
                        clip(clipId = "a2", parentClipId = "b2"),
                        clip(clipId = "b2", parentClipId = "a2"),
                    ),
            )
        assertTrue(twoHopParent.validateIntegrity().any { it.contains("cycle") })

        val threeHopParent =
            composition(
                clips =
                    listOf(
                        clip(clipId = "a3", parentClipId = "b3"),
                        clip(clipId = "b3", parentClipId = "c3"),
                        clip(clipId = "c3", parentClipId = "a3"),
                    ),
            )
        assertTrue(threeHopParent.validateIntegrity().any { it.contains("cycle") })

        val twoHopMatte =
            composition(
                clips =
                    listOf(
                        clip(clipId = "am", matteSourceClipId = "bm"),
                        clip(clipId = "bm", matteSourceClipId = "am"),
                    ),
            )
        assertTrue(twoHopMatte.validateIntegrity().any { it.contains("cycle") })

        val twoHopFolder =
            composition(
                tracks =
                    listOf(
                        TrackNode("F1", TrackType.FOLDER, parentFolderId = "F2"),
                        TrackNode("F2", TrackType.FOLDER, parentFolderId = "F1"),
                        TrackNode("V1", TrackType.VIDEO),
                    ),
            )
        assertTrue(twoHopFolder.validateIntegrity().any { it.contains("cycle") })

        val threeHopFolder =
            composition(
                tracks =
                    listOf(
                        TrackNode("G1", TrackType.FOLDER, parentFolderId = "G2"),
                        TrackNode("G2", TrackType.FOLDER, parentFolderId = "G3"),
                        TrackNode("G3", TrackType.FOLDER, parentFolderId = "G1"),
                        TrackNode("V1", TrackType.VIDEO),
                    ),
            )
        assertTrue(threeHopFolder.validateIntegrity().any { it.contains("cycle") })
    }

    // ---- ProtoBuf round-trip ----

    @Test
    fun protoBufRoundTripsUnifiedSchema() {
        val text =
            TextSource(
                text = "Hello",
                fontSizeSp = 64f,
                fontFamily = "serif",
                bold = true,
                italic = true,
                letterSpacingEm = 0.1f,
                lineHeightMultiplier = 1.4f,
                fillColor = Color4f(r = 1f, g = 0.25f, b = 0.5f, a = 1f),
                strokeColor = Color4f(r = 0f, g = 0f, b = 0f, a = 1f),
                strokeWidthPx = 2f,
                shadowColor = Color4f(r = 0f, g = 0f, b = 0f, a = 0.5f),
                shadowOffset = Vec2(x = 3f, y = 4f),
                shadowBlurPx = 6f,
                backgroundColor = Color4f(r = 0.1f, g = 0.2f, b = 0.3f, a = 0.9f),
                backgroundPaddingPx = 10f,
                backgroundCornerRadiusPx = 4f,
                rangeMode = TextRangeMode.WORD,
                rangeStart = 0.2f,
                rangeEnd = 0.8f,
            )
        val transform =
            TransformBlock(
                opacity = 0.5f,
                flipH = true,
                flipV = true,
                edgeMode = TransformEdgeMode.MIRROR,
                curves =
                    mapOf(
                        "posX" to curveOf(0f, 100f),
                        "opacity" to curveOf(1f, 0.5f),
                    ),
            )
        val audio =
            ClipAudioSpec(
                volumeDb = -6f,
                pan = 0.5f,
                fadeInUs = 100_000L,
                fadeOutUs = 200_000L,
                isMuted = true,
                volumeCurve = curveOf(0f, -6f),
                panCurve = curveOf(0f, 0.5f),
            )
        val textClip = clip(payload = TextClipPayload(text), transform = transform, audio = audio)
        val track =
            TrackNode(
                trackId = "V1",
                type = TrackType.VIDEO,
                name = "Main video",
                audioBus =
                    AudioBusSpec(
                        volumeDb = -3f,
                        pan = -0.5f,
                        eqLowDb = 2f,
                        eqMidDb = -1f,
                        eqHighDb = 3f,
                        highPassEnabled = true,
                        compressorEnabled = true,
                        compressorThresholdDb = -18f,
                        compressorRatio = 2f,
                    ),
            )
        val comp =
            composition(
                clips = listOf(textClip),
                tracks = listOf(track),
                masterAudio = AudioBusSpec(volumeDb = 1f, pan = 0.25f),
                workAreaInUs = 500_000L,
                workAreaOutUs = 3_500_000L,
            )
        val state =
            ProjectState(
                projectId = "roundtrip",
                settings = settings,
                compositions = persistentMapOf("main" to comp),
                activeCompId = "main",
            )
        val decoded = ProjectFileCodec.decode(ProjectFileCodec.encode(state))
        assertEquals(state, decoded)
        val decodedClip = decoded.activeComposition().clips.getValue("c1")
        assertEquals(transform, decodedClip.transform)
        assertEquals(audio, decodedClip.audio)
        assertEquals(text, (decodedClip.payload as TextClipPayload).textSource)
        assertEquals(
            track.audioBus,
            decoded
                .activeComposition()
                .tracks
                .first()
                .audioBus,
        )
        assertEquals(
            "Main video",
            decoded
                .activeComposition()
                .tracks
                .first()
                .name,
        )
        assertEquals(comp.masterAudio, decoded.activeComposition().masterAudio)
        assertEquals(500_000L, decoded.activeComposition().workAreaInUs)
        assertEquals(3_500_000L, decoded.activeComposition().workAreaOutUs)
    }
}
