package com.kinetix3d.model

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TextClipHelperTest {
    private fun sampleState(): ProjectState {
        val settings = CompSettings(1080, 1920, 30.0)
        val comp =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips =
                    persistentMapOf(
                        "v1clip" to
                            ClipNode(
                                clipId = "v1clip",
                                trackId = "V1",
                                timelineInUs = 0L,
                                timelineOutUs = 10_000_000L,
                            ),
                    ),
                tracks = persistentListOf(TrackNode("V1", TrackType.VIDEO), TrackNode("A1", TrackType.AUDIO)),
            )
        return ProjectState("p1", settings, persistentMapOf("main" to comp), "main")
    }

    private fun richSource(): TextSource =
        TextSource(
            text = "Hello|World\nSecond line",
            fontAssetId = "font-42",
            alignment = TextAlignment.LEFT,
            fontSizeSp = 72f,
            fontFamily = "serif",
            bold = true,
            italic = true,
            letterSpacingEm = 0.05f,
            lineHeightMultiplier = 1.4f,
            fillColor = Color4f(0.1f, 0.2f, 0.3f, 0.9f),
            strokeColor = Color4f(0f, 0f, 0f, 1f),
            strokeWidthPx = 3.5f,
            shadowColor = Color4f(0.2f, 0f, 0f, 0.5f),
            shadowOffset = Vec2(4f, -6f),
            shadowBlurPx = 8f,
            backgroundColor = Color4f(0f, 0f, 0f, 0.75f),
            backgroundPaddingPx = 20f,
            backgroundCornerRadiusPx = 16f,
            rangeMode = TextRangeMode.WORD,
            rangeStart = 0.2f,
            rangeEnd = 0.8f,
        )

    @Test
    fun `round trips all 21 fields including delimiters in text`() {
        val src = richSource()
        val decoded = TextClipHelper.decodeTextSourceFromInputs(TextClipHelper.encodeTextSourceToInputs(src))
        assertEquals(src, decoded)
    }

    @Test
    fun `corrupted encoded values normalize without throwing`() {
        // Hand-corrupt: NaN font size, negative stroke, inverted range, NaN color.
        val good = TextClipHelper.encodeTextSourceToInputs(richSource())
        val encoded = good.getValue("textSource").value
        val parts = encoded.split("|").toMutableList()
        parts[4] = "NaN" // fontSizeSp
        parts[9] = "-2.0" // lineHeightMultiplier
        parts[8] = "NaN" // letterSpacingEm
        parts[10] = "NaN,0,0,1" // fillColor
        parts[12] = "-5" // strokeWidthPx
        parts[13] = "0,0,Infinity,1" // shadowColor
        parts[14] = "NaN,3" // shadowOffset
        parts[15] = "-1" // shadowBlurPx
        parts[16] = "0,0,NaN,1" // backgroundColor
        parts[17] = "-3" // bg padding
        parts[18] = "-9" // bg radius
        parts[20] = "0.9" // rangeStart
        parts[21] = "0.1" // rangeEnd (inverted)
        val corrupt = mapOf("textSource" to NodeInput.Literal(parts.joinToString("|")))
        val decoded = TextClipHelper.decodeTextSourceFromInputs(corrupt)
        assertEquals(48f, decoded.fontSizeSp)
        assertEquals(1.2f, decoded.lineHeightMultiplier)
        assertEquals(0f, decoded.letterSpacingEm)
        assertEquals(Color4f.WHITE, decoded.fillColor)
        assertEquals(0f, decoded.strokeWidthPx)
        assertEquals(Color4f(0f, 0f, 0f, 0.65f), decoded.shadowColor)
        assertEquals(Vec2.ZERO, decoded.shadowOffset)
        assertEquals(0f, decoded.shadowBlurPx)
        assertEquals(null, decoded.backgroundColor)
        assertEquals(12f, decoded.backgroundPaddingPx)
        assertEquals(8f, decoded.backgroundCornerRadiusPx)
        assertEquals(0.9f, decoded.rangeStart)
        assertEquals(0.9f, decoded.rangeEnd)
        assertTrue(decoded.rangeStart <= decoded.rangeEnd)
    }

    @Test
    fun `decode falls back to text literal when textSource missing`() {
        val decoded = TextClipHelper.decodeTextSourceFromInputs(mapOf("text" to NodeInput.Literal("Legacy")))
        assertEquals("Legacy", decoded.text)
        assertEquals(48f, decoded.fontSizeSp)
    }

    @Test
    fun `createTextClip always lands on overlay track above V1`() {
        val (updated, clipId) = TextClipHelper.createTextClip(sampleState(), playheadUs = 1_000_000L, text = "Title")
        val comp = updated.activeComposition()
        val clip = comp.clips.getValue(clipId)
        assertEquals("V2", clip.trackId)
        assertEquals(1_000_000L, clip.timelineInUs)
        assertEquals(4_000_000L, clip.timelineOutUs)
        val payload = clip.payload as TextClipPayload
        assertEquals("Title", payload.textSource.text)
        assertEquals(64f, payload.textSource.fontSizeSp)
        val textNode =
            clip.nodeGraph.nodes.values
                .first { it.schemaId == "kinetix.text2d" }
        assertEquals(payload.textSource, TextClipHelper.decodeTextSourceFromInputs(textNode.inputs))
    }

    @Test
    fun `createTextClip reuses free upper track and adds another on collision`() {
        val (s1, _) = TextClipHelper.createTextClip(sampleState(), playheadUs = 0L)
        val (s2, id2) = TextClipHelper.createTextClip(s1, playheadUs = 500_000L)
        val clip2 = s2.activeComposition().clips.getValue(id2)
        assertEquals("V3", clip2.trackId)
        val (s3, id3) = TextClipHelper.createTextClip(s2, playheadUs = 20_000_000L)
        assertEquals(
            "V2",
            s3
                .activeComposition()
                .clips
                .getValue(id3)
                .trackId,
        )
    }

    @Test
    fun `createTextClip clamps negative playhead and duration`() {
        val (updated, clipId) = TextClipHelper.createTextClip(sampleState(), playheadUs = -5L, durationUs = 0L)
        val clip = updated.activeComposition().clips.getValue(clipId)
        assertEquals(0L, clip.timelineInUs)
        assertEquals(1L, clip.timelineOutUs)
    }

    @Test
    fun `updateTextSource syncs payload and node inputs atomically`() {
        val (s1, clipId) = TextClipHelper.createTextClip(sampleState(), playheadUs = 0L, text = "Before")
        val s2 =
            TextClipHelper.updateTextSource(s1, clipId) {
                it.copy(text = "After", rangeMode = TextRangeMode.LINE, fontSizeSp = 96f)
            }
        val clip = s2.activeComposition().clips.getValue(clipId)
        val payload = clip.payload as TextClipPayload
        assertEquals("After", payload.textSource.text)
        assertEquals(TextRangeMode.LINE, payload.textSource.rangeMode)
        val textNode =
            clip.nodeGraph.nodes.values
                .first { it.schemaId == "kinetix.text2d" }
        assertNotNull(textNode.inputs["clipSource"])
        assertEquals(payload.textSource, TextClipHelper.decodeTextSourceFromInputs(textNode.inputs))
        assertEquals("After", (textNode.inputs["text"] as NodeInput.Literal).value)
    }
}
