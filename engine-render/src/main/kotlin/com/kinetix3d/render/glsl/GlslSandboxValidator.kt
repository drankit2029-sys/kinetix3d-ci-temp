/*
 * Kinetix3D Studio — engine-render
 * Phase 6B pure-Kotlin GLSL sandbox validator. No android.*, no GL. JVM-testable.
 *
 * Safety pipeline (ORDER MATTERS):
 *   0. bounded preprocessing ([SafeGlslPreprocessor]): <= 32 KB source, <= 64
 *      constant `#define`s, expansion depth <= 2, <= 64 KB expanded output;
 *      rejects `#include`, `##` token pasting and banned `#extension`s
 *   1. strip block comments and `//` line comments
 *   2. block banned `#extension`s
 *   3. reject unbounded `while` / `do` loops
 *   4. cap nested `for` iteration product (<= 256, nesting depth <= 2)
 *   5. parse `@slider` / `@color` / `@point2d` params
 *   6. wrap user fragment snippet into the `#version 300 es` FullscreenQuadEs3
 *      contract (`in vec2 vUv; out vec4 fragColor;`)
 *
 * Structured errors are line-numbered. Nothing here ever runs user code.
 */

package com.kinetix3d.render.glsl

/** Custom sandbox param kind parsed from `@slider` / `@color` / `@point2d` / `// @param`. */
enum class GlslParamType {
    SLIDER,
    COLOR,
    POINT2D,
    FLOAT,
    INT,
    BOOL,
    VEC2,
    VEC3,
    VEC4,
}

/** One parsed custom parameter; materialized downstream into `GraphNode.params`. */
data class GlslParam(
    val name: String,
    val type: GlslParamType,
    /** Uniform GLSL type: float (slider), vec3 (color), vec2 (point2d). */
    val glslType: String,
    val defaultValue: List<Float>,
    /** Slider min (0 for color/point2d). */
    val min: Float = 0f,
    /** Slider max (1 for color/point2d). */
    val max: Float = 1f,
)

/** Line-numbered structured error. */
data class GlslError(
    val line: Int,
    val message: String,
    val source: String = "",
)

/**
 * Wrapped shader plus its exact wrapped-line -> user-line map.
 * [wrappedToUserLine] is indexed by `wrappedLine - 1` (1-based wrapped lines).
 */
data class WrappedGlsl(
    val source: String,
    val headerLineCount: Int,
    val wrappedToUserLine: IntArray,
) {
    fun mapWrappedLineToUserLine(wrappedLine: Int): Int {
        if (wrappedToUserLine.isEmpty()) return maxOf(1, wrappedLine - headerLineCount)
        if (wrappedLine < 1) return 1
        if (wrappedLine > wrappedToUserLine.size) return wrappedToUserLine.last()
        return wrappedToUserLine[wrappedLine - 1]
    }

    override fun equals(other: Any?): Boolean =
        other is WrappedGlsl &&
            source == other.source &&
            headerLineCount == other.headerLineCount &&
            wrappedToUserLine.contentEquals(other.wrappedToUserLine)

    override fun hashCode(): Int {
        var r = source.hashCode()
        r = 31 * r + headerLineCount
        r = 31 * r + wrappedToUserLine.contentHashCode()
        return r
    }
}

/** Result of validation + wrapping. */
sealed interface GlslValidationResult {
    data class Valid(
        /** Fully wrapped `#version 300 es` fragment shader. */
        val wrappedSource: String,
        /** Comment-stripped, annotation-stripped user source. */
        val sanitizedSource: String,
        val params: List<GlslParam>,
        val wrappedGlsl: WrappedGlsl? = null,
    ) : GlslValidationResult

    data class Invalid(
        val errors: List<GlslError>,
        /** Best-effort wrapped source (not safe to compile). */
        val wrappedSource: String? = null,
    ) : GlslValidationResult
}

object GlslSandboxValidator {
    /** Fully wrapped output targets the FullscreenQuadEs3 contract. */
    const val VERSION_DIRECTIVE: String = "#version 300 es"
    const val CONTRACT_INPUT: String = "in vec2 vUv;"
    const val CONTRACT_OUTPUT: String = "out vec4 fragColor;"

