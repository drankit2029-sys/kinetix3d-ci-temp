/*
 * Kinetix3D Studio — :engine-media
 * Background All-Intra H.264 CFR proxy builder. Preview uses the proxy while
 * export always resolves the original full-resolution source.
 */

package com.kinetix3d.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AllIntraProxyWorker(
    private val sourcePath: String,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val cfrFps: Int,
    private val bitRate: Int,
    private val outputPath: String,
    private val decoderPool: DecoderPool? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onComplete: (String) -> Unit = {},
    private val onFailure: (Throwable) -> Unit = {},
) {
    @Volatile
    private var cancelled = false

    @Volatile
    private var job: Job? = null

    private val scope = kotlinx.coroutines.CoroutineScope(dispatcher + Job())

    // Set from the single build coroutine; safe because the worker is single-use.
    private var encodedFrames = 0
    private var encoderEos = false
    private var muxStarted = false

    fun start(): Job {
        cancelled = false
        job = scope.launch { build() }
        return job!!
    }

    fun cancel() {
        cancelled = true
        job?.cancel()
    }

    suspend fun await() {
        job?.join()
    }

    fun close() {
        cancel()
        scope.launch { job?.cancelAndJoin() }
    }

    private suspend fun build() =
        withContext(dispatcher) {
            val tmp = File(outputPath + ".tmp")
            var extractor: MediaExtractor? = null
            var decoder: MediaCodec? = null
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var inputSurface: Surface? = null
            var lease: DecoderPool.Lease? = null
            val started = System.currentTimeMillis()
            encodedFrames = 0
            encoderEos = false
            muxStarted = false
            try {
                tmp.parentFile?.mkdirs()
                if (tmp.exists()) tmp.delete()
                val mediaExtractor = MediaExtractor()
                extractor = mediaExtractor
                mediaExtractor.setDataSource(sourcePath)
                val track =
                    (0 until mediaExtractor.trackCount).firstOrNull { index ->
                        mediaExtractor
                            .getTrackFormat(index)
                            .getString(MediaFormat.KEY_MIME)
                            .orEmpty()
                            .startsWith("video/")
                    } ?: error("no video track in $sourcePath")
                val format = mediaExtractor.getTrackFormat(track)
                mediaExtractor.selectTrack(track)

                // Encoder first: its input surface becomes the decoder output surface so
                // decoded frames flow straight into the hardware encoder (no byte copies).
                val enc = MediaCodec.createEncoderByType("video/avc")
                encoder = enc
                val encFormat =
                    MediaFormat
                        .createVideoFormat(
                            "video/avc",
                            ProxyDecisionPolicy.align(targetWidth),
                            ProxyDecisionPolicy.align(targetHeight),
                        ).apply {
                            setInteger(
                                MediaFormat.KEY_COLOR_FORMAT,
                                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                            )
                            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                            setInteger(MediaFormat.KEY_FRAME_RATE, cfrFps)
                            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0) // All-Intra
                        }
                enc.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = enc.createInputSurface()
                inputSurface = surface
                enc.start()

                val mime = format.getString(MediaFormat.KEY_MIME) ?: "video/avc"
                val dec = MediaCodec.createDecoderByType(mime)
                decoder = dec
                dec.configure(format, surface, null, 0)
                dec.start()
                lease = decoderPool?.acquire(sourcePath)

                val mux = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mux
                var videoTrack = -1
                val bufferInfo = MediaCodec.BufferInfo()
                var inputDone = false
                var decoderEos = false
                var decodedFrames = 0
                Log.d(
                    TAG,
                    "transcode begin ${format.getString(
                        MediaFormat.KEY_MIME,
                    )} -> $targetWidth x $targetHeight @ $cfrFps",
                )

                while (isActive && !cancelled && !decoderEos) {
                    if (!inputDone) {
                        val inputIndex = dec.dequeueInputBuffer(TIMEOUT_US)
                        if (inputIndex >= 0) {
                            val buffer = dec.getInputBuffer(inputIndex)
                            val size = if (buffer != null) mediaExtractor.readSampleData(buffer, 0) else -1
                            if (size < 0 || cancelled) {
                                dec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    size,
                                    mediaExtractor.sampleTime,
                                    0,
                                )
                                mediaExtractor.advance()
                            }
                        }
                    }
                    when (val outputIndex = dec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)) {
                        in 0..Int.MAX_VALUE -> {
                            val eos =
                                bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            // Rendering releases the decoded frame onto the encoder surface.
                            dec.releaseOutputBuffer(outputIndex, true)
                            decodedFrames++
                            if (decodedFrames % 30 == 0) {
                                Log.d(
                                    TAG,
                                    "decoded=$decodedFrames encoded=$encodedFrames inputDone=$inputDone",
                                )
                            }
                            if (eos) decoderEos = true
                        }

                        MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> {
                            Unit
                        }

                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            Unit
                        }

                        MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            Unit
                        }
                    }
                    videoTrack = drainEncoder(enc, mux, bufferInfo, videoTrack, cfrFps)
                }

                Log.d(TAG, "decoder loop ended decoded=$decodedFrames eos=$decoderEos cancelled=$cancelled")
                if (!cancelled) {
                    // Decoder is done; close the encoder input and drain every encoded frame.
                    enc.signalEndOfInputStream()
                    while (isActive && !encoderEos) {
                        videoTrack = drainEncoder(enc, mux, bufferInfo, videoTrack, cfrFps)
                    }
                    Log.d(TAG, "encoder drained frames=$encodedFrames muxStarted=$muxStarted")
                    if (muxStarted) {
                        mux.stop()
                        mux.release()
                        muxer = null
                    }
                    val finalFile = File(outputPath)
                    if (finalFile.exists()) finalFile.delete()
                    if (!tmp.renameTo(finalFile)) error("proxy rename failed: $outputPath")
                    Log.d(
                        TAG,
                        "proxy built ${encodedFrames}f ${finalFile.length()}B " +
                            "in ${System.currentTimeMillis() - started}ms -> $outputPath",
                    )
                    onComplete(outputPath)
                } else {
                    tmp.delete()
                }
            } catch (throwable: Throwable) {
                tmp.delete()
                Log.w(TAG, "proxy build failed for $sourcePath", throwable)
                onFailure(throwable)
            } finally {
                runCatching { muxer?.release() }
                inputSurface?.release()
                runCatching { decoder?.stop() }
                runCatching { decoder?.release() }
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                runCatching { extractor?.release() }
                lease?.let { decoderPool?.release(it) }
            }
        }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        info: MediaCodec.BufferInfo,
        videoTrack: Int,
        cfrFps: Int,
    ): Int {
        var track = videoTrack
        while (true) {
            when (val index = encoder.dequeueOutputBuffer(info, TIMEOUT_US)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (track < 0) track = muxer.addTrack(encoder.outputFormat)
                    if (!muxStarted) {
                        muxer.start()
                        muxStarted = true
                    }
                }

                MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    return track
                }

                MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> {
                    Unit
                }

                else -> {
                    if (index < 0) return track
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        info.size = 0
                    }
                    if (info.size > 0 && track >= 0) {
                        // Strict CFR: ignore encoder wall-clock PTS, resample by frame index.
                        info.presentationTimeUs =
                            ProxyDecisionPolicy.cfrTimestamp(encodedFrames++, cfrFps)
                        muxer.writeSampleData(track, encoder.getOutputBuffer(index)!!, info)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        encoderEos = true
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "AllIntraProxyWorker"
        private const val TIMEOUT_US = 10_000L
    }
}
