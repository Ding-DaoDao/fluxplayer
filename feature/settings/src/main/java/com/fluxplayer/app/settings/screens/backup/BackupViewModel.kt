package com.fluxplayer.app.settings.screens.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.data.backup.AutoBackupHelper
import com.fluxplayer.app.core.data.backup.BackupArchive
import com.fluxplayer.app.core.data.backup.BackupManager
import com.fluxplayer.app.core.data.webdav.WebDavClient
import com.fluxplayer.app.core.datastore.datasource.BackupWebDavDataSource
import com.fluxplayer.app.core.datastore.datasource.WebDavServersDataSource
import com.fluxplayer.app.core.model.BackupWebDavConfig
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
    val config = backupWebDavDataSource.config.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BackupWebDavConfig())
    private var operation: Job? = null

    /** 所有页面操作串行执行，消息清理不会覆盖正在运行的状态。 */
    private fun execute(block: suspend () -> Unit) {
        if (operation?.isActive == true) return
        state.update { it.copy(isLoading = true, successMessage = null, errorMessage = null, operationError = null, exportWarnings = emptyList()) }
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
                val sameTarget = current.hasSameRemoteTarget(draft)
                current.copy(
                    url = normalizedUrl,
                    username = draft.username,
                    password = draft.password,
                    subfolder = draft.subfolder,
                    deviceName = draft.deviceName,
                    lastRemoteAutoBackupAt = if (sameTarget) current.lastRemoteAutoBackupAt else 0L,
                    hasPendingNewBackup = false,
                    lastSeenRemoteBackup = if (sameTarget) current.lastSeenRemoteBackup else "",
                    lastSeenRemoteBackupAt = if (sameTarget) current.lastSeenRemoteBackupAt else 0,
                )
            }
            state.update { it.copy(connectionMessage = null) }
            // 新装或刚填好 WebDAV 时，不必等下次冷启动，立刻检测一次远端是否已有备份。
            val saved = backupWebDavDataSource.config.first()
            if (saved.isConfigured) {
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
                    lastLocalAutoBackupAt = if (current.localDirectoryUri == uri.toString()) current.lastLocalAutoBackupAt else 0L,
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

    /** 一键备份：本地目录和 WebDAV 只要配置了就各写一份，单个失败不影响另一个。 */
    fun backupNow() {
        execute {
            val current = backupWebDavDataSource.config.first()
            val localDirectory = current.localDirectoryUri.takeIf { it.isNotBlank() }
            require(localDirectory != null || current.isConfigured) { "请先选择本地备份目录或配置 WebDAV" }
            val succeeded = mutableListOf<String>()
            val failures = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            if (localDirectory != null) {
                try {
                    val result = backupManager.exportToDirectory(Uri.parse(localDirectory), current.generateBackupFileName())
                    succeeded += "本地"
                    warnings += result.warnings
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("BackupViewModel", "本地备份失败", error)
                    failures += "本地：${error.message.orEmpty()}"
                }
            }
            if (current.isConfigured) {
                try {
                    val result = backupManager.uploadToCloud(current).getOrThrow()
                    succeeded += "WebDAV"
                    warnings += result.warnings
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("BackupViewModel", "WebDAV 备份失败", error)
                    failures += "WebDAV：${error.message.orEmpty()}"
                }
            }
            check(succeeded.isNotEmpty()) { "备份失败：${failures.joinToString("；")}" }
            val message = buildString {
                append("备份完成：")
                append(succeeded.joinToString("、"))
                if (failures.isNotEmpty()) {
                    append("；失败：")
                    append(failures.joinToString("；"))
                }
            }
            state.update { it.copy(successMessage = message, exportWarnings = warnings.distinct()) }
        }
    }

    fun dismissExportWarnings() {
        state.update { it.copy(exportWarnings = emptyList()) }
    }

    /** 打开恢复列表：本地读取备份目录，WebDAV 读取远端目录，由用户选择具体某一份。 */
    fun openRestore(source: RestoreSource) {
        execute {
            state.update { it.copy(restoreSource = source, restoreFiles = emptyList(), operationError = null) }
            val current = backupWebDavDataSource.config.first()
            val files = when (source) {
                RestoreSource.LOCAL -> {
                    require(current.localDirectoryUri.isNotBlank()) { "请先选择本地备份目录" }
                    backupManager.listLocalBackupFiles(Uri.parse(current.localDirectoryUri)).getOrThrow()
                        .map {
                            RestoreFileEntry(
                                name = it.name,
                                localUri = it.uri,
                                sizeBytes = it.sizeBytes,
                                lastModifiedMillis = it.lastModified,
                            )
                        }
                }
                RestoreSource.REMOTE -> {
                    require(current.isConfigured) { appContext.getString(R.string.backup_invalid_url) }
                    backupManager.listRemoteBackupFiles(current).getOrThrow()
                        .map {
                            RestoreFileEntry(
                                name = it.name,
                                remotePath = it.path,
                                sizeBytes = it.size,
                                lastModifiedMillis = parseHttpLastModified(it.lastModified),
                            )
                        }
                }
            }
            state.update { it.copy(restoreFiles = files) }
        }
    }

    /** 解析单文件选择器返回的备份文件名，用于恢复确认弹窗展示。 */
    fun resolveBackupFileName(uri: Uri): String = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "所选备份文件.zip"

    fun closeRestore() {
        if (state.value.isLoading) return
        state.update { it.copy(restoreSource = null, restoreFiles = emptyList(), operationError = null) }
    }

    /** 恢复用户选中的那份备份。 */
    fun restoreSelected(file: RestoreFileEntry) {
        execute {
            val current = backupWebDavDataSource.config.first()
            val archive = when {
                file.localUri != null -> backupManager.importFromUri(file.localUri).getOrThrow()
                file.remotePath != null -> backupManager.downloadFromCloud(current, file.remotePath).getOrThrow()
                else -> error("无效的备份文件")
            }
            performRestore(archive, file.remotePath?.substringAfterLast('/'))
        }
    }

    private suspend fun performRestore(archive: BackupArchive, remoteFileName: String? = null) {
        try {
            backupManager.restoreFromBackup(archive)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            state.update {
                it.copy(
                    restoreSource = null,
                    restoreFiles = emptyList(),
                    errorMessage = appContext.getString(R.string.backup_restore_failed_partial, error.message.orEmpty()),
                )
            }
            return
        }
        state.update { it.copy(restoreSource = null, restoreFiles = emptyList(), restoreCompleted = true) }
        if (remoteFileName != null) {
            try {
                backupManager.markRemoteBackupSeen(remoteFileName)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("BackupViewModel", "备份已恢复，但未能更新远程备份提示", error)
            }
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
    val servers: List<com.fluxplayer.app.core.model.WebDavServer> = emptyList(),
    val restoreSource: RestoreSource? = null,
    val restoreFiles: List<RestoreFileEntry> = emptyList(),
    val restoreCompleted: Boolean = false,
    val exportWarnings: List<String> = emptyList(),
)

/** 恢复入口的来源。 */
enum class RestoreSource { LOCAL, REMOTE }

/** 恢复列表中的一项，本地用 URI，WebDAV 用远端路径。 */
data class RestoreFileEntry(
    val name: String,
    val localUri: Uri? = null,
    val remotePath: String? = null,
    val sizeBytes: Long = 0L,
    val lastModifiedMillis: Long = 0L,
)
