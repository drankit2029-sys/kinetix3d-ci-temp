package com.kinetix3d.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetix3d.model.TextClipPayload
import com.kinetix3d.model.TextRangeMode
import com.kinetix3d.ui.state.StudioStateHolder
import com.kinetix3d.ui.theme.KinetixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextAuthoringUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // Word sits under the horizontal Range bar, so performScrollTo() on the chip
    // scrolls that bar, not this Column. Scroll the tallest (vertical) scrollable
    // ancestor directly by its own height until the chip is displayed.
    private fun scrollVerticalAncestorToWord() {
        repeat(10) {
            try {
                composeRule.onNodeWithText("Word").assertIsDisplayed()
                return
            } catch (e: AssertionError) {
                val scrollables =
                    composeRule
                        .onAllNodes(hasScrollAction())
                        .fetchSemanticsNodes(atLeastOneRootRequired = false)
                var targetIndex = -1
                var tallestHeight = -1f
                scrollables.forEachIndexed { index, node ->
                    val height = node.boundsInRoot.height
                    if (height > tallestHeight) {
                        tallestHeight = height
                        targetIndex = index
                    }
                }
                assertTrue("no scrollable ancestor found", targetIndex >= 0)
                composeRule.onAllNodes(hasScrollAction())[targetIndex].performSemanticsAction(
                    SemanticsActions.ScrollBy,
                ) { scrollBy ->
                    scrollBy(0f, tallestHeight)
                }
                composeRule.waitForIdle()
            }
        }
        composeRule.onNodeWithText("Word").assertIsDisplayed()
    }

    @Test
    fun addTextCreatesPayloadOnUpperTrackAndWordModeApplies() {
        val holder = StudioStateHolder(initialProject = demoProjectState())
        holder.timeline.selectedClipIdState.value = "Winter Olympics"
        val undoBefore = holder.timeline.undoStack.size
        composeRule.setContent {
            KinetixTheme {
                val state = holder.timeline.demoState
                val selectedId = holder.selectedClipIdState.value
                val selectedClip = selectedId?.let { state.activeComposition().clips[it] }
                val textSource = (selectedClip?.payload as? TextClipPayload)?.textSource
                val effective =
                    holder.nodeGraph.nodeStudioGraphState.value ?: selectedClip?.nodeGraph
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (textSource != null && selectedId != null) {
                        TextInspectorPanel(holder, selectedId, textSource)
                    }
                    if (effective != null) {
                        ClipFxStackPanel(
                            holder = holder,
                            effectiveNodeGraph = effective,
                            activeClipProvider = { null },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("+ Text").performClick()
        composeRule.waitForIdle()
        assertEquals(undoBefore + 1, holder.timeline.undoStack.size)
        val selectedIdAfterAdd = holder.timeline.selectedClipIdState.value
        val newClip =
            holder.timeline.demoState
                .activeComposition()
                .clips[selectedIdAfterAdd]
        assertTrue("selected clip after +Text is ${newClip?.payload}", newClip?.payload is TextClipPayload)
        assertTrue(
            "text clip must sit on an overlay track above V1, was ${newClip?.trackId}",
            newClip?.trackId != "V1",
        )

        composeRule.onNodeWithText("Title").performTextReplacement("Kinetix Title")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            val clip =
                holder.timeline.demoState
                    .activeComposition()
                    .clips[selectedIdAfterAdd]
            (clip?.payload as? TextClipPayload)?.textSource?.text == "Kinetix Title"
        }

        composeRule.waitForIdle()
        scrollVerticalAncestorToWord()
        composeRule.onNodeWithText("Word").assertIsDisplayed()
        composeRule.onNodeWithText("Word").performClick()
        composeRule.waitForIdle()
        val payload =
            holder.timeline.demoState
                .activeComposition()
                .clips[selectedIdAfterAdd]
                ?.payload
                as TextClipPayload
        assertEquals("Kinetix Title", payload.textSource.text)
        assertEquals(TextRangeMode.WORD, payload.textSource.rangeMode)
    }
}
