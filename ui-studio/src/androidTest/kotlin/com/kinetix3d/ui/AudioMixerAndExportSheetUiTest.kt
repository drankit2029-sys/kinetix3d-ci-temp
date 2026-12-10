package com.kinetix3d.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.kinetix3d.model.AudioBusSpec
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.TrackNode
import com.kinetix3d.model.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

class AudioMixerAndExportSheetUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val track = TrackNode("V1", TrackType.VIDEO, name = "V1")
    private val clip =
        ClipNode(
            clipId = "c1",
            trackId = "V1",
            timelineInUs = 0L,
            timelineOutUs = 5_000_000L,
            assetId = "a1",
        )

    @Test
    fun audioMixerDeck_showsMuteSoloAndMasterControls() {
        var muted: Boolean? = null
        composeRule.setContent {
            AudioMixerDeck(
                tracks = listOf(track),
                masterAudio = AudioBusSpec(),
                selectedClip = clip,
                onTrackMutedChange = { _, m -> muted = m },
                onTrackSoloChange = { _, _ -> },
                onTrackBusChange = { _, _ -> },
                onClipAudioChange = { _, _ -> },
                onMasterChange = { _ -> },
            )
        }
        composeRule.onNodeWithText("M").assertExists()
        composeRule.onNodeWithText("S").assertExists()
        composeRule
            .onNodeWithContentDescription("Mute V1")
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        assertEquals(true, muted)
        composeRule.onNodeWithText("Master").assertExists()
        composeRule.onNodeWithText("Clip audio").assertExists()
    }

    @Test
    fun exportSheet_wavStemHidesVideoCardsAndStartExportExists() {
        composeRule.setContent {
            ExportStudioSheet(
                exportStateFlow = MutableStateFlow(ExportState.Idle),
                onExport = {},
                onCancel = {},
                sheetHosted = false,
                durationUs = 5_000_000L,
            )
        }
        composeRule.onNodeWithContentDescription("Start Export").assertExists()
        composeRule.onNodeWithText("RESOLUTION · FRAME RATE").assertExists()
        // Switch to the Audio category: video cards hide, WAV badge shows.
        composeRule.onNodeWithText("Audio").performClick()
        composeRule.onNodeWithText("WAV 48 KHZ").assertExists()
        composeRule.onNodeWithText("RESOLUTION · FRAME RATE").assertDoesNotExist()
    }

    private fun assertEquals(
        expected: Boolean?,
        actual: Boolean?,
    ) {
        org.junit.Assert.assertEquals(expected, actual)
    }
}
