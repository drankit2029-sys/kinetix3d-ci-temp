@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.kinetix3d.model

import kotlinx.collections.immutable.persistentMapOf
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresetShareCardCodecTest {
    private fun smallPayload(): PresetShareCardPayload =
        PresetShareCardPayload(
            title = "Neon Nights",
            creatorHandle = "@alice",
            remixedFrom = "@bob",
            nodes =
                listOf(
                    CompactNodeEntry(
                        schemaId = "kinetix.blur",
                        modeId = "gaussian",
                        params = mapOf("radius" to 0.02f, "quality" to 2f),
                    ),
                    CompactNodeEntry(schemaId = "kinetix.glow", params = mapOf("intensity" to 0.75f)),
                ),
        )

    /** group-input -> blur(enabled) -> glow(disabled) -> group-output. */
    private fun graphWithDisabledNode(): NodeGraph =
        NodeGraph(
            nodes =
                persistentMapOf(
                    NodeSchemaIds.GROUP_INPUT to GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT),
                    "blur" to
                        GraphNode(
                            nodeId = "blur",
                            schemaId = "kinetix.blur",
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT)),
                            params = persistentMapOf("radius" to ParamChannel.constant(0.02f)),
                        ),
                    "glow" to
                        GraphNode(
                            nodeId = "glow",
                            schemaId = "kinetix.glow",
                            enabled = false,
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode("blur", "out")),
                            params = persistentMapOf("intensity" to ParamChannel.constant(0.5f)),
                        ),
                    NodeSchemaIds.GROUP_OUTPUT to
                        GraphNode(
                            nodeId = NodeSchemaIds.GROUP_OUTPUT,
                            schemaId = NodeSchemaIds.GROUP_OUTPUT,
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode("glow", "out")),
                        ),
                ),
        )

    private fun randomToken(
        random: Random,
        length: Int,
    ): String = buildString { repeat(length) { append('a' + random.nextInt(26)) } }

    private fun oversizedPayload(): PresetShareCardPayload {
        val random = Random(7)
        val nodes =
            (0 until 80).map {
                CompactNodeEntry(
                    schemaId = "kinetix.share.${randomToken(random, 24)}",
                    modeId = randomToken(random, 12),
                    params = (0 until 4).associate { randomToken(random, 8) to random.nextFloat() },
                )
            }
        return PresetShareCardPayload(title = "Oversized", creatorHandle = "@big", nodes = nodes)
    }

    @Test
    fun `round trips payload through payload and url forms`() {
        val payload = smallPayload()
        val encoded = PresetShareCardCodec.encodePayload(payload).getOrThrow()
        assertTrue(encoded.length <= PresetShareCardCodec.MAX_PAYLOAD_BYTES)

        val httpsUrl = PresetShareCardCodec.encodeUrl(payload).getOrThrow()
        assertTrue(httpsUrl.startsWith(PresetShareCardCodec.HTTPS_PREFIX))
        assertTrue(httpsUrl.endsWith(encoded))

        val appUrl = PresetShareCardCodec.encodeUrl(payload, useAppScheme = true).getOrThrow()
        assertTrue(appUrl.startsWith(PresetShareCardCodec.SCHEME_PREFIX))

        listOf(encoded, httpsUrl, appUrl).forEach { wire ->
            val decoded = PresetShareCardCodec.decode(wire).getOrThrow()
            assertEquals(PresetShareCardCodec.CURRENT_VERSION, decoded.version)
            assertEquals(payload.title, decoded.title)
            assertEquals("@alice", decoded.creatorHandle)
            assertEquals("@bob", decoded.remixedFrom)
            assertEquals(payload.nodes, decoded.nodes)
        }
    }

    @Test
    fun `encode sanitizes creator handle and remixed from`() {
        val payload = smallPayload().copy(creatorHandle = " Alice Smith ", remixedFrom = "bob\n")
        val wire = PresetShareCardCodec.encodePayload(payload).getOrThrow()
        val decoded = PresetShareCardCodec.decode(wire).getOrThrow()
        assertEquals("@AliceSmith", decoded.creatorHandle)
        assertEquals("@bob", decoded.remixedFrom)
    }

    @Test
    fun `blank required fields are rejected`() {
        assertTrue(PresetShareCardCodec.encodePayload(smallPayload().copy(title = " ")).isFailure)
        assertTrue(PresetShareCardCodec.encodePayload(smallPayload().copy(creatorHandle = " ")).isFailure)
        assertTrue(PresetShareCardCodec.encodePayload(smallPayload().copy(creatorHandle = "!!!")).isFailure)
        assertTrue(PresetShareCardCodec.encodePayload(smallPayload().copy(nodes = emptyList())).isFailure)
    }

    @Test
    fun `from node graph keeps active operators in topo order and skips groups and disabled nodes`() {
        val payload =
            PresetShareCardCodec.fromNodeGraph(
                title = "Rack",
                creatorHandle = "alice",
                graph = graphWithDisabledNode(),
            )
        val blurNode = payload.nodes.single()
        assertEquals(listOf("kinetix.blur"), payload.nodes.map { it.schemaId })
        assertEquals(0.02f, blurNode.params.getValue("radius"))
        assertEquals("@alice", payload.creatorHandle)
    }

    @Test
    fun `single byte tamper fails integrity check`() {
        val envelope = Base64.getUrlDecoder().decode(PresetShareCardCodec.encodePayload(smallPayload()).getOrThrow())

        val tampered = envelope.copyOf()
        tampered[5] = (tampered[5].toInt() xor 0x01).toByte()
        val tamperedWire = Base64.getUrlEncoder().withoutPadding().encodeToString(tampered)
        assertTrue(PresetShareCardCodec.decode(tamperedWire).isFailure)

        val crcTampered = envelope.copyOf()
        crcTampered[1] = (crcTampered[1].toInt() xor 0x01).toByte()
        val crcWire = Base64.getUrlEncoder().withoutPadding().encodeToString(crcTampered)
        val crcResult = PresetShareCardCodec.decode(crcWire)
        assertTrue(crcResult.isFailure)
        assertTrue(crcResult.exceptionOrNull()?.message?.contains("CRC32") == true)
    }

    @Test
    fun `oversized payload is rejected on encode and decode`() {
        val encodeResult = PresetShareCardCodec.encodePayload(oversizedPayload())
        assertTrue(encodeResult.isFailure)
        assertTrue(encodeResult.exceptionOrNull()?.message?.contains("600") == true)

        val decodeResult = PresetShareCardCodec.decode("A".repeat(PresetShareCardCodec.MAX_PAYLOAD_BYTES + 1))
        assertTrue(decodeResult.isFailure)
        assertTrue(decodeResult.exceptionOrNull()?.message?.contains("600") == true)
    }

    @Test
    fun `zip bomb beyond decompression ceiling is rejected`() {
        // Highly compressible 9000-byte payload (over the 8 KB ceiling) that still
        // fits comfortably under the 600-byte QR payload ceiling.
        val bomb = ByteArray(9000)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        val compressed: ByteArray
        try {
            deflater.setInput(bomb)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            compressed = out.toByteArray()
        } finally {
            deflater.end()
        }

        val crc = CRC32().apply { update(bomb) }.value.toInt()
        val envelope = ByteArray(1 + 4 + compressed.size)
        envelope[0] = PresetShareCardCodec.CURRENT_VERSION.toByte()
        envelope[1] = (crc and 0xFF).toByte()
        envelope[2] = ((crc ushr 8) and 0xFF).toByte()
        envelope[3] = ((crc ushr 16) and 0xFF).toByte()
        envelope[4] = ((crc ushr 24) and 0xFF).toByte()
        compressed.copyInto(envelope, 5)
        val wire = Base64.getUrlEncoder().withoutPadding().encodeToString(envelope)

        assertTrue(wire.length <= PresetShareCardCodec.MAX_PAYLOAD_BYTES)
        val result = PresetShareCardCodec.decode(wire)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("8192") == true)
    }

    @Test
    fun `sanitize handle normalizes at sign strips invalid chars and caps length`() {
        assertEquals("@alice", PresetShareCardCodec.sanitizeHandle("  @alice  "))
        assertEquals("@AliceSmith", PresetShareCardCodec.sanitizeHandle(" Alice Smith "))
        assertEquals("@bob", PresetShareCardCodec.sanitizeHandle("bob\n\t"))
        assertEquals("@carol", PresetShareCardCodec.sanitizeHandle("@@carol"))
        assertEquals("", PresetShareCardCodec.sanitizeHandle("!!! ???"))
        assertEquals("@" + "a".repeat(32), PresetShareCardCodec.sanitizeHandle("a".repeat(40)))
    }

    @Test
    fun `node breakdown formatter includes metadata and formatted parameters`() {
        val text =
            NodeBreakdownFormatter.format(
                graph = graphWithDisabledNode(),
                title = "Neon Nights",
                creatorHandle = "@alice",
                remixedFrom = "@bob",
            )
        assertTrue(text.contains("Neon Nights"))
        assertTrue(text.contains("@alice"))
        assertTrue(text.contains("@bob"))
        assertTrue(text.contains("Blur"))
        assertTrue(text.contains("radius=0.02"))
        assertFalse(text.contains("Glow"))
    }
}
