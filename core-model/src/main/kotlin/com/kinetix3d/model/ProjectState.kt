/*
 * Kinetix3D Studio — core-model
 * Immutable project state: clips are Nodes, every clip owns a NodeGraph that powers
 * both the linear Effects Rack and the free-form Node Studio.
 *
 * Every type in this file is @Serializable so ProjectState (and mutations carrying
 * clip/track/graph payloads) round-trips through the WAL and .kproj files.
 */

package com.kinetix3d.model

import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.serialization.Serializable

private fun Vec2.isFinite(): Boolean = x.isFinite() && y.isFinite()

private fun Vec3.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

private fun Quaternion.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite() && w.isFinite()

private fun Color4f.isFinite(): Boolean = r.isFinite() && g.isFinite() && b.isFinite() && a.isFinite()

private fun KeyframeCurve<Float>.allValuesFinite(): Boolean = keyframes.all { it.value.isFinite() }

// ---------------------------------------------------------------------------
// Composition settings & color
// ---------------------------------------------------------------------------

@Serializable
enum class ColorPrimaries {
    REC709,
    REC2020,

    /** ACES 2065-1 archival primaries (AP0). */
    ACES_AP0,

    /** ACEScg working-space primaries (AP1). */
    ACES_AP1,
}

@Serializable
enum class TransferFunction { REC709, HLG, PQ, LINEAR }

/** Linear working space used between the Input IDT and Output ODT. */
@Serializable
enum class WorkingColorSpace {
    /** ACEScg (AP1) linear; the default for wide-gamut/HDR sources. */
    ACESCG,

    /** Linear sRGB; the explicit opt-out for SDR-only projects. */
    LINEAR_SRGB,
}

@Serializable
data class ColorSpaceSpec(
    val primaries: ColorPrimaries = ColorPrimaries.REC709,
    val transfer: TransferFunction = TransferFunction.REC709,
)

@Serializable
data class CompSettings(
    val width: Int,
    val height: Int,
    val fps: Double,
    val colorSpace: ColorSpaceSpec = ColorSpaceSpec(),
    val bitDepth: Int = 8,
    val workingSpace: WorkingColorSpace = WorkingColorSpace.ACESCG,
) {
    init {
        require(width > 0 && height > 0) { "Composition dimensions must be positive" }
        require(fps.isFinite() && fps > 0.0) { "Frame rate must be finite and positive: $fps" }
        require(bitDepth == 8 || bitDepth == 10 || bitDepth == 16) { "Unsupported bit depth: $bitDepth" }
    }
}

// ---------------------------------------------------------------------------
// Transform / blending
// ---------------------------------------------------------------------------

/** How [ClipTransformKernel] samples outside `[0, 1]^2` after inverse-UV transform. */
@Serializable
enum class TransformEdgeMode {
    /** Premultiplied transparent black `vec4(0, 0, 0, 0)` (PiP / overlay safe). */
    TRANSPARENT,

    /** Clamp UV to edge pixels. */
    CLAMP,

    /** Mirrored repeat (AMV / whip-pan motion-tile workflow). */
    MIRROR,

    /** Tiled wrap repeat. */
    REPEAT,
}

