package com.kinetix3d.render

import com.kinetix3d.model.TilingCapability
import com.kinetix3d.render.plan.DoDRect
import com.kinetix3d.render.plan.RenderPassPlan
import com.kinetix3d.render.plan.TilePlan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NodePassRegistryTest {
    private fun contextFor(schemaId: String): NodePassContext =
        NodePassContext().apply {
            pass =
                RenderPassPlan(
                    nodeId = "n-1",
                    schemaId = schemaId,
                    modeId = null,
                    tiling = TilingCapability.PointExact,
                    outputDoD = DoDRect(0f, 0f, 16f, 16f),
                    requiredRoI = DoDRect(0f, 0f, 16f, 16f),
                    isBarrier = false,
                    usesUnderlyingComposite = false,
                )
        }

    private fun tile(index: Int): TilePlan =
        TilePlan(
            output = DoDRect(0f, 0f, 16f, 16f),
            requiredRoI = DoDRect(index.toFloat(), 0f, 16f, 16f),
            apronPx = 0,
        )

    @Test
    fun `all 24 schema ids are registered`() {
        assertTrue(NodePassSchemaIds.ALL.size >= 24)
        val registry = NodePassRegistry(NodePassSchemaIds.ALL.associateWith { NodePassHandler { true } })
        NodePassSchemaIds.ALL.forEach { schemaId ->
            assertNotNull(registry.handlerFor(schemaId), "missing handler for $schemaId")
        }
        assertEquals(NodePassSchemaIds.ALL.size, registry.schemaIds.size)
        // Spot-check every schema named by the executor contract.
        listOf(
            "kinetix.color-suite",
            "kinetix.tiles",
            "kinetix.blur",
            "kinetix.glow",
            "kinetix.warp",
            "kinetix.glitch",
            "kinetix.vectorify",
            "kinetix.keyer",
            "kinetix.oscillate",
            "kinetix.optics",
            "kinetix.layer-style",
            "kinetix.corner-pin",
            "kinetix.copy-background",
            "kinetix.time-fx",
            "kinetix.particles2d",
            "kinetix.text2d",
            "kinetix.stage3d",
            "kinetix.particles3d",
            "kinetix.glsl-sandbox",
            "kinetix.composite",
            "kinetix.polygon",
            "kinetix.follow-path",
        ).forEach { assertTrue(it in NodePassSchemaIds.ALL, "missing $it") }
    }

    @Test
    fun `unknown schema ids are no-ops`() {
        var invoked = false
        val registry =
            NodePassRegistry(
                mapOf(
                    NodePassSchemaIds.BLUR to
                        NodePassHandler {
                            invoked = true
                            false
                        },
                ),
            )
        val ctx = contextFor("kinetix.unknown")
        assertNull(registry.handlerFor("kinetix.unknown"))
        assertTrue(registry.execute(ctx))
        assertFalse(invoked)
    }

    @Test
    fun `failed kernel handlers are skipped without failing the frame`() {
        val tracker = OptionalKernelInitTracker()
        tracker.initOptional("blur") { false }
        tracker.initOptional("glow") { true }
        val executed = mutableListOf<String>()

        fun kernelHandler(name: String): NodePassHandler =
            NodePassHandler { ctx ->
                if (tracker.isFailed(name)) {
                    ctx.skipped = true
                    return@NodePassHandler true
                }
                executed += name
                true
            }
        val registry =
            NodePassRegistry(
                mapOf(
                    NodePassSchemaIds.BLUR to kernelHandler("blur"),
                    NodePassSchemaIds.GLOW to kernelHandler("glow"),
                ),
            )
        val blurCtx = contextFor(NodePassSchemaIds.BLUR)
        assertTrue(registry.execute(blurCtx))
        assertTrue(blurCtx.skipped)
        assertTrue(registry.execute(contextFor(NodePassSchemaIds.GLOW)))
        assertEquals(listOf("glow"), executed)
        assertEquals(setOf("blur"), tracker.failedKernels)
    }

    @Test
    fun `per-tile finally releases currentHandle on handler failure`() {
        val released = mutableListOf<ReferenceCountedFboPool.Handle>()
        val ctx = contextFor(NodePassSchemaIds.BLUR)
        val handle =
            ReferenceCountedFboPool.Handle(
                framebufferId = 1,
                textureId = 2,
                width = 16,
                height = 16,
                bytes = 1024,
            )
        val registry =
            NodePassRegistry(
                mapOf(
                    NodePassSchemaIds.BLUR to
                        NodePassHandler { c ->
                            c.currentHandle = handle
                            false
                        },
                ),
            )
        val completed =
            runTilesGuarded(
                tiles = listOf(tile(0), tile(1)),
                ctx = ctx,
                releaseHandle = { released += it },
            ) { registry.execute(ctx) }
        assertFalse(completed)
        assertEquals(listOf(handle), released)
        assertNull(ctx.currentHandle)
    }

    @Test
    fun `per-tile finally releases currentHandle on handler exception`() {
        val released = mutableListOf<ReferenceCountedFboPool.Handle>()
        val ctx = NodePassContext()
        val handle =
            ReferenceCountedFboPool.Handle(
                framebufferId = 3,
                textureId = 4,
                width = 8,
                height = 8,
                bytes = 256,
            )
        val result =
            runCatching {
                runTilesGuarded(
                    tiles = listOf(tile(0)),
                    ctx = ctx,
                    releaseHandle = { released += it },
                ) {
                    ctx.currentHandle = handle
                    throw IllegalStateException("kernel exploded")
                }
            }
        assertTrue(result.isFailure)
        assertEquals(listOf(handle), released)
        assertNull(ctx.currentHandle)
    }

    @Test
    fun `successful tiles keep running after a clean tile`() {
        val ctx = NodePassContext()
        var released = 0
        val completed =
            runTilesGuarded(
                tiles = listOf(tile(0), tile(1), tile(2)),
                ctx = ctx,
                releaseHandle = { released++ },
            ) { tile ->
                ctx.currentHandle =
                    ReferenceCountedFboPool.Handle(tile.requiredRoI.left.toInt(), 0, 1, 1, 1)
                true
            }
        assertTrue(completed)
        assertEquals(3, released)
    }
}
