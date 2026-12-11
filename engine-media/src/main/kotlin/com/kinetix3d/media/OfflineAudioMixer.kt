/*
 * Kinetix3D Studio — :engine-media
 *
 * Offline audio mixing for export/stem rendering. Pure-JVM testable helpers
 * (linear PCM resampling to 48 kHz stereo, 5 ms raised-cosine cut crossfades,
 * multi-clip scheduling against original sources) plus an Android
 * MediaExtractor / MediaCodec streaming mixer that processes bounded
 * 2048-frame stereo float blocks and runs the existing Rust DSP chain
 * (KinetixAudioNative.applyEq / applyCompressor / applyGainAndLimit,
 * KINETIX_AUDIO_ABI_VERSION = 4).
 */

package com.kinetix3d.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** 48 kHz stereo target. */
const val OFFLINE_OUTPUT_SAMPLE_RATE: Int = 48_000

/** Stereo output. */
const val OFFLINE_OUTPUT_CHANNELS: Int = 2

/** Bounded streaming block size in stereo frames (safe on 2 GB Tier-3 & 8 GB phones). */
const val OFFLINE_BLOCK_FRAMES: Int = 2_048

private const val AUDIO_DIAG_TAG = "KinetixAudioDiag"

/**
 * Linear PCM resampler from an arbitrary source sample rate and channel count
 * to 48_000 Hz stereo. Mono is upmixed to stereo; >2-channel sources are
 * downmixed to stereo. Pure JVM, no Android.
 */
object OfflineAudioResampler {
    const val OUTPUT_SAMPLE_RATE: Int = OFFLINE_OUTPUT_SAMPLE_RATE
    const val OUTPUT_CHANNELS: Int = OFFLINE_OUTPUT_CHANNELS

    /**
     * Resamples interleaved [input] (length = frames * [sourceChannels]) from
     * [sourceSampleRate] to [outputSampleRate] stereo. Linear interpolation
     * between adjacent source frames; end-of-signal holds the last frame.
     */
    fun resample(
        input: FloatArray,
        sourceSampleRate: Int,
        sourceChannels: Int,
        outputSampleRate: Int = OUTPUT_SAMPLE_RATE,
    ): FloatArray {
        val channels = sourceChannels.coerceAtLeast(1)
        val srcRate = sourceSampleRate.coerceAtLeast(1)
        val dstRate = outputSampleRate.coerceAtLeast(1)
        if (input.isEmpty()) return FloatArray(0)

        val srcFrames = input.size / channels
        if (srcFrames <= 0) return FloatArray(0)

        val outFrames =
            if (srcRate == dstRate) {
                srcFrames
            } else {
                max(1, (srcFrames.toLong() * dstRate / srcRate).toInt())
            }

        // Channel conversion is independent of rate.
        val stereo = toStereo(input, channels, srcFrames)
        val out = FloatArray(outFrames * OUTPUT_CHANNELS)

        val rateRatio = srcRate.toDouble() / dstRate.toDouble()
        for (frame in 0 until outFrames) {
            val srcPos = frame.toDouble() * rateRatio
            val srcFloor = floor(srcPos).toInt().coerceIn(0, srcFrames - 1)
            val srcCeil = min(srcFloor + 1, srcFrames - 1)
            val frac = (srcPos - srcFloor).toFloat()
            val base0 = srcFloor * OUTPUT_CHANNELS
            val base1 = srcCeil * OUTPUT_CHANNELS
            val l0 = stereo[base0]
            val r0 = stereo[base0 + 1]
            val l1 = stereo[base1]
            val r1 = stereo[base1 + 1]
            val outBase = frame * OUTPUT_CHANNELS
            out[outBase] = l0 + (l1 - l0) * frac
            out[outBase + 1] = r0 + (r1 - r0) * frac
        }
        return out
    }

    /** Convenience: resample arbitrary PCM to 48_000 Hz stereo. */
    fun toStereo48k(
        input: FloatArray,
        sourceSampleRate: Int,
        sourceChannels: Int,
    ): FloatArray = resample(input, sourceSampleRate, sourceChannels, OUTPUT_SAMPLE_RATE)

    /** Converts an interleaved multi-channel buffer to interleaved stereo. */
    fun toStereo(
        input: FloatArray,
        channels: Int,
        frames: Int,
    ): FloatArray {
        val ch = channels.coerceAtLeast(1)
        val frameCount = min(frames, input.size / ch)
        val out = FloatArray(frameCount * OUTPUT_CHANNELS)
        for (frame in 0 until frameCount) {
            val base = frame * ch
            val stereo = downmixFrame(input, base, ch)
            out[frame * OUTPUT_CHANNELS] = stereo.first
            out[frame * OUTPUT_CHANNELS + 1] = stereo.second
        }
        return out
    }