@Serializable
data class TransformBlock(
    val position: Vec3 = Vec3.ZERO,
    val anchor: Vec3 = Vec3.ZERO,
    val rotation: Quaternion = Quaternion.IDENTITY,
    val scale: Vec3 = Vec3.ONE,
    val skewDegrees: Vec2 = Vec2.ZERO,
    val bend: Float = 0f,
    /** Clip opacity in `[0f, 1f]`. */
    val opacity: Float = 1f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val edgeMode: TransformEdgeMode = TransformEdgeMode.TRANSPARENT,
    /**
     * Canonical per-channel float keyframe curves keyed by:
     * `"posX"`, `"posY"`, `"scaleX"`, `"scaleY"`, `"rotationDeg"`,
     * `"anchorX"`, `"anchorY"`, `"opacity"`.
     */
    val curves: Map<String, KeyframeCurve<Float>> = emptyMap(),
) {
    init {
        require(position.isFinite()) { "Transform position must be finite: $position" }
        require(anchor.isFinite()) { "Transform anchor must be finite: $anchor" }
        require(rotation.isFinite()) { "Transform rotation must be finite: $rotation" }
        require(scale.isFinite()) { "Transform scale must be finite: $scale" }
        require(skewDegrees.isFinite()) { "Transform skewDegrees must be finite: $skewDegrees" }
        require(bend.isFinite()) { "Transform bend must be finite: $bend" }
        require(opacity.isFinite() && opacity in 0f..1f) { "Transform opacity must be in 0..1: $opacity" }
        require(curves.keys.all { it.isNotBlank() }) { "Transform curve keys must not be blank" }
        require(curves.values.all { it.allValuesFinite() }) { "Transform curve keyframes must be finite" }
    }

    val isAnimated: Boolean
        get() = curves.values.any { !it.isEmpty }

    /** True when all spatial, opacity, flip, edge-mode, and curve fields are at default identity. */
    fun isIdentity(eps: Float = 1e-4f): Boolean =
        kotlin.math.abs(position.x) <= eps &&
            kotlin.math.abs(position.y) <= eps &&
            kotlin.math.abs(position.z) <= eps &&
            kotlin.math.abs(anchor.x) <= eps &&
            kotlin.math.abs(anchor.y) <= eps &&
            kotlin.math.abs(anchor.z) <= eps &&
            kotlin.math.abs(rotation.x) <= eps &&
            kotlin.math.abs(rotation.y) <= eps &&
            kotlin.math.abs(rotation.z) <= eps &&
            kotlin.math.abs(rotation.w - 1f) <= eps &&
            kotlin.math.abs(scale.x - 1f) <= eps &&
            kotlin.math.abs(scale.y - 1f) <= eps &&
            kotlin.math.abs(scale.z - 1f) <= eps &&
            kotlin.math.abs(skewDegrees.x) <= eps &&
            kotlin.math.abs(skewDegrees.y) <= eps &&
            kotlin.math.abs(bend) <= eps &&
            kotlin.math.abs(opacity - 1f) <= eps &&
            !flipH &&
            !flipV &&
            edgeMode == TransformEdgeMode.TRANSPARENT &&
            !isAnimated
}

/**
 * The 28-mode layer algebra from Refined Features §4.2 (Porter-Duff Normal and
 * Dissolve plus the 26 separable modes). [ADD] is retained as the historical
 * name for Linear Dodge and is exactly equivalent to [LINEAR_DODGE].
 */
@Serializable
enum class BlendMode {
    NORMAL,
    DISSOLVE,
    DARKEN,
    MULTIPLY,
    COLOR_BURN,
    LINEAR_BURN,
    DARKER_COLOR,
    LIGHTEN,
    SCREEN,
    COLOR_DODGE,
    LINEAR_DODGE,

    /** Alias of [LINEAR_DODGE] (Linear Dodge (Add)). */
    ADD,
    LIGHTER_COLOR,
    OVERLAY,
    SOFT_LIGHT,
    HARD_LIGHT,
    VIVID_LIGHT,
    LINEAR_LIGHT,
    PIN_LIGHT,
    HARD_MIX,
    DIFFERENCE,
    EXCLUSION,
    SUBTRACT,
    DIVIDE,
    HUE,
    SATURATION,
    COLOR,
    LUMINOSITY,
    ;

    /** Collapses the legacy [ADD] alias onto its spec name [LINEAR_DODGE]. */
    fun canonical(): BlendMode = if (this == ADD) LINEAR_DODGE else this
}

@Serializable
enum class MatteMode {
    NONE,
    ALPHA,
    ALPHA_INVERTED,
    LUMA,
    LUMA_INVERTED,
}

// ---------------------------------------------------------------------------
// Time remapping — deliberately OUTSIDE the node graph so the decoder
// scheduler never evaluates a graph to know when to pull a frame.
// ---------------------------------------------------------------------------

@Serializable
sealed interface TimeRemapSpec {
    /** 1.0 = real time, 2.0 = 2× speed, 0.5 = half speed. Reverse uses [ClipNode.reversed]. */
    @Serializable
    data class ConstantRate(
        val rate: Float,
    ) : TimeRemapSpec {
        init {
            require(rate.isFinite() && rate > 0f) {
                "ConstantRate must be finite and positive; use ClipNode.reversed for reverse playback"
            }
        }
    }

    /** Bezier velocity ramp; integral consumed by SpeedRampIntegrator (:core-evaluator). */
    @Serializable
    data class VelocityBezierCurve(
        val curve: KeyframeCurve<Float>,
    ) : TimeRemapSpec {
        init {
            require(curve.allValuesFinite()) { "VelocityBezierCurve keyframes must be finite" }
        }
    }
}

