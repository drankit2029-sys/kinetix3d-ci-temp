/*
 * Kinetix3D Studio — core-model
 * Phase 6B operator schemas: Filament 3D stage, 3D particle simulation, and the
 * live GLSL sandbox. These descriptors are appended ONLY to
 * [KinetixOperatorCatalog.all] — never to [KinetixOperatorCatalog.coreV100]
 * (which stays exactly 14).
 *
 * Spatial params obey [UnitType.COMP_HEIGHT_NORM] (0f..1f default, max <= 1f);
 * angles use [UnitType.DEGREES]; everything else is dimensionless (`unit = null`).
 * NO UnitType.SCALAR. Every [ModeSpec] declares non-empty `visibleParams`
 * referencing exact declared [ParamSpec.key]s (Phase 5A KinetixPluginRegistry).
 *
 * The GLSL sandbox keeps its custom `#version 300 es` snippet in
 * `GraphNode.inputs["glslSource"] = NodeInput.Literal(...)`; parsed
 * `@slider` / `@color` / `@point2d` params are materialized into
 * `GraphNode.params`, not into this static schema.
 */

package com.kinetix3d.model

/** Phase 6B `kinetix.stage3d` — Filament 3D stage. */
val stage3dSchema: KinetixOperatorSchema =
    KinetixOperatorSchema(
        id = "kinetix.stage3d",
        displayName = "3D Stage",
        category = OperatorCategory.GEOMETRY,
        sockets =
            listOf(
                SocketSpec("clipSource", SocketDirection.INPUT, SocketDataType.IMAGE, required = false),
                SocketSpec("model", SocketDirection.INPUT, SocketDataType.GEOMETRY, required = false),
                SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE),
            ),
        modes =
            listOf(
                ModeSpec(
                    modeId = "opaque",
                    label = "Opaque",
                    visibleParams =
                        listOf(
                            "fov",
                            "orbitYaw",
                            "orbitPitch",
                            "dolly",
                            "iblIntensity",
                            "transparencyMode",
                        ),
                ),
                ModeSpec(
                    modeId = "transparent",
                    label = "Transparent",
                    visibleParams =
                        listOf(
                            "fov",
                            "orbitYaw",
                            "orbitPitch",
                            "dolly",
                            "iblIntensity",
                            "transparencyMode",
                        ),
                ),
                ModeSpec(
                    modeId = "wboit",
                    label = "Weighted-Blended OIT",
                    visibleParams =
                        listOf(
                            "fov",
                            "orbitYaw",
                            "orbitPitch",
                            "dolly",
                            "iblIntensity",
                            "transparencyMode",
                        ),
                ),
            ),
        params =
            listOf(
                ParamSpec.FloatParam(
                    key = "fov",
                    displayName = "Field of View",
                    default = 60f,
                    min = 1f,
                    max = 179f,
                    step = 0.5f,
                    unit = UnitType.DEGREES,
                ),
                ParamSpec.FloatParam(
                    key = "orbitYaw",
                    displayName = "Orbit Yaw",
                    default = 0f,
                    min = -360f,
                    max = 360f,
                    step = 1f,
                    unit = UnitType.DEGREES,
                ),
                ParamSpec.FloatParam(
                    key = "orbitPitch",
                    displayName = "Orbit Pitch",
                    default = 0f,
                    min = -89f,
                    max = 89f,
                    step = 1f,
                    unit = UnitType.DEGREES,
                ),
                // Signed camera dolly distance; dimensionless unit = null.
                ParamSpec.FloatParam(
                    key = "dolly",
                    displayName = "Dolly",
                    default = 0f,
                    min = -100f,
                    max = 100f,
                    step = 0.01f,
                    unit = null,
                ),
                // Image-based-lighting intensity; dimensionless unit = null.
                ParamSpec.FloatParam(
                    key = "iblIntensity",
                    displayName = "IBL Intensity",
                    default = 1f,
                    min = 0f,
                    max = 100f,
                    step = 0.01f,
                    unit = null,
                ),
                // 0 = opaque, 1 = transparent, 2 = weighted-blended OIT (WBOIT).
                ParamSpec.IntParam(
                    key = "transparencyMode",
                    displayName = "Transparency Mode",
                    default = 0,
                    min = 0,
                    max = 2,
                ),
            ),
        tiling = TilingCapability.GlobalSpatialBarrier,
        searchSynonyms = listOf("3d", "stage", "filament", "camera", "orbit", "dolly", "ibl", "pbr", "gltf", "glb"),
    )