    /**
     * Maps one frame's [channels] samples to stereo. mono→stereo upmix;
     * stereo→stereo passthrough; >2-channel downmix folds extra channels
     * equally into both L/R and renormalizes.
     */
    fun downmixFrame(
        input: FloatArray,
        offset: Int,
        channels: Int,
    ): Pair<Float, Float> {
        val ch = channels.coerceAtLeast(1)
        if (offset < 0 || offset + ch > input.size) return 0f to 0f
        return when (ch) {
            1 -> {
                val s = input[offset]
                s to s
            }

            2 -> {
                input[offset] to input[offset + 1]
            }

            else -> {
                val left = input[offset]
                val right = input[offset + 1]
                var extraSum = 0f
                for (i in 2 until ch) extraSum += input[offset + i]
                val extra = extraSum / (ch - 2).toFloat()
                // Preserve L/R base, fold extras into both, renormalize.
                ((left + extra) * 0.5f) to ((right + extra) * 0.5f)
            }
        }
    }
}

/**
 * 5 ms (240-sample at 48 kHz) raised-cosine cut-boundary micro-crossfade.
 * Pure JVM.
 */
object AudioCrossfade {
    const val FADE_MILLIS: Int = 5
    const val FADE_SAMPLES_48K: Int = 240

    /** Samples of crossfade at [outputSampleRate]; 240 at 48 kHz. */
    fun fadeSamples(outputSampleRate: Int = OFFLINE_OUTPUT_SAMPLE_RATE): Int =
        (FADE_MILLIS.toLong() * outputSampleRate.coerceAtLeast(1) / 1_000L).toInt().coerceAtLeast(1)

    /** Raised-cosine weight: 0→1 smoothly, `0.5` at the midpoint. [progress] in 0..1. */
    fun raisedCosine(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return 0.5f - 0.5f * cos(PI.toFloat() * t)
    }

    /** Weight `w` applied to the incoming segment at [sampleIndex] of [totalSamples]. */
    fun raisedCosineWeight(
        sampleIndex: Int,
        totalSamples: Int,
    ): Float {
        if (totalSamples <= 1) return 1f
        return raisedCosine(sampleIndex.toFloat() / (totalSamples - 1).toFloat())
    }

    /**
     * Overlap-crossfades [first] (end of segment A) against [second] (start of
     * segment B). Both hold [fadeSamples] frames * [channels]; output is the
     * same length, `first * (1 - w) + second * w` with raised-cosine `w`.
     */
    fun crossfade(
        first: FloatArray,
        second: FloatArray,
        fadeSamples: Int = FADE_SAMPLES_48K,
        channels: Int = OFFLINE_OUTPUT_CHANNELS,
    ): FloatArray {
        val ch = channels.coerceAtLeast(1)
        val frames = fadeSamples.coerceAtLeast(1)
        val total = frames * ch
        val out = FloatArray(total)
        val a = if (first.size >= total) first else first.copyOf(total)
        val b = if (second.size >= total) second else second.copyOf(total)
        for (frame in 0 until frames) {
            val w = raisedCosineWeight(frame, frames)
            val inv = 1f - w
            for (c in 0 until ch) {
                val i = frame * ch + c
                out[i] = a[i] * inv + b[i] * w
            }
        }
        return out
    }