// ---------------------------------------------------------------------------
// Clip payloads — sealed polymorphism replaces a bag of nullable fields.
// ---------------------------------------------------------------------------

@Serializable
sealed interface ClipPayload

@Serializable
data object VideoClipPayload : ClipPayload

@Serializable
data object AudioClipPayload : ClipPayload

@Serializable
enum class TextAlignment { LEFT, CENTER, RIGHT }

/** Unit granularity for per-character/word/line kinetic text animation. */
@Serializable
enum class TextRangeMode { CHARACTER, WORD, LINE }

@Serializable
data class TextSource(
    val text: String,
    val fontAssetId: String? = null,
    val alignment: TextAlignment = TextAlignment.CENTER,
    val fontSizeSp: Float = 48f,
    val fontFamily: String = "sans-serif",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val letterSpacingEm: Float = 0f,
    val lineHeightMultiplier: Float = 1.2f,
    val fillColor: Color4f = Color4f.WHITE,
    val strokeColor: Color4f = Color4f.BLACK,
    val strokeWidthPx: Float = 0f,
    val shadowColor: Color4f = Color4f(0f, 0f, 0f, 0.65f),
    val shadowOffset: Vec2 = Vec2.ZERO,
    val shadowBlurPx: Float = 0f,
    val backgroundColor: Color4f? = null,
    val backgroundPaddingPx: Float = 12f,
    val backgroundCornerRadiusPx: Float = 8f,
    val rangeMode: TextRangeMode = TextRangeMode.CHARACTER,
    val rangeStart: Float = 0f,
    val rangeEnd: Float = 1f,
) {
    init {
        require(fontSizeSp.isFinite() && fontSizeSp > 0f) { "fontSizeSp must be finite and positive: $fontSizeSp" }
        require(letterSpacingEm.isFinite()) { "letterSpacingEm must be finite: $letterSpacingEm" }
        require(lineHeightMultiplier.isFinite() && lineHeightMultiplier > 0f) {
            "lineHeightMultiplier must be finite and positive: $lineHeightMultiplier"
        }
        require(fillColor.isFinite()) { "fillColor must be finite: $fillColor" }
        require(strokeColor.isFinite()) { "strokeColor must be finite: $strokeColor" }
        require(
            strokeWidthPx.isFinite() && strokeWidthPx >= 0f,
        ) { "strokeWidthPx must be non-negative: $strokeWidthPx" }
        require(shadowColor.isFinite()) { "shadowColor must be finite: $shadowColor" }
        require(shadowOffset.isFinite()) { "shadowOffset must be finite: $shadowOffset" }
        require(shadowBlurPx.isFinite() && shadowBlurPx >= 0f) { "shadowBlurPx must be non-negative: $shadowBlurPx" }
        require(backgroundColor == null || backgroundColor.isFinite()) {
            "backgroundColor must be finite: $backgroundColor"
        }
        require(backgroundPaddingPx.isFinite() && backgroundPaddingPx >= 0f) {
            "backgroundPaddingPx must be non-negative: $backgroundPaddingPx"
        }
        require(backgroundCornerRadiusPx.isFinite() && backgroundCornerRadiusPx >= 0f) {
            "backgroundCornerRadiusPx must be non-negative: $backgroundCornerRadiusPx"
        }
        require(rangeStart.isFinite() && rangeStart in 0f..1f) {
            "rangeStart must be finite and in 0..1: $rangeStart"
        }
        require(rangeEnd.isFinite() && rangeEnd in 0f..1f) {
            "rangeEnd must be finite and in 0..1: $rangeEnd"
        }
        require(rangeStart <= rangeEnd) {
            "rangeStart ($rangeStart) must be <= rangeEnd ($rangeEnd)"
        }
    }
}

@Serializable
data class TextClipPayload(
    val textSource: TextSource,
) : ClipPayload

@Serializable
data class PolygonClipPayload(
    val polygonId: String,
) : ClipPayload

@Serializable
data class NullRigClipPayload(
    val is3D: Boolean = false,
) : ClipPayload

@Serializable
data class PreCompClipPayload(
    val targetCompId: String,
    val collapseTransformations: Boolean = false,
) : ClipPayload

/**
 * Persistent 3-band EQ + optional dynamics strip shared by track buses and composition master bus.
 * Holds gain, pan, EQ, high-pass, and compressor parameters only; track mute/solo state lives
 * canonically on [TrackNode.isMuted] and [TrackNode.isSolo] so audio mixing and export read
 * `track.isMuted` / `track.isSolo` directly without dual-field drift.
 */
