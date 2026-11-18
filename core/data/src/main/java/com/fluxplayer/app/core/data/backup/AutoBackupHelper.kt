package com.fluxplayer.app.core.data.backup

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.fluxplayer.app.core.datastore.datasource.BackupWebDavDataSource
import com.fluxplayer.app.core.model.BackupWebDavConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 仅在用户启用后自动备份，间隔与触发时机由备份设置决定。 */
@Singleton
class AutoBackupHelper @Inject constructor(
    private val backupManager: BackupManager,
    private val backupWebDavDataSource: BackupWebDavDataSource,
    @ApplicationContext private val context: Context,
) {
    private val backupMutex = Mutex()

    /**
     * @param onLaunch 由应用启动触发，只在触发时机包含启动时执行；
     *                 为 false 时表示退到后台，只在触发时机包含退后台时执行。
     */
    suspend fun performAutoBackup(onLaunch: Boolean = false) {
        backupMutex.withLock {
            val config = backupWebDavDataSource.config.first()
            if (!config.autoBackupEnabled) return
            if (!BackupWebDavConfig.shouldRunOnTrigger(config.autoBackupTrigger, onLaunch)) return
            // 两个目标各自校验可用性：只跑已配置好的那个，未配置的不阻塞另一个。
            val runLocal = config.autoBackupToLocal && config.localDirectoryUri.isNotBlank()
            val runRemote = config.autoBackupToRemote && config.isConfigured
            if (!runLocal && !runRemote) return
            val now = System.currentTimeMillis()
            if (now - config.lastAutoBackupAt < config.effectiveAutoBackupIntervalMs()) return
            // 先记录时刻，避免后台任务被重复触发；若本轮全部失败，再把时刻回退，让下次触发重试。
            val previousLastAutoBackupAt = config.lastAutoBackupAt
            backupWebDavDataSource.updateOrThrow { it.copy(lastAutoBackupAt = now) }
            val keep = config.effectiveAutoBackupRetentionCount
            var anySucceeded = false
            if (runLocal) {
                val directory = android.net.Uri.parse(config.localDirectoryUri)
                val result = backupResult { backupManager.exportToDirectory(directory, config.generateBackupFileName()) }
                result.onSuccess {
                    anySucceeded = true
                    showSuccess(it.successMessage("本地自动备份成功"))
                }.onFailure { Log.e(TAG, "本地自动备份失败", it) }
                // 只在备份成功后再清理，且清理失败不影响备份结果，仅留日志。
                result.getOrNull()?.let { exported ->
                    backupManager.pruneLocalBackups(directory, keep, exported.fileName)
                        .onFailure { Log.w(TAG, "清理本地旧备份失败", it) }
                }
            }
            if (runRemote) {
                val result = backupManager.uploadToCloud(config)
                result.onSuccess {
                    anySucceeded = true
                    showSuccess(it.successMessage("在线自动备份成功：${it.fileName}"))
                }.onFailure { Log.e(TAG, "WebDAV 自动备份失败", it) }
                result.getOrNull()?.let { exported ->
                    backupManager.pruneRemoteBackups(config, keep, exported.fileName)
                        .onFailure { Log.w(TAG, "清理远端旧备份失败", it) }
                }
            }
            // 一次都没成功时回退时间戳：否则默认一周的间隔会让一次网络抖动断掉整周的备份。
            if (!anySucceeded) {
                backupWebDavDataSource.updateOrThrow { it.copy(lastAutoBackupAt = previousLastAutoBackupAt) }
            }
        }
    }

    private suspend fun showSuccess(message: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    suspend fun checkNewBackupAvailable(): Boolean {
        val config = backupWebDavDataSource.config.first()
        if (!config.isConfigured) return false
        return backupResult {
            backupManager.listRemoteBackupFiles(config).getOrThrow().let { files ->
                val latest = files.firstOrNull() ?: return@let false
                val latestAt = backupFreshnessMillis(latest.name, latest.lastModified)
                // 旧版本只记录了文件名，这里从文件名补出时间，避免升级后误报一次。
                val seenAt = config.lastSeenRemoteBackupAt.takeIf { it > 0 }
                    ?: backupFileTimestampMillis(config.lastSeenRemoteBackup)
                    ?: 0
                val isSameName = latest.name == config.lastSeenRemoteBackup
                val hasNewer = when {
                    // 同一个文件一定不是新备份
                    isSameName -> false
                    // 两边都有时间时严格比较，避免删掉最新备份后把次新文件误判成“新备份”
                    latestAt > 0 && seenAt > 0 -> latestAt > seenAt
                    // 首次检测到远端已有备份
                    latestAt > 0 -> true
                    // 文件名和服务器时间都无法解析（例如手动改名）时，退回按文件名判断
                    else -> true
                }
                if (!hasNewer) {
                    // 远端最新反而比记录更旧，同步文件名避免下次重复比较
                    if (!isSameName) {
                        backupWebDavDataSource.updateOrThrow { it.copy(lastSeenRemoteBackup = latest.name) }
                    }
                    return@let false
                }
                backupWebDavDataSource.updateOrThrow {
                    it.copy(
                        lastSeenRemoteBackup = latest.name,
                        lastSeenRemoteBackupAt = maxOf(it.lastSeenRemoteBackupAt, latestAt),
                        hasPendingNewBackup = true,
                    )
                }
                true
            }
        }.getOrElse {
            Log.e(TAG, "检查 WebDAV 备份失败", it)
            false
        }
    }

    companion object {
        private const val TAG = "AutoBackupHelper"
    }
}
