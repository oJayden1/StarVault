package com.example.data.repository

import com.example.data.model.AiProviderType
import com.example.data.model.CloudRepoMetaSnapshot
import com.example.data.model.CollectionFolder
import com.example.data.model.StarredRepo
import com.example.data.model.VaultLibrarySnapshot
import com.example.data.model.VaultPreferences
import com.example.data.remote.cloud.CloudCollectionDoc
import com.example.data.remote.cloud.CloudPayloadMapper
import com.example.data.remote.cloud.CloudPreferencesDoc
import com.example.data.remote.cloud.CloudRepoMetaDoc

enum class CloudMergeMode {
    /** Non-destructive merge used on Sign-In or manual cloud sync. */
    INITIAL_MERGE,

    /** Live updates pushed from another device during an active signed-in session. */
    LIVE_REMOTE_UPDATE
}

data class CloudPrefsMergeResult(
    val merged: VaultPreferences,
    val shouldPushToCloud: Boolean
)

data class CloudLibraryMergeResult(
    val mergedSnapshot: VaultLibrarySnapshot,
    val foldersToPush: List<CollectionFolder>,
    val deletedTombstonesToPush: Map<String, Long>,
    val reposToPush: List<StarredRepo>,
    val existingRemoteCollectionIds: Set<String>,
    val existingRemoteRepoMetaIds: Set<String>
)

object CloudMergeEngine {

    fun mergePreferences(
        local: VaultPreferences,
        cloud: CloudPreferencesDoc?
    ): CloudPrefsMergeResult {
        if (cloud == null) {
            return CloudPrefsMergeResult(
                merged = local,
                shouldPushToCloud = true
            )
        }

        val cloudProvider = cloud.resolvedProvider()
        val mergedGithubPat = pickTokenField(
            localVal = local.githubPat,
            cloudVal = cloud.githubPat,
            localTs = local.prefsUpdatedAtMillis,
            cloudTs = cloud.prefsUpdatedAtMillis
        )
        val mergedAiApiKey = pickTokenField(
            localVal = local.aiApiKey,
            cloudVal = cloud.aiApiKey,
            localTs = local.prefsUpdatedAtMillis,
            cloudTs = cloud.prefsUpdatedAtMillis
        )

        val useCloudSettings = when {
            cloud.prefsUpdatedAtMillis > local.prefsUpdatedAtMillis -> true
            local.prefsUpdatedAtMillis > cloud.prefsUpdatedAtMillis -> false
            else -> cloud.aiApiKey.isNotBlank() || cloud.githubPat.isNotBlank()
        }

        val mergedProvider = if (useCloudSettings) cloudProvider else local.aiProvider
        val mergedModelId = if (useCloudSettings) {
            cloud.aiModelId.ifBlank { mergedProvider.defaultModelId }
        } else {
            local.aiModelId.ifBlank { mergedProvider.defaultModelId }
        }
        val mergedBaseUrl = if (useCloudSettings) {
            cloud.customBaseUrl.ifBlank { AiProviderType.OPENAI_COMPATIBLE.defaultEndpointUrl }
        } else {
            local.customBaseUrl.ifBlank { AiProviderType.OPENAI_COMPATIBLE.defaultEndpointUrl }
        }
        val mergedKeepUnstarred = if (useCloudSettings) {
            cloud.keepUnstarredWithNotes
        } else {
            local.keepUnstarredWithNotes
        }
        val mergedAutoSync = if (useCloudSettings) {
            cloud.autoSyncEnabled
        } else {
            local.autoSyncEnabled
        }

        val merged = local.copy(
            githubPat = mergedGithubPat,
            aiProvider = mergedProvider,
            aiApiKey = mergedAiApiKey,
            aiModelId = mergedModelId,
            customBaseUrl = mergedBaseUrl,
            keepUnstarredWithNotes = mergedKeepUnstarred,
            autoSyncEnabled = mergedAutoSync,
            prefsUpdatedAtMillis = maxOf(local.prefsUpdatedAtMillis, cloud.prefsUpdatedAtMillis)
        )

        val shouldPushToCloud =
            merged.githubPat != cloud.githubPat ||
                merged.aiApiKey != cloud.aiApiKey ||
                merged.aiProvider.name != cloud.aiProvider ||
                merged.aiModelId != cloud.aiModelId ||
                merged.customBaseUrl != cloud.customBaseUrl ||
                merged.keepUnstarredWithNotes != cloud.keepUnstarredWithNotes ||
                merged.autoSyncEnabled != cloud.autoSyncEnabled ||
                merged.prefsUpdatedAtMillis != cloud.prefsUpdatedAtMillis

        return CloudPrefsMergeResult(
            merged = merged,
            shouldPushToCloud = shouldPushToCloud
        )
    }

