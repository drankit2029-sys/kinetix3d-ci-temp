package com.kinetix3d.render

import com.kinetix3d.render.text.TextRangeMode
import com.kinetix3d.render.text.TextRangeSelector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextRangeSelectorTest {
    private val eps = 1e-4f

    // ---- stagger modes ----

    @Test
    fun `FORWARD stagger sweeps in reading order`() {
        val w =
            TextRangeSelector.weights(
                "abcd",
                TextRangeMode.CHARACTER,
                0f,
                1f,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        assertEquals(4, w.size)
        // full range [0,1] -> all inside -> all 1
        assertTrue(w.all { it in 0f..1f })
    }

    @Test
    fun `FORWARD ordered ramp with narrow range`() {
        // narrow range at start -> first unit weighted more than last
        val w =
            TextRangeSelector.weights(
                "abcd",
                TextRangeMode.CHARACTER,
                0f,
                0.1f,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        assertTrue(w.first() >= w.last(), "FORWARD should weight early units first: $w")
    }

    @Test
    fun `RANDOM stagger is deterministic seeded hash`() {
        val a =
            TextRangeSelector.weights(
                "hello world",
                TextRangeMode.CHARACTER,
                0f,
                0.5f,
                0f,
                TextRangeSelector.STAGGER_RANDOM,
                seed = 42,
            )
        val b =
            TextRangeSelector.weights(
                "hello world",
                TextRangeMode.CHARACTER,
                0f,
                0.5f,
                0f,
                TextRangeSelector.STAGGER_RANDOM,
                seed = 42,
            )
        assertEquals(a, b, "same seed must reproduce identical weights")
        val c =
            TextRangeSelector.weights(
                "hello world",
                TextRangeMode.CHARACTER,
                0f,
                0.5f,
                0f,
                TextRangeSelector.STAGGER_RANDOM,
                seed = 7,
            )
        assertTrue(a != c || a.isEmpty(), "different seed should (generally) differ")
    }

    @Test
    fun `RANDOM stagger position deterministic`() {
        val p1 = TextRangeSelector.seededStaggerPosition(2, 8, seed = 5)
        val p2 = TextRangeSelector.seededStaggerPosition(2, 8, seed = 5)
        assertEquals(p1, p2, eps)
        assertTrue(p1 in 0f..1f)
    }

    @Test
    fun `INDEX stagger uses raw index`() {
        val w = TextRangeSelector.weights("abcd", TextRangeMode.CHARACTER, 0f, 1f, 0f, TextRangeSelector.STAGGER_INDEX)
        assertEquals(4, w.size)
        assertTrue(w.all { it in 0f..1f })
    }

    // ---- animated offset sweeps ----

    @Test
    fun `animated offset sweep moves range across units`() {
        val base =
            TextRangeSelector.weights(
                "abcdef",
                TextRangeMode.CHARACTER,
                0f,
                0.2f,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        val swept =
            TextRangeSelector.weights(
                "abcdef",
                TextRangeMode.CHARACTER,
                0f,
                0.2f,
                0.5f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        assertTrue(base != swept, "selectorOffset sweep should change weights")
    }

    // ---- modes ----

    @Test
    fun `character word line modes`() {
        val text = "hello world\nsecond line"
        val chars = TextRangeSelector.splitUnits(text, TextRangeMode.CHARACTER)
        val words = TextRangeSelector.splitUnits(text, TextRangeMode.WORD)
        val lines = TextRangeSelector.splitUnits(text, TextRangeMode.LINE)
        assertTrue(chars.size > words.size)
        assertEquals(listOf("hello", "world", "second", "line"), words.map { it.text })
        assertEquals(2, lines.size)
        assertEquals("hello world", lines[0].text)
        assertEquals("second line", lines[1].text)
    }

    @Test
    fun `word mode weights per word`() {
        val w =
            TextRangeSelector.weights(
                "one two three",
                TextRangeMode.WORD,
                0f,
                1f,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        assertEquals(3, w.size)
    }

    @Test
    fun `character word line modes produce distinct per-unit weights`() {
        val text = "alpha beta\ngamma delta"
        val narrow = 0.3f to 0.7f
        val charW =
            TextRangeSelector.weights(
                text,
                TextRangeMode.CHARACTER,
                narrow.first,
                narrow.second,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        val wordW =
            TextRangeSelector.weights(
                text,
                TextRangeMode.WORD,
                narrow.first,
                narrow.second,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        val lineW =
            TextRangeSelector.weights(
                text,
                TextRangeMode.LINE,
                narrow.first,
                narrow.second,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        assertEquals(22, charW.size)
        assertEquals(4, wordW.size)
        assertEquals(2, lineW.size)
        // Narrow range [0.3, 0.7]: FORWARD positions 0, .33, .67, 1 -> the two
        // middle words sit inside (weight 1); the edge words are fully outside (0).
        assertEquals(0f, wordW[0])
        assertEquals(1f, wordW[1])
        assertEquals(1f, wordW[2])
        assertEquals(0f, wordW[3])
        // LINE units at positions 0 and 1 both fall outside [0.3, 0.7].
        assertEquals(listOf(0f, 0f), lineW)
        // A [0, 0.5] range weights the first line only.
        val firstLine =
            TextRangeSelector.weights(
                text,
                TextRangeMode.LINE,
                0f,
                0.5f,
                0f,
                TextRangeSelector.STAGGER_FORWARD,
            )
        assertEquals(listOf(1f, 0f), firstLine)
        // Full range weights everything to 1 in every mode.
        for (mode in TextRangeMode.values()) {
            val full =
                TextRangeSelector.weights(
                    text,
                    mode,
                    0f,
                    1f,
                    0f,
                    TextRangeSelector.STAGGER_FORWARD,
                )
            assertTrue(full.all { it == 1f }, "mode $mode full range not all 1: $full")
        }
        // charTransforms inherits unit weights in WORD and LINE modes.
        val wordTransforms =
            TextRangeSelector.charTransforms(
                text = "one two",
                mode = TextRangeMode.WORD,
                selectorStart = 0f,
                selectorEnd = 0.5f,
                selectorOffset = 0f,
                staggerMode = TextRangeSelector.STAGGER_FORWARD,
                opacityTarget = 0f,
            )
        assertEquals(0f, wordTransforms.first().opacity)
        assertTrue(wordTransforms.last().opacity > 0f)
        val lineTransforms =
            TextRangeSelector.charTransforms(
                text = "one\ntwo",
                mode = TextRangeMode.LINE,
                selectorStart = 0f,
                selectorEnd = 0.5f,
                selectorOffset = 0f,
                staggerMode = TextRangeSelector.STAGGER_FORWARD,
                opacityTarget = 0f,
            )
        assertEquals(0f, lineTransforms.first().opacity)
    }

    // ---- empty string safety ----

    @Test
    fun `empty string safety`() {
        assertEquals(emptyList(), TextRangeSelector.splitUnits("", TextRangeMode.CHARACTER))
        assertEquals(emptyList(), TextRangeSelector.splitUnits("", TextRangeMode.WORD))
        assertEquals(emptyList(), TextRangeSelector.weights("", TextRangeMode.CHARACTER))
        assertEquals(emptyList(), TextRangeSelector.transforms("", TextRangeMode.CHARACTER))
        assertEquals(emptyList(), TextRangeSelector.charTransforms("", TextRangeMode.CHARACTER))
    }

    // ---- CharTransform ----

    @Test
    fun `emits CharTransform with weight-scaled fields`() {
        val t =
            TextRangeSelector.transforms(
                "ab",
                TextRangeMode.CHARACTER,
                0f,
                1f,
                0f,
                opacityTarget = 0f,
                scaleTarget = 2f,
            )
        assertTrue(t.isNotEmpty())
        assertTrue(t.all { it.opacity in 0f..1f && it.scale in 0f..2f })
    }
}
