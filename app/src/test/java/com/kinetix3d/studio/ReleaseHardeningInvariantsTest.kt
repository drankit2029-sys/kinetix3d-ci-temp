package com.kinetix3d.studio

import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.model.KinetixOperatorCatalog
import com.kinetix3d.model.KinetixPlugin
import com.kinetix3d.model.MaxResFps
import com.kinetix3d.model.VideoMime
import com.kinetix3d.ui.ExportFormat
import com.kinetix3d.ui.RateControlMode
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.Test
import java.lang.annotation.RetentionPolicy
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TASK-011A release-hardening invariants: the R8 keep rules in app/proguard-rules.pro
 * and core-model's META-INF/proguard/core-model.pro only matter if these runtime
 * properties survive minification in spirit — ProtoBuf round-trips, enum valueOf
 * lookups, @KinetixPlugin reflection, and the pinned coreV100 catalog size.
 */
class ReleaseHardeningInvariantsTest {
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Test
    fun codecMatrixSerializerProtoBufRoundTrip() {
        // CodecMatrixSerializer is bound to DeviceCapabilityProfile.decodeMatrix /
        // encodeMatrix via @Serializable(with = CodecMatrixSerializer::class); ProtoBuf
        // encodes maps only as repeated message fields, so the round-trip goes through
        // the profile (the same shape core-model's ModelAndCatalogTest proves).
        val decodeMatrix: Map<VideoMime, MaxResFps> =
            mapOf(
                VideoMime.H264 to MaxResFps(width = 1920, height = 1080, fps = 60.0),
                VideoMime.HEVC to MaxResFps(width = 1920, height = 1080, fps = 30.0),
                VideoMime.VP9 to MaxResFps(width = 1920, height = 1080, fps = 30.0),
                VideoMime.AV1 to MaxResFps(width = 1280, height = 720, fps = 30.0),
            )
        val encodeMatrix: Map<VideoMime, MaxResFps> =
            mapOf(
                VideoMime.H264 to MaxResFps(width = 1920, height = 1080, fps = 30.0),
                VideoMime.HEVC to MaxResFps(width = 1920, height = 1080, fps = 30.0),
            )
        val profile =
            DeviceCapabilityProfile(
                tier = HardwareTier.TIER_2,
                maxHwDecoders = 2,
                supportsRgba16f = false,
                supportsAhbZeroCopy = false,
                maxTextureSize = 4096,
                safeVramBudgetMb = DeviceCapabilityProfile.TIER2_VRAM_BUDGET_MB,
                decodeMatrix = decodeMatrix,
                encodeMatrix = encodeMatrix,
            )
        val decoded =
            ProtoBuf.decodeFromByteArray(
                DeviceCapabilityProfile.serializer(),
                ProtoBuf.encodeToByteArray(DeviceCapabilityProfile.serializer(), profile),
            )
        assertEquals(decodeMatrix, decoded.decodeMatrix)
        assertEquals(encodeMatrix, decoded.encodeMatrix)
        assertEquals(profile, decoded)
    }

    @Test
    fun enumValueOfSurvivesForVideoMimeExportFormatAndRateControlMode() {
        for (entry in VideoMime.entries) {
            assertEquals(entry, VideoMime.valueOf(entry.name))
        }
        for (entry in ExportFormat.entries) {
            assertEquals(entry, ExportFormat.valueOf(entry.name))
        }
        for (entry in RateControlMode.entries) {
            assertEquals(entry, RateControlMode.valueOf(entry.name))
        }
    }

    @Test
    fun kinetixPluginIsRuntimeRetainedAnnotation() {
        assertTrue(KinetixPlugin::class.java.isAnnotation)
        assertEquals(
            RetentionPolicy.RUNTIME,
            KinetixPlugin::class.java.getAnnotation(java.lang.annotation.Retention::class.java)?.value,
        )
    }

    @Test
    fun coreV100CatalogSizeIsPinnedAt14() {
        assertEquals(14, KinetixOperatorCatalog.coreV100.size)
    }
}
