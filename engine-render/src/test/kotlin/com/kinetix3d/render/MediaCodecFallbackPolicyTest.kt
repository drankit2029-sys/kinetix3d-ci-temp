/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM tests for the TASK-008E P0-1 decoder configure fallback policy.
 * Zero Android/MediaCodec imports: the OEM HEVC 10-bit / HDR10+ recovery order
 * is decided by DecoderFallbackPolicy and wired to MediaCodec elsewhere.
 */

package com.kinetix3d.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCodecFallbackPolicyTest {
    @Test
    fun `api 31 plus tries sdr transfer then plain hardware then software`() {
        assertEquals(
            listOf(
                DecoderConfigureAttempt.HARDWARE_SDR_TRANSFER,
                DecoderConfigureAttempt.HARDWARE_PLAIN,
                DecoderConfigureAttempt.SOFTWARE,
            ),
            DecoderFallbackPolicy.attemptSequence(31),
        )
        assertEquals(
            DecoderFallbackPolicy.attemptSequence(31),
            DecoderFallbackPolicy.attemptSequence(36),
        )
    }

    @Test
    fun `pre api 31 never requests sdr transfer`() {
        assertEquals(
            listOf(DecoderConfigureAttempt.HARDWARE_PLAIN, DecoderConfigureAttempt.SOFTWARE),
            DecoderFallbackPolicy.attemptSequence(30),
        )
        assertEquals(
            listOf(DecoderConfigureAttempt.HARDWARE_PLAIN, DecoderConfigureAttempt.SOFTWARE),
            DecoderFallbackPolicy.attemptSequence(26),
        )
    }

    @Test
    fun `software codec names are exactly c2 android and omx google families`() {
        assertTrue(DecoderFallbackPolicy.isSoftwareCodecName("c2.android.hevc.decoder"))
        assertTrue(DecoderFallbackPolicy.isSoftwareCodecName("OMX.google.h264.decoder"))
        assertFalse(DecoderFallbackPolicy.isSoftwareCodecName("c2.qti.hevc.decoder"))
        assertFalse(DecoderFallbackPolicy.isSoftwareCodecName("OMX.qcom.video.decoder.avc"))
    }

    @Test
    fun `software candidate requires non encoder matching mime and software family`() {
        val hevc = "video/hevc"
        assertTrue(
            DecoderFallbackPolicy.isSoftwareCodecCandidate(
                codecName = "c2.android.hevc.decoder",
                isEncoder = false,
                supportedTypes = listOf("video/hevc", "video/h265"),
                mime = hevc,
            ),
        )
        // Encoder is never a decode fallback.
        assertFalse(
            DecoderFallbackPolicy.isSoftwareCodecCandidate(
                codecName = "c2.android.hevc.encoder",
                isEncoder = true,
                supportedTypes = listOf(hevc),
                mime = hevc,
            ),
        )
        // Vendor hardware codec is not a software fallback.
        assertFalse(
            DecoderFallbackPolicy.isSoftwareCodecCandidate(
                codecName = "c2.qti.hevc.decoder",
                isEncoder = false,
                supportedTypes = listOf(hevc),
                mime = hevc,
            ),
        )
        // Codec must actually support the requested mime.
        assertFalse(
            DecoderFallbackPolicy.isSoftwareCodecCandidate(
                codecName = "c2.android.avc.decoder",
                isEncoder = false,
                supportedTypes = listOf("video/avc"),
                mime = hevc,
            ),
        )
        // Mime matching is case-insensitive.
        assertTrue(
            DecoderFallbackPolicy.isSoftwareCodecCandidate(
                codecName = "OMX.google.h264.decoder",
                isEncoder = false,
                supportedTypes = listOf("VIDEO/AVC"),
                mime = "video/avc",
            ),
        )
    }

    @Test
    fun `error message names the mime and stays human readable`() {
        assertEquals(
            "Unable to decode video/hevc video on this device",
            DecoderFallbackPolicy.errorMessage("video/hevc"),
        )
        assertEquals(
            "Unable to decode video/av01 video on this device",
            DecoderFallbackPolicy.errorMessage("video/av01"),
        )
    }
}
