/*
 * Kinetix3D Studio — :ui-studio
 * Pure-JVM tests for Phase 7A 9:16 creator safe-zone math (no Compose runtime).
 */

package com.kinetix3d.ui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SafeZoneMathTest {
    private fun assertF(
        expected: Float,
        actual: Float,
        tol: Float = 1e-4f,
        message: String = "",
    ) {
        assertTrue(abs(expected - actual) <= tol, "$message expected=$expected actual=$actual")
    }

    private fun assertValidRect(
        r: NormalizedRect,
        name: String,
    ) {
        assertTrue(r.left in 0f..1f, "$name left in 0..1 (${r.left})")
        assertTrue(r.top in 0f..1f, "$name top in 0..1 (${r.top})")
        assertTrue(r.right in 0f..1f, "$name right in 0..1 (${r.right})")
        assertTrue(r.bottom in 0f..1f, "$name bottom in 0..1 (${r.bottom})")
        assertTrue(r.left < r.right, "$name left < right")
        assertTrue(r.top < r.bottom, "$name top < bottom")
        assertTrue(r.width >= 0f, "$name width non-negative")
        assertTrue(r.height >= 0f, "$name height non-negative")
    }

    @Test
    fun `OFF returns null`() {
        assertNull(SafeZoneMath.specFor(SafeZonePreset.OFF))
    }

    @Test
    fun `REELS_TIKTOK_9_16 exact normalized bounds + blocked rects`() {
        val spec = assertNotNull(SafeZoneMath.specFor(SafeZonePreset.REELS_TIKTOK_9_16))
        assertEquals(SafeZonePreset.REELS_TIKTOK_9_16, spec.preset)
        val p = spec.primarySafeRect
        assertEquals(NormalizedRect(left = 0.06f, top = 0.14f, right = 0.84f, bottom = 0.78f), p)
        assertF(0.06f, p.left)
        assertF(0.14f, p.top)
        assertF(0.84f, p.right)
        assertF(0.78f, p.bottom)
        assertValidRect(p, "reels.primary")
        // protects top header 14%, right rail 16%, bottom 22%, left margin 6%.
        assertF(0.14f, p.top, message = "top header 14%")
        assertF(0.16f, 1.0f - p.right, message = "right action rail 16%")
        assertF(0.22f, 1.0f - p.bottom, message = "bottom caption/CTA 22%")
        assertF(0.06f, p.left, message = "left margin 6%")
        assertNotNull(spec.bottomBlockedRect, "reels bottomBlockedRect")
        assertNotNull(spec.rightBlockedRect, "reels rightBlockedRect")
        assertValidRect(spec.bottomBlockedRect, "reels.bottomBlocked")
        assertValidRect(spec.rightBlockedRect, "reels.rightBlocked")
    }

    @Test
    fun `SHORTS_9_16 exact normalized bounds + blocked rects`() {
        val spec = assertNotNull(SafeZoneMath.specFor(SafeZonePreset.SHORTS_9_16))
        val p = spec.primarySafeRect
        assertEquals(NormalizedRect(left = 0.05f, top = 0.12f, right = 0.85f, bottom = 0.80f), p)
        assertF(0.05f, p.left)
        assertF(0.12f, p.top)
        assertF(0.85f, p.right)
        assertF(0.80f, p.bottom)
        assertValidRect(p, "shorts.primary")
        // protects top 12%, right rail 15%, bottom 20%, left 5%.
        assertF(0.12f, p.top)
        assertF(0.15f, 1.0f - p.right)
        assertF(0.20f, 1.0f - p.bottom)
        assertF(0.05f, p.left)
        assertNotNull(spec.bottomBlockedRect)
        assertNotNull(spec.rightBlockedRect)
        assertValidRect(spec.bottomBlockedRect, "shorts.bottomBlocked")
        assertValidRect(spec.rightBlockedRect, "shorts.rightBlocked")
    }

    @Test
    fun `TITLE_ACTION_16_9 action safe 90 + title safe 80 strictly inside`() {
        val spec = assertNotNull(SafeZoneMath.specFor(SafeZonePreset.TITLE_ACTION_16_9))
        val action = spec.primarySafeRect
        assertEquals(NormalizedRect(0.05f, 0.05f, 0.95f, 0.95f), action, "SMPTE Action Safe 90%")
        assertF(0.90f, action.width)
        assertF(0.90f, action.height)
        assertValidRect(action, "16:9.action")

        val title = assertNotNull(spec.secondaryRect, "Title Safe secondaryRect")
        assertEquals(NormalizedRect(0.10f, 0.10f, 0.90f, 0.90f), title, "Title Safe 80%")
        assertF(0.80f, title.width)
        assertF(0.80f, title.height)
        assertValidRect(title, "16:9.title")

        // Title Safe strictly inside Action Safe.
        assertTrue(title.left > action.left, "title.left > action.left")
        assertTrue(title.top > action.top, "title.top > action.top")
        assertTrue(title.right < action.right, "title.right < action.right")
        assertTrue(title.bottom < action.bottom, "title.bottom < action.bottom")
    }

    @Test
    fun `nextPreset completes full 4-state cycle back to OFF`() {
        val start = SafeZonePreset.OFF
        var cur = start
        val visited = ArrayList<SafeZonePreset>()
        repeat(4) {
            cur = SafeZoneMath.nextPreset(cur)
            visited.add(cur)
        }
        assertEquals(SafeZonePreset.REELS_TIKTOK_9_16, visited[0])
        assertEquals(SafeZonePreset.SHORTS_9_16, visited[1])
        assertEquals(SafeZonePreset.TITLE_ACTION_16_9, visited[2])
        assertEquals(SafeZonePreset.OFF, visited[3], "4-state cycle back to OFF")
        assertEquals(
            setOf(
                SafeZonePreset.OFF,
                SafeZonePreset.REELS_TIKTOK_9_16,
                SafeZonePreset.SHORTS_9_16,
                SafeZonePreset.TITLE_ACTION_16_9,
            ),
            visited.toSet(),
        )
    }

    @Test
    fun `preset labels match spec`() {
        assertEquals("Safe Off", SafeZonePreset.OFF.label)
        assertEquals("9:16 Reels", SafeZonePreset.REELS_TIKTOK_9_16.label)
        assertEquals("9:16 Shorts", SafeZonePreset.SHORTS_9_16.label)
        assertEquals("16:9 Safe", SafeZonePreset.TITLE_ACTION_16_9.label)
    }

    @Test
    fun `NormalizedRect width height coerce non-negative`() {
        val inverted = NormalizedRect(0.5f, 0.5f, 0.2f, 0.2f)
        assertEquals(0f, inverted.width)
        assertEquals(0f, inverted.height)
        val r = NormalizedRect(0.1f, 0.2f, 0.4f, 0.6f)
        assertF(0.3f, r.width)
        assertF(0.4f, r.height)
    }
}
