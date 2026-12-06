/*
 * Kinetix3D Studio — core-platform-api
 * Pure-Kotlin PII scrubber for the diagnostic report zip (Phase 7A).
 *
 * Scrubs file paths / media filenames, e-mails, IPv4 addresses and
 * bearer/JWT/hex/base64 tokens before any entry is written to the zip.
 */

package com.kinetix3d.platform.ops

object DiagnosticPiiRedactor {
    private const val REDACTED_PATH = "<REDACTED_PATH>"
    private const val REDACTED_EMAIL = "<REDACTED_EMAIL>"
    private const val REDACTED_IP = "<REDACTED_IP>"
    private const val REDACTED_TOKEN = "<REDACTED_TOKEN>"

    private val SCHEME_PATH =
        Regex("""(?:content|file)://[^\s"'<>|]+""", RegexOption.IGNORE_CASE)

    private val ABSOLUTE_PATH =
        Regex("""/(?:storage|sdcard|data|mnt)/[^\s"'<>|]+""", RegexOption.IGNORE_CASE)

    private val MEDIA_FILENAME =
        Regex(
            """(?<![\w.\-])[\w.\-]+\.(?:mp4|mov|mkv|kproj|glb|png|jpg|wav)(?![\w])""",
            RegexOption.IGNORE_CASE,
        )

    private val EMAIL =
        Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

    private val IPV4 =
        Regex("""(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])""")

    private val BEARER =
        Regex("""[Bb]earer\s+[A-Za-z0-9._~+/=\-]+""")

    private val JWT =
        Regex("""eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]*""")

    private val BASE64_SECRET =
        Regex("""(?<![A-Za-z0-9+/=])[A-Za-z0-9+/]{32,}={0,2}(?![A-Za-z0-9+/=])""")

    private val HEX_SECRET =
        Regex("""(?<![0-9A-Fa-f])[0-9A-Fa-f]{32,}(?![0-9A-Fa-f])""")

    fun redact(input: String): String {
        var text = input
        text = SCHEME_PATH.replace(text, REDACTED_PATH)
        text = ABSOLUTE_PATH.replace(text, REDACTED_PATH)
        text = MEDIA_FILENAME.replace(text, REDACTED_PATH)
        text = EMAIL.replace(text, REDACTED_EMAIL)
        text = IPV4.replace(text, REDACTED_IP)
        text = BEARER.replace(text, REDACTED_TOKEN)
        text = JWT.replace(text, REDACTED_TOKEN)
        text =
            BASE64_SECRET.replace(text) { match ->
                if (looksLikeSecret(match.value)) REDACTED_TOKEN else match.value
            }
        text = HEX_SECRET.replace(text, REDACTED_TOKEN)
        return text
    }

    /** Base64-looking strings are only treated as secrets when they mix cases and digits. */
    private fun looksLikeSecret(candidate: String): Boolean =
        candidate.any { it.isDigit() } &&
            candidate.any { it.isUpperCase() } &&
            candidate.any { it.isLowerCase() }
}
