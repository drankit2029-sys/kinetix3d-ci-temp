package com.kinetix3d.studio

/**
 * Pure-JVM validator for incoming `ACTION_VIEW` preset deep links.
 * Rejects Recents-history relaunches, oversized payloads (> 8192 chars),
 * any URI outside the exact `kinetix3d://p/v1/` or `https://kx3d.app/p/` prefixes,
 * and bare prefix-only URIs with no payload characters.
 */
object DeepLinkUriSanitizer {
    const val MAX_DEEP_LINK_URI_CHARS: Int = 8192
    const val SCHEME_PREFIX: String = "kinetix3d://p/v1/"
    const val HTTPS_PREFIX: String = "https://kx3d.app/p/"

    fun sanitize(
        rawUri: String?,
        isLaunchedFromHistory: Boolean,
    ): String? {
        if (isLaunchedFromHistory) return null
        val uri = rawUri ?: return null
        if (uri.length > MAX_DEEP_LINK_URI_CHARS) return null
        val allowed =
            (uri.startsWith(SCHEME_PREFIX) && uri.length > SCHEME_PREFIX.length) ||
                (uri.startsWith(HTTPS_PREFIX) && uri.length > HTTPS_PREFIX.length)
        return if (allowed) uri else null
    }
}
