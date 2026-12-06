/*
 * Kinetix3D Studio — core-model
 * Sub-millisecond deterministic mode-aware operator search.
 *
 * Matches [KinetixOperatorSchema.displayName], id, [OperatorCategory],
 * [KinetixOperatorSchema.searchSynonyms], [PluginOperatorDescriptor.tags], and
 * every [ModeSpec.label]/[ModeSpec.modeId]. Ranking: exact > prefix > token/fuzzy;
 * mode-level hits report [OperatorSearchHit.matchedModeId].
 */

package com.kinetix3d.model

/** One search result; [matchedModeId] names the [ModeSpec] that produced the best match, if any. */
data class OperatorSearchHit(
    val schema: KinetixOperatorSchema,
    val matchedModeId: String?,
    val score: Int,
)

class OperatorSearchIndex(
    private val descriptors: List<PluginOperatorDescriptor>,
) {
    constructor(registry: KinetixPluginRegistry) : this(registry.descriptors())

    private val entries: List<IndexedEntry> =
        descriptors.map { descriptor ->
            val schema = descriptor.schema
            val operatorFields =
                buildList {
                    add(schema.id)
                    add(schema.displayName)
                    add(schema.category.name)
                    addAll(schema.searchSynonyms)
                    addAll(descriptor.tags)
                }.filter { it.isNotBlank() }.map { normalize(it) }
            val modes =
                schema.modes.map { mode ->
                    IndexedMode(
                        modeId = mode.modeId,
                        fields = listOf(mode.modeId, mode.label).filter { it.isNotBlank() }.map { normalize(it) },
                    )
                }
            IndexedEntry(schema, operatorFields, modes)
        }

    /** Deterministic ranked search; empty/blank query returns no hits. */
    fun search(query: String): List<OperatorSearchHit> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isEmpty()) return emptyList()
        val queryTokens = tokenize(normalizedQuery)

        val hits =
            entries.mapNotNull { entry ->
                var bestScore = 0
                var bestMode: String? = null
                var bestModeWins = false

                entry.operatorFields.forEach { field ->
                    val score = matchScore(field, normalizedQuery, queryTokens)
                    if (score > bestScore) {
                        bestScore = score
                        bestMode = null
                        bestModeWins = false
                    }
                }
                entry.modes.forEach { mode ->
                    mode.fields.forEach { field ->
                        val score = matchScore(field, normalizedQuery, queryTokens)
                        if (score > 0 && (score > bestScore || (score == bestScore && !bestModeWins))) {
                            bestScore = score
                            bestMode = mode.modeId
                            bestModeWins = true
                        }
                    }
                }
                if (bestScore <= 0) null else OperatorSearchHit(entry.schema, bestMode, bestScore)
            }

        return hits.sortedWith(
            compareByDescending<OperatorSearchHit> { it.score }
                .thenBy { if (it.matchedModeId == null) 1 else 0 }
                .thenBy { it.schema.id }
                .thenBy { it.matchedModeId ?: "" },
        )
    }

    private data class IndexedMode(
        val modeId: String,
        val fields: List<String>,
    )

    private data class IndexedEntry(
        val schema: KinetixOperatorSchema,
        val operatorFields: List<String>,
        val modes: List<IndexedMode>,
    )

    companion object {
        const val SCORE_EXACT: Int = 100
        const val SCORE_PREFIX: Int = 70
        const val SCORE_TOKEN_EXACT: Int = 45
        const val SCORE_TOKEN_PREFIX: Int = 40
        const val SCORE_SUBSTRING: Int = 25
        const val SCORE_FUZZY: Int = 10

        /** Build an index over [KinetixOperatorCatalog.all]. */
        fun fromCatalog(): OperatorSearchIndex = OperatorSearchIndex(KinetixPluginRegistry.fromCatalog().descriptors())

        /** lowercase; split camelCase; `-`, `_`, `.`, `/` become spaces. */
        fun normalize(input: String): String {
            val camelSplit = input.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            return camelSplit
                .lowercase()
                .replace(Regex("[\\-_.,/]+"), " ")
                .trim()
                .replace(Regex("\\s+"), " ")
        }

        fun tokenize(normalized: String): List<String> = normalized.split(' ').filter { it.isNotBlank() }

        internal fun matchScore(
            field: String,
            query: String,
            queryTokens: List<String>,
        ): Int {
            if (field.isEmpty() || query.isEmpty()) return 0
            if (field == query) return SCORE_EXACT
            if (field.startsWith(query)) return SCORE_PREFIX

            val fieldTokens = tokenize(field)
            if (queryTokens.isNotEmpty() && queryTokens.all { it in fieldTokens }) return SCORE_TOKEN_EXACT
            if (queryTokens.isNotEmpty() &&
                queryTokens.all { qt -> fieldTokens.any { it.startsWith(qt) || qt.startsWith(it) } }
            ) {
                return SCORE_TOKEN_PREFIX
            }
            if (field.contains(query)) return SCORE_SUBSTRING
            if (isFuzzyMatch(fieldTokens, queryTokens)) return SCORE_FUZZY
            return 0
        }

        /** Bounded Levenshtein (≤1 edit on tokens of length ≥4) plus subsequence. */
        internal fun isFuzzyMatch(
            fieldTokens: List<String>,
            queryTokens: List<String>,
        ): Boolean {
            if (queryTokens.isEmpty()) return false
            return queryTokens.all { qt ->
                fieldTokens.any { ft ->
                    if (qt.length >= 4 && ft.length >= 4 &&
                        editDistanceAtMostOne(qt, ft)
                    ) {
                        true
                    } else {
                        isSubsequence(qt, ft)
                    }
                }
            }
        }

        private fun editDistanceAtMostOne(
            a: String,
            b: String,
        ): Boolean {
            if (kotlin.math.abs(a.length - b.length) > 1) return false
            if (a == b) return true
            var i = 0
            var j = 0
            var edits = 0
            while (i < a.length && j < b.length) {
                if (a[i] == b[j]) {
                    i++
                    j++
                } else {
                    edits++
                    if (edits > 1) return false
                    when {
                        a.length > b.length -> {
                            i++
                        }

                        a.length < b.length -> {
                            j++
                        }

                        else -> {
                            i++
                            j++
                        }
                    }
                }
            }
            if (i < a.length || j < b.length) edits++
            return edits <= 1
        }

        private fun isSubsequence(
            needle: String,
            haystack: String,
        ): Boolean {
            if (needle.isEmpty()) return true
            if (needle.length > haystack.length) return false
            var i = 0
            for (c in haystack) {
                if (i < needle.length && needle[i] == c) i++
            }
            return i == needle.length
        }
    }
}
