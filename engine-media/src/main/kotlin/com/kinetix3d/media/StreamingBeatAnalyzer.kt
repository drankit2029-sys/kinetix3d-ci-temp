package com.kinetix3d.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import java.io.FileDescriptor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-band normalized RMS envelopes on a shared hop grid. */
data class ThreeBandEnvelope(
    val bass: AudioEnvelope,
    val mid: AudioEnvelope,
    val high: AudioEnvelope,
)

/** Result of streaming beat analysis. [hasAudioTrack] is false only when no audio track was found. */
data class StreamingBeatResult(
    val beatPtsUs: List<Long>,
    val bpm: Float,
    val envelope: AudioEnvelope,
    val threeBandEnvelope: ThreeBandEnvelope,
    val hasAudioTrack: Boolean = true,
) {
    /** Alias for [threeBandEnvelope]. */
    val threeBand: ThreeBandEnvelope get() = threeBandEnvelope
}

/** RBJ biquad (direct-form-I). Pure JVM; coefficients are pre-normalized by a0. */
private class BiquadFilter(
    private val b0: Float,
    private val b1: Float,
    private val b2: Float,
    private val a1: Float,
    private val a2: Float,
) {
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    fun process(input: Float): Float {
        val output = b0 * input + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = input
        y2 = y1
        y1 = output
        return output
    }

    companion object {
        private const val DEFAULT_Q = 0.7071f

        private fun safeCutoff(
            sampleRate: Int,
            cutoffHz: Float,
        ): Float {
            val sr = sampleRate.coerceAtLeast(8_000)
            return cutoffHz.coerceIn(20f, sr * 0.45f)
        }

        fun lowPass(
            sampleRate: Int,
            cutoffHz: Float = 250f,
            q: Float = DEFAULT_Q,
        ): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8_000)
            val fc = safeCutoff(sr, cutoffHz)
            val w0 = (2.0 * PI * fc / sr).toFloat()
            val cosW = cos(w0)
            val alpha = (sin(w0) / (2.0 * q)).toFloat()
            val a0 = 1f + alpha
            return BiquadFilter(
                b0 = ((1f - cosW) / 2f) / a0,
                b1 = (1f - cosW) / a0,
                b2 = ((1f - cosW) / 2f) / a0,
                a1 = (-2f * cosW) / a0,
                a2 = (1f - alpha) / a0,
            )
        }

        fun bandPass(
            sampleRate: Int,
            cutoffHz: Float = 1_000f,
            q: Float = DEFAULT_Q,
        ): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8_000)
            val fc = safeCutoff(sr, cutoffHz)
            val w0 = (2.0 * PI * fc / sr).toFloat()
            val cosW = cos(w0)
            val alpha = (sin(w0) / (2.0 * q)).toFloat()
            val a0 = 1f + alpha
            return BiquadFilter(
                b0 = alpha / a0,
                b1 = 0f,
                b2 = -alpha / a0,
                a1 = (-2f * cosW) / a0,
                a2 = (1f - alpha) / a0,
            )
        }

        fun highPass(
            sampleRate: Int,
            cutoffHz: Float = 4_000f,
            q: Float = DEFAULT_Q,
        ): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8_000)
            val fc = safeCutoff(sr, cutoffHz)
            val w0 = (2.0 * PI * fc / sr).toFloat()
            val cosW = cos(w0)
            val alpha = (sin(w0) / (2.0 * q)).toFloat()
            val a0 = 1f + alpha
            return BiquadFilter(
                b0 = ((1f + cosW) / 2f) / a0,
                b1 = -(1f + cosW) / a0,
                b2 = ((1f + cosW) / 2f) / a0,
                a1 = (-2f * cosW) / a0,
                a2 = (1f - alpha) / a0,
            )
        }
    }
}

/**
 * Pure-JVM streaming core: consumes interleaved PCM16 in arbitrary chunks,
 * keeps only a fixed [FRAME_SIZE] ring per stream, and emits one hop of
 * full/bass/mid/high RMS every [HOP_SIZE] mono samples.
 *
 * Malformed rates/channel counts are clamped up front ([safeSampleRate] /
 * [safeChannelCount]) before any cutoff or de-interleave math, so bad
 * [MediaFormat] headers never throw or divide by zero. [finish] is a
 * non-destructive snapshot and may be called repeatedly (e.g. per sensitivity).
 */
