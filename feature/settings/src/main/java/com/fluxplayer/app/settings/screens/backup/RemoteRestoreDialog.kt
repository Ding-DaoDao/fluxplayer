package com.fluxplayer.app.settings.screens.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.components.NextDialog

/**
 * 应用内直接弹出的 WebDAV 备份列表，用于「发现新备份」提示之后：
 * 不跳转到备份设置页，在当前界面选一份就能恢复。
 */
@Composable
fun RemoteRestoreDialog(
    viewModel: BackupViewModel,
    onFinished: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var pendingRestoreFile by remember { mutableStateOf<RestoreFileEntry?>(null) }
    // 每次弹出都重新读一遍远端目录，保证看到的是最新备份。
    LaunchedEffect(Unit) { viewModel.openRestore(RestoreSource.REMOTE) }
    val message = state.operationError ?: state.errorMessage

    when {
        state.restoreCompleted -> NextDialog(
            title = { Text(stringResource(R.string.backup_restore_complete_title)) },
            content = { Text(stringResource(R.string.backup_restore_complete_message)) },
            onDismissRequest = {
                viewModel.clearRestoreCompleted()
                onFinished()
            },
            confirmButton = {
                TextButton(onClick = viewModel::restartApp) {
                    Text(stringResource(R.string.backup_restart_app))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.clearRestoreCompleted()
                    onFinished()
                }) { Text(stringResource(R.string.cancel)) }
            },
        )

        message != null && !state.isLoading && state.restoreFiles.isEmpty() -> NextDialog(
            title = { Text(stringResource(R.string.backup_remote_files)) },
            content = { Text(message, color = MaterialTheme.colorScheme.error) },
            onDismissRequest = {
                viewModel.clearMessages()
                viewModel.closeRestore()
                onFinished()
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearMessages()
                    viewModel.closeRestore()
                    onFinished()
                }) { Text(stringResource(R.string.done)) }
            },
        )

        else -> NextDialog(
            title = { Text(stringResource(R.string.backup_remote_files)) },
            onDismissRequest = {
                if (!state.isLoading) {
                    viewModel.closeRestore()
                    onFinished()
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.openRestore(RestoreSource.REMOTE) },
                    enabled = !state.isLoading,
                ) { Text(stringResource(R.string.backup_refresh)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (!state.isLoading) {
                            viewModel.closeRestore()
                            onFinished()
                        }
                    },
                    enabled = !state.isLoading,
                ) { Text(stringResource(R.string.cancel)) }
            },
            content = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.isLoading || state.restoreSource == null) {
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
}
