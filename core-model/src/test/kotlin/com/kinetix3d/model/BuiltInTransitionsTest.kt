package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuiltInTransitionsTest {
    private val canonicalNames =
        listOf(
            "Cross Dissolve",
            "Whip Pan Blur",
            "Zoom Spin",
            "Glitch Slice",
            "Luma Wipe",
            "Flash Bloom",
            "RGB Split Cut",
            "Page Peel",
        )

    @Test
    fun `eight built-in transitions with canonical names`() {
        assertEquals(8, BuiltInTransitions.all.size)
        assertEquals(canonicalNames, BuiltInTransitions.all.map { it.name })
        assertEquals(canonicalNames, BuiltInTransitions.names)
        BuiltInTransitions.all.forEach { assertEquals(PresetKind.TRANSITION, it.kind) }
    }

    @Test
    fun `all eight pass ProtoBuf encode decode round-trip`() {
        BuiltInTransitions.all.forEach { bundle ->
            val bytes = PresetBundleCodec.encode(bundle)
            val decoded = PresetBundleCodec.decode(bytes)
            assertTrue(decoded.isSuccess, "${bundle.name} failed: ${decoded.exceptionOrNull()?.message}")
            assertEquals(bundle, decoded.getOrThrow(), bundle.name)
        }
    }

    @Test
    fun `all reference valid coreV100 schemas`() {
        val coreIds = KinetixOperatorCatalog.coreV100.map { it.id }.toSet()
        assertEquals(14, coreIds.size)
        BuiltInTransitions.all.forEach { bundle ->
            bundle.graph.nodes.values.forEach { node ->
                assertTrue(node.schemaId in coreIds, "${bundle.name} references non-coreV100 schema '${node.schemaId}'")
                assertTrue(KinetixOperatorCatalog.byId(node.schemaId) != null)
            }
        }
    }

    @Test
    fun `graphs are acyclic`() {
        BuiltInTransitions.all.forEach { assertTrue(!PresetBundleCodec.hasCycle(it.graph)) }
    }

    @Test
    fun `Page Peel exercises kinetix corner-pin page_peel`() {
        val pagePeel = BuiltInTransitions.all.single { it.name == "Page Peel" }
        val cornerPin =
            pagePeel.graph.nodes.values
                .single { it.schemaId == "kinetix.corner-pin" }
        assertEquals("page_peel", cornerPin.modeId)
    }
}
