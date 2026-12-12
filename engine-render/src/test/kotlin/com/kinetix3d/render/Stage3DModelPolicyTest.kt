package com.kinetix3d.render

import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.render.kernels.ColorAndTimeKernels
import com.kinetix3d.render.stage3d.GlbValidator
import com.kinetix3d.render.stage3d.Stage3DEngine
import kotlinx.collections.immutable.persistentMapOf
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Stage3DModelPolicyTest {
    @Test
    fun tier3TriangleCapIs25k() {
        assertEquals(25_000L, Stage3DEngine.TIER3_MAX_TRIANGLES)
        assertEquals(25_000L, Stage3DEngine.maxTrianglesFor(HardwareTier.TIER_3))
    }

    @Test
    fun tier1AndTier2UseValidatorCeiling() {
        assertEquals(100_000L, GlbValidator.MAX_TRIANGLES)
        assertEquals(GlbValidator.MAX_TRIANGLES, Stage3DEngine.maxTrianglesFor(HardwareTier.TIER_1))
        assertEquals(GlbValidator.MAX_TRIANGLES, Stage3DEngine.maxTrianglesFor(HardwareTier.TIER_2))
    }

    @Test
    fun glbAtTier3CapPassesAndAboveCapExceedsTier3Only() {
        val atCap = glbForTriangleCount(25_000L)
        val atCapResult = GlbValidator.validate(atCap)
        assertTrue(atCapResult.ok, atCapResult.errors.toString())
        assertEquals(25_000L, atCapResult.triangleCount)
        assertTrue(atCapResult.triangleCount <= Stage3DEngine.maxTrianglesFor(HardwareTier.TIER_3))

        val aboveCap = glbForTriangleCount(25_001L)
        val aboveCapResult = GlbValidator.validate(aboveCap)
        // The generic validator still accepts <100k triangles; the Tier-3
        // ceiling in GltfModelLoader.loadGlb / ensureModelLoaded rejects it.
        assertTrue(aboveCapResult.ok, aboveCapResult.errors.toString())
        assertEquals(25_001L, aboveCapResult.triangleCount)
        assertTrue(aboveCapResult.triangleCount > Stage3DEngine.maxTrianglesFor(HardwareTier.TIER_3))
        assertTrue(aboveCapResult.triangleCount <= Stage3DEngine.maxTrianglesFor(HardwareTier.TIER_1))
    }

    @Test
    fun kmatHeaderRoundTrips() {
        val alpha = byteArrayOf(0, 64, 128.toByte(), 192.toByte(), 255.toByte(), 33)
        val parsed = ColorAndTimeKernels.parseKmatHeader(kmat(width = 3, height = 2, alpha = alpha))

        assertEquals(3, parsed?.first)
        assertEquals(2, parsed?.second)
        assertTrue(alpha.contentEquals(parsed?.third ?: ByteArray(0)))
    }

    @Test
    fun kmatHeaderRejectsBadMagicAndVersion() {
        val alpha = byteArrayOf(255.toByte())
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(1, 1, alpha, magic = 0x4B4D4155)))
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(1, 1, alpha, version = 2)))
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(1, 1, alpha, version = 0)))
    }

    @Test
    fun kmatHeaderRejectsInvalidDimensionsAndPayload() {
        assertNull(ColorAndTimeKernels.parseKmatHeader(ByteArray(0)))
        assertNull(ColorAndTimeKernels.parseKmatHeader(ByteArray(16)))
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(0, 1, byteArrayOf(1))))
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(1, 0, byteArrayOf(1))))
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(1025, 1, ByteArray(1025))))
        assertNull(ColorAndTimeKernels.parseKmatHeader(kmat(1, 1025, ByteArray(1025))))
        // Truncated (5 of 6 payload bytes) and over-long (one trailing byte).
        val valid = kmat(width = 3, height = 2, alpha = ByteArray(6))
        assertNull(ColorAndTimeKernels.parseKmatHeader(valid.copyOf(valid.size - 1)))
        assertNull(ColorAndTimeKernels.parseKmatHeader(valid + byteArrayOf(0)))
    }

    @Test
    fun renderTicketAudioBandsDefaultToZero() {
        val ticket = ticket()

        assertEquals(0f, ticket.audioBass)
        assertEquals(0f, ticket.audioMid)
        assertEquals(0f, ticket.audioHigh)
        assertEquals(0f, ticket.audioRms)
    }

    @Test
    fun renderTicketCarriesExplicitAudioBands() {
        val ticket = ticket().copy(audioBass = 0.8f, audioMid = 0.5f, audioHigh = 0.3f, audioRms = 0.6f)

        assertEquals(0.8f, ticket.audioBass)
        assertEquals(0.5f, ticket.audioMid)
        assertEquals(0.3f, ticket.audioHigh)
        assertEquals(0.6f, ticket.audioRms)
    }

    private fun ticket(): RenderTicket {
        val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)
        val state =
            ProjectState(
                projectId = "policy-test",
                settings = settings,
                compositions =
                    persistentMapOf(
                        "main" to CompositionGraph("main", "Main", settings),
                    ),
                activeCompId = "main",
            )
        return RenderTicket(
            state = state,
            overrides = TransientOverrideMap.EMPTY,
            ptsUs = 0L,
            previewScale = 0.25f,
            generation = 1L,
        )
    }

    private fun kmat(
        width: Int,
        height: Int,
        alpha: ByteArray,
        magic: Int = ColorAndTimeKernels.KMAT_MAGIC,
        version: Int = ColorAndTimeKernels.KMAT_VERSION,
    ): ByteArray {
        val buf = ByteBuffer.allocate(ColorAndTimeKernels.KMAT_HEADER_BYTES + alpha.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(magic)
        buf.putInt(version)
        buf.putInt(width)
        buf.putInt(height)
        buf.put(alpha)
        return buf.array()
    }

    private fun glbForTriangleCount(triangles: Long): ByteArray {
        val json =
            """{"asset":{"version":"2.0"},""" +
                """"accessors":[{"type":"SCALAR","count":${triangles * 3}}],""" +
                """"meshes":[{"primitives":[{"indices":0}]}]}"""
        return glb(json)
    }

    /** Build a GLB: 12-byte header + space-padded JSON chunk. */
    private fun glb(json: String): ByteArray {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPadded = pad4(jsonBytes, 0x20)
        val total = 12 + 8 + jsonPadded.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(GlbValidator.GLB_MAGIC)
        buf.putInt(2)
        buf.putInt(total)
        buf.putInt(jsonPadded.size)
        buf.putInt(GlbValidator.CHUNK_JSON)
        buf.put(jsonPadded)
        return buf.array()
    }

    private fun pad4(
        bytes: ByteArray,
        pad: Int,
    ): ByteArray {
        val rem = bytes.size % 4
        if (rem == 0) return bytes
        return ByteArray(bytes.size + (4 - rem)) { if (it < bytes.size) bytes[it] else pad.toByte() }
    }
}
