/*
 * Kinetix3D Studio — :engine-media
 * Background All-Intra H.264 CFR proxy builder. Preview uses the proxy while
 * export always resolves the original full-resolution source.
 */

package com.kinetix3d.media

import android.util.Log
import com.kinetix3d.model.GpuCodecQuirks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
    private val onProgress: (Float) -> Unit = {},
    private val canRun: () -> Boolean = { true },
    private val cacheManager: ProxyCacheManager? = null,
    private val quirks: GpuCodecQuirks = GpuCodecQuirks(),
    private val onCancelled: () -> Unit = {},
) {
    private val cancelled = AtomicBoolean(false)

    @Volatile private var job: Job? = null
    private val scope = CoroutineScope(dispatcher + Job())

    @Volatile private var activeTranscoder: ProxyEglTranscoder? = null

    fun start(): Job {
        cancelled.set(false)
        val j = scope.launch { build() }
        job = j
        return j
    }

    fun cancel() {
        cancelled.set(true)
        activeTranscoder?.cancel()
        job?.cancel()
    }

    suspend fun await() {
        job?.join()
    }

    fun close() {
        cancel()
        // no fire-and-forget scope.launch { job?.cancelAndJoin() } leak
        scope.coroutineContext[Job]?.cancel()
    }

    private suspend fun build() =
        withContext(dispatcher) {
            val tmp = File(outputPath + ".tmp")
            var lease: DecoderPool.Lease? = null
            var transcoderStarted = false
            // Shared idempotent lease release: AtomicBoolean(false) + release-once
            // callback shared between AllIntraProxyWorker and ProxyEglTranscoder's
            // finally block. Guarantees neither double-release nor missed-release.
            val released = AtomicBoolean(false)
            val releaseLeaseOnce: () -> Unit = {
                if (released.compareAndSet(false, true)) {
                    lease?.let { current -> decoderPool?.release(current) }
                }
            }
            val transcoder =
                ProxyEglTranscoder(
                    sourcePath = sourcePath,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    cfrFps = cfrFps,
                    bitRate = bitRate,
                    outputPath = outputPath,
                    releaseLeaseOnce = releaseLeaseOnce,
                )
            activeTranscoder = transcoder
            try {
                if (quirks.disableProxyWorker || !canRun()) {
                    Log.d(TAG, "proxy disabled or preempted for $sourcePath")
                    throw CancellationException("Proxy disabled or preempted")
                }
                if (decoderPool != null) {
                    val delays = longArrayOf(250L, 500L, 1000L, 1500L, 2000L)
                    var attempt = 0
                    while (isActive && !cancelled.get()) {
                        if (quirks.disableProxyWorker || !canRun()) {
                            Log.d(TAG, "proxy disabled or preempted for $sourcePath")
                            throw CancellationException("Proxy disabled or preempted")
                        }
                        lease = decoderPool.acquire(sourcePath)
                        if (lease != null) break
                        if (attempt >= delays.size) break
                        delay(delays[attempt])
                        attempt++
                    }
                    if (lease == null) throw CancellationException("Decoder pool unavailable for proxy")
                }
                if (cancelled.get() || !isActive) throw CancellationException("Proxy cancelled")
                withContext(Dispatchers.Main.immediate) { onProgress(0f) }
                transcoderStarted = true
                transcoder.transcode()
                cacheManager?.let { mgr ->
                    val key = File(outputPath).nameWithoutExtension
                    mgr.touch(key)
                    mgr.evictIfNeeded()
                }
                withContext(Dispatchers.Main.immediate) { onProgress(1f) }
                withContext(Dispatchers.Main.immediate) { onComplete(outputPath) }
            } catch (t: CancellationException) {
                runCatching { tmp.delete() }
                // Compose state must only be touched on the main thread, even
                // while the cancellation exception propagates.
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    runCatching { onCancelled() }
                }
                throw t
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                Log.w(TAG, "proxy build failed for $sourcePath", t)
                withContext(Dispatchers.Main.immediate) { onFailure(t) }
            } finally {
                withContext(NonCancellable) {
                    activeTranscoder?.cancel()
                    if (transcoderStarted) {
                        // Invoke releaseLeaseOnce() in AllIntraProxyWorker ONLY when
                        // transcoder.teardownDone.await(1_500L ms) returns true;
                        // otherwise rely on ProxyEglTranscoder's finally block to
                        // invoke releaseLeaseOnce() after decoder?.release().
                        val teardownComplete =
                            runCatching {
                                transcoder.teardownDone.await(1_500L, TimeUnit.MILLISECONDS)
                            }.getOrDefault(false)
                        if (teardownComplete) releaseLeaseOnce()
                    } else {
                        // Cancellation before transcoderStarted = true: the transcoder's
                        // finally block never runs, so release the lease here.
                        releaseLeaseOnce()
                    }
                    activeTranscoder = null
                }
            }
        }

    companion object {
        private const val TAG = "KinetixProxyWorker"
    }
}
