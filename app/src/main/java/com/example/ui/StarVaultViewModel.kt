package com.example.ui

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.model.AiProviderType
import com.example.data.model.AiSearchResultItem
import com.example.data.model.CollectionFolder
import com.example.data.model.SearchMode
import com.example.data.model.SortOrder
import com.example.data.model.StarredRepo
import com.example.data.model.StarsFilter
import com.example.data.model.VaultLibrarySnapshot
import com.example.data.model.VaultPreferences
import com.example.data.remote.cloud.CloudUserIdentity
import com.example.data.remote.cloud.GoogleAuthHelper
import com.example.data.repository.StarVaultRepository
import com.example.data.sync.StarSyncScheduler
import com.google.firebase.firestore.FirebaseFirestoreException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StarVaultUiState(
    val allRepos: List<StarredRepo> = emptyList(),
    val filteredRepos: List<StarredRepo> = emptyList(),
    val collections: List<CollectionFolder> = emptyList(),
    val tagCounts: List<Pair<String, Int>> = emptyList(),
    val unanalyzedCount: Int = 0,
    val preferences: VaultPreferences = VaultPreferences(),
    val hasRealSyncOccurred: Boolean = false,
    val lastSyncedAt: String? = null,
    val searchQuery: String = "",
    val searchMode: SearchMode = SearchMode.LOCAL,
    val activeFilter: StarsFilter = StarsFilter.All,
    val sortOrder: SortOrder = SortOrder.RECENTLY_STARRED,
    val selectedRepo: StarredRepo? = null,
    val isSyncing: Boolean = false,
    val isPullRefreshing: Boolean = false,
    val syncProgressCount: Int = 0,
    val isTestingConnection: Boolean = false,
    val connectedUsername: String? = null,
    val connectionError: String? = null,
    val isTestingAiKey: Boolean = false,
    val aiKeyStatusSuccess: String? = null,
    val aiKeyStatusError: String? = null,
    val analyzingRepoId: Long? = null,
    val isOrganizingBatch: Boolean = false,
    val organizeCompletedCount: Int = 0,
    val organizeTotalCount: Int = 0,
    val isAiSearching: Boolean = false,
    val aiSearchResults: List<AiSearchResultItem>? = null,
    val selectedBulkRepoIds: Set<Long> = emptySet(),
    val cloudUser: CloudUserIdentity? = null,
    val isGoogleAuthBusy: Boolean = false,
    val isCloudSyncing: Boolean = false,
    val cloudAuthError: String? = null,
    val cloudLastSyncedLabel: String? = null
) {
    val isBulkSelectionActive: Boolean
        get() = selectedBulkRepoIds.isNotEmpty()
}

private data class FilterInputs(
    val query: String,
    val searchMode: SearchMode,
    val filter: StarsFilter,
    val sortOrder: SortOrder,
    val selectedRepoId: Long?
)

private data class SyncInputs(
    val isSyncing: Boolean,
    val isPullRefreshing: Boolean,
    val syncProgressCount: Int,
    val isTestingConnection: Boolean,
    val connectedUsername: String?,
    val connectionError: String?
)

private data class AiUiInputs(
    val isTestingAiKey: Boolean,
    val aiKeyStatusSuccess: String?,
    val aiKeyStatusError: String?,
    val analyzingRepoId: Long?,
    val isOrganizingBatch: Boolean,
    val organizeCompletedCount: Int,
    val organizeTotalCount: Int,
    val isAiSearching: Boolean,
    val aiSearchResults: List<AiSearchResultItem>?
)

private data class CloudInputs(
    val cloudUser: CloudUserIdentity?,
    val isGoogleAuthBusy: Boolean,
    val isCloudSyncing: Boolean,
    val cloudAuthError: String?,
    val cloudLastSyncedLabel: String?
)

private data class CoreBundle(
    val library: VaultLibrarySnapshot,
    val prefs: VaultPreferences,
    val filters: FilterInputs,
    val sync: SyncInputs,
    val ai: AiUiInputs
)

