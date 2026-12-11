/*
 * Kinetix3D Studio — :engine-media
 * Unified block-streaming multi-track mixer (TASK-P0D §1.1/§1.4): the single
 * 48 kHz stereo engine shared by real-time preview and offline export.
 * 2048-frame blocks, primitive scratch buffers only (< 2 MB total), zero
 * boxed collections in the render loop.
 */

package com.kinetix3d.media

import android.util.Log
import com.kinetix3d.model.AudioBusSpec
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TimeRemapSpec
import com.kinetix3d.model.TrackType
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Bounded primitive ring buffer for interleaved stereo float frames. */
class FloatRingBuffer(
    capacityFloats: Int = 16_384,
) {
    private val buf = FloatArray(capacityFloats.coerceAtLeast(4))
    private var head = 0
    private var size = 0

    val sizeFloats: Int get() = size

    fun clear() {
        head = 0
        size = 0
    }

    fun write(
        src: FloatArray,
        offset: Int = 0,
        count: Int = src.size - offset,
    ): Int {
        val n = count.coerceIn(0, src.size - offset)
        val take = minOf(n, buf.size - size)
        if (take <= 0) return 0
        var written = 0
        while (written < take) {
            val tail = size + written
            val pos = (head + tail) % buf.size
            val chunk = minOf(take - written, buf.size - pos)
            System.arraycopy(src, offset + written, buf, pos, chunk)
            written += chunk
        }
        size += take
        return take
    }

    fun read(
        dst: FloatArray,
        offset: Int = 0,
        count: Int = dst.size - offset,
    ): Int {
        val n = count.coerceIn(0, dst.size - offset)
        val take = minOf(n, size)
        if (take <= 0) return 0
        var read = 0
        while (read < take) {
            val pos = (head + read) % buf.size
            val chunk = minOf(take - read, buf.size - pos)
            System.arraycopy(buf, pos, dst, offset + read, chunk)
            read += chunk
        }
        head = (head + take) % buf.size
        size -= take
        return take
    }
}

/** One clip resolved for mixing (pure data; readers are opened lazily). */
data class ClipMixEntry(
    val clipId: String,
    val trackId: String,
    val sourcePath: String,
    val timelineInUs: Long,
    val timelineOutUs: Long,
    val sourceInUs: Long,
    val sourceOutUs: Long,
    val reversed: Boolean = false,
    val speed: Float = 1f,
    val volumeDb: Float = 0f,
    val pan: Float = 0f,
    val fadeInUs: Long = 0L,
    val fadeOutUs: Long = 0L,
    val muted: Boolean = false,
)

/** One track (V* or A*) with its bus + clips. */
data class TrackMixEntry(
    val trackId: String,
    val name: String,
    val audioBus: AudioBusSpec,
    val clips: List<ClipMixEntry>,
)

/** Master-bus DSP configuration derived from [AudioBusSpec]. */
data class MasterDspConfig(
    val masterGain: Float = 1f,
    val lowDb: Float = 0f,
    val midDb: Float = 0f,
    val highDb: Float = 0f,
    val highPassEnabled: Boolean = false,
    val compThresholdDb: Float = 0f,
    val compRatio: Float = 1f,
    val compAttackMs: Float = 10f,
    val compReleaseMs: Float = 120f,
    val compMakeupDb: Float = 0f,
    val limiterCeiling: Float = 0.98f,
) {
    companion object {
        fun fromBus(bus: AudioBusSpec): MasterDspConfig {
            val gain = if (bus.volumeDb <= -96f) 0f else 10f.pow(bus.volumeDb.coerceAtMost(12f) / 20f)
            return MasterDspConfig(
                masterGain = gain,
                lowDb = bus.eqLowDb.coerceIn(-12f, 12f),
                midDb = bus.eqMidDb.coerceIn(-12f, 12f),
                highDb = bus.eqHighDb.coerceIn(-12f, 12f),
                highPassEnabled = bus.highPassEnabled,
                compThresholdDb = if (bus.compressorEnabled) bus.compressorThresholdDb.coerceIn(-60f, 0f) else 0f,
                compRatio = if (bus.compressorEnabled) bus.compressorRatio.coerceIn(1f, 20f) else 1f,
            )
        }
    }
}

