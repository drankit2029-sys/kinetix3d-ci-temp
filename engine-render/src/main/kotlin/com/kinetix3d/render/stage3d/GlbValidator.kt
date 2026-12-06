/*
 * Kinetix3D Studio — engine-render
 * Phase 6B pure-JVM GLB (binary glTF) validator. No android.*, no Filament.
 *
 * Checks: `0x46546C67` magic, glTF version 2, total length <= 32 MB,
 * <= 250_000 vertices (from VEC3 accessors in the JSON chunk).
 */

package com.kinetix3d.render.stage3d

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Result of validating a GLB blob. */
data class GlbValidation(
    val ok: Boolean,
    val errors: List<String>,
    val version: Int,
    val totalBytes: Int,
    val vertexCount: Long,
)

object GlbValidator {
    /** GLB magic `0x46546C67` = ASCII "glTF". */
    const val GLB_MAGIC: Int = 0x46546C67

    /** GLB chunk type JSON = `0x4E4F534A`. */
    const val CHUNK_JSON: Int = 0x4E4F534A

    /** GLB chunk type BIN = `0x004E4942`. */
    const val CHUNK_BIN: Int = 0x004E4942

    /** Required glTF version. */
    const val REQUIRED_VERSION: Int = 2

    /** Max GLB size. */
    const val MAX_BYTES: Int = 32 * 1024 * 1024

    /** Max total vertices. */
    const val MAX_VERTICES: Long = 250_000L

    /** Validate a full GLB blob. */
    fun validate(bytes: ByteArray): GlbValidation {
        val errors = ArrayList<String>()
        val total = bytes.size
        if (total < 12) {
            return GlbValidation(false, listOf("GLB too small: $total bytes (< 12-byte header)"), 0, total, 0L)
        }
        if (total > MAX_BYTES) {
            errors.add("GLB size $total bytes exceeds max $MAX_BYTES (32 MB)")
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.getInt(0)
        if (magic != GLB_MAGIC) {
            errors.add("bad magic 0x${Integer.toHexString(magic)}; expected 0x46546C67 'glTF'")
        }
        val version = buf.getInt(4)
        if (version != REQUIRED_VERSION) {
            errors.add("glTF version $version; required $REQUIRED_VERSION")
        }
        val declaredLength = buf.getInt(8).toLong() and 0xFFFFFFFFL
        if (declaredLength != total.toLong()) {
            // Tolerate trailing padding but flag clearly-shorter buffers.
            if (declaredLength > total.toLong()) {
                errors.add("declared length $declaredLength exceeds actual $total")
            }
        }

        // Locate JSON chunk.
        val json = extractJsonChunk(bytes)
        if (json == null) {
            errors.add("missing JSON chunk (0x4E4F534A)")
        }
        val vertexCount = if (json != null) countVertices(json) else 0L
        if (vertexCount > MAX_VERTICES) {
            errors.add("vertex count $vertexCount exceeds max $MAX_VERTICES")
        }

        return GlbValidation(
            ok = errors.isEmpty(),
            errors = errors,
            version = version,
            totalBytes = total,
            vertexCount = vertexCount,
        )
    }

    /** Extract the JSON chunk text, or null. */
    fun extractJsonChunk(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val chunkLength = buf.getInt(offset).toLong() and 0xFFFFFFFFL
            val chunkType = buf.getInt(offset + 4)
            val dataStart = offset + 8
            val dataEnd = (dataStart + chunkLength).coerceAtMost(bytes.size.toLong()).toInt()
            if (chunkType == CHUNK_JSON) {
                return String(bytes, dataStart, (dataEnd - dataStart).coerceAtLeast(0), Charsets.UTF_8)
            }
            offset = dataStart + chunkLength.toInt()
        }
        return null
    }

    /** Count vertices = max `count` among `type == "VEC3"` accessors. */
    fun countVertices(json: String): Long {
        val root = MiniJson.parse(json) ?: return 0L
        val accessors = (root as? MiniJson.Obj)?.fields?.get("accessors") as? MiniJson.Arr ?: return 0L
        var maxVec3 = 0L
        for (acc in accessors.items) {
            val obj = acc as? MiniJson.Obj ?: continue
            val type = (obj.fields["type"] as? MiniJson.Str)?.value
            val count = (obj.fields["count"] as? MiniJson.Num)?.value?.toLong() ?: continue
            if (type == "VEC3") maxVec3 = maxOf(maxVec3, count)
        }
        return maxVec3
    }
}