@Serializable
data class AudioBusSpec(
    /** Bus gain in dB (`-96f..+12f`; `<= -96f` treated as silence). */
    val volumeDb: Float = 0f,
    /** Stereo balance/pan (`-1f` full left .. `0f` center .. `+1f` full right). */
    val pan: Float = 0f,
    val eqLowDb: Float = 0f,
    val eqMidDb: Float = 0f,
    val eqHighDb: Float = 0f,
    val highPassEnabled: Boolean = false,
    val compressorEnabled: Boolean = false,
    val compressorThresholdDb: Float = -12f,
    val compressorRatio: Float = 4f,
) {
    init {
        require(volumeDb.isFinite() && volumeDb in -96f..12f) { "volumeDb must be in -96..12: $volumeDb" }
        require(pan.isFinite() && pan in -1f..1f) { "pan must be in -1..1: $pan" }
        require(eqLowDb.isFinite() && eqLowDb in -24f..24f) { "eqLowDb must be in -24..24: $eqLowDb" }
        require(eqMidDb.isFinite() && eqMidDb in -24f..24f) { "eqMidDb must be in -24..24: $eqMidDb" }
        require(eqHighDb.isFinite() && eqHighDb in -24f..24f) { "eqHighDb must be in -24..24: $eqHighDb" }
        require(compressorThresholdDb.isFinite() && compressorThresholdDb in -60f..0f) {
            "compressorThresholdDb must be in -60..0: $compressorThresholdDb"
        }
        require(compressorRatio.isFinite() && compressorRatio in 1f..20f) {
            "compressorRatio must be in 1..20: $compressorRatio"
        }
    }
}

/** Per-clip audio mixing & envelope state (applies to both Audio clips and embedded Video audio). */
@Serializable
data class ClipAudioSpec(
    /** Clip gain in dB (`-96f..+12f`). */
    val volumeDb: Float = 0f,
    /** Stereo pan (`-1f` left .. `+1f` right). */
    val pan: Float = 0f,
    val fadeInUs: Long = 0L,
    val fadeOutUs: Long = 0L,
    val isMuted: Boolean = false,
    val volumeCurve: KeyframeCurve<Float>? = null,
    val panCurve: KeyframeCurve<Float>? = null,
) {
    init {
        require(volumeDb.isFinite() && volumeDb in -96f..12f) { "volumeDb must be in -96..12: $volumeDb" }
        require(pan.isFinite() && pan in -1f..1f) { "pan must be in -1..1: $pan" }
        require(fadeInUs >= 0L) { "fadeInUs must be non-negative: $fadeInUs" }
        require(fadeOutUs >= 0L) { "fadeOutUs must be non-negative: $fadeOutUs" }
        require(volumeCurve == null || volumeCurve.allValuesFinite()) {
            "volumeCurve keyframes must be finite"
        }
        require(panCurve == null || panCurve.allValuesFinite()) {
            "panCurve keyframes must be finite"
        }
    }
}

// ---------------------------------------------------------------------------
// Tracks & cut transitions
// ---------------------------------------------------------------------------

@Serializable
enum class TrackType { VIDEO, AUDIO, FOLDER }

@Serializable
enum class TrackHeight(
    val dp: Int,
) {
    DP_24(24),
    DP_48(48),
    DP_88(88),
}

@Serializable
data class TrackNode(
    val trackId: String,
    val type: TrackType,
    val parentFolderId: String? = null,
    val isShy: Boolean = false,
    val isMuted: Boolean = false,
    val isSolo: Boolean = false,
    val isLocked: Boolean = false,
    val heightMode: TrackHeight = TrackHeight.DP_48,
    /** Audio DSP rack id; null for video-only tracks. */
    val audioDspChainId: String? = null,
    val name: String = "",
    val audioBus: AudioBusSpec = AudioBusSpec(),
) {
    init {
        require(trackId.isNotBlank()) { "trackId must not be blank" }
        require(parentFolderId != trackId) { "Track cannot parent itself: $trackId" }
    }
}

