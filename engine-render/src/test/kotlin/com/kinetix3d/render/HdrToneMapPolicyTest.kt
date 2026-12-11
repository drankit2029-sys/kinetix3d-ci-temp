/*
 * Kinetix3D Studio — engine-render
 * Pure-JVM tests for the TASK-011B HDR10/HLG tone-mapping policy.
 * Zero Android imports: HdrToneMapPolicy mirrors MediaFormat color-transfer values.
 */

package com.kinetix3d.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HdrToneMapPolicyTest {
    private val hdrTransfers =
        listOf(HdrToneMapPolicy.TRANSFER_ST2084, HdrToneMapPolicy.TRANSFER_HLG)

    @Test
    fun `api 26 to 37 requests sdr transfer only above 30 and never when quirked`() {
        for (sdk in 31..37) {
            assertTrue(HdrToneMapPolicy.shouldRequestSdrTransfer(sdk, forceSdrToneMapQuirk = false))
            assertFalse(HdrToneMapPolicy.shouldRequestSdrTransfer(sdk, forceSdrToneMapQuirk = true))
        }
        for (sdk in 26..30) {
            assertFalse(HdrToneMapPolicy.shouldRequestSdrTransfer(sdk, forceSdrToneMapQuirk = false))
        }
    }

    @Test
    fun `api 31 plus sdr output transfer never double tone maps`() {
        for (sdk in 31..37) {
            for (input in hdrTransfers) {
                assertEquals(
                    HdrToneMapPolicy.HDR_MODE_SDR,
                    HdrToneMapPolicy.resolveHdrMode(
                        sdkInt = sdk,
                        requestedSdrTransfer = true,
                        outputColorTransfer = HdrToneMapPolicy.TRANSFER_SDR_VIDEO,
                        inputColorTransfer = input,
                    ),
                )
                assertEquals(
                    HdrToneMapPolicy.HDR_MODE_SDR,
                    HdrToneMapPolicy.resolveHdrMode(
                        sdkInt = sdk,
                        requestedSdrTransfer = true,
                        outputColorTransfer = null,
                        inputColorTransfer = input,
                    ),
                )
            }
        }
    }

    @Test
    fun `oem ignoring sdr transfer request activates glsl tone mapping`() {
        for (sdk in 31..37) {
            assertEquals(
                HdrToneMapPolicy.HDR_MODE_PQ,
                HdrToneMapPolicy.resolveHdrMode(
                    sdk,
                    true,
                    HdrToneMapPolicy.TRANSFER_ST2084,
                    HdrToneMapPolicy.TRANSFER_ST2084,
                ),
            )
            assertEquals(
                HdrToneMapPolicy.HDR_MODE_HLG,
                HdrToneMapPolicy.resolveHdrMode(
                    sdk,
                    true,
                    HdrToneMapPolicy.TRANSFER_HLG,
                    HdrToneMapPolicy.TRANSFER_HLG,
                ),
            )
        }
    }

    @Test
    fun `api 26 to 30 activates shader tone mapping from input transfer`() {
        for (sdk in 26..30) {
            assertEquals(
                HdrToneMapPolicy.HDR_MODE_PQ,
                HdrToneMapPolicy.resolveHdrMode(sdk, false, null, HdrToneMapPolicy.TRANSFER_ST2084),
            )
            assertEquals(
                HdrToneMapPolicy.HDR_MODE_HLG,
                HdrToneMapPolicy.resolveHdrMode(sdk, false, null, HdrToneMapPolicy.TRANSFER_HLG),
            )
            assertEquals(
                HdrToneMapPolicy.HDR_MODE_SDR,
                HdrToneMapPolicy.resolveHdrMode(sdk, false, null, HdrToneMapPolicy.TRANSFER_SDR_VIDEO),
            )
        }
    }

    @Test
    fun `force sdr tone map quirk maps from output or input transfer`() {
        assertFalse(HdrToneMapPolicy.shouldRequestSdrTransfer(35, forceSdrToneMapQuirk = true))
        assertEquals(
            HdrToneMapPolicy.HDR_MODE_PQ,
            HdrToneMapPolicy.resolveHdrMode(
                35,
                true,
                HdrToneMapPolicy.TRANSFER_ST2084,
                null,
                forceSdrToneMapQuirk = true,
            ),
        )
        assertEquals(
            HdrToneMapPolicy.HDR_MODE_HLG,
            HdrToneMapPolicy.resolveHdrMode(
                35,
                true,
                null,
                HdrToneMapPolicy.TRANSFER_HLG,
                forceSdrToneMapQuirk = true,
            ),
        )
        assertEquals(
            HdrToneMapPolicy.HDR_MODE_SDR,
            HdrToneMapPolicy.resolveHdrMode(
                35,
                true,
                HdrToneMapPolicy.TRANSFER_SDR_VIDEO,
                HdrToneMapPolicy.TRANSFER_HLG,
                forceSdrToneMapQuirk = true,
            ),
        )
    }

    @Test
    fun `transfer constants mirror media format values`() {
        assertEquals(3, HdrToneMapPolicy.TRANSFER_SDR_VIDEO)
        assertEquals(6, HdrToneMapPolicy.TRANSFER_ST2084)
        assertEquals(7, HdrToneMapPolicy.TRANSFER_HLG)
        assertEquals(HdrToneMapPolicy.HDR_MODE_PQ, HdrToneMapPolicy.transferToHdrMode(6))
        assertEquals(HdrToneMapPolicy.HDR_MODE_HLG, HdrToneMapPolicy.transferToHdrMode(7))
        assertEquals(HdrToneMapPolicy.HDR_MODE_SDR, HdrToneMapPolicy.transferToHdrMode(3))
        assertEquals(HdrToneMapPolicy.HDR_MODE_SDR, HdrToneMapPolicy.transferToHdrMode(null))
    }

    @Test
    fun `oes hdr blit es 3 shaders satisfy portability contract`() {
        val vertex = OesHdrBlitKernel.VERTEX_SHADER_ES3
        val fragment = OesHdrBlitKernel.FRAGMENT_SHADER_ES3
        assertTrue(vertex.contains("#version 300 es"))
        assertTrue(fragment.contains("#version 300 es"))
        assertTrue(fragment.contains("#extension GL_OES_EGL_image_external_essl3 : require"))
        assertTrue(fragment.contains("precision highp float;"))
        assertFalse(fragment.contains("precision mediump float;"))
        assertFalse(vertex.contains('$'))
        assertFalse(fragment.contains('$'))
        assertEquals(1, Regex("uniform\\s+samplerExternalOES\\s+uTexture\\s*;").findAll(fragment).count())
    }

    @Test
    fun `oes hdr blit es 1 fallback stays legacy`() {
        val fragment = OesHdrBlitKernel.FRAGMENT_SHADER_ES1
        assertFalse(fragment.contains("#version 300 es"))
        assertTrue(fragment.contains("#extension GL_OES_EGL_image_external : require"))
        assertTrue(fragment.contains("precision highp float;"))
        assertTrue(fragment.contains("texture2D"))
    }
}
