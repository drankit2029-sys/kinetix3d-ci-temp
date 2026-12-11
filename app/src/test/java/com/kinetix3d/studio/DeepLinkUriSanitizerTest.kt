package com.kinetix3d.studio

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Pure-JVM coverage for [DeepLinkUriSanitizer]: history-flag rejection,
 * the 8192-char DoS bound, exact prefix allowlist, and bare-prefix rejection.
 */
class DeepLinkUriSanitizerTest {
    @Test
    fun acceptsValidCustomAndHttpsUris() {
        val custom = "kinetix3d://p/v1/abc123"
        assertEquals(custom, DeepLinkUriSanitizer.sanitize(custom, isLaunchedFromHistory = false))
        val https = "https://kx3d.app/p/v1/abc123"
        assertEquals(https, DeepLinkUriSanitizer.sanitize(https, isLaunchedFromHistory = false))
        val httpsShort = "https://kx3d.app/p/abc123"
        assertEquals(httpsShort, DeepLinkUriSanitizer.sanitize(httpsShort, isLaunchedFromHistory = false))
    }

    @Test
    fun rejectsLaunchedFromHistoryEvenForValidUris() {
        assertNull(DeepLinkUriSanitizer.sanitize("kinetix3d://p/v1/abc123", isLaunchedFromHistory = true))
        assertNull(DeepLinkUriSanitizer.sanitize("https://kx3d.app/p/v1/abc123", isLaunchedFromHistory = true))
    }

    @Test
    fun rejectsNullBlankAndBarePrefixUris() {
        assertNull(DeepLinkUriSanitizer.sanitize(null, isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("   ", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("kinetix3d://p/v1/", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("https://kx3d.app/p/", isLaunchedFromHistory = false))
    }

    @Test
    fun accepts8192CharUriAndRejects8193CharUri() {
        val prefix = DeepLinkUriSanitizer.SCHEME_PREFIX
        val exact = prefix + "a".repeat(DeepLinkUriSanitizer.MAX_DEEP_LINK_URI_CHARS - prefix.length)
        assertEquals(8192, exact.length)
        assertEquals(exact, DeepLinkUriSanitizer.sanitize(exact, isLaunchedFromHistory = false))
        val tooLong = exact + "a"
        assertEquals(8193, tooLong.length)
        assertNull(DeepLinkUriSanitizer.sanitize(tooLong, isLaunchedFromHistory = false))
    }

    @Test
    fun rejectsHostUserinfoAndSchemeSpoofing() {
        assertNull(DeepLinkUriSanitizer.sanitize("https://kx3d.app.evil.com/p/v1/x", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("https://kx3d.app@evil.com/p/v1/x", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("http://kx3d.app/p/v1/x", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("https://kx3d.app/p", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("kinetix3d://p/v2/x", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("javascript:alert(1)", isLaunchedFromHistory = false))
        assertNull(DeepLinkUriSanitizer.sanitize("file:///data/x", isLaunchedFromHistory = false))
    }
}
