/*
 * Kinetix3D Studio — :core-platform-api
 * `.kproj.zip` portable project archive. Zero new dependencies:
 * java.util.zip + pure-Kotlin JSON escaping + com.kinetix3d.model.ProjectFileCodec.
 *
 * Archive layout:
 *   manifest.json  flat JSON {schemaVersion,projectId,assetCount,totalBytes,includeMedia}
 *   project.kproj  exact ProjectFileCodec.encode(projectState) bytes
 *   media/<assetId>.<ext>  (when includeMedia; sorted deterministically by assetId)
 *
 * Export writes <outputZip>.tmp + fd.sync + atomic move/rename fallback.
 * Import enforces Zip-Slip guards, MAX_ENTRIES, MAX_UNCOMPRESSED_BYTES,
 * MAX_PROJECT_KPROJ_BYTES, deletes partial extraction on any error.
 */

package com.kinetix3d.platform.project

import com.kinetix3d.model.ProjectFileCodec
import com.kinetix3d.model.ProjectState
import kotlinx.collections.immutable.toPersistentMap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Result of [PortableProjectArchive.exportArchive]. */
data class ExportArchiveResult(
    val archiveFile: File,
    val assetCount: Int,
    val totalUncompressedBytes: Long,
)

/** Result of [PortableProjectArchive.importArchive]. */
data class ImportArchiveResult(
    val projectState: ProjectState,
    val extractedMediaByAssetId: Map<String, File>,
    val targetProjectDir: File,
)

object PortableProjectArchive {
    const val SCHEMA_VERSION: Int = 1

    /** Max total uncompressed bytes across all entries (512 MB). */
    const val MAX_UNCOMPRESSED_BYTES: Long = 512L * 1024L * 1024L

    /** Max number of zip entries. */
    const val MAX_ENTRIES: Int = 256

    /** Max uncompressed size of project.kproj (32 MB). */
    const val MAX_PROJECT_KPROJ_BYTES: Long = 32L * 1024L * 1024L

    const val MANIFEST_ENTRY: String = "manifest.json"
    const val PROJECT_ENTRY: String = "project.kproj"
    const val MEDIA_PREFIX: String = "media/"

    private const val COPY_BUFFER_BYTES: Int = 16 * 1024

    /**
     * Export [projectState] + media into `.kproj.zip` at [outputZip], atomically.
     * Rejects blank/NUL assetIds, assetIds containing `/`, `\`, `..`, missing
     * sources (when [includeMedia]), too many entries, or cumulative
     * uncompressed size > [maxUncompressedBytes].
     */
    fun exportArchive(
        projectState: ProjectState,
        mediaFilesByAssetId: Map<String, File>,
        outputZip: File,
        includeMedia: Boolean = true,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
    ): ExportArchiveResult {
        outputZip.parentFile?.mkdirs()

        data class MediaItem(
            val assetId: String,
            val source: File,
            val entryName: String,
            val sizeBytes: Long,
        )

        val media = mutableListOf<MediaItem>()
        // assetId keys are always validated; sources are only read when includeMedia == true.
        for ((assetId, source) in mediaFilesByAssetId) {
            validateAssetId(assetId)
            if (includeMedia) {
                require(source.isFile) { "Media source is not a file: ${source.path} (assetId=$assetId)" }
                val ext = source.extension.lowercase().ifBlank { "bin" }
                media.add(
                    MediaItem(
                        assetId = assetId,
                        source = source,
                        entryName = "$MEDIA_PREFIX$assetId.$ext",
                        sizeBytes = source.length(),
                    ),
                )
            }
        }
        if (includeMedia) {
            media.sortBy { it.assetId }
        }

        val kprojBytes = ProjectFileCodec.encode(projectState)

        // Entry count: manifest.json + project.kproj + media entries.
        val entryCount = 2 + media.size
        require(entryCount <= MAX_ENTRIES) { "Too many zip entries: $entryCount > $MAX_ENTRIES" }

        // totalBytes in manifest = project.kproj + media (manifest itself cannot contain its own size).
        val payloadBytes = kprojBytes.size.toLong() + media.sumOf { it.sizeBytes }
        val manifestBytes =
            buildManifest(
                projectId = projectState.projectId,
                assetCount = media.size,
                totalBytes = payloadBytes,
                includeMedia = includeMedia,
            ).toByteArray(Charsets.UTF_8)

        val totalUncompressedBytes = manifestBytes.size.toLong() + payloadBytes
        require(totalUncompressedBytes <= maxUncompressedBytes) {
            "Cumulative uncompressed size $totalUncompressedBytes exceeds maxUncompressedBytes=$maxUncompressedBytes"
        }

        val tmp = File(outputZip.path + ".tmp")
        try {
            val raw = FileOutputStream(tmp)
            val buffered = BufferedOutputStream(raw)
            val zos = ZipOutputStream(buffered)
            try {
                writeEntry(zos, MANIFEST_ENTRY, manifestBytes)
                writeEntry(zos, PROJECT_ENTRY, kprojBytes)
                for (item in media) {
                    zos.putNextEntry(ZipEntry(item.entryName))
                    FileInputStream(item.source).use { input -> input.copyTo(zos, COPY_BUFFER_BYTES) }
                    zos.closeEntry()
                }
                zos.finish()
                zos.flush()
                buffered.flush()
                raw.fd.sync()
            } finally {
                runCatching { zos.close() }
            }
            moveAtomically(tmp, outputZip)
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }

        return ExportArchiveResult(
            archiveFile = outputZip,
            assetCount = media.size,
            totalUncompressedBytes = totalUncompressedBytes,
        )
    }

