/*
 * Kinetix3D Studio — :engine-media
 * Asynchronous `.ptsidx` VFR keyframe/PTS sidecar indexer. Walks the video
 * track with MediaExtractor off the main thread (Dispatchers.IO by default),
 * honours coroutine cancellation promptly, and writes <cacheDir>/<cacheKey>.ptsidx
 * atomically via PtsIndexCodec. Media import is never blocked.
 */

package com.kinetix3d.media

import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

class AsyncPtsIndexBuilder(
    private val cacheDir: File,
    private val cacheManager: ProxyCacheManager? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Build the `.ptsidx` sidecar for [sourcePath], writing it atomically to
     * [indexFileFor]`(cacheKey)`, then `cacheManager?.touch(cacheKey)` +
     * `cacheManager?.evictIfNeeded()`. Returns the written index file.
     * Cancellation stops promptly (every 64 samples) without leaking MediaExtractor.
     */
    suspend fun build(
        sourcePath: String,
        cacheKey: String,
    ): File =
        withContext(dispatcher) {
            currentCoroutineContext().ensureActive()
            cacheDir.mkdirs()
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(sourcePath)
                var trackIndex = -1
                var formatDurationUs = 0L
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) {
                        trackIndex = i
                        if (f.containsKey(MediaFormat.KEY_DURATION)) {
                            formatDurationUs = f.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
                        }
                        break
                    }
                }
                require(trackIndex >= 0) { "No video track in $sourcePath" }
                extractor.selectTrack(trackIndex)

                val syncPts = ArrayList<Long>()
                var sampleCount = 0
                var maxSampleTimeUs = 0L
                var samplesSinceCheck = 0
                while (extractor.sampleTime >= 0L) {
                    val ts = extractor.sampleTime
                    sampleCount++
                    if (ts > maxSampleTimeUs) maxSampleTimeUs = ts
                    if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) syncPts.add(ts)
                    if (samplesSinceCheck++ % 64 == 0) currentCoroutineContext().ensureActive()
                    if (!extractor.advance()) break
                }
                currentCoroutineContext().ensureActive()

                val index =
                    PtsIndex(
                        durationUs = maxOf(formatDurationUs, maxSampleTimeUs),
                        sampleCount = sampleCount,
                        syncPtsUs = syncPts.toLongArray(),
                    )
                val out = indexFileFor(cacheKey)
                PtsIndexCodec.writeAtomic(out, index)
                cacheManager?.touch(cacheKey)
                cacheManager?.evictIfNeeded()
                out
            } finally {
                runCatching { extractor.release() }
            }
        }

    fun indexFileFor(cacheKey: String): File = File(cacheDir, "$cacheKey.ptsidx")
}
