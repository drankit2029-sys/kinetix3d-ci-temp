/*
 * Kinetix3D Studio — :engine-media
 * Probes imported media for metadata and fast fingerprinting.
 */

package com.kinetix3d.media

import android.media.MediaExtractor
import android.media.MediaFormat
import com.kinetix3d.model.ColorRange
import com.kinetix3d.model.ColorStandard
import com.kinetix3d.model.ColorTransfer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

data class MediaProbeResult(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val durationUs: Long,
    val fps: Double,
    val isVfr: Boolean,
    val videoMime: String?,
    val colorStandard: ColorStandard,
    val colorTransfer: ColorTransfer,
    val colorRange: ColorRange,
    val fastFingerprint: String,
)

object MediaImportProbe {
    fun probe(path: String): MediaProbeResult {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            val f = format ?: error("No video track in $path")
            extractor.selectTrack(trackIndex)
            val width = if (f.containsKey(MediaFormat.KEY_WIDTH)) f.getInteger(MediaFormat.KEY_WIDTH) else 0
            val height = if (f.containsKey(MediaFormat.KEY_HEIGHT)) f.getInteger(MediaFormat.KEY_HEIGHT) else 0
            val rotation = if (f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
            val rotationDegrees =
                when (rotation) {
                    90, 180, 270 -> rotation
                    else -> 0
                }
            val durationUs = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
            val mime = f.getString(MediaFormat.KEY_MIME)

            val declaredFps =
                runCatching {
                    if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        // may be int or float depending on muxer
                        runCatching { f.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }
                            .getOrElse { f.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
                    } else {
                        0.0
                    }
                }.getOrDefault(0.0)

            val timestamps = ArrayList<Long>(60)
            var samples = 0
            while (samples < 60) {
                val ts = extractor.sampleTime
                if (ts < 0) break
                timestamps.add(ts)
                if (!extractor.advance()) break
                samples++
            }
            val (measuredFps, isVfr) = classifyVfr(timestamps.sorted(), declaredFps)
            val fps =
                when {
                    measuredFps > 0.0 -> measuredFps
                    declaredFps > 0.0 -> declaredFps
                    else -> 30.0
                }

            val colorStandard = mapColorStandard(f)
            val colorTransfer = mapColorTransfer(f)
            val colorRange = mapColorRange(f)
            val fingerprint = computeFastFingerprint(File(path))

            return MediaProbeResult(
                width = width,
                height = height,
                rotationDegrees = rotationDegrees,
                durationUs = durationUs,
                fps = fps,
                isVfr = isVfr,
                videoMime = mime,
                colorStandard = colorStandard,
                colorTransfer = colorTransfer,
                colorRange = colorRange,
                fastFingerprint = fingerprint,
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    fun classifyVfr(sortedTimestampsUs: List<Long>): Pair<Double, Boolean> = classifyVfr(sortedTimestampsUs, 0.0)

    fun classifyVfr(
        sortedTimestampsUs: List<Long>,
        declaredFps: Double,
    ): Pair<Double, Boolean> {
        if (sortedTimestampsUs.size < 3) {
            val fps = if (declaredFps > 0.0) declaredFps else 0.0
            return fps to false
        }
        val deltas = ArrayList<Long>(sortedTimestampsUs.size - 1)
        for (i in 1 until sortedTimestampsUs.size) {
            val dt = sortedTimestampsUs[i] - sortedTimestampsUs[i - 1]
            if (dt > 0L) deltas.add(dt)
        }
        if (deltas.isEmpty()) return (if (declaredFps > 0.0) declaredFps else 0.0) to false
        val sortedDeltas = deltas.sorted()
        val median = sortedDeltas[sortedDeltas.size / 2]
        if (median <= 0L) return (if (declaredFps > 0.0) declaredFps else 0.0) to false
        val measuredFps = 1_000_000.0 / median.toDouble()
        var deviating = 0
        for (dt in deltas) {
            if (abs(dt - median) > median * 0.15) deviating++
        }
        val isVfr = deviating >= 2
        return measuredFps to isVfr
    }

    fun computeFastFingerprint(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val len = file.length()
        val buf8 =
            ByteBuffer
                .allocate(8)
                .order(ByteOrder.BIG_ENDIAN)
                .putLong(len)
                .array()
        digest.update(buf8)
        RandomAccessFile(file, "r").use { raf ->
            val headSize = minOf(64 * 1024L, len).toInt()
            val head = ByteArray(headSize)
            raf.seek(0)
            raf.readFully(head)
            digest.update(head)
            val tailSize = minOf(64 * 1024L, len).toInt()
            if (len > headSize) {
                val tail = ByteArray(tailSize)
                raf.seek((len - tailSize).coerceAtLeast(0L))
                raf.readFully(tail)
                digest.update(tail)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun mapColorStandard(f: MediaFormat): ColorStandard {
        if (!f.containsKey(MediaFormat.KEY_COLOR_STANDARD)) return ColorStandard.UNKNOWN
        return when (f.getInteger(MediaFormat.KEY_COLOR_STANDARD)) {
            MediaFormat.COLOR_STANDARD_BT709 -> ColorStandard.BT709
            MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> ColorStandard.BT601
            MediaFormat.COLOR_STANDARD_BT2020 -> ColorStandard.BT2020
            else -> ColorStandard.UNKNOWN
        }
    }

    private fun mapColorTransfer(f: MediaFormat): ColorTransfer {
        if (!f.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) return ColorTransfer.UNKNOWN
        return when (f.getInteger(MediaFormat.KEY_COLOR_TRANSFER)) {
            MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> ColorTransfer.SDR
            MediaFormat.COLOR_TRANSFER_HLG -> ColorTransfer.HLG
            MediaFormat.COLOR_TRANSFER_ST2084 -> ColorTransfer.PQ
            MediaFormat.COLOR_TRANSFER_LINEAR -> ColorTransfer.LINEAR
            else -> ColorTransfer.UNKNOWN
        }
    }

    private fun mapColorRange(f: MediaFormat): ColorRange {
        if (!f.containsKey(MediaFormat.KEY_COLOR_RANGE)) return ColorRange.UNKNOWN
        return when (f.getInteger(MediaFormat.KEY_COLOR_RANGE)) {
            MediaFormat.COLOR_RANGE_LIMITED -> ColorRange.LIMITED
            MediaFormat.COLOR_RANGE_FULL -> ColorRange.FULL
            else -> ColorRange.UNKNOWN
        }
    }
}
