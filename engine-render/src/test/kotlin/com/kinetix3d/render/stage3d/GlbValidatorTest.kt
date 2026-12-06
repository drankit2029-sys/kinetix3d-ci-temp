package com.kinetix3d.render.stage3d

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlbValidatorTest {
    /** Build a GLB: 12-byte header + JSON chunk (+ optional BIN chunk). */
    private fun glb(
        json: String,
        version: Int = 2,
        magic: Int = GlbValidator.GLB_MAGIC,
        declaredLengthOverride: Int? = null,
        binBytes: Int = 0,
    ): ByteArray {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPadded = pad4(jsonBytes, 0x20)
        val binPadded = if (binBytes > 0) pad4(ByteArray(binBytes), 0) else ByteArray(0)
        val total = 12 + 8 + jsonPadded.size + (if (binBytes > 0) 8 + binPadded.size else 0)
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(magic)
        buf.putInt(version)
        buf.putInt(declaredLengthOverride ?: total)
        buf.putInt(jsonPadded.size)
        buf.putInt(GlbValidator.CHUNK_JSON)
        buf.put(jsonPadded)
        if (binBytes > 0) {
            buf.putInt(binPadded.size)
            buf.putInt(GlbValidator.CHUNK_BIN)
            buf.put(binPadded)
        }
        return buf.array()
    }

    private fun pad4(
        bytes: ByteArray,
        pad: Int,
    ): ByteArray {
        val rem = bytes.size % 4
        if (rem == 0) return bytes
        val out = ByteArray(bytes.size + (4 - rem)) { if (it < bytes.size) bytes[it] else pad.toByte() }
        return out
    }

    private val simpleJson =
        """{"asset":{"version":"2.0"},"accessors":[{"type":"VEC3","count":1234},{"type":"SCALAR","count":999999}],"meshes":[]}"""

    @Test
    fun `accepts a valid glb`() {
        val result = GlbValidator.validate(glb(simpleJson))
        assertTrue(result.ok, result.errors.toString())
        assertEquals(2, result.version)
        assertEquals(1234L, result.vertexCount)
    }

    @Test
    fun `rejects bad magic`() {
        val result = GlbValidator.validate(glb(simpleJson, magic = 0x12345678))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("magic") })
    }

    @Test
    fun `rejects version 1`() {
        val result = GlbValidator.validate(glb(simpleJson, version = 1))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("version") })
    }

    @Test
    fun `rejects a buffer larger than 32 MB`() {
        val big = ByteArray(GlbValidator.MAX_BYTES + 1)
        val result = GlbValidator.validate(big)
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("32 MB") })
    }

    @Test
    fun `rejects more than 250k vertices`() {
        val json = """{"accessors":[{"type":"VEC3","count":250001}]}"""
        val result = GlbValidator.validate(glb(json))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("vertex count") })
    }

    @Test
    fun `exactly 250k vertices is accepted`() {
        val json = """{"accessors":[{"type":"VEC3","count":250000}]}"""
        val result = GlbValidator.validate(glb(json))
        assertTrue(result.ok, result.errors.toString())
    }

    @Test
    fun `non vec3 accessors do not count as vertices`() {
        val json = """{"accessors":[{"type":"SCALAR","count":999999},{"type":"VEC2","count":500000}]}"""
        val result = GlbValidator.validate(glb(json))
        assertTrue(result.ok, result.errors.toString())
        assertEquals(0L, result.vertexCount)
    }

    @Test
    fun `rejects tiny buffers and missing json chunk`() {
        assertFalse(GlbValidator.validate(ByteArray(4)).ok)
        val noJson =
            ByteBuffer
                .allocate(20)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    putInt(GlbValidator.GLB_MAGIC)
                    putInt(2)
                    putInt(20)
                    putInt(0)
                    putInt(GlbValidator.CHUNK_BIN)
                }.array()
        val result = GlbValidator.validate(noJson)
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("JSON") })
    }

    @Test
    fun `extracts json chunk text`() {
        val json = GlbValidator.extractJsonChunk(glb(simpleJson))
        assertNotNull(json)
        assertTrue(json.contains("accessors"))
        assertNull(GlbValidator.extractJsonChunk(ByteArray(2)))
    }

    @Test
    fun `handles bin chunk after json`() {
        val result = GlbValidator.validate(glb(simpleJson, binBytes = 16))
        assertTrue(result.ok, result.errors.toString())
    }
}