    private fun pickTokenField(
        localVal: String,
        cloudVal: String,
        localTs: Long,
        cloudTs: Long
    ): String = when {
        localVal.isBlank() && cloudVal.isNotBlank() -> cloudVal
        cloudVal.isBlank() && localVal.isNotBlank() -> localVal
        localVal == cloudVal -> localVal
        cloudTs > localTs -> cloudVal
        else -> localVal
    }

    fun mergeLibraryWithCloud(
        local: VaultLibrarySnapshot,
        cloudCollections: List<CloudCollectionDoc>,
        cloudRepoMeta: List<CloudRepoMetaDoc>,
        mode: CloudMergeMode
    ): CloudLibraryMergeResult {
        val existingRemoteColIds = cloudCollections.mapTo(HashSet()) { it.id }
        val existingRemoteMetaIds = cloudRepoMeta.mapTo(HashSet()) { it.id }

        val localColById = local.collections.associateBy { it.id }
        val cloudColById = cloudCollections.associateBy { it.id }
        val allColIds = (localColById.keys + local.deletedCollectionIds.keys + cloudColById.keys)

        val mergedCollections = mutableListOf<CollectionFolder>()
        val mergedDeletedCols = mutableMapOf<String, Long>()
        val foldersToPush = mutableListOf<CollectionFolder>()
        val deletedToPush = mutableMapOf<String, Long>()

        for (id in allColIds) {
            val localActive = localColById[id]
            val localDeletedTs = local.deletedCollectionIds[id]
            val cloudDoc = cloudColById[id]
            val cloudDeletedTs = cloudDoc?.takeIf { it.deleted }?.clientUpdatedAtMillis
            val cloudActive = cloudDoc?.takeIf { !it.deleted }

            val bestActive: CollectionFolder? = when {
                localActive != null && cloudActive != null -> {
                    if (cloudActive.clientUpdatedAtMillis > localActive.updatedAtMillis) {
                        cloudActive.toCollectionFolder()
                    } else {
                        localActive
                    }
                }
                localActive != null -> localActive
                cloudActive != null -> cloudActive.toCollectionFolder()
                else -> null
            }

            val maxDeletedTs = listOfNotNull(localDeletedTs, cloudDeletedTs).maxOrNull()
            val isDeletedWinner = maxDeletedTs != null &&
                (bestActive == null || maxDeletedTs >= bestActive.updatedAtMillis)

            if (isDeletedWinner && maxDeletedTs != null) {
                mergedDeletedCols[id] = maxDeletedTs
                if (cloudDoc == null || !cloudDoc.deleted || maxDeletedTs > cloudDoc.clientUpdatedAtMillis) {
                    deletedToPush[id] = maxDeletedTs
                }
            } else if (bestActive != null) {
                mergedCollections += bestActive
                val shouldPushFolder = when {
                    cloudDoc == null -> local.hasRealSyncOccurred || bestActive.updatedAtMillis > 0L
                    cloudDoc.deleted -> true
                    bestActive.name != cloudDoc.name ||
                        bestActive.iconName != cloudDoc.iconName ||
                        bestActive.updatedAtMillis > cloudDoc.clientUpdatedAtMillis -> true
                    else -> false
                }
                if (shouldPushFolder) {
                    foldersToPush += bestActive
                }
            }
        }

        val activeCollectionIds = mergedCollections.mapTo(HashSet()) { it.id }

        val cloudMetaByNumericId = cloudRepoMeta
            .mapNotNull { doc -> doc.toSnapshotOrNull()?.let { it.repoId to it } }
            .toMap()

        val reposToPush = mutableListOf<StarredRepo>()
        val matchedRepoIds = HashSet<Long>()

        val mergedRepos = local.repos.map { localRepo ->
            matchedRepoIds += localRepo.id
            val cloudMeta = cloudMetaByNumericId[localRepo.id]

            val mergedRepo = if (cloudMeta != null) {
                mergeSingleRepoMeta(localRepo, cloudMeta, mode)
            } else {
                localRepo
            }

            val sanitizedColId = mergedRepo.collectionId?.takeIf { colId ->
                colId in activeCollectionIds || colId !in mergedDeletedCols
            }
            val finalRepo = if (sanitizedColId != mergedRepo.collectionId) {
                mergedRepo.copy(collectionId = sanitizedColId)
            } else {
                mergedRepo
            }

            val hasSyncableOrg = finalRepo.hasOrganizationData() &&
                (local.hasRealSyncOccurred || finalRepo.metaUpdatedAtMillis > 0L)
            if (hasSyncableOrg) {
                val differsFromCloud = cloudMeta == null || repoDiffersFromCloud(finalRepo, cloudMeta)
                if (differsFromCloud && (cloudMeta == null || finalRepo.metaUpdatedAtMillis >= cloudMeta.updatedAtMillis)) {
                    reposToPush += finalRepo
                }
            }
            finalRepo
        }

        // Preserve cloud metadata for repos not yet fetched onto this device (e.g., before GitHub sync)
        val mergedPendingMeta = LinkedHashMap<Long, CloudRepoMetaSnapshot>(local.pendingCloudRepoMeta)
        matchedRepoIds.forEach { mergedPendingMeta.remove(it) }
        cloudMetaByNumericId.forEach { (repoId, cloudSnap) ->
            if (repoId !in matchedRepoIds) {
                val existingPending = mergedPendingMeta[repoId]
                mergedPendingMeta[repoId] = if (existingPending == null) {
                    cloudSnap
                } else {
                    mergePendingSnapshots(existingPending, cloudSnap, mode)
                }
            }
        }

        val updatedSnapshot = local.copy(
            repos = mergedRepos,
            collections = mergedCollections.sortedBy { it.name.lowercase() },
            deletedCollectionIds = mergedDeletedCols,
            pendingCloudRepoMeta = mergedPendingMeta
        )

        return CloudLibraryMergeResult(
            mergedSnapshot = updatedSnapshot,
            foldersToPush = foldersToPush,
            deletedTombstonesToPush = deletedToPush,
            reposToPush = reposToPush,
            existingRemoteCollectionIds = existingRemoteColIds,
            existingRemoteRepoMetaIds = existingRemoteMetaIds
        )
    }

