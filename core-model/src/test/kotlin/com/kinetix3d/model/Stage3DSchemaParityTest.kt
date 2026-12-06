package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Phase 6B schema parity: the three new schemas exist ONLY in
 * [KinetixOperatorCatalog.all], `coreV100` stays 14, every unit is valid,
 * COMP_HEIGHT_NORM stays within bounds, and every ModeSpec's visibleParams
 * reference exact declared ParamSpec keys so 5A's registry validation stays
 * green.
 */
class Stage3DSchemaParityTest {
    private val newSchemas = Stage3DAndSimSchemas.all
    private val newIds = newSchemas.map { it.id }.toSet()

    @Test
    fun `coreV100 still has exactly fourteen operators`() {
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)
        assertEquals(
            14,
            KinetixOperatorCatalog.coreV100
                .map { it.id }
                .toSet()
                .size,
        )
    }

    @Test
    fun `phase 6B schemas are in all but never in coreV100`() {
        val allIds = KinetixOperatorCatalog.all.map { it.id }.toSet()
        val coreIds = KinetixOperatorCatalog.coreV100.map { it.id }.toSet()
        assertEquals(
            setOf("kinetix.stage3d", "kinetix.particles3d", "kinetix.glsl-sandbox"),
            newIds,
        )
        newIds.forEach { id ->
            assertTrue(id in allIds, "$id must be in KinetixOperatorCatalog.all")
            assertFalse(id in coreIds, "$id must never be in coreV100")
        }
        // `all` has no duplicate ids.
        assertEquals(KinetixOperatorCatalog.all.size, allIds.size)
    }

    @Test
    fun `schemas are resolvable by id and match the top-level descriptors`() {
        assertEquals(Stage3DAndSimSchemas.stage3d, KinetixOperatorCatalog.requireById("kinetix.stage3d"))
        assertEquals(Stage3DAndSimSchemas.particles3d, KinetixOperatorCatalog.requireById("kinetix.particles3d"))
        assertEquals(Stage3DAndSimSchemas.glslSandbox, KinetixOperatorCatalog.requireById("kinetix.glsl-sandbox"))
    }

    @Test
    fun `every unit is a valid UnitType member with comp height bounds respected`() {
        val valid = UnitType.entries.toSet()
        KinetixOperatorCatalog.all.forEach { schema ->
            schema.params.forEach { param ->
                val unit =
                    when (param) {
                        is ParamSpec.FloatParam -> param.unit
                        is ParamSpec.Vec2Param -> param.unit
                        is ParamSpec.Vec3Param -> param.unit
                        else -> null
                    }
                if (unit != null) assertTrue(unit in valid, "${schema.id}/${param.key} has unknown unit $unit")
                if (param is ParamSpec.FloatParam && param.unit == UnitType.COMP_HEIGHT_NORM) {
                    assertTrue(param.default in 0f..1f, "${schema.id}/${param.key} default must be in 0..1")
                    assertTrue(param.max <= 1f, "${schema.id}/${param.key} max must be <= 1")
                }
            }
        }
    }

    @Test
    fun `every mode has non-empty visibleParams referencing exact declared keys`() {
        newSchemas.forEach { schema ->
            val declared = schema.params.map { it.key }.toSet()
            schema.modes.forEach { mode ->
                assertTrue(mode.visibleParams.isNotEmpty(), "${schema.id}/${mode.modeId} must declare visible params")
                mode.visibleParams.forEach { key ->
                    assertTrue(key in declared, "${schema.id}/${mode.modeId} references undeclared param '$key'")
                }
            }
        }
    }

    @Test
    fun `stage3d declares camera ibl and transparency params`() {
        val stage = Stage3DAndSimSchemas.stage3d
        val keys = stage.params.map { it.key }.toSet()
        assertTrue(
            keys.containsAll(setOf("fov", "orbitYaw", "orbitPitch", "dolly", "iblIntensity", "transparencyMode")),
        )
        val fov = stage.params.filterIsInstance<ParamSpec.FloatParam>().first { it.key == "fov" }
        assertEquals(UnitType.DEGREES, fov.unit)
        val yaw = stage.params.filterIsInstance<ParamSpec.FloatParam>().first { it.key == "orbitYaw" }
        assertEquals(UnitType.DEGREES, yaw.unit)
        val dolly = stage.params.filterIsInstance<ParamSpec.FloatParam>().first { it.key == "dolly" }
        assertEquals(null, dolly.unit)
        // Transparency modes cover opaque/transparent/wboit.
        assertEquals(3, stage.modes.size)
    }

    @Test
    fun `particles3d declares physics params with normalized floor`() {
        val particles = Stage3DAndSimSchemas.particles3d
        val keys = particles.params.map { it.key }.toSet()
        assertTrue(keys.containsAll(setOf("count", "gravity", "turbulence", "restitution", "floorY", "seed")))
        val floor = particles.params.filterIsInstance<ParamSpec.FloatParam>().first { it.key == "floorY" }
        assertEquals(UnitType.COMP_HEIGHT_NORM, floor.unit)
        assertTrue(floor.default in 0f..1f)
        assertTrue(floor.max <= 1f)
        val count = particles.params.filterIsInstance<ParamSpec.IntParam>().first { it.key == "count" }
        // Tier-3 export cap is 8_000.
        assertEquals(8_000, count.max)
    }

    @Test
    fun `glsl sandbox is param-free and keeps source on graph node inputs`() {
        val sandbox = Stage3DAndSimSchemas.glslSandbox
        assertTrue(sandbox.params.isEmpty(), "sandbox params are parsed from the snippet into GraphNode.params")
        assertTrue(sandbox.modes.isEmpty())
        // The shader text rides on GraphNode.inputs, not on a ParamSpec.
        val node =
            GraphNode(
                nodeId = "glsl-1",
                schemaId = sandbox.id,
                inputs =
                    kotlinx.collections.immutable.persistentMapOf(
                        Stage3DAndSimSchemas.GLSL_SOURCE_INPUT to
                            NodeInput.Literal(
                                "#version 300 es\nout vec4 fragColor;\nvoid main(){ fragColor = vec4(1.0); }",
                            ),
                    ),
            )
        val literal = node.inputs.getValue(Stage3DAndSimSchemas.GLSL_SOURCE_INPUT) as NodeInput.Literal
        assertTrue(literal.value.contains("#version 300 es"))
    }

    @Test
    fun `plugin registry accepts the full catalog including phase 6B`() {
        val registry = KinetixPluginRegistry.fromCatalog()
        newIds.forEach { id ->
            assertTrue(registry.byId(id) != null, "$id must register cleanly")
        }
        // Re-validation of every schema passes (non-empty visibleParams etc).
        KinetixOperatorCatalog.all.forEach { KinetixPluginRegistry.validateSchema(it) }
    }

    @Test
    fun `stage3d and particles3d are global spatial barriers`() {
        newSchemas.forEach { schema ->
            assertEquals(TilingCapability.GlobalSpatialBarrier, schema.tiling, "${schema.id} tiling")
        }
    }
}