    /**
     * Returns a copy of [buffer] with a [fadeSamples]-frame raised-cosine
     * crossfade applied across a cut boundary at [cutIndex] (interleaved
     * [channels]). Blends `fadeSamples` frames before the cut with
     * `fadeSamples` frames after; padding clamps at buffer edges.
     */
    fun applyCutCrossfade(
        buffer: FloatArray,
        cutIndex: Int,
        fadeSamples: Int = FADE_SAMPLES_48K,
        channels: Int = OFFLINE_OUTPUT_CHANNELS,
    ): FloatArray {
        val ch = channels.coerceAtLeast(1)
        val frames = fadeSamples.coerceAtLeast(1)
        val need = frames * ch
        val cut = cutIndex.coerceIn(0, buffer.size)
        val tailStart = max(0, cut - need)
        val tailRaw = buffer.copyOfRange(tailStart, cut)
        val headRaw = buffer.copyOfRange(cut, min(buffer.size, cut + need))

        val tail = FloatArray(need)
        val head = FloatArray(need)
        // Right-align tail before cut; pad left with first available sample.
        if (tailRaw.isNotEmpty()) {
            System.arraycopy(tailRaw, 0, tail, need - tailRaw.size, tailRaw.size)
            val fill = tailRaw[0]
            for (i in 0 until need - tailRaw.size) tail[i] = fill
        }
        // Left-align head after cut; pad right with last available sample.
        if (headRaw.isNotEmpty()) {
            System.arraycopy(headRaw, 0, head, 0, headRaw.size)
            val fill = headRaw[headRaw.size - 1]
            for (i in headRaw.size until need) head[i] = fill
        }

        val blended = crossfade(tail, head, frames, ch)
        val out = buffer.copyOf()
        val outStart = max(0, cut - need)
        val region = min(need, out.size - outStart)
        System.arraycopy(blended, 0, out, outStart, region)
        return out
    }
}

/** One original-source audio clip for offline scheduling. */
data class AudioClipSource(
    val clipId: String,
    val sourcePath: String,
    val timelineInUs: Long,
    val timelineOutUs: Long,
    val sourceInUs: Long = 0L,
    /** Source end µs; <= sourceInUs means unspecified (don't clamp). */
    val sourceOutUs: Long = 0L,
    val gain: Float = 1.0f,
    val reversed: Boolean = false,
)

/** One resolved active audio segment inside a render window. */
data class AudioSegment(
    val clipId: String,
    val sourcePath: String,
    /** Absolute timeline start (µs), clipped to the window. */
    val timelineStartUs: Long,
    /** Absolute timeline end (µs), clipped to the window. */
    val timelineEndUs: Long,
    /** Segment start relative to the render window start (µs). */
    val outputStartUs: Long,
    /** Segment end relative to the render window start (µs). */
    val outputEndUs: Long,
    /** Source position (µs) of [timelineStartUs]. */
    val sourceStartUs: Long,
    /** Source position (µs) of [timelineEndUs]. */
    val sourceEndUs: Long,
    val gain: Float,
)

/**
 * Resolves active audio segments inside `[startUs, startUs + rangeUs]`,
 * enforcing original-source resolution (never a proxy) per segment via
 * [ProxyDecisionPolicy.assertNotProxyPath]. Pure JVM.
 */
object MultiClipAudioPlan {
    fun resolve(
        clips: List<AudioClipSource>,
        startUs: Long,
        rangeUs: Long,
    ): List<AudioSegment> {
        val windowStart = startUs
        val windowEnd = startUs + rangeUs.coerceAtLeast(0L)
        if (windowEnd <= windowStart) return emptyList()

        val segments = ArrayList<AudioSegment>()
        for (clip in clips) {
            if (clip.timelineOutUs <= windowStart) continue
            if (clip.timelineInUs >= windowEnd) continue

            // Original-source resolution: reject proxy paths for audio.
            ProxyDecisionPolicy.assertNotProxyPath(clip.sourcePath, "audio")

            val clipLenUs = clip.timelineOutUs - clip.timelineInUs
            if (clipLenUs <= 0L) continue

            val overlapStart = max(clip.timelineInUs, windowStart)
            val overlapEnd = min(clip.timelineOutUs, windowEnd)
            if (overlapStart >= overlapEnd) continue

            val effectiveSourceOut =
                if (clip.sourceOutUs > clip.sourceInUs) {
                    clip.sourceOutUs
                } else {
                    clip.sourceInUs + clipLenUs
                }

            val offsetIn = overlapStart - clip.timelineInUs
            val offsetOut = overlapEnd - clip.timelineInUs
            val sourceStart: Long
            val sourceEnd: Long
            if (clip.reversed) {
                sourceStart = (effectiveSourceOut - offsetOut).coerceAtLeast(clip.sourceInUs)
                sourceEnd = (effectiveSourceOut - offsetIn).coerceAtMost(effectiveSourceOut)
            } else {
                sourceStart = (clip.sourceInUs + offsetIn).coerceAtMost(effectiveSourceOut)
                sourceEnd = (clip.sourceInUs + offsetOut).coerceAtMost(effectiveSourceOut)
            }

            segments.add(
                AudioSegment(
                    clipId = clip.clipId,
                    sourcePath = clip.sourcePath,
                    timelineStartUs = overlapStart,
                    timelineEndUs = overlapEnd,
                    outputStartUs = overlapStart - windowStart,
                    outputEndUs = overlapEnd - windowStart,
                    sourceStartUs = sourceStart,
                    sourceEndUs = sourceEnd,
                    gain = clip.gain,
                ),
            )
        }
        segments.sortBy { it.timelineStartUs }
        return segments
    }
}