    private fun mergeSingleRepoMeta(
        local: StarredRepo,
        cloud: CloudRepoMetaSnapshot,
        mode: CloudMergeMode
    ): StarredRepo {
        if (mode == CloudMergeMode.LIVE_REMOTE_UPDATE) {
            if (cloud.updatedAtMillis <= local.metaUpdatedAtMillis) {
                return local
            }
            return local.copy(
                collectionId = cloud.collectionId,
                aiSummary = cloud.aiSummary,
                aiTags = CloudPayloadMapper.sanitizeTagList(cloud.aiTags, 10),
                customTags = CloudPayloadMapper.sanitizeTagList(cloud.customTags, 30),
                personalNote = cloud.personalNote,
                isAiAnalyzed = cloud.aiAnalyzed,
                metaUpdatedAtMillis = cloud.updatedAtMillis
            )
        }

        // INITIAL_MERGE: Non-destructive union + preserve non-blank annotations
        val mergedCustomTags = CloudPayloadMapper.sanitizeTagList(
            local.customTags + cloud.customTags,
            maxCount = 30
        )
        val mergedAiTags = CloudPayloadMapper.sanitizeTagList(
            local.aiTags + cloud.aiTags,
            maxCount = 10
        )
        val mergedNote = when {
            local.personalNote.isBlank() -> cloud.personalNote
            cloud.personalNote.isBlank() -> local.personalNote
            local.personalNote == cloud.personalNote -> local.personalNote
            cloud.updatedAtMillis > local.metaUpdatedAtMillis -> cloud.personalNote
            else -> local.personalNote
        }
        val mergedSummary = when {
            local.aiSummary.isNullOrBlank() -> cloud.aiSummary
            cloud.aiSummary.isNullOrBlank() -> local.aiSummary
            local.aiSummary == cloud.aiSummary -> local.aiSummary
            cloud.updatedAtMillis > local.metaUpdatedAtMillis -> cloud.aiSummary
            else -> local.aiSummary
        }
        val mergedCollectionId = when {
            local.collectionId.isNullOrBlank() -> cloud.collectionId
            cloud.collectionId.isNullOrBlank() -> local.collectionId
            local.collectionId == cloud.collectionId -> local.collectionId
            cloud.updatedAtMillis > local.metaUpdatedAtMillis -> cloud.collectionId
            else -> local.collectionId
        }

        return local.copy(
            collectionId = mergedCollectionId,
            aiSummary = mergedSummary,
            aiTags = mergedAiTags,
            customTags = mergedCustomTags,
            personalNote = mergedNote,
            isAiAnalyzed = local.isAiAnalyzed || cloud.aiAnalyzed,
            metaUpdatedAtMillis = maxOf(local.metaUpdatedAtMillis, cloud.updatedAtMillis)
        )
    }