/** Phase 6B `kinetix.particles3d` — deterministic 3D particle simulation. */
val particles3dSchema: KinetixOperatorSchema =
    KinetixOperatorSchema(
        id = "kinetix.particles3d",
        displayName = "Particles 3D",
        category = OperatorCategory.GEOMETRY,
        sockets =
            listOf(
                SocketSpec("clipSource", SocketDirection.INPUT, SocketDataType.IMAGE, required = false),
                SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE),
            ),
        modes =
            listOf(
                ModeSpec(
                    modeId = "default",
                    label = "Particles 3D",
                    visibleParams = listOf("count", "gravity", "turbulence", "restitution", "floorY", "seed"),
                ),
            ),
        params =
            listOf(
                // Tier-3 caps: <= 2_000 preview / 8_000 export (Particles3DSolver).
                ParamSpec.IntParam(key = "count", displayName = "Count", default = 1000, min = 1, max = 8_000),
                // Signed gravity acceleration; dimensionless unit = null.
                ParamSpec.FloatParam(
                    key = "gravity",
                    displayName = "Gravity",
                    default = 9.8f,
                    min = -100f,
                    max = 100f,
                    step = 0.1f,
                    unit = null,
                ),
                ParamSpec.FloatParam(
                    key = "turbulence",
                    displayName = "Turbulence",
                    default = 0f,
                    min = 0f,
                    max = 10f,
                    step = 0.01f,
                    unit = null,
                ),
                ParamSpec.FloatParam(
                    key = "restitution",
                    displayName = "Restitution",
                    default = 0.5f,
                    min = 0f,
                    max = 1f,
                    step = 0.01f,
                    unit = null,
                ),
                // Ground-plane Y in composition-height fractions.
                ParamSpec.FloatParam(
                    key = "floorY",
                    displayName = "Floor Y",
                    default = 0.85f,
                    min = 0f,
                    max = 1f,
                    step = 0.01f,
                    unit = UnitType.COMP_HEIGHT_NORM,
                ),
                ParamSpec.IntParam(key = "seed", displayName = "Seed", default = 0, min = 0, max = 999_999),
            ),
        tiling = TilingCapability.GlobalSpatialBarrier,
        searchSynonyms = listOf("particles", "particle system", "emitter", "sparkles", "confetti", "3d", "physics"),
    )

/**
 * Phase 6B `kinetix.glsl-sandbox` — live custom `#version 300 es` fragment
 * snippet. The shader text lives in `GraphNode.inputs["glslSource"]`; parsed
 * `@slider` / `@color` / `@point2d` params are materialized into
 * `GraphNode.params`. No static numeric params are declared here.
 */
val glslSandboxSchema: KinetixOperatorSchema =
    KinetixOperatorSchema(
        id = "kinetix.glsl-sandbox",
        displayName = "Live GLSL Sandbox",
        category = OperatorCategory.FILTER,
        sockets =
            listOf(
                SocketSpec("clipSource", SocketDirection.INPUT, SocketDataType.IMAGE, required = false),
                SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE),
            ),
        params = emptyList(),
        modes = emptyList(),
        tiling = TilingCapability.GlobalSpatialBarrier,
        searchSynonyms = listOf("glsl", "shader", "sandbox", "fragment", "custom shader", "live", "300 es"),
    )

/** Phase 6B schemas appended to [KinetixOperatorCatalog.all]. */
object Stage3DAndSimSchemas {
    const val STAGE3D_ID: String = "kinetix.stage3d"
    const val PARTICLES3D_ID: String = "kinetix.particles3d"
    const val GLSL_SANDBOX_ID: String = "kinetix.glsl-sandbox"

    /** Input socket name carrying the raw `#version 300 es` fragment snippet. */
    const val GLSL_SOURCE_INPUT: String = "glslSource"

    val stage3d: KinetixOperatorSchema get() = stage3dSchema
    val particles3d: KinetixOperatorSchema get() = particles3dSchema
    val glslSandbox: KinetixOperatorSchema get() = glslSandboxSchema

    /** All three Phase 6B schemas, in product order. */
    val all: List<KinetixOperatorSchema> get() = listOf(stage3dSchema, particles3dSchema, glslSandboxSchema)
}
