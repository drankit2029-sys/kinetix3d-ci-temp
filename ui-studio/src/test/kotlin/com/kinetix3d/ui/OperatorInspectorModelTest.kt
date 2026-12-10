package com.kinetix3d.ui

import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.ParamSpec
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.UnitType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OperatorInspectorModelTest {
    private val nonGroup =
        KinetixOperatorCatalog.all.filter {
            it.id != NodeSchemaIds.GROUP_INPUT && it.id != NodeSchemaIds.GROUP_OUTPUT
        }

    @Test
    fun `catalogue invariants hold`() {
        assertEquals(22, nonGroup.size)
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)
    }

    @Test
    fun `glsl sandbox has empty static control specs`() {
        val schema = KinetixOperatorCatalog.byId(Stage3DAndSimSchemas.GLSL_SANDBOX_ID)!!
        assertEquals(Stage3DAndSimSchemas.GLSL_SANDBOX_ID, schema.id)
        assertTrue(schema.params.isEmpty())
        assertTrue(OperatorInspectorModel.controlSpecsFor(schema, null).isEmpty())
        assertTrue(OperatorInspectorModel.visibleParamSpecsFor(schema, null).isEmpty())
    }

    @Test
    fun `every other operator and mode yields valid finite controls`() {
        for (schema in nonGroup.filter { it.id != Stage3DAndSimSchemas.GLSL_SANDBOX_ID }) {
            val modes = schema.modes.ifEmpty { listOf(null) }
            for (mode in modes) {
                val specs = OperatorInspectorModel.visibleParamSpecsFor(schema, mode?.modeId)
                val controls = OperatorInspectorModel.controlSpecsFor(schema, mode?.modeId)
                assertTrue(specs.isNotEmpty(), "${schema.id} mode=${mode?.modeId} has no visible params")
                assertEquals(specs.size, controls.size, "${schema.id} mode=${mode?.modeId}")
                for (control in controls) {
                    val spec = specs.first { it.key == control.key }
                    when (control) {
                        is InspectorControlSpec.SliderControl -> {
                            assertTrue(control.min.isFinite() && control.max.isFinite())
                            assertTrue(control.min <= control.max)
                            assertTrue(control.default in control.min..control.max)
                            val formatted =
                                OperatorInspectorModel.formatParamValue(control.default, control.unit)
                            assertTrue(formatted.isNotBlank())
                        }

                        is InspectorControlSpec.IntSliderControl -> {
                            assertTrue(control.min <= control.max)
                            assertTrue(control.default in control.min..control.max)
                        }

                        is InspectorControlSpec.DiscreteChoiceControl -> {
                            assertEquals(control.max - control.min + 1, control.labels.size)
                            assertTrue(control.default in control.min..control.max)
                        }

                        is InspectorControlSpec.ToggleControl -> {
                            Unit
                        }

                        is InspectorControlSpec.ColorSwatchControl -> {
                            assertTrue(control.defaultR.isFinite() && control.defaultA.isFinite())
                        }

                        is InspectorControlSpec.Vec2Control -> {
                            assertTrue(control.defaultX.isFinite())
                        }

                        is InspectorControlSpec.Vec3Control -> {
                            assertTrue(control.defaultZ.isFinite())
                        }

                        is InspectorControlSpec.EulerAnglesControl -> {
                            Unit
                        }

                        is InspectorControlSpec.SplineActionControl -> {
                            assertTrue(control.maxVertices > 0)
                        }
                    }
                    // Every visible param maps to a declared spec (schema init invariant).
                    assertTrue(schema.params.any { it.key == spec.key })
                }
            }
        }
    }

    @Test
    fun `text2d hides font size and selector range from operator inspector`() {
        val schema = KinetixOperatorCatalog.byId("kinetix.text2d")!!
        val keys = OperatorInspectorModel.visibleParamSpecsFor(schema, null).map { it.key }
        assertFalse("fontSizeSp" in keys)
        assertFalse("selectorStart" in keys)
        assertFalse("selectorEnd" in keys)
        assertTrue("selectorOffset" in keys)
        assertTrue("charOpacity" in keys)
    }

    @Test
    fun `mode visible params are honoured`() {
        val schema = KinetixOperatorCatalog.byId("kinetix.color-suite")!!
        val cdlKeys =
            OperatorInspectorModel.visibleParamSpecsFor(schema, "cdl").map { it.key }
        assertEquals(
            listOf(
                "exposure",
                "contrast",
                "saturation",
                "temperature",
                "tint",
                "lift",
                "gamma",
                "gain",
                "offset",
            ),
            cdlKeys,
        )
        val keyer = KinetixOperatorCatalog.byId("kinetix.keyer")!!
        val chromaKeys =
            OperatorInspectorModel.visibleParamSpecsFor(keyer, "chroma").map { it.key }
        assertTrue("matteView" in chromaKeys)
        assertTrue("choke" in chromaKeys)
    }

    @Test
    fun `formatParamValue applies unit formatting`() {
        assertEquals("12.5%", OperatorInspectorModel.formatParamValue(0.125f, UnitType.COMP_HEIGHT_NORM))
        assertEquals("45.0°", OperatorInspectorModel.formatParamValue(45f, UnitType.DEGREES))
        assertEquals("1.50s", OperatorInspectorModel.formatParamValue(1.5f, UnitType.SECONDS))
        assertEquals("60.0Hz", OperatorInspectorModel.formatParamValue(60f, UnitType.HERTZ))
        assertEquals("+0.50EV", OperatorInspectorModel.formatParamValue(0.5f, UnitType.STOPS))
        assertEquals("-1.25EV", OperatorInspectorModel.formatParamValue(-1.25f, UnitType.STOPS))
        assertEquals("3", OperatorInspectorModel.formatParamValue(3f, null, isInt = true))
        assertEquals("2.50", OperatorInspectorModel.formatParamValue(2.5f, null))
    }

    @Test
    fun `discrete labels cover matteView and lutPreset`() {
        assertEquals(
            listOf("Composite", "Alpha Matte (B&W)", "Status"),
            OperatorInspectorModel.discreteValueLabelsFor("kinetix.keyer", "matteView"),
        )
        val lut = OperatorInspectorModel.discreteValueLabelsFor("kinetix.color-suite", "lutPreset")
        assertEquals(7, lut?.size)
        assertEquals("Teal & Orange", lut?.get(2))
        assertEquals(null, OperatorInspectorModel.discreteValueLabelsFor("kinetix.blur", "radius"))
    }

    @Test
    fun `control spec mapping is exhaustive over param subtypes`() {
        val schema = KinetixOperatorCatalog.byId("kinetix.blur")!!
        val floatSpec = schema.params.filterIsInstance<ParamSpec.FloatParam>().first()
        val radius = OperatorInspectorModel.controlSpecFor(schema, floatSpec)
        assertTrue(radius is InspectorControlSpec.SliderControl)
        val boolSchema = KinetixOperatorCatalog.byId("kinetix.follow-path")!!
        val boolSpec = boolSchema.params.filterIsInstance<ParamSpec.BoolParam>().first()
        assertTrue(
            OperatorInspectorModel.controlSpecFor(boolSchema, boolSpec) is InspectorControlSpec.ToggleControl,
        )
        val splineSchema = KinetixOperatorCatalog.byId("kinetix.polygon")!!
        val splineSpec = splineSchema.params.filterIsInstance<ParamSpec.SplineVerticesParam>().first()
        assertTrue(
            OperatorInspectorModel.controlSpecFor(splineSchema, splineSpec) is
                InspectorControlSpec.SplineActionControl,
        )
        val node = GraphNode("n1", "kinetix.blur")
        assertEquals(floatSpec.default, OperatorInspectorModel.channelValue(node, floatSpec))
    }
}
