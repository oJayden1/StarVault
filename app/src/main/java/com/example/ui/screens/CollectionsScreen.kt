package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CollectionFolder
import com.example.ui.StarVaultUiState
import com.example.ui.components.BulkCollectionPickerDialog
import com.example.ui.components.BulkSelectionActionBar
import com.example.ui.components.BulkTagPickerDialog
import com.example.ui.components.RepoCard
import com.example.ui.components.collectionIconOptions
import com.example.ui.components.resolveCollectionIcon

private sealed interface CollectionDrillDown {
    data class Folder(val folderId: String) : CollectionDrillDown
    data class TagGroup(val tag: String) : CollectionDrillDown
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollectionsScreen(
    uiState: StarVaultUiState,
    onCreateCollection: (name: String, iconName: String) -> Unit,
    onRenameCollection: (id: String, name: String, iconName: String) -> Unit,
    onDeleteCollection: (id: String) -> Unit,
    onRepoClick: (Long) -> Unit,
    onToggleBulkSelect: (Long) -> Unit,
    onSelectAllBulk: (List<Long>) -> Unit,
    onClearBulkSelection: () -> Unit,
    onBulkAssignCollection: (String?) -> Unit,
    onBulkCreateCollectionAndAssign: (String, String) -> Unit,
    onBulkAddTag: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeDrillDown by remember { mutableStateOf<CollectionDrillDown?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf<CollectionFolder?>(null) }
    var deletingFolder by remember { mutableStateOf<CollectionFolder?>(null) }
    var showBulkCollectionDialog by remember { mutableStateOf(false) }
    var showBulkTagDialog by remember { mutableStateOf(false) }

    if (uiState.isBulkSelectionActive) {
        BackHandler { onClearBulkSelection() }
    } else if (activeDrillDown != null) {
        BackHandler { activeDrillDown = null }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        AnimatedContent(
            targetState = activeDrillDown,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "collections_drill_down",
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) { drill ->
            when (drill) {
                is CollectionDrillDown.Folder -> {
                    val folder = uiState.collections.firstOrNull { it.id == drill.folderId }
                    if (folder == null) {
                        activeDrillDown = null
                    } else {
                        val repos = remember(uiState.allRepos, folder.id) {
                            uiState.allRepos.filter { it.collectionId == folder.id }
                        }
                        var menuExpanded by remember { mutableStateOf(false) }

                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        onClearBulkSelection()
                                        activeDrillDown = null
                                    },
                                    modifier = Modifier.testTag("collection_back_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Back to collections"
                                    )
                                }
                                Icon(
                                    imageVector = resolveCollectionIcon(folder.iconName),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${repos.size} ${if (repos.size == 1) "repo" else "repos"} • Long-press to select",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Box {
                                    IconButton(
                                        onClick = { menuExpanded = true },
                                        modifier = Modifier.testTag("collection_options_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = "Folder options"
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Rename folder") },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Edit, contentDescription = null)
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                editingFolder = folder
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete folder") },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                deletingFolder = folder
                                            }
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(visible = uiState.isBulkSelectionActive) {
                                BulkSelectionActionBar(
                                    selectedCount = uiState.selectedBulkRepoIds.size,
                                    onClearSelection = onClearBulkSelection,
                                    onSelectAll = { onSelectAllBulk(repos.map { it.id }) },
                                    onOpenCollectionPicker = { showBulkCollectionDialog = true },
                                    onOpenTagPicker = { showBulkTagDialog = true },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                )
                            }

                            if (repos.isEmpty()) {
                                EmptyFolderDetail(
                                    message = "No repositories assigned to \"${folder.name}\" yet. Tap any star or long-press cards to bulk-assign.",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(24.dp)
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(repos, key = { it.id }) { repo ->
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

                is CollectionDrillDown.TagGroup -> {
                    val repos = remember(uiState.allRepos, drill.tag) {
                        uiState.allRepos.filter { repo ->
                            repo.allTags.any { it.equals(drill.tag, ignoreCase = true) }
                        }
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    onClearBulkSelection()
                                    activeDrillDown = null
                                },
                                modifier = Modifier.testTag("tag_group_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back to collections"
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Tag,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "#${drill.tag}",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "${repos.size} ${if (repos.size == 1) "repo" else "repos"} • Long-press to select",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        AnimatedVisibility(visible = uiState.isBulkSelectionActive) {
                            BulkSelectionActionBar(
                                selectedCount = uiState.selectedBulkRepoIds.size,
                                onClearSelection = onClearBulkSelection,
                                onSelectAll = { onSelectAllBulk(repos.map { it.id }) },
                                onOpenCollectionPicker = { showBulkCollectionDialog = true },
                                onOpenTagPicker = { showBulkTagDialog = true },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(repos, key = { it.id }) { repo ->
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

                null -> {
                    val folderRows = remember(uiState.collections) {
                        uiState.collections.chunked(2)
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("collections_overview_list"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 16.dp,
                            bottom = 88.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        item(key = "header") {
                            Column {
                                Text(
                                    text = "Collections",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Custom folders & all tags",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // 2-Column Custom Folders Grid
                        item(key = "folders_header") {
                            Text(
                                text = "Folders",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (uiState.collections.isEmpty()) {
                            item(key = "empty_folders") {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "No folders yet. Tap + to create your first collection.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }
                        } else {
                            items(
                                items = folderRows,
                                key = { row -> row.joinToString("_") { it.id } }
                            ) { rowFolders ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowFolders.forEach { folder ->
                                        val count = uiState.allRepos.count { it.collectionId == folder.id }
                                        CollectionGridCard(
                                            folder = folder,
                                            repoCount = count,
                                            onClick = {
                                                activeDrillDown = CollectionDrillDown.Folder(folder.id)
                                            },
                                            onRename = { editingFolder = folder },
                                            onDelete = { deletingFolder = folder },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (rowFolders.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }

                        // All Tags Section (clickable FilterChips with counts)
                        item(key = "all_tags_section") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = "All Tags",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                if (uiState.tagCounts.isEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Tags added manually or by AI will appear here for quick filtering.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                } else {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        uiState.tagCounts.forEach { (tag, count) ->
                                            FilterChip(
                                                selected = false,
                                                onClick = {
                                                    activeDrillDown = CollectionDrillDown.TagGroup(tag)
                                                },
                                                label = { Text("#$tag ($count)") },
                                                modifier = Modifier.testTag("all_tags_chip_$tag")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // FAB (+) for creating collections when on overview
        if (activeDrillDown == null) {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .testTag("create_collection_fab")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "New collection"
                )
            }
        }
    }

    if (showCreateDialog) {
        CollectionEditorDialog(
            title = "New Collection",
            initialName = "",
            initialIcon = "folder",
            confirmLabel = "Create",
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, icon ->
                onCreateCollection(name, icon)
                showCreateDialog = false
            }
        )
    }

    editingFolder?.let { folder ->
        CollectionEditorDialog(
            title = "Rename Collection",
            initialName = folder.name,
            initialIcon = folder.iconName,
            confirmLabel = "Save",
            onDismiss = { editingFolder = null },
            onConfirm = { name, icon ->
                onRenameCollection(folder.id, name, icon)
                editingFolder = null
            }
        )
    }

    deletingFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text("Delete \"${folder.name}\"?") },
            text = {
                Text("Repositories inside this folder will stay in your Stars feed and simply become unassigned.")
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        if ((activeDrillDown as? CollectionDrillDown.Folder)?.folderId == folder.id) {
                            activeDrillDown = null
                        }
                        onDeleteCollection(folder.id)
                        deletingFolder = null
                    },
                    modifier = Modifier.testTag("confirm_delete_collection_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) {
                    Text("Cancel")
                }
            }
        )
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
private fun CollectionGridCard(
    folder: CollectionFolder,
    repoCount: Int,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.testTag("collection_folder_card_${folder.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = resolveCollectionIcon(folder.iconName),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("folder_menu_${folder.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Folder actions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$repoCount ${if (repoCount == 1) "repo" else "repos"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EmptyFolderDetail(
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.FolderOpen,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollectionEditorDialog(
    title: String,
    initialName: String,
    initialIcon: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, iconName: String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var selectedIcon by remember { mutableStateOf(initialIcon) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder name") },
                    placeholder = { Text("e.g. Self-Hosting") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("collection_dialog_name_input")
                )

                Text(
                    text = "Icon",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    collectionIconOptions.forEach { option ->
                        FilterChip(
                            selected = selectedIcon == option.key,
                            onClick = { selectedIcon = option.key },
                            label = { Text(option.label) },
                            leadingIcon = {
                                Icon(
                                    imageVector = option.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = { onConfirm(name, selectedIcon) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("collection_dialog_confirm_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
