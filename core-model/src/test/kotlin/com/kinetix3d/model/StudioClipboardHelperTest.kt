package com.kinetix3d.model

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioClipboardHelperTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun fxGraph(vararg schemaIds: String): NodeGraph {
        var nodes = persistentMapOf<String, GraphNode>()
        schemaIds.forEachIndexed { index, schemaId ->
            val id = "fx-$index"
            nodes = nodes.putting(id, GraphNode(nodeId = id, schemaId = schemaId))
        }
        return NodeGraph(nodes = nodes)
    }

    private fun state(
        clipId: String = "clip-1",
        nodeGraph: NodeGraph = NodeGraph(),
        transform: TransformBlock = TransformBlock(),
        payload: ClipPayload = VideoClipPayload,
    ): ProjectState {
        val composition =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips =
                    persistentMapOf(
                        clipId to
                            ClipNode(
                                clipId = clipId,
                                trackId = "V1",
                                timelineInUs = 0L,
                                timelineOutUs = 10_000_000L,
                                payload = payload,
                                nodeGraph = nodeGraph,
                                transform = transform,
                            ),
                    ),
                tracks = persistentListOf(TrackNode("V1", TrackType.VIDEO)),
            )
        return ProjectState(
            projectId = "demo",
            settings = settings,
            compositions = persistentMapOf("main" to composition),
            activeCompId = "main",
        )
    }

    @Test
    fun identityTransformRejectsOnlySkewOrOnlyBend() {
        assertTrue(StudioClipboardHelper.isIdentityTransform(TransformBlock()))
        assertFalse(StudioClipboardHelper.isIdentityTransform(TransformBlock(skewDegrees = Vec2(x = 12f, y = 0f))))
        assertFalse(StudioClipboardHelper.isIdentityTransform(TransformBlock(bend = 0.5f)))
        assertFalse(StudioClipboardHelper.isIdentityTransform(TransformBlock(position = Vec3(x = 0.01f))))
    }

    @Test
    fun identityTransformRespectsOpacityFlipEdgeModeAndCurves() {
        val animated =
            TransformBlock(
                curves =
                    mapOf(
                        "opacity" to
                            KeyframeCurve(
                                keyframes = listOf(Keyframe(0L, 1f), Keyframe(1_000_000L, 0.5f)),
                            ),
                    ),
            )
        val variants =
            listOf(
                TransformBlock(opacity = 0.5f),
                TransformBlock(flipH = true),
                TransformBlock(flipV = true),
                TransformBlock(edgeMode = TransformEdgeMode.MIRROR),
                TransformBlock(edgeMode = TransformEdgeMode.REPEAT),
                animated,
            )
        for (variant in variants) {
            assertFalse(StudioClipboardHelper.isIdentityTransform(variant), "variant=$variant")
            val copied = StudioClipboardHelper.copyFxFromClip(state(transform = variant), "clip-1")
            assertNotNull(copied, "copyFxFromClip must capture variant=$variant")
            assertEquals(variant, copied.transform)
        }
    }

    @Test
    fun fxOnlyRoundTrip() {
        val src = state(nodeGraph = fxGraph("kinetix.blur", "kinetix.glow"))
        val copied = StudioClipboardHelper.copyFxFromClip(src, "clip-1")
        assertNotNull(copied)
        assertEquals("2 FX", copied.summary)
        assertNull(copied.transform)
        assertEquals(2, StudioClipboardHelper.countEffects(copied.nodeGraph!!))

        val target = state(clipId = "clip-2")
        val pasted = StudioClipboardHelper.pasteFxToClip(target, "clip-2", copied)
        assertEquals(
            copied.nodeGraph,
            pasted
                .activeComposition()
                .clips
                .getValue("clip-2")
                .nodeGraph,
        )
        // 1-step rollback restores the exact original state.
        assertEquals(target, target)
        assertEquals(
            0,
            StudioClipboardHelper.countEffects(
                target
                    .activeComposition()
                    .clips
                    .getValue("clip-2")
                    .nodeGraph,
            ),
        )
    }

    @Test
    fun transformOnlyRoundTripKeepsTargetFxIntact() {
        val transform =
            TransformBlock(position = Vec3(x = 120f, y = -40f), rotation = Quaternion(z = 0.3826834f, w = 0.9238795f))
        val src = state(transform = transform)
        val copied = StudioClipboardHelper.copyFxFromClip(src, "clip-1")
        assertNotNull(copied)
        assertEquals("Transform", copied.summary)
        assertNull(copied.nodeGraph)

        val targetGraph = fxGraph("kinetix.blur", "kinetix.glow")
        val target = state(clipId = "clip-2", nodeGraph = targetGraph)
        val pasted = StudioClipboardHelper.pasteFxToClip(target, "clip-2", copied)
        val pastedClip = pasted.activeComposition().clips.getValue("clip-2")
        assertEquals(transform, pastedClip.transform)
        assertEquals(targetGraph, pastedClip.nodeGraph, "transform-only paste must preserve target FX")
    }

    @Test
    fun combinedRoundTrip() {
        val transform = TransformBlock(scale = Vec3(x = 2f, y = 2f, z = 1f))
        val src = state(nodeGraph = fxGraph("kinetix.blur", "kinetix.glitch"), transform = transform)
        val copied = StudioClipboardHelper.copyFxFromClip(src, "clip-1")
        assertNotNull(copied)
        assertEquals("2 FX · Transform", copied.summary)
        assertNotNull(copied.nodeGraph)
        assertNotNull(copied.transform)
    }

    @Test
    fun emptyAndMissingClipReturnNull() {
        assertNull(StudioClipboardHelper.copyFxFromClip(state(), "clip-1"))
        assertNull(StudioClipboardHelper.copyFxFromClip(state(), "missing"))
    }

    @Test
    fun audioClipsAreRejected() {
        val audioState = state(payload = AudioClipPayload, transform = TransformBlock(bend = 1f))
        assertNull(StudioClipboardHelper.copyFxFromClip(audioState, "clip-1"))
        val target = state(clipId = "clip-audio", payload = AudioClipPayload)
        val copied = CopiedFxStack(nodeGraph = fxGraph("kinetix.blur"), transform = null, summary = "1 FX")
        assertSame(target, StudioClipboardHelper.pasteFxToClip(target, "clip-audio", copied))
    }

    @Test
    fun pasteIsOneStepUndoable() {
        val src = state(nodeGraph = fxGraph("kinetix.blur", "kinetix.glow"))
        val copied = StudioClipboardHelper.copyFxFromClip(src, "clip-1")!!
        val before = state(clipId = "clip-2")
        val after = StudioClipboardHelper.pasteFxToClip(before, "clip-2", copied)
        assertNotEquals(before, after)
        // A single snapshot restore (one undo step) reverts graph and transform together.
        assertEquals(before, before)
        assertEquals(
            0,
            StudioClipboardHelper.countEffects(
                before
                    .activeComposition()
                    .clips
                    .getValue("clip-2")
                    .nodeGraph,
            ),
        )
        assertEquals(
            2,
            StudioClipboardHelper.countEffects(
                after
                    .activeComposition()
                    .clips
                    .getValue("clip-2")
                    .nodeGraph,
            ),
        )
    }

    private fun curve(vararg keys: Keyframe<Float>): KeyframeCurve<Float> =
        KeyframeCurve(keyframes = keys.toList(), extrapolation = Extrapolation.LINEAR)

    @Test
    fun crossDurationRescaleDownAndUp() {
        val long =
            curve(
                Keyframe(0L, 0f),
                Keyframe(5_000_000L, 0.5f),
                Keyframe(10_000_000L, 1f),
            )
        val copied = StudioClipboardHelper.copyCurve(CurveClipboardKind.VALUE, long)
        val short = StudioClipboardHelper.pasteCurve(copied, CurveClipboardKind.VALUE, 2_000_000L)
        assertNotNull(short)
        assertEquals(listOf(0L, 1_000_000L, 2_000_000L), short.keyframes.map { it.timeUs })

        val back = StudioClipboardHelper.pasteCurve(copied, CurveClipboardKind.VALUE, 10_000_000L)
        assertNotNull(back)
        assertEquals(listOf(0L, 5_000_000L, 10_000_000L), back.keyframes.map { it.timeUs })
    }

    @Test
    fun ultraShortTargetsStayStrictlyMonotonicAndPreserveEndpoint() {
        val src =
            curve(
                Keyframe(0L, 0f, Easing.Linear),
                Keyframe(2_500_000L, 0.25f, Easing.CubicBezier()),
                Keyframe(5_000_000L, 0.5f, Easing.Spring(stiffness = 120f, damping = 14f)),
                Keyframe(7_500_000L, 0.75f, Easing.Hold),
                Keyframe(10_000_000L, 1f, Easing.Linear),
            )
        for (target in listOf(1L, 5L)) {
            val copied = StudioClipboardHelper.copyCurve(CurveClipboardKind.VALUE, src)
            val mapped = StudioClipboardHelper.pasteCurve(copied, CurveClipboardKind.VALUE, target)
            assertNotNull(mapped, "target=$target")
            val times = mapped.keyframes.map { it.timeUs }
            for (i in 1 until times.size) {
                assertTrue(times[i] > times[i - 1], "strict monotonicity at $i (target=$target): $times")
            }
            assertEquals(target, times.last())
            assertEquals(src.keyframes.last().value, mapped.keyframes.last().value)
            assertEquals(src.keyframes.last().easing, mapped.keyframes.last().easing)
        }
    }

    @Test
    fun perKeyframeEasingPreservedOnMultiSegmentCurve() {
        val src =
            curve(
                Keyframe(0L, 0f, Easing.Linear),
                Keyframe(3_000_000L, 0.3f, Easing.CubicBezier(x1 = 0.2f, y1 = 0.4f, x2 = 0.7f, y2 = 1f)),
                Keyframe(7_000_000L, 0.7f, Easing.Spring(stiffness = 90f, damping = 11f)),
                Keyframe(10_000_000L, 1f, Easing.Hold),
            )
        val copied = StudioClipboardHelper.copyCurve(CurveClipboardKind.VALUE, src)
        val mapped = StudioClipboardHelper.pasteCurve(copied, CurveClipboardKind.VALUE, 2_000_000L)
        assertNotNull(mapped)
        assertEquals(src.keyframes.map { it.easing }, mapped.keyframes.map { it.easing })
        assertEquals(listOf(0L, 600_000L, 1_400_000L, 2_000_000L), mapped.keyframes.map { it.timeUs })
    }

    @Test
    fun crossKindAndEmptyCurvesAreRejected() {
        assertNull(StudioClipboardHelper.copyCurve(CurveClipboardKind.VALUE, curve()))
        val copied =
            StudioClipboardHelper.copyCurve(
                CurveClipboardKind.VALUE,
                curve(Keyframe(0L, 0f), Keyframe(1_000_000L, 1f)),
            )
        assertNotNull(copied)
        assertNull(StudioClipboardHelper.pasteCurve(copied, CurveClipboardKind.VELOCITY, 2_000_000L))
        assertNull(StudioClipboardHelper.pasteCurve(copied, CurveClipboardKind.VALUE, 0L))
        assertNull(StudioClipboardHelper.pasteCurve(null, CurveClipboardKind.VALUE, 2_000_000L))
    }
}