/**
 * How a cut transition sources frames beyond a clip's trimmed handles
 * (Blueprint §3.2 / Refined Features §4.3):
 * * [OVERLAP_HANDLES] — use the real media beyond the in/out trim points.
 * * [RIPPLE_OVERLAP] — shorten/ripple the neighbours so no synthesized frames are needed.
 * * [SYNTHESIZE_MIRROR_TILE] — mirror/extend the edge frame.
 * * [SYNTHESIZE_OPTICAL_FLOW] — extrapolate edge motion with optical flow.
 */
@Serializable
enum class HandlePolicy {
    OVERLAP_HANDLES,
    RIPPLE_OVERLAP,
    SYNTHESIZE_MIRROR_TILE,
    SYNTHESIZE_OPTICAL_FLOW,
}

/**
 * One cut-point transition. Lives on the CompositionGraph, never on a ClipNode —
 * a transition belongs to the cut between two clips, not to either side of it.
 */
@Serializable
data class CutTransition(
    val transitionId: String,
    val outgoingClipId: String,
    val incomingClipId: String,
    val durationUs: Long,
    val alignment: Float = 0.5f,
    val handlePolicy: HandlePolicy = HandlePolicy.OVERLAP_HANDLES,
    val progressCurve: KeyframeCurve<Float> = KeyframeCurve.linear(),
    val nodeGraph: NodeGraph = NodeGraph(),
) {
    init {
        require(transitionId.isNotBlank()) { "transitionId must not be blank" }
        require(outgoingClipId.isNotBlank() && incomingClipId.isNotBlank()) { "Transition clip IDs must not be blank" }
        require(outgoingClipId != incomingClipId) { "Transition cannot link clip to itself: $outgoingClipId" }
        require(durationUs > 0L) { "Transition duration must be positive" }
        require(alignment.isFinite() && alignment in 0f..1f) { "Transition alignment must be finite and within 0..1" }
        require(progressCurve.allValuesFinite()) { "Transition progressCurve keyframes must be finite" }
    }
}

// ---------------------------------------------------------------------------
// Clips
// ---------------------------------------------------------------------------

@Serializable
data class ClipNode(
    val clipId: String,
    val trackId: String,
    val timelineInUs: Long,
    val timelineOutUs: Long,
    val sourceInUs: Long = 0L,
    val sourceOutUs: Long = timelineOutUs - timelineInUs,
    /** UUID v4/v7 key into ProjectState.mediaPool. */
    val assetId: String? = null,
    val payload: ClipPayload = VideoClipPayload,
    val timeRemap: TimeRemapSpec = TimeRemapSpec.ConstantRate(1f),
    /**
     * Reverse playback (Phase 3 Reverse Clip tool). Time-remap rates stay
     * positive; the decoder walks the source range from `sourceOutUs` backwards.
     */
    val reversed: Boolean = false,
    /** Set when this clip is nested inside a PreComp clip. */
    val parentClipId: String? = null,
    /** Links separated video (V1) and audio (A1) clips. */
    val linkGroupId: String? = null,
    val transform: TransformBlock = TransformBlock(),
    val nodeGraph: NodeGraph = NodeGraph(),
    val blendMode: BlendMode = BlendMode.NORMAL,
    val matteSourceClipId: String? = null,
    val matteMode: MatteMode = MatteMode.NONE,
    val audio: ClipAudioSpec = ClipAudioSpec(),
) {
    init {
        require(clipId.isNotBlank()) { "clipId must not be blank" }
        require(trackId.isNotBlank()) { "trackId must not be blank" }
        require(timelineInUs >= 0L) { "timelineInUs must be non-negative: $timelineInUs" }
        require(timelineOutUs > timelineInUs) { "Clip timeline range must be non-empty" }
        require(sourceInUs >= 0L) { "sourceInUs must be non-negative: $sourceInUs" }
        require(sourceOutUs >= sourceInUs) { "Clip source range must not be inverted" }
        require(parentClipId != clipId) { "Clip cannot parent itself: $clipId" }
        require(matteSourceClipId != clipId) { "Clip cannot matte itself: $clipId" }
    }

    val durationUs: Long get() = timelineOutUs - timelineInUs

    /**
     * Read-only shorthands delegating to [audio]. Because these are computed getters
     * (zero duplicate serialized fields), update clip audio via [withAudio] or
     * `copy(audio = audio.copy(...))` rather than passing these names to `ClipNode.copy`.
     */
    val volumeDb: Float get() = audio.volumeDb
    val pan: Float get() = audio.pan
    val fadeInUs: Long get() = audio.fadeInUs
    val fadeOutUs: Long get() = audio.fadeOutUs
    val isMuted: Boolean get() = audio.isMuted

    /** Returns a copy of this clip with [audio] transformed by [block]. */
    fun withAudio(block: ClipAudioSpec.() -> ClipAudioSpec): ClipNode = copy(audio = audio.block())
}

