/*
 * Kinetix3D Studio — ui-studio
 * Phase 2 timeline surface: tracks, clips, ruler, playhead and transport.
 * Phone-first: clip edges use a 24dp hit target (4dp visual handle); trim is a
 * coarse horizontal drag, never a precision-only control.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.PolygonClipPayload
import com.kinetix3d.model.PreCompClipPayload
import com.kinetix3d.model.TextClipPayload
import com.kinetix3d.model.TimelineMarker
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.VideoClipPayload
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.KinetixAmber
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.KinetixTimecodeStyle
import com.kinetix3d.ui.theme.ObsidianElevated
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianIconButton
import com.kinetix3d.ui.theme.StudioIcons
import kotlinx.coroutines.flow.collect
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val TimelineBackground = Color(0xFF090B0E)
private val TimelineTrack = Color(0xFF11151D)
private val TimelineTrackAlt = Color(0xFF0D1016)
private val TimelineGrid = Color(0xFF1E2430)
private val TimelineText = Color(0xFFF1F5F9)
private val TimelineMuted = Color(0xFF94A3B8)
private val TimelineAccent = Color(0xFF22D3EE)
private val TimelineAudioBadge = Color(0xFF10B981)
private val ClipColors =
    listOf(
        Color(0xFF1E3A5F), // primary video
        Color(0xFF4A2B1D), // b-roll
        Color(0xFF312659), // overlay
        Color(0xFF194338), // audio
    )

data class TimelineClipUi(
    val id: String,
    val label: String,
    val startUs: Long,
    val durationUs: Long,
    val color: Color,
    val isVideo: Boolean = false,
    val sourceInUs: Long = 0L,
    val assetId: String? = null,
)

data class TimelineTrackUi(
    val name: String,
    val type: String,
    val clips: List<TimelineClipUi>,
)

data class TimelineProjectUi(
    val name: String,
    val durationUs: Long,
    val tracks: List<TimelineTrackUi>,
    val fps: Double = 60.0,
)

fun demoTimelineProject(): TimelineProjectUi {
    val second = 1_000_000L
    return TimelineProjectUi(
        name = "Demo Edit",
        durationUs = 24 * second,
        fps = 60.0,
        tracks =
            listOf(
                TimelineTrackUi(
                    name = "V2",
                    type = "VIDEO",
                    clips =
                        listOf(
                            TimelineClipUi("v2a", "Title", 2 * second, 4 * second, ClipColors[2]),
                            TimelineClipUi("v2b", "Logo", 14 * second, 5 * second, ClipColors[2]),
                        ),
                ),
                TimelineTrackUi(
                    name = "V1",
                    type = "VIDEO",
                    clips =
                        listOf(
                            TimelineClipUi("v1a", "Winter Olympics", 0L, 8 * second, ClipColors[0], isVideo = true),
                            TimelineClipUi("v1b", "B-Roll", 8 * second, 6 * second, ClipColors[1], isVideo = true),
                            TimelineClipUi("v1c", "Interview", 14 * second, 10 * second, ClipColors[0], isVideo = true),
                        ),
                ),
                TimelineTrackUi(
                    name = "A1",
                    type = "AUDIO",
                    clips =
                        listOf(
                            TimelineClipUi("a1a", "Music Bed", 0L, 24 * second, ClipColors[3]),
                        ),
                ),
            ),
    )
}

fun CompositionGraph.toTimelineProjectUi(mediaNames: Map<String, String> = emptyMap()): TimelineProjectUi {
    val duration = durationUs().coerceAtLeast(1_000_000L)
    val tracksUi =
        tracks.mapIndexed { index, track ->
            val clipsUi =
                clips.values
                    .filter { it.trackId == track.trackId }
                    .sortedBy { it.timelineInUs }
                    .map { clip ->
                        TimelineClipUi(
                            id = clip.clipId,
                            label = clipLabel(clip, mediaNames),
                            startUs = clip.timelineInUs,
                            durationUs = clip.durationUs,
                            color = ClipColors[index % ClipColors.size],
                            isVideo = clip.payload is VideoClipPayload,
                            sourceInUs = clip.sourceInUs,
                            assetId = clip.assetId,
                        )
                    }
            TimelineTrackUi(
                name = track.trackId,
                type = track.type.name,
                clips = clipsUi,
            )
        }
    return TimelineProjectUi(
        name = name,
        durationUs = duration,
        tracks = tracksUi,
        fps = settings.fps,
    )
}

private fun clipLabel(
    clip: ClipNode,
    mediaNames: Map<String, String>,
): String =
    when (val payload = clip.payload) {
        is TextClipPayload -> payload.textSource.text
        is PolygonClipPayload -> payload.polygonId
        is PreCompClipPayload -> payload.targetCompId
        else -> clip.assetId?.let { mediaNames[it] ?: it } ?: clip.clipId
    }

@Composable
fun TimelinePanel(
    project: TimelineProjectUi,
    playheadUsProvider: () -> Long = { 0L },
    inPointUs: Long = 0L,
    outPointUs: Long = 0L,
    onPlayheadChange: (Long) -> Unit,
    isPlaying: Boolean,
    onPlayingChange: (Boolean) -> Unit,
    muted: Boolean = false,
    onMutedChange: (Boolean) -> Unit = {},
    /** Audio-master clock: returns the current audio playhead, or null to use the wall clock. */
    audioPositionUs: (() -> Long?)? = null,
    selectedClipId: String? = null,
    onSelectClip: (String?) -> Unit = {},
    onTrimClip: (String, Long, Long) -> Unit = { _, _, _ -> },
    onTrimStart: () -> Unit = {},
    onTrimEnd: () -> Unit = {},
    onRippleTrimClip: (String, Long) -> Unit = { _, _ -> },
    onSlipClip: (String, Long) -> Unit = { _, _ -> },
    onSlideClip: (String, Long) -> Unit = { _, _ -> },
    onSplitClip: (String) -> Unit = {},
    onDeleteClip: (String) -> Unit = {},
    onDetachAudio: (String) -> Unit = {},
    // TASK-009A §1.4: unified "Extract Audio" pill (real extraction, not metadata detach).
    onExtractAudio: ((String) -> Unit)? = null,
    isExtractingAudio: Boolean = false,
    canExtractAudio: Boolean = true,
    hasExtractedAudioForSelection: Boolean = false,
    // TASK-009A §2.3: contextual per-clip FX copy/paste.
    onCopyFx: ((String) -> Unit)? = null,
    onPasteFx: ((String) -> Unit)? = null,
    canCopyFx: Boolean = true,
    copiedFxSummary: String? = null,
    onMoveClipStart: (String) -> Unit = {},
    onMoveClip: (String, Long) -> Unit = { _, _ -> },
    onMoveClipEnd: (String, Long) -> Unit = { _, _ -> },
    thumbnails: Map<String, ImageBitmap> = emptyMap(),
    waveforms: Map<String, FloatArray> = emptyMap(),
    markers: List<TimelineMarker> = emptyList(),
    compactChrome: Boolean = false,
    minTouchTarget: Dp = 44.dp,
    focusMode: StudioFocusMode = StudioFocusMode.BALANCED,
    onToggleFocusMode: () -> Unit = {},
    beatMarkersUs: List<Long> = emptyList(),
    beatSnapEnabled: Boolean = false,
    /** TASK-008A §3: contextual deck openers for the selected clip (null = hidden). */
    onOpenTransform: (() -> Unit)? = null,
    onOpenCurve: (() -> Unit)? = null,
    onOpenMask: (() -> Unit)? = null,
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
    /** TASK-008A §4: appends a V<n>/A<n> track (null = +V/+A buttons hidden). */
    onAddTrack: ((TrackType) -> Unit)? = null,
    rippleMode: Boolean = false,
    onToggleRippleMode: (() -> Unit)? = null,
    syncLock: Boolean = false,
    onToggleSyncLock: (() -> Unit)? = null,
    // TASK-008E §3.1: scrub lifecycle. Default pauses active playback on first touch.
    onScrubStart: () -> Unit = { if (isPlaying) onPlayingChange(false) },
    onScrubEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var pxPerSecond by remember { mutableFloatStateOf(72f) }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val horizontalScrollState = rememberScrollState()
    val trackVerticalScrollState = rememberScrollState()
    val transportScrollState = rememberScrollState()
    // PlaybackClock + playback tick are hoisted to KinetixStudioApp; this panel keeps
    // only a lightweight auto-scroll-only effect (no PlaybackClock ownership, KinetixRecomp == 0).
    val currentOnPlayheadChange by rememberUpdatedState(onPlayheadChange)
    val currentPlayheadUsProvider by rememberUpdatedState(playheadUsProvider)
    val durationUs = project.durationUs.coerceAtLeast(1_000_000L)
    val stickyRulerDurationUs = project.durationUs.coerceAtLeast(1_000_000L)
    val stickyRulerTickStyle = remember { TextStyle(color = TimelineMuted, fontSize = 8.sp) }
    val stickyRulerTickLayouts =
        remember(stickyRulerDurationUs, textMeasurer, stickyRulerTickStyle) {
            val totalSeconds = (stickyRulerDurationUs / 1_000_000L).toInt().coerceAtLeast(1)
            buildMap {
                for (second in 0..totalSeconds step 5) {
                    put(second, textMeasurer.measure(text = "${second}s", style = stickyRulerTickStyle))
                }
            }
        }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    val timelineWidth = ((durationUs / 1_000_000f) * pxPerSecond).dp
    val timelineWidthPx = with(density) { timelineWidth.toPx() }
    val currentTimelineWidthPx by rememberUpdatedState(timelineWidthPx)
    val currentDurationUs by rememberUpdatedState(durationUs)
    val currentViewportWidthPx by rememberUpdatedState(viewportWidthPx)
    val currentMarkers by rememberUpdatedState(markers)
    val recompCount = remember { intArrayOf(0) }
    SideEffect {
        recompCount[0]++
        android.util.Log.d("KinetixRecomp", "scope=TimelinePanel count=${recompCount[0]}")
    }
    val trackHeight = if (compactChrome) 40.dp else 44.dp
    // TASK-008E §3.1: 36.dp visual ruler (32.dp compact) inside a 48.dp hit band.
    val rulerHeight = if (compactChrome) 32.dp else 36.dp
    val rulerTouchHeight = 48.dp
    val headerWidth = if (compactChrome) 56.dp else 76.dp
    val selectedClip =
        project.tracks
            .asSequence()
            .flatMap { it.clips.asSequence() }
            .firstOrNull { it.id == selectedClipId }
    // TASK-008E §3.2.5: gesture-end telemetry (V1 clip start moves only on clip moves).
    val v1InUsProvider: () -> Long = {
        project.tracks
            .firstOrNull { it.name == "V1" || it.type == TrackType.VIDEO.name }
            ?.clips
            ?.firstOrNull()
            ?.startUs ?: 0L
    }
    val currentV1InUsProvider by rememberUpdatedState(v1InUsProvider)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val capHalfPx = with(density) { 24.dp.toPx() }
    val timelineCanvasWidth =
        with(density) {
            computeTimelineCanvasWidthDp(
                timelineWidthDp = timelineWidth.value,
                viewportWidthDp = viewportWidthPx / density.density,
            ).dp
        }

    /**
     * TASK-008E §3.1: single unified awaitEachGesture scrub handler shared by the
     * 48.dp ruler hit band and the unclipped 48.dp playhead cap. Immediate seek on
     * down (zero slop delay), continuous clamped drag, gentle 10% edge auto-scroll
     * and one gesture-end log line. [relativeToCap] switches x mapping to a stable
     * delta from the drag origin so the moving cap can never feed back into itself.
     */
    fun Modifier.timelineScrubInput(relativeToCap: Boolean): Modifier =
        pointerInput(timelineWidthPx, durationUs) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                currentOnScrubStart()
                val startUs = currentPlayheadUsProvider().coerceIn(0L, currentDurationUs)
                var lastUs = startUs
                var accumulatedPx = 0f

                fun seekTo(position: Offset) {
                    val us =
                        if (relativeToCap) {
                            (startUs + (accumulatedPx / currentTimelineWidthPx * currentDurationUs).toLong())
                        } else {
                            xToUs(position.x + horizontalScrollState.value, currentTimelineWidthPx, currentDurationUs)
                        }.coerceIn(0L, currentDurationUs)
                    lastUs = us
                    currentOnPlayheadChange(us)
                }
                val marker =
                    if (relativeToCap) {
                        null
                    } else {
                        hitTestMarker(
                            x = down.position.x + horizontalScrollState.value,
                            y = down.position.y,
                            markers = currentMarkers,
                            widthPx = currentTimelineWidthPx,
                            rulerPx = with(density) { rulerHeight.toPx() },
                            durationUs = currentDurationUs,
                            hitPx = with(density) { MARKER_HIT_DP.dp.toPx() },
                        )
                    }
                if (marker != null) {
                    lastUs = marker.ptsUs
                    currentOnPlayheadChange(marker.ptsUs)
                } else {
                    seekTo(down.position)
                }
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    change.consume()
                    accumulatedPx += change.positionChange().x
                    seekTo(change.position)
                    if (!relativeToCap) {
                        val vp = currentViewportWidthPx
                        if (vp > 0f) {
                            val edge = vp * 0.1f
                            val delta =
                                when {
                                    change.position.x < edge -> -(edge - change.position.x).coerceAtLeast(8f)
                                    change.position.x > vp - edge -> (change.position.x - (vp - edge)).coerceAtLeast(8f)
                                    else -> 0f
                                }
                            if (delta != 0f) horizontalScrollState.dispatchRawDelta(delta)
                        }
                    }
                }
                currentOnScrubEnd()
                android.util.Log.d(
                    "KinetixTimeline",
                    "gesture=scrub playheadUs=$lastUs scrollPx=${horizontalScrollState.value} " +
                        "v1InUs=${currentV1InUsProvider()}",
                )
            }
        }

    // TASK-008E §3.2.5: exactly one log line per scroll settle (true -> false).
    LaunchedEffect(Unit) {
        var wasScrolling = false
        snapshotFlow { horizontalScrollState.isScrollInProgress }.collect { scrolling ->
            if (wasScrolling && !scrolling) {
                android.util.Log.d(
                    "KinetixTimeline",
                    "gesture=scroll playheadUs=${currentPlayheadUsProvider()} " +
                        "scrollPx=${horizontalScrollState.value} v1InUs=${currentV1InUsProvider()}",
                )
            }
            wasScrolling = scrolling
        }
    }

    // Lightweight auto-scroll-only effect; reads current playhead without owning PlaybackClock.
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (isPlaying) {
            var scrollTarget = -1
            withFrameNanos {
                val nextPts = currentPlayheadUsProvider()
                val durUs = currentDurationUs
                val tlWidthPx = currentTimelineWidthPx
                val vpWidthPx = currentViewportWidthPx.coerceAtLeast(1f)
                val playheadPx = (nextPts.toFloat() / durUs * tlWidthPx)
                // TASK-008C §0A.4: page-based auto-scroll. Jump only on page
                // boundaries so horizontalScrollState.value stays constant across
                // ~99% of playback frames (zero per-frame scroll mutations).
                if (!horizontalScrollState.isScrollInProgress) {
                    val scrollPx = horizontalScrollState.value
                    scrollTarget =
                        when {
                            playheadPx > scrollPx + vpWidthPx * 0.85f -> {
                                (scrollPx + vpWidthPx * 0.5f).toInt()
                            }

                            playheadPx < scrollPx -> {
                                (playheadPx - vpWidthPx * 0.15f).toInt().coerceAtLeast(0)
                            }

                            else -> {
                                -1
                            }
                        }
                }
            }
            if (scrollTarget >= 0 && scrollTarget != horizontalScrollState.value) {
                horizontalScrollState.scrollTo(scrollTarget)
            }
        }
    }

    Column(modifier = modifier.background(TimelineBackground)) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            if (!compactChrome) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = project.name,
                        color = TimelineText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (compactChrome) {
                                Modifier.height(36.dp)
                            } else {
                                Modifier
                            },
                        ).padding(vertical = if (compactChrome) 2.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (compactChrome) Arrangement.spacedBy(6.dp) else Arrangement.spacedBy(8.dp),
            ) {
                // TASK-009A §2.3: in phone landscape the leading/middle strip scrolls
                // horizontally while the trailing Zoom - / Fit / + cluster stays pinned.
                Row(
                    modifier =
                        if (compactChrome) {
                            Modifier
                                .weight(1f)
                                .horizontalScroll(transportScrollState)
                                .padding(horizontal = 8.dp)
                        } else {
                            Modifier.weight(1f)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        if (compactChrome) {
                            Arrangement.spacedBy(
                                6.dp,
                            )
                        } else {
                            Arrangement.spacedBy(8.dp)
                        },
                ) {
                    ObsidianIconButton(
                        icon = if (muted) StudioIcons.VolumeOff else StudioIcons.VolumeUp,
                        contentDescription = if (muted) "Unmute" else "Mute",
                        onClick = { onMutedChange(!muted) },
                        minTouchTarget = if (compactChrome) 32.dp else minTouchTarget,
                        tint = if (muted) KinetixAmber else InkPrimary,
                    )
                    if (onToggleRippleMode != null) {
                        Box(
                            modifier =
                                Modifier
                                    .then(if (compactChrome) Modifier.height(32.dp) else Modifier)
                                    .defaultMinSize(
                                        minWidth = if (compactChrome) 32.dp else 44.dp,
                                        minHeight = if (compactChrome) 32.dp else 44.dp,
                                    ).clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (rippleMode) KinetixCyan else ObsidianElevated,
                                        RoundedCornerShape(999.dp),
                                    ).border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                    .semantics {
                                        contentDescription =
                                            if (rippleMode) "Ripple mode on" else "Ripple mode off"
                                    }.clickable(role = Role.Button) { onToggleRippleMode() }
                                    .padding(
                                        horizontal = if (compactChrome) 8.dp else 10.dp,
                                        vertical = if (compactChrome) 0.dp else 6.dp,
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Ripple",
                                color = if (rippleMode) KinetixOnCyan else TimelineMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    if (rippleMode && onToggleSyncLock != null) {
                        Box(
                            modifier =
                                Modifier
                                    .then(if (compactChrome) Modifier.height(32.dp) else Modifier)
                                    .defaultMinSize(
                                        minWidth = if (compactChrome) 32.dp else 44.dp,
                                        minHeight = if (compactChrome) 32.dp else 44.dp,
                                    ).clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (syncLock) KinetixCyan else ObsidianElevated,
                                        RoundedCornerShape(999.dp),
                                    ).border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                    .semantics {
                                        contentDescription = if (syncLock) "Sync lock on" else "Sync lock off"
                                    }.clickable(role = Role.Button) { onToggleSyncLock() }
                                    .padding(
                                        horizontal = if (compactChrome) 8.dp else 10.dp,
                                        vertical = if (compactChrome) 0.dp else 6.dp,
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Sync",
                                color = if (syncLock) KinetixOnCyan else TimelineMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    if (!compactChrome) Spacer(Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!compactChrome) {
                            Box(
                                modifier =
                                    Modifier
                                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ObsidianElevated, RoundedCornerShape(10.dp))
                                        .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                                        .semantics { contentDescription = "Step back 1 frame" }
                                        .clickable(role = Role.Button) {
                                            if (isPlaying) onPlayingChange(false)
                                            val step = frameDurationUs(project.fps)
                                            onPlayheadChange((playheadUsProvider() - step).coerceAtLeast(0L))
                                        }.padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "◀1f",
                                    color = TimelineMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                        Box(
                            modifier =
                                Modifier
                                    .size(if (compactChrome) 32.dp else 44.dp)
                                    .clip(CircleShape)
                                    .background(KinetixCyan)
                                    .clickable { onPlayingChange(!isPlaying) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) StudioIcons.Pause else StudioIcons.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = KinetixOnCyan,
                                modifier = Modifier.size(if (compactChrome) 18.dp else 22.dp),
                            )
                        }
                        if (!compactChrome) {
                            Box(
                                modifier =
                                    Modifier
                                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ObsidianElevated, RoundedCornerShape(10.dp))
                                        .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                                        .semantics { contentDescription = "Step forward 1 frame" }
                                        .clickable(role = Role.Button) {
                                            if (isPlaying) onPlayingChange(false)
                                            val step = frameDurationUs(project.fps)
                                            onPlayheadChange((playheadUsProvider() + step).coerceAtMost(durationUs))
                                        }.padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "1f▶",
                                    color = TimelineMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                        TimecodeBadge(playheadUsProvider = playheadUsProvider, isPlaying = isPlaying)
                    }
                    if (compactChrome) {
                        // TASK-008E §4.3: selected-clip quick actions live in the same
                        // single 36.dp row (the second ActionPill drawer is gone).
                        @Composable
                        fun CompactPill(
                            label: String,
                            enabled: Boolean = true,
                            onClick: () -> Unit,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .height(32.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xFF171C25), RoundedCornerShape(999.dp))
                                        .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                        .alpha(if (enabled) 1f else 0.45f)
                                        .clickable(enabled = enabled, onClick = onClick)
                                        .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    color = InkPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (onAddTrack != null) {
                            for ((label, type) in listOf("+V" to TrackType.VIDEO, "+A" to TrackType.AUDIO)) {
                                CompactPill(label) { onAddTrack(type) }
                            }
                        }
                        if (selectedClip != null) {
                            CompactPill("Split") { onSplitClip(selectedClip.id) }
                            CompactPill("Delete") { onDeleteClip(selectedClip.id) }
                            if (selectedClip.isVideo) {
                                if (onOpenTransform != null) CompactPill("Transform") { onOpenTransform() }
                                if (onOpenCurve != null) CompactPill("Curve") { onOpenCurve() }
                                if (onOpenMask != null) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .height(
                                                    32.dp,
                                                ).clip(
                                                    RoundedCornerShape(999.dp),
                                                ).background(
                                                    Color(0xFF171C25),
                                                    RoundedCornerShape(999.dp),
                                                ).border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                                .semantics {
                                                    contentDescription =
                                                        "Timeline Mask"
                                                }.clickable { onOpenMask() }
                                                .padding(horizontal = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "Mask",
                                            color = InkPrimary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (selectedClip.isVideo) {
                                // TASK-009A §1.4: unambiguous vs. the "Audio" EQ dock button.
                                CompactPill(
                                    label =
                                        when {
                                            isExtractingAudio -> "Busy…"
                                            hasExtractedAudioForSelection -> "Linked"
                                            else -> "Extract"
                                        },
                                    enabled = !isExtractingAudio && !hasExtractedAudioForSelection && canExtractAudio,
                                ) { (onExtractAudio ?: onDetachAudio)(selectedClip.id) }
                            }
                            if (onCopyFx != null && selectedClip.isVideo) {
                                CompactPill("Copy FX", enabled = canCopyFx) { onCopyFx(selectedClip.id) }
                            }
                            if (onPasteFx != null && selectedClip.isVideo) {
                                CompactPill(
                                    if (copiedFxSummary == "Transform") "Paste Tr" else "Paste FX",
                                    enabled = copiedFxSummary != null,
                                ) { onPasteFx(selectedClip.id) }
                            }
                            CompactPill("Trim In") {
                                onTrimStart()
                                onTrimClip(
                                    selectedClip.id,
                                    selectedClip.startUs + TRIM_STEP_US,
                                    selectedClip.startUs + selectedClip.durationUs,
                                )
                                onTrimEnd()
                            }
                            CompactPill("Trim Out") {
                                onTrimStart()
                                onTrimClip(
                                    selectedClip.id,
                                    selectedClip.startUs,
                                    selectedClip.startUs + selectedClip.durationUs - TRIM_STEP_US,
                                )
                                onTrimEnd()
                            }
                        }
                    }
                    if (!compactChrome) Spacer(Modifier.weight(1f))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ObsidianIconButton(
                        icon = StudioIcons.ZoomOut,
                        contentDescription = "Zoom out",
                        onClick = { pxPerSecond = (pxPerSecond - 16f).coerceAtLeast(24f) },
                        minTouchTarget = if (compactChrome) 32.dp else minTouchTarget,
                    )
                    ObsidianIconButton(
                        icon = StudioIcons.FitScreen,
                        contentDescription = "Fit timeline",
                        onClick = {
                            val availableDp =
                                ((viewportWidthPx / density.density).coerceAtLeast(120f) - 16f)
                                    .toInt()
                                    .coerceAtLeast(120)
                            pxPerSecond = (availableDp / (durationUs / 1_000_000f)).coerceIn(24f, 240f)
                        },
                        minTouchTarget = if (compactChrome) 32.dp else minTouchTarget,
                    )
                    ObsidianIconButton(
                        icon = StudioIcons.ZoomIn,
                        contentDescription = "Zoom in",
                        onClick = { pxPerSecond = (pxPerSecond + 16f).coerceAtMost(240f) },
                        minTouchTarget = if (compactChrome) 32.dp else minTouchTarget,
                    )
                }
            }
            // TASK-008A §4: +V / +A track creation row (>= 48.dp targets) directly
            // under the transport controls (the transport row itself is already
            // full-width in portrait, so both buttons stay on-screen here).
            if (onAddTrack != null && !compactChrome) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for ((label, type) in listOf("+V" to TrackType.VIDEO, "+A" to TrackType.AUDIO)) {
                        Box(
                            modifier =
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF171C25), RoundedCornerShape(10.dp))
                                    .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                                    .clickable { onAddTrack(type) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (type == TrackType.AUDIO) TimelineAudioBadge else KinetixCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        if (selectedClip != null && !compactChrome) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${selectedClip.label} · ${formatTime(selectedClip.durationUs)}",
                    color = KinetixAmber,
                    fontSize = 11.sp,
                    style = KinetixTimecodeStyle,
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    @Composable
                    fun ActionPill(
                        label: String,
                        icon: androidx.compose.ui.graphics.vector.ImageVector,
                        enabled: Boolean = true,
                        modifier: Modifier = Modifier,
                        onClick: () -> Unit,
                    ) {
                        Row(
                            modifier =
                                modifier
                                    .heightIn(min = minTouchTarget.coerceAtLeast(44.dp))
                                    .background(Color(0xFF171C25), RoundedCornerShape(999.dp))
                                    .border(1.dp, ObsidianHairline, RoundedCornerShape(999.dp))
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(enabled = enabled, onClick = onClick)
                                    .alpha(if (enabled) 1f else 0.45f)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(icon, contentDescription = null, tint = InkPrimary, modifier = Modifier.size(14.dp))
                            Text(
                                label,
                                color = InkPrimary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // TASK-008A §3: contextual deck openers (leading pills so they
                    // are reachable without scrolling the action row).
                    if (onOpenTransform != null) {
                        ActionPill("Transform", StudioIcons.Sliders) { onOpenTransform() }
                    }
                    if (onOpenCurve != null) {
                        ActionPill("Curve", StudioIcons.Layers) { onOpenCurve() }
                    }
                    ActionPill("Split", StudioIcons.Scissors) { onSplitClip(selectedClip.id) }
                    ActionPill("Delete", StudioIcons.Delete) { onDeleteClip(selectedClip.id) }
                    if (selectedClip.isVideo && onOpenMask != null) {
                        ActionPill(
                            "Mask",
                            StudioIcons.Layers,
                            modifier =
                                Modifier.semantics {
                                    contentDescription =
                                        "Timeline Mask"
                                },
                        ) { onOpenMask() }
                    }
                    if (selectedClip.isVideo) {
                        // TASK-009A §1.4: unified Extract Audio pill replaces legacy Detach.
                        ActionPill(
                            label =
                                when {
                                    isExtractingAudio -> "Extracting…"
                                    hasExtractedAudioForSelection -> "Audio Linked"
                                    else -> "Extract Audio"
                                },
                            icon = StudioIcons.DetachAudio,
                            enabled = !isExtractingAudio && !hasExtractedAudioForSelection && canExtractAudio,
                        ) { (onExtractAudio ?: onDetachAudio)(selectedClip.id) }
                        if (onCopyFx != null) {
                            ActionPill("Copy FX", StudioIcons.Copy, enabled = canCopyFx) { onCopyFx(selectedClip.id) }
                        }
                        if (onPasteFx != null) {
                            ActionPill(
                                label = if (copiedFxSummary != null) "Paste ($copiedFxSummary)" else "Paste FX",
                                icon = StudioIcons.Paste,
                                enabled = copiedFxSummary != null,
                            ) { onPasteFx(selectedClip.id) }
                        }
                    }
                    ActionPill("Trim In", StudioIcons.TrimIn) {
                        onTrimStart()
                        onTrimClip(
                            selectedClip.id,
                            selectedClip.startUs + TRIM_STEP_US,
                            selectedClip.startUs + selectedClip.durationUs,
                        )
                        onTrimEnd()
                    }
                    ActionPill("Trim Out", StudioIcons.TrimOut) {
                        onTrimStart()
                        onTrimClip(
                            selectedClip.id,
                            selectedClip.startUs,
                            selectedClip.startUs + selectedClip.durationUs - TRIM_STEP_US,
                        )
                        onTrimEnd()
                    }
                    ActionPill("Ripple", StudioIcons.TrimOut) {
                        onRippleTrimClip(
                            selectedClip.id,
                            selectedClip.startUs + selectedClip.durationUs - TRIM_STEP_US,
                        )
                    }
                    ActionPill("Slip −", StudioIcons.SkipPrevious) { onSlipClip(selectedClip.id, -TRIM_STEP_US) }
                    ActionPill("Slip +", StudioIcons.SkipNext) { onSlipClip(selectedClip.id, TRIM_STEP_US) }
                    ActionPill("Slide −", StudioIcons.Undo) { onSlideClip(selectedClip.id, -TRIM_STEP_US) }
                    ActionPill("Slide +", StudioIcons.Redo) { onSlideClip(selectedClip.id, TRIM_STEP_US) }
                }
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(rulerTouchHeight),
        ) {
            Box(
                modifier =
                    Modifier
                        .width(headerWidth)
                        .fillMaxHeight(),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "TRACKS",
                    color = TimelineMuted,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Box(
                contentAlignment = Alignment.TopStart,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .timelineScrubInput(relativeToCap = false),
            ) {
                Box(
                    modifier =
                        Modifier
                            .wrapContentWidth(align = Alignment.Start, unbounded = true)
                            .width(timelineWidth)
                            .height(rulerHeight)
                            .graphicsLayer { translationX = -horizontalScrollState.value.toFloat() },
                ) {
                    Spacer(
                        Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val rulerPx = size.height
                                val durationUsLocal = currentDurationUs.coerceAtLeast(1_000_000L)
                                val stickyLayoutsLocal = stickyRulerTickLayouts
                                val markersLocal = currentMarkers
                                // TASK-009A §3.3: resolve once at cache time (never per draw).
                                val zeroTickOffsetPx = RULER_ZERO_CLEARANCE_DP.toPx()
                                onDrawBehind {
                                    drawRect(TimelineTrack, size = Size(size.width, rulerPx))
                                    val seconds = (durationUsLocal / 1_000_000L).toInt().coerceAtLeast(1)
                                    for (second in 0..seconds) {
                                        val x = (second.toFloat() / seconds.toFloat()) * size.width
                                        drawLine(
                                            TimelineGrid,
                                            Offset(x, 0f),
                                            Offset(x, rulerPx),
                                            strokeWidth = 1f,
                                        )
                                        if (second % 5 == 0) {
                                            stickyLayoutsLocal[second]?.let {
                                                drawText(
                                                    it,
                                                    topLeft =
                                                        Offset(
                                                            if (second ==
                                                                0
                                                            ) {
                                                                x + zeroTickOffsetPx
                                                            } else {
                                                                x + 3f
                                                            },
                                                            4f,
                                                        ),
                                                )
                                            }
                                        }
                                    }
                                    if (outPointUs > inPointUs) {
                                        val inX = (inPointUs.toFloat() / durationUsLocal.toFloat()) * size.width
                                        val outX = (outPointUs.toFloat() / durationUsLocal.toFloat()) * size.width
                                        drawRect(
                                            color = TimelineAccent.copy(alpha = 0.12f),
                                            topLeft = Offset(inX, 0f),
                                            size = Size((outX - inX).coerceAtLeast(1f), rulerPx),
                                        )
                                        drawLine(
                                            TimelineAccent,
                                            Offset(inX, 0f),
                                            Offset(inX, rulerPx),
                                            strokeWidth = 2f,
                                        )
                                        drawLine(
                                            TimelineAccent,
                                            Offset(outX, 0f),
                                            Offset(outX, rulerPx),
                                            strokeWidth = 2f,
                                        )
                                    }
                                    markersLocal.forEach { marker ->
                                        val x = (marker.ptsUs.toFloat() / durationUsLocal.toFloat()) * size.width
                                        drawLine(Color(0xFFFFB454), Offset(x, 0f), Offset(x, rulerPx), strokeWidth = 2f)
                                        drawCircle(Color(0xFFFFB454), radius = 3f, center = Offset(x, 2f))
                                    }
                                }
                            },
                    )
                    TimelinePlayheadOverlay(
                        playheadUsProvider = playheadUsProvider,
                        durationUs = durationUs,
                        timelineWidthPx = timelineWidthPx,
                        scrollPxProvider = { 0f },
                        drawCap = false,
                        modifier = Modifier.height(rulerHeight).align(Alignment.TopStart),
                    )
                }
                // TASK-008E §3.1: interactive 48.dp playhead cap in an unclipped
                // sibling overlay (never inside the translated ruler Box), with the
                // same unified scrub handler. Offset reads playhead + scroll in the
                // layout phase only, so KinetixRecomp stays 0.
                Box(
                    modifier =
                        Modifier
                            .offset {
                                IntOffset(
                                    (
                                        usToX(
                                            playheadUsProvider(),
                                            currentTimelineWidthPx,
                                            currentDurationUs,
                                        ) - horizontalScrollState.value - capHalfPx
                                    ).roundToInt(),
                                    0,
                                )
                            }.size(48.dp)
                            .timelineScrubInput(relativeToCap = true),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Canvas(modifier = Modifier.width(12.dp).height(16.dp)) {
                        val capW = size.width
                        val capH = size.height
                        val path =
                            Path().apply {
                                moveTo(capW * 0.2f, 0f)
                                lineTo(capW * 0.8f, 0f)
                                lineTo(capW * 0.8f, capH * 0.62f)
                                lineTo(capW * 0.5f, capH)
                                lineTo(capW * 0.2f, capH * 0.62f)
                                close()
                            }
                        drawPath(path, color = KinetixCyan)
                    }
                }
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
        ) {
            Box(
                modifier =
                    Modifier
                        .width(headerWidth)
                        .fillMaxHeight()
                        .clipToBounds(),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationY = -trackVerticalScrollState.value.toFloat() },
                ) {
                    project.tracks.forEachIndexed { index, track ->
                        Column(
                            modifier =
                                Modifier
                                    .height(trackHeight)
                                    .fillMaxWidth()
                                    .background(if (index % 2 == 0) TimelineTrack else TimelineTrackAlt)
                                    .then(
                                        if (compactChrome) {
                                            Modifier.padding(horizontal = 4.dp)
                                        } else {
                                            Modifier.padding(start = 8.dp)
                                        },
                                    ),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = if (compactChrome) Alignment.CenterHorizontally else Alignment.Start,
                        ) {
                            // TASK-008A §4: distinct track-type badges
                            // (V<n> cyan, A<n> emerald) + muted type label.
                            val badgeColor =
                                if (track.type == TrackType.AUDIO.name) TimelineAudioBadge else KinetixCyan
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(badgeColor, RoundedCornerShape(999.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = track.name,
                                        color = Color(0xFF0B0D12),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip,
                                    )
                                }
                                if (!compactChrome) {
                                    Text(
                                        text = track.type,
                                        color = TimelineMuted,
                                        fontSize = 8.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onSizeChanged { viewportWidthPx = it.width.toFloat() }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.count { it.pressed } >= 2) {
                                        val zoom = event.calculateZoom()
                                        if (zoom.isFinite() && abs(zoom - 1f) > 0.002f) {
                                            pxPerSecond = (pxPerSecond * zoom).coerceIn(24f, 240f)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    if (event.changes.none { it.pressed }) break
                                }
                            }
                        }.horizontalScroll(horizontalScrollState)
                        .verticalScroll(trackVerticalScrollState),
            ) {
                BeatMarkersOverlay(
                    beatsUs = beatMarkersUs,
                    durationUs = durationUs,
                    modifier = Modifier.width(timelineWidth).height(trackHeight * project.tracks.size),
                )
                TimelineStaticTracksLayer(
                    project = project,
                    playheadUsProvider = playheadUsProvider,
                    inPointUs = inPointUs,
                    outPointUs = outPointUs,
                    onPlayheadChange = { pts ->
                        onPlayheadChange(pts)
                    },
                    selectedClipId = selectedClipId,
                    onSelectClip = onSelectClip,
                    onTrimClip = onTrimClip,
                    onTrimStart = onTrimStart,
                    onTrimEnd = onTrimEnd,
                    scrollPxProvider = { horizontalScrollState.value.toFloat() },
                    viewportWidthPxProvider = { viewportWidthPx },
                    onMoveClipStart = onMoveClipStart,
                    onMoveClip = onMoveClip,
                    onMoveClipEnd = onMoveClipEnd,
                    thumbnails = thumbnails,
                    waveforms = waveforms,
                    markers = markers,
                    pxPerSecond = pxPerSecond,
                    width = timelineWidth,
                    canvasWidth = timelineCanvasWidth,
                    rulerHeight = 0.dp,
                    trackHeight = trackHeight,
                    beatMarkersUs = beatMarkersUs,
                    beatSnapEnabled = beatSnapEnabled,
                    emptyTimelineCue = project.tracks.all { it.clips.isEmpty() },
                )
                TimelinePlayheadOverlay(
                    playheadUsProvider = playheadUsProvider,
                    durationUs = durationUs,
                    timelineWidthPx = timelineWidthPx,
                    scrollPxProvider = { 0f },
                    drawCap = false,
                    maxHeightPx = with(density) { (trackHeight * project.tracks.size).toPx() },
                    // TASK-008C §0A.2: inside .verticalScroll -> explicit track-stack
                    // height so the needle spans all tracks and never collapses to 0 px.
                    modifier = Modifier.height(trackHeight * project.tracks.size).align(Alignment.TopStart),
                )
            }
        }
    }
}

@Composable
private fun TimelineStaticTracksLayer(
    project: TimelineProjectUi,
    playheadUsProvider: () -> Long,
    inPointUs: Long,
    outPointUs: Long,
    onPlayheadChange: (Long) -> Unit,
    selectedClipId: String?,
    onSelectClip: (String?) -> Unit,
    onTrimClip: (String, Long, Long) -> Unit,
    onTrimStart: () -> Unit,
    onTrimEnd: () -> Unit,
    scrollPxProvider: () -> Float,
    viewportWidthPxProvider: () -> Float,
    onMoveClipStart: (String) -> Unit,
    onMoveClip: (String, Long) -> Unit,
    onMoveClipEnd: (String, Long) -> Unit,
    thumbnails: Map<String, ImageBitmap>,
    waveforms: Map<String, FloatArray>,
    markers: List<TimelineMarker>,
    pxPerSecond: Float,
    width: Dp,
    // TASK-008E §3.2.4: scrollable canvas extent (timeline width + trailing overscroll).
    // All clip/playhead math stays strictly mapped to [width].
    canvasWidth: Dp = width,
    rulerHeight: Dp,
    trackHeight: Dp,
    beatMarkersUs: List<Long> = emptyList(),
    beatSnapEnabled: Boolean = false,
    // TASK-008E §2.3: honest empty-timeline cue drawn inside the track viewport.
    emptyTimelineCue: Boolean = false,
) {
    val recompCount = remember { intArrayOf(0) }
    SideEffect {
        recompCount[0]++
        android.util.Log.d("KinetixRecomp", "scope=TimelineStaticTracksLayer count=${recompCount[0]}")
    }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val durationUs = project.durationUs.coerceAtLeast(1_000_000L)
    val widthPx = with(density) { width.toPx() }
    val rulerDurationUs = project.durationUs.coerceAtLeast(1_000_000L)
    val rulerTickStyle = remember { TextStyle(color = TimelineMuted, fontSize = 8.sp) }
    val rulerTickLayouts =
        remember(rulerDurationUs, textMeasurer, rulerTickStyle) {
            val totalSeconds = (rulerDurationUs / 1_000_000L).toInt().coerceAtLeast(1)
            buildMap {
                for (second in 0..totalSeconds step 5) {
                    put(second, textMeasurer.measure(text = "${second}s", style = rulerTickStyle))
                }
            }
        }
    val clipLabelStyle =
        remember { TextStyle(color = InkPrimary, fontSize = 10.sp, fontWeight = FontWeight.Medium) }
    val clipLabelLayouts =
        remember(project.tracks, rulerDurationUs, widthPx, textMeasurer, clipLabelStyle) {
            buildMap {
                project.tracks.forEach { track ->
                    track.clips.forEach { clip ->
                        val maxW =
                            ((clip.durationUs.toFloat() / rulerDurationUs.toFloat()) * widthPx - 14f)
                                .toInt()
                                .coerceAtLeast(1)
                        put(
                            clip.id,
                            textMeasurer.measure(
                                text = clip.label,
                                style = clipLabelStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                constraints = Constraints(maxWidth = maxW),
                            ),
                        )
                    }
                }
            }
        }
    val markerPath = remember { Path() }
    val emptyCueColor = MaterialTheme.colorScheme.onSurfaceVariant
    val emptyCueLayout =
        remember(emptyTimelineCue, emptyCueColor, textMeasurer) {
            if (emptyTimelineCue) {
                textMeasurer.measure(
                    text = "Tap Import Media to add your first clip",
                    style = TextStyle(color = emptyCueColor, fontSize = 12.sp),
                )
            } else {
                null
            }
        }
    val rulerPx = with(density) { rulerHeight.toPx() }
    val trackPx = with(density) { trackHeight.toPx() }
    val edgeHitPx = with(density) { TRIM_EDGE_HIT_DP.dp.toPx() }
    val markerHitPx = with(density) { MARKER_HIT_DP.dp.toPx() }
    val activeSnapUsState = remember { mutableStateOf<Long?>(null) }
    val totalHeight = rulerPx + trackPx * project.tracks.size
    val currentProject by rememberUpdatedState(project)
    val currentPlayheadUsProvider by rememberUpdatedState(playheadUsProvider)
    val currentMarkers by rememberUpdatedState(markers)
    val currentScrollPxProvider by rememberUpdatedState(scrollPxProvider)
    val currentViewportWidthPxProvider by rememberUpdatedState(viewportWidthPxProvider)
    val currentSelectedClipId by rememberUpdatedState(selectedClipId)
    val currentOnSelectClip by rememberUpdatedState(onSelectClip)
    val currentOnPlayheadChange by rememberUpdatedState(onPlayheadChange)
    val currentOnTrimClip by rememberUpdatedState(onTrimClip)
    val currentOnTrimStart by rememberUpdatedState(onTrimStart)
    val currentOnTrimEnd by rememberUpdatedState(onTrimEnd)
    val currentOnMoveClipStart by rememberUpdatedState(onMoveClipStart)
    val currentOnMoveClip by rememberUpdatedState(onMoveClip)
    val currentOnMoveClipEnd by rememberUpdatedState(onMoveClipEnd)
    val currentBeatMarkersUs by rememberUpdatedState(beatMarkersUs)
    val currentBeatSnapEnabled by rememberUpdatedState(beatSnapEnabled)

    val snapThresholdUs =
        if (widthPx > 0f) {
            (with(density) { SNAP_DP.dp.toPx() } / widthPx * durationUs).toLong()
        } else {
            0L
        }

    fun snapBeatCandidate(candidateUs: Long): Long =
        if (currentBeatSnapEnabled && currentBeatMarkersUs.isNotEmpty()) {
            BeatSnapMath.snapToNearestBeat(candidateUs, currentBeatMarkersUs)
        } else {
            candidateUs
        }

    /** Beat-snap first (when enabled + markers present); fall back to existing snap targets. */
    fun snapClipCandidate(
        candidateUs: Long,
        targetsUs: List<Long>,
    ): Long {
        if (currentBeatSnapEnabled && currentBeatMarkersUs.isNotEmpty()) {
            val beatSnapped = BeatSnapMath.snapToNearestBeat(candidateUs, currentBeatMarkersUs)
            if (beatSnapped != candidateUs) return beatSnapped
        }
        return snapUs(candidateUs, targetsUs, snapThresholdUs)
    }

    Canvas(
        modifier =
            Modifier
                .width(canvasWidth)
                .height(with(density) { totalHeight.toDp() })
                // TASK-008C §0A.3: isolate this Canvas in its own RenderNode so
                // playhead ticks never re-record the static tracks layer.
                .graphicsLayer {}
                .pointerInput(durationUs, widthPx) {
                    detectTapGestures { offset ->
                        val marker =
                            hitTestMarker(
                                x = offset.x,
                                y = offset.y,
                                markers = currentMarkers,
                                widthPx = widthPx,
                                rulerPx = rulerPx,
                                durationUs = durationUs,
                                hitPx = markerHitPx,
                            )
                        if (marker != null) {
                            currentOnPlayheadChange(marker.ptsUs)
                        } else {
                            val hit =
                                hitTestClip(
                                    x = offset.x,
                                    y = offset.y,
                                    project = currentProject,
                                    widthPx = widthPx,
                                    rulerPx = rulerPx,
                                    trackPx = trackPx,
                                    durationUs = durationUs,
                                )
                            if (hit != null) {
                                currentOnSelectClip(if (hit.id == currentSelectedClipId) null else hit.id)
                            } else {
                                // Seeking must not clear the selection: Split/Delete act on it.
                                val candidateUs = xToUs(offset.x, widthPx, durationUs)
                                currentOnPlayheadChange(snapBeatCandidate(candidateUs))
                            }
                        }
                    }
                }.pointerInput(durationUs, widthPx, edgeHitPx, selectedClipId) {
                    // TASK-008E §3.2.3: only the SELECTED clip's 48.dp trim handles
                    // intercept horizontal drag; every other clip lets the gesture
                    // fall through to the timeline's horizontalScroll.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val edgeHit =
                            hitTestClipEdge(
                                x = down.position.x,
                                y = down.position.y,
                                project = currentProject,
                                widthPx = widthPx,
                                rulerPx = rulerPx,
                                trackPx = trackPx,
                                durationUs = durationUs,
                                edgeHitPx = edgeHitPx,
                            )
                        if (edgeHit == null || edgeHit.clip.id != currentSelectedClipId) {
                            return@awaitEachGesture
                        }
                        val slop =
                            awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            }
                        if (slop == null) return@awaitEachGesture
                        currentOnSelectClip(edgeHit.clip.id)
                        currentOnTrimStart()
                        val trimStartUs = edgeHit.clip.startUs
                        val trimEndUs = trimStartUs + edgeHit.clip.durationUs
                        var trimDeltaUs = 0L
                        try {
                            horizontalDrag(slop.id) { change ->
                                change.consume()
                                trimDeltaUs += (change.positionChange().x / widthPx * durationUs).toLong()
                                val (rawStart, rawEnd) =
                                    trimRange(
                                        startUs = trimStartUs,
                                        endUs = trimEndUs,
                                        deltaUs = trimDeltaUs,
                                        edge = edgeHit.edge,
                                    )
                                val targets =
                                    snapTargetsUs(
                                        project = currentProject,
                                        playheadUs = currentPlayheadUsProvider(),
                                        markers = currentMarkers,
                                        excludeClipId = edgeHit.clip.id,
                                    )
                                val newStart =
                                    if (edgeHit.edge == ClipEdge.START) {
                                        snapClipCandidate(rawStart, targets)
                                    } else {
                                        rawStart
                                    }
                                val newEnd =
                                    if (edgeHit.edge == ClipEdge.END) snapClipCandidate(rawEnd, targets) else rawEnd
                                activeSnapUsState.value =
                                    when {
                                        edgeHit.edge == ClipEdge.START && newStart != rawStart -> newStart
                                        edgeHit.edge == ClipEdge.END && newEnd != rawEnd -> newEnd
                                        else -> null
                                    }
                                currentOnTrimClip(edgeHit.clip.id, newStart, newEnd)
                            }
                        } finally {
                            activeSnapUsState.value = null
                            currentOnTrimEnd()
                        }
                    }
                }.pointerInput(durationUs, widthPx, trackPx) {
                    // TASK-008E §3.2.2: long-press (>= 250 ms) + haptic enters
                    // clip-move mode; short 1-finger swipes never do.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        val hit =
                            hitTestClip(
                                x = longPress.position.x,
                                y = longPress.position.y,
                                project = currentProject,
                                widthPx = widthPx,
                                rulerPx = rulerPx,
                                trackPx = trackPx,
                                durationUs = durationUs,
                            ) ?: return@awaitEachGesture
                        longPress.consume()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentOnSelectClip(hit.id)
                        currentOnMoveClipStart(hit.id)
                        val moveStartUs = hit.startUs
                        var moveDeltaUs = 0L
                        var moveSnappedUs = hit.startUs
                        try {
                            drag(longPress.id) { change ->
                                change.consume()
                                moveDeltaUs += (change.positionChange().x / widthPx * durationUs).toLong()
                                val rawStart = (moveStartUs + moveDeltaUs).coerceAtLeast(0L)
                                val targets =
                                    snapTargetsUs(
                                        project = currentProject,
                                        playheadUs = currentPlayheadUsProvider(),
                                        markers = currentMarkers,
                                        excludeClipId = hit.id,
                                    )
                                val snappedStart = snapClipCandidate(rawStart, targets)
                                val rawEnd = rawStart + hit.durationUs
                                val snappedEnd = snapClipCandidate(rawEnd, targets)
                                val finalStart =
                                    when {
                                        snappedStart != rawStart -> snappedStart
                                        snappedEnd != rawEnd -> snappedEnd - hit.durationUs
                                        else -> rawStart
                                    }.coerceAtLeast(0L)
                                moveSnappedUs = finalStart
                                activeSnapUsState.value =
                                    when {
                                        snappedStart != rawStart -> snappedStart
                                        snappedEnd != rawEnd -> snappedEnd
                                        else -> null
                                    }
                                currentOnMoveClip(hit.id, finalStart)
                            }
                        } finally {
                            activeSnapUsState.value = null
                            currentOnMoveClipEnd(hit.id, moveSnappedUs)
                            android.util.Log.d(
                                "KinetixTimeline",
                                "gesture=clip_move playheadUs=${currentPlayheadUsProvider()} " +
                                    "scrollPx=${currentScrollPxProvider().toInt()} " +
                                    "v1InUs=" +
                                    (
                                        currentProject.tracks
                                            .firstOrNull { it.name == "V1" || it.type == TrackType.VIDEO.name }
                                            ?.clips
                                            ?.firstOrNull()
                                            ?.startUs ?: 0L
                                    ),
                            )
                        }
                    }
                },
    ) {
        if (rulerPx > 0f) {
            drawRect(TimelineTrack, size = Size(size.width, rulerPx))
        }
        val seconds = (durationUs / 1_000_000L).toInt().coerceAtLeast(1)
        // TASK-009A §3.3: keep the "0s" label clear of the playhead cap.
        val zeroTickOffsetPx = RULER_ZERO_CLEARANCE_DP.toPx()
        for (second in 0..seconds) {
            val x = (second.toFloat() / seconds.toFloat()) * widthPx
            drawLine(TimelineGrid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            if (rulerPx > 0f && second % 5 == 0) {
                rulerTickLayouts[second]?.let {
                    drawText(it, topLeft = Offset(if (second == 0) x + zeroTickOffsetPx else x + 3f, 4f))
                }
            }
        }
        project.tracks.forEachIndexed { index, track ->
            val top = rulerPx + index * trackPx
            drawRect(
                color = if (index % 2 == 0) TimelineTrack else TimelineTrackAlt,
                topLeft = Offset(0f, top),
                size = Size(size.width, trackPx),
            )
            val scrollPx = currentScrollPxProvider()
            val vpPx = currentViewportWidthPxProvider().coerceAtLeast(1f)
            val visibleStartUs =
                if (widthPx > 0f) (scrollPx / widthPx * durationUs).toLong() else 0L
            val visibleEndUs =
                if (widthPx > 0f) {
                    ((scrollPx + vpPx) / widthPx * durationUs).toLong()
                } else {
                    durationUs
                }
            track.clips
                .filter { it.startUs + it.durationUs >= visibleStartUs && it.startUs <= visibleEndUs }
                .forEach { clip ->
                    val left = (clip.startUs.toFloat() / durationUs.toFloat()) * widthPx
                    val right = ((clip.startUs + clip.durationUs).toFloat() / durationUs.toFloat()) * widthPx
                    val rectTop = top + 4f
                    val rectBottom = top + trackPx - 4f
                    val clipW = (right - left - 2f).coerceAtLeast(2f)
                    val clipH = (rectBottom - rectTop).coerceAtLeast(1f)
                    drawRoundRect(
                        color = clip.color,
                        topLeft = Offset(left + 1f, rectTop),
                        size = Size(clipW, clipH),
                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    )
                    // 2.dp bright top accent stripe
                    drawRoundRect(
                        color =
                            clip.color.copy(alpha = 1f).let {
                                Color(
                                    minOf(1f, it.red + 0.25f),
                                    minOf(
                                        1f,
                                        it.green + 0.25f,
                                    ),
                                    minOf(1f, it.blue + 0.25f),
                                    0.95f,
                                )
                            },
                        topLeft = Offset(left + 2f, rectTop + 1f),
                        size = Size((clipW - 2f).coerceAtLeast(1f), 2.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    )
                    val thumb = thumbnails[clip.id]
                    if (thumb != null) {
                        val thumbWidth =
                            (clipH * thumb.width / thumb.height)
                                .coerceAtMost(clipW)
                                .coerceAtLeast(1f)
                        drawImage(
                            image = thumb,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(thumb.width, thumb.height),
                            dstOffset = IntOffset((left + 1f).toInt(), rectTop.toInt()),
                            dstSize = IntSize(thumbWidth.toInt(), clipH.toInt()),
                            alpha = 0.45f,
                        )
                    }
                    val wave = waveforms[clip.id]
                    if (wave != null && !clip.isVideo) {
                        val centerY = (rectTop + rectBottom) / 2f
                        val maxHeight = (rectBottom - rectTop) * 0.8f
                        val step = (right - left - 2f) / wave.size
                        wave.forEachIndexed { index, peak ->
                            val x = left + 1f + index * step
                            val half = (peak * maxHeight / 2f).coerceAtLeast(0.5f)
                            drawLine(
                                color = Color(0xCCB7F7EE),
                                start = Offset(x, centerY - half),
                                end = Offset(x, centerY + half),
                                strokeWidth = 1.5f,
                            )
                        }
                    }
                    if (clip.id == selectedClipId) {
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(left + 1f, rectTop),
                            size = Size(clipW, clipH),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            style = Stroke(width = 1.5.dp.toPx()),
                        )
                        val handleWidth = 4.dp.toPx()
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(left + 1f, rectTop + 4.dp.toPx()),
                            size = Size(handleWidth, (clipH - 8.dp.toPx()).coerceAtLeast(4f)),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(right - 1f - handleWidth, rectTop + 4.dp.toPx()),
                            size = Size(handleWidth, (clipH - 8.dp.toPx()).coerceAtLeast(4f)),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    }
                    clipLabelLayouts[clip.id]?.let {
                        drawText(it, topLeft = Offset(left + 8f, rectTop + 6f))
                    }
                }
        }
        if (rulerPx > 0f) {
            markers.forEach { marker ->
                val x = (marker.ptsUs.toFloat() / durationUs.toFloat()) * widthPx
                drawLine(KinetixAmber, Offset(x, 0f), Offset(x, rulerPx), strokeWidth = 1.5f)
                val d = 4.dp.toPx()
                markerPath.reset()
                markerPath.moveTo(x, 0f)
                markerPath.lineTo(x + d, d)
                markerPath.lineTo(x, d * 2f)
                markerPath.lineTo(x - d, d)
                markerPath.close()
                drawPath(markerPath, color = KinetixAmber)
            }
        }
        if (outPointUs > inPointUs) {
            val inX = (inPointUs.toFloat() / durationUs.toFloat()) * widthPx
            val outX = (outPointUs.toFloat() / durationUs.toFloat()) * widthPx
            drawRect(
                color = TimelineAccent.copy(alpha = 0.12f),
                topLeft = Offset(inX, 0f),
                size = Size((outX - inX).coerceAtLeast(1f), size.height),
            )
            drawLine(TimelineAccent, Offset(inX, 0f), Offset(inX, size.height), strokeWidth = 2f)
            drawLine(TimelineAccent, Offset(outX, 0f), Offset(outX, size.height), strokeWidth = 2f)
        }
        val snapUsVal = activeSnapUsState.value
        if (snapUsVal != null) {
            val snapX = usToX(snapUsVal, widthPx, durationUs)
            drawLine(
                color = KinetixCyan,
                start = Offset(snapX, 0f),
                end = Offset(snapX, size.height),
                strokeWidth = 2.dp.toPx(),
            )
        }
        emptyCueLayout?.let { layout ->
            // TASK-008E §2.3: centered in the CURRENT viewport, never blocking input.
            val viewportCenterX =
                currentScrollPxProvider() + currentViewportWidthPxProvider().coerceAtLeast(1f) / 2f
            val centerY = trackPx * project.tracks.size / 2f
            drawText(
                layout,
                topLeft =
                    Offset(
                        (viewportCenterX - layout.size.width / 2f).coerceAtLeast(4f),
                        (centerY - layout.size.height / 2f).coerceAtLeast(0f),
                    ),
            )
        }
    }
}

private const val TRIM_STEP_US = 500_000L
private const val SNAP_DP = 10f

// TASK-009A §3.3: keep the sticky/static ruler "0s" label clear of the playhead cap.
private val PLAYHEAD_CAP_HALF_WIDTH_DP = 6.dp
private val RULER_ZERO_CLEARANCE_DP = PLAYHEAD_CAP_HALF_WIDTH_DP + 4.dp

/**
 * TASK-008E §3.2.4: scrollable canvas extent = timeline width + trailing
 * overscroll of max(viewport * 0.5, 240.dp). xToUs/usToX remain strictly
 * mapped to the timeline width so playhead and clip math stay exact.
 */
internal fun computeTimelineCanvasWidthDp(
    timelineWidthDp: Float,
    viewportWidthDp: Float,
): Float = timelineWidthDp + maxOf(viewportWidthDp * 0.5f, 240f)

/** Quantizes playhead to 10 Hz (100 ms) during playback, preserving 1 ms precision when paused/scrubbing. */
internal fun quantizeTimecodeUs(
    ptsUs: Long,
    isPlaying: Boolean,
): Long {
    val clamped = ptsUs.coerceAtLeast(0L)
    return if (isPlaying) (clamped / 100_000L) * 100_000L else (clamped / 1_000L) * 1_000L
}

@Composable
private fun TimecodeBadge(
    playheadUsProvider: () -> Long,
    isPlaying: Boolean = false,
) {
    val quantizedUs by remember(isPlaying) {
        derivedStateOf { quantizeTimecodeUs(playheadUsProvider(), isPlaying) }
    }
    Box(
        modifier =
            Modifier
                .background(Color(0xFF121821), RoundedCornerShape(6.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = formatTime(quantizedUs),
            style = KinetixTimecodeStyle,
            color = KinetixCyan,
        )
    }
}

@Composable
private fun TimelinePlayheadOverlay(
    playheadUsProvider: () -> Long,
    durationUs: Long,
    timelineWidthPx: Float,
    scrollPxProvider: () -> Float,
    drawCap: Boolean = true,
    maxHeightPx: Float? = null,
    modifier: Modifier = Modifier,
) {
    // TASK-008C §0A.2: RenderThread-only playhead. The needle + optional scrubber
    // cap are recorded ONCE inside drawWithCache (Path allocation strictly at cache
    // time, never per frame); movement happens purely in graphicsLayer, whose
    // lambda reads snapshot state on the RenderThread without recomposition.
    Spacer(
        modifier =
            modifier
                .width(12.dp)
                .graphicsLayer {
                    // GraphicsLayerScope implements Density: resolve 6.dp here,
                    // never against an unresolved outer density.
                    val halfOverlayPx = 6.dp.toPx()
                    val px =
                        (playheadUsProvider().toFloat() / durationUs.coerceAtLeast(1L)) * timelineWidthPx -
                            scrollPxProvider()
                    translationX = px - halfOverlayPx
                }.drawWithCache {
                    val centerX = size.width / 2f
                    val needleEndY = (maxHeightPx ?: size.height).coerceAtMost(size.height)
                    val strokePx = 1.5.dp.toPx()
                    val capPath =
                        if (drawCap) {
                            val capW = 10.dp.toPx()
                            val capH = 12.dp.toPx()
                            Path().apply {
                                moveTo(centerX - capW / 2f, 0f)
                                lineTo(centerX + capW / 2f, 0f)
                                lineTo(centerX + capW / 2f, capH * 0.65f)
                                lineTo(centerX, capH)
                                lineTo(centerX - capW / 2f, capH * 0.65f)
                                close()
                            }
                        } else {
                            null
                        }
                    onDrawBehind {
                        drawLine(KinetixCyan, Offset(centerX, 0f), Offset(centerX, needleEndY), strokeWidth = strokePx)
                        capPath?.let { drawPath(it, color = KinetixCyan) }
                    }
                },
    )
}

private fun formatTime(us: Long): String {
    val totalMs = (us / 1_000L).coerceAtLeast(0L)
    val minutes = totalMs / 60_000L
    val seconds = (totalMs / 1_000L) % 60L
    val millis = totalMs % 1_000L
    return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
}
