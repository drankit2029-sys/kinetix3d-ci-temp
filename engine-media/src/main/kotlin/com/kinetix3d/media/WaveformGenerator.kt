/*
 * Kinetix3D Studio — engine-media
 * Offline audio peak extraction for timeline waveforms. Decodes the first audio
 * track to PCM and aggregates absolute peaks into a fixed bucket count.
 */

package com.kinetix3d.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

object PeaksCacheCodec {
    private const val MAGIC = 0x4B504B31 // "KPK1"
    private const val VERSION = 1

    fun encode(peaks: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(12 + peaks.size * 4).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC)
        buf.putInt(VERSION)
        buf.putInt(peaks.size)
        for (p in peaks) buf.putFloat(p)
        return buf.array()
    }

    fun decode(
        bytes: ByteArray,
        expectedBuckets: Int,
    ): FloatArray? {
        if (bytes.size < 12) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.int
        val version = buf.int
        val count = buf.int
        if (magic != MAGIC || version != VERSION || count != expectedBuckets) return null
        if (bytes.size < 12 + count * 4) return null
        val out = FloatArray(count)
        for (i in 0 until count) out[i] = buf.float
        return out
    }
}

object WaveformGenerator {
    fun generate(
        path: String,
        buckets: Int,
    ): FloatArray {
        val count = buckets.coerceAtLeast(1)
        val peaks = FloatArray(count)
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            val mediaExtractor = MediaExtractor()
            extractor = mediaExtractor
            mediaExtractor.setDataSource(path)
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
            if (trackIndex < 0 || format == null) return peaks
            mediaExtractor.selectTrack(trackIndex)
            val durationUs =
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
                } else {
                    1L
                }
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return peaks
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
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
                val outputIndex = decoder.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
                if (outputIndex >= 0) {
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
                                .order(ByteOrder.nativeOrder())
                        val samples = ShortArray(byteCount / 2)
                        slice.asShortBuffer().get(samples)
                        val bucket =
                            ((info.presentationTimeUs.toDouble() / durationUs) * count)
                                .toInt()
                                .coerceIn(0, count - 1)
                        var peak = peaks[bucket]
                        for (sample in samples) {
                            val value = abs(sample.toInt()) / 32768f
                            if (value > peak) peak = value
                        }
                        peaks[bucket] = peak
                    }
                    decoder.releaseOutputBuffer(outputIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } catch (throwable: Throwable) {
            Log.w(TAG, "waveform generation failed for $path", throwable)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
        }
        return peaks
    }

    fun generateOrLoadCached(
        path: String,
        fastFingerprint: String?,
        cacheDir: File,
        buckets: Int,
    ): FloatArray {
        val count = buckets.coerceAtLeast(1)
        runCatching { cacheDir.mkdirs() }
        val key = (fastFingerprint?.takeIf { it.isNotBlank() } ?: path.hashCode().toString()) + "_$count.peaks"
        val file = File(cacheDir, key)
        if (file.isFile) {
            val decoded = runCatching { PeaksCacheCodec.decode(file.readBytes(), count) }.getOrNull()
            if (decoded != null) return decoded
        }
        val peaks = generate(path, count)
        runCatching {
            val tmp = File(cacheDir, "$key.tmp")
            tmp.writeBytes(PeaksCacheCodec.encode(peaks))
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeBytes(PeaksCacheCodec.encode(peaks))
                tmp.delete()
            }
        }
        return peaks
    }

    private const val TAG = "KinetixWaveform"
    private const val DEQUEUE_TIMEOUT_US = 10_000L
}
