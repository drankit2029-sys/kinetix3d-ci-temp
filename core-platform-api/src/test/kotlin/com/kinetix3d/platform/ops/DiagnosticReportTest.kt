package com.kinetix3d.platform.ops

import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.DirtyRenderLock
import com.kinetix3d.model.GpuCodecQuirks
import com.kinetix3d.model.RemoteKillSwitchConfig
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticReportTest {
    // ---- ring buffer -----------------------------------------------------

    @Test
    fun ringBufferEvictsOldestEntriesAtCapacity() {
        var tick = 0L
        val buffer = DiagnosticRingBuffer(clock = { tick++ })
        repeat(DiagnosticRingBuffer.MAX_ENTRIES + 50) { index ->
            buffer.record("tag$index", "D", "message $index")
        }
        val snapshot = buffer.snapshot()
        assertEquals(DiagnosticRingBuffer.MAX_ENTRIES, snapshot.size)
        assertEquals("tag50", snapshot.first().tag)
        assertEquals("tag249", snapshot.last().tag)
        assertTrue(snapshot.zipWithNext().all { (a, b) -> a.epochMs <= b.epochMs })
    }

    // ---- PII redactor ----------------------------------------------------

    @Test
    fun redactorScrubsPathsAndMediaFilenames() {
        val input =
            "export /storage/emulated/0/Movies/Kinetix3D/clip.mp4 then " +
                "/sdcard/Download/project.kproj and /data/user/0/com.kinetix3d.studio/files/x.zip " +
                "plus /mnt/media_rw/abc and content://media/external/video/42 and file:///tmp/a.png " +
                "and bare fixture_4k60_cfr.mp4"
        val redacted = DiagnosticPiiRedactor.redact(input)
        assertFalse(redacted.contains("/storage/"))
        assertFalse(redacted.contains("/sdcard/"))
        assertFalse(redacted.contains("/data/"))
        assertFalse(redacted.contains("/mnt/"))
        assertFalse(redacted.contains("content://"))
        assertFalse(redacted.contains("file://"))
        assertFalse(redacted.contains("fixture_4k60_cfr.mp4"))
        assertTrue(redacted.contains("<REDACTED_PATH>"))
    }

    @Test
    fun redactorScrubsEmailsAndIpv4() {
        val redacted = DiagnosticPiiRedactor.redact("contact user@example.com from 192.168.1.42")
        assertFalse(redacted.contains("user@example.com"))
        assertFalse(redacted.contains("192.168.1.42"))
        assertTrue(redacted.contains("<REDACTED_EMAIL>"))
        assertTrue(redacted.contains("<REDACTED_IP>"))
    }

    @Test
    fun redactorScrubsBearerJwtAndHexTokens() {
        val hex = "0123456789abcdef0123456789abcdef"
        val input =
            "Authorization: Bearer abc123.def " +
                "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl " +
                "sha $hex"
        val redacted = DiagnosticPiiRedactor.redact(input)
        assertFalse(redacted.contains("abc123.def"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(redacted.contains(hex))
        assertTrue(redacted.contains("<REDACTED_TOKEN>"))
    }

    @Test
    fun redactorKeepsOrdinaryText() {
        val input = "Adreno (TM) 640 renderer, tier TIER_2, fps 60"
        assertEquals(input, DiagnosticPiiRedactor.redact(input))
    }

    // ---- report builder --------------------------------------------------

    @Test
    fun buildZipCreatesMissingParentsAndAllRedactedEntries() {
        val dir = Files.createTempDirectory("kinetix-diag").toFile()
        try {
            val output = File(dir, "exports/nested/kinetix-diag-123.zip")
            val events =
                listOf(
                    DiagnosticEvent(1_000L, "Export", "E", "failed for /storage/emulated/0/x.mp4"),
                    DiagnosticEvent(2_000L, "Auth", "W", "token Bearer abc123 leaked to a@b.com"),
                )
            val zip =
                DiagnosticReportBuilder.buildZip(
                    outputFile = output,
                    profile = DeviceCapabilityProfile.tier2Default(),
                    quirks = GpuCodecQuirks(forceHighpFragment = true, matchedRules = listOf("mali")),
                    remoteConfig = RemoteKillSwitchConfig(configVersion = 3, disableHdrToneMap = true),
                    renderGuard = DirtyRenderLock.Inspection(DirtyRenderLock.State.ACTIVE_RECORD, 7L, 99L),
                    events = events,
                    appVersionName = "1.0.0",
                    appVersionCode = 1,
                )
            assertTrue(zip.isFile)
            assertFalse(File(output.parentFile, "${output.name}.tmp").exists())

            ZipFile(zip).use { archive ->
                val names =
                    archive
                        .entries()
                        .toList()
                        .map { it.name }
                        .toSet()
                assertEquals(
                    setOf(
                        DiagnosticReportBuilder.ENTRY_DEVICE_PROFILE,
                        DiagnosticReportBuilder.ENTRY_QUIRKS,
                        DiagnosticReportBuilder.ENTRY_REMOTE_CONFIG,
                        DiagnosticReportBuilder.ENTRY_DIRTY_RENDER_LOCK,
                        DiagnosticReportBuilder.ENTRY_RING_BUFFER,
                    ),
                    names,
                )
                val allText =
                    names.joinToString("\n") { name ->
                        archive.getInputStream(archive.getEntry(name)).use { it.readBytes().toString(Charsets.UTF_8) }
                    }
                assertFalse(allText.contains("/storage/"))
                assertFalse(allText.contains("a@b.com"))
                assertFalse(allText.contains("Bearer abc123"))
                assertTrue(allText.contains("quirks.matchedRules=mali"))
                assertTrue(allText.contains("remote.configVersion=3"))
                assertTrue(allText.contains("lock.requiresRecovery=true"))
                assertTrue(allText.contains("<REDACTED_PATH>"))
                assertTrue(allText.contains("<REDACTED_EMAIL>"))
            }
            val leftovers =
                output.parentFile
                    ?.listFiles()
                    ?.filter { it.name.endsWith(".tmp") }
                    .orEmpty()
            assertTrue(leftovers.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun buildZipHandlesNullRenderGuardAndEmptyEvents() {
        val dir = Files.createTempDirectory("kinetix-diag-empty").toFile()
        try {
            val output = File(dir, "report.zip")
            DiagnosticReportBuilder.buildZip(
                outputFile = output,
                profile = DeviceCapabilityProfile.tier2Default(),
                quirks = GpuCodecQuirks(),
                remoteConfig = RemoteKillSwitchConfig.DEFAULT,
                renderGuard = null,
                events = emptyList(),
                appVersionName = "1.0.0",
                appVersionCode = 1,
            )
            ZipFile(output).use { archive ->
                val lockText =
                    archive
                        .getInputStream(archive.getEntry(DiagnosticReportBuilder.ENTRY_DIRTY_RENDER_LOCK))
                        .use { it.readBytes().toString(Charsets.UTF_8) }
                assertEquals("lock=none", lockText.trim())
                assertEquals(5, archive.size())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
