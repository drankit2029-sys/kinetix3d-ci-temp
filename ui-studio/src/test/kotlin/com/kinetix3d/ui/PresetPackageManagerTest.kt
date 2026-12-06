package com.kinetix3d.ui

import com.kinetix3d.model.BuiltInTransitions
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.PresetBundle
import com.kinetix3d.model.PresetBundleCodec
import com.kinetix3d.model.PresetKind
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PresetPackageManagerTest {
    // ---------------- BuiltInTransitions.all read dynamically ----------------

    @Test
    fun builtInTransitionsAllHas8AndIsDynamic() {
        assertEquals(8, BuiltInTransitions.all.size)
        assertEquals(8, builtInTransitionPresets().size)
        // iterate dynamically; no hardcoded titles in this test
        assertTrue(BuiltInTransitions.all.isNotEmpty())
        BuiltInTransitions.all.forEach { bundle ->
            assertEquals(PresetKind.TRANSITION, bundle.kind)
            assertTrue(bundle.name.isNotBlank())
        }
    }

    @Test
    fun presetKindLabels() {
        assertEquals("Rack", presetKindLabel(PresetKind.RACK))
        assertEquals("Node Graph", presetKindLabel(PresetKind.NODE_GRAPH))
        assertEquals("Transition", presetKindLabel(PresetKind.TRANSITION))
    }

    // ---------------- PresetBundleCodec round-trip across every item ----------------

    @Test
    fun presetBundleCodecRoundTripAcrossEveryBuiltInTransition() {
        // dynamic over BuiltInTransitions.all — asserting size 8, no hardcoded titles
        assertEquals(8, BuiltInTransitions.all.size)
        for (bundle in BuiltInTransitions.all) {
            val bytes = PresetBundleCodec.encode(bundle)
            val decoded = PresetBundleCodec.decode(bytes)
            assertTrue(
                decoded.isSuccess,
                "round-trip failed for '${bundle.name}': ${decoded.exceptionOrNull()?.message}",
            )
            assertEquals(bundle, decoded.getOrThrow(), "round-trip mismatch for '${bundle.name}'")
            // also through our pure helper
            val viaHelper = decodePresetBundle(bytes)
            val success = assertIs<PresetImportResult.Success>(viaHelper, "helper failed for '${bundle.name}'")
            assertEquals(bundle, success.bundle)
            // re-encode encoded bytes byte-identically? at least re-decode equal
            assertEquals(bundle, PresetBundleCodec.decode(encodePresetBundle(bundle)).getOrThrow())
        }
    }

    // ---------------- graceful error handling ----------------

    @Test
    fun gracefulErrorOnCorruptCrc32() {
        val bundle = BuiltInTransitions.all.first()
        val bytes = PresetBundleCodec.encode(bundle)
        // flip a payload byte -> CRC32 mismatch
        val corrupt = bytes.copyOf()
        corrupt[corrupt.size - 1] = (corrupt[corrupt.size - 1] + 1).toByte()
        val result = PresetBundleCodec.decode(corrupt)
        assertTrue(result.isFailure)
        val helper = decodePresetBundle(corrupt)
        val error = assertIs<PresetImportResult.Error>(helper)
        assertTrue(error.message.isNotBlank())
        // clean message mentions corrupt/checksum
        assertTrue(
            error.message.lowercase().contains("corrupt") || error.message.lowercase().contains("checksum"),
            "message='${error.message}'",
        )
    }

    @Test
    fun gracefulErrorOnCorruptHeaderAndTruncated() {
        // bad magic
        val bundle = BuiltInTransitions.all.first()
        val bytes = PresetBundleCodec.encode(bundle).copyOf()
        bytes[0] = 'X'.code.toByte()
        assertTrue(PresetBundleCodec.decode(bytes).isFailure)
        assertIs<PresetImportResult.Error>(decodePresetBundle(bytes))
        // truncated
        assertTrue(PresetBundleCodec.decode(bytes.copyOf(4)).isFailure)
        assertIs<PresetImportResult.Error>(decodePresetBundle(byteArrayOf(1, 2, 3)))
        assertIs<PresetImportResult.Error>(decodePresetBundle(ByteArray(0)))
    }

    @Test
    fun gracefulErrorOnOversizeBundle() {
        val oversize = ByteArray(PresetBundleCodec.MAX_BUNDLE_BYTES + 1)
        val result = PresetBundleCodec.decode(oversize)
        assertTrue(result.isFailure)
        val helper = decodePresetBundle(oversize)
        val error = assertIs<PresetImportResult.Error>(helper)
        assertTrue(error.message.isNotBlank())
        assertTrue(
            error.message.lowercase().contains("oversize") || error.message.lowercase().contains("4 mb"),
            "message='${error.message}'",
        )
        assertEquals(PresetBundleCodec.MAX_BUNDLE_BYTES, PRESET_MAX_IMPORT_BYTES)
    }

    @Test
    fun gracefulErrorOnUnknownSchema() {
        val unknownSchemaBundle =
            PresetBundle(
                kind = PresetKind.NODE_GRAPH,
                name = "Unknown Schema",
                graph =
                    NodeGraph(
                        nodes = persistentMapOf("n" to GraphNode("n", "kinetix.does-not-exist")),
                        outputNodeId = "n",
                    ),
            )
        val bytes = PresetBundleCodec.encode(unknownSchemaBundle)
        assertTrue(PresetBundleCodec.decode(bytes).isFailure)
        val error = assertIs<PresetImportResult.Error>(decodePresetBundle(bytes))
        assertTrue(error.message.isNotBlank())
    }

    @Test
    fun gracefulErrorOnCyclicBundle() {
        // schema ids must be known (kinetix.blur); disconnected-capable cycle
        val cyclic =
            PresetBundle(
                kind = PresetKind.NODE_GRAPH,
                name = "Cyclic",
                graph =
                    NodeGraph(
                        nodes =
                            persistentMapOf(
                                "a" to
                                    GraphNode(
                                        "a",
                                        "kinetix.blur",
                                        inputs =
                                            persistentMapOf("clipSource" to NodeInput.FromNode("b")),
                                    ),
                                "b" to
                                    GraphNode(
                                        "b",
                                        "kinetix.blur",
                                        inputs =
                                            persistentMapOf("clipSource" to NodeInput.FromNode("a")),
                                    ),
                            ),
                        outputNodeId = "a",
                    ),
            )
        val bytes = PresetBundleCodec.encode(cyclic)
        val result = PresetBundleCodec.decode(bytes)
        assertTrue(result.isFailure, "cyclic bundle must be rejected")
        val error = assertIs<PresetImportResult.Error>(decodePresetBundle(bytes))
        assertTrue(error.message.isNotBlank())
        // full-graph DFS sees the cycle
        assertTrue(NodeStudioMath.hasCycleFullGraph(cyclic.graph))
    }

    @Test
    fun presetErrorMessageMapping() {
        assertTrue(
            presetErrorMessage(
                IllegalArgumentException("Preset checksum mismatch"),
            ).contains("corrupt", ignoreCase = true),
        )
        assertTrue(
            presetErrorMessage(
                IllegalArgumentException("Preset bundle exceeds 4 MB (99999 bytes)"),
            ).contains("oversize", ignoreCase = true),
        )
        assertTrue(
            presetErrorMessage(
                IllegalArgumentException("Preset graph contains a cycle"),
            ).contains("cycle", ignoreCase = true),
        )
        assertTrue(
            presetErrorMessage(
                IllegalArgumentException("Unknown operator schema id 'x'"),
            ).contains("unknown", ignoreCase = true),
        )
        assertTrue(presetErrorMessage(IllegalArgumentException()).isNotBlank())
    }
}