class StreamingBeatAccumulator(
    sampleRate: Int,
    channelCount: Int = 1,
) {
    val safeSampleRate: Int = sampleRate.coerceAtLeast(MIN_SAMPLE_RATE)
    val safeChannelCount: Int = channelCount.coerceAtLeast(1)

    val hopUs: Long = (HOP_SIZE.toLong() * 1_000_000L / safeSampleRate).coerceAtLeast(1L)

    var totalMonoSamples: Long = 0L
        private set

    private val bassFilter = BiquadFilter.lowPass(safeSampleRate, cutoffHz = 250f, q = 0.7071f)
    private val midFilter = BiquadFilter.bandPass(safeSampleRate, cutoffHz = 1_000f, q = 0.7071f)
    private val highFilter = BiquadFilter.highPass(safeSampleRate, cutoffHz = 4_000f, q = 0.7071f)

    // Fixed circular rings: the only per-sample storage (4 * FRAME_SIZE floats).
    private val fullRing = FloatArray(FRAME_SIZE)
    private val bassRing = FloatArray(FRAME_SIZE)
    private val midRing = FloatArray(FRAME_SIZE)
    private val highRing = FloatArray(FRAME_SIZE)

    // Per-hop RMS grows at hop rate (~1.5 KB/s), not at PCM rate.
    private val fullRmsHops = ArrayList<Float>()
    private val bassRmsHops = ArrayList<Float>()
    private val midRmsHops = ArrayList<Float>()
    private val highRmsHops = ArrayList<Float>()

    private var pendingFrameSum = 0f
    private var pendingFrameChannels = 0

    /** Feeds [sampleCount] valid interleaved shorts from [pcm] (frames may split across chunks). */
    fun feedInterleavedPcm16(
        pcm: ShortArray,
        sampleCount: Int,
    ) {
        val limit = sampleCount.coerceIn(0, pcm.size)
        for (i in 0 until limit) {
            pendingFrameSum += pcm[i] / 32768f
            pendingFrameChannels++
            if (pendingFrameChannels >= safeChannelCount) {
                val mono = pendingFrameSum / safeChannelCount
                pendingFrameSum = 0f
                pendingFrameChannels = 0
                processMonoSample(mono)
            }
        }
    }

    /** Convenience overload feeding all of [pcm]. */
    fun feedInterleavedPcm16(pcm: ShortArray) = feedInterleavedPcm16(pcm, pcm.size)

    private fun processMonoSample(mono: Float) {
        val bass = bassFilter.process(mono)
        val mid = midFilter.process(mono)
        val high = highFilter.process(mono)
        val pos = (totalMonoSamples % FRAME_SIZE).toInt()
        fullRing[pos] = mono
        bassRing[pos] = bass
        midRing[pos] = mid
        highRing[pos] = high
        totalMonoSamples++
        if (totalMonoSamples >= FRAME_SIZE &&
            (totalMonoSamples - FRAME_SIZE) % HOP_SIZE.toLong() == 0L
        ) {
            emitHop()
        }
    }

    private fun emitHop() {
        fullRmsHops.add(ringRms(fullRing))
        bassRmsHops.add(ringRms(bassRing))
        midRmsHops.add(ringRms(midRing))
        highRmsHops.add(ringRms(highRing))
    }

    private fun ringRms(ring: FloatArray): Float {
        var sumSquares = 0.0
        for (value in ring) sumSquares += (value * value).toDouble()
        return sqrt(sumSquares / FRAME_SIZE).toFloat()
    }

    fun finish(
        sensitivity: Float = 0.5f,
        minSpacingMs: Int = 250,
    ): StreamingBeatResult {
        val hopCount = fullRmsHops.size
        val emptyBand =
            ThreeBandEnvelope(
                bass = AudioEnvelope(hopUs, FloatArray(0)),
                mid = AudioEnvelope(hopUs, FloatArray(0)),
                high = AudioEnvelope(hopUs, FloatArray(0)),
            )
        if (hopCount == 0) {
            return StreamingBeatResult(
                beatPtsUs = emptyList(),
                bpm = 0f,
                envelope = AudioEnvelope(hopUs, FloatArray(0)),
                threeBandEnvelope = emptyBand,
                hasAudioTrack = totalMonoSamples > 0L,
            )
        }

        val maxFullRms = fullRmsHops.maxOrNull() ?: 0f
        val silent = maxFullRms < MAX_RMS_EPSILON

        fun normalized(source: List<Float>): FloatArray =
            if (silent) {
                FloatArray(hopCount)
            } else {
                FloatArray(hopCount) { i -> (source[i] / maxFullRms).coerceIn(0f, 1f) }
            }

        val envelope = AudioEnvelope(hopUs, normalized(fullRmsHops))
        val threeBand =
            ThreeBandEnvelope(
                bass = AudioEnvelope(hopUs, normalized(bassRmsHops)),
                mid = AudioEnvelope(hopUs, normalized(midRmsHops)),
                high = AudioEnvelope(hopUs, normalized(highRmsHops)),
            )
        if (silent) {
            return StreamingBeatResult(emptyList(), 0f, envelope, threeBand, hasAudioTrack = true)
        }

        // Weighted positive energy flux: 0.55*bass + 0.30*full + 0.15*high.
        val flux = FloatArray(hopCount)
        flux[0] =
            0.55f * bassRmsHops[0] + 0.30f * fullRmsHops[0] + 0.15f * highRmsHops[0]
        for (i in 1 until hopCount) {
            flux[i] =
                0.55f * maxOf(0f, bassRmsHops[i] - bassRmsHops[i - 1]) +
                0.30f * maxOf(0f, fullRmsHops[i] - fullRmsHops[i - 1]) +
                0.15f * maxOf(0f, highRmsHops[i] - highRmsHops[i - 1])
        }

        val multiplier = 2.4f - sensitivity.coerceIn(0f, 1f) * 1.4f
        val minSpacingUs = minSpacingMs.coerceAtLeast(50).toLong() * 1_000L
        val beatPtsUs = mutableListOf<Long>()
        var lastBeatPtsUs = Long.MIN_VALUE
        for (i in flux.indices) {
            val windowStart = maxOf(0, i - LOCAL_WINDOW_HOPS)
            val windowEnd = minOf(flux.size - 1, i + LOCAL_WINDOW_HOPS)
            var localSum = 0f
            for (j in windowStart..windowEnd) localSum += flux[j]
            val localMean = localSum / (windowEnd - windowStart + 1)
            val threshold = localMean * multiplier + NOISE_FLOOR
            val left = if (i > 0) flux[i - 1] else 0f
            val right = if (i < flux.size - 1) flux[i + 1] else 0f
            val isLocalPeak = flux[i] >= left && flux[i] > right
            if (flux[i] > threshold && flux[i] > 0f && isLocalPeak) {
                val ptsUs = i.toLong() * hopUs
                if (beatPtsUs.isEmpty() || ptsUs - lastBeatPtsUs >= minSpacingUs) {
                    beatPtsUs.add(ptsUs)
                    lastBeatPtsUs = ptsUs
                }
            }
        }

        return StreamingBeatResult(
            beatPtsUs = beatPtsUs,
            bpm = estimateBpm(beatPtsUs),
            envelope = envelope,
            threeBandEnvelope = threeBand,
            hasAudioTrack = true,
        )
    }

    private fun estimateBpm(beatPtsUs: List<Long>): Float {
        if (beatPtsUs.size < 2) return 0f
        val intervals = mutableListOf<Long>()
        for (i in 1 until beatPtsUs.size) {
            val ioiUs = beatPtsUs[i] - beatPtsUs[i - 1]
            if (ioiUs > 0L) intervals.add(ioiUs)
        }
        if (intervals.isEmpty()) return 0f
        intervals.sort()
        val mid = intervals.size / 2
        val medianIoiUs =
            if (intervals.size % 2 == 1) {
                intervals[mid]
            } else {
                val lo = intervals[mid - 1]
                val hi = intervals[mid]
                lo + (hi - lo) / 2L
            }
        if (medianIoiUs <= 0L) return 0f
        return 60_000_000f / medianIoiUs
    }

    companion object {
        const val FRAME_SIZE: Int = 1024
        const val HOP_SIZE: Int = 512
        const val MIN_SAMPLE_RATE: Int = 8_000
        private const val LOCAL_WINDOW_HOPS: Int = 8
        private const val NOISE_FLOOR: Float = 1e-4f
        private const val MAX_RMS_EPSILON: Float = 1e-4f
    }
}