    /**
     * Import a `.kproj.zip` from [inputZip] into [targetProjectDir].
     * Streams entries (never trusting ZipEntry.size); enforces Zip-Slip,
     * [maxEntries], [maxUncompressedBytes], [MAX_PROJECT_KPROJ_BYTES];
     * decodes project.kproj via [ProjectFileCodec]; rebinds mediaPool entries
     * whose `media/<assetId>.<ext>` was extracted (uri -> extracted path,
     * proxyUri -> null). On any error, partially extracted files are deleted.
     */
    fun importArchive(
        inputZip: File,
        targetProjectDir: File,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
        maxEntries: Int = MAX_ENTRIES,
    ): ImportArchiveResult {
        targetProjectDir.mkdirs()
        val baseCanonical = canonicalPathOrSecurity(targetProjectDir, targetProjectDir.path)
        val baseWithSep = baseCanonical + File.separator

        val createdFiles = mutableListOf<File>()
        val extractedMedia = LinkedHashMap<String, File>()
        var entryCount = 0
        var totalRead = 0L
        var kprojFile: File? = null

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(inputZip))).use { zis ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val entry: ZipEntry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > maxEntries) {
                        throw IllegalArgumentException("Too many zip entries: $entryCount > $maxEntries")
                    }

                    val name = entry.name
                    // ---- Zip-Slip guard (before any extraction / mkdirs / FileOutputStream) ----
                    requireSecureEntryName(name, targetProjectDir, baseCanonical, baseWithSep)
                    val target = File(targetProjectDir, name)

                    if (entry.isDirectory) {
                        target.mkdirs()
                        zis.closeEntry()
                        continue
                    }

                    target.parentFile?.mkdirs()
                    createdFiles.add(target)
                    var entryBytes = 0L
                    FileOutputStream(target).use { out ->
                        while (true) {
                            val n = zis.read(buffer)
                            if (n < 0) break
                            if (n == 0) continue
                            totalRead += n.toLong()
                            if (totalRead > maxUncompressedBytes) {
                                throw IllegalArgumentException(
                                    "Zip-bomb: total decompressed bytes $totalRead > maxUncompressedBytes=$maxUncompressedBytes",
                                )
                            }
                            entryBytes += n.toLong()
                            if (name == PROJECT_ENTRY && entryBytes > MAX_PROJECT_KPROJ_BYTES) {
                                throw IllegalArgumentException(
                                    "project.kproj exceeds MAX_PROJECT_KPROJ_BYTES=$MAX_PROJECT_KPROJ_BYTES",
                                )
                            }
                            out.write(buffer, 0, n)
                        }
                        out.flush()
                    }
                    zis.closeEntry()

                    if (name == PROJECT_ENTRY) kprojFile = target
                    if (name.startsWith(MEDIA_PREFIX)) {
                        val assetId = name.removePrefix(MEDIA_PREFIX).substringBeforeLast('.')
                        if (assetId.isNotEmpty() && target.isFile) extractedMedia[assetId] = target
                    }
                }
            }

            // ---- project.kproj presence + decode ----
            val kproj = kprojFile ?: throw IllegalArgumentException("Archive is missing $PROJECT_ENTRY")
            if (!kproj.isFile) throw IllegalArgumentException("Archive is missing $PROJECT_ENTRY")
            val kprojSize = kproj.length()
            if (kprojSize > MAX_PROJECT_KPROJ_BYTES) {
                throw IllegalArgumentException("project.kproj exceeds MAX_PROJECT_KPROJ_BYTES=$MAX_PROJECT_KPROJ_BYTES")
            }
            val kprojBytes = kproj.readBytes()
            val projectState = decodeProject(kprojBytes)

            // ---- rebind mediaPool ----
            val rebound =
                projectState.mediaPool.entries
                    .associate { (key, descriptor) ->
                        val extracted = extractedMedia[key] ?: extractedMedia[descriptor.assetId]
                        if (extracted != null) {
                            key to descriptor.copy(uri = extracted.absolutePath, proxyUri = null)
                        } else {
                            key to descriptor
                        }
                    }.toPersistentMap()

            return ImportArchiveResult(
                projectState = projectState.copy(mediaPool = rebound),
                extractedMediaByAssetId = extractedMedia,
                targetProjectDir = targetProjectDir,
            )
        } catch (t: Exception) {
            // Delete any partially extracted files written by this call before rethrowing.
            for (f in createdFiles) runCatching { if (f.exists()) f.delete() }
            when (t) {
                is IllegalArgumentException -> throw t
                is SecurityException -> throw t
                else -> throw IllegalArgumentException("Failed to import archive ${inputZip.path}", t)
            }
        }
    }

    // ---- internals ----------------------------------------------------------

    private fun decodeProject(kprojBytes: ByteArray): ProjectState =
        try {
            ProjectFileCodec.decode(kprojBytes)
        } catch (t: IllegalArgumentException) {
            throw IllegalArgumentException("Corrupt project.kproj", t)
        } catch (t: Exception) {
            throw IllegalArgumentException("Corrupt project.kproj", t)
        }

    private fun validateAssetId(assetId: String) {
        require(assetId.isNotBlank()) { "assetId must not be blank" }
        require(!assetId.contains('\u0000')) { "assetId must not contain NUL" }
        require(
            !assetId.contains('/') && !assetId.contains('\\'),
        ) { "assetId must not contain path separators: $assetId" }
        require(!assetId.contains("..")) { "assetId must not contain '..': $assetId" }
    }

    /** Zip-Slip guard for a zip entry name. */
    private fun canonicalPathOrSecurity(
        f: File,
        name: String,
    ): String =
        try {
            f.canonicalPath
        } catch (e: IOException) {
            throw SecurityException("Zip-Slip: cannot canonicalize entry $name", e)
        }

    private fun requireSecureEntryName(
        name: String,
        targetProjectDir: File,
        baseCanonical: String,
        baseWithSep: String,
    ) {
        if (name.isEmpty()) throw SecurityException("Empty zip entry name")
        if (name.startsWith("/") || name.startsWith("\\")) throw SecurityException("Absolute zip entry name: $name")
        if (name.contains('\u0000')) throw SecurityException("NUL in zip entry name")
        val segments = name.split('/', '\\')
        if (segments.any { it == ".." }) throw SecurityException("Zip-Slip '..' segment in entry: $name")
        val canonical = canonicalPathOrSecurity(File(targetProjectDir, name), name)
        if (!canonical.startsWith(baseWithSep)) {
            throw SecurityException("Zip-Slip: entry escapes target dir: $name -> $canonical (base=$baseCanonical)")
        }
    }

    private fun writeEntry(
        zos: ZipOutputStream,
        name: String,
        bytes: ByteArray,
    ) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun moveAtomically(
        tmp: File,
        dest: File,
    ) {
        try {
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            if (!tmp.renameTo(dest)) throw IOException("Could not move ${tmp.path} to ${dest.path}", e)
        } catch (e: IOException) {
            if (!tmp.renameTo(dest)) throw IOException("Could not move ${tmp.path} to ${dest.path}", e)
        }
    }

    /** Flat JSON with proper string escaping (", \, control chars). Pure Kotlin. */
    internal fun buildManifest(
        projectId: String,
        assetCount: Int,
        totalBytes: Long,
        includeMedia: Boolean,
    ): String {
        val sb = StringBuilder(192)
        sb.append('{')
        sb.append("\"schemaVersion\":").append(SCHEMA_VERSION)
        sb.append(",\"projectId\":\"").append(jsonEscape(projectId)).append('"')
        sb.append(",\"assetCount\":").append(assetCount)
        sb.append(",\"totalBytes\":").append(totalBytes)
        sb.append(",\"includeMedia\":").append(includeMedia)
        sb.append('}')
        return sb.toString()
    }

    /** JSON string escaping: `"`, `\`, control chars (< 0x20), \n \r \t \b \f. */
    internal fun jsonEscape(value: String): String {
        val sb = StringBuilder(value.length + 16)
        for (c in value) {
            when (c) {
                '"' -> {
                    sb.append("\\\"")
                }

                '\\' -> {
                    sb.append("\\\\")
                }

                '\n' -> {
                    sb.append("\\n")
                }

                '\r' -> {
                    sb.append("\\r")
                }

                '\t' -> {
                    sb.append("\\t")
                }

                '\b' -> {
                    sb.append("\\b")
                }

                '\u000C' -> {
                    sb.append("\\f")
                }

                else -> {
                    if (c < ' ') {
                        sb.append("\\u")
                        sb.append(c.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        return sb.toString()
    }
}
