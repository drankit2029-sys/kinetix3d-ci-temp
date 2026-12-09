package com.kinetix3d.ui

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimelineGeometryHitTest {
    private fun projectWithClip(durationUs: Long): TimelineProjectUi =
        TimelineProjectUi(
            name = "Test",
            durationUs = 10_000_000L,
            tracks =
                listOf(
                    TimelineTrackUi(
                        "V1",
                        "VIDEO",
                        listOf(TimelineClipUi("clip", "Clip", 0L, durationUs, Color.Blue)),
                    ),
                ),
        )

    @Test
    fun trimEdgeHitTargetIs48dp() {
        assertEquals(48f, TRIM_EDGE_HIT_DP)
    }

    @Test
    fun wideClipEdgeHitsSucceedUpTo48Px() {
        // Clip spans 0..300px on a 1000px-wide 10s timeline (0..3s).
        val project = projectWithClip(3_000_000L)
        val start =
            hitTestClipEdge(
                x = 48f,
                y = 10f,
                project = project,
                widthPx = 1000f,
                rulerPx = 0f,
                trackPx = 44f,
                durationUs = 10_000_000L,
                edgeHitPx = 48f,
            )
        assertEquals(ClipEdge.START, start?.edge)
        val end =
            hitTestClipEdge(
                x = 252f,
                y = 10f,
                project = project,
                widthPx = 1000f,
                rulerPx = 0f,
                trackPx = 44f,
                durationUs = 10_000_000L,
                edgeHitPx = 48f,
            )
        assertEquals(ClipEdge.END, end?.edge)
    }

    @Test
    fun shortClipEdgeHitCapsAt35PercentPreservingBody() {
        // Clip spans 0..60px; effective hit caps at 60*0.35=21px.
        val project = projectWithClip(600_000L)
        assertNull(
            hitTestClipEdge(
                x = 30f,
                y = 10f,
                project = project,
                widthPx = 1000f,
                rulerPx = 0f,
                trackPx = 44f,
                durationUs = 10_000_000L,
                edgeHitPx = 48f,
            ),
        )
        assertEquals(
            ClipEdge.START,
            hitTestClipEdge(
                x = 10f,
                y = 10f,
                project = project,
                widthPx = 1000f,
                rulerPx = 0f,
                trackPx = 44f,
                durationUs = 10_000_000L,
                edgeHitPx = 48f,
            )?.edge,
        )
        assertEquals(
            ClipEdge.END,
            hitTestClipEdge(
                x = 50f,
                y = 10f,
                project = project,
                widthPx = 1000f,
                rulerPx = 0f,
                trackPx = 44f,
                durationUs = 10_000_000L,
                edgeHitPx = 48f,
            )?.edge,
        )
    }

    @Test
    fun frameDurationUsExactValues() {
        assertEquals(41_666L, frameDurationUs(24.0))
        assertEquals(33_333L, frameDurationUs(30.0))
        assertEquals(16_666L, frameDurationUs(60.0))
        assertEquals(1_000_000L, frameDurationUs(0.0))
        assertEquals(1_000_000L, frameDurationUs(Double.NaN))
    }
}
