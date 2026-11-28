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
    private var lastLocalFailureAt: Long = 0L
    private var lastLocalFailureTarget: String = ""
    private var lastRemoteFailureAt: Long = 0L
    private var lastRemoteFailureTarget: String = ""

    /**
     * @param onLaunch 由应用启动触发，只在触发时机包含启动时执行；
     *                 为 false 时表示退到后台，只在触发时机包含退后台时执行。
     */
    suspend fun performAutoBackup(onLaunch: Boolean = false) {
        backupMutex.withLock {
            val config = backupWebDavDataSource.config.first()
            val now = System.currentTimeMillis()
            val targets = dueAutoBackupTargets(config, now, onLaunch)
            val keep = config.effectiveAutoBackupRetentionCount
            if (targets.local) {
                val localKey = config.localDirectoryUri
                val coolingDown = localKey == lastLocalFailureTarget && isInFailureCooldown(now, lastLocalFailureAt)
                if (!coolingDown) {
                    val directory = android.net.Uri.parse(localKey)
                    backupResult { backupManager.exportToDirectory(directory, config.generateBackupFileName(automatic = true)) }
                        .onSuccess { exported ->
                            lastLocalFailureAt = 0L
                            lastLocalFailureTarget = ""
                            recordSuccess(config, now, local = true)
                            showMessage(exported.successMessage("本地自动备份成功"))
                            backupManager.pruneLocalBackups(directory, keep, exported.fileName)
                                .onFailure { Log.w(TAG, "清理本地旧备份失败", it) }
                        }.onFailure {
                            lastLocalFailureAt = now
                            lastLocalFailureTarget = localKey
                            Log.e(TAG, "本地自动备份失败", it)
                            showMessage("本地自动备份失败，稍后将重试")
                        }
                }
            }
            if (targets.remote) {
                val remoteKey = "${config.url.trimEnd('/')}|${config.username}|${config.subfolder.trim('/')}"
                val coolingDown = remoteKey == lastRemoteFailureTarget && isInFailureCooldown(now, lastRemoteFailureAt)
                if (!coolingDown) {
                    backupManager.uploadToCloud(config, automatic = true)
                        .onSuccess { exported ->
                            lastRemoteFailureAt = 0L
                            lastRemoteFailureTarget = ""
                            recordSuccess(config, now, local = false)
                            showMessage(exported.successMessage("在线自动备份成功：${exported.fileName}"))
                            backupManager.pruneRemoteBackups(config, keep, exported.fileName)
                                .onFailure { Log.w(TAG, "清理远端旧备份失败", it) }
                        }.onFailure {
                            lastRemoteFailureAt = now
                            lastRemoteFailureTarget = remoteKey
                            Log.e(TAG, "WebDAV 自动备份失败", it)
                            showMessage("WebDAV 自动备份失败，稍后将重试")
                        }
                }
            }
        }
    }

    private suspend fun recordSuccess(config: BackupWebDavConfig, now: Long, local: Boolean) {
        backupResult {
            backupWebDavDataSource.updateOrThrow { current ->
                when {
                    local && current.localDirectoryUri == config.localDirectoryUri -> current.copy(lastLocalAutoBackupAt = now)
                    !local && current.hasSameRemoteTarget(config) -> current.copy(lastRemoteAutoBackupAt = now)
                    else -> current
                }
            }
        }.onFailure { Log.w(TAG, "保存自动备份时间失败", it) }
    }

    private suspend fun showMessage(message: String) {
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
        internal const val FAILURE_COOLDOWN_MS = 15L * 60 * 1000
    }
}

internal fun isInFailureCooldown(
    now: Long,
    lastFailureAt: Long,
    cooldownMs: Long = AutoBackupHelper.FAILURE_COOLDOWN_MS,
): Boolean = lastFailureAt > 0L && now >= lastFailureAt && now - lastFailureAt < cooldownMs

internal data class AutoBackupTargets(val local: Boolean = false, val remote: Boolean = false)

/** 旧配置沿用共享时间，之后仅由各目标的成功记录控制间隔。 */
internal fun dueAutoBackupTargets(config: BackupWebDavConfig, now: Long, onLaunch: Boolean): AutoBackupTargets {
    if (!config.autoBackupEnabled || !BackupWebDavConfig.shouldRunOnTrigger(config.autoBackupTrigger, onLaunch)) {
        return AutoBackupTargets()
    }
    val interval = config.effectiveAutoBackupIntervalMs()
    val lastLocal = config.lastLocalAutoBackupAt ?: config.lastAutoBackupAt
    val lastRemote = config.lastRemoteAutoBackupAt ?: config.lastAutoBackupAt
    fun isDue(previous: Long): Boolean = previous <= 0 || previous > now || now - previous >= interval
    return AutoBackupTargets(
        local = config.autoBackupToLocal && config.localDirectoryUri.isNotBlank() && isDue(lastLocal),
        remote = config.autoBackupToRemote && config.isConfigured && isDue(lastRemote),
    )
}