/** Resolved multi-track mix plan (solo/mute + TASK-009A link de-duplication applied). */
data class TimelineAudioMixPlan(
    val tracks: List<TrackMixEntry>,
    val master: MasterDspConfig,
) {
    companion object {
        fun fromProjectState(state: ProjectState): TimelineAudioMixPlan {
            val comp = state.activeComposition()
            val anySolo = comp.tracks.any { it.isSolo }
            // Link groups present on an A* track suppress the V* embedded audio.
            val audioLinkGroups = HashSet<String>()
            for (clip in comp.clips.values) {
                val track = comp.trackById(clip.trackId)
                if (track?.type == TrackType.AUDIO) {
                    clip.linkGroupId?.let { audioLinkGroups.add(it) }
                }
            }
            val entries =
                comp.tracks.mapNotNull { track ->
                    val included =
                        if (anySolo) {
                            track.isSolo && !track.isMuted
                        } else {
                            !track.isMuted
                        }
                    if (!included) return@mapNotNull null
                    val clips =
                        comp.clips.values
                            .filter { it.trackId == track.trackId }
                            .sortedBy { it.timelineInUs }
                            .mapNotNull { clip ->
                                if (clip.isMuted) return@mapNotNull null
                                if (track.type == TrackType.VIDEO && clip.linkGroupId != null &&
                                    clip.linkGroupId in audioLinkGroups
                                ) {
                                    return@mapNotNull null
                                }
                                val asset = clip.assetId?.let { state.mediaPool[it] } ?: return@mapNotNull null
                                if (asset.uri.isBlank()) return@mapNotNull null
                                val speed = (clip.timeRemap as? TimeRemapSpec.ConstantRate)?.rate ?: 1f
                                ClipMixEntry(
                                    clipId = clip.clipId,
                                    trackId = track.trackId,
                                    sourcePath = asset.uri,
                                    timelineInUs = clip.timelineInUs,
                                    timelineOutUs = clip.timelineOutUs,
                                    sourceInUs = clip.sourceInUs,
                                    sourceOutUs = clip.sourceOutUs,
                                    reversed = clip.reversed,
                                    speed = speed.coerceAtLeast(0.01f),
                                    volumeDb = clip.volumeDb,
                                    pan = clip.pan,
                                    fadeInUs = clip.fadeInUs,
                                    fadeOutUs = clip.fadeOutUs,
                                    muted = clip.isMuted,
                                )
                            }
                    TrackMixEntry(track.trackId, track.name.ifBlank { track.trackId }, track.audioBus, clips)
                }
            return TimelineAudioMixPlan(entries, MasterDspConfig.fromBus(comp.masterAudio))
        }

        /** dB -> linear (<= -96 dB is silence; capped at +12 dB). */
        fun dbToGain(db: Float): Float = if (db <= -96f) 0f else 10f.pow(db.coerceAtMost(12f) / 20f)

        /** Equal-power pan gains for pan in [-1, 1]. */
        fun panGains(pan: Float): Pair<Float, Float> {
            val angle = ((pan.coerceIn(-1f, 1f) + 1f) * 0.25f * PI.toFloat())
            return cos(angle) to sin(angle)
        }
    }
}

/**
 * Decoder-open outcome for one clip, reported by [ClipBlockReader] so the mixer
 * can distinguish legitimate silence (no audio track / end-of-stream) from a
 * decoder that failed to open. [OPEN_FAILED] is a sticky terminal state for the
 * current seek: the real reader caches it until the next seek, instead of
 * re-probing (and leaking a fresh extractor/codec) on every block.
 */
enum class ClipDecoderState {
    /** Decoder not attempted yet, or a reader that does not report state. */
    NOT_ATTEMPTED,

    /** Decoder opened successfully; zero reads are transient buffering or EOF. */
    OPEN,

    /** Source has no audio track; silence is legitimate and cached. */
    NO_AUDIO_TRACK,

    /** A track was found but extractor/codec/pool-lease open failed. */
    OPEN_FAILED,
}

/** Pull-based 48 kHz stereo block source for one clip. */
interface ClipBlockReader : AutoCloseable {
    /** Position the reader at a source time (µs). */
    fun seekSourceUs(sourceUs: Long)

    /** Read up to [maxFrames] stereo frames into [out] (48 kHz interleaved). Returns frames read. */
    fun readStereo48k(
        out: FloatArray,
        maxFrames: Int,
    ): Int

    /** Decoder-open outcome; defaults keep custom/preview readers source-compatible. */
    val decoderState: ClipDecoderState
        get() = ClipDecoderState.NOT_ATTEMPTED

    /** Cause of an [ClipDecoderState.OPEN_FAILED] outcome, when known. */
    val decoderFailure: Throwable?
        get() = null
}

/** Live VU snapshot (lock-free reads for the Audio Mixer UI). */
data class AudioVuSnapshot(
    val trackPeaks: FloatArray,
    val masterPeak: Float,
    val masterRms: Float,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioVuSnapshot) return false
        return masterPeak == other.masterPeak && masterRms == other.masterRms &&
            trackPeaks.contentEquals(other.trackPeaks)
    }

    override fun hashCode(): Int {
        var r = trackPeaks.contentHashCode()
        r = 31 * r + masterPeak.hashCode()
        r = 31 * r + masterRms.hashCode()
        return r
    }
}

/**
 * Shared preview/export mixer. One instance per playback/export session.
 * [readerFactory] opens a [ClipBlockReader] per clip (lazy, preroll-aware).
 */
