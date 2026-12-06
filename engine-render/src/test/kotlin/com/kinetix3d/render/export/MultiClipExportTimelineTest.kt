package com.kinetix3d.render.export

import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CutTransition
import com.kinetix3d.model.HandlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MultiClipExportTimelineTest {
    private fun clip(
        id: String,
        inUs: Long,
        outUs: Long,
        sourceIn: Long = 0L,
        sourceOut: Long = 0L,
        reversed: Boolean = false,
        hasAudio: Boolean = true,
    ) = ExportClipSource(
        clipId = id,
        sourcePath = "/sdcard/DCIM/original_$id.mp4",
        timelineInUs = inUs,
        timelineOutUs = outUs,
        sourceInUs = sourceIn,
        sourceOutUs = sourceOut,
        reversed = reversed,
        hasAudio = hasAudio,
    )

    @Test
    fun `window clips segments and keeps original-source resolution`() {
        val clips =
            listOf(
                clip("a", 0L, 2_000_000L).copy(sourceWidth = 3840, sourceHeight = 2160),
                clip("b", 2_000_000L, 4_000_000L).copy(sourceWidth = 1920, sourceHeight = 1080),
                clip("c", 10_000_000L, 12_000_000L),
            )
        val plan = MultiClipExportTimeline.plan(clips, startUs = 1_000_000L, rangeUs = 2_000_000L)

        assertEquals(1_000_000L, plan.startUs)
        assertEquals(2_000_000L, plan.rangeUs)
        // a overlaps [1s,2s], b overlaps [2s,3s], c is fully outside.
        assertEquals(listOf("a", "b"), plan.videoSegments.map { it.clipId })
        assertEquals(0L, plan.videoSegments[0].outputStartUs)
        assertEquals(1_000_000L, plan.videoSegments[0].outputEndUs)
        assertEquals(1_000_000L, plan.videoSegments[1].outputStartUs)
        assertEquals(2_000_000L, plan.videoSegments[1].outputEndUs)
        // Source positions follow the original timeline (no proxy dims).
        assertEquals(1_000_000L, plan.videoSegments[0].sourceStartUs)
        assertEquals(2_000_000L, plan.videoSegments[0].sourceEndUs)
        assertEquals(3840, plan.videoSegments[0].sourceWidth)
        assertEquals(2160, plan.videoSegments[0].sourceHeight)
        assertEquals(1920, plan.videoSegments[1].sourceWidth)
    }

    @Test
    fun `reversed clips walk the source range backwards`() {
        val clips = listOf(clip("r", 0L, 1_000_000L, sourceIn = 5_000_000L, sourceOut = 6_000_000L, reversed = true))
        val plan = MultiClipExportTimeline.plan(clips, startUs = 0L, rangeUs = 1_000_000L)
        val seg = plan.videoSegments.single()
        assertEquals(6_000_000L, seg.sourceStartUs)
        assertEquals(5_000_000L, seg.sourceEndUs)
        // At the start of the segment the source is at its end.
        assertEquals(6_000_000L, MultiClipExportTimeline.sourcePtsUsAt(seg, 0L))
        // Halfway -> middle.
        assertEquals(5_500_000L, MultiClipExportTimeline.sourcePtsUsAt(seg, 500_000L))
        // At the end -> source in.
        assertEquals(5_000_000L, MultiClipExportTimeline.sourcePtsUsAt(seg, 1_000_000L))
    }

    @Test
    fun `source pts is linear within the segment`() {
        val clips = listOf(clip("a", 0L, 4_000_000L))
        val plan = MultiClipExportTimeline.plan(clips, startUs = 0L, rangeUs = 4_000_000L)
        val seg = plan.videoSegments.single()
        assertEquals(0L, MultiClipExportTimeline.sourcePtsUsAt(seg, 0L))
        assertEquals(1_000_000L, MultiClipExportTimeline.sourcePtsUsAt(seg, 1_000_000L))
        assertEquals(2_500_000L, MultiClipExportTimeline.sourcePtsUsAt(seg, 2_500_000L))
        assertEquals(4_000_000L, MultiClipExportTimeline.sourcePtsUsAt(seg, 4_000_000L))
    }

    @Test
    fun `cut transitions produce window-clipped overlaps`() {
        val clips = listOf(clip("a", 0L, 2_000_000L), clip("b", 2_000_000L, 4_000_000L))
        val transition =
            CutTransition(
                transitionId = "t1",
                outgoingClipId = "a",
                incomingClipId = "b",
                durationUs = 500_000L,
                alignment = 0.5f,
                handlePolicy = HandlePolicy.SYNTHESIZE_OPTICAL_FLOW,
            )
        val plan = MultiClipExportTimeline.plan(clips, listOf(transition), startUs = 1_800_000L, rangeUs = 400_000L)
        val overlap = plan.transitions.single()
        assertEquals("t1", overlap.transitionId)
        assertEquals(2_000_000L, overlap.cutUs)
        // Overlap [1.75s, 2.25s] clipped to window [1.8s, 2.2s].
        assertEquals(1_800_000L, overlap.timelineStartUs)
        assertEquals(2_200_000L, overlap.timelineEndUs)
        assertEquals(0L, overlap.outputStartUs)
        assertEquals(400_000L, overlap.outputEndUs)
        assertEquals(HandlePolicy.SYNTHESIZE_OPTICAL_FLOW, overlap.handlePolicy)
    }

    @Test
    fun `transitions outside the window are dropped`() {
        val clips = listOf(clip("a", 0L, 2_000_000L), clip("b", 2_000_000L, 4_000_000L))
        val transition = CutTransition("t1", "a", "b", durationUs = 200_000L)
        val plan = MultiClipExportTimeline.plan(clips, listOf(transition), startUs = 3_000_000L, rangeUs = 500_000L)
        assertTrue(plan.transitions.isEmpty())
    }

    @Test
    fun `audio-sync segments come from the 6A mixer plan`() {
        val clips = listOf(clip("a", 0L, 2_000_000L), clip("mute", 2_000_000L, 3_000_000L, hasAudio = false))
        val plan = MultiClipExportTimeline.plan(clips, startUs = 500_000L, rangeUs = 1_500_000L)
        val audio = plan.audioSegments
        assertEquals(1, audio.size, "muted clip contributes no audio segment")
        assertEquals("a", audio[0].clipId)
        assertEquals(0L, audio[0].outputStartUs)
        assertEquals(1_500_000L, audio[0].outputEndUs)
        assertEquals(500_000L, audio[0].sourceStartUs)
    }

    @Test
    fun `proxy paths are rejected for video and audio`() {
        val proxy = clip("p", 0L, 1_000_000L).copy(sourcePath = "/cache/proxies/p_540p_30fps.mp4")
        assertFailsWith<IllegalArgumentException> {
            MultiClipExportTimeline.plan(listOf(proxy), startUs = 0L, rangeUs = 1_000_000L)
        }
    }

    @Test
    fun `active segments at a frame include both sides of a transition overlap`() {
        val clips = listOf(clip("a", 0L, 2_000_000L), clip("b", 2_000_000L, 4_000_000L))
        val transition = CutTransition("t1", "a", "b", durationUs = 400_000L)
        val plan = MultiClipExportTimeline.plan(clips, listOf(transition), startUs = 0L, rangeUs = 4_000_000L)
        val active = MultiClipExportTimeline.activeSegmentsAt(plan, 2_000_000L)
        assertEquals(setOf("a", "b"), active.map { it.clipId }.toSet())
        val single = MultiClipExportTimeline.activeSegmentsAt(plan, 500_000L)
        assertEquals(listOf("a"), single.map { it.clipId })
    }

    @Test
    fun `empty or zero range yields an empty plan`() {
        val clips = listOf(clip("a", 0L, 1_000_000L))
        val plan = MultiClipExportTimeline.plan(clips, startUs = 0L, rangeUs = 0L)
        assertTrue(plan.videoSegments.isEmpty())
        assertTrue(plan.audioSegments.isEmpty())
    }

    @Test
    fun `comp settings are irrelevant to the pure timeline but source dims are preserved`() {
        // Guards against accidental proxy-dimension substitution.
        val comp = CompSettings(width = 1920, height = 1080, fps = 30.0)
        assertEquals(1920, comp.width)
        val seg =
            MultiClipExportTimeline
                .plan(
                    listOf(clip("a", 0L, 1_000_000L).copy(sourceWidth = 7680, sourceHeight = 4320)),
                    startUs = 0L,
                    rangeUs = 1_000_000L,
                ).videoSegments
                .single()
        assertEquals(7680, seg.sourceWidth)
        assertEquals(4320, seg.sourceHeight)
    }
}
