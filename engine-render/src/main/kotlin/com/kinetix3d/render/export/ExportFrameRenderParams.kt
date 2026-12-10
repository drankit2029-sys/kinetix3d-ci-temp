package com.kinetix3d.render.export

import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.VideoClipPayload
import com.kinetix3d.render.selectOverlayVideoClip

/**
 * Pure-JVM cross-track WYSIWYG parameter bundle bridging P0-B clip-local timing,
 * polygon masks, and V2/V3+ overlay transforms into P0-D's export pipelines.
 */
data class ExportFrameRenderParams(
    val clipTransform: TransformBlock,
    val activeClipId: String,
    val clipLocalPtsUs: Long,
    val polygons: Map<String, PolygonShape>,
    val overlayClipTransform: TransformBlock,
    val overlayClipId: String,
    val overlayClipLocalPtsUs: Long,
)

fun resolveExportRenderParams(
    composition: CompositionGraph,
    primaryClip: ClipNode?,
    timelineUs: Long,
    overlayFallbackPtsUs: Long = timelineUs,
): ExportFrameRenderParams {
    val clipLocalPtsUs =
        primaryClip?.let { (timelineUs - it.timelineInUs).coerceIn(0L, it.durationUs.coerceAtLeast(0L)) }
            ?: timelineUs.coerceAtLeast(0L)
    val overlayClip =
        selectOverlayVideoClip(
            comp = composition,
            playheadUs = timelineUs,
            selectedClipId = null,
        )?.takeIf {
            val endUs = it.timelineInUs + it.durationUs.coerceAtLeast(0L)
            it.clipId != primaryClip?.clipId && timelineUs in it.timelineInUs until endUs
        }
    val overlayLocalPtsUs =
        overlayClip?.let { (timelineUs - it.timelineInUs).coerceIn(0L, it.durationUs.coerceAtLeast(0L)) }
            ?: overlayFallbackPtsUs.coerceAtLeast(0L)
    return ExportFrameRenderParams(
        clipTransform = primaryClip?.transform ?: TransformBlock(),
        activeClipId = primaryClip?.clipId ?: "",
        clipLocalPtsUs = clipLocalPtsUs,
        polygons = composition.polygons,
        overlayClipTransform = overlayClip?.transform ?: TransformBlock(),
        overlayClipId = overlayClip?.clipId ?: "",
        overlayClipLocalPtsUs = overlayLocalPtsUs,
    )
}

/** Alpha-capable offscreen formats (the engine-render mirror of the UI export format). */
enum class OffscreenAlphaFormat {
    NONE,
    IMAGE_SEQUENCE_PNG,
    IMAGE_SEQUENCE_WEBP,
}

/**
 * True when an opaque bottom video layer covers [timelineUs]; a graphic/title/3D-only
 * frame must keep RGBA transparency instead of being cleared to opaque black.
 */
fun hasOpaqueBottomVideoLayer(
    composition: CompositionGraph,
    timelineUs: Long,
): Boolean =
    composition.clips.values.any { clip ->
        clip.trackId.equals("V1", ignoreCase = true) &&
            (clip.payload is VideoClipPayload || clip.assetId != null) &&
            timelineUs in clip.timelineInUs until (clip.timelineInUs + clip.durationUs.coerceAtLeast(0L))
    }

/**
 * A5 transparent-background clear policy: PNG/WebP image sequences clear to
 * (0, 0, 0, 0) when no opaque bottom video layer covers [timelineUs]; every other
 * format (GIF/MP4) keeps the opaque black clear.
 */
fun resolveTransparentBackground(
    format: OffscreenAlphaFormat,
    composition: CompositionGraph,
    timelineUs: Long,
): Boolean = format != OffscreenAlphaFormat.NONE && !hasOpaqueBottomVideoLayer(composition, timelineUs)
