/*
 * Kinetix3D Studio — engine-media
 * Pure-JVM media source path validation and error classification (TASK-FIX-001).
 * No android.* imports so :engine-render and :ui-studio can share it with
 * zero circular dependencies.
 */

package com.kinetix3d.media

import java.io.File

sealed interface MediaSourceValidation {
    data class Valid(
        val path: String,
        val sizeBytes: Long,
    ) : MediaSourceValidation

    data class ContentUri(
        val uri: String,
    ) : MediaSourceValidation

    data class Missing(
        val path: String,
    ) : MediaSourceValidation

    data class Unreadable(
        val path: String,
    ) : MediaSourceValidation

    data class EmptyFile(
        val path: String,
    ) : MediaSourceValidation

    data object Blank : MediaSourceValidation
}

object MediaSourcePathValidator {
    fun validateLocalPath(path: String?): MediaSourceValidation {
        if (path.isNullOrBlank()) return MediaSourceValidation.Blank
        val trimmed = path.trim()
        if (trimmed.startsWith("content://", ignoreCase = true)) {
            return MediaSourceValidation.ContentUri(trimmed)
        }
        val localPath =
            if (trimmed.startsWith("file://", ignoreCase = true)) {
                trimmed.substring("file://".length)
            } else {
                trimmed
            }
        val file = File(localPath)
        return when {
            !file.exists() || !file.isFile -> MediaSourceValidation.Missing(localPath)
            !file.canRead() -> MediaSourceValidation.Unreadable(localPath)
            file.length() <= 0L -> MediaSourceValidation.EmptyFile(localPath)
            else -> MediaSourceValidation.Valid(localPath, file.length())
        }
    }

    fun userMessageFor(
        validation: MediaSourceValidation,
        displayName: String,
    ): String? =
        when (validation) {
            is MediaSourceValidation.Missing -> "Media file not found: $displayName"
            is MediaSourceValidation.Unreadable -> "Cannot read media file (permission denied): $displayName"
            is MediaSourceValidation.EmptyFile -> "Media file is empty (0 B): $displayName"
            is MediaSourceValidation.ContentUri -> "Please re-import media link before playback"
            is MediaSourceValidation.Valid -> null
            MediaSourceValidation.Blank -> null
        }
}