class StreamingMultiTrackMixer(
    var plan: TimelineAudioMixPlan,
    private val readerFactory: (ClipMixEntry) -> ClipBlockReader?,
    var masterDsp: MasterDspConfig = plan.master,
    val blockFrames: Int = BLOCK_FRAMES,
    /**
     * Offline/export only: throw when a clip whose decoder failed to open
     * ([ClipDecoderState.OPEN_FAILED]) yields zero frames, instead of silently
     * substituting digital silence for the whole clip window. Defaults to false
     * so live preview (same mixer class) keeps its never-throw behavior.
     */
    private val failOnDecoderOpenFailure: Boolean = false,
) {
    val mixScratch = FloatArray(blockFrames * 2)
    val trackScratch = FloatArray(blockFrames * 2)
    val clipScratch = FloatArray(blockFrames * 2)
    val pcm16Scratch = ShortArray(blockFrames * 2)
    val pcmBytesScratch = ByteArray(blockFrames * 4)
    val masterEqState = FloatArray(16)
    val compState = FloatArray(2)

    private val trackEqStates = HashMap<String, FloatArray>()
    private val readers = HashMap<String, ClipBlockReader>()
    private val readerRing = HashMap<String, FloatRingBuffer>()
    private val zeroFrameStreaks = HashMap<String, Int>()
    private val trackPeaks = FloatArray(plan.tracks.size.coerceAtLeast(1))

    @Volatile
    var masterPeak: Float = 0f
        private set

    @Volatile
    var masterRms: Float = 0f
        private set

    /** Estimated resident bytes of all scratch/ring buffers (< 2 MB by design). */
    fun estimatedRamBytes(): Long {
        var bytes = (mixScratch.size + trackScratch.size + clipScratch.size).toLong() * 4L
        bytes += pcm16Scratch.size * 2L + pcmBytesScratch.size
        bytes += (masterEqState.size + compState.size) * 4L
        bytes += trackEqStates.values.sumOf { it.size.toLong() * 4L }
        bytes += readers.size.toLong() * RING_BYTES_ESTIMATE
        return bytes
    }

    fun vuSnapshot(): AudioVuSnapshot =
        AudioVuSnapshot(trackPeaks.copyOf(minOf(trackPeaks.size, plan.tracks.size)), masterPeak, masterRms)

    /** Reset all DSP state + reader positions for a seek to [positionUs]. */
    fun seekToUs(positionUs: Long) {
        masterEqState.fill(0f)
        compState.fill(0f)
        trackEqStates.values.forEach { it.fill(0f) }
        readerRing.values.forEach { it.clear() }
        zeroFrameStreaks.clear()
        trackPeaks.fill(0f)
        masterPeak = 0f
        masterRms = 0f
        for ((_, reader) in readers) {
            runCatching { reader.seekSourceUs(positionUs) }
        }
    }

    fun updateMixPlan(newPlan: TimelineAudioMixPlan) {
        plan = newPlan
        masterDsp = newPlan.master
        closeReaders()
    }

    fun updateMasterDsp(config: MasterDspConfig) {
        masterDsp = config
    }

    fun close() = closeReaders()

    private fun closeReaders() {
        readers.values.forEach { runCatching { it.close() } }
        readers.clear()
        readerRing.clear()
        zeroFrameStreaks.clear()
    }

    /**
     * Render one block starting at [blockStartUs] into [out] (capacity >= frames*2).
     * Returns frames rendered. Identical math in preview and export by construction.
     */
    fun renderBlock(
        blockStartUs: Long,
        out: FloatArray,
        maxFrames: Int = blockFrames,
    ): Int {
        val frames = maxFrames.coerceIn(0, blockFrames)
        mixScratch.fill(0f)
        val blockEndUs = blockStartUs + frames * 1_000_000L / SAMPLE_RATE_HZ
        val peaks = FloatArray(plan.tracks.size)
        plan.tracks.forEachIndexed { trackIndex, track ->
            renderTrack(track, blockStartUs, blockEndUs, frames, peaks, trackIndex)
        }
        // Master bus: fused HPF/EQ/comp/gain/limiter (1:1 preview/export).
        System.arraycopy(mixScratch, 0, out, 0, frames * 2)
        KinetixAudioNative.processMasterBlockSafe(
            samples = out,
            frameCount = frames,
            sampleRate = SAMPLE_RATE_HZ.toFloat(),
            masterGain = masterDsp.masterGain,
            lowDb = masterDsp.lowDb,
            midDb = masterDsp.midDb,
            highDb = masterDsp.highDb,
            highPassEnabled = masterDsp.highPassEnabled,
            compThresholdDb = masterDsp.compThresholdDb,
            compRatio = masterDsp.compRatio,
            compAttackMs = masterDsp.compAttackMs,
            compReleaseMs = masterDsp.compReleaseMs,
            compMakeupDb = masterDsp.compMakeupDb,
            limiterCeiling = masterDsp.limiterCeiling,
            eqState = masterEqState,
            compState = compState,
        )
        var peak = 0f
        var sumSq = 0.0
        for (i in 0 until frames * 2) {
            val v = out[i]
            if (v.isFinite()) {
                val a = abs(v)
                if (a > peak) peak = a
                sumSq += (v * v).toDouble()
            } else {
                out[i] = 0f
            }
        }
        masterPeak = peak
        masterRms = if (frames > 0) sqrt(sumSq / (frames * 2)).toFloat() else 0f
        for (i in peaks.indices) {
            if (i < trackPeaks.size) trackPeaks[i] = peaks[i]
        }
        return frames
    }

    private fun renderTrack(
        track: TrackMixEntry,
        blockStartUs: Long,
        blockEndUs: Long,
        frames: Int,
        peaks: FloatArray,
        trackIndex: Int,
    ) {
        trackScratch.fill(0f)
        for (clip in track.clips) {
            if (clip.timelineOutUs <= blockStartUs || clip.timelineInUs >= blockEndUs) continue
            renderClipIntoTrack(clip, blockStartUs, frames)
        }
        // Per-track bus EQ (native applyEq when present; harmless no-op on host JVM).
        val bus = track.audioBus
        if (bus.eqLowDb != 0f || bus.eqMidDb != 0f || bus.eqHighDb != 0f) {
            val state = trackEqStates.getOrPut(track.trackId) { FloatArray(12) }
            val view = trackScratch.copyOf(frames * 2)
            runCatching {
                KinetixAudioNative.applyEq(
                    samples = view,
                    lowDb = bus.eqLowDb.coerceIn(-12f, 12f),
                    midDb = bus.eqMidDb.coerceIn(-12f, 12f),
                    highDb = bus.eqHighDb.coerceIn(-12f, 12f),
                    sampleRate = SAMPLE_RATE_HZ.toFloat(),
                    channels = 2,
                    state = state,
                )
                System.arraycopy(view, 0, trackScratch, 0, view.size)
            }
        }
        val gainDb = TimelineAudioMixPlan.dbToGain(bus.volumeDb)
        val (panL, panR) = TimelineAudioMixPlan.panGains(bus.pan)
        var peak = 0f
        for (f in 0 until frames) {
            val i = f * 2
            val l = trackScratch[i] * gainDb * panL
            val r = trackScratch[i + 1] * gainDb * panR
            mixScratch[i] += l
            mixScratch[i + 1] += r
            val a = maxOf(abs(l), abs(r))
            if (a > peak) peak = a
        }
        peaks[trackIndex] = peak
    }

    private fun renderClipIntoTrack(
        clip: ClipMixEntry,
        blockStartUs: Long,
        frames: Int,
    ) {
        // Lazy open with preroll; immediate close after the clip end.
        val needsReader = blockStartUs + frames * 1_000_000L / SAMPLE_RATE_HZ >= clip.timelineInUs - PREROLL_US
        var reader = readers[clip.clipId]
        if (reader == null && needsReader) {
            if (readers.size >= MAX_CONCURRENT_AUDIO_CLIPS) return
            val created = readerFactory(clip)
            if (created == null) {
                if (failOnDecoderOpenFailure) {
                    throw IllegalStateException(
                        "Audio reader factory returned null for clip ${clip.clipId} path=${clip.sourcePath}",
                    )
                }
                return
            }
            reader = created
            readers[clip.clipId] = reader
            readerRing.getOrPut(clip.clipId) { FloatRingBuffer() }
            runCatching { reader.seekSourceUs(sourcePosUsAt(clip, maxOf(blockStartUs, clip.timelineInUs))) }
        }
        if (reader == null) return
        if (blockStartUs >= clip.timelineOutUs) {
            runCatching { reader.close() }
            readers.remove(clip.clipId)
            readerRing.remove(clip.clipId)
            zeroFrameStreaks.remove(clip.clipId)
            return
        }
        val wantFrames = frames
        val ring = readerRing.getOrPut(clip.clipId) { FloatRingBuffer() }
        readClipFrames(clip, reader, ring, wantFrames)
        val got = ring.read(clipScratch, 0, wantFrames * 2) / 2
        if (got > 0) {
            zeroFrameStreaks.remove(clip.clipId)
        } else {
            val streak = (zeroFrameStreaks[clip.clipId] ?: 0) + 1
            zeroFrameStreaks[clip.clipId] = streak
            // Fail loud only on a known decoder-open failure. OPEN_FAILED is a
            // sticky cached state in MediaClipBlockReader (cleared on seek), so a
            // streak threshold of 1 cannot false-fail on transient short reads
            // or EOF from an OPEN reader, nor on legitimate NO_AUDIO_TRACK
            // silence. Preview (failOnDecoderOpenFailure=false) never throws.
            if (failOnDecoderOpenFailure && reader.decoderState == ClipDecoderState.OPEN_FAILED) {
                throw IllegalStateException(
                    "Audio decoder open failed for clip ${clip.clipId} path=${clip.sourcePath} " +
                        "zeroFrameStreak=$streak",
                    reader.decoderFailure,
                )
            }
            return
        }
        val clipGain = TimelineAudioMixPlan.dbToGain(clip.volumeDb)
        val (panL, panR) = TimelineAudioMixPlan.panGains(clip.pan)
        val fadeIn = clip.fadeInUs.coerceAtMost(clip.durationUs)
        val fadeOut = clip.fadeOutUs.coerceAtMost((clip.durationUs - fadeIn).coerceAtLeast(0L))
        for (f in 0 until got) {
            val timelineUs = blockStartUs + f * 1_000_000L / SAMPLE_RATE_HZ
            if (timelineUs < clip.timelineInUs || timelineUs >= clip.timelineOutUs) continue
            var env = 1f
            if (fadeIn > 0 && timelineUs < clip.timelineInUs + fadeIn) {
                val t = ((timelineUs - clip.timelineInUs).toFloat() / fadeIn.toFloat()).coerceIn(0f, 1f)
                env *= 0.5f - 0.5f * cos(PI.toFloat() * t)
            }
            if (fadeOut > 0 && timelineUs >= clip.timelineOutUs - fadeOut) {
                val t = ((timelineUs - (clip.timelineOutUs - fadeOut)).toFloat() / fadeOut.toFloat()).coerceIn(0f, 1f)
                env *= 0.5f + 0.5f * cos(PI.toFloat() * t)
            }
            val g = clipGain * env
            val i = f * 2
            trackScratch[i] += clipScratch[i] * g * panL
            trackScratch[i + 1] += clipScratch[i + 1] * g * panR
        }
    }

    private fun readClipFrames(
        clip: ClipMixEntry,
        reader: ClipBlockReader,
        ring: FloatRingBuffer,
        wantFrames: Int,
    ) {
        var guard = 0
        while (ring.sizeFloats < wantFrames * 2 && guard < 8) {
            guard++
            val n = reader.readStereo48k(clipScratch, wantFrames)
            if (n <= 0) break
            ring.write(clipScratch, 0, n * 2)
        }
    }

    fun sourcePosUsAt(
        clip: ClipMixEntry,
        timelineUs: Long,
    ): Long {
        val offsetUs = (timelineUs - clip.timelineInUs).coerceAtLeast(0L)
        return if (clip.reversed) {
            (clip.sourceOutUs - offsetUs).coerceAtLeast(clip.sourceInUs)
        } else {
            clip.sourceInUs + (offsetUs * clip.speed).toLong()
        }.coerceAtLeast(0L)
    }

    companion object {
        const val BLOCK_FRAMES = 2_048
        const val SAMPLE_RATE_HZ = 48_000
        const val PREROLL_US = 250_000L
        const val MAX_CONCURRENT_AUDIO_CLIPS = 8
        private const val RING_BYTES_ESTIMATE = 64 * 1024L
    }
}

