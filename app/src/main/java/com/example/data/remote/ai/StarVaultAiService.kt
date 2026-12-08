package com.example.data.remote.ai

import android.util.Log
import com.example.data.model.AiProviderType
import com.example.data.model.AiSearchResultItem
import com.example.data.model.StarredRepo
import com.example.data.model.VaultPreferences
import kotlinx.coroutines.delay

class StarVaultAiService(
    private val geminiProvider: AiProvider = GeminiAiProvider(),
    private val openAiProvider: AiProvider = OpenAiCompatibleProvider()
) {

    private fun providerFor(type: AiProviderType): AiProvider = when (type) {
        AiProviderType.GEMINI -> geminiProvider
        AiProviderType.OPENAI_COMPATIBLE -> openAiProvider
    }

    suspend fun testAiKey(prefs: VaultPreferences): Result<String> {
        val provider = providerFor(prefs.aiProvider)
        return provider.testKey(
            apiKey = prefs.aiApiKey,
            modelId = prefs.aiModelId,
            baseUrl = prefs.customBaseUrl
        )
    }

    suspend fun analyzeSingleRepo(
        repo: StarredRepo,
        existingTagVocabulary: List<String>,
        truncatedReadme: String?,
        prefs: VaultPreferences
    ): Result<SingleRepoAiResult> {
        val provider = providerFor(prefs.aiProvider)
        val systemPrompt = """
            You organize GitHub starred repositories.
            Respond ONLY with valid JSON matching:
            {"summary": "One crisp plain-English sentence explaining what this tool does and who it is for.", "tags": ["tag1", "tag2", "tag3"]}
            Rules:
            - Maximum 3 concise lowercase tags (use kebab-case if multi-word).
            - Reuse tags from the user's existing tag vocabulary whenever they fit.
            - No markdown fences, no commentary outside JSON.
        """.trimIndent()

        val vocabText = existingTagVocabulary.take(60).joinToString(", ").ifBlank { "(none yet)" }
        val userPrompt = buildString {
            appendLine("Repository: ${repo.fullName}")
            appendLine("Language: ${repo.language ?: "Unknown"}")
            appendLine("GitHub Description: ${repo.description ?: "(none)"}")
            appendLine("GitHub Topics: ${repo.githubTopics.joinToString(", ").ifBlank { "(none)" }}")
            appendLine("Existing User Tag Vocabulary: $vocabText")
            if (!truncatedReadme.isNullOrBlank()) {
                appendLine("README Excerpt:")
                appendLine(truncatedReadme)
            }
        }

        val responseResult = executeWithRetry {
            provider.generateJson(
                apiKey = prefs.aiApiKey,
                modelId = prefs.aiModelId,
                baseUrl = prefs.customBaseUrl,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt
            )
        }

        return responseResult.mapCatching { rawText ->
            AiJsonParser.parseSingleRepoResult(rawText)
                ?: error("AI returned invalid JSON for ${repo.fullName}")
        }
    }

    suspend fun analyzeRepoBatch(
        reposWithOptionalReadme: List<Pair<StarredRepo, String?>>,
        existingTagVocabulary: List<String>,
        prefs: VaultPreferences,
        maxRetries: Int = 3
    ): Result<List<BatchRepoAiItem>> {
        val provider = providerFor(prefs.aiProvider)
        val systemPrompt = """
            You organize GitHub starred repositories in batches.
            For EVERY repository provided, produce a JSON object in a JSON array:
            [{"id": 12345, "summary": "One crisp plain-English sentence explaining what this tool does and who it is for.", "tags": ["tag1", "tag2", "tag3"]}]
            Rules:
            - Return ONLY a valid JSON array. No markdown code fences.
            - Preserve each numeric "id" exactly.
            - Maximum 3 concise lowercase tags per repo (kebab-case).
            - Prefer reusing tags from the user's existing tag vocabulary when appropriate.
        """.trimIndent()

        val vocabText = existingTagVocabulary.take(60).joinToString(", ").ifBlank { "(none yet)" }
        val userPrompt = buildString {
            appendLine("Existing User Tag Vocabulary: $vocabText")
            appendLine()
            reposWithOptionalReadme.forEach { (repo, readme) ->
                appendLine("---")
                appendLine("ID: ${repo.id}")
                appendLine("Name: ${repo.fullName}")
                appendLine("Language: ${repo.language ?: "Unknown"}")
                appendLine("Description: ${repo.description ?: "(none)"}")
                appendLine("Topics: ${repo.githubTopics.joinToString(", ").ifBlank { "(none)" }}")
                if (!readme.isNullOrBlank()) {
                    appendLine("README Excerpt: $readme")
                }
            }
        }

        val responseResult = executeWithRetry(maxRetries = maxRetries) {
            provider.generateJson(
                apiKey = prefs.aiApiKey,
                modelId = prefs.aiModelId,
                baseUrl = prefs.customBaseUrl,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt
            )
        }

        return responseResult.map { rawText ->
            AiJsonParser.parseBatchRepoResults(rawText) { err ->
                Log.w(TAG, err)
            }
        }
    }

    suspend fun semanticSearch(
        query: String,
        repos: List<StarredRepo>,
        prefs: VaultPreferences
    ): Result<List<AiSearchResultItem>> {
        if (repos.isEmpty()) return Result.success(emptyList())
        val provider = providerFor(prefs.aiProvider)
        val compactIndex = AiJsonParser.buildCompactSearchIndex(repos)

        val systemPrompt = """
            You are a semantic search engine for a developer's GitHub starred repositories.
            Given a natural-language query and a pipe-delimited index (ID|name|language|tags|summary),
            return ONLY a JSON array of up to 15 best matching repositories ranked from best to worst:
            [{"id": 12345, "reason": "Short 1-sentence reason why this matches"}]
            Rules:
            - Return ONLY valid JSON array (empty array [] if nothing matches). No markdown fences.
            - Only use numeric IDs that exist in the index.
            - Keep each reason concise (1 short sentence).
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("User Query: ${query.trim()}")
            appendLine()
            appendLine("Repository Index:")
            appendLine(compactIndex)
        }

        val responseResult = executeWithRetry {
            provider.generateJson(
                apiKey = prefs.aiApiKey,
                modelId = prefs.aiModelId,
                baseUrl = prefs.customBaseUrl,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt
            )
        }

        val byId = repos.associateBy { it.id }
        return responseResult.map { rawText ->
            AiJsonParser.parseAiSearchResults(rawText) { err ->
                Log.w(TAG, err)
            }.mapNotNull { match ->
                val repo = byId[match.id] ?: return@mapNotNull null
                AiSearchResultItem(
                    repo = repo,
                    reason = match.reason.ifBlank { "Matches your query" }
                )
            }
        }
    }

    private suspend fun executeWithRetry(
        maxRetries: Int = 3,
        initialBackoffMs: Long = 2_000L,
        block: suspend () -> Result<String>
    ): Result<String> {
        var attempt = 0
        var backoffMs = initialBackoffMs
        while (true) {
            val result = block()
            if (result.isSuccess) return result
            val err = result.exceptionOrNull()
            val retryable = err is AiHttpException && (err.statusCode == 429 || err.statusCode == 503)
            if (!retryable || attempt >= maxRetries) {
                return result
            }
            attempt++
            Log.w(TAG, "AI provider returned HTTP ${err.statusCode}, retrying ($attempt/$maxRetries) in ${backoffMs}ms")
            delay(backoffMs)
            backoffMs *= 2
        }
    }

    companion object {
        private const val TAG = "StarVaultAiService"
    }
}
