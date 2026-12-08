package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.ui.components.RepoDetailSheet
import com.example.ui.screens.CollectionsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StarsScreen
import kotlinx.serialization.Serializable

@Serializable
data object StarsRoute

@Serializable
data object CollectionsRoute

@Serializable
data object SettingsRoute

private data class VaultTab(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val vaultTabs = listOf(
    VaultTab(
        route = StarsRoute,
        labelRes = R.string.tab_stars,
        selectedIcon = Icons.Filled.Star,
        unselectedIcon = Icons.Outlined.StarOutline,
        testTag = "nav_tab_stars"
    ),
    VaultTab(
        route = CollectionsRoute,
        labelRes = R.string.tab_collections,
        selectedIcon = Icons.Filled.FolderSpecial,
        unselectedIcon = Icons.Outlined.Folder,
        testTag = "nav_tab_collections"
    ),
    VaultTab(
        route = SettingsRoute,
        labelRes = R.string.tab_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings"
    )
)

@Composable
fun StarVaultApp(
    viewModel: StarVaultViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onAppResumed(context.applicationContext)
    }

    LaunchedEffect(Unit) {
        viewModel.attemptSilentGoogleSignIn(context)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun navigateToTab(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        vaultTabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            val label = stringResource(tab.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        vaultTabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            val label = stringResource(tab.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    // Non-blocking top sync progress bar
                    AnimatedVisibility(
                        visible = uiState.isSyncing,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        SyncProgressBanner(
                            fetchedCount = uiState.syncProgressCount,
                            onCancel = viewModel::cancelSync
                        )
                    }

                    // Non-blocking top AI batch organization progress bar
                    AnimatedVisibility(
                        visible = uiState.isOrganizingBatch,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        OrganizeProgressBanner(
                            completedCount = uiState.organizeCompletedCount,
                            totalCount = uiState.organizeTotalCount,
                            onCancel = viewModel::cancelAutoOrganize
                        )
                    }

                    NavHost(
                        navController = navController,
                        startDestination = StarsRoute,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable<StarsRoute> {
                            StarsScreen(
                                uiState = uiState,
                                onSearchQueryChange = viewModel::onSearchQueryChange,
                                onSearchModeChange = viewModel::onSearchModeChange,
                                onSubmitAiSearch = viewModel::submitAiSearch,
                                onClearAiSearch = viewModel::clearAiSearch,
                                onFilterChange = viewModel::onFilterChange,
                                onSortOrderChange = viewModel::onSortOrderChange,
                                onClearFilters = viewModel::clearSearchAndFilters,
                                onRepoClick = viewModel::openRepoDetail,
                                onToggleBulkSelect = viewModel::toggleBulkSelect,
                                onSelectAllBulk = viewModel::selectAllBulk,
                                onClearBulkSelection = viewModel::clearBulkSelection,
                                onBulkAssignCollection = viewModel::bulkAssignCollection,
                                onBulkCreateCollectionAndAssign = viewModel::bulkCreateCollectionAndAssign,
                                onBulkAddTag = viewModel::bulkAddTag,
                                onAutoOrganizeUntagged = viewModel::startAutoOrganizeUntagged,
                                onPullRefresh = { viewModel.syncFromGitHub(fromPullToRefresh = true) },
                                onNavigateToSettings = { navigateToTab(SettingsRoute) },
                                onLoadSampleStars = viewModel::loadSampleStars
                            )
                        }

                        composable<CollectionsRoute> {
                            CollectionsScreen(
                                uiState = uiState,
                                onCreateCollection = { name, icon ->
                                    viewModel.createCollection(name, icon)
                                },
                                onRenameCollection = viewModel::renameCollection,
                                onDeleteCollection = viewModel::deleteCollection,
                                onRepoClick = viewModel::openRepoDetail,
                                onToggleBulkSelect = viewModel::toggleBulkSelect,
                                onSelectAllBulk = viewModel::selectAllBulk,
                                onClearBulkSelection = viewModel::clearBulkSelection,
                                onBulkAssignCollection = viewModel::bulkAssignCollection,
                                onBulkCreateCollectionAndAssign = viewModel::bulkCreateCollectionAndAssign,
                                onBulkAddTag = viewModel::bulkAddTag
                            )
                        }

                        composable<SettingsRoute> {
                            SettingsScreen(
                                uiState = uiState,
                                onGoogleSignIn = { viewModel.signInWithGoogle(context) },
                                onCloudSyncNow = viewModel::syncCloudAccountNow,
                                onGoogleSignOut = { viewModel.signOutFromGoogle(context) },
                                onGithubPatChange = viewModel::updateGithubPat,
                                onTestConnection = viewModel::testGitHubConnection,
                                onSyncGitHub = { viewModel.syncFromGitHub(fromPullToRefresh = false) },
                                onCancelSync = viewModel::cancelSync,
                                onAutoSyncEnabledChange = { enabled ->
                                    viewModel.updateAutoSyncEnabled(enabled, context.applicationContext)
                                },
                                onKeepUnstarredWithNotesChange = viewModel::updateKeepUnstarredWithNotes,
                                onAiProviderChange = viewModel::updateAiProvider,
                                onAiApiKeyChange = viewModel::updateAiApiKey,
                                onTestAiKey = viewModel::testAiKey,
                                onAiModelIdChange = viewModel::updateAiModelId,
                                onCustomBaseUrlChange = viewModel::updateCustomBaseUrl,
                                onReanalyzeAllRepos = viewModel::reanalyzeAllRepos,
                                onClearLocalCache = viewModel::clearLocalCache,
                                onLoadSampleStars = viewModel::loadSampleStars,
                                onExportJson = viewModel::exportLibraryJson,
                                onImportJson = viewModel::importLibraryJson,
                                onNotify = viewModel::notifyMessage
                            )
                        }
                    }
                }
            }
        }
    }

    uiState.selectedRepo?.let { selected ->
        RepoDetailSheet(
            repo = selected,
            collections = uiState.collections,
            isAnalyzing = uiState.analyzingRepoId == selected.id,
            onDismiss = viewModel::dismissRepoDetail,
            onNoteChange = { note -> viewModel.updatePersonalNote(selected.id, note) },
            onAddTag = { tag -> viewModel.addCustomTag(selected.id, tag) },
            onRemoveTag = { tag -> viewModel.removeTag(selected.id, tag) },
            onAssignCollection = { colId -> viewModel.assignCollection(selected.id, colId) },
            onCreateCollectionAndAssign = { name, icon ->
                viewModel.createCollection(name, icon, assignToRepoId = selected.id)
            },
            onAnalyzeWithAi = { viewModel.analyzeSingleRepo(selected.id) },
            onNotify = viewModel::notifyMessage
        )
    }
}

@Composable
private fun SyncProgressBanner(
    fetchedCount: Int,
    onCancel: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sync_progress_banner")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (fetchedCount > 0) {
                            "Syncing stars... $fetchedCount fetched"
                        } else {
                            "Syncing stars..."
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                }

                TextButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.testTag("cancel_sync_button")
                ) {
                    Text("Cancel")
                }
            }

            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primaryContainer
            )
        }
    }
}

@Composable
private fun OrganizeProgressBanner(
    completedCount: Int,
    totalCount: Int,
    onCancel: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("organize_progress_banner")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Organizing $completedCount / $totalCount repos…",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                }

                TextButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    modifier = Modifier.testTag("cancel_organize_button")
                ) {
                    Text("Pause")
                }
            }

            val progress = if (totalCount > 0) {
                (completedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.secondaryContainer
            )
        }
    }
}
