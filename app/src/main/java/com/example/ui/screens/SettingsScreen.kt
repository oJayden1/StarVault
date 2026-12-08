package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.model.AiProviderType
import com.example.data.model.geminiModelPresets
import com.example.ui.StarVaultUiState
import com.example.ui.components.formatIsoDateShort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    uiState: StarVaultUiState,
    onGoogleSignIn: () -> Unit,
    onCloudSyncNow: () -> Unit,
    onGoogleSignOut: () -> Unit,
    onGithubPatChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onSyncGitHub: () -> Unit,
    onCancelSync: () -> Unit,
    onAutoSyncEnabledChange: (Boolean) -> Unit,
    onKeepUnstarredWithNotesChange: (Boolean) -> Unit,
    onAiProviderChange: (AiProviderType) -> Unit,
    onAiApiKeyChange: (String) -> Unit,
    onTestAiKey: () -> Unit,
    onAiModelIdChange: (String) -> Unit,
    onCustomBaseUrlChange: (String) -> Unit,
    onReanalyzeAllRepos: () -> Unit,
    onClearLocalCache: () -> Unit,
    onLoadSampleStars: () -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = uiState.preferences

    var showGithubPat by remember { mutableStateOf(false) }
    var showAiKey by remember { mutableStateOf(false) }
    var confirmClearCacheDialog by remember { mutableStateOf(false) }
    var confirmReanalyzeDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val payload = onExportJson()
                val writeResult = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }
                }
                writeResult.onSuccess {
                    onNotify("Organization backup exported")
                }.onFailure {
                    onNotify("Failed to export backup")
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("Unable to read selected file")
                    }
                }
                readResult.onSuccess { content ->
                    onImportJson(content)
                }.onFailure {
                    onNotify("Failed to read backup file")
                }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Account sync, GitHub token, BYOK AI model, and backups",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 0. Cloud Account & Sync (Optional Google Sign-In)
            SettingsSectionCard(
                title = "Cloud Account & Sync",
                icon = Icons.Rounded.CloudSync
            ) {
                val account = uiState.cloudUser
                if (account == null) {
                    Text(
                        text = "Sign in with Google to sync your GitHub token, AI keys, folders, tags, and personal notes across devices. Everything continues working locally if you stay signed out.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    uiState.cloudAuthError?.let { errorMsg ->
                        StatusBanner(
                            text = errorMsg,
                            isError = true,
                            modifier = Modifier.testTag("google_auth_error")
                        )
                    }

                    Button(
                        onClick = onGoogleSignIn,
                        enabled = !uiState.isGoogleAuthBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("google_sign_in_button")
                    ) {
                        if (uiState.isGoogleAuthBusy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Signing in…")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Sign in with Google")
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_account_status")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = account.displayName?.takeIf { it.isNotBlank() } ?: "Google Account",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                account.email?.takeIf { it.isNotBlank() }?.let { email ->
                                    Text(
                                        text = email,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                Text(
                                    text = when {
                                        uiState.isCloudSyncing -> "Syncing private preferences & organization…"
                                        uiState.cloudLastSyncedLabel != null -> "Synced • ${uiState.cloudLastSyncedLabel}"
                                        else -> "Private cross-device sync active"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }

                    uiState.cloudAuthError?.let { errorMsg ->
                        StatusBanner(
                            text = errorMsg,
                            isError = true,
                            modifier = Modifier.testTag("google_auth_error")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onCloudSyncNow,
                            enabled = !uiState.isCloudSyncing && !uiState.isGoogleAuthBusy,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("cloud_sync_now_button")
                        ) {
                            if (uiState.isCloudSyncing) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.CloudSync,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync Account")
                        }

                        OutlinedButton(
                            onClick = onGoogleSignOut,
                            enabled = !uiState.isGoogleAuthBusy,
                            modifier = Modifier.testTag("google_sign_out_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sign Out")
                        }
                    }
                }
            }

            // 1. GitHub Sync Section
            SettingsSectionCard(
                title = "GitHub Sync",
                icon = Icons.Rounded.Sync
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = prefs.githubPat,
                        onValueChange = onGithubPatChange,
                        label = { Text("GitHub PAT") },
                        placeholder = { Text("ghp_xxxxxxxxxxxx") },
                        singleLine = true,
                        visualTransformation = if (showGithubPat) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showGithubPat = !showGithubPat },
                                modifier = Modifier.testTag("toggle_github_pat_visibility")
                            ) {
                                Icon(
                                    imageVector = if (showGithubPat) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (showGithubPat) "Hide token" else "Show token"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("github_pat_input")
                    )

                    FilledTonalButton(
                        onClick = onTestConnection,
                        enabled = !uiState.isTestingConnection && prefs.githubPat.isNotBlank(),
                        modifier = Modifier.testTag("test_connection_button")
                    ) {
                        if (uiState.isTestingConnection) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test")
                    }
                }

                uiState.connectedUsername?.let { username ->
                    StatusBanner(
                        text = "Connected as @$username",
                        isError = false,
                        modifier = Modifier.testTag("connected_username_badge")
                    )
                }

                uiState.connectionError?.let { errorMsg ->
                    StatusBanner(text = errorMsg, isError = true)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = "Auto-sync stars",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Checks on launch and every 6 hours in the background",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.autoSyncEnabled,
                        onCheckedChange = onAutoSyncEnabledChange,
                        modifier = Modifier.testTag("auto_sync_stars_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = "Keep unstarred repos with notes",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Preserve repos you unstar on GitHub if they have personal notes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.keepUnstarredWithNotes,
                        onCheckedChange = onKeepUnstarredWithNotesChange,
                        modifier = Modifier.testTag("keep_unstarred_notes_switch")
                    )
                }

                val statusText = when {
                    uiState.hasRealSyncOccurred && uiState.lastSyncedAt != null ->
                        "Synced ${uiState.allRepos.size} stars • ${formatIsoDateShort(uiState.lastSyncedAt)}"
                    uiState.allRepos.isEmpty() ->
                        "No stars synced yet"
                    else ->
                        "Preview mode (${uiState.allRepos.size} sample stars)"
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (uiState.isSyncing) {
                        FilledTonalButton(
                            onClick = onCancelSync,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_cancel_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Cancel (${uiState.syncProgressCount})")
                        }
                    } else {
                        Button(
                            onClick = onSyncGitHub,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sync_github_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Sync Stars")
                        }
                    }

                    if (uiState.allRepos.isEmpty()) {
                        OutlinedButton(
                            onClick = onLoadSampleStars,
                            modifier = Modifier.testTag("settings_load_samples_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Load Samples")
                        }
                    }
                }
            }

            // 2. BYOK AI Provider & Model Config
            SettingsSectionCard(
                title = "AI Configuration (BYOK)",
                icon = Icons.Rounded.AutoAwesome
            ) {
                Text(
                    text = "Provider",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AiProviderType.entries.forEachIndexed { index, provider ->
                        SegmentedButton(
                            selected = prefs.aiProvider == provider,
                            onClick = { onAiProviderChange(provider) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = AiProviderType.entries.size
                            ),
                            modifier = Modifier.testTag("ai_provider_${provider.name.lowercase()}")
                        ) {
                            Text(
                                text = provider.displayName,
                                maxLines = 1
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = prefs.aiApiKey,
                        onValueChange = onAiApiKeyChange,
                        label = { Text("${prefs.aiProvider.displayName} API Key") },
                        placeholder = { Text("Stored locally on device") },
                        singleLine = true,
                        visualTransformation = if (showAiKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showAiKey = !showAiKey },
                                modifier = Modifier.testTag("toggle_ai_key_visibility")
                            ) {
                                Icon(
                                    imageVector = if (showAiKey) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (showAiKey) "Hide API key" else "Show API key"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_api_key_input")
                    )

                    FilledTonalButton(
                        onClick = onTestAiKey,
                        enabled = !uiState.isTestingAiKey && prefs.aiApiKey.isNotBlank(),
                        modifier = Modifier.testTag("test_ai_key_button")
                    ) {
                        if (uiState.isTestingAiKey) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test AI Key")
                    }
                }

                uiState.aiKeyStatusSuccess?.let { msg ->
                    StatusBanner(
                        text = msg,
                        isError = false,
                        modifier = Modifier.testTag("ai_key_status_success")
                    )
                }

                uiState.aiKeyStatusError?.let { err ->
                    StatusBanner(
                        text = err,
                        isError = true,
                        modifier = Modifier.testTag("ai_key_status_error")
                    )
                }

                if (prefs.aiProvider == AiProviderType.GEMINI) {
                    Text(
                        text = "Model Presets",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        geminiModelPresets.forEach { preset ->
                            FilterChip(
                                selected = prefs.aiModelId.equals(preset.modelId, ignoreCase = true),
                                onClick = { onAiModelIdChange(preset.modelId) },
                                label = { Text("${preset.modelId} (${preset.badge})") },
                                modifier = Modifier.testTag("preset_${preset.modelId}")
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = prefs.aiModelId,
                    onValueChange = onAiModelIdChange,
                    label = { Text("Model ID (customizable)") },
                    placeholder = { Text(prefs.aiProvider.defaultModelId) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_model_id_input")
                )

                if (prefs.aiProvider == AiProviderType.OPENAI_COMPATIBLE) {
                    OutlinedTextField(
                        value = prefs.customBaseUrl,
                        onValueChange = onCustomBaseUrlChange,
                        label = { Text("Endpoint / Base URL") },
                        placeholder = { Text(AiProviderType.OPENAI_COMPATIBLE.defaultEndpointUrl) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_base_url_input")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                OutlinedButton(
                    onClick = { confirmReanalyzeDialog = true },
                    enabled = !uiState.isOrganizingBatch && uiState.allRepos.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reanalyze_all_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Re-analyze All Repos")
                }
            }

            // 3. Backup & Local Storage Section
            SettingsSectionCard(
                title = "Backup & Local Storage",
                icon = Icons.Rounded.Backup
            ) {
                Text(
                    text = "Export all custom collections, tags, AI summaries, and personal notes to JSON—or restore them cleanly on a new device. Backups exclude API keys and tokens.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FilledTonalButton(
                    onClick = { exportLauncher.launch("starvault-organization-backup.json") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_backup_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Upload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Export Organization Backup (JSON)")
                }

                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_backup_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import Backup (JSON)")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                OutlinedButton(
                    onClick = { confirmClearCacheDialog = true },
                    enabled = !uiState.isSyncing && !uiState.isOrganizingBatch && uiState.allRepos.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clear_local_cache_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Clear Local Cache")
                }
            }
        }
    }

    if (confirmReanalyzeDialog) {
        AlertDialog(
            onDismissRequest = { confirmReanalyzeDialog = false },
            title = { Text("Re-analyze all repositories?") },
            text = {
                Text(
                    "This will re-run AI summarization and tagging across all ${uiState.allRepos.size} repositories using your ${prefs.aiProvider.displayName} API key, which will consume API tokens and quota. Your personal notes, custom tags, and collections will be preserved."
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        confirmReanalyzeDialog = false
                        onReanalyzeAllRepos()
                    },
                    modifier = Modifier.testTag("confirm_reanalyze_all_button")
                ) {
                    Text("Re-analyze All")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReanalyzeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmClearCacheDialog) {
        AlertDialog(
            onDismissRequest = { confirmClearCacheDialog = false },
            title = { Text("Clear local cache?") },
            text = {
                Text("This removes locally cached repositories and sync timestamps. Your GitHub token, AI settings, and custom collection folders remain intact, and you can re-sync or import a backup anytime.")
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        confirmClearCacheDialog = false
                        onClearLocalCache()
                    },
                    modifier = Modifier.testTag("confirm_clear_cache_button")
                ) {
                    Text("Clear Cache")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCacheDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StatusBanner(
    text: String,
    isError: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }
            )
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            content()
        }
    }
}
