package com.kinetix3d.ai

import com.kinetix3d.platform.api.NpuAiInferenceApiManager
import com.kinetix3d.platform.api.PreferredNpuBackend
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiBackendBridgeTest {
    private class FakeManager(
        private val backend: PreferredNpuBackend,
        private val failure: Throwable? = null,
    ) : NpuAiInferenceApiManager {
        var calls: Int = 0
            private set

        override suspend fun selectPreferredBackend(): PreferredNpuBackend {
            calls++
            failure?.let { throw it }
            return backend
        }
    }

    private class RecordingOfflineEngine(
        private val alphaValue: Int = 128,
        private val coverage: Float = 0.5f,
    ) : AiMatteEngine {
        var calls: Int = 0
            private set
        var lastBackend: PreferredNpuBackend? = null
            private set

        override suspend fun estimateMatte(
            frame: RgbFrameBuffer,
            backend: PreferredNpuBackend,
        ): SubjectMatteResult {
            calls++
            lastBackend = backend
            return SubjectMatteResult(
                width = frame.width,
                height = frame.height,
                alphaBytes = ByteArray(frame.width * frame.height) { alphaValue.toByte() },
                backendUsed = backend,
                foregroundCoverage = coverage,
            )
        }
    }

    private class FakeDelegate(
        private val available: Boolean,
        private val alphaValue: Int? = null,
        private val failure: Throwable? = null,
    ) : AiModelDelegate {
        override val modelId: String = "fake-test-model"
        var runCalls: Int = 0
            private set

        override fun isAvailable(): Boolean = available

        override suspend fun runMatte(
            frame: RgbFrameBuffer,
            backend: PreferredNpuBackend,
        ): SubjectMatteResult? {
            runCalls++
            failure?.let { throw it }
            val alpha = alphaValue ?: return null
            return SubjectMatteResult(
                width = frame.width,
                height = frame.height,
                alphaBytes = ByteArray(frame.width * frame.height) { alpha.toByte() },
                backendUsed = backend,
                foregroundCoverage = 0.78f,
            )
        }
    }

    private fun frame(): RgbFrameBuffer = RgbFrameBuffer(8, 6, ByteArray(8 * 6 * 3) { 90.toByte() })

    private fun firstAlpha(result: SubjectMatteResult): Int = result.alphaBytes[0].toInt() and 0xFF

    @Test
    fun delegatesToNpuManagerAndPreservesBackend() =
        runBlocking {
            val manager = FakeManager(PreferredNpuBackend.OPENCL_GPU)
            val offline = RecordingOfflineEngine()
            val bridge = AiBackendBridge(npuManager = manager, offlineFallback = offline)
            val result = bridge.estimateSubjectMatte(frame())
            assertEquals(1, manager.calls)
            assertEquals(PreferredNpuBackend.OPENCL_GPU, offline.lastBackend)
            assertEquals(PreferredNpuBackend.OPENCL_GPU, result.backendUsed)
            assertEquals(PreferredNpuBackend.OPENCL_GPU, bridge.resolveBackend())
            assertEquals(2, manager.calls)
            assertEquals(1, offline.calls)
        }

    @Test
    fun fallsBackToXnnpackCpuWhenManagerThrows() =
        runBlocking {
            val manager = FakeManager(PreferredNpuBackend.QNN_HTP, failure = RuntimeException("probe failed"))
            val offline = RecordingOfflineEngine()
            val bridge = AiBackendBridge(npuManager = manager, offlineFallback = offline)
            assertEquals(PreferredNpuBackend.XNNPACK_CPU, bridge.resolveBackend())
            val result = bridge.estimateSubjectMatte(frame())
            assertEquals(PreferredNpuBackend.XNNPACK_CPU, result.backendUsed)
            assertEquals(PreferredNpuBackend.XNNPACK_CPU, offline.lastBackend)

            val defaultBridge = AiBackendBridge(npuManager = manager)
            val defaultResult = defaultBridge.estimateSubjectMatte(frame())
            assertEquals(PreferredNpuBackend.XNNPACK_CPU, defaultResult.backendUsed)
            assertEquals(8, defaultResult.width)
            assertEquals(6, defaultResult.height)
        }

    @Test
    fun usesAvailableNeuralDelegate() =
        runBlocking {
            val manager = FakeManager(PreferredNpuBackend.QNN_HTP)
            val offline = RecordingOfflineEngine(alphaValue = 9)
            val delegate = FakeDelegate(available = true, alphaValue = 200)
            val bridge =
                AiBackendBridge(npuManager = manager, offlineFallback = offline, neuralDelegate = delegate)
            val result = bridge.estimateSubjectMatte(frame())
            assertEquals(1, delegate.runCalls)
            assertEquals(0, offline.calls)
            assertEquals(200, firstAlpha(result))
            assertEquals(0.78f, result.foregroundCoverage, 1e-4f)
            assertEquals(PreferredNpuBackend.QNN_HTP, result.backendUsed)
        }

    @Test
    fun fallsBackToOfflineEngineWhenDelegateReturnsNull() =
        runBlocking {
            val manager = FakeManager(PreferredNpuBackend.NEUROPILOT)
            val offline = RecordingOfflineEngine(alphaValue = 128)
            val delegate = FakeDelegate(available = true, alphaValue = null)
            val bridge =
                AiBackendBridge(npuManager = manager, offlineFallback = offline, neuralDelegate = delegate)
            val result = bridge.estimateSubjectMatte(frame())
            assertEquals(1, delegate.runCalls)
            assertEquals(1, offline.calls)
            assertEquals(128, firstAlpha(result))
            assertEquals(PreferredNpuBackend.NEUROPILOT, result.backendUsed)
            assertEquals(PreferredNpuBackend.NEUROPILOT, offline.lastBackend)
        }

    @Test
    fun fallsBackWhenDelegateThrowsOrUnavailableAndPreservesBackend() =
        runBlocking {
            val manager = FakeManager(PreferredNpuBackend.TENSOR_TPU)
            val offline = RecordingOfflineEngine(alphaValue = 77)
            val throwingDelegate =
                FakeDelegate(available = true, alphaValue = 200, failure = IllegalStateException("delegate failed"))
            val bridge =
                AiBackendBridge(npuManager = manager, offlineFallback = offline, neuralDelegate = throwingDelegate)
            val result = bridge.estimateSubjectMatte(frame())
            assertEquals(77, firstAlpha(result))
            assertEquals(PreferredNpuBackend.TENSOR_TPU, result.backendUsed)
            assertEquals(PreferredNpuBackend.TENSOR_TPU, offline.lastBackend)
            assertEquals(1, offline.calls)

            val unavailableDelegate = FakeDelegate(available = false, alphaValue = 200)
            val secondBridge =
                AiBackendBridge(
                    npuManager = manager,
                    offlineFallback = offline,
                    neuralDelegate = unavailableDelegate,
                )
            val secondResult = secondBridge.estimateSubjectMatte(frame())
            assertEquals(0, unavailableDelegate.runCalls)
            assertEquals(77, firstAlpha(secondResult))
            assertTrue(secondResult.backendUsed == PreferredNpuBackend.TENSOR_TPU)
        }
}
