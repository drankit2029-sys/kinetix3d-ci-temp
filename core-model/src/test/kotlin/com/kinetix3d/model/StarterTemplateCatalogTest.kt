package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StarterTemplateCatalogTest {
    @Test
    fun `catalog ships six unique non-blank templates with positive durations`() {
        val all = StarterTemplateCatalog.ALL
        assertEquals(6, all.size)
        assertEquals(all.size, all.map { it.id }.toSet().size, "template ids must be unique")
        assertEquals(all.size, all.map { it.name }.toSet().size, "template names must be unique")
        all.forEach { template ->
            assertTrue(template.id.isNotBlank(), "template id must not be blank")
            assertTrue(template.name.isNotBlank(), "template name must not be blank")
            assertTrue(template.aspectLabel.isNotBlank(), "${template.id} aspectLabel must not be blank")
            assertTrue(template.category.isNotBlank(), "${template.id} category must not be blank")
            assertTrue(template.description.isNotBlank(), "${template.id} description must not be blank")
            assertTrue(template.durationUs > 0L, "${template.id} durationUs must be positive")
            assertEquals(template, StarterTemplateCatalog.byId(template.id), "byId(${template.id}) must round-trip")
        }
        assertEquals(null, StarterTemplateCatalog.byId("no_such_template"))
    }

    @Test
    fun `every template graph is catalog-valid, in-range, chained, and topo-sortable`() {
        StarterTemplateCatalog.ALL.forEach { template ->
            val graph = template.buildGraph()
            assertTrue(
                NodeSchemaIds.GROUP_INPUT in graph.nodes,
                "${template.id} must contain GROUP_INPUT",
            )
            assertTrue(
                NodeSchemaIds.GROUP_OUTPUT in graph.nodes,
                "${template.id} must contain GROUP_OUTPUT",
            )
            assertEquals(
                NodeSchemaIds.GROUP_OUTPUT,
                graph.outputNodeId,
                "${template.id} outputNodeId must be GROUP_OUTPUT",
            )

            val ioNodeIds = setOf(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_OUTPUT)
            graph.nodes.values.filter { it.nodeId !in ioNodeIds }.forEach { node ->
                val schema =
                    assertNotNull(
                        KinetixOperatorCatalog.byId(node.schemaId),
                        "${template.id} node ${node.nodeId} schema ${node.schemaId} must exist in the catalog",
                    )
                if (node.modeId != null) {
                    assertTrue(
                        schema.modes.any { it.modeId == node.modeId },
                        "${template.id} node ${node.nodeId} mode ${node.modeId} must exist in ${schema.id}",
                    )
                }
                assertTrue(
                    node.inputs["clipSource"] is NodeInput.FromNode,
                    "${template.id} node ${node.nodeId} must chain on clipSource via FromNode",
                )
                val paramSpecs = schema.params.associateBy { it.key }
                node.params.forEach { (key, channel) ->
                    val spec =
                        assertNotNull(
                            paramSpecs[key],
                            "${template.id} node ${node.nodeId} param $key must exist in ${schema.id}",
                        )
                    if (spec is ParamSpec.FloatParam) {
                        assertTrue(
                            channel.value in spec.min..spec.max,
                            "${template.id} node ${node.nodeId} param $key=${channel.value} " +
                                "must lie within ${spec.min}..${spec.max}",
                        )
                    }
                }
            }

            val result = graph.topoSort()
            assertTrue(
                result is TopoSortResult.Success,
                "${template.id} topoSort must succeed, got $result",
            )
        }
    }
}