// ---------------------------------------------------------------------------
// Media pool
// ---------------------------------------------------------------------------

@Serializable
enum class AssetKind { VIDEO, AUDIO, IMAGE, FONT, MODEL, OTHER }

@Serializable
enum class ColorStandard { UNKNOWN, BT601, BT709, BT2020 }

@Serializable
enum class ColorTransfer { UNKNOWN, SDR, HLG, PQ, LINEAR }

@Serializable
enum class ColorRange { UNKNOWN, LIMITED, FULL }

/**
 * Immutable media-pool entry. [uri] is always a plain [String] — never
 * android.net.Uri — so this module stays 100% JVM-clean.
 */
const val DEFAULT_MEDIA_BIN: String = "default"

@Serializable
data class MediaAssetDescriptor(
    val assetId: String,
    val uri: String,
    val mimeType: String,
    val sizeBytes: Long,
    val kind: AssetKind,
    /** Heuristic re-link fingerprint (positioned head/mid/tail reads), never a content hash. */
    val fastFingerprint: String? = null,
    val durationUs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val colorStandard: ColorStandard = ColorStandard.UNKNOWN,
    val colorTransfer: ColorTransfer = ColorTransfer.UNKNOWN,
    val colorRange: ColorRange = ColorRange.UNKNOWN,
    val proxyUri: String? = null,
    /** Media-pool bin; [DEFAULT_MEDIA_BIN] when unassigned. */
    val binId: String = DEFAULT_MEDIA_BIN,
    /** Free-form tags used to filter the pool. */
    val tags: List<String> = emptyList(),
    /** Original display name (e.g. "beach.mp4"); empty falls back to the URI. */
    val name: String = "",
) {
    init {
        require(assetId.isNotBlank()) { "assetId must not be blank" }
        require(sizeBytes >= 0L) { "sizeBytes must be non-negative: $sizeBytes" }
        require(durationUs >= 0L) { "durationUs must be non-negative: $durationUs" }
        require(width >= 0 && height >= 0) { "Asset dimensions must be non-negative: ${width}x$height" }
    }
}

/** Human-readable asset name: the imported name, else the URI's file name. */
fun MediaAssetDescriptor.displayName(): String =
    name.ifBlank {
        uri.substringAfterLast('/').substringAfterLast('\\').ifBlank { assetId }
    }

// ---------------------------------------------------------------------------
// Composition & project
// ---------------------------------------------------------------------------

