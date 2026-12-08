package com.example.data.model

import kotlinx.serialization.Serializable

@Serializable
data class StarredRepo(
    // GitHub fields
    val id: Long,
    val fullName: String,
    val name: String,
    val owner: String,
    val description: String? = null,
    val htmlUrl: String,
    val language: String? = null,
    val stargazersCount: Int = 0,
    val githubTopics: List<String> = emptyList(),
    val updatedAt: String = "",
    val starredOrderIndex: Int = 0,
    // User & AI fields (must NEVER be overwritten by GitHub re-syncs)
    val aiSummary: String? = null,
    val aiTags: List<String> = emptyList(),
    val customTags: List<String> = emptyList(),
    val collectionId: String? = null,
    val personalNote: String = "",
    val isAiAnalyzed: Boolean = false,
    val isUnstarredOnGitHub: Boolean = false,
    val metaUpdatedAtMillis: Long = 0L
) {
    /**
     * Merges fresh GitHub metadata into an existing record while strictly preserving
     * all user-authored and AI-generated annotations.
     */
    fun mergeGitHubUpdate(incoming: StarredRepo): StarredRepo = copy(
        fullName = incoming.fullName,
        name = incoming.name,
        owner = incoming.owner,
        description = incoming.description,
        htmlUrl = incoming.htmlUrl,
        language = incoming.language,
        stargazersCount = incoming.stargazersCount,
        githubTopics = incoming.githubTopics,
        updatedAt = incoming.updatedAt,
        starredOrderIndex = incoming.starredOrderIndex,
        isUnstarredOnGitHub = false
    )

    fun hasOrganizationData(): Boolean =
        !aiSummary.isNullOrBlank() ||
            aiTags.isNotEmpty() ||
            customTags.isNotEmpty() ||
            !collectionId.isNullOrBlank() ||
            personalNote.isNotBlank() ||
            isAiAnalyzed

    val allTags: List<String>
        get() = (customTags + aiTags)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

    val displaySummary: String
        get() = aiSummary?.takeIf { it.isNotBlank() }
            ?: description?.takeIf { it.isNotBlank() }
            ?: "No description provided."
}

@Serializable
data class CollectionFolder(
    val id: String,
    val name: String,
    val iconName: String = "folder",
    val updatedAtMillis: Long = 0L
)

@Serializable
data class CloudRepoMetaSnapshot(
    val repoId: Long,
    val collectionId: String? = null,
    val aiSummary: String? = null,
    val aiTags: List<String> = emptyList(),
    val customTags: List<String> = emptyList(),
    val personalNote: String = "",
    val aiAnalyzed: Boolean = false,
    val updatedAtMillis: Long = 0L
)

@Serializable
enum class AiProviderType(
    val displayName: String,
    val defaultModelId: String,
    val defaultEndpointUrl: String
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultModelId = "gemini-3.5-flash-lite",
        defaultEndpointUrl = "https://generativelanguage.googleapis.com/v1beta"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible",
        defaultModelId = "gpt-4o-mini",
        defaultEndpointUrl = "https://api.openai.com/v1/chat/completions"
    )
}

data class GeminiModelPreset(
    val modelId: String,
    val badge: String
)

val geminiModelPresets = listOf(
    GeminiModelPreset("gemini-3.5-flash-lite", "Fast/Cheap"),
    GeminiModelPreset("gemini-3.8-flash", "Smarter"),
    GeminiModelPreset("gemini-flash-latest", "Latest")
)

@Serializable
data class VaultPreferences(
    val githubPat: String = "",
    val aiProvider: AiProviderType = AiProviderType.GEMINI,
    val aiApiKey: String = "",
    val aiModelId: String = AiProviderType.GEMINI.defaultModelId,
    val customBaseUrl: String = AiProviderType.OPENAI_COMPATIBLE.defaultEndpointUrl,
    val keepUnstarredWithNotes: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val lastSyncTimestamp: Long = 0L,
    val prefsUpdatedAtMillis: Long = 0L,
    val cloudAutoRestoreDismissed: Boolean = false
)

@Serializable
data class VaultLibrarySnapshot(
    val schemaVersion: Int = 1,
    val repos: List<StarredRepo> = emptyList(),
    val collections: List<CollectionFolder> = emptyList(),
    val hasRealSyncOccurred: Boolean = false,
    val isPreviewDismissed: Boolean = false,
    val lastSyncedAt: String? = null,
    val deletedCollectionIds: Map<String, Long> = emptyMap(),
    val pendingCloudRepoMeta: Map<Long, CloudRepoMetaSnapshot> = emptyMap()
)

data class AiSearchResultItem(
    val repo: StarredRepo,
    val reason: String
)

enum class SortOrder(val label: String, val shortLabel: String) {
    RECENTLY_STARRED("Recently Starred", "Recent"),
    MOST_STARS("Most Stars", "Stars"),
    ALPHABETICAL("A–Z", "A–Z")
}

enum class SearchMode(val label: String) {
    LOCAL("Local"),
    AI("AI")
}

sealed interface StarsFilter {
    data object All : StarsFilter
    data object Untagged : StarsFilter
    data class Collection(val id: String) : StarsFilter
    data class Tag(val tag: String) : StarsFilter
}
