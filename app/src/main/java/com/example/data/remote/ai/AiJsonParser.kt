package com.example.data.remote.ai

import com.example.data.model.StarredRepo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

@Serializable
data class SingleRepoAiResult(
    val summary: String = "",
    val tags: List<String> = emptyList()
)

@Serializable
data class BatchRepoAiItem(
    val id: Long,
    val summary: String = "",
    val tags: List<String> = emptyList()
)

@Serializable
data class AiSearchMatchDto(
    val id: Long,
    val reason: String = ""
)

object AiJsonParser {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    private val FENCE_START_REGEX = Regex("""^\s*```[a-zA-Z0-9_-]*\s*""")
    private val FENCE_END_REGEX = Regex("""\s*```\s*$""")

    fun stripMarkdownCodeFences(raw: String): String {
        return raw.trim()
            .replace(FENCE_START_REGEX, "")
            .replace(FENCE_END_REGEX, "")
            .trim()
    }

    private fun extractJsonObjectCandidate(raw: String): String {
        val cleaned = stripMarkdownCodeFences(raw)
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
    }

    private fun extractJsonArrayCandidate(raw: String): String {
        val cleaned = stripMarkdownCodeFences(raw)
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
    }

    fun normalizeTags(tags: List<String>): List<String> {
        return tags
            .map { tag ->
                tag.trim()
                    .removePrefix("#")
                    .lowercase()
                    .replace(Regex("""\s+"""), "-")
            }
            .filter { it.isNotBlank() }
            .distinct()
            .take(3)
    }

    fun parseSingleRepoResult(rawResponse: String): SingleRepoAiResult? {
        val candidate = extractJsonObjectCandidate(rawResponse)
        return runCatching {
            val parsed = json.decodeFromString(SingleRepoAiResult.serializer(), candidate)
            val cleanSummary = parsed.summary.trim()
            if (cleanSummary.isBlank() && parsed.tags.isEmpty()) return null
            parsed.copy(
                summary = cleanSummary,
                tags = normalizeTags(parsed.tags)
            )
        }.getOrNull()
    }

    /**
     * Defensively parses a batch JSON array of repo summaries/tags. If individual elements are
     * malformed, skips only those elements rather than failing the whole batch.
     */
    fun parseBatchRepoResults(
        rawResponse: String,
        onParseError: (String) -> Unit = {}
    ): List<BatchRepoAiItem> {
        val stripped = stripMarkdownCodeFences(rawResponse)
        val arrayElement: JsonArray = runCatching {
            val elem = json.parseToJsonElement(stripped)
            when (elem) {
                is JsonArray -> elem
                is JsonObject -> {
                    elem["results"]?.jsonArray
                        ?: elem["items"]?.jsonArray
                        ?: elem["repos"]?.jsonArray
                        ?: error("Expected JSON array")
                }
                else -> error("Expected JSON array")
            }
        }.getOrElse {
            val arrCandidate = extractJsonArrayCandidate(stripped)
            runCatching { json.parseToJsonElement(arrCandidate).jsonArray }
                .getOrElse { err ->
                    onParseError("Batch JSON parse failed: ${err.message}")
                    return emptyList()
                }
        }

        val results = mutableListOf<BatchRepoAiItem>()
        for (element in arrayElement) {
            runCatching {
                val obj = element.jsonObject
                val id = obj["id"]?.jsonPrimitive?.longOrNull
                    ?: error("Missing numeric id")
                val summary = obj["summary"]?.jsonPrimitive?.content?.trim().orEmpty()
                val tags = obj["tags"]?.jsonArray?.mapNotNull {
                    runCatching { it.jsonPrimitive.content }.getOrNull()
                }.orEmpty()

                if (summary.isNotBlank() || tags.isNotEmpty()) {
                    results += BatchRepoAiItem(
                        id = id,
                        summary = summary,
                        tags = normalizeTags(tags)
                    )
                }
            }.onFailure { err ->
                onParseError("Skipped malformed repo item in batch: ${err.message}")
            }
        }
        return results
    }

    fun parseAiSearchResults(
        rawResponse: String,
        onParseError: (String) -> Unit = {}
    ): List<AiSearchMatchDto> {
        val stripped = stripMarkdownCodeFences(rawResponse)
        val arrayElement: JsonArray = runCatching {
            val elem = json.parseToJsonElement(stripped)
            when (elem) {
                is JsonArray -> elem
                is JsonObject -> {
                    elem["matches"]?.jsonArray
                        ?: elem["results"]?.jsonArray
                        ?: elem["items"]?.jsonArray
                        ?: error("Expected JSON array")
                }
                else -> error("Expected JSON array")
            }
        }.getOrElse {
            val arrCandidate = extractJsonArrayCandidate(stripped)
            runCatching { json.parseToJsonElement(arrCandidate).jsonArray }
                .getOrElse { err ->
                    onParseError("AI Search JSON parse failed: ${err.message}")
                    return emptyList()
                }
        }

        val matches = mutableListOf<AiSearchMatchDto>()
        for (element in arrayElement) {
            runCatching {
                val obj = element.jsonObject
                val id = obj["id"]?.jsonPrimitive?.longOrNull ?: error("Missing id")
                val reason = obj["reason"]?.jsonPrimitive?.content?.trim().orEmpty()
                matches += AiSearchMatchDto(id = id, reason = reason)
            }.onFailure { err ->
                onParseError("Skipped malformed AI search item: ${err.message}")
            }
        }
        return matches.distinctBy { it.id }.take(15)
    }

    /**
     * Builds a compact plain-text index of all synced repos formatted as:
     * ID|name|language|tags|summary_or_description (each line truncated to ~140 chars).
     */
    fun buildCompactSearchIndex(repos: List<StarredRepo>): String {
        return repos.joinToString("\n") { repo ->
            val lang = repo.language?.takeIf { it.isNotBlank() } ?: "-"
            val tags = repo.allTags.take(3).joinToString(",").ifBlank { "-" }
            val summaryRaw = (repo.aiSummary?.takeIf { it.isNotBlank() } ?: repo.description.orEmpty())
                .replace("\n", " ")
                .replace("|", "/")
                .trim()
            val prefix = "${repo.id}|${repo.fullName}|$lang|$tags|"
            val remaining = (140 - prefix.length).coerceAtLeast(16)
            val truncatedSummary = if (summaryRaw.length > remaining) {
                summaryRaw.take(remaining - 1).trimEnd() + "…"
            } else {
                summaryRaw
            }
            (prefix + truncatedSummary).take(140)
        }
    }
}
