package com.kinetix3d.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.ui.state.StudioStateHolder
import com.kinetix3d.ui.theme.KinetixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OperatorInspectorUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun hostWithBlurNode(): Pair<StudioStateHolder, String> {
        val holder = StudioStateHolder(initialProject = demoProjectState())
        holder.timeline.selectedClipIdState.value = "Winter Olympics"
        val base =
            holder.timeline.demoState
                .activeComposition()
                .clips
                .getValue("Winter Olympics")
                .nodeGraph
        val blurId = holder.nodeGraph.insertOperatorNode(base, "kinetix.blur", "gaussian")
        holder.nodeGraph.selectedNodeStudioIdState.value = blurId
        val graph = holder.nodeGraph.nodeStudioGraphState.value!!
        holder.timeline.updateClipNodeGraph("Winter Olympics", graph, "baseline")
        syncNodeGraphFromClip(holder.nodeGraph, graph)
        holder.nodeGraph.selectedNodeStudioIdState.value = blurId
        composeRule.setContent {
            KinetixTheme {
                val effective =
                    holder.nodeGraph.nodeStudioGraphState.value
                        ?: holder.timeline.demoState
                            .activeComposition()
                            .clips
                            .getValue("Winter Olympics")
                            .nodeGraph
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClipFxStackPanel(
                        holder = holder,
                        effectiveNodeGraph = effective,
                        activeClipProvider = { null },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        return holder to blurId
    }

    private fun radiusOf(
        holder: StudioStateHolder,
        nodeId: String,
    ): Float =
        holder.nodeGraph.nodeStudioGraphState.value!!
            .nodes
            .getValue(nodeId)
            .params["radius"]
            ?.value
            ?: 0.02f

    private fun scrollUntilDisplayed(assertDisplayed: () -> Unit) {
        repeat(10) {
            try {
                assertDisplayed()
                return
            } catch (e: AssertionError) {
                composeRule.onRoot().performTouchInput { swipeUp() }
                composeRule.waitForIdle()
            }
        }
        assertDisplayed()
    }

    @Test
    fun sliderDragPreviewsTransitivelyAndCommitsOnceOnUp() {
        val (holder, blurId) = hostWithBlurNode()
        val undoBefore = holder.timeline.undoStack.size
        val radiusBefore = radiusOf(holder, blurId)
        scrollUntilDisplayed { composeRule.onNodeWithTag("inspector_slider_radius").assertIsDisplayed() }
        composeRule.onNodeWithTag("inspector_slider_radius").performTouchInput {
            down(center)
            moveBy(Offset(320f, 0f))
            // Mid-drag: transient preview only, committed graph untouched.
            assertEquals(radiusBefore, radiusOf(holder, blurId), 0.0001f)
            up()
        }
        composeRule.waitForIdle()
        val radiusAfter = radiusOf(holder, blurId)
        assertTrue("radius $radiusBefore -> $radiusAfter", radiusAfter > radiusBefore + 0.05f)
        assertEquals(undoBefore + 1, holder.timeline.undoStack.size)
        holder.timeline.undo()
        composeRule.waitForIdle()
        val restoredRadius =
            holder.timeline.demoState
                .activeComposition()
                .clips
                .getValue("Winter Olympics")
                .nodeGraph
                .nodes
                .getValue(blurId)
                .params["radius"]
                ?.value
                ?: 0.02f
        assertEquals(radiusBefore, restoredRadius, 0.0001f)
    }

    @Test
    fun modeChipSwitchesToBokehDofAndShowsApertureBlades() {
        val (holder, blurId) = hostWithBlurNode()
        scrollUntilDisplayed { composeRule.onNodeWithTag("inspector_slider_radius").assertIsDisplayed() }
        composeRule.onNodeWithText("Bokeh DoF").performClick()
        composeRule.waitForIdle()
        val node =
            holder.nodeGraph.nodeStudioGraphState.value!!
                .nodes
                .getValue(blurId)
        assertEquals("bokeh_dof", node.modeId)
        scrollUntilDisplayed { composeRule.onNodeWithText("Aperture Blades").assertIsDisplayed() }
    }

    @Test
    fun colorPickerDragAndApplyUpdatesChannelsWithOneUndo() {
        val holder = StudioStateHolder(initialProject = demoProjectState())
        holder.timeline.selectedClipIdState.value = "Winter Olympics"
        val base =
            holder.timeline.demoState
                .activeComposition()
                .clips
                .getValue("Winter Olympics")
                .nodeGraph
        val suiteId = holder.nodeGraph.insertOperatorNode(base, "kinetix.color-suite", "cdl")
        holder.nodeGraph.selectedNodeStudioIdState.value = suiteId
        holder.timeline.updateClipNodeGraph(
            "Winter Olympics",
            holder.nodeGraph.nodeStudioGraphState.value!!,
            "baseline",
        )
        syncNodeGraphFromClip(holder.nodeGraph, holder.nodeGraph.nodeStudioGraphState.value)
        holder.nodeGraph.selectedNodeStudioIdState.value = suiteId
        composeRule.setContent {
            KinetixTheme {
                val effective =
                    holder.nodeGraph.nodeStudioGraphState.value
                        ?: holder.timeline.demoState
                            .activeComposition()
                            .clips
                            .getValue("Winter Olympics")
                            .nodeGraph
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClipFxStackPanel(
                        holder = holder,
                        effectiveNodeGraph = effective,
                        activeClipProvider = { null },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        // Shadow Color swatch is visible in Duotone mode; its hex badge is the click target.
        composeRule.onNodeWithText("ASC-CDL").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Duotone").performClick()
        composeRule.waitForIdle()
        val undoBefore = holder.timeline.undoStack.size
        composeRule.onNodeWithText("#000000").performClick()
        composeRule.waitForIdle()
        scrollUntilDisplayed { composeRule.onNodeWithTag("color_picker_sv_pad").assertIsDisplayed() }
        composeRule.onNodeWithTag("color_picker_sv_pad").performTouchInput {
            down(center)
            moveBy(Offset(120f, -40f))
            up()
        }
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.waitForIdle()
        assertEquals(undoBefore + 1, holder.timeline.undoStack.size)
        val node =
            holder.nodeGraph.nodeStudioGraphState.value!!
                .nodes
                .getValue(suiteId)
        val applied: ParamChannel? = node.params["shadowColor.r"]
        assertTrue("shadowColor.r channel missing after Apply", applied != null)
        // Radius-style sanity: the picker commit wrote all four component channels.
        assertTrue(node.params.containsKey("shadowColor.g"))
        assertTrue(node.params.containsKey("shadowColor.b"))
        assertTrue(node.params.containsKey("shadowColor.a"))
    }
}