    private fun mergePendingSnapshots(
        local: CloudRepoMetaSnapshot,
        cloud: CloudRepoMetaSnapshot,
        mode: CloudMergeMode
    ): CloudRepoMetaSnapshot {
        if (mode == CloudMergeMode.LIVE_REMOTE_UPDATE && cloud.updatedAtMillis > local.updatedAtMillis) {
            return cloud
        }
        return local.copy(
            collectionId = cloud.collectionId ?: local.collectionId,
            aiSummary = cloud.aiSummary ?: local.aiSummary,
            aiTags = CloudPayloadMapper.sanitizeTagList(local.aiTags + cloud.aiTags, 10),
            customTags = CloudPayloadMapper.sanitizeTagList(local.customTags + cloud.customTags, 30),
            personalNote = if (cloud.personalNote.isNotBlank() &&
                (local.personalNote.isBlank() || cloud.updatedAtMillis > local.updatedAtMillis)
            ) cloud.personalNote else local.personalNote,
            aiAnalyzed = local.aiAnalyzed || cloud.aiAnalyzed,
            updatedAtMillis = maxOf(local.updatedAtMillis, cloud.updatedAtMillis)
        )
    }

    private fun repoDiffersFromCloud(repo: StarredRepo, cloud: CloudRepoMetaSnapshot): Boolean {
        val localCol = repo.collectionId?.takeIf { it.isNotBlank() }
        val cloudCol = cloud.collectionId?.takeIf { it.isNotBlank() }
        val localSummary = repo.aiSummary?.trim()?.takeIf { it.isNotEmpty() }
        val cloudSummary = cloud.aiSummary?.trim()?.takeIf { it.isNotEmpty() }
        return localCol != cloudCol ||
            localSummary != cloudSummary ||
            CloudPayloadMapper.sanitizeTagList(repo.aiTags, 10) != CloudPayloadMapper.sanitizeTagList(cloud.aiTags, 10) ||
            CloudPayloadMapper.sanitizeTagList(repo.customTags, 30) != CloudPayloadMapper.sanitizeTagList(cloud.customTags, 30) ||
            repo.personalNote.take(5000) != cloud.personalNote.take(5000) ||
            repo.isAiAnalyzed != cloud.aiAnalyzed
    }

    fun applyPendingMetaToRepo(
        repo: StarredRepo,
        pending: CloudRepoMetaSnapshot?
    ): StarredRepo {
        if (pending == null) return repo
        return mergeSingleRepoMeta(repo, pending, CloudMergeMode.INITIAL_MERGE)
    }
}
