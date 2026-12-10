package com.kinetix3d.render.export

import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.Easing
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.ParametricPolygons
import com.kinetix3d.model.TextClipPayload
import com.kinetix3d.model.TextSource
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.Vec3
import com.kinetix3d.model.VideoClipPayload
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** TASK-010-P0-INT §3.1: C3 cross-track WYSIWYG export parity + A5 alpha clear policy. */
class ExportFrameRenderParamsTest {
    private val polygon = ParametricPolygons.roundedRect("poly-1", cornerRadius = 0.02f)

    private val v1Clip =
        ClipNode(
            clipId = "v1",
            trackId = "V1",
            timelineInUs = 2_000_000L,
            timelineOutUs = 5_000_000L,
            transform =
                TransformBlock(
                    position = Vec3(0.1f, 0.2f, 0f),
                    curves =
                        mapOf(
                            "posX" to
                                KeyframeCurve(
                                    listOf(
                                        Keyframe(0L, 0.1f, Easing.Linear),
                                        Keyframe(3_000_000L, 0.4f, Easing.Linear),
                                    ),
                                ),
                        ),
                ),
        )

    private val v2Title =
        ClipNode(
            clipId = "v2-title",
            trackId = "V2",
            timelineInUs = 2_000_000L,
            timelineOutUs = 6_000_000L,
            payload = TextClipPayload(TextSource("Title")),
        )

    private val v3OverlayTransform =
        TransformBlock(scale = Vec3(0.5f, 0.5f, 1f), opacity = 0.75f)

    private val v3Overlay =
        ClipNode(
            clipId = "v3-overlay",
            trackId = "V3",
            timelineInUs = 2_000_000L,
            timelineOutUs = 5_000_000L,
            assetId = "asset-v3",
            payload = VideoClipPayload,
            transform = v3OverlayTransform,
        )

    private val composition =
        CompositionGraph(
            compositionId = "comp-1",
            name = "P0-INT parity",
            settings = CompSettings(width = 1280, height = 720, fps = 30.0),
            clips =
                persistentMapOf(
                    v1Clip.clipId to v1Clip,
                    v2Title.clipId to v2Title,
                    v3Overlay.clipId to v3Overlay,
                ),
            tracks =
                persistentListOf(
                    TrackNode("V1", TrackType.VIDEO),
                    TrackNode("V2", TrackType.VIDEO),
                    TrackNode("V3", TrackType.VIDEO),
                ),
            polygons = persistentMapOf(polygon.polygonId to polygon),
        )

    @Test
    fun c3NonZeroInOutRangeResolvesClipLocalPtsAndOverlay() {
        // plan.startUs = 2_000_000, outputUs = 500_000 -> timelineUs = 2_500_000
        val timelineUs = 2_000_000L + 500_000L
        val params =
            resolveExportRenderParams(
                composition = composition,
                primaryClip = v1Clip,
                timelineUs = timelineUs,
            )
        assertEquals(500_000L, params.clipLocalPtsUs)
        assertEquals(composition.polygons, params.polygons)
        assertEquals(v3Overlay.clipId, params.overlayClipId)
        assertEquals(v3OverlayTransform, params.overlayClipTransform)
        assertEquals(500_000L, params.overlayClipLocalPtsUs)
        assertEquals(v1Clip.clipId, params.activeClipId)
        assertEquals(v1Clip.transform, params.clipTransform)
    }

    @Test
    fun c3MidClipResolution() {
        val params =
            resolveExportRenderParams(
                composition = composition,
                primaryClip = v1Clip,
                timelineUs = 3_500_000L,
            )
        assertEquals(1_500_000L, params.clipLocalPtsUs)
        assertEquals(v3Overlay.clipId, params.overlayClipId)
        assertEquals(1_500_000L, params.overlayClipLocalPtsUs)
    }

    @Test
    fun c3NonCoveringOverlayIsolatedWithZeroFallbackLeak() {
        val outside =
            resolveExportRenderParams(
                composition = composition,
                primaryClip = v1Clip,
                timelineUs = 1_000_000L,
            )
        assertEquals("", outside.overlayClipId)
        assertEquals(TransformBlock(), outside.overlayClipTransform)

        val inside =
            resolveExportRenderParams(
                composition = composition,
                primaryClip = v1Clip,
                timelineUs = 2_500_000L,
            )
        assertEquals(v3Overlay.clipId, inside.overlayClipId)
        assertEquals(v3OverlayTransform, inside.overlayClipTransform)
    }

    @Test
    fun c3BoundsClampingNeverNegativeOrPastDuration() {
        val before =
            resolveExportRenderParams(
                composition = composition,
                primaryClip = v1Clip,
                timelineUs = 1_000_000L,
            )
        assertEquals(0L, before.clipLocalPtsUs)

        val after =
            resolveExportRenderParams(
                composition = composition,
                primaryClip = v1Clip,
                timelineUs = 6_000_000L,
            )
        assertEquals(v1Clip.durationUs, after.clipLocalPtsUs)
    }

    @Test
    fun a5TransparentBackgroundClearPolicy() {
        // V1 video covers [2s, 5s): opaque bottom layer -> opaque black clear.
        assertFalse(
            resolveTransparentBackground(OffscreenAlphaFormat.IMAGE_SEQUENCE_PNG, composition, 2_500_000L),
        )
        assertFalse(
            resolveTransparentBackground(OffscreenAlphaFormat.IMAGE_SEQUENCE_WEBP, composition, 2_500_000L),
        )
        // No bottom video layer at 1s or 6s: graphic-only frames keep RGBA transparency.
        assertTrue(
            resolveTransparentBackground(OffscreenAlphaFormat.IMAGE_SEQUENCE_PNG, composition, 1_000_000L),
        )
        assertTrue(
            resolveTransparentBackground(OffscreenAlphaFormat.IMAGE_SEQUENCE_WEBP, composition, 6_000_000L),
        )
        // Non-alpha formats (GIF/MP4) always keep the opaque clear.
        assertFalse(
            resolveTransparentBackground(OffscreenAlphaFormat.NONE, composition, 1_000_000L),
        )
    }
}
