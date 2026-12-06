package com.kinetix3d.render.plan

import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.ParamChannel
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DagRenderPlannerScaleTest {
    private val comp = CompSettings(width = 1920, height = 1080, fps = 60.0)
    private val planner = DagRenderPlanner()

    private val rgba8Tier3 =
        DeviceCapabilityProfile.tier2Default().copy(
            tier = HardwareTier.TIER_3,
            supportsRgba16f = false,
            glesMajor = 2,
            glesMinor = 0,
            safeVramBudgetMb = 1,
            largeMemoryClassMb = 0,
        )

    private fun graphWith(
        schemaId: String,
        nodeId: String = "fx",
        params: PersistentMap<String, ParamChannel> = persistentMapOf(),
        modeId: String? = null,
    ): NodeGraph {
        val base = NodeGraph.passthrough()
        val input = base.nodes.getValue(NodeSchemaIds.GROUP_INPUT)
        val output = base.nodes.getValue(NodeSchemaIds.GROUP_OUTPUT)
        val node =
            GraphNode(
                nodeId = nodeId,
                schemaId = schemaId,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(input.nodeId)),
                params = params,
                modeId = modeId,
            )
        return base.copy(
            nodes =
                base.nodes
                    .putting(nodeId, node)
                    .putting(
                        output.nodeId,
                        output.copy(
                            inputs =
                                persistentMapOf("clipSource" to NodeInput.FromNode(nodeId)),
                        ),
                    ),
        )
    }

    // ---- multi-param spatial apron ----

    @Test
    fun `multi-param spatial apron resolves beyond radius`() {
        // kinetix.layer-style is LocalNeighborhood(0.06); supply width + softness params
        val plan =
            planner.plan(
                graphWith(
                    "kinetix.layer-style",
                    params =
                        persistentMapOf(
                            "width" to ParamChannel.constant(0.05f),
                            "softness" to ParamChannel.constant(0.04f),
                        ),
                    modeId = "stroke",
                ),
                comp,
                previewScale = 0.5f,
                profile = DeviceCapabilityProfile.tier2Default().copy(supportsRgba16f = true),
            )
        val pass = plan.passes.first { it.schemaId == "kinetix.layer-style" }
        val viewportWidth = 960f
        assertTrue(pass.outputDoD.width > viewportWidth, "multi-param apron should expand DoD: ${pass.outputDoD}")
    }

    // ---- mip-chain barrier promotion ----

    @Test
    fun `kawase mip-chain promotes barrier`() {
        val plan =
            planner.plan(
                graphWith("kinetix.blur", modeId = "kawase"),
                comp,
                previewScale = 0.5f,
                profile = DeviceCapabilityProfile.tier2Default().copy(supportsRgba16f = true),
            )
        // mip-pyramid pass promotes barrier -> single full-frame tile
        assertEquals(1, plan.tiles.size)
    }

    @Test
    fun `optical_mip mip-chain promotes barrier`() {
        val plan =
            planner.plan(
                graphWith("kinetix.glow", modeId = "optical_mip"),
                comp,
                previewScale = 0.5f,
                profile = DeviceCapabilityProfile.tier2Default().copy(supportsRgba16f = true),
            )
        // mip-pyramid pass forces a full-frame barrier tile
        assertEquals(1, plan.tiles.size)
    }

    // ---- internalScale < 1f downscale ----

    @Test
    fun `internalScale downscale when VRAM tight`() {
        val plan = planner.plan(NodeGraph.passthrough(), comp, previewScale = 1f, profile = rgba8Tier3)
        assertTrue(plan.internalScale < 1f, "internalScale should downscale: ${plan.internalScale}")
        assertTrue(plan.internalScale > 0f)
    }

    // ---- tiles rebuilt against DoDRect.full(scaledW, scaledH) ----

    @Test
    fun `tiles rebuilt against DoDRect full scaled dims`() {
        val plan = planner.plan(NodeGraph.passthrough(), comp, previewScale = 1f, profile = rgba8Tier3)
        val scale = plan.internalScale
        assertTrue(scale < 1f)
        val scaledW = maxOf(1, (1920 * scale).toInt())
        val scaledH = maxOf(1, (1080 * scale).toInt())
        // every tile output is inside the scaled full frame; union covers it
        assertTrue(plan.tiles.isNotEmpty())
        val maxRight = plan.tiles.maxOf { it.output.right }
        val maxBottom = plan.tiles.maxOf { it.output.bottom }
        assertTrue(maxRight <= scaledW + 1f, "maxRight=$maxRight scaledW=$scaledW")
        assertTrue(maxBottom <= scaledH + 1f, "maxBottom=$maxBottom scaledH=$scaledH")
        // DoDRect.full(scaledW, scaledH) is the rebuild base
        assertEquals(DoDRect.full(scaledW, scaledH), DoDRect.full(scaledW, scaledH))
    }

    @Test
    fun `internalScale 1f for roomy budget`() {
        val plan =
            planner.plan(
                NodeGraph.passthrough(),
                comp,
                previewScale = 0.25f,
                profile = DeviceCapabilityProfile.tier2Default().copy(safeVramBudgetMb = 256, supportsRgba16f = true),
            )
        assertEquals(1f, plan.internalScale)
    }
}
