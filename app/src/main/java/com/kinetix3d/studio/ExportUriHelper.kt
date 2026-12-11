/*
 * Kinetix3D Studio — app
 * Export URI plumbing: explicit MIME types for ACTION_VIEW / ACTION_SEND and
 * FileProvider wrapping for legacy file:// export URIs (API 26–28).
 */

package com.kinetix3d.studio

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

object ExportUriHelper {
    /**
     * Pure-JVM MIME inference from the URI path (query/fragment stripped, case-insensitive).
     * Unknown extensions fall back to * / * so the chooser still offers every handler.
     */
    fun inferMimeType(uriString: String): String {
        val path = uriString.substringBefore('?').substringBefore('#')
        val extension = path.substringAfterLast('.', "").lowercase(Locale.US)
        return when (extension) {
            "mp4" -> "video/mp4"
            "wav" -> "audio/wav"
            "gif" -> "image/gif"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "zip" -> "application/zip"
            else -> "*/*"
        }
    }

    /** True for legacy file:// URIs that must be wrapped in FileProvider before sharing. */
    fun isFileUri(uriString: String): Boolean = uriString.trim().startsWith("file:", ignoreCase = true)

    /**
     * Passes content:// URIs through unchanged and wraps file:// URIs with the
     * app FileProvider, falling back to the raw URI when wrapping is impossible.
     */
    fun resolveShareableUri(
        context: Context,
        rawUri: String,
    ): Uri {
        val uri = Uri.parse(rawUri)
        if (!isFileUri(rawUri)) return uri
        val file = uri.path?.takeIf { it.isNotBlank() }?.let(::File) ?: return uri
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrDefault(uri)
    }

    /**
     * Resolve the real MIME type: ContentResolver.getType first (extensionless
     * MediaStore URIs), falling back to path inference (TASK-P0D §3.5).
     */
    fun resolveMimeType(
        context: Context,
        rawUri: String,
    ): String {
        val resolved =
            runCatching { context.contentResolver.getType(Uri.parse(rawUri)) }.getOrNull()
        return resolved?.takeIf { it.isNotBlank() } ?: inferMimeType(rawUri)
    }

    /** ACTION_VIEW intent with an explicit MIME type and read grant. */
    fun buildViewIntent(
        context: Context,
        rawUri: String,
    ): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(resolveShareableUri(context, rawUri), resolveMimeType(context, rawUri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    /** ACTION_SEND intent with an explicit MIME type, stream extra, ClipData and read grant. */
    fun buildShareIntent(
        context: Context,
        rawUri: String,
    ): Intent {
        val uri = resolveShareableUri(context, rawUri)
        return Intent(Intent.ACTION_SEND).apply {
            type = resolveMimeType(context, rawUri)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
