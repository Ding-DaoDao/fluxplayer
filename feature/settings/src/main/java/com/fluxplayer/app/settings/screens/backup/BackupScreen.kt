package com.fluxplayer.app.settings.screens.backup

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.model.BackupWebDavConfig
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.ClickablePreferenceItem
import com.fluxplayer.app.core.ui.components.FluxSettingsScaffold
import com.fluxplayer.app.core.ui.components.ListSectionTitle
import com.fluxplayer.app.core.ui.components.MediaGroupSpacer as HorizontalDivider
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.components.MediaTextField as OutlinedTextField
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.components.PreferenceSwitch
import com.fluxplayer.app.core.ui.components.RadioTextButton
import com.fluxplayer.app.settings.composables.OptionsDialog

@Composable
fun BackupScreen(
    onNavigateUp: () -> Unit,
    viewModel: BackupViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showAccount by remember { mutableStateOf(false) }
    var showInterval by remember { mutableStateOf(false) }
    var showTrigger by remember { mutableStateOf(false) }
    var showRetention by remember { mutableStateOf(false) }
    var pendingRestoreFile by remember { mutableStateOf<RestoreFileEntry?>(null) }
    var draft by remember { mutableStateOf(BackupWebDavConfig()) }
    // 点击“自动备份到本地目录”时若还没选目录，先拉起选择器，选完再自动打开开关。
    var enableLocalAutoAfterPick by remember { mutableStateOf(false) }
    val chooseDirectory = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.setLocalDirectory(it, enableAutoBackup = enableLocalAutoAfterPick) }
        enableLocalAutoAfterPick = false
    }
    val pickSingleBackupFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            pendingRestoreFile = RestoreFileEntry(
                name = viewModel.resolveBackupFileName(it),
                localUri = it,
            )
        }
    }
    BackHandler(enabled = state.isLoading) { }
    LaunchedEffect(state.successMessage, state.errorMessage) {
        val message = state.errorMessage ?: state.successMessage ?: return@LaunchedEffect
        // 提示显示结束后再消费消息，避免状态变化取消正在显示的提示。
        snackbar.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Long)
        viewModel.clearMessages()
    }
    FluxSettingsScaffold(
        title = stringResource(R.string.backup_and_restore),
        onNavigateUp = { if (!state.isLoading) onNavigateUp() },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                Text(
                    stringResource(R.string.backup_contents_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                ListSectionTitle(text = stringResource(R.string.backup_local_section))
                ClickablePreferenceItem(
                    title = "本地备份目录",
                    description = if (config.localDirectoryUri.isBlank()) "选择文件夹，之后直接保存到这里" else runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(config.localDirectoryUri)).replace("primary:", "内部存储/") }.getOrDefault(config.localDirectoryUri),
                    enabled = !state.isLoading,
                    isFirstItem = true,
                    onClick = { chooseDirectory.launch(config.localDirectoryUri.takeIf { it.isNotBlank() }?.let(Uri::parse)) },
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_export_local),
                    description = "${stringResource(R.string.backup_export_local_desc)}\n${formatLastBackupStatus("上次本地备份", config.displayLastLocalBackupAt)}",
                    enabled = !state.isLoading,
                    isFirstItem = false,
                    onClick = viewModel::backupNow,
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_restore_local),
                    description = stringResource(R.string.backup_restore_local_desc),
                    enabled = !state.isLoading && config.localDirectoryUri.isNotBlank(),
                    onClick = { viewModel.openRestore(RestoreSource.LOCAL) },
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = "从单个备份文件恢复",
                    description = "直接选择任意 .zip 备份文件导入，无需先配置目录",
                    enabled = !state.isLoading,
                    isLastItem = true,
                    onClick = { pickSingleBackupFile.launch(arrayOf("application/zip", "application/octet-stream")) },
                )
                ListSectionTitle(text = stringResource(R.string.backup_webdav_section))
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_webdav_settings),
                    description = if (config.url.isBlank()) {
                        stringResource(R.string.backup_not_set)
                    } else {
                        "${config.url}\n${formatLastBackupStatus("上次 WebDAV 备份", config.displayLastRemoteBackupAt)}"
                    },
                    enabled = !state.isLoading,
                    isFirstItem = true,
                    onClick = {
                        draft = config
                        showAccount = true
                    },
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_test_webdav),
                    description = state.connectionMessage ?: stringResource(R.string.backup_test_webdav_desc),
                    enabled = config.isConfigured && !state.isLoading,
                    onClick = viewModel::testConnection,
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_download_from_cloud),
                    description = stringResource(R.string.backup_restore_remote_desc),
                    enabled = config.isConfigured && !state.isLoading,
                    isLastItem = true,
                    onClick = { viewModel.openRestore(RestoreSource.REMOTE) },
                )

                ListSectionTitle(text = stringResource(R.string.backup_automatic_section))
                PreferenceSwitch(
                    title = stringResource(R.string.backup_auto_local),
                    description = if (config.localDirectoryUri.isBlank()) {
                        "点击后先选择本地备份目录，选好即自动开启"
                    } else {
                        stringResource(R.string.backup_auto_local_desc)
                    },
                    isChecked = config.autoBackupToLocal,
                    enabled = !state.isLoading,
                    isFirstItem = true,
                    onClick = {
                        if (config.localDirectoryUri.isBlank()) {
                            enableLocalAutoAfterPick = true
                            chooseDirectory.launch(null)
                        } else {
                            viewModel.updateConfigField { it.withLocalAutoBackup(!it.autoBackupToLocal) }
                        }
                    },
                )
                HorizontalDivider()
                PreferenceSwitch(
                    title = stringResource(R.string.backup_auto_webdav),
                    description = stringResource(R.string.backup_auto_webdav_desc),
                    isChecked = config.autoBackupToRemote,
                    enabled = config.isConfigured && !state.isLoading,
                    onClick = {
                        viewModel.updateConfigField { it.withRemoteAutoBackup(!it.autoBackupToRemote) }
                    },
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_auto_interval),
                    description = stringResource(
                        R.string.backup_auto_interval_value,
                        backupIntervalLabel(config.effectiveAutoBackupIntervalMinutes),
                    ),
                    enabled = config.autoBackupEnabled && !state.isLoading,
                    onClick = { showInterval = true },
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_auto_trigger),
                    description = backupTriggerLabel(config.autoBackupTrigger),
                    enabled = config.autoBackupEnabled && !state.isLoading,
                    onClick = { showTrigger = true },
                )
                HorizontalDivider()
                ClickablePreferenceItem(
                    title = stringResource(R.string.backup_auto_retention),
                    description = stringResource(
                        R.string.backup_auto_retention_value,
                        retentionLabel(config.effectiveAutoBackupRetentionCount),
                    ),
                    enabled = config.autoBackupEnabled && !state.isLoading,
                    isLastItem = true,
                    onClick = { showRetention = true },
                )
                Spacer(Modifier.height(24.dp))
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            if (state.isLoading) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)).clickable { },
                    contentAlignment = Alignment.Center,
                ) { MediaLoadingIndicator() }
            }
        }
    }

    if (showInterval) {
        OptionsDialog(
            text = stringResource(R.string.backup_auto_interval),
            onDismissClick = { showInterval = false },
        ) {
            items(BackupWebDavConfig.AUTO_BACKUP_INTERVAL_PRESETS) { minutes ->
                RadioTextButton(
                    text = backupIntervalLabel(minutes),
                    selected = minutes == config.effectiveAutoBackupIntervalMinutes,
                    onClick = {
                        viewModel.updateConfigField { it.copy(autoBackupIntervalMinutes = minutes) }
                        showInterval = false
                    },
                )
            }
        }
    }
    if (showTrigger) {
        OptionsDialog(
            text = stringResource(R.string.backup_auto_trigger),
            onDismissClick = { showTrigger = false },
        ) {
            items(BackupWebDavConfig.AUTO_BACKUP_TRIGGERS) { trigger ->
                RadioTextButton(
                    text = backupTriggerLabel(trigger),
                    selected = trigger == config.autoBackupTrigger,
                    onClick = {
                        viewModel.updateConfigField { it.copy(autoBackupTrigger = trigger) }
                        showTrigger = false
                    },
                )
            }
        }
    }

    if (showRetention) {
        OptionsDialog(
            text = stringResource(R.string.backup_auto_retention),
            onDismissClick = { showRetention = false },
        ) {
            items(BackupWebDavConfig.AUTO_BACKUP_RETENTION_PRESETS) { count ->
                RadioTextButton(
                    text = retentionLabel(count),
                    selected = count == config.effectiveAutoBackupRetentionCount,
                    onClick = {
                        viewModel.updateConfigField { it.copy(autoBackupRetentionCount = count) }
                        showRetention = false
                    },
                )
            }
        }
    }

    if (showAccount) {
        AccountDialog(
            draft = draft,
            onChange = { draft = it },
            servers = state.servers,
            busy = state.isLoading,
            onLoadServers = viewModel::loadServers,
            onConfirm = {
                viewModel.saveConfig(draft)
                showAccount = false
            },
            onDismiss = { if (!state.isLoading) showAccount = false },
        )
    }
    if (state.exportWarnings.isNotEmpty()) {
        NextDialog(
            title = { Text("备份已完成，部分网盘账号未能备份") },
            onDismissRequest = viewModel::dismissExportWarnings,
            confirmButton = { TextButton(onClick = viewModel::dismissExportWarnings) { Text("知道了") } },
            content = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("设置、历史与其余健康账号已正常备份。以下网盘账号的凭证在本机无法解密，已跳过：")
                    state.exportWarnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
        )
    }
    state.restoreSource?.let { source ->
        NextDialog(
            title = {
                Text(
                    stringResource(
                        if (source == RestoreSource.LOCAL) R.string.backup_restore_local else R.string.backup_download_from_cloud,
                    ),
                )
            },
            onDismissRequest = viewModel::closeRestore,
            confirmButton = {
                TextButton(onClick = { viewModel.openRestore(source) }, enabled = !state.isLoading) {
                    Text(stringResource(R.string.backup_refresh))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::closeRestore, enabled = !state.isLoading) {
                    Text(stringResource(R.string.cancel))
                }
            },
            content = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.operationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.isLoading) {
                        MediaLoadingIndicator()
                    } else if (state.restoreFiles.isEmpty()) {
                        Text(stringResource(R.string.backup_no_restore_files))
                    }
                    state.restoreFiles.forEach { file ->
                        RestoreFileListItem(
                            file = file,
                            enabled = !state.isLoading,
                            onClick = { pendingRestoreFile = file },
                        )
                    }
                }
            },
        )
    }
    pendingRestoreFile?.let { file ->
        NextDialog(
            title = { Text("确认恢复备份") },
            onDismissRequest = { if (!state.isLoading) pendingRestoreFile = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRestoreFile = null
                        viewModel.restoreSelected(file)
                    },
                    enabled = !state.isLoading,
                ) { Text("确认恢复") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreFile = null }, enabled = !state.isLoading) {
                    Text(stringResource(R.string.cancel))
                }
            },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(file.name, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.backup_restore_all_description), style = MaterialTheme.typography.bodySmall)
                }
            },
        )
    }
    if (state.restoreCompleted) {
        NextDialog(
            title = { Text(stringResource(R.string.backup_restore_complete_title)) },
            content = { Text(stringResource(R.string.backup_restore_complete_message)) },
            onDismissRequest = viewModel::clearRestoreCompleted,
            confirmButton = { TextButton(onClick = viewModel::restartApp) { Text(stringResource(R.string.backup_restart_app)) } },
            dismissButton = { TextButton(onClick = viewModel::clearRestoreCompleted) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** 所有账号字段都编辑临时副本，取消时不会改变已保存的配置。 */
@Composable
private fun AccountDialog(
    draft: BackupWebDavConfig,
    onChange: (BackupWebDavConfig) -> Unit,
    servers: List<WebDavServer>,
    busy: Boolean,
    onLoadServers: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showServers by remember { mutableStateOf(false) }
    NextDialog(
        title = { Text(stringResource(R.string.backup_webdav_settings)) },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy && (draft.url.isBlank() || draft.isConfigured)) { Text(stringResource(R.string.done)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
        content = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.url,
                    onValueChange = { onChange(draft.copy(url = it.trim())) },
                    label = { Text(stringResource(R.string.server_url)) },
                    isError = draft.url.isNotBlank() && !draft.isConfigured,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.username,
                    onValueChange = { onChange(draft.copy(username = it)) },
                    label = { Text(stringResource(R.string.backup_webdav_username)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.password,
                    onValueChange = { onChange(draft.copy(password = it)) },
                    label = { Text(stringResource(R.string.backup_webdav_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.subfolder,
                    onValueChange = { onChange(draft.copy(subfolder = it.trim())) },
                    label = { Text(stringResource(R.string.backup_subfolder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.deviceName,
                    onValueChange = { onChange(draft.copy(deviceName = it)) },
                    label = { Text(stringResource(R.string.backup_device_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    showServers = true
                    onLoadServers()
                }, enabled = !busy) {
                    Text(stringResource(R.string.backup_import_from_server))
                }
                if (showServers && !busy) {
                    if (servers.isEmpty()) Text(stringResource(R.string.backup_no_saved_servers))
                    servers.forEach { server ->
                        TextButton(onClick = {
                            onChange(draft.copy(url = server.url, username = server.username, password = server.password))
                            showServers = false
                        }) { Text(server.name.ifBlank { server.url }) }
                    }
                }
            }
        },
    )
}

/** 把分钟数换算成 30 分钟 / 3 小时 / 2 天 / 1 周这类展示文案。 */
@Composable
private fun backupIntervalLabel(minutes: Int): String = when {
    minutes % (7 * 24 * 60) == 0 -> stringResource(R.string.weeks, minutes / (7 * 24 * 60))
    minutes % (24 * 60) == 0 -> stringResource(R.string.days, minutes / (24 * 60))
    minutes % 60 == 0 -> stringResource(R.string.hours, minutes / 60)
    else -> stringResource(R.string.minutes, minutes)
}

@Composable
private fun retentionLabel(count: Int): String =
    if (count <= 0) {
        stringResource(R.string.backup_auto_retention_unlimited)
    } else {
        stringResource(R.string.backup_auto_retention_count, count)
    }

@Composable
private fun backupTriggerLabel(trigger: String): String = stringResource(
    when (trigger) {
        BackupWebDavConfig.AUTO_BACKUP_TRIGGER_ON_LAUNCH -> R.string.backup_auto_trigger_on_launch
        BackupWebDavConfig.AUTO_BACKUP_TRIGGER_ON_BOTH -> R.string.backup_auto_trigger_on_both
        else -> R.string.backup_auto_trigger_on_stop
    },
)
