package com.example.data.remote.cloud

import androidx.annotation.Keep
import com.example.data.model.AiProviderType
import com.example.data.model.CloudRepoMetaSnapshot
import com.example.data.model.CollectionFolder
import com.example.data.model.StarredRepo
import com.example.data.model.VaultPreferences
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudPreferencesDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val githubPat: String = "",
    val aiProvider: String = AiProviderType.GEMINI.name,
    val aiApiKey: String = "",
    val aiModelId: String = AiProviderType.GEMINI.defaultModelId,
    val customBaseUrl: String = AiProviderType.OPENAI_COMPATIBLE.defaultEndpointUrl,
    val keepUnstarredWithNotes: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val prefsUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedProvider(): AiProviderType =
        enumValues<AiProviderType>().firstOrNull { it.name == aiProvider } ?: AiProviderType.GEMINI

    fun toVaultPreferences(preserveLocalSyncTimestamp: Long, preserveDismissedFlag: Boolean): VaultPreferences =
        VaultPreferences(
            githubPat = githubPat,
            aiProvider = resolvedProvider(),
            aiApiKey = aiApiKey,
            aiModelId = aiModelId.ifBlank { resolvedProvider().defaultModelId },
            customBaseUrl = customBaseUrl.ifBlank { AiProviderType.OPENAI_COMPATIBLE.defaultEndpointUrl },
            keepUnstarredWithNotes = keepUnstarredWithNotes,
            autoSyncEnabled = autoSyncEnabled,
            lastSyncTimestamp = preserveLocalSyncTimestamp,
            prefsUpdatedAtMillis = prefsUpdatedAtMillis,
            cloudAutoRestoreDismissed = preserveDismissedFlag
        )
}

@Keep
@IgnoreExtraProperties
data class CloudCollectionDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val iconName: String = "folder",
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCollectionFolder(): CollectionFolder = CollectionFolder(
        id = id,
        name = name,
        iconName = iconName.ifBlank { "folder" },
        updatedAtMillis = clientUpdatedAtMillis
    )
}

@Keep
@IgnoreExtraProperties
data class CloudRepoMetaDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val collectionId: String? = null,
    val aiSummary: String? = null,
    val aiTags: List<String> = emptyList(),
    val customTags: List<String> = emptyList(),
    val personalNote: String = "",
    val aiAnalyzed: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toSnapshotOrNull(): CloudRepoMetaSnapshot? {
        val numericId = id.toLongOrNull() ?: return null
        return CloudRepoMetaSnapshot(
            repoId = numericId,
            collectionId = collectionId?.takeIf { it.isNotBlank() },
            aiSummary = aiSummary?.takeIf { it.isNotBlank() },
            aiTags = aiTags,
            customTags = customTags,
            personalNote = personalNote,
            aiAnalyzed = aiAnalyzed,
            updatedAtMillis = clientUpdatedAtMillis
        )
    }
}

data class CloudBundle(
    val preferences: CloudPreferencesDoc?,
    val collections: List<CloudCollectionDoc>,
    val repoMeta: List<CloudRepoMetaDoc>
)

data class CloudUserIdentity(
    val uid: String,
    val displayName: String?,
    val email: String?
)

object CloudPayloadMapper {
    private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")

    fun isValidFirestoreId(id: String): Boolean =
        id.length in 1..128 && VALID_ID_REGEX.matches(id)

    fun sanitizeTagList(tags: List<String>, maxCount: Int): List<String> =
        tags.asSequence()
            .map { it.trim().take(64) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(maxCount)
            .toList()

    fun preferencesCreateMap(uid: String, prefs: VaultPreferences): Map<String, Any> = mapOf(
        "userId" to uid,
        "githubPat" to prefs.githubPat.take(512),
        "aiProvider" to prefs.aiProvider.name,
        "aiApiKey" to prefs.aiApiKey.take(512),
        "aiModelId" to prefs.aiModelId.take(128),
        "customBaseUrl" to prefs.customBaseUrl.take(512),
        "keepUnstarredWithNotes" to prefs.keepUnstarredWithNotes,
        "autoSyncEnabled" to prefs.autoSyncEnabled,
        "prefsUpdatedAtMillis" to prefs.prefsUpdatedAtMillis.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun preferencesUpdateMap(prefs: VaultPreferences): Map<String, Any> = mapOf(
        "githubPat" to prefs.githubPat.take(512),
        "aiProvider" to prefs.aiProvider.name,
        "aiApiKey" to prefs.aiApiKey.take(512),
        "aiModelId" to prefs.aiModelId.take(128),
        "customBaseUrl" to prefs.customBaseUrl.take(512),
        "keepUnstarredWithNotes" to prefs.keepUnstarredWithNotes,
        "autoSyncEnabled" to prefs.autoSyncEnabled,
        "prefsUpdatedAtMillis" to prefs.prefsUpdatedAtMillis.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun collectionCreateMap(
        uid: String,
        name: String,
        iconName: String,
        deleted: Boolean,
        updatedAtMillis: Long
    ): Map<String, Any> = mapOf(
        "userId" to uid,
        "name" to name.trim().ifBlank { "Folder" }.take(80),
        "iconName" to iconName.trim().ifBlank { "folder" }.take(40),
        "deleted" to deleted,
        "clientUpdatedAtMillis" to updatedAtMillis.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun collectionUpdateMap(
        name: String,
        iconName: String,
        deleted: Boolean,
        updatedAtMillis: Long
    ): Map<String, Any> = mapOf(
        "name" to name.trim().ifBlank { "Folder" }.take(80),
        "iconName" to iconName.trim().ifBlank { "folder" }.take(40),
        "deleted" to deleted,
        "clientUpdatedAtMillis" to updatedAtMillis.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    @Suppress("UNCHECKED_CAST")
    fun repoMetaCreateMap(
        uid: String,
        repo: StarredRepo
    ): Map<String, Any> {
        val validCol = repo.collectionId?.takeIf { isValidFirestoreId(it) }
        val cleanSummary = repo.aiSummary?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)
        return mapOf(
            "userId" to uid,
            "collectionId" to validCol,
            "aiSummary" to cleanSummary,
            "aiTags" to sanitizeTagList(repo.aiTags, 10),
            "customTags" to sanitizeTagList(repo.customTags, 30),
            "personalNote" to repo.personalNote.take(5000),
            "aiAnalyzed" to repo.isAiAnalyzed,
            "clientUpdatedAtMillis" to repo.metaUpdatedAtMillis.coerceAtLeast(0L),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }

    fun repoMetaUpdateMap(repo: StarredRepo): Map<String, Any> {
        val validCol = repo.collectionId?.takeIf { isValidFirestoreId(it) }
        val cleanSummary = repo.aiSummary?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)
        return mapOf(
            "collectionId" to (validCol ?: FieldValue.delete()),
            "aiSummary" to (cleanSummary ?: FieldValue.delete()),
            "aiTags" to sanitizeTagList(repo.aiTags, 10),
            "customTags" to sanitizeTagList(repo.customTags, 30),
            "personalNote" to repo.personalNote.take(5000),
            "aiAnalyzed" to repo.isAiAnalyzed,
            "clientUpdatedAtMillis" to repo.metaUpdatedAtMillis.coerceAtLeast(0L),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}