@Serializable
data class CompositionGraph(
    val compositionId: String,
    val name: String,
    val settings: CompSettings,
    @Serializable(with = PersistentMapSerializer::class)
    val clips: PersistentMap<String, ClipNode> = persistentMapOf(),
    @Serializable(with = PersistentListSerializer::class)
    val tracks: PersistentList<TrackNode> = persistentListOf(),
    @Serializable(with = PersistentListSerializer::class)
    val transitions: PersistentList<CutTransition> = persistentListOf(),
    @Serializable(with = PersistentMapSerializer::class)
    val polygons: PersistentMap<String, PolygonShape> = persistentMapOf(),
    val masterAudio: AudioBusSpec = AudioBusSpec(),
    val workAreaInUs: Long? = null,
    val workAreaOutUs: Long? = null,
) {
    init {
        require(compositionId.isNotBlank()) { "compositionId must not be blank" }
        require(tracks.map { it.trackId }.distinct().size == tracks.size) {
            "Duplicate trackId in CompositionGraph '$compositionId'"
        }
        require(clips.all { (key, clip) -> key == clip.clipId }) {
            "Clip map keys must match ClipNode.clipId"
        }
        if (workAreaInUs != null) require(workAreaInUs >= 0L) { "workAreaInUs must be non-negative: $workAreaInUs" }
        if (workAreaOutUs != null) require(workAreaOutUs > 0L) { "workAreaOutUs must be positive: $workAreaOutUs" }
        if (workAreaInUs != null && workAreaOutUs != null) {
            require(workAreaOutUs > workAreaInUs) {
                "workAreaOutUs ($workAreaOutUs) must be greater than workAreaInUs ($workAreaInUs)"
            }
        }
    }

    /** Timeline duration = right-most clip edge (0 for an empty comp). */
    fun durationUs(): Long = clips.values.maxOfOrNull { it.timelineOutUs } ?: 0L

    fun trackById(trackId: String): TrackNode? = tracks.firstOrNull { it.trackId == trackId }

    /**
     * Pure referential integrity audit (non-throwing; empty list means clean).
     * Checks track/clip binding (including clips present when `tracks` is empty),
     * dangling parent/matte/folder/transition references, duplicate `transitionId`s,
     * and multi-hop parent/matte/folder cycles via DFS.
     */
    fun validateIntegrity(): List<String> {
        val errors = mutableListOf<String>()
        val trackByIdMap = tracks.associateBy { it.trackId }
        val trackIds = trackByIdMap.keys

        for (track in tracks) {
            val folderId = track.parentFolderId
            if (folderId != null && folderId !in trackIds) {
                errors += "Track '${track.trackId}' references unknown parentFolderId '$folderId'"
            }
        }
        detectCycles(
            ids = trackIds,
            nextId = { id -> trackByIdMap[id]?.parentFolderId },
            label = "Track parentFolderId",
            errors = errors,
        )

        for (clip in clips.values) {
            if (clip.trackId !in trackIds) {
                errors += "Clip '${clip.clipId}' references unknown track '${clip.trackId}'"
            }
            if (clip.parentClipId != null && clip.parentClipId !in clips) {
                errors += "Clip '${clip.clipId}' references unknown parentClipId '${clip.parentClipId}'"
            }
            if (clip.matteSourceClipId != null && clip.matteSourceClipId !in clips) {
                errors += "Clip '${clip.clipId}' references unknown matteSourceClipId '${clip.matteSourceClipId}'"
            }
        }
        detectCycles(
            ids = clips.keys,
            nextId = { id -> clips[id]?.parentClipId },
            label = "Clip parentClipId",
            errors = errors,
        )
        detectCycles(
            ids = clips.keys,
            nextId = { id -> clips[id]?.matteSourceClipId },
            label = "Clip matteSourceClipId",
            errors = errors,
        )

        val seenTransitionIds = HashSet<String>(transitions.size)
        for (t in transitions) {
            if (!seenTransitionIds.add(t.transitionId)) {
                errors += "Duplicate transitionId '${t.transitionId}' in CompositionGraph '$compositionId'"
            }
            if (t.outgoingClipId !in clips || t.incomingClipId !in clips) {
                errors += "Transition '${t.transitionId}' references missing clip(s)"
            }
        }
        return errors
    }

    private fun detectCycles(
        ids: Set<String>,
        nextId: (String) -> String?,
        label: String,
        errors: MutableList<String>,
    ) {
        val visited = HashSet<String>(ids.size)
        for (start in ids) {
            if (start in visited) continue
            val path = LinkedHashSet<String>()
            var curr: String? = start
            while (curr != null && curr in ids) {
                if (!path.add(curr)) {
                    errors += "$label cycle detected involving '$curr'"
                    break
                }
                if (curr in visited) break
                curr = nextId(curr)
            }
            visited.addAll(path)
        }
    }
}

@Serializable
data class TimelineMarker(
    val markerId: String,
    val ptsUs: Long,
    val label: String = "",
) {
    init {
        require(markerId.isNotBlank()) { "markerId must not be blank" }
        require(ptsUs >= 0L) { "TimelineMarker ptsUs must be non-negative: $ptsUs" }
    }
}

@Serializable
data class ProjectState(
    val projectId: String,
    val settings: CompSettings,
    @Serializable(with = PersistentMapSerializer::class)
    val compositions: PersistentMap<String, CompositionGraph>,
    val activeCompId: String,
    @Serializable(with = PersistentMapSerializer::class)
    val mediaPool: PersistentMap<String, MediaAssetDescriptor> = persistentMapOf(),
    @Serializable(with = PersistentListSerializer::class)
    val markers: PersistentList<TimelineMarker> = persistentListOf(),
) {
    init {
        require(projectId.isNotBlank()) { "projectId must not be blank" }
        require(compositions.all { (key, comp) -> key == comp.compositionId }) {
            "Composition map keys must match CompositionGraph.compositionId"
        }
        require(activeCompId in compositions) { "activeCompId '$activeCompId' is not in compositions" }
    }

    fun activeComposition(): CompositionGraph = compositions.getValue(activeCompId)
}