private val ClipMixEntry.durationUs: Long get() = timelineOutUs - timelineInUs

/**
 * Seeds the preview/export resampler from MediaExtractor's KEY_SAMPLE_RATE before
 * the first decoded block; MediaCodec.INFO_OUTPUT_FORMAT_CHANGED still refreshes it.
 */
internal fun seedSourceSampleRate(extractorFormatRate: Int?): Int = extractorFormatRate?.takeIf { it > 0 } ?: 48_000

private const val MEDIA_CLIP_BLOCK_READER_TAG = "KinetixAudioReader"

/** Android [ClipBlockReader]: MediaExtractor/MediaCodec forward streaming, or bounded reversed chunks. */
class MediaClipBlockReader(
    private val entry: ClipMixEntry,
    private val decoderPool: DecoderPool? = null,
) : ClipBlockReader {
    private var extractor: android.media.MediaExtractor? = null
    private var codec: android.media.MediaCodec? = null
    private var lease: DecoderPool.Lease? = null
    private var resampler: StreamingLinearResampler? = null
    private var seededSourceRate: Int = 48_000
    private var pendingPosUs: Long = entry.sourceInUs
    private var exhausted = false
    private var reversedCursorUs: Long = entry.sourceOutUs
    private val chunkBuf = FloatArray(DECODED_CHUNK_FLOATS)

    private var decoderStateInternal: ClipDecoderState = ClipDecoderState.NOT_ATTEMPTED

    private var decoderFailureInternal: Throwable? = null

    override val decoderState: ClipDecoderState get() = decoderStateInternal

    override val decoderFailure: Throwable? get() = decoderFailureInternal

    override fun seekSourceUs(sourceUs: Long) {
        pendingPosUs = sourceUs.coerceAtLeast(0L)
        reversedCursorUs = sourceUs.coerceAtLeast(0L)
        exhausted = false
        // A seek is the one place a cached open failure may be retried (e.g.
        // preview after a pool slot frees). NO_AUDIO_TRACK stays cached: a
        // seek cannot invent an audio track. Between seeks, failures are
        // terminal so blocks never re-probe and leak another codec per retry.
        if (decoderStateInternal == ClipDecoderState.OPEN_FAILED) {
            decoderStateInternal = ClipDecoderState.NOT_ATTEMPTED
            decoderFailureInternal = null
        }
        resampler?.let {
            // Fresh resampler state on seek (bounded, no allocation growth).
            resampler = StreamingLinearResampler(entrySourceRate(), 48_000, 2)
        }
        val ex = extractor
        if (ex != null && !entry.reversed) {
            runCatching { ex.seekTo(pendingPosUs, android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC) }
            codec?.let { safeRestartDecoder(it) }
        }
    }

    private fun entrySourceRate(): Int = seededSourceRate

    override fun readStereo48k(
        out: FloatArray,
        maxFrames: Int,
    ): Int {
        if (exhausted) return 0
        return if (entry.reversed) readReversed(out, maxFrames) else readForward(out, maxFrames)
    }

    private fun readForward(
        out: FloatArray,
        maxFrames: Int,
    ): Int {
        val existing = resampler
        if (existing != null) {
            val drained = existing.drain(maxFrames)
            if (drained.isNotEmpty()) {
                System.arraycopy(drained, 0, out, 0, drained.size)
                return drained.size / 2
            }
        }
        if (!ensureDecoder()) return 0
        // Create the resampler only after the decoder exposes the extractor's
        // KEY_SAMPLE_RATE, so the very first block of a 44.1 kHz / 22.05 kHz clip
        // is resampled at the correct rate (never assumed 48 kHz).
        val rs = resampler ?: StreamingLinearResampler(entrySourceRate(), 48_000, 2).also { resampler = it }
        var drained = rs.drain(maxFrames)
        if (drained.isNotEmpty()) {
            System.arraycopy(drained, 0, out, 0, drained.size)
            return drained.size / 2
        }
        val ex = extractor ?: return 0
        val dec = codec ?: return 0
        val info = android.media.MediaCodec.BufferInfo()
        var inputDone = false
        var guard = 0
        while (guard < 16 && !inputDone) {
            guard++
            val inIndex = dec.dequeueInputBuffer(10_000L)
            if (inIndex >= 0) {
                val buf = dec.getInputBuffer(inIndex)
                val size = if (buf != null) ex.readSampleData(buf, 0) else -1
                if (size < 0) {
                    dec.queueInputBuffer(inIndex, 0, 0, 0L, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    dec.queueInputBuffer(inIndex, 0, size, ex.sampleTime, 0)
                    ex.advance()
                }
            }
            val outIndex = dec.dequeueOutputBuffer(info, 10_000L)
            if (outIndex >= 0) {
                val buffer = dec.getOutputBuffer(outIndex)
                if (buffer != null && info.size > 0) {
                    val byteCount = (info.size / 2) * 2
                    val slice =
                        buffer
                            .duplicate()
                            .apply {
                                position(info.offset)
                                limit(info.offset + byteCount)
                            }.slice()
                            .order(java.nio.ByteOrder.nativeOrder())
                    val shorts = ShortArray(byteCount / 2)
                    slice.asShortBuffer().get(shorts)
                    val fmt = dec.outputFormat
                    val rate =
                        runCatching {
                            fmt.getInteger(
                                android.media.MediaFormat.KEY_SAMPLE_RATE,
                            )
                        }.getOrDefault(48_000)
                    val ch = runCatching { fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)
                    if (rate > 0) rs.setSourceSampleRate(rate)
                    val floats = FloatArray(shorts.size) { shorts[it] / 32768f }
                    val stereo =
                        OfflineAudioResampler.toStereo(
                            floats,
                            ch.coerceAtLeast(1),
                            shorts.size / ch.coerceAtLeast(1),
                        )
                    rs.acceptStereo(stereo)
                }
                dec.releaseOutputBuffer(outIndex, false)
                drained = rs.drain(maxFrames)
                if (drained.isNotEmpty()) break
                if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    exhausted = true
                    break
                }
            } else if (outIndex == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val fmt = dec.outputFormat
                runCatching { rs.setSourceSampleRate(fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)) }
            }
        }
        if (drained.isEmpty()) {
            rs.finish()
            drained = rs.drain(maxFrames)
        }
        if (drained.isNotEmpty()) System.arraycopy(drained, 0, out, 0, drained.size)
        return drained.size / 2
    }

    private fun readReversed(
        out: FloatArray,
        maxFrames: Int,
    ): Int {
        // Bounded ~250 ms chunks walking backward from sourceOutUs.
        val chunkEnd = reversedCursorUs
        if (chunkEnd <= entry.sourceInUs) return 0
        val chunkStart = maxOf(entry.sourceInUs, chunkEnd - REVERSED_CHUNK_US)
        val decoded =
            decodeRangeToStereo48k(entry.sourcePath, chunkStart, chunkEnd - chunkStart)
                ?: return 0.also { exhausted = true }
        // Reverse stereo frame pairs in place.
        val frames = decoded.size / 2
        for (f in 0 until frames / 2) {
            val a = f * 2
            val b = (frames - 1 - f) * 2
            val tl = decoded[a]
            val tr = decoded[a + 1]
            decoded[a] = decoded[b]
            decoded[a + 1] = decoded[b + 1]
            decoded[b] = tl
            decoded[b + 1] = tr
        }
        reversedCursorUs = chunkStart
        val take = minOf(maxFrames * 2, decoded.size)
        if (take > 0) System.arraycopy(decoded, 0, out, 0, take)
        return take / 2
    }

    private fun ensureDecoder(): Boolean {
        if (codec != null && extractor != null) return true
        // Cached terminal outcomes: never re-probe per block. NO_AUDIO_TRACK is
        // legitimate silence; OPEN_FAILED is retried only after a seek.
        if (
            decoderStateInternal == ClipDecoderState.NO_AUDIO_TRACK ||
            decoderStateInternal == ClipDecoderState.OPEN_FAILED
        ) {
            return false
        }
        var ex: android.media.MediaExtractor? = null
        var dec: android.media.MediaCodec? = null
        var acquiredLease: DecoderPool.Lease? = null
        var adopted = false
        return try {
            val newEx = android.media.MediaExtractor()
            ex = newEx
            newEx.setDataSource(entry.sourcePath)
            var trackIdx = -1
            var format: android.media.MediaFormat? = null
            for (i in 0 until newEx.trackCount) {
                val c = newEx.getTrackFormat(i)
                if (c.getString(android.media.MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    trackIdx = i
                    format = c
                    break
                }
            }
            if (trackIdx < 0 || format == null) {
                decoderStateInternal = ClipDecoderState.NO_AUDIO_TRACK
                // Logging is best-effort so a host-JVM stub can never mask the outcome.
                runCatching {
                    Log.d(MEDIA_CLIP_BLOCK_READER_TAG, "no audio track clip=${entry.clipId} path=${entry.sourcePath}")
                }
                return false
            }
            newEx.selectTrack(trackIdx)
            seededSourceRate =
                seedSourceSampleRate(
                    runCatching { format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) }.getOrNull(),
                )
            val mime =
                format.getString(android.media.MediaFormat.KEY_MIME)
                    ?: throw IllegalStateException("audio track has no mime for ${entry.sourcePath}")
            // Lease-or-fail before creating the codec, mirroring
            // SynchronousVideoSource, so audio cannot race video decoders past
            // the shared DecoderPool ceiling at export start.
            if (decoderPool != null) {
                acquiredLease =
                    decoderPool.acquire(entry.sourcePath)
                        ?: throw IllegalStateException("DecoderPool exhausted for ${entry.sourcePath}")
            }
            val newDec = android.media.MediaCodec.createDecoderByType(mime)
            dec = newDec
            newDec.configure(format, null, null, 0)
            newDec.start()
            newEx.seekTo(pendingPosUs, android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            // Only adopt the locals once every fallible step above succeeded.
            extractor = newEx
            codec = newDec
            lease = acquiredLease
            acquiredLease = null
            adopted = true
            decoderStateInternal = ClipDecoderState.OPEN
            decoderFailureInternal = null
            true
        } catch (throwable: Throwable) {
            decoderStateInternal = ClipDecoderState.OPEN_FAILED
            decoderFailureInternal = throwable
            runCatching {
                Log.w(
                    MEDIA_CLIP_BLOCK_READER_TAG,
                    "audio decoder open failed clip=${entry.clipId} path=${entry.sourcePath}",
                    throwable,
                )
            }
            false
        } finally {
            if (!adopted) {
                runCatching { dec?.stop() }
                runCatching { dec?.release() }
                runCatching { ex?.release() }
                acquiredLease?.let { decoderPool?.release(it) }
            }
        }
    }

    private fun safeRestartDecoder(dec: android.media.MediaCodec) {
        runCatching {
            dec.stop()
            dec.start()
        }
    }

    override fun close() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor?.release() }
        codec = null
        extractor = null
        lease?.let { held ->
            lease = null
            decoderPool?.release(held)
        }
        exhausted = true
    }

    companion object {
        private const val REVERSED_CHUNK_US = 250_000L
        private const val DECODED_CHUNK_FLOATS = 48_000
    }
}

