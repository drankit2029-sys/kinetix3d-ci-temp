/*
 * Kinetix3D Studio — core-model
 * Zero-permission cold-start starter templates (TASK-007H, Phase 7A/7B).
 *
 * Six curated procedural templates built strictly from verified
 * [KinetixOperatorCatalog] schemas, modes, and in-range parameter keys,
 * chained GROUP_INPUT -> operator nodes on "clipSource" -> GROUP_OUTPUT.
 * Pure JVM: no android.* imports, no permissions required to apply one.
 */

package com.kinetix3d.model

import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap

data class StarterTemplate(
    val id: String,
    val name: String,
    val aspectLabel: String,
    val category: String,
    val durationUs: Long,
    val description: String,
    val buildGraph: () -> NodeGraph,
)

object StarterTemplateCatalog {
    private fun chainedGraph(
        firstSchemaId: String,
        firstModeId: String,
        firstParams: Map<String, Float>,
        secondSchemaId: String,
        secondModeId: String,
        secondParams: Map<String, Float>,
    ): NodeGraph {
        val firstId = "starter_node_1"
        val secondId = "starter_node_2"
        val nodes =
            linkedMapOf<String, GraphNode>(
                NodeSchemaIds.GROUP_INPUT to
                    GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT),
                firstId to
                    GraphNode(
                        nodeId = firstId,
                        schemaId = firstSchemaId,
                        inputs = persistentMapOf("clipSource" to NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT)),
                        modeId = firstModeId,
                        params = firstParams.mapValues { ParamChannel.constant(it.value) }.toPersistentMap(),
                    ),
                secondId to
                    GraphNode(
                        nodeId = secondId,
                        schemaId = secondSchemaId,
                        inputs = persistentMapOf("clipSource" to NodeInput.FromNode(firstId)),
                        modeId = secondModeId,
                        params = secondParams.mapValues { ParamChannel.constant(it.value) }.toPersistentMap(),
                    ),
                NodeSchemaIds.GROUP_OUTPUT to
                    GraphNode(
                        nodeId = NodeSchemaIds.GROUP_OUTPUT,
                        schemaId = NodeSchemaIds.GROUP_OUTPUT,
                        inputs = persistentMapOf("clipSource" to NodeInput.FromNode(secondId)),
                    ),
            )
        return NodeGraph(nodes = nodes.toPersistentMap(), outputNodeId = NodeSchemaIds.GROUP_OUTPUT)
    }

    val ALL: List<StarterTemplate> =
        listOf(
            StarterTemplate(
                id = "cinema_halation_9_16",
                name = "Cinema Halation",
                aspectLabel = "9:16",
                category = "Film",
                durationUs = 10_000_000L,
                description = "ASC-CDL grade with warm exposure lift, finished with 35mm film halation bloom.",
                buildGraph = {
                    chainedGraph(
                        firstSchemaId = "kinetix.color-suite",
                        firstModeId = "cdl",
                        firstParams = mapOf("exposure" to 0.1f, "contrast" to 1.15f, "saturation" to 1.08f),
                        secondSchemaId = "kinetix.glow",
                        secondModeId = "film_halation",
                        secondParams = mapOf("threshold" to 0.65f, "intensity" to 1.4f, "radius" to 0.04f),
                    )
                },
            ),
            StarterTemplate(
                id = "neon_cyber_glitch_9_16",
                name = "Neon Cyber Glitch",
                aspectLabel = "9:16",
                category = "FX",
                durationUs = 8_000_000L,
                description = "RGB-split glitch tears over a neon saber rim glow for a cyber look.",
                buildGraph = {
                    chainedGraph(
                        firstSchemaId = "kinetix.glitch",
                        firstModeId = "rgb_split",
                        firstParams = mapOf("intensity" to 0.35f, "blockSize" to 0.02f),
                        secondSchemaId = "kinetix.glow",
                        secondModeId = "saber",
                        secondParams = mapOf("threshold" to 0.5f, "intensity" to 2.0f, "radius" to 0.03f),
                    )
                },
            ),
            StarterTemplate(
                id = "beat_shake_hype_9_16",
                name = "Beat Shake Hype",
                aspectLabel = "9:16",
                category = "Social",
                durationUs = 6_000_000L,
                description = "Beat-synced shake with directional motion blur for hype edits.",
                buildGraph = {
                    chainedGraph(
                        firstSchemaId = "kinetix.oscillate",
                        firstModeId = "beat",
                        firstParams = mapOf("amplitude" to 0.04f, "frequency" to 2.0f),
                        secondSchemaId = "kinetix.blur",
                        secondModeId = "directional_motion",
                        secondParams = mapOf("radius" to 0.03f, "angle" to 0f),
                    )
                },
            ),
            StarterTemplate(
                id = "anamorphic_cinema_16_9",
                name = "Anamorphic Cinema",
                aspectLabel = "16:9",
                category = "Film",
                durationUs = 15_000_000L,
                description = "Lens anamorphic streaks layered with a horizontal glow streak.",
                buildGraph = {
                    chainedGraph(
                        firstSchemaId = "kinetix.optics",
                        firstModeId = "anamorphic",
                        firstParams = mapOf("threshold" to 0.6f, "strength" to 0.7f),
                        secondSchemaId = "kinetix.glow",
                        secondModeId = "anamorphic_streak",
                        secondParams = mapOf("threshold" to 0.7f, "intensity" to 1.6f, "radius" to 0.05f),
                    )
                },
            ),
            StarterTemplate(
                id = "kaleidoscope_dream_1_1",
                name = "Kaleidoscope Dream",
                aspectLabel = "1:1",
                category = "Motion",
                durationUs = 10_000_000L,
                description = "Three-by-three kaleidoscope tiles softened by a gentle wave warp.",
                buildGraph = {
                    chainedGraph(
                        firstSchemaId = "kinetix.tiles",
                        firstModeId = "kaleidoscope",
                        firstParams = mapOf("gridX" to 3f, "gridY" to 3f, "angle" to 30f),
                        secondSchemaId = "kinetix.warp",
                        secondModeId = "wave",
                        secondParams = mapOf("amplitude" to 0.02f, "frequency" to 3f),
                    )
                },
            ),
            StarterTemplate(
                id = "duotone_poster_9_16",
                name = "Duotone Poster",
                aspectLabel = "9:16",
                category = "Color",
                durationUs = 10_000_000L,
                description = "Punchy duotone color grade with a chromatic-aberration lens finish.",
                buildGraph = {
                    chainedGraph(
                        firstSchemaId = "kinetix.color-suite",
                        firstModeId = "duotone",
                        firstParams = mapOf("contrast" to 1.25f, "saturation" to 0.9f),
                        secondSchemaId = "kinetix.optics",
                        secondModeId = "chromatic_aberration",
                        secondParams = mapOf("strength" to 0.35f),
                    )
                },
            ),
        )

    fun byId(id: String): StarterTemplate? = ALL.firstOrNull { it.id == id }
}
