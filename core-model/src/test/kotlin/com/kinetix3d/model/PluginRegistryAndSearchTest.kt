package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginRegistryAndSearchTest {
    // ---- src_v12 invariants ----

    @Test
    fun `coreV100 has exactly fourteen operators`() {
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)
    }

    @Test
    fun `UnitType set is unchanged`() {
        assertEquals(
            setOf(
                UnitType.COMP_HEIGHT_NORM,
                UnitType.DEGREES,
                UnitType.SECONDS,
                UnitType.HERTZ,
                UnitType.STOPS,
            ),
            UnitType.entries.toSet(),
        )
    }

    @Test
    fun `ParamSpec set is unchanged`() {
        val coreV100ParamTypes =
            KinetixOperatorCatalog.coreV100
                .flatMap { it.params }
                .map { it::class.simpleName }
                .toSet()
        // No ColorParam / EnumParam / StringParam anywhere.
        assertFalse(coreV100ParamTypes.any { it in setOf("ColorParam", "EnumParam", "StringParam") })
    }

    @Test
    fun `COMP_HEIGHT_NORM params stay inside 0f to 1f`() {
        KinetixOperatorCatalog.all
            .flatMap { it.params }
            .filterIsInstance<ParamSpec.FloatParam>()
            .filter { it.unit == UnitType.COMP_HEIGHT_NORM }
            .forEach { param ->
                assertTrue(param.default in 0f..1f, "${param.key} default ${param.default} out of bounds")
                assertTrue(param.max <= 1f, "${param.key} max ${param.max} out of bounds")
                assertTrue(param.min >= 0f, "${param.key} min ${param.min} out of bounds")
            }
    }

    @Test
    fun `mode visibleParams are non-empty and reference declared keys`() {
        KinetixOperatorCatalog.all.forEach { schema ->
            val keys = schema.params.map { it.key }.toSet()
            schema.modes.forEach { mode ->
                assertTrue(mode.visibleParams.isNotEmpty(), "${schema.id}/${mode.modeId} empty visibleParams")
                assertTrue(mode.visibleParams.all { it in keys }, "${schema.id}/${mode.modeId} unknown key")
            }
        }
    }

    // ---- Phase 5A exact operator parity ----

    @Test
    fun `particles2d and text2d are appended to all only`() {
        val particles = assertNotNull(KinetixOperatorCatalog.byId("kinetix.particles2d"))
        val text = assertNotNull(KinetixOperatorCatalog.byId("kinetix.text2d"))
        assertEquals(OperatorCategory.GEOMETRY, particles.category)
        assertEquals(OperatorCategory.GEOMETRY, text.category)
        assertEquals(TilingCapability.GlobalSpatialBarrier, particles.tiling)
        assertEquals(TilingCapability.PointExact, text.tiling)
        assertFalse(particles in KinetixOperatorCatalog.coreV100)
        assertFalse(text in KinetixOperatorCatalog.coreV100)
        assertTrue(particles in KinetixOperatorCatalog.all)
        assertTrue(text in KinetixOperatorCatalog.all)
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)

        // sockets: imageIn(required=false) + imageOut
        listOf(particles, text).forEach { schema ->
            val imageIn = schema.sockets.single { it.direction == SocketDirection.INPUT }
            assertEquals(SocketDataType.IMAGE, imageIn.dataType)
            assertFalse(imageIn.required)
            assertTrue(
                schema.sockets.any {
                    it.direction == SocketDirection.OUTPUT &&
                        it.dataType == SocketDataType.IMAGE
                },
            )
        }

        // particles2d params
        val p = particles.params.associateBy { it.key }
        assertEquals(ParamSpec.IntParam("count", "Count", default = 2000, min = 1, max = 50_000), p["count"])
        val floorY = p["floorY"] as ParamSpec.FloatParam
        assertEquals(0.85f, floorY.default)
        assertEquals(0f, floorY.min)
        assertEquals(1f, floorY.max)
        assertEquals(UnitType.COMP_HEIGHT_NORM, floorY.unit)
        val restitution = p["restitution"] as ParamSpec.FloatParam
        assertEquals(0f, restitution.min)
        assertEquals(1f, restitution.max)
        listOf("birthRate", "lifetime", "gravity", "drag", "turbulence", "seed", "count").forEach {
            assertTrue(p.containsKey(it), "particles2d missing param $it")
        }

        // text2d params
        val t = text.params.associateBy { it.key }
        val fontSizeSp = t["fontSizeSp"] as ParamSpec.FloatParam
        assertEquals(48f, fontSizeSp.default)
        assertEquals(8f, fontSizeSp.min)
        assertEquals(240f, fontSizeSp.max)
        assertEquals(0f, (t["selectorStart"] as ParamSpec.FloatParam).min)
        assertEquals(1f, (t["selectorStart"] as ParamSpec.FloatParam).max)
        assertEquals(0f, (t["selectorEnd"] as ParamSpec.FloatParam).min)
        assertEquals(1f, (t["selectorEnd"] as ParamSpec.FloatParam).max)
        val selectorOffset = t["selectorOffset"] as ParamSpec.FloatParam
        assertEquals(0f, selectorOffset.default)
        assertEquals(-1f, selectorOffset.min)
        assertEquals(1f, selectorOffset.max)
        assertNull(selectorOffset.unit)
        assertEquals(ParamSpec.IntParam("staggerMode", "Stagger Mode", default = 0, min = 0, max = 2), t["staggerMode"])
        assertEquals(1f, (t["charOpacity"] as ParamSpec.FloatParam).default)
        assertEquals(0f, (t["charOpacity"] as ParamSpec.FloatParam).min)
        assertEquals(1f, (t["charOpacity"] as ParamSpec.FloatParam).max)
        val charOffsetY = t["charOffsetY"] as ParamSpec.FloatParam
        assertEquals(0f, charOffsetY.default)
        assertEquals(0f, charOffsetY.min)
        assertEquals(0.5f, charOffsetY.max)
        assertEquals(UnitType.COMP_HEIGHT_NORM, charOffsetY.unit)
        assertEquals(1f, (t["charScale"] as ParamSpec.FloatParam).default)
        assertEquals(0.1f, (t["charScale"] as ParamSpec.FloatParam).min)
        assertEquals(4f, (t["charScale"] as ParamSpec.FloatParam).max)
        val tracking = t["tracking"] as ParamSpec.FloatParam
        assertEquals(0f, tracking.default)
        assertEquals(0f, tracking.min)
        assertEquals(0.25f, tracking.max)
        assertEquals(UnitType.COMP_HEIGHT_NORM, tracking.unit)
    }

    @Test
    fun `kinetix plugin annotation shape`() {
        // id required; version defaults to 1; applies to classes (AnnotationTarget.CLASS).
        @KinetixPlugin(id = "test.plugin", version = 3)
        class Sample

        @KinetixPlugin(id = "test.plugin.default")
        class SampleDefault

        assertTrue(Sample::class.java.isAnnotationPresent(KinetixPlugin::class.java))
        assertEquals("test.plugin", Sample::class.java.getAnnotation(KinetixPlugin::class.java).id)
        assertEquals(3, Sample::class.java.getAnnotation(KinetixPlugin::class.java).version)
        assertEquals(1, SampleDefault::class.java.getAnnotation(KinetixPlugin::class.java).version)
    }

    @Test
    fun `phase 5A catalog parity additions`() {
        // kinetix.tiles
        val tiles = KinetixOperatorCatalog.requireById("kinetix.tiles")
        assertTrue(tiles.modes.map { it.modeId }.containsAll(setOf("brick", "hex", "repeater")))
        assertTrue(tiles.params.any { it.key == "offsetVertically" && it is ParamSpec.BoolParam && !it.default })
        assertTrue(
            tiles.params.any {
                it.key == "phase" && it is ParamSpec.FloatParam && it.default == 0f && it.min == 0f &&
                    it.max == 1f
            },
        )
        assertEquals(
            TilingCapability.GlobalSpatialBarrier,
            tiles.tilingFor("kaleidoscope"),
            "kaleidoscope tilingOverride",
        )

        // kinetix.oscillate
        val oscillate = KinetixOperatorCatalog.requireById("kinetix.oscillate")
        assertTrue(oscillate.modes.map { it.modeId }.containsAll(setOf("pendulum", "perlin", "beat", "z_bounce")))
        assertEquals(
            ParamSpec.IntParam("axisLock", "Axis Lock", default = 0, min = 0, max = 3),
            oscillate.params.first {
                it.key ==
                    "axisLock"
            },
        )

        // kinetix.vectorify
        val vectorify = KinetixOperatorCatalog.requireById("kinetix.vectorify")
        assertTrue(vectorify.modes.map { it.modeId }.containsAll(setOf("cel", "halftone", "sobel", "mosaic")))
        val edgeThreshold = vectorify.params.first { it.key == "edgeThreshold" } as ParamSpec.FloatParam
        assertEquals(0.2f, edgeThreshold.default)
        assertEquals(0f, edgeThreshold.min)
        assertEquals(1f, edgeThreshold.max)
        val dotScale = vectorify.params.first { it.key == "dotScale" } as ParamSpec.FloatParam
        assertEquals(0.01f, dotScale.default)
        assertEquals(0.002f, dotScale.min)
        assertEquals(0.2f, dotScale.max)
        assertEquals(UnitType.COMP_HEIGHT_NORM, dotScale.unit)

        // kinetix.copy-background
        val copyBackground = KinetixOperatorCatalog.requireById("kinetix.copy-background")
        assertTrue(copyBackground.modes.any { it.modeId == "liquid" })
        val ior = copyBackground.params.first { it.key == "ior" } as ParamSpec.FloatParam
        assertEquals(1.15f, ior.default)
        assertEquals(1.0f, ior.min)
        assertEquals(2.0f, ior.max)
        val fresnel = copyBackground.params.first { it.key == "fresnel" } as ParamSpec.FloatParam
        assertEquals(0.35f, fresnel.default)
        assertEquals(0f, fresnel.min)
        assertEquals(1f, fresnel.max)

        // kinetix.layer-style
        val layerStyle = KinetixOperatorCatalog.requireById("kinetix.layer-style")
        assertTrue(layerStyle.modes.map { it.modeId }.containsAll(setOf("trim", "long_shadow")))
        val dashOffset = layerStyle.params.first { it.key == "dashOffset" } as ParamSpec.FloatParam
        assertEquals(0f, dashOffset.default)
        assertEquals(0f, dashOffset.min)
        assertEquals(1f, dashOffset.max)
        val lsAngle = layerStyle.params.first { it.key == "angle" } as ParamSpec.FloatParam
        assertEquals(45f, lsAngle.default)
        assertEquals(-180f, lsAngle.min)
        assertEquals(180f, lsAngle.max)
        assertEquals(UnitType.DEGREES, lsAngle.unit)

        // kinetix.corner-pin
        val cornerPin = KinetixOperatorCatalog.requireById("kinetix.corner-pin")
        assertTrue(cornerPin.modes.map { it.modeId }.containsAll(setOf("page_peel", "isometric")))
        val foldAngle = cornerPin.params.first { it.key == "foldAngle" } as ParamSpec.FloatParam
        assertEquals(0f, foldAngle.default)
        assertEquals(-180f, foldAngle.min)
        assertEquals(180f, foldAngle.max)
        assertEquals(UnitType.DEGREES, foldAngle.unit)
        val foldProgress = cornerPin.params.first { it.key == "foldProgress" } as ParamSpec.FloatParam
        assertEquals(0f, foldProgress.default)
        assertEquals(0f, foldProgress.min)
        assertEquals(1f, foldProgress.max)

        // kinetix.optics
        val optics = KinetixOperatorCatalog.requireById("kinetix.optics")
        assertTrue(optics.modes.map { it.modeId }.containsAll(setOf("barrel", "fisheye", "sweep")))
        val lightOrigin = optics.params.first { it.key == "lightOrigin" } as ParamSpec.Vec2Param
        assertEquals(0.5f, lightOrigin.defaultX)
        assertEquals(0.5f, lightOrigin.defaultY)
        val strength = optics.params.first { it.key == "strength" } as ParamSpec.FloatParam
        assertEquals(0.25f, strength.default)
        assertEquals(-1f, strength.min)
        assertEquals(1f, strength.max)

        // kinetix.time-fx
        val timeFx = KinetixOperatorCatalog.requireById("kinetix.time-fx")
        assertTrue(timeFx.modes.map { it.modeId }.containsAll(setOf("motion_blur", "strobe", "slit_scan")))
        val shutterAngle = timeFx.params.first { it.key == "shutterAngle" } as ParamSpec.FloatParam
        assertEquals(180f, shutterAngle.default)
        assertEquals(0f, shutterAngle.min)
        assertEquals(360f, shutterAngle.max)
        assertEquals(UnitType.DEGREES, shutterAngle.unit)

        // kinetix.color-suite
        val colorSuite = KinetixOperatorCatalog.requireById("kinetix.color-suite")
        assertTrue(colorSuite.modes.any { it.modeId == "duotone" })
        val shadowColor = colorSuite.params.first { it.key == "shadowColor" } as ParamSpec.Color4fParam
        assertEquals(0f, shadowColor.defaultR)
        val highlightColor = colorSuite.params.first { it.key == "highlightColor" } as ParamSpec.Color4fParam
        assertEquals(1f, highlightColor.defaultR)
        assertEquals(1f, highlightColor.defaultG)
        assertEquals(1f, highlightColor.defaultB)

        // kinetix.keyer
        val keyer = KinetixOperatorCatalog.requireById("kinetix.keyer")
        assertTrue(keyer.modes.map { it.modeId }.containsAll(setOf("difference", "color_range")))
        val choke = keyer.params.first { it.key == "choke" } as ParamSpec.FloatParam
        assertEquals(0f, choke.default)
        assertEquals(0f, choke.min)
        assertEquals(0.05f, choke.max)
        assertEquals(UnitType.COMP_HEIGHT_NORM, choke.unit)

        // kinetix.blur
        val blur = KinetixOperatorCatalog.requireById("kinetix.blur")
        val blurMip = blur.params.first { it.key == "mipLevels" } as ParamSpec.IntParam
        assertEquals(4, blurMip.default)
        assertEquals(1, blurMip.min)
        assertEquals(6, blurMip.max)
        assertTrue(blur.mode("kawase")!!.visibleParams.contains("mipLevels"))
        val apertureBlades = blur.params.first { it.key == "apertureBlades" } as ParamSpec.FloatParam
        assertEquals(6f, apertureBlades.default)
        assertEquals(5f, apertureBlades.min)
        assertEquals(8f, apertureBlades.max)
        assertTrue(blur.mode("bokeh_dof")!!.visibleParams.contains("apertureBlades"))

        // kinetix.glow
        val glow = KinetixOperatorCatalog.requireById("kinetix.glow")
        val glowMip = glow.params.first { it.key == "mipLevels" } as ParamSpec.IntParam
        assertEquals(6, glowMip.default)
        assertEquals(2, glowMip.min)
        assertEquals(6, glowMip.max)
        assertTrue(glow.mode("optical_mip")!!.visibleParams.contains("mipLevels"))
        val tint = glow.params.first { it.key == "tint" } as ParamSpec.Color4fParam
        assertEquals(1f, tint.defaultR)
        assertEquals(1f, tint.defaultG)
        assertEquals(1f, tint.defaultB)
        assertEquals(1f, tint.defaultA)
    }

    // ---- KinetixPluginRegistry ----

    @Test
    fun `registry default is backed by catalog all`() {
        val registry = KinetixPluginRegistry.default
        assertEquals(KinetixOperatorCatalog.all.map { it.id }.toSet(), registry.all().map { it.id }.toSet())
        assertEquals(KinetixOperatorCatalog.blur, registry.byId("kinetix.blur"))
        assertEquals(KinetixOperatorCatalog.blur, registry.requireById("kinetix.blur"))
        assertNull(registry.byId("kinetix.nope"))
        assertFailsWith<IllegalArgumentException> { registry.requireById("kinetix.nope") }
    }

    @Test
    fun `registry fromCatalog builds from catalog all`() {
        val registry = KinetixPluginRegistry.fromCatalog()
        assertEquals(KinetixOperatorCatalog.all.size, registry.all().size)
        assertEquals(KinetixOperatorCatalog.all.size, registry.descriptors().size)
        assertTrue(registry.descriptors().all { it.builtIn })
    }

    @Test
    fun `byCategory filters`() {
        val registry = KinetixPluginRegistry.default
        val filters = registry.byCategory(OperatorCategory.FILTER)
        assertTrue(filters.isNotEmpty())
        assertTrue(filters.all { it.category == OperatorCategory.FILTER })
        assertTrue(filters.map { it.id }.contains("kinetix.blur"))
    }

    @Test
    fun `duplicate id rejection`() {
        val registry = KinetixPluginRegistry.default
        assertFailsWith<IllegalArgumentException> {
            registry.register(PluginOperatorDescriptor(KinetixOperatorCatalog.blur))
        }
        // empty registry accepts once, rejects twice
        val empty = KinetixPluginRegistry.empty()
        empty.register(PluginOperatorDescriptor(KinetixOperatorCatalog.blur, builtIn = false, tags = setOf("custom")))
        assertEquals(1, empty.all().size)
        assertFailsWith<IllegalArgumentException> {
            empty.register(PluginOperatorDescriptor(KinetixOperatorCatalog.blur))
        }
        assertEquals(1, empty.all().size)
    }

    @Test
    fun `invalid visibleParams rejection`() {
        // KinetixOperatorSchema construction itself rejects unknown visibleParams references.
        assertFailsWith<IllegalArgumentException> {
            KinetixOperatorSchema(
                id = "kinetix.bad",
                displayName = "Bad",
                category = OperatorCategory.FILTER,
                sockets = listOf(SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE)),
                modes = listOf(ModeSpec("m", "M", visibleParams = listOf("nope"))),
                params = listOf(ParamSpec.FloatParam("ok", "OK", default = 0f)),
                tiling = TilingCapability.PointExact,
            )
        }
        // Registry rejects a (constructible) mode with empty visibleParams.
        val emptyVisible =
            KinetixOperatorSchema(
                id = "kinetix.bad2",
                displayName = "Bad2",
                category = OperatorCategory.FILTER,
                sockets = listOf(SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE)),
                modes = listOf(ModeSpec("m", "M", visibleParams = emptyList())),
                params = listOf(ParamSpec.FloatParam("ok", "OK", default = 0f)),
                tiling = TilingCapability.PointExact,
            )
        assertFailsWith<IllegalArgumentException> {
            KinetixPluginRegistry.empty().register(PluginOperatorDescriptor(emptyVisible))
        }
    }

    @Test
    fun `duplicate socket param mode keys rejected`() {
        assertFailsWith<IllegalArgumentException> {
            KinetixOperatorSchema(
                id = "kinetix.dup",
                displayName = "Dup",
                category = OperatorCategory.FILTER,
                sockets =
                    listOf(
                        SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE),
                        SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE),
                    ),
                tiling = TilingCapability.PointExact,
            )
        }
    }

    // ---- OperatorSearchIndex ----

    @Test
    fun `mode-aware deterministic search ranking`() {
        val index = OperatorSearchIndex(KinetixPluginRegistry.default)

        val bokeh = index.search("bokeh")
        assertEquals("kinetix.blur", bokeh.first().schema.id)
        assertEquals("bokeh_dof", bokeh.first().matchedModeId)

        val halftone = index.search("halftone")
        assertEquals("kinetix.vectorify", halftone.first().schema.id)
        assertEquals("halftone", halftone.first().matchedModeId)

        val datamosh = index.search("datamosh")
        assertEquals("kinetix.glitch", datamosh.first().schema.id)
        assertEquals("datamosh", datamosh.first().matchedModeId)

        val pagePeel = index.search("page peel")
        assertEquals("kinetix.corner-pin", pagePeel.first().schema.id)
        assertEquals("page_peel", pagePeel.first().matchedModeId)

        // deterministic: same query twice -> identical results
        assertEquals(index.search("bokeh"), index.search("bokeh"))
        assertEquals(index.search("page peel"), index.search("page peel"))
        // blank query -> no hits
        assertTrue(index.search("").isEmpty())
        assertTrue(index.search("   ").isEmpty())
    }

    @Test
    fun `exact outranks prefix outranks token or fuzzy`() {
        val index = OperatorSearchIndex(KinetixPluginRegistry.default)
        val results = index.search("glow")
        assertEquals("kinetix.glow", results.first().schema.id)
        // scores sorted descending
        assertEquals(results.map { it.score }.sortedDescending(), results.map { it.score })
    }

    @Test
    fun `search matches id category synonyms tags and modes`() {
        val registry = KinetixPluginRegistry.fromCatalog()
        val index = OperatorSearchIndex(registry)
        // category matching
        assertTrue(index.search("keying").isNotEmpty())
        // mode label matching
        assertTrue(index.search("kawase").any { it.schema.id == "kinetix.blur" })
        // synonym matching
        assertTrue(index.search("datamosh").any { it.schema.id == "kinetix.glitch" })
        // id matching
        assertTrue(index.search("kinetix.vectorify").any { it.schema.id == "kinetix.vectorify" })
    }

    @Test
    fun `tags are searchable`() {
        val custom =
            KinetixOperatorSchema(
                id = "kinetix.custom",
                displayName = "Custom",
                category = OperatorCategory.UTILITY,
                sockets = listOf(SocketSpec("out", SocketDirection.OUTPUT, SocketDataType.IMAGE)),
                tiling = TilingCapability.PointExact,
            )
        val registry = KinetixPluginRegistry.empty()
        registry.register(PluginOperatorDescriptor(custom, builtIn = false, tags = setOf("mytag", "retro")))
        val index = OperatorSearchIndex(registry)
        assertEquals(
            "kinetix.custom",
            index
                .search("mytag")
                .first()
                .schema.id,
        )
        assertEquals(
            "kinetix.custom",
            index
                .search("retro")
                .first()
                .schema.id,
        )
    }
}
