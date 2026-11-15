package com.fluxplayer.app.settings.screens.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.data.backup.AutoBackupHelper
import com.fluxplayer.app.core.data.backup.BackupArchive
import com.fluxplayer.app.core.data.backup.BackupExportResult
import com.fluxplayer.app.core.data.backup.BackupManager
import com.fluxplayer.app.core.data.webdav.WebDavClient
import com.fluxplayer.app.core.datastore.datasource.BackupWebDavDataSource
import com.fluxplayer.app.core.datastore.datasource.WebDavServersDataSource
import com.fluxplayer.app.core.model.BackupData
import com.fluxplayer.app.core.model.BackupWebDavConfig
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backupManager: BackupManager,
    private val autoBackupHelper: AutoBackupHelper,
    private val backupWebDavDataSource: BackupWebDavDataSource,
    private val webDavClient: WebDavClient,
    private val webDavServersDataSource: WebDavServersDataSource,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {
    private val state = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = state.asStateFlow()
    val config = backupWebDavDataSource.config.stateIn(viewModelScope, SharingStarted.Eagerly, BackupWebDavConfig())
    private var pendingArchive: BackupArchive? = null
    /** 远程恢复时记录来源文件名，恢复成功后标记为已看过，避免下次启动重复提示。 */
    private var pendingRemoteBackupPath: String? = null
    private var operation: Job? = null

    /** 所有页面操作串行执行，消息清理不会覆盖正在运行的状态。 */
    private fun execute(block: suspend () -> Unit) {
        if (operation?.isActive == true) return
        state.update { it.copy(isLoading = true, successMessage = null, errorMessage = null, operationError = null, coverWarnings = emptyList()) }
        operation = viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = appContext.getString(R.string.backup_operation_failed, error.message.orEmpty())
                state.update { it.copy(errorMessage = message, operationError = message) }
            } finally {
                state.update { it.copy(isLoading = false) }
            }
        }
    }

    fun saveConfig(draft: BackupWebDavConfig) {
        execute {
            require(draft.url.isBlank() || draft.isConfigured) { appContext.getString(R.string.backup_invalid_url) }
            val parts = draft.subfolder.trim('/').split('/')
            require(parts.none { it == "." || it == ".." || it.contains('\\') }) { appContext.getString(R.string.backup_invalid_folder) }
            val normalizedUrl = draft.url.trimEnd('/')
            backupWebDavDataSource.updateOrThrow { current ->
                val sameTarget = normalizedUrl == current.url &&
                    draft.subfolder.trim('/') == current.subfolder.trim('/')
                draft.copy(
                    url = normalizedUrl,
                    hasPendingNewBackup = false,
                    lastSeenRemoteBackup = if (sameTarget) current.lastSeenRemoteBackup else "",
                    lastSeenRemoteBackupAt = if (sameTarget) current.lastSeenRemoteBackupAt else 0,
                )
            }
            state.update { it.copy(connectionMessage = null, remoteFiles = emptyList()) }
            // 新装或刚填好 WebDAV 时，不必等下次冷启动，立刻检测一次远端是否已有备份。
            val saved = backupWebDavDataSource.config.first()
            if (saved.isConfigured && saved.autoCheckNewBackup) {
                autoBackupHelper.checkNewBackupAvailable()
            }
        }
    }

    fun setAutoCheckNewBackup(enabled: Boolean) {
        execute {
            backupWebDavDataSource.updateOrThrow { it.copy(autoCheckNewBackup = enabled) }
            val saved = backupWebDavDataSource.config.first()
            if (enabled && saved.isConfigured) {
                autoBackupHelper.checkNewBackupAvailable()
            }
        }
    }

    fun updateConfigField(transform: (BackupWebDavConfig) -> BackupWebDavConfig) {
        execute { backupWebDavDataSource.updateOrThrow(transform) }
    }

    fun testConnection() {
        execute {
            val current = backupWebDavDataSource.config.first()
            require(current.isConfigured) { appContext.getString(R.string.backup_invalid_url) }
            check(webDavClient.testConnection(current.url, current.username, current.password).getOrThrow()) {
                appContext.getString(R.string.backup_connection_failed)
            }
            state.update { it.copy(connectionMessage = appContext.getString(R.string.backup_connection_success)) }
        }
    }

    /** 只读取供账号编辑器选择，不直接修改已保存的账号。 */
    fun loadServers() {
        execute {
            state.update { it.copy(servers = webDavServersDataSource.webDavServers.first().servers) }
        }
    }

    fun listRemoteFiles() {
        execute {
            state.update { it.copy(remoteFiles = emptyList()) }
            val current = backupWebDavDataSource.config.first()
            val files = backupManager.listRemoteBackupFiles(current).getOrThrow()
            state.update { it.copy(remoteFiles = files) }
            if (files.isEmpty()) {
                // 远端已经没有备份了，顺手清掉可能残留的“发现新备份”提示。
                backupManager.dismissPendingNewBackup()
            } else {
                backupManager.markRemoteBackupSeen(files.first().name)
            }
        }
    }

    fun setLocalDirectory(uri: Uri, enableAutoBackup: Boolean = false) {
        execute {
            // 部分文件管理器返回的目录不支持持久授权；此时仍要保存路径，
            // 否则“自动备份到本地目录”会一直因为没有目录而处于不可点击状态。
            val persisted = runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess
            backupWebDavDataSource.updateOrThrow { current ->
                current.copy(
                    localDirectoryUri = uri.toString(),
                    autoBackupSyncMode = if (enableAutoBackup) {
                        current.withLocalAutoBackup(true).autoBackupSyncMode
                    } else {
                        current.autoBackupSyncMode
                    },
                )
            }
            state.update {
                it.copy(
                    successMessage = if (persisted) {
                        "本地备份目录已保存"
                    } else {
                        "本地备份目录已保存，但系统未授予长期访问权限，重启后可能需要重新选择"
                    },
                )
            }
        }
    }

    fun exportToLocalDirectory() {
        execute {
            val current = backupWebDavDataSource.config.first()
            require(current.localDirectoryUri.isNotBlank()) { "请先选择本地备份目录" }
            val result = backupManager.exportToDirectory(Uri.parse(current.localDirectoryUri), current.generateBackupFileName())
            showBackupSuccess(result, appContext.getString(R.string.backup_export_success))
        }
    }

    fun createBackup(uri: Uri) {
        execute {
            val result = backupManager.exportToUri(uri)
            showBackupSuccess(result, appContext.getString(R.string.backup_export_success))
        }
    }

    fun uploadToCloud() {
        execute {
            val current = backupWebDavDataSource.config.first()
            val result = backupManager.uploadToCloud(current).getOrThrow()
            showBackupSuccess(result, appContext.getString(R.string.backup_upload_success, result.fileName))
        }
    }

    private fun showBackupSuccess(result: BackupExportResult, message: String) {
        state.update { it.copy(successMessage = result.successMessage(message), coverWarnings = result.coverWarnings) }
    }

    fun dismissCoverWarnings() {
        state.update { it.copy(coverWarnings = emptyList()) }
    }

    fun restoreBackup(uri: Uri) {
        pendingRemoteBackupPath = null
        execute { prepareRestore(backupManager.importFromUri(uri).getOrThrow()) }
    }

    fun restoreFromRemoteFile(path: String) {
        execute {
            pendingRemoteBackupPath = path
            prepareRestore(backupManager.downloadFromCloud(backupWebDavDataSource.config.first(), path).getOrThrow())
        }
    }

    private fun prepareRestore(archive: BackupArchive) {
        pendingArchive = archive
        state.update {
            it.copy(
                pendingBackup = archive.data,
                hasOpenListFiles = archive.openListFiles.isNotEmpty(),
                ignoredItems = config.value.restoreIgnoreList.toSet(),
            )
        }
    }

    fun toggleRestoreItem(key: String) {
        if (state.value.isLoading) return
        state.update { it.copy(ignoredItems = if (key in it.ignoredItems) it.ignoredItems - key else it.ignoredItems + key) }
    }

    fun cancelRestore() {
        if (state.value.isLoading) return
        pendingArchive = null
        state.update { it.copy(pendingBackup = null, hasOpenListFiles = false) }
    }

    fun confirmRestore() {
        val archive = pendingArchive ?: return
        val ignored = state.value.ignoredItems
        execute {
            try {
                backupManager.restoreFromBackup(archive, ignored)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = appContext.getString(R.string.backup_restore_failed_partial, error.message.orEmpty())
                state.update { it.copy(errorMessage = message, operationError = message) }
                return@execute
            }
            pendingArchive = null
            pendingRemoteBackupPath?.let { path ->
                backupManager.markRemoteBackupSeen(path.substringAfterLast('/'))
                pendingRemoteBackupPath = null
            }
            state.update { it.copy(pendingBackup = null, restoreCompleted = true) }
        }
    }

    fun clearMessages() {
        state.update { it.copy(successMessage = null, errorMessage = null) }
    }

    fun clearRestoreCompleted() {
        state.update { it.copy(restoreCompleted = false) }
    }

    fun restartApp() {
        val component = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.component ?: return
        appContext.startActivity(Intent.makeRestartActivityTask(component))
        Runtime.getRuntime().exit(0)
    }
}

data class BackupUiState(
    val isLoading: Boolean = false,
    val successMessage: String? = null,
    val errorMessage: String? = null,
    val operationError: String? = null,
    val connectionMessage: String? = null,
    val remoteFiles: List<WebDavResource> = emptyList(),
    val servers: List<com.fluxplayer.app.core.model.WebDavServer> = emptyList(),
    val pendingBackup: BackupData? = null,
    val hasOpenListFiles: Boolean = false,
    val ignoredItems: Set<String> = emptySet(),
    val restoreCompleted: Boolean = false,
    val coverWarnings: List<String> = emptyList(),
)