    /** Max total nested-for iteration product. */
    const val MAX_LOOP_ITERATION_PRODUCT: Long = 256L

    /** Max nested `for` depth. */
    const val MAX_LOOP_DEPTH: Int = 2

    /** Extensions that are never permitted in the sandbox. */
    val BANNED_EXTENSIONS: Set<String>
        get() = SafeGlslPreprocessor.BANNED_EXTENSIONS

    private val annotationRegex =
        Regex("""@(slider|color|point2d)\s*\(([^)]*)\)""", RegexOption.IGNORE_CASE)

    /** Strip block comments (incl. nested-safe simple scan) then `//` line comments. */
    fun stripComments(source: String): String {
        val sb = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            // Line comment
            if (c == '/' && i + 1 < n && source[i + 1] == '/') {
                // Skip to end of line (keep newline)
                while (i < n && source[i] != '\n') i++
                continue
            }
            // Block comment
            if (c == '/' && i + 1 < n && source[i + 1] == '*') {
                i += 2
                while (i + 1 < n && !(source[i] == '*' && source[i + 1] == '/')) {
                    // Preserve newlines inside block comments for line accuracy.
                    if (source[i] == '\n') sb.append('\n')
                    i++
                }
                i = (i + 2).coerceAtMost(n)
                continue
            }
            // String literal: keep verbatim (GLSL has no string literals, but be safe)
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /**
     * Validate [source] and produce a wrapped `#version 300 es` shader.
     * @param userUniforms optional extra uniform declarations injected verbatim.
     */
    fun validate(
        source: String,
        userUniforms: String = "",
    ): GlslValidationResult {
        val errors = ArrayList<GlslError>()

        // Annotations (incl. // @param) are parsed from the ORIGINAL
        // pre-adaptation source so ShaderToy comment stripping cannot lose them.
        val annotationsFromOriginal = extractAnnotations(source)

        // -1. ShaderToy adaptation FIRST (single canonical pipeline):
        //     ShaderToyAdapter.adapt -> SafeGlslPreprocessor.preprocess -> validation.
        //     Adapted output still obeys every UGC DoS ceiling below.
        var wasShaderToy = false
        var prependedLineCount = 0
        val adaptedSource =
            when (val adaptation = ShaderToyAdapter.adapt(source)) {
                is ShaderToyAdaptResult.Ok -> {
                    wasShaderToy = adaptation.wasShaderToy
                    prependedLineCount = adaptation.prependedLineCount
                    adaptation.source
                }

                is ShaderToyAdaptResult.Unsupported -> {
                    return GlslValidationResult.Invalid(
                        errors = adaptation.errors.sortedBy { it.line },
                        wrappedSource = null,
                    )
                }
            }

        // 0. Bounded preprocessing: #define expansion, #include/##/extension bans,
        //    32 KB source / 64 defines / depth 2 / 64 KB expanded ceilings.
        val preprocessed = SafeGlslPreprocessor.preprocess(adaptedSource)
        if (preprocessed is SafeGlslPreprocessResult.Error) {
            val noComments = stripComments(adaptedSource)
            val params = mergeParams(annotationsFromOriginal + extractAnnotations(noComments))
            return GlslValidationResult.Invalid(
                errors =
                    remapShaderToyLines(preprocessed.errors, prependedLineCount, wasShaderToy)
                        .sortedBy { it.line },
                wrappedSource = wrap(sanitizeBody(noComments), params, userUniforms),
            )
        }
        val original = (preprocessed as SafeGlslPreprocessResult.Ok).source

        // 1. Strip comments (annotations parsed from original + stripped).
        val noComments = stripComments(original)
        val annotationsFromRaw = annotationsFromOriginal
        val annotationsFromStripped = extractAnnotations(noComments)

        // 2. Block banned extensions.
        scanLines(noComments) { lineNo, line ->
            val extMatch = Regex("""^\s*#\s*extension\s+(\S+)\s*:\s*(\S+)""").find(line)
            if (extMatch != null) {
                val name = extMatch.groupValues[1].trim()
                val behavior = extMatch.groupValues[2].trim()
                if (isBannedExtension(name) || behavior.equals("require", ignoreCase = true) ||
                    behavior.equals("enable", ignoreCase = true)
                ) {
                    errors.add(GlslError(lineNo, "banned `#extension $name`", line.trim()))
                }
            }
        }

        // 3/4. Loop analysis on comment-stripped source.
        val loopIssues = analyzeLoops(noComments)
        errors.addAll(loopIssues)

        // Parse params (merge raw-comment + stripped, dedupe by name+type).
        val params = mergeParams(annotationsFromStripped + annotationsFromRaw + parseInlineUniformParams(noComments))

        // Build sanitized source: strip `#version`, `#extension`, `#define`, annotations.
        val sanitized = sanitizeBody(noComments)

        if (errors.isNotEmpty()) {
            return GlslValidationResult.Invalid(
                errors =
                    remapShaderToyLines(errors, prependedLineCount, wasShaderToy)
                        .sortedBy { it.line },
                wrappedSource = wrap(sanitized, params, userUniforms),
            )
        }

        val wrappedGlsl =
            wrapWithLineMap(
                sanitizedUserSource = sanitized,
                params = params,
                userUniforms = userUniforms,
                shaderToyPrependedLines = if (wasShaderToy) prependedLineCount else 0,
            )
        return GlslValidationResult.Valid(
            wrappedSource = wrappedGlsl.source,
            sanitizedSource = sanitized.trimEnd(),
            params = params,
            wrappedGlsl = wrappedGlsl,
        )
    }

    /** Convenience: wrapped shader or null. */
    fun wrappedSourceOrNull(source: String): String? =
        when (val r = validate(source)) {
            is GlslValidationResult.Valid -> r.wrappedSource
            is GlslValidationResult.Invalid -> null
        }

    // ------------------------------------------------------------------
    // Annotation parsing
    // ------------------------------------------------------------------

    private val paramAnnotationRegex =
        Regex(
            """//\s*@param\s+(float|int|bool|vec2|vec3|vec4|color)\s+(\w+)([^\n]*)""",
            RegexOption.IGNORE_CASE,
        )

    /** Parses `// @param <type> <name> <default...> [min] [max]` annotations. */
    fun extractParamAnnotations(source: String): List<GlslParam> {
        val out = ArrayList<GlslParam>()
        for (match in paramAnnotationRegex.findAll(source)) {
            val kind = match.groupValues[1].lowercase()
            val name = match.groupValues[2]
            if (name.isEmpty()) continue
            val tokens =
                match.groupValues[3]
                    .trim()
                    .split(Regex("[,\\s]+"))
                    .filter { it.isNotEmpty() }
            val numbers =
                tokens.mapNotNull { token ->
                    when (token.lowercase()) {
                        "true" -> 1f
                        "false" -> 0f
                        else -> token.toFloatOrNull()
                    }
                }

            fun num(
                idx: Int,
                fallback: Float,
            ): Float = numbers.getOrNull(idx) ?: fallback
            when (kind) {
                "float" -> {
                    val def = num(0, 0f)
                    out.add(
                        GlslParam(
                            name,
                            GlslParamType.FLOAT,
                            "float",
                            listOf(def),
                            num(1, 0f),
                            num(2, 1f),
                        ),
                    )
                }

                "int" -> {
                    val def = num(0, 0f)
                    out.add(
                        GlslParam(
                            name,
                            GlslParamType.INT,
                            "int",
                            listOf(def),
                            num(1, 0f),
                            num(2, 1f),
                        ),
                    )
                }

                "bool" -> {
                    val def = num(0, 0f)
                    out.add(GlslParam(name, GlslParamType.BOOL, "bool", listOf(def), 0f, 1f))
                }

                "vec2" -> {
                    out.add(
                        GlslParam(
                            name,
                            GlslParamType.VEC2,
                            "vec2",
                            listOf(num(0, 0f), num(1, 0f)),
                            num(2, 0f),
                            num(3, 1f),
                        ),
                    )
                }

                "vec3" -> {
                    out.add(
                        GlslParam(
                            name,
                            GlslParamType.VEC3,
                            "vec3",
                            listOf(num(0, 0f), num(1, 0f), num(2, 0f)),
                            num(3, 0f),
                            num(4, 1f),
                        ),
                    )
                }

                "vec4" -> {
                    out.add(
                        GlslParam(
                            name,
                            GlslParamType.VEC4,
                            "vec4",
                            listOf(num(0, 0f), num(1, 0f), num(2, 0f), num(3, 0f)),
                            num(4, 0f),
                            num(5, 1f),
                        ),
                    )
                }

                "color" -> {
                    out.add(
                        GlslParam(
                            name,
                            GlslParamType.COLOR,
                            "vec3",
                            listOf(num(0, 1f), num(1, 1f), num(2, 1f)),
                            num(3, 0f),
                            num(4, 1f),
                        ),
                    )
                }
            }
        }
        return out
    }

    private fun extractAnnotations(source: String): List<GlslParam> {
        val out = ArrayList<GlslParam>()
        out.addAll(extractParamAnnotations(source))
        for (match in annotationRegex.findAll(source)) {
            val kind = match.groupValues[1].lowercase()
            val args =
                match.groupValues[2]
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            // Bind name: scan forward for `uniform <type> <name>`, or backward on same line.
            val name =
                findUniformName(source, match.range.last + 1) ?: findUniformNameBefore(source, match.range.first)
                    ?: continue
            val parsed =
                when (kind) {
                    "slider" -> {
                        val min = args.getOrNull(0)?.toFloatOrNull() ?: 0f
                        val max = args.getOrNull(1)?.toFloatOrNull() ?: 1f
                        val def = args.getOrNull(2)?.toFloatOrNull() ?: min
                        GlslParam(name, GlslParamType.SLIDER, "float", listOf(def), min, max)
                    }

                    "color" -> {
                        val r = args.getOrNull(0)?.toFloatOrNull() ?: 1f
                        val g = args.getOrNull(1)?.toFloatOrNull() ?: 1f
                        val b = args.getOrNull(2)?.toFloatOrNull() ?: 1f
                        GlslParam(name, GlslParamType.COLOR, "vec3", listOf(r, g, b), 0f, 1f)
                    }

                    "point2d" -> {
                        val x = args.getOrNull(0)?.toFloatOrNull() ?: 0.5f
                        val y = args.getOrNull(1)?.toFloatOrNull() ?: 0.5f
                        GlslParam(name, GlslParamType.POINT2D, "vec2", listOf(x, y), 0f, 1f)
                    }

                    else -> {
                        continue
                    }
                }
            out.add(parsed)
        }
        return out
    }

    private fun findUniformName(
        source: String,
        fromIndex: Int,
    ): String? {
        // Look ahead on the SAME line only for `uniform <type> <name>`.
        val end = source.indexOf('\n', fromIndex).let { if (it < 0) source.length else it }
        val region = source.substring(fromIndex, end)
        val re = Regex("""\buniform\s+(?:highp\s+|mediump\s+|lowp\s+)?\w+\s+(\w+)""")
        return re.find(region)?.groupValues?.getOrNull(1)
    }

    private fun findUniformNameBefore(
        source: String,
        annotationStart: Int,
    ): String? {
        val lineStart = source.lastIndexOf('\n', annotationStart - 1).let { if (it < 0) 0 else it + 1 }
        val region = source.substring(lineStart, annotationStart)
        val re = Regex("""\buniform\s+(?:highp\s+|mediump\s+|lowp\s+)?\w+\s+(\w+)""")
        return re.find(region)?.groupValues?.getOrNull(1)
    }

    /** Custom params can also be declared as `@slider`-less uniforms with explicit names. */
    private fun parseInlineUniformParams(source: String): List<GlslParam> {
        // We only emit params for annotated uniforms; plain uniforms are user-managed.
        return emptyList()
    }

    private fun mergeParams(params: List<GlslParam>): List<GlslParam> {
        val seen = LinkedHashMap<String, GlslParam>()
        for (p in params) {
            val key = p.name + ":" + p.type.name
            if (!seen.containsKey(key)) seen[key] = p
        }
        return seen.values.toList()
    }

    // ------------------------------------------------------------------
    // Sanitizing
    // ------------------------------------------------------------------

    /** 1-to-1 line-preserving sanitize: directive lines become empty lines. */
    private fun sanitizeBody(noComments: String): String {
        val lines = noComments.lines()
        val out = ArrayList<String>(lines.size)
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#version") ||
                Regex("""^#\s*extension\b""").containsMatchIn(trimmed) ||
                Regex("""^#\s*define\b""").containsMatchIn(trimmed)
            ) {
                out.add("")
                continue
            }
            // Strip standalone annotation tokens (and trailing ones).
            val cleaned = annotationRegex.replace(line, "").trimEnd()
            out.add(cleaned)
        }
        return out.joinToString("\n")
    }

    /** Wrap user snippet into `#version 300 es` + FullscreenQuadEs3 contract. */
    fun wrap(
        sanitizedUserSource: String,
        params: List<GlslParam> = emptyList(),
        userUniforms: String = "",
    ): String = wrapWithLineMap(sanitizedUserSource, params, userUniforms).source

    /**
     * Wrap with an exact wrapped-line -> user-line map. Leading blank/directive
     * lines are preserved (`trimEnd` only) so both native shaders starting with
     * `// @param`/`#version` and ShaderToy shaders (via [shaderToyPrependedLines]
     * from `ShaderToyAdaptResult.Ok.prependedLineCount`) map 1-to-1.
     */
    fun wrapWithLineMap(
        sanitizedUserSource: String,
        params: List<GlslParam> = emptyList(),
        userUniforms: String = "",
        shaderToyPrependedLines: Int = 0,
    ): WrappedGlsl {
        val body = sanitizedUserSource.trimEnd()
        val header = ArrayList<String>()
        header.add(VERSION_DIRECTIVE)
        header.add("precision highp float;")
        header.add("precision highp int;")
        header.add(CONTRACT_INPUT)
        header.add(CONTRACT_OUTPUT)
        // Injected custom uniforms, skipping any the user already declared.
        for (p in params) {
            val declared =
                Regex(
                    """\buniform\s+(?:highp\s+|mediump\s+|lowp\s+)?""" +
                        Regex.escape(p.glslType) +
                        """\s+""" + Regex.escape(p.name) + """\s*(?:\[[^\]]*\])?\s*;""",
                ).containsMatchIn(body)
            if (!declared) header.add("uniform ${p.glslType} ${p.name};")
        }
        if (userUniforms.isNotBlank()) header.addAll(userUniforms.trimEnd().lines())
        val headerLineCount = header.size

        val hasMain = Regex("""\bvoid\s+main\s*\(""").containsMatchIn(body)
        val bodyLines = if (body.isEmpty()) emptyList() else body.lines()
        val wrappedLines = ArrayList<String>(header)
        if (hasMain) {
            wrappedLines.addAll(bodyLines)
        } else {
            wrappedLines.add("void main() {")
            wrappedLines.addAll(bodyLines)
            wrappedLines.add("}")
        }

        fun userLineForSanitized(sanitizedLine: Int): Int = maxOf(1, sanitizedLine - shaderToyPrependedLines)

        val map = IntArray(wrappedLines.size)
        for (w in wrappedLines.indices) {
            map[w] =
                when {
                    w < headerLineCount -> {
                        1
                    }

                    hasMain -> {
                        userLineForSanitized(w - headerLineCount + 1)
                    }

                    w == headerLineCount -> {
                        userLineForSanitized(1)
                    }

                    w <= headerLineCount + bodyLines.size -> {
                        userLineForSanitized(w - headerLineCount)
                    }

                    else -> {
                        userLineForSanitized(maxOf(1, bodyLines.size))
                    }
                }
        }
        return WrappedGlsl(
            source = wrappedLines.joinToString("\n") + "\n",
            headerLineCount = headerLineCount,
            wrappedToUserLine = map,
        )
    }

    private fun remapShaderToyLines(
        errors: List<GlslError>,
        prependedLineCount: Int,
        wasShaderToy: Boolean,
    ): List<GlslError> =
        if (!wasShaderToy || prependedLineCount <= 0) {
            errors
        } else {
            errors.map { it.copy(line = maxOf(1, it.line - prependedLineCount)) }
        }

    // ------------------------------------------------------------------
    // Loop analysis
    // ------------------------------------------------------------------

    /** Rejects unbounded while/do; caps nested-for product <= 256 & depth <= 2. */
    fun analyzeLoops(noComments: String): List<GlslError> {
        val errors = ArrayList<GlslError>()
        val lines = noComments.lines()

        // Reject unbounded loops.
        scanLines(noComments) { lineNo, line ->
            // `while (...) {` as a loop (not do-while tail we also reject anyway)
            if (Regex("""\bwhile\s*\(""").containsMatchIn(line)) {
                errors.add(GlslError(lineNo, "unbounded `while` loops are rejected in the GLSL sandbox", line.trim()))
            }
            if (Regex("""\bdo\b""").containsMatchIn(line) &&
                !Regex("""\bwhile\b""").containsMatchIn(line.substringAfter("do"))
            ) {
                // `do { ... } while` -> caught by while too; flag `do`.
                errors.add(GlslError(lineNo, "unbounded `do` loops are rejected in the GLSL sandbox", line.trim()))
            } else if (Regex("""\bdo\s*\{""").containsMatchIn(line)) {
                errors.add(GlslError(lineNo, "unbounded `do` loops are rejected in the GLSL sandbox", line.trim()))
            }
        }

        // Find `for` headers and estimate iteration counts + nesting.
        val forMatches = Regex("""\bfor\s*\(""").findAll(noComments).toList()

        data class ForInfo(
            val line: Int,
            val count: Long?,
            val startIndex: Int,
            val endIndex: Int,
        )

        val infos = ArrayList<ForInfo>()
        for (m in forMatches) {
            val openParen = noComments.indexOf('(', m.range.first)
            val closeParen = findMatchingParen(noComments, openParen)
            if (closeParen < 0) {
                errors.add(
                    GlslError(
                        lineOf(noComments, m.range.first),
                        "malformed `for` header",
                        noComments.substring(
                            m.range.first,
                            minOf(
                                noComments.length,
                                m.range.first + 40,
                            ),
                        ),
                    ),
                )
                continue
            }
            val header = noComments.substring(openParen + 1, closeParen)
            val lineNo = lineOf(noComments, m.range.first)
            val count = estimateForCount(header)
            if (count == null) {
                errors.add(
                    GlslError(lineNo, "unbounded `for` loop; require integer literal bound + step", header.trim()),
                )
            }
            // Find body braces to compute nesting + product.
            val bodyStart = skipWhitespace(noComments, closeParen + 1)
            val bodyEnd =
                if (bodyStart < noComments.length && noComments[bodyStart] == '{') {
                    findMatchingBrace(noComments, bodyStart)
                } else {
                    // single-statement body
                    findStatementEnd(noComments, bodyStart)
                }
            infos.add(ForInfo(lineNo, count, m.range.first, if (bodyEnd < 0) noComments.length else bodyEnd))
        }

        // Nesting depth + product. Simple interval nesting.
        for (info in infos) {
            var depth = 1
            var product = info.count ?: 1L
            for (other in infos) {
                if (other === info) continue
                if (other.startIndex > info.startIndex && other.startIndex < info.endIndex) {
                    depth++
                    product *= (other.count ?: 1L)
                }
            }
            if (depth > MAX_LOOP_DEPTH) {
                errors.add(GlslError(info.line, "nested `for` depth $depth exceeds max $MAX_LOOP_DEPTH", ""))
            }
            if (info.count != null && product > MAX_LOOP_ITERATION_PRODUCT) {
                errors.add(
                    GlslError(
                        info.line,
                        "nested `for` iteration product $product exceeds max $MAX_LOOP_ITERATION_PRODUCT",
                        "",
                    ),
                )
            }
        }

        // De-dup identical errors.
        return errors.distinct()
    }

    /** Estimate integer iteration count for a `for` header, or null if unbounded. */
    fun estimateForCount(header: String): Long? {
        val parts = splitTopLevel(header, ';')
        if (parts.size < 3) return null
        val init = parts[0].trim()
        val cond = parts[1].trim()
        val incr = parts[2].trim()

        // init: `int i = X` or `i = X`
        val initMatch = Regex("""(?:int|uint|long)?\s*\w+\s*=\s*(-?\d+)""").find(init)
        val start = initMatch?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return null
        val varName =
            Regex("""\w+\s*=\s*-?\d+""").find(init)?.value?.substringBefore('=')?.trim()?.takeLastWhile {
                it.isLetterOrDigit() ||
                    it == '_'
            }
                ?: Regex("""\b(\w+)\s*=""").find(init)?.groupValues?.getOrNull(1)
                ?: return null

        // cond: `i < N`, `i <= N`, `i > N`, `i >= N`
        val condMatch = Regex("""(\w+)\s*(<=|>=|<|>)\s*(-?\d+)""").find(cond) ?: return null
        if (condMatch.groupValues[1] != varName) return null
        val op = condMatch.groupValues[2]
        val bound = condMatch.groupValues[3].toLongOrNull() ?: return null

        // incr: `i++`, `++i`, `i--`, `--i`, `i += k`, `i -= k`, `i = i + k`
        val step: Long
        val stepMatch = Regex("""(\w+)\s*([+\-])=\s*(\d+)""").find(incr)
        when {
            incr.contains("++") -> {
                step = 1
            }

            incr.contains("--") -> {
                step = -1
            }

            stepMatch != null -> {
                step =
                    stepMatch.groupValues[3].toLongOrNull()?.let { if (stepMatch.groupValues[2] == "-") -it else it }
                        ?: return null
            }

            Regex("""\w+\s*=\s*\w+\s*\+\s*(\d+)""").find(incr) != null -> {
                step =
                    Regex("""\w+\s*=\s*\w+\s*\+\s*(\d+)""").find(incr)!!.groupValues[1].toLongOrNull() ?: return null
            }

            else -> {
                return null
            }
        }
        if (step == 0L) return null

        // Iteration count.
        return when (op) {
            "<" -> {
                if (step <= 0) return null
                val dist = bound - start
                if (dist <= 0) 0L else ((dist + step - 1) / step)
            }

            "<=" -> {
                if (step <= 0) return null
                val dist = bound - start + 1
                if (dist <= 0) 0L else ((dist + step - 1) / step)
            }

            ">" -> {
                if (step >= 0) return null
                val dist = start - bound
                if (dist <= 0) 0L else ((dist + (-step) - 1) / (-step))
            }

            ">=" -> {
                if (step >= 0) return null
                val dist = start - bound + 1
                if (dist <= 0) 0L else ((dist + (-step) - 1) / (-step))
            }

            else -> {
                null
            }
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun isBannedExtension(name: String): Boolean = SafeGlslPreprocessor.isBannedExtension(name)

    private fun scanLines(
        text: String,
        action: (lineNo: Int, line: String) -> Unit,
    ) {
        text.lines().forEachIndexed { idx, line -> action(idx + 1, line) }
    }

    private fun lineOf(
        text: String,
        index: Int,
    ): Int {
        var line = 1
        var i = 0
        val end = index.coerceAtMost(text.length)
        while (i < end) {
            if (text[i] == '\n') line++
            i++
        }
        return line
    }

    private fun findMatchingParen(
        text: String,
        openIndex: Int,
    ): Int {
        if (openIndex < 0 || openIndex >= text.length || text[openIndex] != '(') return -1
        var depth = 0
        var i = openIndex
        while (i < text.length) {
            when (text[i]) {
                '(' -> {
                    depth++
                }

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun findMatchingBrace(
        text: String,
        openIndex: Int,
    ): Int {
        if (openIndex < 0 || openIndex >= text.length || text[openIndex] != '{') return -1
        var depth = 0
        var i = openIndex
        while (i < text.length) {
            when (text[i]) {
                '{' -> {
                    depth++
                }

                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun findStatementEnd(
        text: String,
        start: Int,
    ): Int {
        var i = start
        while (i < text.length && text[i] != ';' && text[i] != '}') i++
        return if (i < text.length) i else text.length
    }

    private fun skipWhitespace(
        text: String,
        start: Int,
    ): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun splitTopLevel(
        s: String,
        delim: Char,
    ): List<String> {
        val parts = ArrayList<String>()
        var depth = 0
        val cur = StringBuilder()
        for (c in s) {
            when (c) {
                '(', '[', '{' -> {
                    depth++
                    cur.append(c)
                }

                ')', ']', '}' -> {
                    depth--
                    cur.append(c)
                }

                delim -> {
                    if (depth == 0) {
                        parts.add(cur.toString())
                        cur.clear()
                    } else {
                        cur.append(c)
                    }
                }

                else -> {
                    cur.append(c)
                }
            }
        }
        parts.add(cur.toString())
        return parts
    }
}
