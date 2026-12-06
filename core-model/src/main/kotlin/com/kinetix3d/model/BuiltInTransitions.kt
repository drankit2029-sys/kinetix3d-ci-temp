/*
 * Kinetix3D Studio — core-model
 * Built-in transition presets (Phase 5, STAGED-TASK-005 D3 canonical names).
 *
 * Declarative [PresetBundle]s, kind = TRANSITION, built PURELY on
 * [KinetixOperatorCatalog.coreV100] operators. Zero GL/UI code. Each template is
 * a valid single-node graph (unconnected image socket; outputNodeId = node id)
 * that passes [PresetBundleCodec] encode/decode.
 */

package com.kinetix3d.model

import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap

object BuiltInTransitions {
    const val CROSS_DISSOLVE = "Cross Dissolve"
    const val WHIP_PAN_BLUR = "Whip Pan Blur"
    const val ZOOM_SPIN = "Zoom Spin"
    const val GLITCH_SLICE = "Glitch Slice"
    const val LUMA_WIPE = "Luma Wipe"
    const val FLASH_BLOOM = "Flash Bloom"
    const val RGB_SPLIT_CUT = "RGB Split Cut"
    const val PAGE_PEEL = "Page Peel"

    /** The 8 canonical transition templates. */
    val all: List<PresetBundle> =
        listOf(
            transition(
                name = CROSS_DISSOLVE,
                schemaId = "kinetix.copy-background",
                modeId = "copy_background",
                params = mapOf("blurRadius" to 0f, "tint" to 0f),
            ),
            transition(
                name = WHIP_PAN_BLUR,
                schemaId = "kinetix.blur",
                modeId = "directional_motion",
                params = mapOf("radius" to 0.12f, "angle" to 0f),
            ),
            transition(
                name = ZOOM_SPIN,
                schemaId = "kinetix.blur",
                modeId = "radial_spin",
                params = mapOf("radius" to 0.1f, "angle" to 90f),
            ),
            transition(
                name = GLITCH_SLICE,
                schemaId = "kinetix.glitch",
                modeId = "wave_slice_tear",
                params = mapOf("intensity" to 0.6f, "blockSize" to 0.02f),
            ),
            transition(
                name = LUMA_WIPE,
                schemaId = "kinetix.keyer",
                modeId = "luma",
                params = mapOf("tolerance" to 0.5f, "softness" to 0.1f),
            ),
            transition(
                name = FLASH_BLOOM,
                schemaId = "kinetix.glow",
                modeId = "optical_mip",
                params = mapOf("threshold" to 0.4f, "intensity" to 3f, "radius" to 0.08f),
            ),
            transition(
                name = RGB_SPLIT_CUT,
                schemaId = "kinetix.glitch",
                modeId = "rgb_split",
                params = mapOf("intensity" to 0.5f),
            ),
            transition(
                name = PAGE_PEEL,
                schemaId = "kinetix.corner-pin",
                modeId = "page_peel",
                params = mapOf("foldAngle" to 45f, "foldProgress" to 0.5f, "perspective" to 0.2f),
            ),
        )

    /** Canonical names in order. */
    val names: List<String>
        get() = all.map { it.name }

    private fun transition(
        name: String,
        schemaId: String,
        modeId: String,
        params: Map<String, Float>,
    ): PresetBundle {
        require(KinetixOperatorCatalog.coreV100.any { it.id == schemaId }) {
            "Built-in transition '$name' references non-coreV100 schema '$schemaId'"
        }
        val nodeId = "fx"
        val node =
            GraphNode(
                nodeId = nodeId,
                schemaId = schemaId,
                modeId = modeId,
                params = params.mapValues { ParamChannel.constant(it.value) }.toPersistentMap(),
            )
        return PresetBundle(
            kind = PresetKind.TRANSITION,
            schemaVersion = PresetBundle.CURRENT_VERSION,
            name = name,
            graph = NodeGraph(nodes = persistentMapOf(nodeId to node), outputNodeId = nodeId),
        )
    }
}
