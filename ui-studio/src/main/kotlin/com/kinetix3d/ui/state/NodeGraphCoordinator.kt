/*
 * Kinetix3D Studio — :ui-studio
 * Node Studio owner: FX-sheet selection, Node Studio graph override, operator
 * search index, KPRS preset bytes, live-GLSL editor state, Stage3D camera
 * accumulator and transient trackpad overrides.
 */

package com.kinetix3d.ui.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OperatorSearchIndex
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TransientMutationManager
import com.kinetix3d.model.Vec2
import com.kinetix3d.ui.GlslCompileErrorUi
import com.kinetix3d.ui.Stage3DCamera
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap

@Stable
class NodeGraphCoordinator(
    glslDraft: String = DEFAULT_GLSL_SNIPPET,
) {
    /** FX rack selection (drives the demo graph). */
    val selectedEffectsState = mutableStateOf<List<String>>(emptyList())

    /** Blend mode for the composite demo graph. */
    val compositeBlendModeState = mutableIntStateOf(0)

    /** Non-null Node Studio graph overrides the FX-sheet demo graph. */
    val nodeStudioGraphState = mutableStateOf<NodeGraph?>(null)

    val selectedNodeStudioIdState = mutableStateOf<String?>(null)

    val operatorSearchIndex: OperatorSearchIndex = OperatorSearchIndex.fromCatalog()

    // ---- Preset package (KPRS .kpreset) ----
    val showPresetManagerState = mutableStateOf(false)
    val pendingKpresetImportBytesState = mutableStateOf<ByteArray?>(null)
    val kpresetExportBytesState = mutableStateOf<ByteArray>(ByteArray(0))
    val kpresetExportNameState = mutableStateOf("preset.kpreset")

    // ---- Live GLSL editor ----
    val showGlslEditorState = mutableStateOf(false)
    val glslEditorActiveState = mutableStateOf(false)
    val glslDraftState = mutableStateOf(glslDraft)
    val glslCompileErrorState = mutableStateOf<GlslCompileErrorUi?>(null)

    // ---- 4C integration ----
    val transientMutationManager = TransientMutationManager()
    val stage3DCameraAccumulator = mutableStateOf(Stage3DCamera())

    /** Node Studio graph wins only while non-null; the FX sheet clears it. */
    fun resolveEffectiveGraph(demoGraph: NodeGraph): NodeGraph = nodeStudioGraphState.value ?: demoGraph

    /**
     * TASK-006F: picking an FX always exits the Node Studio override.
     * (Same policy as [com.kinetix3d.ui.applyFxSheetSelection].)
     */
    fun onSelectEffects(effects: List<String>) {
        nodeStudioGraphState.value = null
        selectedEffectsState.value = effects
    }

    fun clearEffects() = onSelectEffects(emptyList())

    /** Applies a KPRS preset bundle to the Node Studio graph. */
    fun applyPreset(graph: NodeGraph) {
        nodeStudioGraphState.value = graph
    }

    // ---- Node Studio graph mutations (operate on the effective graph) ----

    fun mutateGraph(
        effective: NodeGraph,
        block: (NodeGraph) -> NodeGraph,
    ) {
        nodeStudioGraphState.value = block(effective)
    }

    fun addNode(
        effective: NodeGraph,
        schemaId: String,
        modeId: String?,
        worldPosition: Vec2,
    ) {
        val id = "n-${System.nanoTime()}"
        mutateGraph(effective) { g ->
            g.copy(
                nodes =
                    g.nodes.put(
                        id,
                        GraphNode(
                            nodeId = id,
                            schemaId = schemaId,
                            modeId = modeId,
                            canvasPosition = worldPosition,
                        ),
                    ),
            )
        }
    }

    fun connect(
        effective: NodeGraph,
        fromNodeId: String,
        fromSocket: String,
        toNodeId: String,
        toSocket: String,
    ) {
        mutateGraph(effective) { g ->
            val target = g.nodes[toNodeId] ?: return@mutateGraph g
            g.copy(
                nodes =
                    g.nodes.put(
                        toNodeId,
                        target.copy(
                            inputs =
                                target.inputs.put(
                                    toSocket,
                                    NodeInput.FromNode(fromNodeId, fromSocket),
                                ),
                        ),
                    ),
            )
        }
    }

    fun disconnect(
        effective: NodeGraph,
        toNodeId: String,
        toSocket: String,
    ) {
        mutateGraph(effective) { g ->
            val target = g.nodes[toNodeId] ?: return@mutateGraph g
            g.copy(nodes = g.nodes.put(toNodeId, target.copy(inputs = target.inputs.remove(toSocket))))
        }
    }

    fun toggleBypass(
        effective: NodeGraph,
        nodeId: String,
    ) {
        mutateGraph(effective) { g ->
            val node = g.nodes[nodeId] ?: return@mutateGraph g
            g.copy(nodes = g.nodes.put(nodeId, node.copy(enabled = !node.enabled)))
        }
    }

    fun deleteNode(
        effective: NodeGraph,
        nodeId: String,
    ) {
        mutateGraph(effective) { g ->
            val pruned =
                g.nodes
                    .filterKeys { it != nodeId }
                    .mapValues { (_, node) ->
                        node.copy(
                            inputs =
                                node.inputs
                                    .filterValues { input ->
                                        input !is NodeInput.FromNode || input.nodeId != nodeId
                                    }.toPersistentMap(),
                        )
                    }.toPersistentMap()
            g.copy(nodes = pruned)
        }
    }

    fun moveNode(
        effective: NodeGraph,
        nodeId: String,
        worldPosition: Vec2,
    ) {
        mutateGraph(effective) { g ->
            val node = g.nodes[nodeId] ?: return@mutateGraph g
            g.copy(nodes = g.nodes.put(nodeId, node.copy(canvasPosition = worldPosition)))
        }
    }

    /** Splice [nodeId] into an existing wire. */
    fun spliceNode(
        effective: NodeGraph,
        toNodeId: String,
        toSocket: String,
        nodeId: String,
    ) = connect(effective, nodeId, "out", toNodeId, toSocket)

    /** Insert a new operator node at the canvas origin. */
    fun insertOperatorNode(
        effective: NodeGraph,
        schemaId: String,
        modeId: String?,
    ) {
        val id = "n-${System.nanoTime()}"
        nodeStudioGraphState.value =
            effective.copy(
                nodes =
                    effective.nodes.put(
                        id,
                        GraphNode(
                            nodeId = id,
                            schemaId = schemaId,
                            modeId = modeId,
                            canvasPosition = Vec2.ZERO,
                        ),
                    ),
            )
    }

    /** Wire the live-GLSL editor draft into the graph (input -> sandbox -> output). */
    fun applyGlslSource(
        effective: NodeGraph,
        source: String,
    ) {
        glslDraftState.value = source
        val existing =
            effective.nodes.values.firstOrNull { it.schemaId == Stage3DAndSimSchemas.GLSL_SANDBOX_ID }
        val nodeId = existing?.nodeId ?: "glsl-sandbox-preview"
        val inputId = effective.nodes[NodeSchemaIds.GROUP_INPUT]?.nodeId
        val outputId = effective.nodes[NodeSchemaIds.GROUP_OUTPUT]?.nodeId
        val base =
            existing
                ?: GraphNode(
                    nodeId = nodeId,
                    schemaId = Stage3DAndSimSchemas.GLSL_SANDBOX_ID,
                    inputs =
                        if (inputId != null) {
                            persistentMapOf("clipSource" to NodeInput.FromNode(inputId))
                        } else {
                            persistentMapOf()
                        },
                )
        var nodes =
            effective.nodes.put(
                nodeId,
                base.copy(
                    inputs =
                        base.inputs.put(
                            Stage3DAndSimSchemas.GLSL_SOURCE_INPUT,
                            NodeInput.Literal(source),
                        ),
                ),
            )
        if (outputId != null) {
            val outNode = nodes.getValue(outputId)
            nodes =
                nodes.put(
                    outputId,
                    outNode.copy(inputs = outNode.inputs.put("clipSource", NodeInput.FromNode(nodeId))),
                )
        }
        nodeStudioGraphState.value = effective.copy(nodes = nodes)
        glslCompileErrorState.value = null
    }

    companion object {
        /** Default live-GLSL snippet (the validator wraps it in the ES 3.0 quad contract). */
        const val DEFAULT_GLSL_SNIPPET: String = """uniform sampler2D uTexture;
void main() {
    fragColor = texture(uTexture, vUv);
}
"""
    }
}
