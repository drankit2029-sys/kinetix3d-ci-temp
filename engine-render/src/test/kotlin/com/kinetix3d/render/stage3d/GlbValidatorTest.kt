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
        binData: ByteArray = ByteArray(0),
    ): ByteArray {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPadded = pad4(jsonBytes, 0x20)
        val binPadded = if (binData.isNotEmpty()) pad4(binData, 0) else ByteArray(0)
        val total = 12 + 8 + jsonPadded.size + (if (binData.isNotEmpty()) 8 + binPadded.size else 0)
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(magic)
        buf.putInt(version)
        buf.putInt(declaredLengthOverride ?: total)
        buf.putInt(jsonPadded.size)
        buf.putInt(GlbValidator.CHUNK_JSON)
        buf.put(jsonPadded)
        if (binData.isNotEmpty()) {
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

    private fun pngHeader(
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArray(24)
        out[0] = 0x89.toByte()
        out[1] = 'P'.code.toByte()
        out[2] = 'N'.code.toByte()
        out[3] = 'G'.code.toByte()
        out[4] = 0x0D
        out[5] = 0x0A
        out[6] = 0x1A
        out[7] = 0x0A
        out[8] = 0
        out[9] = 0
        out[10] = 0
        out[11] = 13
        out[12] = 'I'.code.toByte()
        out[13] = 'H'.code.toByte()
        out[14] = 'D'.code.toByte()
        out[15] = 'R'.code.toByte()
        putBe32(out, 16, width)
        putBe32(out, 20, height)
        return out
    }

    private fun jpegHeader(
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArray(21)
        out[0] = 0xFF.toByte()
        out[1] = 0xD8.toByte()
        out[2] = 0xFF.toByte()
        out[3] = 0xC0.toByte()
        out[4] = 0x00
        out[5] = 0x11
        out[6] = 0x08
        out[7] = (height shr 8).toByte()
        out[8] = height.toByte()
        out[9] = (width shr 8).toByte()
        out[10] = width.toByte()
        out[11] = 0x03
        return out
    }

    private fun webpLossless(
        width: Int,
        height: Int,
    ): ByteArray {
        val b = (width - 1) or ((height - 1) shl 14)
        return byteArrayOf(
            'R'.code.toByte(),
            'I'.code.toByte(),
            'F'.code.toByte(),
            'F'.code.toByte(),
            0,
            0,
            0,
            0,
            'W'.code.toByte(),
            'E'.code.toByte(),
            'B'.code.toByte(),
            'P'.code.toByte(),
            'V'.code.toByte(),
            'P'.code.toByte(),
            '8'.code.toByte(),
            'L'.code.toByte(),
            0,
            0,
            0,
            0,
            0x2F,
            b.toByte(),
            (b shr 8).toByte(),
            (b shr 16).toByte(),
            (b shr 24).toByte(),
        )
    }

    private fun putBe32(
        out: ByteArray,
        index: Int,
        value: Int,
    ) {
        out[index] = (value shr 24).toByte()
        out[index + 1] = (value shr 16).toByte()
        out[index + 2] = (value shr 8).toByte()
        out[index + 3] = value.toByte()
    }

    private val simpleJson =
        """{"asset":{"version":"2.0"},"accessors":[{"type":"VEC3","count":1234},{"type":"SCALAR","count":999999}],"meshes":[]}"""

    @Test
    fun `accepts a valid glb`() {
        val result = GlbValidator.validate(glb(simpleJson))
        assertTrue(result.ok, result.errors.toString())
        assertEquals(2, result.version)
        assertEquals(1234L, result.vertexCount)
        assertEquals(0, result.meshCount)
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
    fun `rejects a buffer larger than 15 MB`() {
        val big = ByteArray(GlbValidator.MAX_BYTES + 1)
        val result = GlbValidator.validate(big)
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("15 MB") })
    }

    @Test
    fun `rejects more than 100k vertices`() {
        val json = """{"asset":{"version":"2.0"},"accessors":[{"type":"VEC3","count":100001}]}"""
        val result = GlbValidator.validate(glb(json))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("vertex count") })
    }

    @Test
    fun `exactly 100k vertices is accepted`() {
        val json = """{"asset":{"version":"2.0"},"accessors":[{"type":"VEC3","count":100000}]}"""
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
    fun `tiny buffers and missing json chunk are rejected`() {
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
        val result = GlbValidator.validate(glb(simpleJson, binData = ByteArray(16)))
        assertTrue(result.ok, result.errors.toString())
    }

    @Test
    fun `rejects more than 100k triangles`() {
        val json =
            """{"asset":{"version":"2.0"},"accessors":[{"type":"SCALAR","count":300003}],""" +
                """"meshes":[{"primitives":[{"indices":0}]}]}"""
        val result = GlbValidator.validate(glb(json))
        assertFalse(result.ok)
        assertEquals(100001L, result.triangleCount)
        assertTrue(result.errors.any { it.contains("triangle count") })
    }

    @Test
    fun `exactly 100k triangles is accepted`() {
        val json =
            """{"asset":{"version":"2.0"},"accessors":[{"type":"SCALAR","count":300000}],""" +
                """"meshes":[{"primitives":[{"indices":0}]}]}"""
        val result = GlbValidator.validate(glb(json))
        assertTrue(result.ok, result.errors.toString())
        assertEquals(100000L, result.triangleCount)
    }

    @Test
    fun `unindexed primitives count triangles from POSITION`() {
        val json =
            """{"asset":{"version":"2.0"},"accessors":[{"type":"VEC3","count":300}],""" +
                """"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}"""
        val result = GlbValidator.validate(glb(json))
        assertTrue(result.ok, result.errors.toString())
        assertEquals(100L, result.triangleCount)
    }

    @Test
    fun `rejects embedded png texture larger than 2048`() {
        val png = pngHeader(4096, 4096)
        val json =
            """{"asset":{"version":"2.0"},"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${png.size}}],""" +
                """"images":[{"bufferView":0,"mimeType":"image/png"}]}"""
        val result = GlbValidator.validate(glb(json, binData = png))
        assertFalse(result.ok)
        assertEquals(4096, result.maxTextureDimension)
        assertTrue(result.errors.any { it.contains("texture dimension") })
    }

    @Test
    fun `rejects embedded jpeg texture larger than 2048`() {
        val jpeg = jpegHeader(4096, 2160)
        val json =
            """{"asset":{"version":"2.0"},"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${jpeg.size}}],""" +
                """"images":[{"bufferView":0,"mimeType":"image/jpeg"}]}"""
        val result = GlbValidator.validate(glb(json, binData = jpeg))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("texture dimension") })
    }

    @Test
    fun `rejects embedded webp texture larger than 2048`() {
        val webp = webpLossless(4096, 4096)
        val json =
            """{"asset":{"version":"2.0"},"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${webp.size}}],""" +
                """"images":[{"bufferView":0,"mimeType":"image/webp"}]}"""
        val result = GlbValidator.validate(glb(json, binData = webp))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("texture dimension") })
    }

    @Test
    fun `exactly 2048 texture is accepted`() {
        val png = pngHeader(2048, 2048)
        val json =
            """{"asset":{"version":"2.0"},"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${png.size}}],""" +
                """"images":[{"bufferView":0,"mimeType":"image/png"}]}"""
        val result = GlbValidator.validate(glb(json, binData = png))
        assertTrue(result.ok, result.errors.toString())
        assertEquals(2048, result.maxTextureDimension)
    }

    @Test
    fun `rejects too many meshes and materials`() {
        val meshes = (1..17).joinToString(",") { "{}" }
        val materials = (1..17).joinToString(",") { "{}" }
        val json = """{"asset":{"version":"2.0"},"meshes":[$meshes],"materials":[$materials]}"""
        val result = GlbValidator.validate(glb(json))
        assertFalse(result.ok)
        assertEquals(17, result.meshCount)
        assertEquals(17, result.materialCount)
        assertTrue(result.errors.any { it.contains("mesh count") })
        assertTrue(result.errors.any { it.contains("material count") })
    }

    @Test
    fun `rejects external and traversal uris`() {
        val http = """{"asset":{"version":"2.0"},"buffers":[{"uri":"http://evil.example/x.bin","byteLength":4}]}"""
        assertTrue(GlbValidator.validate(glb(http)).errors.any { it.contains("URI") })
        val file = """{"asset":{"version":"2.0"},"images":[{"uri":"file:///etc/passwd"}]}"""
        assertTrue(GlbValidator.validate(glb(file)).errors.any { it.contains("URI") })
        val traversal = """{"asset":{"version":"2.0"},"buffers":[{"uri":"../secret.bin","byteLength":4}]}"""
        assertTrue(GlbValidator.validate(glb(traversal)).errors.any { it.contains("URI") })
        val data =
            """{"asset":{"version":"2.0"},"buffers":[""" +
                """{"uri":"data:application/octet-stream;base64,AAAA","byteLength":4}]}"""
        assertTrue(GlbValidator.validate(glb(data)).ok, GlbValidator.validate(glb(data)).errors.toString())
    }

    @Test
    fun `rejects truncated json and bin chunks`() {
        val jsonBytes = "{\"asset\":".toByteArray(Charsets.UTF_8)
        val truncatedJson =
            ByteBuffer
                .allocate(12 + 8 + jsonBytes.size)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    putInt(GlbValidator.GLB_MAGIC)
                    putInt(2)
                    putInt(12 + 8 + jsonBytes.size)
                    putInt(jsonBytes.size + 32)
                    putInt(GlbValidator.CHUNK_JSON)
                    put(jsonBytes)
                }.array()
        val jsonResult = GlbValidator.validate(truncatedJson)
        assertFalse(jsonResult.ok)
        assertTrue(jsonResult.errors.any { it.contains("overflows") })

        val json = """{"asset":{"version":"2.0"}}"""
        val jsonPadded = pad4(json.toByteArray(Charsets.UTF_8), 0x20)
        val truncatedBin =
            ByteBuffer
                .allocate(12 + 8 + jsonPadded.size + 8 + 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    putInt(GlbValidator.GLB_MAGIC)
                    putInt(2)
                    putInt(12 + 8 + jsonPadded.size + 8 + 4)
                    putInt(jsonPadded.size)
                    putInt(GlbValidator.CHUNK_JSON)
                    put(jsonPadded)
                    putInt(64)
                    putInt(GlbValidator.CHUNK_BIN)
                    put(ByteArray(4))
                }.array()
        val binResult = GlbValidator.validate(truncatedBin)
        assertFalse(binResult.ok)
        assertTrue(binResult.errors.any { it.contains("overflows") })
    }

    @Test
    fun `rejects malformed json chunk`() {
        val result = GlbValidator.validate(glb("{\"asset\": [not valid"))
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("malformed JSON") })
    }

    @Test
    fun `json path enforces the same ceilings`() {
        val tooMany = """{"asset":{"version":"2.0"},"meshes":[${(1..17).joinToString(",") { "{}" }}]}"""
        val result = GlbValidator.validateJson(tooMany.toByteArray(Charsets.UTF_8))
        assertFalse(result.ok)
        val ok = GlbValidator.validateJson("""{"asset":{"version":"2.0"},"meshes":[{}]}""".toByteArray(Charsets.UTF_8))
        assertTrue(ok.ok, ok.errors.toString())
        val external =
            """{"asset":{"version":"2.0"},"images":[{"uri":"https://evil.example/a.png"}]}"""
        assertTrue(GlbValidator.validateJson(external.toByteArray()).errors.any { it.contains("URI") })
    }
}