/**
 * Android streaming offline mixer. Decodes original-source audio with
 * MediaExtractor / MediaCodec, emits bounded [OFFLINE_BLOCK_FRAMES]-frame
 * stereo float blocks at 48 kHz, applies per-clip gain + 5 ms raised-cosine
 * cut crossfades, and runs KinetixAudioNative.applyEq / applyCompressor /
 * applyGainAndLimit (KINETIX_AUDIO_ABI_VERSION = 4 preserved).
 */
class OfflineAudioMixer(
    private val outputSampleRate: Int = OFFLINE_OUTPUT_SAMPLE_RATE,
    private val eqLowDb: Float = 0f,
    private val eqMidDb: Float = 0f,
    private val eqHighDb: Float = 0f,
    private val compressorThreshold: Float = 0.7f,
    private val compressorRatio: Float = 4f,
    private val compressorAttackSeconds: Float = 0.01f,
    private val compressorReleaseSeconds: Float = 0.1f,
    private val outputLimit: Float = 0.98f,
    private val blockFrames: Int = OFFLINE_BLOCK_FRAMES,
    decoderPool: DecoderPool? = null,
) {
    /**
     * Shared decoder pool gating every audio decoder this mixer creates
     * (lease-or-fail, released on reader close / decode finish). Null means
     * ungated legacy behavior (tests, non-Kinetix hosts). An export session may
     * set this before calling [mix]/[mixToPcmConsumer] when it owns the pool;
     * it must not be changed while a mix is running on this instance.
     */
    @Volatile
    var decoderPool: DecoderPool? = decoderPool

    /** Per-clip native DSP state (EQ 12 floats + compressor 1 float). */
    class NativeDspState {
        val eqState = FloatArray(12)
        val compressorState = FloatArray(1)
    }

    /**
     * Streams one original-source clip segment as 48 kHz stereo blocks.
     * [sink] receives bounded [blockFrames]-frame stereo float blocks
     * (final block may be short). Never assumes 48 kHz stereo input — reads
     * actual KEY_SAMPLE_RATE / KEY_CHANNEL_COUNT from MediaCodec outputFormat
     * on INFO_OUTPUT_FORMAT_CHANGED. Applies clip [gain] + Rust DSP chain.
     */
    fun mixClip(
        sourcePath: String,
        rangeUs: Long,
        gain: Float,
        sourceInUs: Long = 0L,
        sink: (FloatArray) -> Unit,
    ) {
        // Original-source resolution: audio must not use a proxy.
        ProxyDecisionPolicy.assertNotProxyPath(sourcePath, "audio")
        val dsp = NativeDspState()
        val blockSamples = blockFrames * OFFLINE_OUTPUT_CHANNELS
        // Primitive ring buffer (TASK-P0D §1.1): no ArrayList<Float>, no O(N^2) removeAt(0).
        val pending = FloatRingBuffer(blockSamples * 8)
        val block = FloatArray(blockSamples)
        renderStereo48k(
            sourcePath = sourcePath,
            seekToUs = sourceInUs,
            durationUs = rangeUs,
            gain = gain,
            outputSampleRate = outputSampleRate,
            blockFrames = blockFrames,
        ) { raw ->
            pending.write(raw)
            while (pending.sizeFloats >= blockSamples) {
                val read = pending.read(block, 0, blockSamples)
                if (read <= 0) break
                sink(applyNative(block.copyOf(read), dsp))
            }
        }
        // Final short block.
        if (pending.sizeFloats > 0) {
            val tail = FloatArray(pending.sizeFloats)
            val read = pending.read(tail, 0, tail.size)
            if (read > 0) sink(applyNative(tail.copyOf(read), dsp))
        }
    }

    /** Full multi-clip mix over a window; crossfades at clip cuts; bounded blocks. */
    fun mix(
        clips: List<AudioClipSource>,
        startUs: Long,
        rangeUs: Long,
        sink: (FloatArray) -> Unit,
    ) {
        val plan = MultiClipAudioPlan.resolve(clips, startUs, rangeUs)
        runCatching {
            Log.d(
                AUDIO_DIAG_TAG,
                "mix legacy start clips=${clips.map { it.sourcePath }} segments=${plan.size} " +
                    "startUs=$startUs rangeUs=$rangeUs pool=${decoderPool != null}",
            )
        }
        val combined = ArrayList<Float>()
        val boundaries = ArrayList<Int>() // interleaved-sample offsets of clip cuts
        for ((index, segment) in plan.withIndex()) {
            val segBlocks = ArrayList<FloatArray>()
            mixClip(
                sourcePath = segment.sourcePath,
                rangeUs = segment.outputEndUs - segment.outputStartUs,
                gain = segment.gain,
                sourceInUs = segment.sourceStartUs,
                sink = { block -> segBlocks.add(block) },
            )
            runCatching {
                var segPeak = 0f
                for (block in segBlocks) {
                    for (v in block) {
                        val a = abs(v)
                        if (a > segPeak) segPeak = a
                    }
                }
                Log.d(
                    AUDIO_DIAG_TAG,
                    "mix legacy segment=$index path=${segment.sourcePath} gain=${segment.gain} " +
                        "frames=${segBlocks.sumOf { it.size / 2 }} peak=$segPeak",
                )
            }
            if (index > 0) boundaries.add(combined.size)
            combined.addAll(flatten(segBlocks).toList())
        }
        var out = combined.toFloatArray()
        // 240-sample raised-cosine micro-crossfade at each clip cut boundary.
        val fade = AudioCrossfade.fadeSamples(outputSampleRate) * OFFLINE_OUTPUT_CHANNELS
        if (fade > 0) {
            for (boundary in boundaries) {
                if (boundary <= 0 || boundary >= out.size) continue
                out =
                    AudioCrossfade.applyCutCrossfade(
                        out,
                        boundary,
                        fade / OFFLINE_OUTPUT_CHANNELS,
                        OFFLINE_OUTPUT_CHANNELS,
                    )
            }
        }
        // Emit bounded blocks.
        val blockSamples = blockFrames * OFFLINE_OUTPUT_CHANNELS
        var pos = 0
        var emittedFrames = 0L
        var emittedBlocks = 0L
        var emittedPeak = 0f
        while (pos < out.size) {
            val end = min(pos + blockSamples, out.size)
            val chunk = out.copyOfRange(pos, end)
            for (v in chunk) {
                val a = abs(v)
                if (a > emittedPeak) emittedPeak = a
            }
            emittedFrames += chunk.size / 2
            emittedBlocks++
            sink(chunk)
            pos = end
        }
        runCatching {
            Log.d(
                AUDIO_DIAG_TAG,
                "mix legacy end emittedFrames=$emittedFrames blocks=$emittedBlocks peak=$emittedPeak",
            )
        }
    }

    /** Applies finite guard + the Rust DSP chain to a stereo block. */
    fun applyNative(
        block: FloatArray,
        dsp: NativeDspState?,
    ): FloatArray {
        val samples = block
        for (i in samples.indices) {
            if (!samples[i].isFinite()) samples[i] = 0f
        }
        runCatching {
            KinetixAudioNative.applyEq(
                samples = samples,
                lowDb = eqLowDb,
                midDb = eqMidDb,
                highDb = eqHighDb,
                sampleRate = outputSampleRate.toFloat(),
                channels = OFFLINE_OUTPUT_CHANNELS,
                state = dsp?.eqState ?: FloatArray(12),
            )
        }
        runCatching {
            KinetixAudioNative.applyCompressor(
                samples = samples,
                threshold = compressorThreshold,
                ratio = compressorRatio,
                attackSeconds = compressorAttackSeconds,
                releaseSeconds = compressorReleaseSeconds,
                sampleRate = outputSampleRate.toFloat(),
                state = dsp?.compressorState ?: FloatArray(1),
            )
        }
        runCatching { KinetixAudioNative.applyGainAndLimit(samples, 1f, outputLimit) }
        return samples
    }

    /**
     * Core Android MediaExtractor / MediaCodec decode. Emits bounded stereo
     * 48 kHz raw float blocks. Reads actual source KEY_SAMPLE_RATE &
     * KEY_CHANNEL_COUNT; slices every decoded ByteBuffer as
     * `buffer.duplicate().apply { position(info.offset); limit(info.offset + (info.size / 2) * 2) }.slice().order(ByteOrder.nativeOrder())`.
     */
    private fun renderStereo48k(
        sourcePath: String,
        seekToUs: Long,
        durationUs: Long,
        gain: Float,
        outputSampleRate: Int,
        blockFrames: Int,
        sink: (FloatArray) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var lease: DecoderPool.Lease? = null
        var diagNoTrack = false
        var diagNoMime = false
        var diagEmittedFrames = 0L
        var diagPeak = 0f
        var diagFailure: Throwable? = null
        try {
            extractor.setDataSource(sourcePath)
            val track =
                (0 until extractor.trackCount).firstOrNull { i ->
                    extractor
                        .getTrackFormat(i)
                        .getString(MediaFormat.KEY_MIME)
                        .orEmpty()
                        .startsWith("audio/")
                }
            if (track == null) {
                diagNoTrack = true
                return
            }
            extractor.selectTrack(track)
            val inputFormat = extractor.getTrackFormat(track)
            val mime =
                inputFormat.getString(MediaFormat.KEY_MIME)
                    ?: run {
                        diagNoMime = true
                        return
                    }

            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
            var srcChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            // Lease-or-fail before creating the codec (mirrors the streaming
            // reader); released in finally on every exit, including early returns.
            decoderPool?.let { pool ->
                lease =
                    pool.acquire(sourcePath)
                        ?: throw IllegalStateException("DecoderPool exhausted for $sourcePath")
            }
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            extractor.seekTo(seekToUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val info = MediaCodec.BufferInfo()
            val resampler = StreamingLinearResampler(srcSampleRate, outputSampleRate, srcChannels)
            val blockSamples = blockFrames * OFFLINE_OUTPUT_CHANNELS
            val pending = FloatRingBuffer(blockSamples * 8)

            // Cap emitted frames to the requested range (durationUs > 0); decoding
            // previously ran seek->EOF regardless of the requested window.
            var emittedFrames = 0L
            val maxOutputFrames =
                if (durationUs > 0) {
                    durationUs * outputSampleRate / 1_000_000L
                } else {
                    Long.MAX_VALUE
                }
            val endUs = seekToUs.coerceAtLeast(0L) + durationUs

            fun emit(block: FloatArray) {
                if (emittedFrames >= maxOutputFrames) return
                val frames = block.size / OFFLINE_OUTPUT_CHANNELS
                val take = minOf(frames, (maxOutputFrames - emittedFrames).toInt())
                if (take <= 0) return
                for (i in 0 until take * OFFLINE_OUTPUT_CHANNELS) {
                    val a = abs(block[i])
                    if (a > diagPeak) diagPeak = a
                }
                sink(if (take == frames) block else block.copyOf(take * OFFLINE_OUTPUT_CHANNELS))
                emittedFrames += take
                diagEmittedFrames = emittedFrames
            }

            var inputDone = false
            var outputDone = false
            val timeoutUs = 10_000L

            while (!outputDone && emittedFrames < maxOutputFrames) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(timeoutUs)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex)
                        val size = if (buf != null) extractor.readSampleData(buf, 0) else -1
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            if (durationUs > 0 && pts >= endUs) {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, timeoutUs)
                if (outIndex >= 0) {
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null && info.size > 0) {
                        // Slice every decoded ByteBuffer exactly as required.
                        val byteCount = (info.size / 2) * 2
                        val slice =
                            buffer
                                .duplicate()
                                .apply {
                                    position(info.offset)
                                    limit(info.offset + byteCount)
                                }.slice()
                                .order(ByteOrder.nativeOrder())
                        val shorts = ShortArray(byteCount / 2)
                        slice.asShortBuffer().get(shorts)
                        val ch = srcChannels.coerceAtLeast(1)
                        val frames = shorts.size / ch
                        val pcmFloats = FloatArray(shorts.size) { shorts[it] / 32768f }
                        val stereoSource = OfflineAudioResampler.toStereo(pcmFloats, ch, frames)
                        for (i in stereoSource.indices) stereoSource[i] *= gain
                        resampler.acceptStereo(stereoSource)
                        // Drain bounded output blocks.
                        var block = resampler.drain(blockFrames)
                        while (block.isNotEmpty()) {
                            pending.write(block)
                            while (pending.sizeFloats >= blockSamples) {
                                val outBlock = FloatArray(blockSamples)
                                pending.read(outBlock, 0, blockSamples)
                                emit(outBlock)
                            }
                            block = resampler.drain(blockFrames)
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (end) outputDone = true
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Read ACTUAL sample rate & channel count; never assume 48 kHz stereo.
                    val outFmt = codec.outputFormat
                    val newRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val newChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (newRate > 0 && newRate != srcSampleRate) {
                        srcSampleRate = newRate
                        resampler.setSourceSampleRate(srcSampleRate)
                    }
                    if (newChannels > 0) srcChannels = newChannels
                }
            }
            // Flush remaining.
            resampler.finish()
            var tail = resampler.drain(blockFrames)
            while (tail.isNotEmpty()) {
                pending.write(tail)
                while (pending.sizeFloats >= blockSamples) {
                    val outBlock = FloatArray(blockSamples)
                    pending.read(outBlock, 0, blockSamples)
                    emit(outBlock)
                }
                tail = resampler.drain(blockFrames)
            }
            val rem = resampler.drainAll()
            if (rem.isNotEmpty()) pending.write(rem)
            while (pending.sizeFloats >= blockSamples) {
                val outBlock = FloatArray(blockSamples)
                pending.read(outBlock, 0, blockSamples)
                emit(outBlock)
            }
            if (pending.sizeFloats > 0) {
                val last = FloatArray(pending.sizeFloats)
                pending.read(last, 0, last.size)
                emit(last)
            }
        } catch (throwable: Throwable) {
            diagFailure = throwable
            throw throwable
        } finally {
            runCatching {
                Log.d(
                    AUDIO_DIAG_TAG,
                    "renderStereo48k end path=$sourcePath noTrack=$diagNoTrack noMime=$diagNoMime " +
                        "emittedFrames=$diagEmittedFrames peak=$diagPeak gain=$gain failure=$diagFailure",
                )
            }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
            lease?.let { held ->
                lease = null
                decoderPool?.release(held)
            }
        }
    }

    /**
     * Streaming multi-track mix (TASK-P0D §1.4): renders [plan] through the
     * shared [StreamingMultiTrackMixer] in 2048-frame blocks and delivers each
     * block as little-endian PCM16 bytes (reused buffer owned by the mixer;
     * [onBlockPcm16] must consume synchronously). Identical math to preview.
     */
    fun mixToPcmConsumer(
        plan: TimelineAudioMixPlan,
        startUs: Long,
        endUs: Long,
        onBlockPcm16: (bytes: ByteArray, offset: Int, length: Int) -> Unit,
        isCancelled: () -> Boolean = { false },
    ): Long {
        // Offline/export path: pooled readers + fail loud on decoder-open
        // failure (preview constructs its mixer with the default false).
        // Readers also get the bounded first-frame wait: export has no
        // realtime deadline, and a cold-start codec under burst contention
        // must not be misread as starved within the normal 16-round budget.
        val mixer =
            StreamingMultiTrackMixer(
                plan,
                readerFactory = { entry ->
                    MediaClipBlockReader(entry, decoderPool, boundedFirstFrameWait = true)
                },
                failOnDecoderOpenFailure = true,
            )
        var framesWritten = 0L
        var blocksWritten = 0L
        var peak = 0f
        var failure: Throwable? = null
        val planClips = plan.tracks.flatMap { it.clips }
        runCatching {
            Log.d(
                AUDIO_DIAG_TAG,
                "mixToPcmConsumer start tracks=${plan.tracks.size} clips=${planClips.size} " +
                    "paths=${planClips.map { it.sourcePath }} masterGain=${plan.master.masterGain} " +
                    "startUs=$startUs endUs=$endUs pool=${decoderPool != null}",
            )
        }
        try {
            var blockStartUs = startUs.coerceAtLeast(0L)
            val blockScratch = FloatArray(mixer.blockFrames * 2)
            while (blockStartUs < endUs && !isCancelled()) {
                val frames = mixer.renderBlock(blockStartUs, blockScratch)
                if (frames <= 0) break
                // Float -> PCM16 LE into the mixer's reusable scratch.
                for (i in 0 until frames * 2) {
                    val v = blockScratch[i].let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
                    val a = abs(v)
                    if (a > peak) peak = a
                    mixer.pcm16Scratch[i] = (v * 32767f).toInt().toShort()
                }
                val bytes = frames * 2 * 2
                for (i in 0 until frames * 2) {
                    val s = mixer.pcm16Scratch[i].toInt()
                    mixer.pcmBytesScratch[i * 2] = (s and 0xFF).toByte()
                    mixer.pcmBytesScratch[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                }
                onBlockPcm16(mixer.pcmBytesScratch, 0, bytes)
                framesWritten += frames
                blocksWritten++
                blockStartUs += frames * 1_000_000L / OFFLINE_OUTPUT_SAMPLE_RATE
            }
        } catch (throwable: Throwable) {
            failure = throwable
            throw throwable
        } finally {
            runCatching {
                Log.d(
                    AUDIO_DIAG_TAG,
                    "mixToPcmConsumer end tracks=${plan.tracks.size} clips=${planClips.size} " +
                        "framesWritten=$framesWritten blocks=$blocksWritten peak=$peak failure=$failure",
                )
            }
            mixer.close()
        }
        return framesWritten
    }

    private fun flatten(blocks: List<FloatArray>): FloatArray {
        val total = blocks.sumOf { it.size }
        val out = FloatArray(total)
        var pos = 0
        for (b in blocks) {
            System.arraycopy(b, 0, out, pos, b.size)
            pos += b.size
        }
        return out
    }

    companion object {
        const val BLOCK_FRAMES: Int = OFFLINE_BLOCK_FRAMES
    }
}

/**
 * Stateful bounded streaming linear resampler: accepts stereo source-rate
 * frames, emits stereo [outputSampleRate] frames in bounded blocks. Keeps only
 * un-consumed source frames; memory stays bounded.
 */
class StreamingLinearResampler(
    sourceSampleRate: Int,
    outputSampleRate: Int,
    @Suppress("UNUSED_PARAMETER") sourceChannels: Int = OFFLINE_OUTPUT_CHANNELS,
) {
    private var srcRate = sourceSampleRate.coerceAtLeast(1)
    private val dstRate = outputSampleRate.coerceAtLeast(1)
    private val pending = ArrayList<Float>() // interleaved stereo source frames
    private var pendingBaseFrame = 0L
    private var nextOutputFrame = 0L
    private var finished = false

    fun setSourceSampleRate(rate: Int) {
        srcRate = rate.coerceAtLeast(1)
    }

    /** Append interleaved stereo source-rate frames. */
    fun acceptStereo(stereo: FloatArray) {
        var i = 0
        while (i + 1 < stereo.size) {
            pending.add(stereo[i])
            pending.add(stereo[i + 1])
            i += 2
        }
    }

    /** Emit up to [maxFrames] stereo output frames; empty when no more ready. */
    fun drain(maxFrames: Int): FloatArray {
        // Cap the preallocation: drainAll() passes Int.MAX_VALUE, whose *2 overflows to -2.
        val out = ArrayList<Float>(maxFrames.coerceIn(1, 4096) * 2)
        val rateRatio = srcRate.toDouble() / dstRate.toDouble()
        while (out.size / 2 < maxFrames) {
            val outFrame = nextOutputFrame
            val srcPos = outFrame.toDouble() * rateRatio
            val srcFloorAbs = floor(srcPos).toLong()
            val srcCeilAbs = srcFloorAbs + 1L

            val localFloor = (srcFloorAbs - pendingBaseFrame).toInt()
            val localCeil = (srcCeilAbs - pendingBaseFrame).toInt()
            val availableFrames = pending.size / 2

            val haveFloor = localFloor in 0 until availableFrames
            val haveCeil = localCeil in 0 until availableFrames
            if (!haveFloor) break
            if (!haveCeil && !finished) break

            val frac = (srcPos - srcFloorAbs).toFloat()
            val floorIdx = localFloor.coerceIn(0, availableFrames - 1)
            val ceilIdx = if (haveCeil) localCeil else floorIdx
            val l0 = pending[floorIdx * 2]
            val r0 = pending[floorIdx * 2 + 1]
            val l1 = pending[ceilIdx * 2]
            val r1 = pending[ceilIdx * 2 + 1]
            out.add(l0 + (l1 - l0) * frac)
            out.add(r0 + (r1 - r0) * frac)
            nextOutputFrame++

            // Free source frames no longer needed.
            val keepFromAbs = floor(srcPos + rateRatio).toLong()
            val keepLocal = (keepFromAbs - pendingBaseFrame).toInt().coerceAtLeast(0)
            trim(keepLocal.coerceAtMost(availableFrames))
        }
        return out.toFloatArray()
    }

    private fun trim(framesToDrop: Int) {
        if (framesToDrop <= 0) return
        val drop = min(framesToDrop, pending.size / 2)
        repeat(drop * 2) { pending.removeAt(0) }
        pendingBaseFrame += drop
    }

    fun finish() {
        finished = true
    }

    fun drainAll(): FloatArray {
        val out = ArrayList<Float>()
        var b = drain(Int.MAX_VALUE)
        while (b.isNotEmpty()) {
            for (v in b) out.add(v)
            b = drain(Int.MAX_VALUE)
        }
        return out.toFloatArray()
    }
}
