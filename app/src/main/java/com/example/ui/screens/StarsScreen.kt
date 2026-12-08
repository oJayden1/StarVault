package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.SearchMode
import com.example.data.model.SortOrder
import com.example.data.model.StarsFilter
import com.example.ui.StarVaultUiState
import com.example.ui.components.BulkCollectionPickerDialog
import com.example.ui.components.BulkSelectionActionBar
import com.example.ui.components.BulkTagPickerDialog
import com.example.ui.components.RepoCard
import com.example.ui.components.resolveCollectionIcon

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarsScreen(
    uiState: StarVaultUiState,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (SearchMode) -> Unit,
    onSubmitAiSearch: () -> Unit,
    onClearAiSearch: () -> Unit,
    onFilterChange: (StarsFilter) -> Unit,
    onSortOrderChange: (SortOrder) -> Unit,
    onClearFilters: () -> Unit,
    onRepoClick: (Long) -> Unit,
    onToggleBulkSelect: (Long) -> Unit,
    onSelectAllBulk: (List<Long>) -> Unit,
    onClearBulkSelection: () -> Unit,
    onBulkAssignCollection: (String?) -> Unit,
    onBulkCreateCollectionAndAssign: (String, String) -> Unit,
    onBulkAddTag: (String) -> Unit,
    onAutoOrganizeUntagged: () -> Unit,
    onPullRefresh: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onLoadSampleStars: () -> Unit,
    modifier: Modifier = Modifier
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var showBulkCollectionDialog by remember { mutableStateOf(false) }
    var showBulkTagDialog by remember { mutableStateOf(false) }

    if (uiState.isBulkSelectionActive) {
        BackHandler { onClearBulkSelection() }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) {
            // Top Docked Material 3 SearchBar with Local/AI toggle + AnimatedContent transitions
            DockedVaultSearchBar(
                query = uiState.searchQuery,
                searchMode = uiState.searchMode,
                isAiSearching = uiState.isAiSearching,
                onQueryChange = onSearchQueryChange,
                onSearchModeChange = onSearchModeChange,
                onSubmitAiSearch = onSubmitAiSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp, bottom = 8.dp)
            )

            AnimatedVisibility(visible = uiState.isBulkSelectionActive) {
                val visibleIds = remember(uiState.filteredRepos, uiState.aiSearchResults) {
                    uiState.aiSearchResults?.map { it.repo.id } ?: uiState.filteredRepos.map { it.id }
                }
                BulkSelectionActionBar(
                    selectedCount = uiState.selectedBulkRepoIds.size,
                    onClearSelection = onClearBulkSelection,
                    onSelectAll = { onSelectAllBulk(visibleIds) },
                    onOpenCollectionPicker = { showBulkCollectionDialog = true },
                    onOpenTagPicker = { showBulkTagDialog = true },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            // Smooth AnimatedContent between Local FilterChips row and AI Search mode bar
            AnimatedContent(
                targetState = uiState.aiSearchResults != null,
                transitionSpec = {
                    (fadeIn() + slideInVertically { -it / 4 }) togetherWith
                        (fadeOut() + slideOutVertically { -it / 4 })
                },
                label = "search_filter_header_transition"
            ) { showingAiResults ->
                if (!showingAiResults) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            AssistChip(
                                onClick = { sortMenuExpanded = true },
                                label = { Text(uiState.sortOrder.shortLabel) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Sort,
                                        contentDescription = "Sort order",
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                modifier = Modifier.testTag("sort_chip")
                            )

                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false }
                            ) {
                                SortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(order.label) },
                                        onClick = {
                                            onSortOrderChange(order)
                                            sortMenuExpanded = false
                                        },
                                        leadingIcon = if (uiState.sortOrder == order) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        } else {
                                            null
                                        }
                                    )
                                }
                            }
                        }

                        FilterChip(
                            selected = uiState.activeFilter == StarsFilter.All,
                            onClick = { onFilterChange(StarsFilter.All) },
                            label = { Text("All") },
                            modifier = Modifier.testTag("filter_chip_all")
                        )

                        FilterChip(
                            selected = uiState.activeFilter == StarsFilter.Untagged,
                            onClick = { onFilterChange(StarsFilter.Untagged) },
                            label = { Text("Untagged") },
                            modifier = Modifier.testTag("filter_chip_untagged")
                        )

                        uiState.collections.forEach { collection ->
                            val isSelected = uiState.activeFilter == StarsFilter.Collection(collection.id)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    onFilterChange(
                                        if (isSelected) StarsFilter.All else StarsFilter.Collection(collection.id)
                                    )
                                },
                                label = { Text(collection.name) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = resolveCollectionIcon(collection.iconName),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("filter_chip_col_${collection.id}")
                            )
                        }

                        uiState.tagCounts.forEach { (tag, _) ->
                            val isSelected = (uiState.activeFilter as? StarsFilter.Tag)
                                ?.tag?.equals(tag, ignoreCase = true) == true
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    onFilterChange(
                                        if (isSelected) StarsFilter.All else StarsFilter.Tag(tag)
                                    )
                                },
                                label = { Text("#$tag") },
                                modifier = Modifier.testTag("filter_chip_tag_$tag")
                            )
                        }
                    }
                } else {
                    val count = uiState.aiSearchResults?.size ?: 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "AI Search • $count ${if (count == 1) "match" else "matches"}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )

                        AssistChip(
                            onClick = onClearAiSearch,
                            label = { Text("Clear AI Search") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("clear_ai_search_chip")
                        )
                    }
                }
            }

            AnimatedVisibility(visible = uiState.isAiSearching) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("ai_searching_indicator")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Searching your stars with AI…",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            // Repo feed or empty states with pull-to-refresh
            PullToRefreshBox(
                isRefreshing = uiState.isPullRefreshing,
                onRefresh = onPullRefresh,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("stars_pull_to_refresh")
            ) {
                when {
                    uiState.allRepos.isEmpty() -> {
                        EmptyVaultState(
                            onNavigateToSettings = onNavigateToSettings,
                            onLoadSampleStars = onLoadSampleStars,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                        )
                    }

                    uiState.aiSearchResults != null -> {
                        val aiResults = uiState.aiSearchResults
                        if (aiResults.isEmpty()) {
                            NoAiMatchesState(
                                onClearAiSearch = onClearAiSearch,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp)
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("ai_search_results_list"),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 8.dp,
                                    bottom = 24.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(
                                    items = aiResults,
                                    key = { it.repo.id }
                                ) { match ->
                                    val isSelected = match.repo.id in uiState.selectedBulkRepoIds
                                    RepoCard(
                                        repo = match.repo,
                                        isSelected = isSelected,
                                        aiMatchReason = match.reason,
                                        onClick = {
                                            if (uiState.isBulkSelectionActive) {
                                                onToggleBulkSelect(match.repo.id)
                                            } else {
                                                onRepoClick(match.repo.id)
                                            }
                                        },
                                        onLongClick = { onToggleBulkSelect(match.repo.id) }
                                    )
                                }
                            }
                        }
                    }

                    uiState.filteredRepos.isEmpty() -> {
                        NoMatchingStarsState(
                            onClearFilters = onClearFilters,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("stars_repo_list"),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 24.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (!uiState.hasRealSyncOccurred) {
                                item(key = "preview_banner") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Previewing ${uiState.allRepos.size} sample stars",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                text = "Connect GitHub",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable(role = Role.Button, onClick = onNavigateToSettings)
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (uiState.unanalyzedCount > 0 && !uiState.isOrganizingBatch) {
                                item(key = "auto_organize_action") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.AutoAwesome,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = "${uiState.unanalyzedCount} unorganized ${if (uiState.unanalyzedCount == 1) "star" else "stars"}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }

                                            FilledTonalButton(
                                                onClick = onAutoOrganizeUntagged,
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                modifier = Modifier.testTag("auto_organize_untagged_button")
                                            ) {
                                                Text(
                                                    text = "Auto-Organize Untagged",
                                                    style = MaterialTheme.typography.labelMedium
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            items(
                                items = uiState.filteredRepos,
                                key = { it.id }
                            ) { repo ->
                                val isSelected = repo.id in uiState.selectedBulkRepoIds
                                RepoCard(
                                    repo = repo,
                                    isSelected = isSelected,
                                    onClick = {
                                        if (uiState.isBulkSelectionActive) {
                                            onToggleBulkSelect(repo.id)
                                        } else {
                                            onRepoClick(repo.id)
                                        }
                                    },
                                    onLongClick = { onToggleBulkSelect(repo.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBulkCollectionDialog) {
        BulkCollectionPickerDialog(
            selectedCount = uiState.selectedBulkRepoIds.size,
            collections = uiState.collections,
            onDismiss = { showBulkCollectionDialog = false },
            onSelectCollection = { colId ->
                showBulkCollectionDialog = false
                onBulkAssignCollection(colId)
            },
            onCreateAndAssign = { name, icon ->
                showBulkCollectionDialog = false
                onBulkCreateCollectionAndAssign(name, icon)
            }
        )
    }

    if (showBulkTagDialog) {
        BulkTagPickerDialog(
            selectedCount = uiState.selectedBulkRepoIds.size,
            existingTags = uiState.tagCounts.map { it.first },
            onDismiss = { showBulkTagDialog = false },
            onApplyTag = { tag ->
                showBulkTagDialog = false
                onBulkAddTag(tag)
            }
        )
    }
}

@Composable
private fun DockedVaultSearchBar(
    query: String,
    searchMode: SearchMode,
    isAiSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onSearchModeChange: (SearchMode) -> Unit,
    onSubmitAiSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val isAi = searchMode == SearchMode.AI

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedContent(
                targetState = isAi,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "search_leading_icon"
            ) { aiActive ->
                Icon(
                    imageVector = if (aiActive) Icons.Rounded.AutoAwesome else Icons.Rounded.Search,
                    contentDescription = if (aiActive) "AI Search" else "Local Search",
                    tint = if (aiActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    AnimatedContent(
                        targetState = isAi,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "search_placeholder"
                    ) { aiActive ->
                        Text(
                            text = if (aiActive) {
                                "Ask AI across your stars…"
                            } else {
                                stringResource(R.string.search_placeholder_local)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }

                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            if (isAi) {
                                onSubmitAiSearch()
                            }
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stars_search_input")
                )
            }

            if (isAi && query.isNotBlank()) {
                IconButton(
                    onClick = {
                        focusManager.clearFocus()
                        onSubmitAiSearch()
                    },
                    enabled = !isAiSearching,
                    modifier = Modifier.testTag("submit_ai_search_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Run AI search",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.testTag("clear_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Segmented Local / AI toggle pill
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLowest
            ) {
                Row(
                    modifier = Modifier.padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SearchModePill(
                        label = SearchMode.LOCAL.label,
                        selected = searchMode == SearchMode.LOCAL,
                        onClick = { onSearchModeChange(SearchMode.LOCAL) },
                        modifier = Modifier.testTag("search_mode_local")
                    )
                    SearchModePill(
                        label = SearchMode.AI.label,
                        selected = searchMode == SearchMode.AI,
                        onClick = { onSearchModeChange(SearchMode.AI) },
                        modifier = Modifier.testTag("search_mode_ai")
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(bgColor)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun EmptyVaultState(
    onNavigateToSettings: () -> Unit,
    onLoadSampleStars: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_vault),
            contentDescription = "Empty star vault illustration",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .widthIn(max = 260.dp)
                .height(180.dp)
                .clip(RoundedCornerShape(24.dp))
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = stringResource(R.string.empty_stars_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.empty_stars_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp)
        )

        Spacer(modifier = Modifier.height(20.dp))

        FilledTonalButton(
            onClick = onNavigateToSettings,
            modifier = Modifier.testTag("empty_open_settings_button")
        ) {
            Text(stringResource(R.string.action_open_settings))
        }

        Spacer(modifier = Modifier.height(8.dp))

        TextButton(
            onClick = onLoadSampleStars,
            modifier = Modifier.testTag("empty_load_samples_button")
        ) {
            Text(stringResource(R.string.action_load_samples))
        }
    }
}

@Composable
private fun NoMatchingStarsState(
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.SearchOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "No matching stars",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Try a different keyword or clear active filters.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(16.dp))

        FilledTonalButton(
            onClick = onClearFilters,
            modifier = Modifier.testTag("clear_filters_button")
        ) {
            Text("Clear filters")
        }
    }
}

@Composable
private fun NoAiMatchesState(
    onClearAiSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "No semantic matches found",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Try rephrasing your query or clear AI Search to browse all stars.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(16.dp))

        FilledTonalButton(
            onClick = onClearAiSearch,
            modifier = Modifier.testTag("empty_clear_ai_search_button")
        ) {
            Text("Clear AI Search")
        }
    }
}
