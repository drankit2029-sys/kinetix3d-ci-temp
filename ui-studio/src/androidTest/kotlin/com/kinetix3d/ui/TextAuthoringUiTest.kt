package com.kinetix3d.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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

    private fun scrollUntilDisplayed(assertDisplayed: () -> Unit) {
        repeat(20) {
            try {
                assertDisplayed()
                return
            } catch (e: AssertionError) {
                composeRule.onRoot().performTouchInput {
                    down(Offset(center.x, center.y * 0.6f))
                    moveBy(Offset(0f, -center.y * 0.5f))
                    up()
                }
                composeRule.waitForIdle()
            }
        }
        assertDisplayed()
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
        scrollUntilDisplayed { composeRule.onNodeWithText("Word").assertIsDisplayed() }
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