class StarVaultViewModel(
    private val repository: StarVaultRepository
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val searchMode = MutableStateFlow(SearchMode.LOCAL)
    private val activeFilter = MutableStateFlow<StarsFilter>(StarsFilter.All)
    private val sortOrder = MutableStateFlow(SortOrder.RECENTLY_STARRED)
    private val selectedRepoId = MutableStateFlow<Long?>(null)

    private val isSyncing = MutableStateFlow(false)
    private val isPullRefreshing = MutableStateFlow(false)
    private val syncProgressCount = MutableStateFlow(0)
    private val isTestingConnection = MutableStateFlow(false)
    private val connectedUsername = MutableStateFlow<String?>(null)
    private val connectionError = MutableStateFlow<String?>(null)

    private val isTestingAiKey = MutableStateFlow(false)
    private val aiKeyStatusSuccess = MutableStateFlow<String?>(null)
    private val aiKeyStatusError = MutableStateFlow<String?>(null)
    private val analyzingRepoId = MutableStateFlow<Long?>(null)
    private val isOrganizingBatch = MutableStateFlow(false)
    private val organizeCompletedCount = MutableStateFlow(0)
    private val organizeTotalCount = MutableStateFlow(0)
    private val isAiSearching = MutableStateFlow(false)
    private val aiSearchResults = MutableStateFlow<List<AiSearchResultItem>?>(null)
    private val selectedBulkRepoIds = MutableStateFlow<Set<Long>>(emptySet())

    private val cloudUser = MutableStateFlow(repository.currentCloudUser())
    private val isGoogleAuthBusy = MutableStateFlow(false)
    private val isCloudSyncing = MutableStateFlow(false)
    private val cloudAuthError = MutableStateFlow<String?>(null)
    private val cloudLastSyncedLabel = MutableStateFlow<String?>(null)

    private var syncJob: Job? = null
    private var launchAutoSyncJob: Job? = null
    private var organizeJob: Job? = null
    private var aiSearchJob: Job? = null
    private var cloudSyncJob: Job? = null
    private var cloudObserveJob: Job? = null
    private var activeObservedUid: String? = null
    private var silentSignInAttempted = false

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.authStateFlow().collect { firebaseUser ->
                val uid = firebaseUser?.uid?.takeIf { it.isNotBlank() }
                if (uid == null) {
                    stopCloudJobs()
                    cloudUser.value = null
                    cloudLastSyncedLabel.value = null
                } else {
                    cloudUser.value = CloudUserIdentity(
                        uid = uid,
                        displayName = firebaseUser.displayName,
                        email = firebaseUser.email
                    )
                    if (activeObservedUid != uid) {
                        stopCloudJobs()
                        activeObservedUid = uid
                        startCloudSyncAndObserve(uid)
                    }
                }
            }
        }
    }

    private suspend fun stopCloudJobs() {
        activeObservedUid = null
        cloudObserveJob?.cancelAndJoin()
        cloudObserveJob = null
        cloudSyncJob?.cancelAndJoin()
        cloudSyncJob = null
        isCloudSyncing.value = false
    }

    private fun startCloudSyncAndObserve(uid: String) {
        val cloud = repository.cloudSync ?: return

        cloudSyncJob = viewModelScope.launch {
            isCloudSyncing.value = true
            val result = repository.syncWithCloud(uid)
            isCloudSyncing.value = false
            result.onSuccess {
                cloudAuthError.value = null
                cloudLastSyncedLabel.value = formatCurrentTimeShort()
                val latestPrefs = repository.currentPreferencesSnapshot()
                val latestLib = repository.library.value
                if (!latestLib.hasRealSyncOccurred && latestPrefs.githubPat.isNotBlank()) {
                    syncFromGitHub(fromPullToRefresh = false)
                }
            }.onFailure { err ->
                cloudAuthError.value = err.message ?: "Cloud sync failed"
            }
        }

        cloudObserveJob = viewModelScope.launch {
            launch {
                cloud.observePreferences(uid)
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        Log.w(TAG, "Error observing cloud preferences", root)
                        cloudAuthError.value = root.message ?: "Failed to sync preferences"
                    }
                    .collect { doc ->
                        repository.applyRemotePreferences(doc)
                    }
            }
            launch {
                cloud.observeCollections(uid)
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        Log.w(TAG, "Error observing cloud collections", root)
                        cloudAuthError.value = root.message ?: "Failed to sync folders"
                    }
                    .collect { docs ->
                        repository.applyRemoteCollections(docs)
                    }
            }
            launch {
                cloud.observeRepoMeta(uid)
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        Log.w(TAG, "Error observing cloud repo metadata", root)
                        cloudAuthError.value = root.message ?: "Failed to sync repo annotations"
                    }
                    .collect { docs ->
                        repository.applyRemoteRepoMeta(docs)
                    }
            }
        }
    }

    fun attemptSilentGoogleSignIn(context: Context) {
        if (silentSignInAttempted) return
        silentSignInAttempted = true
        if (repository.cloudSync == null) return
        if (repository.currentCloudUser() != null) return
        if (repository.currentPreferencesSnapshot().cloudAutoRestoreDismissed) return

        val credentialManager = CredentialManager.create(context)
        GoogleAuthHelper.attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = viewModelScope,
            onAuthSuccess = {
                cloudAuthError.value = null
            },
            onUnauthenticated = {
                // Local-only mode continues normally
            }
        )
    }

    fun signInWithGoogle(context: Context) {
        if (isGoogleAuthBusy.value) return
        if (repository.cloudSync == null) {
            cloudAuthError.value = "Firebase cloud sync is not configured."
            return
        }
        val credentialManager = CredentialManager.create(context)
        isGoogleAuthBusy.value = true
        cloudAuthError.value = null

        GoogleAuthHelper.onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            scope = viewModelScope,
            onAuthSuccess = {
                isGoogleAuthBusy.value = false
                cloudAuthError.value = null
                viewModelScope.launch {
                    repository.updatePreferences(syncToCloud = false) {
                        it.copy(cloudAutoRestoreDismissed = false)
                    }
                }
                _events.tryEmit("Signed in with Google — syncing preferences & organization")
            },
            onAuthError = { msg ->
                isGoogleAuthBusy.value = false
                cloudAuthError.value = msg
                _events.tryEmit(msg)
            },
            onAuthCancelled = {
                isGoogleAuthBusy.value = false
            }
        )
    }

    fun syncCloudAccountNow() {
        val uid = cloudUser.value?.uid ?: return
        if (isCloudSyncing.value) return
        cloudSyncJob = viewModelScope.launch {
            isCloudSyncing.value = true
            cloudAuthError.value = null
            val result = repository.syncWithCloud(uid)
            isCloudSyncing.value = false
            result.onSuccess { summary ->
                cloudLastSyncedLabel.value = formatCurrentTimeShort()
                _events.tryEmit("Cloud account synced (${summary.mergedFolders} folders)")
            }.onFailure { err ->
                val msg = err.message ?: "Cloud sync failed"
                cloudAuthError.value = msg
                _events.tryEmit(msg)
            }
        }
    }

    fun signOutFromGoogle(context: Context) {
        if (isGoogleAuthBusy.value) return
        val credentialManager = CredentialManager.create(context)
        isGoogleAuthBusy.value = true
        cloudAuthError.value = null

        viewModelScope.launch {
            repository.updatePreferences(syncToCloud = false) {
                it.copy(cloudAutoRestoreDismissed = true)
            }
            GoogleAuthHelper.signOut(
                credentialManager = credentialManager,
                beforeFirebaseSignOut = {
                    stopCloudJobs()
                }
            )
            cloudUser.value = null
            cloudLastSyncedLabel.value = null
            isGoogleAuthBusy.value = false
            _events.tryEmit("Signed out from Google (local library kept on device)")
        }
    }

    private val filterInputs = combine(
        searchQuery,
        searchMode,
        activeFilter,
        sortOrder,
        selectedRepoId
    ) { query, mode, filter, order, repoId ->
        FilterInputs(
            query = query,
            searchMode = mode,
            filter = filter,
            sortOrder = order,
            selectedRepoId = repoId
        )
    }

    private val syncStatusTriple = combine(
        isSyncing,
        isPullRefreshing,
        syncProgressCount
    ) { syncing, pullRefreshing, progressCount ->
        Triple(syncing, pullRefreshing, progressCount)
    }

    private val connectionTriple = combine(
        isTestingConnection,
        connectedUsername,
        connectionError
    ) { testing, username, error ->
        Triple(testing, username, error)
    }

    private val syncInputs = combine(
        syncStatusTriple,
        connectionTriple
    ) { status, conn ->
        SyncInputs(
            isSyncing = status.first,
            isPullRefreshing = status.second,
            syncProgressCount = status.third,
            isTestingConnection = conn.first,
            connectedUsername = conn.second,
            connectionError = conn.third
        )
    }

    private val aiTestAndSingleTriple = combine(
        isTestingAiKey,
        aiKeyStatusSuccess,
        aiKeyStatusError
    ) { testing, okMsg, errMsg ->
        Triple(testing, okMsg, errMsg)
    }

    private val aiBatchTriple = combine(
        isOrganizingBatch,
        organizeCompletedCount,
        organizeTotalCount
    ) { organizing, done, total ->
        Triple(organizing, done, total)
    }

    private val aiSearchPair = combine(
        isAiSearching,
        aiSearchResults
    ) { searching, results ->
        searching to results
    }

    private val aiUiInputs = combine(
        aiTestAndSingleTriple,
        analyzingRepoId,
        aiBatchTriple,
        aiSearchPair
    ) { testTriple, singleRepoId, batchTriple, searchPair ->
        AiUiInputs(
            isTestingAiKey = testTriple.first,
            aiKeyStatusSuccess = testTriple.second,
            aiKeyStatusError = testTriple.third,
            analyzingRepoId = singleRepoId,
            isOrganizingBatch = batchTriple.first,
            organizeCompletedCount = batchTriple.second,
            organizeTotalCount = batchTriple.third,
            isAiSearching = searchPair.first,
            aiSearchResults = searchPair.second
        )
    }

    private val cloudInputs = combine(
        cloudUser,
        isGoogleAuthBusy,
        isCloudSyncing,
        cloudAuthError,
        cloudLastSyncedLabel
    ) { user, authBusy, syncing, err, syncedLabel ->
        CloudInputs(
            cloudUser = user,
            isGoogleAuthBusy = authBusy,
            isCloudSyncing = syncing,
            cloudAuthError = err,
            cloudLastSyncedLabel = syncedLabel
        )
    }

    private val coreBundle = combine(
        repository.library,
        repository.preferences,
        filterInputs,
        syncInputs,
        aiUiInputs
    ) { library, prefs, filters, sync, ai ->
        CoreBundle(
            library = library,
            prefs = prefs,
            filters = filters,
            sync = sync,
            ai = ai
        )
    }

    val uiState: StateFlow<StarVaultUiState> = combine(
        coreBundle,
        selectedBulkRepoIds,
        cloudInputs
    ) { core, bulkIds, cloud ->
        val library = core.library
        val prefs = core.prefs
        val filters = core.filters
        val sync = core.sync
        val ai = core.ai

        val filtered = if (filters.searchMode == SearchMode.LOCAL) {
            filterAndSortRepos(
                repos = library.repos,
                query = filters.query,
                filter = filters.filter,
                sortOrder = filters.sortOrder
            )
        } else {
            filterAndSortRepos(
                repos = library.repos,
                query = "",
                filter = filters.filter,
                sortOrder = filters.sortOrder
            )
        }

        val tagMap = linkedMapOf<String, Int>()
        library.repos.forEach { repo ->
            repo.allTags.forEach { tag ->
                val canonical = tagMap.keys.firstOrNull { it.equals(tag, ignoreCase = true) } ?: tag
                tagMap[canonical] = (tagMap[canonical] ?: 0) + 1
            }
        }
        val sortedTags = tagMap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key to it.value }

        val selected = filters.selectedRepoId?.let { id -> library.repos.firstOrNull { it.id == id } }
        val unanalyzedCount = library.repos.count { !it.isAiAnalyzed }

        val liveAiResults = ai.aiSearchResults?.mapNotNull { item ->
            val freshRepo = library.repos.firstOrNull { it.id == item.repo.id } ?: return@mapNotNull null
            item.copy(repo = freshRepo)
        }

        val existingIds = library.repos.mapTo(HashSet()) { it.id }
        val sanitizedBulkIds = bulkIds.filterTo(HashSet()) { it in existingIds }

        StarVaultUiState(
            allRepos = library.repos,
            filteredRepos = filtered,
            collections = library.collections,
            tagCounts = sortedTags,
            unanalyzedCount = unanalyzedCount,
            preferences = prefs,
            hasRealSyncOccurred = library.hasRealSyncOccurred,
            lastSyncedAt = library.lastSyncedAt,
            searchQuery = filters.query,
            searchMode = filters.searchMode,
            activeFilter = filters.filter,
            sortOrder = filters.sortOrder,
            selectedRepo = selected,
            isSyncing = sync.isSyncing,
            isPullRefreshing = sync.isPullRefreshing,
            syncProgressCount = sync.syncProgressCount,
            isTestingConnection = sync.isTestingConnection,
            connectedUsername = sync.connectedUsername,
            connectionError = sync.connectionError,
            isTestingAiKey = ai.isTestingAiKey,
            aiKeyStatusSuccess = ai.aiKeyStatusSuccess,
            aiKeyStatusError = ai.aiKeyStatusError,
            analyzingRepoId = ai.analyzingRepoId,
            isOrganizingBatch = ai.isOrganizingBatch,
            organizeCompletedCount = ai.organizeCompletedCount,
            organizeTotalCount = ai.organizeTotalCount,
            isAiSearching = ai.isAiSearching,
            aiSearchResults = liveAiResults,
            selectedBulkRepoIds = sanitizedBulkIds,
            cloudUser = cloud.cloudUser,
            isGoogleAuthBusy = cloud.isGoogleAuthBusy,
            isCloudSyncing = cloud.isCloudSyncing,
            cloudAuthError = cloud.cloudAuthError,
            cloudLastSyncedLabel = cloud.cloudLastSyncedLabel
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StarVaultUiState()
    )

    private fun filterAndSortRepos(
        repos: List<StarredRepo>,
        query: String,
        filter: StarsFilter,
        sortOrder: SortOrder
    ): List<StarredRepo> {
        val trimmedQuery = query.trim().lowercase()

        val byFilter = repos.filter { repo ->
            when (filter) {
                StarsFilter.All -> true
                StarsFilter.Untagged -> repo.allTags.isEmpty()
                is StarsFilter.Collection -> repo.collectionId == filter.id
                is StarsFilter.Tag -> repo.allTags.any { it.equals(filter.tag, ignoreCase = true) }
            }
        }

        val byQuery = if (trimmedQuery.isEmpty()) {
            byFilter
        } else {
            byFilter.filter { repo ->
                repo.fullName.lowercase().contains(trimmedQuery) ||
                    repo.name.lowercase().contains(trimmedQuery) ||
                    repo.owner.lowercase().contains(trimmedQuery) ||
                    (repo.description?.lowercase()?.contains(trimmedQuery) == true) ||
                    (repo.aiSummary?.lowercase()?.contains(trimmedQuery) == true) ||
                    (repo.language?.lowercase()?.contains(trimmedQuery) == true) ||
                    repo.personalNote.lowercase().contains(trimmedQuery) ||
                    repo.allTags.any { it.lowercase().contains(trimmedQuery) } ||
                    repo.githubTopics.any { it.lowercase().contains(trimmedQuery) }
            }
        }

        return when (sortOrder) {
            SortOrder.RECENTLY_STARRED -> byQuery.sortedBy { it.starredOrderIndex }
            SortOrder.MOST_STARS -> byQuery.sortedByDescending { it.stargazersCount }
            SortOrder.ALPHABETICAL -> byQuery.sortedBy { it.name.lowercase() }
        }
    }

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
        if (query.isBlank() && aiSearchResults.value != null) {
            aiSearchResults.value = null
        }
    }

    fun onSearchModeChange(mode: SearchMode) {
        searchMode.value = mode
        if (mode == SearchMode.LOCAL) {
            aiSearchJob?.cancel()
            isAiSearching.value = false
            aiSearchResults.value = null
        }
    }

    fun submitAiSearch() {
        val q = searchQuery.value.trim()
        if (q.isEmpty()) {
            _events.tryEmit("Enter a natural-language question to search with AI")
            return
        }
        if (uiState.value.preferences.aiApiKey.isBlank()) {
            _events.tryEmit("Add your AI API key in Settings to use AI Search")
            return
        }

        aiSearchJob?.cancel()
        aiSearchJob = viewModelScope.launch {
            isAiSearching.value = true
            try {
                val result = repository.performAiSearch(q)
                result.onSuccess { matches ->
                    aiSearchResults.value = matches
                    if (matches.isEmpty()) {
                        _events.tryEmit("AI found no matching repositories")
                    }
                }.onFailure { err ->
                    _events.tryEmit(err.message ?: "AI search failed")
                }
            } finally {
                isAiSearching.value = false
            }
        }
    }

    fun clearAiSearch() {
        aiSearchJob?.cancel()
        isAiSearching.value = false
        aiSearchResults.value = null
        searchQuery.value = ""
    }

    fun onFilterChange(filter: StarsFilter) {
        activeFilter.value = filter
    }

    fun onSortOrderChange(order: SortOrder) {
        sortOrder.value = order
    }

    fun clearSearchAndFilters() {
        searchQuery.value = ""
        activeFilter.value = StarsFilter.All
        aiSearchResults.value = null
    }

    fun openRepoDetail(repoId: Long) {
        selectedRepoId.value = repoId
    }

    fun dismissRepoDetail() {
        selectedRepoId.value = null
    }

    fun updatePersonalNote(repoId: Long, note: String) {
        viewModelScope.launch {
            repository.updatePersonalNote(repoId, note)
        }
    }

    fun addCustomTag(repoId: Long, tag: String) {
        viewModelScope.launch {
            repository.addCustomTag(repoId, tag)
        }
    }

    fun removeTag(repoId: Long, tag: String) {
        viewModelScope.launch {
            repository.removeTag(repoId, tag)
        }
    }

    fun assignCollection(repoId: Long, collectionId: String?) {
        viewModelScope.launch {
            repository.assignCollection(repoId, collectionId)
        }
    }

    fun createCollection(name: String, iconName: String, assignToRepoId: Long? = null) {
        viewModelScope.launch {
            val created = repository.createCollection(name, iconName, assignToRepoId)
            if (created != null) {
                _events.tryEmit("Created collection \"${created.name}\"")
            }
        }
    }

    fun renameCollection(collectionId: String, newName: String, newIconName: String) {
        viewModelScope.launch {
            repository.renameCollection(collectionId, newName, newIconName)
            _events.tryEmit("Collection updated")
        }
    }

    fun deleteCollection(collectionId: String) {
        viewModelScope.launch {
            if (activeFilter.value == StarsFilter.Collection(collectionId)) {
                activeFilter.value = StarsFilter.All
            }
            repository.deleteCollection(collectionId)
            _events.tryEmit("Collection deleted")
        }
    }

    fun toggleBulkSelect(repoId: Long) {
        val current = selectedBulkRepoIds.value
        selectedBulkRepoIds.value = if (repoId in current) current - repoId else current + repoId
    }

    fun selectAllBulk(repoIds: List<Long>) {
        selectedBulkRepoIds.value = repoIds.toSet()
    }

    fun clearBulkSelection() {
        selectedBulkRepoIds.value = emptySet()
    }

    fun bulkAssignCollection(collectionId: String?) {
        val ids = selectedBulkRepoIds.value
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.bulkAssignCollection(ids, collectionId)
            selectedBulkRepoIds.value = emptySet()
            val label = uiState.value.collections.firstOrNull { it.id == collectionId }?.name ?: "None"
            _events.tryEmit("Moved ${ids.size} ${if (ids.size == 1) "repo" else "repos"} to $label")
        }
    }

    fun bulkCreateCollectionAndAssign(name: String, iconName: String) {
        val ids = selectedBulkRepoIds.value
        if (ids.isEmpty() || name.isBlank()) return
        viewModelScope.launch {
            val created = repository.createCollection(name, iconName)
            if (created != null) {
                repository.bulkAssignCollection(ids, created.id)
                selectedBulkRepoIds.value = emptySet()
                _events.tryEmit("Moved ${ids.size} ${if (ids.size == 1) "repo" else "repos"} to ${created.name}")
            }
        }
    }

    fun bulkAddTag(tag: String) {
        val ids = selectedBulkRepoIds.value
        val cleaned = tag.trim().removePrefix("#").trim()
        if (ids.isEmpty() || cleaned.isEmpty()) return
        viewModelScope.launch {
            repository.bulkAddTag(ids, cleaned)
            selectedBulkRepoIds.value = emptySet()
            _events.tryEmit("Added #$cleaned to ${ids.size} ${if (ids.size == 1) "repo" else "repos"}")
        }
    }

    fun reanalyzeAllRepos() {
        if (isOrganizingBatch.value) return
        if (uiState.value.preferences.aiApiKey.isBlank()) {
            _events.tryEmit("Add your AI API key in Settings first")
            return
        }
        if (uiState.value.allRepos.isEmpty()) {
            _events.tryEmit("No repositories to analyze")
            return
        }
        viewModelScope.launch {
            repository.resetAllAiAnalysisFlags()
            startAutoOrganizeUntagged()
        }
    }

    fun clearLocalCache() {
        viewModelScope.launch {
            syncJob?.cancel()
            organizeJob?.cancel()
            aiSearchJob?.cancel()
            selectedRepoId.value = null
            selectedBulkRepoIds.value = emptySet()
            aiSearchResults.value = null
            searchQuery.value = ""
            activeFilter.value = StarsFilter.All
            repository.clearLocalCache()
            _events.tryEmit("Local cache cleared")
        }
    }

    fun analyzeSingleRepo(repoId: Long) {
        if (analyzingRepoId.value != null) return
        if (uiState.value.preferences.aiApiKey.isBlank()) {
            _events.tryEmit("Add your AI API key in Settings first")
            return
        }
        viewModelScope.launch {
            analyzingRepoId.value = repoId
            try {
                val result = repository.analyzeSingleRepoWithAi(repoId)
                result.onSuccess { updated ->
                    _events.tryEmit("Analyzed ${updated.name}")
                }.onFailure { err ->
                    _events.tryEmit(err.message ?: "AI analysis failed")
                }
            } finally {
                analyzingRepoId.value = null
            }
        }
    }

    fun startAutoOrganizeUntagged() {
        if (isOrganizingBatch.value) return
        if (uiState.value.preferences.aiApiKey.isBlank()) {
            _events.tryEmit("Add your AI API key in Settings first")
            return
        }
        val initialTotal = uiState.value.unanalyzedCount
        if (initialTotal == 0) {
            _events.tryEmit("All repositories are already organized")
            return
        }

        organizeJob = viewModelScope.launch {
            isOrganizingBatch.value = true
            organizeCompletedCount.value = 0
            organizeTotalCount.value = initialTotal
            try {
                val result = repository.autoOrganizeUntagged { completed, total ->
                    organizeCompletedCount.value = completed
                    organizeTotalCount.value = total
                }
                result.onSuccess { summary ->
                    _events.tryEmit("Organized ${summary.analyzedCount} of ${summary.totalAttempted} repositories")
                }.onFailure { err ->
                    _events.tryEmit(err.message ?: "Auto-organize stopped with an error")
                }
            } catch (_: CancellationException) {
                _events.tryEmit("Paused — completed repos saved")
            } finally {
                isOrganizingBatch.value = false
            }
        }
    }

    fun cancelAutoOrganize() {
        organizeJob?.cancel()
        organizeJob = null
    }

    fun notifyMessage(message: String) {
        _events.tryEmit(message)
    }

    fun updateGithubPat(pat: String) {
        connectedUsername.value = null
        connectionError.value = null
        viewModelScope.launch {
            repository.updatePreferences { it.copy(githubPat = pat) }
        }
    }

    fun updateKeepUnstarredWithNotes(keep: Boolean) {
        viewModelScope.launch {
            repository.updatePreferences { it.copy(keepUnstarredWithNotes = keep) }
        }
    }

    fun updateAutoSyncEnabled(enabled: Boolean, appContext: Context) {
        viewModelScope.launch {
            repository.updatePreferences { it.copy(autoSyncEnabled = enabled) }
            runCatching {
                StarSyncScheduler.syncWithPreference(appContext.applicationContext, enabled)
            }
        }
    }

    /**
     * Called on Lifecycle ON_RESUME (both initial launch and returning from background):
     * 1. Reloads repo list from disk if `lastSyncTimestamp` changed while backgrounded.
     * 2. Ensures the 6-hour WorkManager schedule reflects the saved setting.
     * 3. If Auto-sync is ON, PAT is present, and >15 min elapsed, silently runs fast delta sync.
     */
    fun onAppResumed(appContext: Context) {
        viewModelScope.launch {
            repository.reloadIfSyncTimestampChanged()
            val prefs = repository.currentPreferencesSnapshot()
            runCatching {
                StarSyncScheduler.syncWithPreference(appContext.applicationContext, prefs.autoSyncEnabled)
            }

            if (prefs.autoSyncEnabled && prefs.githubPat.isNotBlank()) {
                val elapsedMs = System.currentTimeMillis() - prefs.lastSyncTimestamp
                if (elapsedMs > AUTO_SYNC_COOLDOWN_MS &&
                    launchAutoSyncJob?.isActive != true &&
                    !repository.isSyncCurrentlyRunning()
                ) {
                    launchAutoSyncJob = viewModelScope.launch(Dispatchers.IO) {
                        repository.deltaSyncFromGitHub()
                    }
                }
            }
        }
    }

    fun updateAiProvider(provider: AiProviderType) {
        aiKeyStatusSuccess.value = null
        aiKeyStatusError.value = null
        viewModelScope.launch {
            repository.updatePreferences { current ->
                val isKnownDefault = current.aiModelId.isBlank() ||
                    AiProviderType.entries.any { it.defaultModelId == current.aiModelId } ||
                    current.aiModelId.startsWith("gemini-", ignoreCase = true) && provider == AiProviderType.OPENAI_COMPATIBLE ||
                    !current.aiModelId.startsWith("gemini", ignoreCase = true) && provider == AiProviderType.GEMINI
                current.copy(
                    aiProvider = provider,
                    aiModelId = if (isKnownDefault) provider.defaultModelId else current.aiModelId
                )
            }
        }
    }

    fun updateAiApiKey(apiKey: String) {
        aiKeyStatusSuccess.value = null
        aiKeyStatusError.value = null
        viewModelScope.launch {
            repository.updatePreferences { it.copy(aiApiKey = apiKey) }
        }
    }

    fun updateAiModelId(modelId: String) {
        aiKeyStatusSuccess.value = null
        aiKeyStatusError.value = null
        viewModelScope.launch {
            repository.updatePreferences { it.copy(aiModelId = modelId) }
        }
    }

    fun updateCustomBaseUrl(baseUrl: String) {
        aiKeyStatusSuccess.value = null
        aiKeyStatusError.value = null
        viewModelScope.launch {
            repository.updatePreferences { it.copy(customBaseUrl = baseUrl) }
        }
    }

    fun testAiKey() {
        if (isTestingAiKey.value) return
        viewModelScope.launch {
            isTestingAiKey.value = true
            aiKeyStatusSuccess.value = null
            aiKeyStatusError.value = null
            val result = repository.testAiKey()
            isTestingAiKey.value = false
            result.onSuccess { reply ->
                val okText = "AI key verified (${reply.take(40)})"
                aiKeyStatusSuccess.value = okText
                _events.tryEmit(okText)
            }.onFailure { err ->
                val errText = err.message ?: "AI key test failed"
                aiKeyStatusError.value = errText
                _events.tryEmit(errText)
            }
        }
    }

    fun testGitHubConnection() {
        if (isTestingConnection.value) return
        viewModelScope.launch {
            isTestingConnection.value = true
            connectionError.value = null
            val result = repository.testGitHubConnection()
            isTestingConnection.value = false
            result.onSuccess { username ->
                connectedUsername.value = username
                connectionError.value = null
                _events.tryEmit("Connected to GitHub as @$username")
            }.onFailure { err ->
                connectedUsername.value = null
                val msg = err.message ?: "Connection test failed"
                connectionError.value = msg
                _events.tryEmit(msg)
            }
        }
    }

    fun syncFromGitHub(fromPullToRefresh: Boolean = false) {
        if (isSyncing.value) return
        syncJob = viewModelScope.launch {
            isSyncing.value = true
            isPullRefreshing.value = fromPullToRefresh
            syncProgressCount.value = 0
            try {
                val result = repository.syncFromGitHub(
                    onProgress = { fetched ->
                        syncProgressCount.value = fetched
                    }
                )
                result.onSuccess { summary ->
                    if (summary.skipped) {
                        _events.tryEmit("Sync already in progress")
                    } else {
                        val message = if (summary.keptUnstarredCount > 0) {
                            "Synced ${summary.syncedCount} stars (${summary.keptUnstarredCount} unstarred with notes kept)"
                        } else {
                            "Synced ${summary.syncedCount} starred repositories from GitHub"
                        }
                        _events.tryEmit(message)
                    }
                }.onFailure { err ->
                    _events.tryEmit(err.message ?: "GitHub sync failed")
                }
            } catch (_: CancellationException) {
                _events.tryEmit("Sync cancelled")
            } finally {
                isSyncing.value = false
                isPullRefreshing.value = false
            }
        }
    }

    fun cancelSync() {
        syncJob?.cancel()
        syncJob = null
    }

    fun clearAllStarsForEmptyPreview() {
        viewModelScope.launch {
            selectedRepoId.value = null
            aiSearchResults.value = null
            repository.clearAllReposForEmptyPreview()
            _events.tryEmit("Sample stars cleared")
        }
    }

    fun loadSampleStars() {
        viewModelScope.launch {
            repository.loadSampleStars()
            _events.tryEmit("Loaded 5 sample starred repositories")
        }
    }

    fun exportLibraryJson(): String = repository.exportLibraryJson()

    fun importLibraryJson(rawJson: String) {
        viewModelScope.launch {
            val result = repository.importLibraryJson(rawJson)
            result.onSuccess { count ->
                _events.tryEmit("Restored $count repositories from backup")
            }.onFailure {
                _events.tryEmit("Invalid StarVault backup file")
            }
        }
    }

    private fun formatCurrentTimeShort(): String {
        val formatter = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
        return formatter.format(Date())
    }

    class Factory(private val repository: StarVaultRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StarVaultViewModel(repository) as T
        }
    }

    companion object {
        private const val TAG = "StarVaultVM"
        const val AUTO_SYNC_COOLDOWN_MS = 15 * 60 * 1000L
    }
}