/** Decode a bounded source range to 48 kHz stereo floats (used for reversed chunks + WAV paths). */
fun decodeRangeToStereo48k(
    sourcePath: String,
    startUs: Long,
    durationUs: Long,
): FloatArray? {
    val file = File(sourcePath)
    if (sourcePath.endsWith(".wav", ignoreCase = true) && file.isFile) {
        return WavFileReader.readRange(file, startUs, durationUs)
    }
    val extractor = android.media.MediaExtractor()
    var decoder: android.media.MediaCodec? = null
    return try {
        extractor.setDataSource(sourcePath)
        var trackIdx = -1
        var format: android.media.MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val c = extractor.getTrackFormat(i)
            if (c.getString(android.media.MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                trackIdx = i
                format = c
                break
            }
        }
        if (trackIdx < 0 || format == null) return null
        extractor.selectTrack(trackIdx)
        val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: return null
        var srcRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
        var srcCh = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
        val dec = android.media.MediaCodec.createDecoderByType(mime)
        decoder = dec
        dec.configure(format, null, null, 0)
        dec.start()
        extractor.seekTo(startUs.coerceAtLeast(0L), android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val collected = ArrayList<Float>()
        val info = android.media.MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        val endUs = startUs + durationUs
        var guard = 0
        while (!outputDone && guard++ < 512) {
            if (!inputDone) {
                val inIndex = dec.dequeueInputBuffer(10_000L)
                if (inIndex >= 0) {
                    val buf = dec.getInputBuffer(inIndex)
                    val size = if (buf != null) extractor.readSampleData(buf, 0) else -1
                    if (size < 0 || (durationUs > 0 && extractor.sampleTime >= endUs)) {
                        dec.queueInputBuffer(inIndex, 0, 0, 0L, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        dec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = dec.dequeueOutputBuffer(info, 10_000L)
            if (outIndex >= 0) {
                val buffer = dec.getOutputBuffer(outIndex)
                if (buffer != null && info.size > 0) {
                    val byteCount = (info.size / 2) * 2
                    val slice =
                        buffer
                            .duplicate()
                            .apply {
                                position(info.offset)
                                limit(info.offset + byteCount)
                            }.slice()
                            .order(java.nio.ByteOrder.nativeOrder())
                    val shorts = ShortArray(byteCount / 2)
                    slice.asShortBuffer().get(shorts)
                    val floats = FloatArray(shorts.size) { shorts[it] / 32768f }
                    val stereo = OfflineAudioResampler.toStereo(floats, srcCh, shorts.size / srcCh)
                    for (v in stereo) collected.add(v)
                }
                dec.releaseOutputBuffer(outIndex, false)
                if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            } else if (outIndex == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val fmt = dec.outputFormat
                srcRate =
                    runCatching { fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(srcRate)
                srcCh = runCatching { fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(srcCh)
            }
        }
        val stereo = collected.toFloatArray()
        if (srcRate == 48_000) stereo else OfflineAudioResampler.resample(stereo, srcRate, 2, 48_000)
    } catch (throwable: Throwable) {
        runCatching {
            Log.w(MEDIA_CLIP_BLOCK_READER_TAG, "decodeRange failed path=$sourcePath startUs=$startUs", throwable)
        }
        null
    } finally {
        runCatching { decoder?.stop() }
        runCatching { decoder?.release() }
        runCatching { extractor.release() }
    }
}

/** Minimal 16-bit PCM WAV range reader (TASK-009A extracted stems feed A* tracks). */
object WavFileReader {
    fun readRange(
        file: File,
        startUs: Long,
        durationUs: Long,
    ): FloatArray? {
        val fis = file.inputStream()
        fis.use { input ->
            val header = ByteArray(44)
            if (input.read(header) < 44) return null
            val mark = String(header, 0, 4, Charsets.US_ASCII)
            if (mark != "RIFF") return null
            val channels = (header[22].toInt() and 0xFF) or ((header[23].toInt() and 0xFF) shl 8)
            val rate =
                (header[24].toInt() and 0xFF) or ((header[25].toInt() and 0xFF) shl 8) or
                    ((header[26].toInt() and 0xFF) shl 16) or ((header[27].toInt() and 0xFF) shl 24)
            if (channels <= 0 || rate <= 0) return null
            var skipFrames = (startUs * rate / 1_000_000L).coerceAtLeast(0L)
            var toSkip = skipFrames * channels * 2L
            while (toSkip > 0) {
                val skipped = input.skip(toSkip)
                if (skipped <= 0) break
                toSkip -= skipped
            }
            val wantFrames = if (durationUs > 0) (durationUs * 48_000L / 1_000_000L).toInt() else 48_000
            val raw = ByteArray(wantFrames.coerceAtMost(48_000 * 2) * channels * 2)
            var read = 0
            while (read < raw.size) {
                val n = input.read(raw, read, raw.size - read)
                if (n < 0) break
                read += n
            }
            if (read < 4) return FloatArray(0)
            val totalShorts = read / 2
            val floats =
                FloatArray(totalShorts) { i ->
                    val lo = raw[i * 2].toInt() and 0xFF
                    val hi = raw[i * 2 + 1].toInt()
                    ((hi shl 8) or lo).toShort() / 32768f
                }
            val srcFrames = totalShorts / channels
            val stereo = OfflineAudioResampler.toStereo(floats, channels, srcFrames)
            return if (rate == 48_000) stereo else OfflineAudioResampler.resample(stereo, rate, 2, 48_000)
        }
    }
}
