/*
 * Kinetix3D Studio — :engine-media native bridge (Rust).
 *
 * Guarded load (TASK-P0D §1.2): host JVM unit tests run without the native
 * library; `processMasterBlockSafe` falls back to the pure-Kotlin
 * [MasterAudioDspFallback] with identical math.
 */

package com.kinetix3d.media

import android.util.Log

object KinetixAudioNative {
    private const val TAG = "KinetixAudioNative"

    val isNativeLoaded: Boolean =
        try {
            System.loadLibrary("kinetix_audio")
            Log.i(TAG, "libkinetix_audio loaded, abi=${abiVersion()}")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: ExceptionInInitializerError) {
            false
        }

    /** ABI version of the native Rust core (4). */
    external fun abiVersion(): Int

    external fun applyGainAndLimit(
        samples: FloatArray,
        gain: Float,
        limit: Float,
    )

    external fun applyCompressor(
        samples: FloatArray,
        threshold: Float,
        ratio: Float,
        attackSeconds: Float,
        releaseSeconds: Float,
        sampleRate: Float,
        state: FloatArray,
    )

    external fun applyEq(
        samples: FloatArray,
        lowDb: Float,
        midDb: Float,
        highDb: Float,
        sampleRate: Float,
        channels: Int,
        state: FloatArray,
    )

    /** Fused master bus: HPF + EQ + compressor + gain + tanh limiter. */
    @Suppress("LongParameterList")
    external fun processMasterBlock(
        samples: FloatArray,
        frameCount: Int,
        sampleRate: Float,
        masterGain: Float,
        lowDb: Float,
        midDb: Float,
        highDb: Float,
        highPassEnabled: Boolean,
        compThresholdDb: Float,
        compRatio: Float,
        compAttackMs: Float,
        compReleaseMs: Float,
        compMakeupDb: Float,
        limiterCeiling: Float,
        eqState: FloatArray,
        compState: FloatArray,
    )

    /** Native when loaded, pure-Kotlin fallback otherwise (never throws linkage errors). */
    @Suppress("LongParameterList")
    fun processMasterBlockSafe(
        samples: FloatArray,
        frameCount: Int,
        sampleRate: Float,
        masterGain: Float,
        lowDb: Float,
        midDb: Float,
        highDb: Float,
        highPassEnabled: Boolean,
        compThresholdDb: Float,
        compRatio: Float,
        compAttackMs: Float,
        compReleaseMs: Float,
        compMakeupDb: Float,
        limiterCeiling: Float,
        eqState: FloatArray,
        compState: FloatArray,
    ) {
        if (isNativeLoaded) {
            runCatching {
                processMasterBlock(
                    samples,
                    frameCount,
                    sampleRate,
                    masterGain,
                    lowDb,
                    midDb,
                    highDb,
                    highPassEnabled,
                    compThresholdDb,
                    compRatio,
                    compAttackMs,
                    compReleaseMs,
                    compMakeupDb,
                    limiterCeiling,
                    eqState,
                    compState,
                )
                return
            }
        }
        MasterAudioDspFallback.processMasterBlock(
            samples,
            frameCount,
            sampleRate,
            masterGain,
            lowDb,
            midDb,
            highDb,
            highPassEnabled,
            compThresholdDb,
            compRatio,
            compAttackMs,
            compReleaseMs,
            compMakeupDb,
            limiterCeiling,
            eqState,
            compState,
        )
    }
}
