package com.kinetix3d.media

import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.VideoMime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProxyDecisionPolicyTest {
    private val profile =
        DeviceCapabilityProfile.tier2Default().copy(
            tier = HardwareTier.TIER_2,
            decodeMatrix =
                mapOf(VideoMime.H264 to com.kinetix3d.model.MaxResFps(1920, 1080, 30.0)),
        )

    @Test
    fun `vfr and oversize inputs trigger proxying`() {
        assertTrue(ProxyDecisionPolicy.shouldProxy(true, 1280, 720, 30.0, VideoMime.H264, profile))
        assertTrue(ProxyDecisionPolicy.shouldProxy(false, 3840, 2160, 60.0, VideoMime.H264, profile))
        assertTrue(ProxyDecisionPolicy.shouldProxy(false, 1920, 1080, 60.0, VideoMime.H264, profile))
        assertFalse(ProxyDecisionPolicy.shouldProxy(false, 960, 540, 30.0, VideoMime.H264, profile))
        // 1080p over-proxying guard (spec)
        assertFalse(ProxyDecisionPolicy.shouldProxy(false, 1920, 1080, 30.0, VideoMime.H264, profile))
        assertFalse(ProxyDecisionPolicy.shouldProxy(false, 1080, 1920, 30.0, VideoMime.H264, profile))
    }

    @Test
    fun `target size preserves aspect and aligns to multiples of sixteen`() {
        assertEquals(1280 to 720, ProxyDecisionPolicy.targetSize(3840, 2160, HardwareTier.TIER_2))
        assertEquals(960 to 544, ProxyDecisionPolicy.targetSize(3840, 2160, HardwareTier.TIER_3))
        assertEquals(720 to 1280, ProxyDecisionPolicy.targetSize(2160, 3840, HardwareTier.TIER_2))
        assertEquals(16, ProxyDecisionPolicy.align(1))
    }

    @Test
    fun `bitrate and cache key follow fps height and fingerprint`() {
        assertEquals(4_000_000, ProxyDecisionPolicy.targetBitRate(30.0))
        assertEquals(6_000_000, ProxyDecisionPolicy.targetBitRate(60.0))
        assertEquals("fp1_720p_30fps", ProxyDecisionPolicy.cacheKey("fp1", 720, 30))
        assertEquals("unknown_540p_60fps", ProxyDecisionPolicy.cacheKey("", 540, 60))
    }

    @Test
    fun `export source ignores the proxy path`() {
        assertEquals(
            "/original/4k.mp4",
            ProxyDecisionPolicy.exportSource("/original/4k.mp4", "/proxy/540p.mp4"),
        )
        assertEquals(
            "/original/4k.mp4",
            ProxyDecisionPolicy.exportSource("/original/4k.mp4", null),
        )
    }

    @Test
    fun `cfr timestamps are strictly uniformly spaced`() {
        assertEquals(0L, ProxyDecisionPolicy.cfrTimestamp(0, 30))
        assertEquals(33_333L, ProxyDecisionPolicy.cfrTimestamp(1, 30))
        assertEquals(66_667L, ProxyDecisionPolicy.cfrTimestamp(2, 30))
        assertEquals(0L, ProxyDecisionPolicy.cfrTimestamp(0, 0))
        // 3000-frame zero-drift
        assertEquals(100_000_000L, ProxyDecisionPolicy.cfrTimestamp(3000, 30))
    }

    @Test
    fun `proxy path detection and export guard`() {
        assertTrue(ProxyDecisionPolicy.isProxyPath("/data/proxies/foo_720p_30fps.mp4"))
        assertTrue(ProxyDecisionPolicy.isProxyPath("/sdcard/foo_544p_30fps.mp4"))
        assertTrue(ProxyDecisionPolicy.isProxyPath("/sdcard/foo_960p_30fps.mp4"))
        assertTrue(ProxyDecisionPolicy.isProxyPath("/sdcard/foo_1280p_60fps.mp4"))
        assertFalse(ProxyDecisionPolicy.isProxyPath("/sdcard/DCIM/original.mp4"))
        ProxyDecisionPolicy.assertNotProxyPath("/sdcard/DCIM/original.mp4", "source")
        assertFailsWith<IllegalArgumentException> {
            ProxyDecisionPolicy.assertNotProxyPath("/data/proxies/foo_720p_30fps.mp4", "source")
        }
    }
}