/**
 * SAF-safe streaming wrapper: chunked [MediaExtractor]/[MediaCodec] decode
 * into a [StreamingBeatAccumulator] with one reusable `ShortArray(4096)`.
 */
object StreamingBeatAnalyzer {
    fun analyze(
        path: String,
        context: Context? = null,
        sensitivity: Float = 0.5f,
        minSpacingMs: Int = 250,
        isCancelled: () -> Boolean = { false },
    ): StreamingBeatResult =
        analyzeInternal(
            configure = { extractor -> WaveformGenerator.configureExtractorSource(extractor, path, context) },
            sensitivity = sensitivity,
            minSpacingMs = minSpacingMs,
            isCancelled = isCancelled,
            label = path,
        )

    fun analyze(
        fileDescriptor: FileDescriptor,
        offset: Long = 0L,
        length: Long = Long.MAX_VALUE,
        sensitivity: Float = 0.5f,
        minSpacingMs: Int = 250,
        isCancelled: () -> Boolean = { false },
    ): StreamingBeatResult =
        analyzeInternal(
            configure = { extractor ->
                if (offset == 0L && length == Long.MAX_VALUE) {
                    extractor.setDataSource(fileDescriptor)
                } else {
                    extractor.setDataSource(fileDescriptor, offset, length)
                }
            },
            sensitivity = sensitivity,
            minSpacingMs = minSpacingMs,
            isCancelled = isCancelled,
            label = "fd:$fileDescriptor",
        )

