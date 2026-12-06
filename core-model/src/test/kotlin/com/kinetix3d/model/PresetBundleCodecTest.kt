@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.kinetix3d.model

import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PresetBundleCodecTest {
    private fun operatorNode(
        nodeId: String,
        schemaId: String,
        modeId: String? = null,
    ): GraphNode = GraphNode(nodeId = nodeId, schemaId = schemaId, modeId = modeId)

    /** group-input -> kinetix.blur -> group-output wired chain. */
    private fun rackGraph(): NodeGraph =
        NodeGraph(
            nodes =
                persistentMapOf(
                    NodeSchemaIds.GROUP_INPUT to GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT),
                    "blur" to
                        GraphNode(
                            nodeId = "blur",
                            schemaId = "kinetix.blur",
                            modeId = "gaussian",
                            inputs =
                                persistentMapOf(
                                    "clipSource" to NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT, "clipSource"),
                                ),
                            params = persistentMapOf("radius" to ParamChannel.constant(0.02f)),
                        ),
                    NodeSchemaIds.GROUP_OUTPUT to
                        GraphNode(
                            nodeId = NodeSchemaIds.GROUP_OUTPUT,
                            schemaId = NodeSchemaIds.GROUP_OUTPUT,
                            inputs = persistentMapOf("clipSource" to NodeInput.FromNode("blur", "out")),
                        ),
                ),
        )

    private fun bundle(
        kind: PresetKind,
        graph: NodeGraph = rackGraph(),
        thumbnailWebp: ByteArray? = null,
    ): PresetBundle =
        PresetBundle(kind = kind, name = "Test ${kind.name}", graph = graph, thumbnailWebp = thumbnailWebp)

    // ---- .krack / .knode / .ktrans ProtoBuf envelope round-trip ----

    @Test
    fun `krack knode ktrans protobuf envelope round-trip`() {
        val cases =
            listOf(
                PresetKind.RACK to "krack",
                PresetKind.NODE_GRAPH to "knode",
                PresetKind.TRANSITION to "ktrans",
            )
        cases.forEach { (kind, ext) ->
            assertEquals(ext, PresetBundleCodec.fileExtension(kind))
            assertEquals(kind, PresetBundleCodec.kindForExtension(ext))
            val original = bundle(kind)
            val bytes = PresetBundleCodec.encode(original)
            // envelope magic "KPRS"
            assertEquals(0x4B.toByte(), bytes[0])
            assertEquals(0x50.toByte(), bytes[1])
            assertEquals(0x52.toByte(), bytes[2])
            assertEquals(0x53.toByte(), bytes[3])
            assertEquals(PresetBundleCodec.HEADER_BYTES + protobufPayloadSize(bytes), bytes.size)
            val decoded = PresetBundleCodec.decode(bytes)
            assertTrue(decoded.isSuccess, "kind=$kind err=${decoded.exceptionOrNull()?.message}")
            assertEquals(original, decoded.getOrThrow())
        }
    }

    private fun protobufPayloadSize(bytes: ByteArray): Int =
        java.nio.ByteBuffer
            .wrap(bytes)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .apply { position(8) }
            .int

    @Test
    fun `round-trip with WebP thumbnail uses content equals`() {
        val thumbnail = byteArrayOf(0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 0x57, 0x45, 0x42, 0x50) // RIFF....WEBP
        val original = bundle(PresetKind.RACK, thumbnailWebp = thumbnail)
        val bytes = PresetBundleCodec.encode(original)
        val decoded = PresetBundleCodec.decode(bytes).getOrThrow()
        assertEquals(original, decoded)
        assertEquals(original.hashCode(), decoded.hashCode())
        assertTrue(original.thumbnailWebp!!.contentEquals(decoded.thumbnailWebp!!))
        // a distinct-but-equal array instance still compares equal
        assertEquals(bundle(PresetKind.RACK, thumbnailWebp = thumbnail.copyOf()), decoded)
    }

    @Test
    fun `CURRENT_VERSION default and ProtoBuf-only`() {
        assertEquals(PresetBundle.CURRENT_VERSION, PresetBundleCodec.CURRENT_VERSION)
        assertEquals(
            PresetBundle.CURRENT_VERSION,
            PresetBundle(kind = PresetKind.RACK, name = "x", graph = rackGraph()).schemaVersion,
        )
    }

    // ---- rejection cases ----

    @Test
    fun `bad magic rejected`() {
        val bytes = PresetBundleCodec.encode(bundle(PresetKind.RACK)).copyOf()
        bytes[0] = 0x00
        assertTrue(PresetBundleCodec.decode(bytes).isFailure)
        // truncated
        assertTrue(PresetBundleCodec.decode(byteArrayOf(1, 2, 3)).isFailure)
    }

    @Test
    fun `schemaVersion above CURRENT_VERSION rejected`() {
        val bytes =
            PresetBundleCodec.encode(
                bundle(PresetKind.RACK).copy(
                    schemaVersion =
                        PresetBundleCodec.CURRENT_VERSION + 1,
                ),
            )
        val result = PresetBundleCodec.decode(bytes)
        assertTrue(result.isFailure, "schemaVersion > CURRENT_VERSION must be rejected")
        // schemaVersion 0 rejected too
        val zero = PresetBundleCodec.encode(bundle(PresetKind.RACK).copy(schemaVersion = 0))
        assertTrue(PresetBundleCodec.decode(zero).isFailure)
    }

    @Test
    fun `CRC32 tamper rejected`() {
        val bytes = PresetBundleCodec.encode(bundle(PresetKind.RACK, thumbnailWebp = byteArrayOf(1, 2, 3, 4))).copyOf()
        // flip a payload byte (after the 16-byte header)
        bytes[PresetBundleCodec.HEADER_BYTES + 1] =
            (bytes[PresetBundleCodec.HEADER_BYTES + 1].toInt() xor 0xFF).toByte()
        assertTrue(PresetBundleCodec.decode(bytes).isFailure)
        // flip a CRC byte
        val crcTampered = PresetBundleCodec.encode(bundle(PresetKind.RACK)).copyOf()
        crcTampered[12] = (crcTampered[12].toInt() xor 0xFF).toByte()
        assertTrue(PresetBundleCodec.decode(crcTampered).isFailure)
    }

    @Test
    fun `bundle larger than 4 MB rejected`() {
        val huge = ByteArray(PresetBundleCodec.MAX_BUNDLE_BYTES + 1)
        assertTrue(PresetBundleCodec.decode(huge).isFailure)
        // also a valid envelope padded over the ceiling
        val padded = PresetBundleCodec.encode(bundle(PresetKind.RACK)) + ByteArray(PresetBundleCodec.MAX_BUNDLE_BYTES)
        assertTrue(PresetBundleCodec.decode(padded).isFailure)
    }

    @Test
    fun `thumbnail larger than 256 KB rejected`() {
        val thumb = ByteArray(PresetBundleCodec.MAX_THUMBNAIL_BYTES + 1) { 1 }
        val bytes = PresetBundleCodec.encode(bundle(PresetKind.RACK, thumbnailWebp = thumb))
        val result = PresetBundleCodec.decode(bytes)
        assertTrue(result.isFailure, "thumbnailWebp > 256 KB must be rejected")
        // boundary: exactly 256 KB is fine
        val ok =
            PresetBundleCodec.encode(
                bundle(PresetKind.RACK, thumbnailWebp = ByteArray(PresetBundleCodec.MAX_THUMBNAIL_BYTES)),
            )
        assertTrue(PresetBundleCodec.decode(ok).isSuccess)
    }

    @Test
    fun `disconnected-subgraph cycle rejected`() {
        // output-connected passthrough + a DISCONNECTED 2-cycle a <-> b (NodeGraph.topoSort would skip it)
        val disconnectedCycle =
            rackGraph().let { base ->
                base.copy(
                    nodes =
                        base.nodes
                            .putting(
                                "a",
                                GraphNode(
                                    nodeId = "a",
                                    schemaId = "kinetix.blur",
                                    inputs = persistentMapOf("clipSource" to NodeInput.FromNode("b", "out")),
                                ),
                            ).putting(
                                "b",
                                GraphNode(
                                    nodeId = "b",
                                    schemaId = "kinetix.glow",
                                    inputs = persistentMapOf("clipSource" to NodeInput.FromNode("a", "out")),
                                ),
                            ),
                )
            }
        // sanity: NodeGraph.topoSort() skips disconnected nodes and would SUCCEED
        assertTrue(disconnectedCycle.topoSort() is TopoSortResult.Success)
        assertTrue(PresetBundleCodec.hasCycle(disconnectedCycle))
        val bytes = PresetBundleCodec.encode(bundle(PresetKind.NODE_GRAPH, graph = disconnectedCycle))
        val result = PresetBundleCodec.decode(bytes)
        assertTrue(result.isFailure, "cycle in disconnected subgraph must be rejected")
        assertNotNull(result.exceptionOrNull())
    }

    @Test
    fun `self-cycle rejected`() {
        val selfCycle =
            NodeGraph(
                nodes =
                    persistentMapOf(
                        "a" to
                            GraphNode(
                                "a",
                                "kinetix.blur",
                                inputs =
                                    persistentMapOf("clipSource" to NodeInput.FromNode("a", "out")),
                            ),
                    ),
                outputNodeId = "a",
            )
        assertTrue(
            PresetBundleCodec
                .decode(
                    PresetBundleCodec.encode(bundle(PresetKind.NODE_GRAPH, graph = selfCycle)),
                ).isFailure,
        )
    }

    @Test
    fun `unknown schemaId rejected`() {
        val unknown =
            rackGraph().let {
                it.copy(
                    nodes = it.nodes.putting("x", operatorNode("x", "kinetix.does-not-exist")),
                )
            }
        val bytes = PresetBundleCodec.encode(bundle(PresetKind.NODE_GRAPH, graph = unknown))
        val result = PresetBundleCodec.decode(bytes)
        assertTrue(result.isFailure, "unknown schemaId must be rejected")
    }

    @Test
    fun `node and param count bounds enforced`() {
        // exceeding MAX_NODES
        val many =
            (0 until PresetBundleCodec.MAX_NODES + 1).fold(
                persistentMapOf<String, GraphNode>(),
            ) { acc, i -> acc.putting("n$i", operatorNode("n$i", "kinetix.blur")) }
        val bigGraph = NodeGraph(nodes = many, outputNodeId = "n0")
        assertTrue(
            PresetBundleCodec
                .decode(
                    PresetBundleCodec.encode(bundle(PresetKind.NODE_GRAPH, graph = bigGraph)),
                ).isFailure,
        )
    }
}
