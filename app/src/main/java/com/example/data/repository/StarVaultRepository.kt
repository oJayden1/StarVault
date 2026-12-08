package com.example.data.repository

import android.content.Context
import com.example.data.local.AtomicJsonStorage
import com.example.data.local.SampleStarsProvider
import com.example.data.model.AiSearchResultItem
import com.example.data.model.CollectionFolder
import com.example.data.model.StarredRepo
import com.example.data.model.VaultLibrarySnapshot
import com.example.data.model.VaultPreferences
import com.example.data.remote.GitHubSyncClient
import com.example.data.remote.ai.BatchRepoAiItem
import com.example.data.remote.ai.StarVaultAiService
import com.example.data.remote.cloud.CloudCollectionDoc
import com.example.data.remote.cloud.CloudPreferencesDoc
import com.example.data.remote.cloud.CloudRepoMetaDoc
import com.example.data.remote.cloud.CloudSyncRepository
import com.example.data.remote.cloud.CloudUserIdentity
import com.google.firebase.auth.FirebaseUser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncSummary(
    val syncedCount: Int,
    val keptUnstarredCount: Int,
    val skipped: Boolean = false
)

data class DeltaSyncSummary(
    val addedRepoIds: List<Long>,
    val skipped: Boolean = false
)

data class OrganizeSummary(
    val analyzedCount: Int,
    val totalAttempted: Int
)

data class CloudSyncSummary(
    val mergedFolders: Int,
    val mergedRepoMetaCount: Int,
    val pushedCount: Int
)

