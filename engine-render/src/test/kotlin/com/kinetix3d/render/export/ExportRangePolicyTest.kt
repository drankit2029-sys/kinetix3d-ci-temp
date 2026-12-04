package com.kinetix3d.render.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ExportRangePolicyTest {
    @Test
    fun `ranged export uses effective range and zero based encoder pts`() {
        val durationUs = 2_000_000L
        assertEquals(2_000_000L, ExportRangePolicy.effectiveRangeUs(durationUs))
        assertEquals(60, ExportRangePolicy.frameCount(durationUs, 30.0))
        assertEquals(0L, ExportRangePolicy.relativePtsUs(0, 30.0))
        assertEquals(33_333L, ExportRangePolicy.relativePtsUs(1, 30.0))
        assertEquals(5_000_000L, ExportRangePolicy.sourcePtsUs(5_000_000L, 0, 30.0))
        assertEquals(5_033_333L, ExportRangePolicy.sourcePtsUs(5_000_000L, 1, 30.0))
        assertEquals(0L, ExportRangePolicy.encoderPtsNs(0, 30.0))
        assertEquals(33_333_000L, ExportRangePolicy.encoderPtsNs(1, 30.0))
    }

    @Test
    fun `export source guard rejects proxy paths`() {
        ExportSourceGuard.validate("/sdcard/DCIM/original.mp4", null)
        ExportSourceGuard.validate("/sdcard/DCIM/original.mp4", "/sdcard/DCIM/overlay.mp4")
        assertFailsWith<IllegalArgumentException> {
            ExportSourceGuard.validate("/cache/proxies/foo_720p_30fps.mp4", null)
        }
        assertFailsWith<IllegalArgumentException> {
            ExportSourceGuard.validate("/sdcard/DCIM/original.mp4", "/cache/proxies/foo_720p_30fps.mp4")
        }
    }
}
