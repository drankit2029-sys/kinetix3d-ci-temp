package com.kinetix3d.platform.project

import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CompSettings
import com.kinetix3d.model.CompositionGraph
import com.kinetix3d.model.CutTransition
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.ProjectFileCodec
import com.kinetix3d.model.ProjectState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PortableProjectArchiveSafTest {
    private val settings = CompSettings(width = 1920, height = 1080, fps = 30.0)

    private fun tempDir(prefix: String = "kproj-stream-test"): File = Files.createTempDirectory(prefix).toFile()

    private fun graphWith(
        nodeId: String,
        schemaId: String,
        vararg inputs: Pair<String, NodeInput>,
    ): NodeGraph =
        NodeGraph(
            nodes =
                persistentMapOf(
                    nodeId to GraphNode(nodeId = nodeId, schemaId = schemaId, inputs = persistentMapOf(*inputs)),
                ),
        )

    private fun clip(
        clipId: String,
        graph: NodeGraph,
    ): ClipNode =
        ClipNode(
            clipId = clipId,
            trackId = "v1",
            timelineInUs = 0L,
            timelineOutUs = 1_000_000L,
            nodeGraph = graph,
        )

    /** State with a `.glb` literal on clip1 (node n1), a `.cube` literal on the transition (node tn). */
    private fun richState(): ProjectState {
        val clip1 =
            clip(
                "clip1",
                graphWith(
                    "n1",
                    "kinetix.model.load",
                    "model" to NodeInput.Literal("/orig/robot.GLB"),
                    "label" to NodeInput.Literal("/orig/notes.txt"),
                ),
            )
        val clip2 =
            clip(
                "clip2",
                graphWith(
                    "n2",
                    "kinetix.model.load",
                    "model" to NodeInput.Literal("/orig/not-bundled.glb"),
                ),
            )
        val transition =
            CutTransition(
                transitionId = "tr1",
                outgoingClipId = "clip1",
                incomingClipId = "clip2",
                durationUs = 500_000L,
                nodeGraph =
                    graphWith(
                        "tn",
                        "kinetix.lut.apply",
                        "lut" to NodeInput.Literal("/orig/warm.cube"),
                    ),
            )
        val comp =
            CompositionGraph(
                compositionId = "main",
                name = "Main",
                settings = settings,
                clips = persistentMapOf("clip1" to clip1, "clip2" to clip2),
                tracks = persistentListOf(),
                transitions = persistentListOf(transition),
            )
        val descriptor =
            MediaAssetDescriptor(
                assetId = "asset1",
                uri = "content://original/device/path",
                mimeType = "video/mp4",
                sizeBytes = 12L,
                kind = AssetKind.VIDEO,
                proxyUri = "file:///stale/proxy.mp4",
            )
        return ProjectState(
            projectId = "stream-proj",
            settings = settings,
            compositions = persistentMapOf("main" to comp),
            activeCompId = "main",
            mediaPool = persistentMapOf("asset1" to descriptor),
        )
    }

    private fun craftZipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun entrySizes(zipBytes: ByteArray): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                out[entry.name] = zis.readBytes().size.toLong()
                zis.closeEntry()
            }
        }
        return out
    }

    private class CloseTrackingOutputStream : ByteArrayOutputStream() {
        var closed: Boolean = false

        override fun close() {
            closed = true
            super.close()
        }
    }

    // ---- stream round trip ----------------------------------------------------

    @Test
    fun `stream round trip bundles media and glb cube literals across clips and transitions`() {
        val dir = tempDir()
        try {
            val state = richState()
            val mediaFile = File(dir, "clip.mp4").apply { writeBytes(ByteArray(64) { it.toByte() }) }
            val glbFile = File(dir, "robot.GLB").apply { writeBytes("glTF-binary".toByteArray()) }
            val cubeFile = File(dir, "warm.cube").apply { writeBytes("LUT_3D_SIZE 2".toByteArray()) }

            val glbKey = PortableProjectArchive.customAssetKey("main", "clip1", "n1", "model")
            val cubeKey = PortableProjectArchive.customAssetKey("main", "tr1", "tn", "lut")

            val out = CloseTrackingOutputStream()
            val summary =
                PortableProjectArchive.exportArchiveToStream(
                    projectState = state,
                    mediaSourcesByAssetId = mapOf("asset1" to FileArchiveStreamSource(mediaFile)),
                    outputStream = out,
                    customAssetSources =
                        mapOf(
                            glbKey to FileArchiveStreamSource(glbFile),
                            cubeKey to FileArchiveStreamSource(cubeFile),
                        ),
                )
            assertFalse(out.closed, "caller-owned stream must not be closed by exportArchiveToStream")
            assertEquals(1, summary.assetCount)
            assertEquals(2, summary.customAssetCount)

            val zipBytes = out.toByteArray()
            val sizes = entrySizes(zipBytes)
            assertEquals(
                setOf(
                    PortableProjectArchive.MANIFEST_ENTRY,
                    PortableProjectArchive.PROJECT_ENTRY,
                    "media/asset1.mp4",
                    "assets/$glbKey.glb",
                    "assets/$cubeKey.cube",
                ),
                sizes.keys,
            )
            assertEquals(sizes.values.sum(), summary.totalUncompressedBytes)

            val target = File(dir, "imported")
            val imported =
                PortableProjectArchive.importArchiveFromStream(ByteArrayInputStream(zipBytes), target)

            // media extracted + rebound
            val extractedMedia = imported.extractedMediaByAssetId["asset1"]
            assertNotNull(extractedMedia)
            assertTrue(mediaFile.readBytes().contentEquals(extractedMedia.readBytes()))
            assertEquals(extractedMedia.absolutePath, imported.projectState.mediaPool["asset1"]?.uri)
            assertEquals(null, imported.projectState.mediaPool["asset1"]?.proxyUri)

            // custom assets extracted under their canonical keys
            assertEquals(setOf(glbKey, cubeKey), imported.extractedCustomAssetsByKey.keys)
            assertTrue(
                glbFile.readBytes().contentEquals(imported.extractedCustomAssetsByKey.getValue(glbKey).readBytes()),
            )
            assertTrue(
                cubeFile.readBytes().contentEquals(imported.extractedCustomAssetsByKey.getValue(cubeKey).readBytes()),
            )

            // clip literal rebound; non-custom literal untouched
            val comp = imported.projectState.compositions.getValue("main")
            val clipInput =
                comp.clips
                    .getValue("clip1")
                    .nodeGraph.nodes
                    .getValue("n1")
                    .inputs
                    .getValue("model")
            assertEquals(
                NodeInput.Literal(imported.extractedCustomAssetsByKey.getValue(glbKey).absolutePath),
                clipInput,
            )
            val labelInput =
                comp.clips
                    .getValue("clip1")
                    .nodeGraph.nodes
                    .getValue("n1")
                    .inputs
                    .getValue("label")
            assertEquals(NodeInput.Literal("/orig/notes.txt"), labelInput)

            // unbundled .glb literal (clip2) left as-is
            val unbundled =
                comp.clips
                    .getValue("clip2")
                    .nodeGraph.nodes
                    .getValue("n2")
                    .inputs
                    .getValue("model")
            assertEquals(NodeInput.Literal("/orig/not-bundled.glb"), unbundled)

            // transition literal rebound (owner = transitionId)
            val transitionInput =
                comp.transitions
                    .first()
                    .nodeGraph.nodes
                    .getValue("tn")
                    .inputs
                    .getValue("lut")
            assertEquals(
                NodeInput.Literal(imported.extractedCustomAssetsByKey.getValue(cubeKey).absolutePath),
                transitionInput,
            )

            assertEquals(emptyList(), imported.missingMediaAssetIds)
            assertEquals(target, imported.targetProjectDir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream export with includeMedia false bundles nothing and import reports missing media`() {
        val dir = tempDir()
        try {
            val existing = File(dir, "still-there.mp4").apply { writeBytes(ByteArray(8)) }
            val state =
                richState().copy(
                    mediaPool =
                        persistentMapOf(
                            "gone" to
                                MediaAssetDescriptor(
                                    assetId = "gone",
                                    uri = "/no/such/dir/gone.mp4",
                                    mimeType = "video/mp4",
                                    sizeBytes = 8L,
                                    kind = AssetKind.VIDEO,
                                ),
                            "here" to
                                MediaAssetDescriptor(
                                    assetId = "here",
                                    uri = existing.absolutePath,
                                    mimeType = "video/mp4",
                                    sizeBytes = 8L,
                                    kind = AssetKind.VIDEO,
                                ),
                        ),
                )
            val glbKey = PortableProjectArchive.customAssetKey("main", "clip1", "n1", "model")
            val glbFile = File(dir, "robot.glb").apply { writeBytes(ByteArray(4)) }

            val out = ByteArrayOutputStream()
            val summary =
                PortableProjectArchive.exportArchiveToStream(
                    projectState = state,
                    mediaSourcesByAssetId = mapOf("gone" to FileArchiveStreamSource(existing)),
                    outputStream = out,
                    customAssetSources = mapOf(glbKey to FileArchiveStreamSource(glbFile)),
                    includeMedia = false,
                )
            assertEquals(0, summary.assetCount)
            assertEquals(0, summary.customAssetCount)
            assertEquals(
                setOf(PortableProjectArchive.MANIFEST_ENTRY, PortableProjectArchive.PROJECT_ENTRY),
                entrySizes(out.toByteArray()).keys,
            )

            val imported =
                PortableProjectArchive.importArchiveFromStream(
                    ByteArrayInputStream(out.toByteArray()),
                    File(dir, "imported"),
                )
            assertEquals(listOf("gone"), imported.missingMediaAssetIds)
            assertTrue(imported.extractedMediaByAssetId.isEmpty())
            assertTrue(imported.extractedCustomAssetsByKey.isEmpty())
            // literals untouched when nothing was bundled
            val comp = imported.projectState.compositions.getValue("main")
            assertEquals(
                NodeInput.Literal("/orig/robot.GLB"),
                comp.clips
                    .getValue("clip1")
                    .nodeGraph.nodes
                    .getValue("n1")
                    .inputs
                    .getValue("model"),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- key contract ---------------------------------------------------------

    @Test
    fun `customAssetKey sanitizes every segment and joins with double underscores`() {
        assertEquals(
            "comp_1__clip_2__n_3__in_put",
            PortableProjectArchive.customAssetKey("comp.1", "clip/2", "n 3", "in.put"),
        )
        assertEquals(
            "main__clip1__n1__model",
            PortableProjectArchive.customAssetKey("main", "clip1", "n1", "model"),
        )
    }

    @Test
    fun `stream export rejects invalid custom asset keys and invalid media asset ids`() {
        val dir = tempDir()
        try {
            val src = FileArchiveStreamSource(File(dir, "a.glb").apply { writeBytes(ByteArray(2)) })
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.exportArchiveToStream(
                    projectState = richState(),
                    mediaSourcesByAssetId = emptyMap(),
                    outputStream = ByteArrayOutputStream(),
                    customAssetSources = mapOf("bad/key" to src),
                )
            }
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.exportArchiveToStream(
                    projectState = richState(),
                    mediaSourcesByAssetId = mapOf("bad..id" to src),
                    outputStream = ByteArrayOutputStream(),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- cancellation ---------------------------------------------------------

    @Test
    fun `export cancellation throws CancellationException before writing entries`() {
        val dir = tempDir()
        try {
            val src = FileArchiveStreamSource(File(dir, "a.mp4").apply { writeBytes(ByteArray(2)) })
            assertFailsWith<CancellationException> {
                PortableProjectArchive.exportArchiveToStream(
                    projectState = richState(),
                    mediaSourcesByAssetId = mapOf("asset1" to src),
                    outputStream = ByteArrayOutputStream(),
                    isCancelled = { true },
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `import cancellation mid stream throws CancellationException and deletes partial files`() {
        val dir = tempDir()
        try {
            val zipBytes =
                craftZipBytes(
                    listOf(
                        "media/big.mp4" to ByteArray(200_000) { 7 },
                        "project.kproj" to ProjectFileCodec.encode(richState()),
                    ),
                )
            var checks = 0
            val target = File(dir, "imported")
            assertFailsWith<CancellationException> {
                PortableProjectArchive.importArchiveFromStream(
                    inputStream = ByteArrayInputStream(zipBytes),
                    targetProjectDir = target,
                    isCancelled = { ++checks >= 6 },
                )
            }
            assertFalse(File(target, "media/big.mp4").exists(), "partial media cleaned up on cancel")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- import guards via stream ----------------------------------------------

    @Test
    fun `stream import rejects zip slip and cleans partial extraction`() {
        val dir = tempDir()
        try {
            val zipBytes =
                craftZipBytes(
                    listOf(
                        "project.kproj" to ProjectFileCodec.encode(richState()),
                        "../evil.txt" to byteArrayOf(9),
                    ),
                )
            val target = File(dir, "imported")
            assertFailsWith<SecurityException> {
                PortableProjectArchive.importArchiveFromStream(ByteArrayInputStream(zipBytes), target)
            }
            assertFalse(File(dir, "evil.txt").exists(), "nothing written outside target dir")
            assertFalse(File(target, "project.kproj").exists(), "partial kproj cleaned up")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream import enforces max entries and cleans partial files`() {
        val dir = tempDir()
        try {
            val zipBytes = craftZipBytes((0 until 6).map { "f$it.txt" to ByteArray(4) })
            val target = File(dir, "imported")
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.importArchiveFromStream(
                    ByteArrayInputStream(zipBytes),
                    target,
                    maxEntries = 4,
                )
            }
            assertFalse(File(target, "f0.txt").exists(), "partial extraction cleaned up")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream import enforces max uncompressed bytes and cleans partial files`() {
        val dir = tempDir()
        try {
            val zipBytes = craftZipBytes(listOf("big.bin" to ByteArray(100_000) { 7 }))
            val target = File(dir, "imported")
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.importArchiveFromStream(
                    ByteArrayInputStream(zipBytes),
                    target,
                    maxUncompressedBytes = 1_000L,
                )
            }
            assertFalse(File(target, "big.bin").exists(), "partial big file cleaned up")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream import enforces max project kproj bytes and cleans partial files`() {
        val dir = tempDir()
        try {
            val zipBytes =
                craftZipBytes(
                    listOf(
                        "project.kproj" to
                            ByteArray(PortableProjectArchive.MAX_PROJECT_KPROJ_BYTES.toInt() + 1024) { 0 },
                    ),
                )
            val target = File(dir, "imported")
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.importArchiveFromStream(
                    ByteArrayInputStream(zipBytes),
                    target,
                    maxUncompressedBytes = Long.MAX_VALUE,
                )
            }
            assertFalse(File(target, "project.kproj").exists(), "oversized partial kproj cleaned up")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stream export enforces entry cap`() {
        val dir = tempDir()
        try {
            val src = FileArchiveStreamSource(File(dir, "a.bin").apply { writeBytes(ByteArray(1)) })
            val media = (0 until PortableProjectArchive.MAX_ENTRIES).associate { "a$it" to src }
            assertFailsWith<IllegalArgumentException> {
                PortableProjectArchive.exportArchiveToStream(
                    projectState = richState(),
                    mediaSourcesByAssetId = media,
                    outputStream = ByteArrayOutputStream(),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `caller owned output stream wrapper stays usable after export`() {
        val dir = tempDir()
        try {
            val out: OutputStream = ByteArrayOutputStream()
            PortableProjectArchive.exportArchiveToStream(
                projectState = richState(),
                mediaSourcesByAssetId = emptyMap(),
                outputStream = out,
            )
            // Would throw IOException if export had closed the caller's stream.
            out.write(0)
            out.flush()
        } finally {
            dir.deleteRecursively()
        }
    }
}