/** Minimal JSON parser (no external deps; safe on untrusted input). */
internal object MiniJson {
    sealed interface J

    data class Obj(
        val fields: Map<String, J>,
    ) : J

    data class Arr(
        val items: List<J>,
    ) : J

    data class Str(
        val value: String,
    ) : J

    data class Num(
        val value: Double,
    ) : J

    data class Bool(
        val value: Boolean,
    ) : J

    data object Null : J

    fun parse(text: String): J? =
        try {
            val p = Parser(text)
            p.skipWs()
            val v = p.parseValue(0)
            v
        } catch (_: Throwable) {
            null
        }

    private class Parser(
        val s: String,
    ) {
        var i = 0

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun parseValue(depth: Int): J {
            require(depth <= 256) { "json too deep" }
            skipWs()
            if (i >= s.length) throw IllegalStateException("eof")
            return when (s[i]) {
                '{' -> {
                    parseObj(depth)
                }

                '[' -> {
                    parseArr(depth)
                }

                '"' -> {
                    Str(parseString())
                }

                't' -> {
                    expect("true")
                    Bool(true)
                }

                'f' -> {
                    expect("false")
                    Bool(false)
                }

                'n' -> {
                    expect("null")
                    Null
                }

                else -> {
                    parseNum()
                }
            }
        }

        private fun parseObj(depth: Int): Obj {
            i++ // {
            val fields = LinkedHashMap<String, J>()
            skipWs()
            if (i < s.length && s[i] == '}') {
                i++
                return Obj(fields)
            }
            while (i < s.length) {
                skipWs()
                val key = parseString()
                skipWs()
                require(i < s.length && s[i] == ':') { "expected ':'" }
                i++
                val value = parseValue(depth + 1)
                fields[key] = value
                skipWs()
                if (i < s.length && s[i] == ',') {
                    i++
                    continue
                }
                if (i < s.length && s[i] == '}') {
                    i++
                    break
                }
                throw IllegalStateException("expected ',' or '}'")
            }
            return Obj(fields)
        }

        private fun parseArr(depth: Int): Arr {
            i++ // [
            val items = ArrayList<J>()
            skipWs()
            if (i < s.length && s[i] == ']') {
                i++
                return Arr(items)
            }
            while (i < s.length) {
                items.add(parseValue(depth + 1))
                skipWs()
                if (i < s.length && s[i] == ',') {
                    i++
                    continue
                }
                if (i < s.length && s[i] == ']') {
                    i++
                    break
                }
                throw IllegalStateException("expected ',' or ']'")
            }
            return Arr(items)
        }

        private fun parseString(): String {
            require(i < s.length && s[i] == '"') { "expected string" }
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> {
                        return sb.toString()
                    }

                    '\\' -> {
                        if (i >= s.length) throw IllegalStateException("bad escape")
                        when (val e = s[i++]) {
                            '"' -> {
                                sb.append('"')
                            }

                            '\\' -> {
                                sb.append('\\')
                            }

                            '/' -> {
                                sb.append('/')
                            }

                            'b' -> {
                                sb.append('\b')
                            }

                            'f' -> {
                                sb.append('')
                            }

                            'n' -> {
                                sb.append('\n')
                            }

                            'r' -> {
                                sb.append('\r')
                            }

                            't' -> {
                                sb.append('\t')
                            }

                            'u' -> {
                                val hex = s.substring(i, (i + 4).coerceAtMost(s.length))
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }

                            else -> {
                                sb.append(e)
                            }
                        }
                    }

                    else -> {
                        sb.append(c)
                    }
                }
            }
            throw IllegalStateException("unterminated string")
        }

        private fun parseNum(): Num {
            val start = i
            if (i < s.length && (s[i] == '-' || s[i] == '+')) i++
            while (i < s.length &&
                (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')
            ) {
                i++
            }
            val text = s.substring(start, i)
            return Num(text.toDoubleOrNull() ?: throw IllegalStateException("bad number '$text'"))
        }

        private fun expect(word: String) {
            require(s.regionMatches(i, word, 0, word.length)) { "expected $word" }
            i += word.length
        }
    }
}
