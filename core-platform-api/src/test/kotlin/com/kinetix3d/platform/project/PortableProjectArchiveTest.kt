package com.kinetix3d.platform.project

import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.ProjectState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortableProjectArchiveTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun tempDir(prefix: String = "kproj-zip-test"): File = Files.createTempDirectory(prefix).toFile()

    private fun baseState(): ProjectState {
        val comp =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips = persistentMapOf(),
                tracks = persistentListOf(),
            )
        return ProjectState(
            projectId = "proj-\"quoted\"\\back\nnewline",
            settings = settings,
            compositions = persistentMapOf("main" to comp),
            activeCompId = "main",
            mediaPool = persistentMapOf(),
        )
    }

    private fun withMedia(
        state: ProjectState,
        descriptor: MediaAssetDescriptor,
    ): ProjectState = state.copy(mediaPool = state.mediaPool.putting(descriptor.assetId, descriptor))

    // ---- round trip ---------------------------------------------------------

    @Test
    fun `round trip exportArchive importArchive rebinds media and clears proxyUri`() {
        val dir = tempDir()
        try {
            val src = File(dir, "src clip.MP4")
            val mediaBytes = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 42, -1)
            src.writeBytes(mediaBytes)

            val descriptor =
                MediaAssetDescriptor(
                    assetId = "asset.1",
                    uri = "content://original/device/path",
                    mimeType = "video/mp4",
                    sizeBytes = mediaBytes.size.toLong(),
                    kind = AssetKind.VIDEO,
                    proxyUri = "file:///stale/proxy.mp4",
                )
            val state = withMedia(baseState(), descriptor)

            val out = File(dir, "project.kproj.zip")
            val exported =
                PortableProjectArchive.exportArchive(
                    projectState = state,
                    mediaFilesByAssetId = mapOf("asset.1" to src),
                    outputZip = out,
                )
            assertTrue(out.isFile)
            assertEquals(1, exported.assetCount)
            assertFalse(File(out.path + ".tmp").exists())

            // entry layout check
            val names = mutableListOf<String>()
            ZipInputStream(out.inputStream().buffered()).use { zis ->
                while (true) {
                    val e = zis.nextEntry ?: break
                    names.add(e.name)
                    zis.closeEntry()
                }
            }
            assertContains(names, PortableProjectArchive.MANIFEST_ENTRY)
            assertContains(names, PortableProjectArchive.PROJECT_ENTRY)
            assertContains(names, "media/asset.1.mp4") // lowercase ext

            // manifest sanity (pure-Kotlin JSON; verify escaping survives round trip fields)
            val manifest =
                ZipInputStream(out.inputStream().buffered()).use { zis ->
                    var text: String? = null
                    while (true) {
                        val e = zis.nextEntry ?: break
                        if (e.name == PortableProjectArchive.MANIFEST_ENTRY) {
                            text = zis.readBytes().toString(Charsets.UTF_8)
                        }
                        zis.closeEntry()
                    }
                    text
                }
            assertNotNull(manifest)
            assertContains(manifest, "\"schemaVersion\":1")
            assertContains(manifest, "\"assetCount\":1")
            assertContains(manifest, "\"includeMedia\":true")

            val target = File(dir, "imported")
            val imported = PortableProjectArchive.importArchive(out, target)

            // extracted media bytes match
            val extracted = imported.extractedMediaByAssetId["asset.1"]
            assertNotNull(extracted)
            assertTrue(extracted.isFile)
            assertTrue(mediaBytes.contentEquals(extracted.readBytes()), "extracted media bytes match")

            // mediaPool rebound
            val rebound = imported.projectState.mediaPool["asset.1"]
            assertNotNull(rebound)
            assertEquals(extracted.absolutePath, rebound.uri)
            assertNull(rebound.proxyUri, "stale proxyUri cleared to null")
            assertEquals(descriptor.assetId, rebound.assetId)
            assertEquals(descriptor.mimeType, rebound.mimeType)
            assertEquals(target, imported.targetProjectDir)
            // project.kproj extracted
            assertTrue(File(target, PortableProjectArchive.PROJECT_ENTRY).isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `includeMedia false exports only manifest json and project kproj`() {
        val dir = tempDir()
        try {
            val src = File(dir, "a.mp4").apply { writeBytes(ByteArray(64)) }
            val out = File(dir, "p.kproj.zip")
            val exported =
                PortableProjectArchive.exportArchive(
                    projectState = baseState(),
                    mediaFilesByAssetId = mapOf("a" to src),
                    outputZip = out,
                    includeMedia = false,
                )
            assertEquals(0, exported.assetCount)
            val names = mutableListOf<String>()
            ZipInputStream(out.inputStream().buffered()).use { zis ->
                while (true) {
                    val e = zis.nextEntry ?: break
                    names.add(e.name)
                    zis.closeEntry()
                }
            }
            assertEquals(
                listOf(PortableProjectArchive.MANIFEST_ENTRY, PortableProjectArchive.PROJECT_ENTRY).sorted(),
                names.sorted(),
            )
            assertEquals(2, names.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `projectId with JSON control chars escapes correctly in manifest`() {
        val dir = tempDir()
        try {
            val out = File(dir, "p.kproj.zip")
            PortableProjectArchive.exportArchive(baseState(), emptyMap(), out, includeMedia = false)
            val manifest =
                ZipInputStream(out.inputStream().buffered()).use { zis ->
                    var text = ""
                    while (true) {
                        val e = zis.nextEntry ?: break
                        if (e.name ==
                            PortableProjectArchive.MANIFEST_ENTRY
                        ) {
                            text = zis.readBytes().toString(Charsets.UTF_8)
                        }
                        zis.closeEntry()
                    }
                    text
                }
            // raw control chars / unescaped quotes must not appear; escaped sequences must
            assertFalse(manifest.contains("\n"))
            assertContains(manifest, "\\n")
            assertContains(manifest, "\\\"quoted\\\"")
            assertContains(manifest, "\\\\back")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `rejects blank NUL and path-separator assetIds`() {
        val dir = tempDir()
        try {
            val src = File(dir, "a.mp4").apply { writeBytes(ByteArray(4)) }
            val out = File(dir, "o.zip")
            for (bad in listOf("", "   ", "a\u0000b", "a/b", "a\\b", "a..b", "..", "a/../b")) {
                assertFailsWith<IllegalArgumentException>("assetId='$bad'") {
                    PortableProjectArchive.exportArchive(baseState(), mapOf(bad to src), out)
                }
            }
            // missing source rejected upfront
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.exportArchive(baseState(), mapOf("ok" to File(dir, "missing.mp4")), out)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- zip-slip -----------------------------------------------------------

    private fun craftZip(
        target: File,
        entries: List<Pair<String, ByteArray>>,
    ) {
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }

    @Test
    fun `rejects zip slip dot dot without writing outside target`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "evil.zip")
            val kproj =
                com.kinetix3d.model.ProjectFileCodec
                    .encode(baseState())
            craftZip(
                zip,
                listOf(
                    "project.kproj" to kproj,
                    "../evil.txt" to byteArrayOf(9),
                    "media/../../escape.mp4" to byteArrayOf(9),
                ),
            )
            val target = File(dir, "target")
            val outside = File(dir, "evil.txt")
            val escape = File(dir, "escape.mp4")
            assertFailsWith<SecurityException> { PortableProjectArchive.importArchive(zip, target) }
            assertFalse(outside.exists(), "nothing written outside target dir")
            assertFalse(escape.exists(), "nothing written outside target dir")
            assertFalse(File(dir.parentFile, "evil.txt").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `rejects absolute zip entry names`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "abs.zip")
            val kproj =
                com.kinetix3d.model.ProjectFileCodec
                    .encode(baseState())
            craftZip(zip, listOf("project.kproj" to kproj, "/etc/evil" to byteArrayOf(1)))
            assertFailsWith<SecurityException> { PortableProjectArchive.importArchive(zip, File(dir, "t")) }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- zip bomb -----------------------------------------------------------

    @Test
    fun `rejects zip bomb exceeding maxEntries`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "bomb-entries.zip")
            val entries = (0 until 10).map { "f$it.txt" to ByteArray(4) }
            craftZip(zip, entries)
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.importArchive(zip, File(dir, "t"), maxEntries = 4)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `rejects zip bomb exceeding maxUncompressedBytes mid stream`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "bomb-bytes.zip")
            craftZip(zip, listOf("big.bin" to ByteArray(100_000) { 7 }))
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.importArchive(zip, File(dir, "t"), maxUncompressedBytes = 1_000L)
            }
            // highly compressible stream still counts DECOMPRESSED bytes
            assertFalse(File(dir, "t/big.bin").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `rejects project kproj exceeding MAX_PROJECT_KPROJ_BYTES`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "huge-kproj.zip")
            // kproj padded far past 32MB ceiling; total stays under injected maxUncompressedBytes check order
            craftZip(
                zip,
                listOf(
                    "project.kproj" to ByteArray(PortableProjectArchive.MAX_PROJECT_KPROJ_BYTES.toInt() + 1024) { 0 },
                ),
            )
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.importArchive(zip, File(dir, "t"), maxUncompressedBytes = Long.MAX_VALUE)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- corrupt project ----------------------------------------------------

    @Test
    fun `rejects corrupt project kproj and cleans up partial extraction`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "corrupt.zip")
            val goodMedia = byteArrayOf(1, 2, 3, 4, 5)
            craftZip(
                zip,
                listOf(
                    "media/a.mp4" to goodMedia,
                    "project.kproj" to byteArrayOf(0x4B, 0x33, 0x44, 0x50, 1, 0, 99, 99, 99, 99, 1, 2, 3, 4, 5),
                ),
            )
            val target = File(dir, "t")
            assertFailsWith<IllegalArgumentException> { PortableProjectArchive.importArchive(zip, target) }
            // partially extracted files removed
            assertFalse(File(target, "media/a.mp4").exists(), "partial media cleaned up")
            assertFalse(File(target, "project.kproj").exists(), "partial kproj cleaned up")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `rejects archive missing project kproj`() {
        val dir = tempDir()
        try {
            val zip = File(dir, "nokproj.zip")
            craftZip(zip, listOf("media/a.mp4" to byteArrayOf(1)))
            assertFailsWith<IllegalArgumentException> { PortableProjectArchive.importArchive(zip, File(dir, "t")) }
            assertFalse(File(dir, "t/media/a.mp4").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
