package com.kinetix3d.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.kinetix3d.ui.state.StudioStateHolder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * TASK-010-P0-INT §3.1 / A2: runnable Compose UI signatures for C4 and the
 * warm-pane first-scroll regression (executed by verify_p0_int_avd.sh Step [6/7]).
 */
class WaveP0IntegrationComposeSignatureTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun precisionValuePillAllCombinationsRender() {
        composeRule.setContent {
            Column {
                // default arguments
                PrecisionValuePill(label = "Default", valueText = "1.0")
                // showLabel = false
                PrecisionValuePill(label = "Hidden", valueText = "2.0", showLabel = false)
                // compactStacked = true
                PrecisionValuePill(label = "Stacked", valueText = "3.0", compactStacked = true)
                // showLabel = true + compactStacked = true
                PrecisionValuePill(label = "Both", valueText = "4.0", showLabel = true, compactStacked = true)
            }
        }
        composeRule.waitForIdle()
        for (value in listOf("1.0", "2.0", "3.0", "4.0")) {
            assertTrue(
                "value $value must render",
                composeRule.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty(),
            )
        }
        // VALUE_ONLY never renders its label; the stacked mode renders both label and value.
        assertTrue(composeRule.onAllNodesWithText("Hidden").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Stacked").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun a2WarmPaneSwitchAndPostGizmoFirstScrollRespondImmediately() {
        val holder = StudioStateHolder(initialProject = demoProjectState())
        holder.selectedClipIdState.value = "Winter Olympics"
        val scrollState = ScrollState(0)
        composeRule.setContent {
            Column {
                StudioTimelineDeck(
                    modifier = Modifier.height(260.dp).width(400.dp),
                    holder = holder,
                    minTouchTarget = 44.dp,
                    activeClipProvider = { null },
                    timelinePanel = { mod ->
                        Box(mod.fillMaxSize())
                    },
                )
                OmniTrackpadDeck(
                    modifier = Modifier.height(220.dp).width(400.dp),
                    scrollState = scrollState,
                    scrollTestTag = "standalone_omni_scroll",
                )
            }
        }
        // Warm-pane switch: Trackpad (Pen-capable) -> Curve -> back, no cold relaunch.
        holder.lowerDeckTabState.intValue = LOWER_DECK_TRACKPAD
        composeRule.waitForIdle()
        holder.lowerDeckTabState.intValue = LOWER_DECK_CURVE
        composeRule.waitForIdle()
        holder.lowerDeckTabState.intValue = LOWER_DECK_TRACKPAD
        composeRule.waitForIdle()

        // First touch gesture after the warm switch must advance the deck scroll.
        // Start near the top edge (title/keyframe rows, not the transform pad which
        // legitimately consumes drags) so the vertical scroll parent owns the gesture.
        composeRule.onNodeWithTag("standalone_omni_scroll").performTouchInput {
            val x = center.x
            down(Offset(x, height * 0.06f))
            repeat(6) {
                moveBy(Offset(0f, -height * 0.05f))
                advanceEventTime(16L)
            }
            up()
        }
        composeRule.waitForIdle()
        assertTrue("first post-switch swipe must not be dropped (scroll=${scrollState.value})", scrollState.value > 0)
    }
}