class StarVaultRepository(
    context: Context,
    private val storage: AtomicJsonStorage = AtomicJsonStorage(context.applicationContext),
    gitHubClientOverride: GitHubSyncClient? = null,
    private val aiService: StarVaultAiService = StarVaultAiService(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    val cloudSync: CloudSyncRepository? = null
) {
    /**
     * Single shared Mutex protecting ALL JSON file reads/writes and sync operations so
     * Launch Auto-Sync, Manual Sync, WorkManager, cloud merge, and user edits never run
     * concurrently or corrupt/overwrite local data.
     */
    private val sharedMutex = Mutex()
    private val syncInProgress = AtomicBoolean(false)
    private val cloudPushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _library = MutableStateFlow(loadInitialLibrary())
    val library: StateFlow<VaultLibrarySnapshot> = _library.asStateFlow()

    private val _preferences = MutableStateFlow(loadInitialPreferences())
    val preferences: StateFlow<VaultPreferences> = _preferences.asStateFlow()

    private val gitHubClient: GitHubSyncClient =
        gitHubClientOverride ?: GitHubSyncClient(tokenProvider = { _preferences.value.githubPat })

    fun authStateFlow(): Flow<FirebaseUser?> = cloudSync?.authStateFlow() ?: emptyFlow()

    fun currentCloudUser(): CloudUserIdentity? = cloudSync?.currentUserIdentity()

    private fun activeCloudUid(): String? = cloudSync?.currentUserIdentity()?.uid

    private fun pushPreferencesIfSignedIn(prefs: VaultPreferences) {
        val uid = activeCloudUid() ?: return
        val cloud = cloudSync ?: return
        cloudPushScope.launch {
            cloud.upsertPreferences(uid, prefs)
        }
    }

    private fun pushRepoMetaIfSignedIn(repo: StarredRepo) {
        val uid = activeCloudUid() ?: return
        val cloud = cloudSync ?: return
        cloudPushScope.launch {
            cloud.upsertRepoMeta(uid, repo)
        }
    }

    private fun pushRepoMetaListIfSignedIn(repos: List<StarredRepo>) {
        val uid = activeCloudUid() ?: return
        val cloud = cloudSync ?: return
        if (repos.isEmpty()) return
        cloudPushScope.launch {
            repos.forEach { repo ->
                cloud.upsertRepoMeta(uid, repo)
            }
        }
    }

    private fun pushCollectionIfSignedIn(
        folder: CollectionFolder,
        deleted: Boolean = false,
        deletedAtMillis: Long = folder.updatedAtMillis
    ) {
        val uid = activeCloudUid() ?: return
        val cloud = cloudSync ?: return
        cloudPushScope.launch {
            cloud.upsertCollection(
                userId = uid,
                folder = folder,
                deleted = deleted,
                deletedAtMillis = deletedAtMillis
            )
        }
    }

    private fun loadInitialLibrary(): VaultLibrarySnapshot {
        val stored = storage.read(LIBRARY_FILE, VaultLibrarySnapshot.serializer())
        if (stored != null) {
            return if (!stored.hasRealSyncOccurred && !stored.isPreviewDismissed && stored.repos.isEmpty()) {
                SampleStarsProvider.initialSnapshot().also {
                    storage.writeAtomic(LIBRARY_FILE, it, VaultLibrarySnapshot.serializer())
                }
            } else {
                stored
            }
        }
        return SampleStarsProvider.initialSnapshot().also {
            storage.writeAtomic(LIBRARY_FILE, it, VaultLibrarySnapshot.serializer())
        }
    }

    private fun loadInitialPreferences(): VaultPreferences {
        return storage.read(PREFS_FILE, VaultPreferences.serializer()) ?: VaultPreferences().also {
            storage.writeAtomic(PREFS_FILE, it, VaultPreferences.serializer())
        }
    }

    private fun writeLibraryLocked(updated: VaultLibrarySnapshot) {
        storage.writeAtomic(LIBRARY_FILE, updated, VaultLibrarySnapshot.serializer())
        _library.value = updated
    }

    private fun writePreferencesLocked(updated: VaultPreferences) {
        storage.writeAtomic(PREFS_FILE, updated, VaultPreferences.serializer())
        _preferences.value = updated
    }

    private suspend fun updateLibrary(transform: (VaultLibrarySnapshot) -> VaultLibrarySnapshot) {
        withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                writeLibraryLocked(transform(_library.value))
            }
        }
    }

    suspend fun updatePreferences(
        syncToCloud: Boolean = true,
        transform: (VaultPreferences) -> VaultPreferences
    ) {
        val now = clockMillis()
        var saved: VaultPreferences? = null
        withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val current = _preferences.value
                val next = transform(current)
                val finalPrefs = if (syncToCloud && next != current) {
                    next.copy(prefsUpdatedAtMillis = maxOf(now, next.prefsUpdatedAtMillis))
                } else {
                    next
                }
                writePreferencesLocked(finalPrefs)
                saved = finalPrefs
            }
        }
        if (syncToCloud) {
            saved?.let { pushPreferencesIfSignedIn(it) }
        }
    }

    fun currentPreferencesSnapshot(): VaultPreferences = _preferences.value

    fun isSyncCurrentlyRunning(): Boolean = syncInProgress.get()

    /**
     * Reloads preferences and library from disk if `lastSyncTimestamp` changed while the app
     * was backgrounded (e.g., after a background WorkManager run).
     */
    suspend fun reloadIfSyncTimestampChanged(): Boolean = withContext(Dispatchers.IO) {
        sharedMutex.withLock {
            val diskPrefs = storage.read(PREFS_FILE, VaultPreferences.serializer())
                ?: return@withLock false
            if (diskPrefs.lastSyncTimestamp != _preferences.value.lastSyncTimestamp ||
                diskPrefs != _preferences.value
            ) {
                _preferences.value = diskPrefs
                val diskLibrary = storage.read(LIBRARY_FILE, VaultLibrarySnapshot.serializer())
                if (diskLibrary != null) {
                    _library.value = diskLibrary
                }
                true
            } else {
                false
            }
        }
    }

    /**
     * Performs bidirectional non-destructive cloud merge for the signed-in Google user:
     * fetches remote preferences, folders, and repo metadata; merges with local items;
     * saves merged state locally; and pushes local additions/newer edits to Firestore.
     */
    suspend fun syncWithCloud(userId: String): Result<CloudSyncSummary> {
        val cloud = cloudSync ?: return Result.failure(IllegalStateException("Cloud sync not configured"))
        val bundleResult = cloud.fetchCloudBundle(userId)
        if (bundleResult.isFailure) {
            return Result.failure(bundleResult.exceptionOrNull() ?: Exception("Cloud fetch failed"))
        }
        val bundle = bundleResult.getOrThrow()

        val (prefsToPush, libMerge) = withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val prefsMerge = CloudMergeEngine.mergePreferences(_preferences.value, bundle.preferences)
                writePreferencesLocked(prefsMerge.merged)

                val libMerge = CloudMergeEngine.mergeLibraryWithCloud(
                    local = _library.value,
                    cloudCollections = bundle.collections,
                    cloudRepoMeta = bundle.repoMeta,
                    mode = CloudMergeMode.INITIAL_MERGE
                )
                writeLibraryLocked(libMerge.mergedSnapshot)

                val pushPrefs = if (prefsMerge.shouldPushToCloud) prefsMerge.merged else null
                pushPrefs to libMerge
            }
        }

        var pushedOps = 0
        if (prefsToPush != null) {
            val res = cloud.upsertPreferences(
                userId = userId,
                prefs = prefsToPush,
                knownRemoteExists = bundle.preferences != null
            )
            if (res.isFailure) return Result.failure(res.exceptionOrNull() ?: Exception("Failed to sync preferences"))
            pushedOps++
        }

        if (libMerge.foldersToPush.isNotEmpty() || libMerge.deletedTombstonesToPush.isNotEmpty()) {
            val res = cloud.pushCollectionsBatch(
                userId = userId,
                activeFolders = libMerge.foldersToPush,
                deletedTombstones = libMerge.deletedTombstonesToPush,
                existingRemoteColIds = libMerge.existingRemoteCollectionIds
            )
            if (res.isFailure) return Result.failure(res.exceptionOrNull() ?: Exception("Failed to sync folders"))
            pushedOps += libMerge.foldersToPush.size + libMerge.deletedTombstonesToPush.size
        }

        if (libMerge.reposToPush.isNotEmpty()) {
            val res = cloud.pushRepoMetaBatch(
                userId = userId,
                repos = libMerge.reposToPush,
                existingRemoteRepoIds = libMerge.existingRemoteRepoMetaIds
            )
            if (res.isFailure) return Result.failure(res.exceptionOrNull() ?: Exception("Failed to sync repo metadata"))
            pushedOps += libMerge.reposToPush.size
        }

        return Result.success(
            CloudSyncSummary(
                mergedFolders = libMerge.mergedSnapshot.collections.size,
                mergedRepoMetaCount = bundle.repoMeta.size,
                pushedCount = pushedOps
            )
        )
    }

    suspend fun applyRemotePreferences(cloudDoc: CloudPreferencesDoc?) {
        if (cloudDoc == null) return
        withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val current = _preferences.value
                if (cloudDoc.prefsUpdatedAtMillis > current.prefsUpdatedAtMillis) {
                    val updated = cloudDoc.toVaultPreferences(
                        preserveLocalSyncTimestamp = current.lastSyncTimestamp,
                        preserveDismissedFlag = current.cloudAutoRestoreDismissed
                    )
                    writePreferencesLocked(updated)
                }
            }
        }
    }

    suspend fun applyRemoteCollections(cloudCols: List<CloudCollectionDoc>) {
        withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val merge = CloudMergeEngine.mergeLibraryWithCloud(
                    local = _library.value,
                    cloudCollections = cloudCols,
                    cloudRepoMeta = emptyList(),
                    mode = CloudMergeMode.LIVE_REMOTE_UPDATE
                )
                if (merge.mergedSnapshot != _library.value) {
                    writeLibraryLocked(merge.mergedSnapshot)
                }
            }
        }
    }

    suspend fun applyRemoteRepoMeta(cloudMetas: List<CloudRepoMetaDoc>) {
        withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val current = _library.value
                val merge = CloudMergeEngine.mergeLibraryWithCloud(
                    local = current,
                    cloudCollections = current.collections.map {
                        CloudCollectionDoc(
                            id = it.id,
                            name = it.name,
                            iconName = it.iconName,
                            deleted = false,
                            clientUpdatedAtMillis = it.updatedAtMillis
                        )
                    },
                    cloudRepoMeta = cloudMetas,
                    mode = CloudMergeMode.LIVE_REMOTE_UPDATE
                )
                if (merge.mergedSnapshot != current) {
                    writeLibraryLocked(merge.mergedSnapshot)
                }
            }
        }
    }

    suspend fun updatePersonalNote(repoId: Long, note: String) {
        val now = clockMillis()
        var modifiedRepo: StarredRepo? = null
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    if (repo.id == repoId) {
                        repo.copy(personalNote = note, metaUpdatedAtMillis = now).also { modifiedRepo = it }
                    } else {
                        repo
                    }
                }
            )
        }
        modifiedRepo?.let { pushRepoMetaIfSignedIn(it) }
    }

    suspend fun addCustomTag(repoId: Long, rawTag: String) {
        val cleaned = rawTag.trim().removePrefix("#").trim()
        if (cleaned.isEmpty()) return
        val now = clockMillis()
        var modifiedRepo: StarredRepo? = null
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    if (repo.id == repoId) {
                        val exists = repo.allTags.any { it.equals(cleaned, ignoreCase = true) }
                        if (exists) {
                            repo
                        } else {
                            repo.copy(
                                customTags = repo.customTags + cleaned,
                                metaUpdatedAtMillis = now
                            ).also { modifiedRepo = it }
                        }
                    } else {
                        repo
                    }
                }
            )
        }
        modifiedRepo?.let { pushRepoMetaIfSignedIn(it) }
    }

    suspend fun removeTag(repoId: Long, tag: String) {
        val now = clockMillis()
        var modifiedRepo: StarredRepo? = null
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    if (repo.id == repoId) {
                        repo.copy(
                            customTags = repo.customTags.filterNot { it.equals(tag, ignoreCase = true) },
                            aiTags = repo.aiTags.filterNot { it.equals(tag, ignoreCase = true) },
                            metaUpdatedAtMillis = now
                        ).also { modifiedRepo = it }
                    } else {
                        repo
                    }
                }
            )
        }
        modifiedRepo?.let { pushRepoMetaIfSignedIn(it) }
    }

    suspend fun assignCollection(repoId: Long, collectionId: String?) {
        val now = clockMillis()
        var modifiedRepo: StarredRepo? = null
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    if (repo.id == repoId) {
                        repo.copy(collectionId = collectionId, metaUpdatedAtMillis = now)
                            .also { modifiedRepo = it }
                    } else {
                        repo
                    }
                }
            )
        }
        modifiedRepo?.let { pushRepoMetaIfSignedIn(it) }
    }

    suspend fun createCollection(name: String, iconName: String, assignToRepoId: Long? = null): CollectionFolder? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val now = clockMillis()
        val created = CollectionFolder(
            id = "col_${UUID.randomUUID().toString().take(8)}",
            name = trimmed,
            iconName = iconName,
            updatedAtMillis = now
        )
        var modifiedRepo: StarredRepo? = null
        updateLibrary { snap ->
            val updatedRepos = if (assignToRepoId != null) {
                snap.repos.map { repo ->
                    if (repo.id == assignToRepoId) {
                        repo.copy(collectionId = created.id, metaUpdatedAtMillis = now)
                            .also { modifiedRepo = it }
                    } else {
                        repo
                    }
                }
            } else {
                snap.repos
            }
            snap.copy(
                collections = snap.collections + created,
                repos = updatedRepos,
                deletedCollectionIds = snap.deletedCollectionIds - created.id
            )
        }
        pushCollectionIfSignedIn(created, deleted = false)
        modifiedRepo?.let { pushRepoMetaIfSignedIn(it) }
        return created
    }

    suspend fun renameCollection(collectionId: String, newName: String, newIconName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val now = clockMillis()
        var updatedCol: CollectionFolder? = null
        updateLibrary { snap ->
            snap.copy(
                collections = snap.collections.map { col ->
                    if (col.id == collectionId) {
                        col.copy(name = trimmed, iconName = newIconName, updatedAtMillis = now)
                            .also { updatedCol = it }
                    } else {
                        col
                    }
                }
            )
        }
        updatedCol?.let { pushCollectionIfSignedIn(it, deleted = false) }
    }

    suspend fun deleteCollection(collectionId: String) {
        val now = clockMillis()
        var deletedCol: CollectionFolder? = null
        val unassignedRepos = mutableListOf<StarredRepo>()
        updateLibrary { snap ->
            deletedCol = snap.collections.firstOrNull { it.id == collectionId }
            snap.copy(
                collections = snap.collections.filterNot { it.id == collectionId },
                deletedCollectionIds = snap.deletedCollectionIds + (collectionId to now),
                repos = snap.repos.map { repo ->
                    if (repo.collectionId == collectionId) {
                        repo.copy(collectionId = null, metaUpdatedAtMillis = now)
                            .also { unassignedRepos += it }
                    } else {
                        repo
                    }
                }
            )
        }
        val tombstoneTarget = deletedCol ?: CollectionFolder(id = collectionId, name = "Deleted", iconName = "folder")
        pushCollectionIfSignedIn(tombstoneTarget, deleted = true, deletedAtMillis = now)
        pushRepoMetaListIfSignedIn(unassignedRepos)
    }

    suspend fun bulkAssignCollection(repoIds: Set<Long>, collectionId: String?) {
        if (repoIds.isEmpty()) return
        val now = clockMillis()
        val modifiedRepos = mutableListOf<StarredRepo>()
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    if (repo.id in repoIds) {
                        repo.copy(collectionId = collectionId, metaUpdatedAtMillis = now)
                            .also { modifiedRepos += it }
                    } else {
                        repo
                    }
                }
            )
        }
        pushRepoMetaListIfSignedIn(modifiedRepos)
    }

    suspend fun bulkAddTag(repoIds: Set<Long>, rawTag: String) {
        val cleaned = rawTag.trim().removePrefix("#").trim().lowercase()
        if (repoIds.isEmpty() || cleaned.isEmpty()) return
        val now = clockMillis()
        val modifiedRepos = mutableListOf<StarredRepo>()
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    if (repo.id in repoIds) {
                        val exists = repo.allTags.any { it.equals(cleaned, ignoreCase = true) }
                        if (exists) {
                            repo
                        } else {
                            repo.copy(customTags = repo.customTags + cleaned, metaUpdatedAtMillis = now)
                                .also { modifiedRepos += it }
                        }
                    } else {
                        repo
                    }
                }
            )
        }
        pushRepoMetaListIfSignedIn(modifiedRepos)
    }

    suspend fun resetAllAiAnalysisFlags() {
        val now = clockMillis()
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { repo ->
                    repo.copy(isAiAnalyzed = false, metaUpdatedAtMillis = now)
                }
            )
        }
    }

    suspend fun clearLocalCache() {
        updateLibrary { snap ->
            snap.copy(
                repos = emptyList(),
                hasRealSyncOccurred = false,
                isPreviewDismissed = true,
                lastSyncedAt = null
            )
        }
        updatePreferences(syncToCloud = false) { prefs ->
            prefs.copy(lastSyncTimestamp = 0L)
        }
    }

    suspend fun testGitHubConnection(): Result<String> {
        return gitHubClient.testConnection(_preferences.value.githubPat)
    }

    suspend fun testAiKey(): Result<String> {
        return aiService.testAiKey(_preferences.value)
    }

    suspend fun fetchTruncatedReadme(owner: String, repo: String): String? {
        return gitHubClient.fetchTruncatedReadme(owner, repo)
    }

    /**
     * Lazily fetches the truncated README (1,500 chars max), sends repo metadata + existing
     * tag vocabulary to the configured BYOK AI provider, and persists the AI summary & tags.
     */
    suspend fun analyzeSingleRepoWithAi(repoId: Long): Result<StarredRepo> {
        val (prefs, repo, vocab) = withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val found = _library.value.repos.firstOrNull { it.id == repoId }
                Triple(_preferences.value, found, getExistingTagVocabularyLocked())
            }
        }
        if (repo == null) {
            return Result.failure(IllegalArgumentException("Repository not found"))
        }

        val readme = gitHubClient.fetchTruncatedReadme(repo.owner, repo.name)
        val aiResult = aiService.analyzeSingleRepo(
            repo = repo,
            existingTagVocabulary = vocab,
            truncatedReadme = readme,
            prefs = prefs
        )
        if (aiResult.isFailure) {
            return Result.failure(aiResult.exceptionOrNull() ?: Exception("AI analysis failed"))
        }

        val parsed = aiResult.getOrThrow()
        val now = clockMillis()
        var updatedRepo = repo
        updateLibrary { snap ->
            snap.copy(
                repos = snap.repos.map { item ->
                    if (item.id == repoId) {
                        item.copy(
                            aiSummary = parsed.summary.ifBlank { item.aiSummary },
                            aiTags = parsed.tags,
                            isAiAnalyzed = true,
                            metaUpdatedAtMillis = now
                        ).also { updatedRepo = it }
                    } else {
                        item
                    }
                }
            )
        }
        pushRepoMetaIfSignedIn(updatedRepo)
        return Result.success(updatedRepo)
    }

    /**
     * Processes ONLY repos where isAiAnalyzed == false in batches of 5.
     * Fetches README only if description is empty or under 30 chars.
     * Persists progress after EVERY batch under the shared Mutex and waits 1s between batches.
     */
    suspend fun autoOrganizeUntagged(
        onProgress: (completed: Int, total: Int) -> Unit
    ): Result<OrganizeSummary> {
        val (prefs, targets) = withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                _preferences.value to _library.value.repos.filter { !it.isAiAnalyzed }
            }
        }
        if (prefs.aiApiKey.isBlank()) {
            return Result.failure(IllegalStateException("Add your AI API key in Settings first."))
        }

        val total = targets.size
        if (total == 0) {
            return Result.success(OrganizeSummary(analyzedCount = 0, totalAttempted = 0))
        }

        onProgress(0, total)
        val batches = targets.chunked(5)
        var processedCount = 0
        var succeededCount = 0

        for ((index, batch) in batches.withIndex()) {
            coroutineContext.ensureActive()

            val batchInputs = batch.map { repo ->
                coroutineContext.ensureActive()
                val needsReadme = repo.description.isNullOrBlank() || repo.description.trim().length < 30
                val readme = if (needsReadme) {
                    gitHubClient.fetchTruncatedReadme(repo.owner, repo.name)
                } else {
                    null
                }
                repo to readme
            }

            val (latestPrefs, vocab) = withContext(Dispatchers.IO) {
                sharedMutex.withLock {
                    _preferences.value to getExistingTagVocabularyLocked()
                }
            }
            val batchResult = aiService.analyzeRepoBatch(
                reposWithOptionalReadme = batchInputs,
                existingTagVocabulary = vocab,
                prefs = latestPrefs
            )

            if (batchResult.isFailure) {
                val err = batchResult.exceptionOrNull()
                if (err is CancellationException) throw err
                return Result.failure(err ?: Exception("Batch AI analysis failed"))
            }

            val parsedItems = batchResult.getOrThrow()
            if (parsedItems.isNotEmpty()) {
                val now = clockMillis()
                val byId: Map<Long, BatchRepoAiItem> = parsedItems.associateBy { it.id }
                val modifiedRepos = mutableListOf<StarredRepo>()
                updateLibrary { snap ->
                    snap.copy(
                        repos = snap.repos.map { repo ->
                            val item = byId[repo.id]
                            if (item != null) {
                                repo.copy(
                                    aiSummary = item.summary.ifBlank { repo.aiSummary },
                                    aiTags = item.tags,
                                    isAiAnalyzed = true,
                                    metaUpdatedAtMillis = now
                                ).also { modifiedRepos += it }
                            } else {
                                repo
                            }
                        }
                    )
                }
                pushRepoMetaListIfSignedIn(modifiedRepos)
                succeededCount += parsedItems.size
            }

            processedCount += batch.size
            onProgress(processedCount, total)

            if (index < batches.lastIndex) {
                delay(1_000L)
            }
        }

        return Result.success(
            OrganizeSummary(
                analyzedCount = succeededCount,
                totalAttempted = total
            )
        )
    }

    /**
     * Background-safe AI tagging limited strictly to newly added untagged repos, capped at
     * [maxReposPerRun] (15) per run, in batches of 5 with a 1-second delay and atomic save
     * after each batch. Stops cleanly without throwing/retrying on quota or network errors.
     */
    suspend fun autoOrganizeNewlyAdded(
        targetRepoIds: Set<Long>,
        maxReposPerRun: Int = 15
    ): OrganizeSummary {
        if (targetRepoIds.isEmpty()) return OrganizeSummary(0, 0)

        val (prefs, targets) = withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                val currentPrefs = _preferences.value
                val filtered = _library.value.repos
                    .filter { !it.isAiAnalyzed && it.id in targetRepoIds }
                    .take(maxReposPerRun)
                currentPrefs to filtered
            }
        }

        if (prefs.aiApiKey.isBlank() || targets.isEmpty()) {
            return OrganizeSummary(0, targets.size)
        }

        val batches = targets.chunked(5)
        var succeededCount = 0

        for ((index, batch) in batches.withIndex()) {
            coroutineContext.ensureActive()

            val batchInputs = batch.map { repo ->
                coroutineContext.ensureActive()
                val needsReadme = repo.description.isNullOrBlank() || repo.description.trim().length < 30
                val readme = if (needsReadme) {
                    gitHubClient.fetchTruncatedReadme(repo.owner, repo.name)
                } else {
                    null
                }
                repo to readme
            }

            val (latestPrefs, vocab) = withContext(Dispatchers.IO) {
                sharedMutex.withLock {
                    _preferences.value to getExistingTagVocabularyLocked()
                }
            }
            if (latestPrefs.aiApiKey.isBlank()) break

            val batchResult = aiService.analyzeRepoBatch(
                reposWithOptionalReadme = batchInputs,
                existingTagVocabulary = vocab,
                prefs = latestPrefs,
                maxRetries = 0
            )

            if (batchResult.isFailure) {
                val err = batchResult.exceptionOrNull()
                if (err is CancellationException) throw err
                break
            }

            val parsedItems = batchResult.getOrThrow()
            if (parsedItems.isNotEmpty()) {
                val now = clockMillis()
                val byId: Map<Long, BatchRepoAiItem> = parsedItems.associateBy { it.id }
                val modifiedRepos = mutableListOf<StarredRepo>()
                updateLibrary { snap ->
                    snap.copy(
                        repos = snap.repos.map { repo ->
                            val item = byId[repo.id]
                            if (item != null) {
                                repo.copy(
                                    aiSummary = item.summary.ifBlank { repo.aiSummary },
                                    aiTags = item.tags,
                                    isAiAnalyzed = true,
                                    metaUpdatedAtMillis = now
                                ).also { modifiedRepos += it }
                            } else {
                                repo
                            }
                        }
                    )
                }
                pushRepoMetaListIfSignedIn(modifiedRepos)
                succeededCount += parsedItems.size
            }

            if (index < batches.lastIndex) {
                delay(1_000L)
            }
        }

        return OrganizeSummary(analyzedCount = succeededCount, totalAttempted = targets.size)
    }

    suspend fun performAiSearch(query: String): Result<List<AiSearchResultItem>> {
        val (prefs, repos) = withContext(Dispatchers.IO) {
            sharedMutex.withLock {
                _preferences.value to _library.value.repos
            }
        }
        return aiService.semanticSearch(
            query = query,
            repos = repos,
            prefs = prefs
        )
    }

    private fun getExistingTagVocabularyLocked(): List<String> {
        val counts = linkedMapOf<String, Int>()
        _library.value.repos.forEach { repo ->
            repo.allTags.forEach { tag ->
                val normalized = tag.trim().lowercase()
                if (normalized.isNotEmpty()) {
                    counts[normalized] = (counts[normalized] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    /**
     * Full manual sync across all pages. Skips cleanly if another sync is already running.
     */
    suspend fun syncFromGitHub(
        onProgress: (fetchedCount: Int) -> Unit = {}
    ): Result<SyncSummary> {
        if (!syncInProgress.compareAndSet(false, true)) {
            return Result.success(SyncSummary(syncedCount = 0, keptUnstarredCount = 0, skipped = true))
        }
        return try {
            withContext(Dispatchers.IO) {
                sharedMutex.withLock {
                    val prefs = _preferences.value
                    val snap = _library.value
                    val fetchResult = gitHubClient.fetchStarredRepos(
                        personalAccessToken = prefs.githubPat,
                        onProgress = onProgress
                    )
                    if (fetchResult.isFailure) {
                        return@withLock Result.failure(
                            fetchResult.exceptionOrNull() ?: Exception("Sync failed")
                        )
                    }

                    val remoteRepos = fetchResult.getOrThrow()
                    val syncIso = currentIsoTimestamp()
                    val syncEpochMs = clockMillis()
                    val (updatedSnapshot, keptCount) = mergeSyncedRepos(
                        currentSnapshot = snap,
                        remoteRepos = remoteRepos,
                        keepUnstarredWithNotes = prefs.keepUnstarredWithNotes,
                        syncTimestamp = syncIso
                    )

                    writeLibraryLocked(updatedSnapshot)
                    writePreferencesLocked(_preferences.value.copy(lastSyncTimestamp = syncEpochMs))

                    Result.success(
                        SyncSummary(
                            syncedCount = remoteRepos.size,
                            keptUnstarredCount = keptCount,
                            skipped = false
                        )
                    )
                }
            }
        } finally {
            syncInProgress.set(false)
        }
    }

    /**
     * Fast delta sync sorted newest-first, stopping as soon as a known repo ID is seen and
     * prepending newly starred repos without removing existing repos or overwriting local fields.
     * Skips cleanly if another sync is already running.
     */
    suspend fun deltaSyncFromGitHub(): Result<DeltaSyncSummary> {
        if (!syncInProgress.compareAndSet(false, true)) {
            return Result.success(DeltaSyncSummary(addedRepoIds = emptyList(), skipped = true))
        }
        return try {
            withContext(Dispatchers.IO) {
                sharedMutex.withLock {
                    val prefs = _preferences.value
                    val snap = _library.value
                    val knownIds = if (snap.hasRealSyncOccurred) {
                        snap.repos.mapTo(HashSet()) { it.id }
                    } else {
                        emptySet()
                    }

                    val fetchResult = gitHubClient.fetchDeltaStarredRepos(
                        personalAccessToken = prefs.githubPat,
                        knownRepoIds = knownIds
                    )
                    if (fetchResult.isFailure) {
                        return@withLock Result.failure(
                            fetchResult.exceptionOrNull() ?: Exception("Delta sync failed")
                        )
                    }

                    val newRepos = fetchResult.getOrThrow()
                    val syncIso = currentIsoTimestamp()
                    val syncEpochMs = clockMillis()
                    val (updatedSnapshot, addedIds) = mergeDeltaSyncedRepos(
                        currentSnapshot = snap,
                        newRepos = newRepos,
                        syncTimestamp = syncIso
                    )

                    writeLibraryLocked(updatedSnapshot)
                    writePreferencesLocked(_preferences.value.copy(lastSyncTimestamp = syncEpochMs))

                    Result.success(
                        DeltaSyncSummary(
                            addedRepoIds = addedIds,
                            skipped = false
                        )
                    )
                }
            }
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun clearAllReposForEmptyPreview() {
        updateLibrary { snap ->
            snap.copy(
                repos = emptyList(),
                isPreviewDismissed = true
            )
        }
    }

    suspend fun loadSampleStars() {
        updateLibrary { snap ->
            SampleStarsProvider.initialSnapshot().copy(
                pendingCloudRepoMeta = snap.pendingCloudRepoMeta,
                deletedCollectionIds = snap.deletedCollectionIds
            )
        }
    }

    fun exportLibraryJson(): String {
        return storage.json.encodeToString(VaultLibrarySnapshot.serializer(), _library.value)
    }

    suspend fun importLibraryJson(rawJson: String): Result<Int> = withContext(Dispatchers.IO) {
        val result = runCatching {
            val imported = storage.json.decodeFromString(VaultLibrarySnapshot.serializer(), rawJson)
            sharedMutex.withLock {
                val merged = mergeImportedBackup(_library.value, imported)
                writeLibraryLocked(merged)
                merged.repos.size
            }
        }
        val uid = activeCloudUid()
        if (result.isSuccess && uid != null) {
            cloudPushScope.launch {
                syncWithCloud(uid)
            }
        }
        result
    }

    private fun currentIsoTimestamp(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        return formatter.format(Date(clockMillis()))
    }

    companion object {
        private const val LIBRARY_FILE = "starvault_library.json"
        private const val PREFS_FILE = "starvault_settings.json"

        @Volatile
        private var instance: StarVaultRepository? = null

        fun getInstance(context: Context): StarVaultRepository {
            return instance ?: synchronized(this) {
                instance ?: StarVaultRepository(
                    context = context.applicationContext,
                    cloudSync = CloudSyncRepository.createOrNull(context.applicationContext)
                ).also { instance = it }
            }
        }

        fun mergeImportedBackup(
            current: VaultLibrarySnapshot,
            imported: VaultLibrarySnapshot
        ): VaultLibrarySnapshot {
            if (!current.hasRealSyncOccurred || current.repos.isEmpty()) {
                return imported
            }

            val mergedCollections = (current.collections + imported.collections)
                .distinctBy { it.id }

            val importedById = imported.repos.associateBy { it.id }
            val currentIds = current.repos.mapTo(HashSet()) { it.id }

            val updatedCurrent = current.repos.map { repo ->
                val backup = importedById[repo.id] ?: return@map repo
                repo.copy(
                    aiSummary = backup.aiSummary ?: repo.aiSummary,
                    aiTags = backup.aiTags.ifEmpty { repo.aiTags },
                    customTags = (repo.customTags + backup.customTags)
                        .distinctBy { it.lowercase() },
                    collectionId = backup.collectionId ?: repo.collectionId,
                    personalNote = backup.personalNote.ifBlank { repo.personalNote },
                    isAiAnalyzed = repo.isAiAnalyzed || backup.isAiAnalyzed,
                    metaUpdatedAtMillis = maxOf(repo.metaUpdatedAtMillis, backup.metaUpdatedAtMillis)
                )
            }

            val extraBackedUp = imported.repos.filter { it.id !in currentIds }

            return current.copy(
                repos = updatedCurrent + extraBackedUp,
                collections = mergedCollections
            )
        }

        fun mergeDeltaSyncedRepos(
            currentSnapshot: VaultLibrarySnapshot,
            newRepos: List<StarredRepo>,
            syncTimestamp: String
        ): Pair<VaultLibrarySnapshot, List<Long>> {
            val existingRealRepos = if (currentSnapshot.hasRealSyncOccurred) {
                currentSnapshot.repos
            } else {
                emptyList()
            }

            val pendingMap = currentSnapshot.pendingCloudRepoMeta.toMutableMap()
            val existingIds = existingRealRepos.mapTo(HashSet()) { it.id }
            val uniqueNew = newRepos
                .filter { it.id !in existingIds }
                .distinctBy { it.id }
                .mapIndexed { index, repo ->
                    val pending = pendingMap.remove(repo.id)
                    CloudMergeEngine.applyPendingMetaToRepo(repo, pending)
                        .copy(starredOrderIndex = index)
                }

            val shiftedExisting = if (uniqueNew.isEmpty()) {
                existingRealRepos
            } else {
                existingRealRepos.map { repo ->
                    repo.copy(starredOrderIndex = repo.starredOrderIndex + uniqueNew.size)
                }
            }

            val updatedSnapshot = currentSnapshot.copy(
                repos = uniqueNew + shiftedExisting,
                hasRealSyncOccurred = true,
                isPreviewDismissed = true,
                lastSyncedAt = syncTimestamp,
                pendingCloudRepoMeta = pendingMap
            )
            return updatedSnapshot to uniqueNew.map { it.id }
        }

        fun mergeSyncedRepos(
            currentSnapshot: VaultLibrarySnapshot,
            remoteRepos: List<StarredRepo>,
            keepUnstarredWithNotes: Boolean,
            syncTimestamp: String
        ): Pair<VaultLibrarySnapshot, Int> {
            val existingRealRepos = if (currentSnapshot.hasRealSyncOccurred) {
                currentSnapshot.repos
            } else {
                emptyList()
            }

            val pendingMap = currentSnapshot.pendingCloudRepoMeta.toMutableMap()
            val existingById = existingRealRepos.associateBy { it.id }
            val remoteIds = remoteRepos.mapTo(HashSet()) { it.id }

            val mergedRemote = remoteRepos.map { incoming ->
                val existing = existingById[incoming.id]
                val merged = existing?.mergeGitHubUpdate(incoming) ?: incoming
                val pending = pendingMap.remove(incoming.id)
                CloudMergeEngine.applyPendingMetaToRepo(merged, pending)
            }

            val keptUnstarred = if (keepUnstarredWithNotes) {
                var extraOrderIndex = remoteRepos.size
                existingRealRepos
                    .filter { it.id !in remoteIds && it.personalNote.isNotBlank() }
                    .map { repo ->
                        repo.copy(
                            isUnstarredOnGitHub = true,
                            starredOrderIndex = extraOrderIndex++
                        )
                    }
            } else {
                emptyList()
            }

            val updatedSnapshot = currentSnapshot.copy(
                repos = mergedRemote + keptUnstarred,
                hasRealSyncOccurred = true,
                isPreviewDismissed = true,
                lastSyncedAt = syncTimestamp,
                pendingCloudRepoMeta = pendingMap
            )
            return updatedSnapshot to keptUnstarred.size
        }
    }
}