    private fun analyzeInternal(
        configure: (MediaExtractor) -> Unit,
        sensitivity: Float,
        minSpacingMs: Int,
        isCancelled: () -> Boolean,
        label: String,
    ): StreamingBeatResult {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var accumulator: StreamingBeatAccumulator? = null
        var hasAudioTrack = false
        try {
            val mediaExtractor = MediaExtractor()
            extractor = mediaExtractor
            configure(mediaExtractor)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (index in 0 until mediaExtractor.trackCount) {
                val candidate = mediaExtractor.getTrackFormat(index)
                if (candidate.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    trackIndex = index
                    format = candidate
                    break
                }
            }
            if (trackIndex < 0 || format == null) return emptyResult(hasAudioTrack = false)
            hasAudioTrack = true
            mediaExtractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return emptyResult(hasAudioTrack = true)
            val sampleRate =
                if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else {
                    0
                }
            val channels =
                if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    1
                }
            var acc = StreamingBeatAccumulator(sampleRate, channels)
            accumulator = acc
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            val scratch = ShortArray(4096)
            while (true) {
                if (isCancelled()) break
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inputIndex)
                        val size = if (buffer != null) mediaExtractor.readSampleData(buffer, 0) else -1
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, size, mediaExtractor.sampleTime, 0)
                            mediaExtractor.advance()
                        }
                    }
                }
                if (isCancelled()) break
                val outputIndex = decoder.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Re-anchor before feeding decoded PCM at the real rate/channels
                    // (HE-AAC/SBR tracks: token rate would skew BPM/timestamps 2x).
                    val outputFormat = runCatching { decoder.outputFormat }.getOrNull()
                    if (outputFormat != null && acc.totalMonoSamples == 0L) {
                        val newRate =
                            if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            } else {
                                acc.safeSampleRate
                            }
                        val newChannels =
                            if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            } else {
                                acc.safeChannelCount
                            }
                        if (newRate.coerceAtLeast(StreamingBeatAccumulator.MIN_SAMPLE_RATE) !=
                            acc.safeSampleRate ||
                            newChannels.coerceAtLeast(1) != acc.safeChannelCount
                        ) {
                            acc = StreamingBeatAccumulator(newRate, newChannels)
                            accumulator = acc
                        }
                    }
                } else if (outputIndex >= 0) {
                    val buffer = decoder.getOutputBuffer(outputIndex)
                    val byteCount = (info.size / 2) * 2
                    if (buffer != null && byteCount > 0) {
                        val slice =
                            buffer
                                .duplicate()
                                .apply {
                                    position(info.offset)
                                    limit(info.offset + byteCount)
                                }.slice()
                                .order(java.nio.ByteOrder.nativeOrder())
                        val shortBuffer = slice.asShortBuffer()
                        while (shortBuffer.hasRemaining()) {
                            val chunkCount = minOf(shortBuffer.remaining(), scratch.size)
                            shortBuffer.get(scratch, 0, chunkCount)
                            acc.feedInterleavedPcm16(scratch, chunkCount)
                        }
                    }
                    decoder.releaseOutputBuffer(outputIndex, false)
                    if (isCancelled()) break
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return acc.finish(sensitivity = sensitivity, minSpacingMs = minSpacingMs)
        } catch (throwable: Throwable) {
            Log.w(TAG, "streaming beat analysis failed for $label", throwable)
            val acc = accumulator
            return if (acc != null) {
                acc.finish(sensitivity = sensitivity, minSpacingMs = minSpacingMs)
            } else {
                emptyResult(hasAudioTrack = hasAudioTrack)
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
        }
    }

    private fun emptyResult(hasAudioTrack: Boolean): StreamingBeatResult {
        val empty = AudioEnvelope(1L, FloatArray(0))
        return StreamingBeatResult(
            beatPtsUs = emptyList(),
            bpm = 0f,
            envelope = empty,
            threeBandEnvelope = ThreeBandEnvelope(bass = empty, mid = empty, high = empty),
            hasAudioTrack = hasAudioTrack,
        )
    }

    private const val TAG = "KinetixBeatStream"
    private const val DEQUEUE_TIMEOUT_US = 10_000L
}
