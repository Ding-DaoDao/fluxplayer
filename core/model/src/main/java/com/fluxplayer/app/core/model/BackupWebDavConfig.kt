package com.fluxplayer.app.core.model

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable

/**
 * 备份专用的 WebDAV 服务器配置（独立于浏览用 WebDAV 列表）。
 * 同时存储备份行为偏好。
 */
@Serializable
data class BackupWebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    /** WebDAV 服务器上的子文件夹，备份文件将存放于此 */
    val subfolder: String = "",
    /** 设备名称，用于在备份文件名中标识来源（留空则不添加） */
    val deviceName: String = "",
    /** 自动备份模式：off 关闭，local 仅本地目录，remote 仅 WebDAV，both 两者都执行。 */
    val autoBackupSyncMode: String = AUTO_SYNC_MODE_OFF,
    /** 两次自动备份的最小间隔（分钟），取值来自 [AUTO_BACKUP_INTERVAL_PRESETS]，默认一周。 */
    val autoBackupIntervalMinutes: Int = DEFAULT_AUTO_BACKUP_INTERVAL_MINUTES,
    /** 自动备份时机：on_stop 退到后台时，on_launch 打开应用后备份一次，on_both 两者都执行。 */
    val autoBackupTrigger: String = AUTO_BACKUP_TRIGGER_ON_STOP,
    /** 每个目标保留的自动备份份数，0 表示不清理；取值来自 [AUTO_BACKUP_RETENTION_PRESETS]。 */
    val autoBackupRetentionCount: Int = DEFAULT_AUTO_BACKUP_RETENTION_COUNT,
    /** 最近一次自动备份的时刻，跨进程重启保持间隔，0 表示从未备份过。 */
    val lastAutoBackupAt: Long = 0L,
    /** 兼容旧备份格式，本地导出不再依赖原始文件路径。 */
    val backupPath: String = "",
    /** 本机通过系统目录选择器授予读写权限的持久目录。 */
    val localDirectoryUri: String = "",
    /** 兼容旧备份格式，不再自动删除旧备份。 */
    val keepOnlyLatestBackup: Boolean = false,
    /** 标记：服务器上检测到新备份，需要提示用户恢复 */
    val hasPendingNewBackup: Boolean = false,
    /** 最近已经检查或上传过的远程备份，用于避免重复提示。 */
    val lastSeenRemoteBackup: String = "",
    /** 最近已经检查或上传过的远程备份时间（毫秒），用于按时间而不是仅按文件名判断是否有更新的备份。 */
    val lastSeenRemoteBackupAt: Long = 0,
    /** 最近一次成功写入本地的自动备份时间，空值沿用旧版记录。 */
    val lastLocalAutoBackupAt: Long? = null,
    /** 最近一次成功上传 WebDAV 的自动备份时间，空值沿用旧版记录。 */
    val lastRemoteAutoBackupAt: Long? = null,
    /** 最近一次本地备份成功时间（含手动与自动），仅用于界面展示。 */
    val lastLocalBackupAt: Long = 0L,
    /** 最近一次 WebDAV 备份成功时间（含手动与自动），仅用于界面展示。 */
    val lastRemoteBackupAt: Long = 0L,
) {
    /** 界面展示用的最近本地备份时间（兼容仅有自动备份记录的旧配置）。 */
    val displayLastLocalBackupAt: Long
        get() = maxOf(lastLocalBackupAt, lastLocalAutoBackupAt ?: 0L)

    /** 界面展示用的最近 WebDAV 备份时间（兼容仅有自动备份记录的旧配置）。 */
    val displayLastRemoteBackupAt: Long
        get() = maxOf(lastRemoteBackupAt, lastRemoteAutoBackupAt ?: 0L)
    val isConfigured: Boolean
        get() = runCatching {
            val uri = URI(url)
            uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() && uri.query == null && uri.fragment == null
        }.getOrDefault(false)

    val basicAuthHeader: String
        get() = "Basic " + Base64.Default.encode("$username:$password".toByteArray())

    /** 自动备份使用独立后缀，方便在同一个目录保护手动备份。 */
    fun generateBackupFileName(automatic: Boolean = false): String {
        // minSdk 24 且未开启 core library desugaring，不能用 java.time（API 26+ 才有）。
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss_SSS", Locale.US).format(Date()) + "_" +
            UUID.randomUUID().toString().take(8)
        val device = deviceName.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(40)
        val devicePrefix = if (device.isEmpty()) "" else "${device}_"
        val suffix = if (automatic) "_auto.zip" else ".zip"
        return "fluxplayer_backup_$devicePrefix$timestamp$suffix"
    }

    /** 同一地址下不同用户可能访问不同的备份目录。 */
    fun hasSameRemoteTarget(other: BackupWebDavConfig): Boolean =
        url.trimEnd('/') == other.url.trimEnd('/') &&
            username == other.username &&
            subfolder.trim('/') == other.subfolder.trim('/')

    /** 构建远程备份文件的完整路径（包含子文件夹前缀） */
    fun remoteBackupPath(fileName: String): String {
        val folder = subfolder.trim('/')
        return if (folder.isEmpty()) "/$fileName" else "/$folder/$fileName"
    }

    /** 构建远程备份目录路径（用于 listDirectory） */
    fun remoteBackupDir(): String {
        val folder = subfolder.trim('/')
        return if (folder.isEmpty()) "/" else "/$folder/"
    }

    fun toWebDavServer(): WebDavServer = WebDavServer(
        id = "backup",
        name = "备份服务器",
        url = url,
        username = username,
        password = password,
    )

    /** 是否把自动备份写到本地目录；与 WebDAV 目标互不影响，可同时开启。 */
    val autoBackupToLocal: Boolean
        get() = autoBackupSyncMode == AUTO_SYNC_MODE_LOCAL || autoBackupSyncMode == AUTO_SYNC_MODE_BOTH

    /** 是否把自动备份上传到 WebDAV。 */
    val autoBackupToRemote: Boolean
        get() = autoBackupSyncMode == AUTO_SYNC_MODE_REMOTE || autoBackupSyncMode == AUTO_SYNC_MODE_BOTH

    /** 任一目标开启即视为启用，用于控制间隔与时机设置是否可点。 */
    val autoBackupEnabled: Boolean
        get() = autoBackupToLocal || autoBackupToRemote

    /** 单独切换本地目标，保留 WebDAV 目标当前的开关状态。 */
    fun withLocalAutoBackup(enabled: Boolean): BackupWebDavConfig =
        copy(autoBackupSyncMode = autoBackupModeOf(enabled, autoBackupToRemote))

    /** 单独切换 WebDAV 目标，保留本地目标当前的开关状态。 */
    fun withRemoteAutoBackup(enabled: Boolean): BackupWebDavConfig =
        copy(autoBackupSyncMode = autoBackupModeOf(autoBackupToLocal, enabled))

    /** 间隔可能被旧版本或手工编辑写成非法值，这里收敛到预设区间。 */
    val effectiveAutoBackupIntervalMinutes: Int
        get() = autoBackupIntervalMinutes
            .coerceAtLeast(MIN_AUTO_BACKUP_INTERVAL_MINUTES)
            .coerceAtMost(AUTO_BACKUP_INTERVAL_PRESETS.last())

    fun effectiveAutoBackupIntervalMs(): Long = effectiveAutoBackupIntervalMinutes * 60 * 1000L

    /** 保留份数收敛：非正数视为不清理，正数收敛到预设上限，避免手工写坏的值一次删光。 */
    val effectiveAutoBackupRetentionCount: Int
        get() = if (autoBackupRetentionCount <= 0) 0 else autoBackupRetentionCount.coerceAtMost(MAX_AUTO_BACKUP_RETENTION_COUNT)

    companion object {
        const val AUTO_SYNC_MODE_OFF = "off"
        const val AUTO_SYNC_MODE_LOCAL = "local"
        const val AUTO_SYNC_MODE_REMOTE = "remote"
        const val AUTO_SYNC_MODE_BOTH = "both"

        /** 模式取值；本地与 WebDAV 可同时开启（both），因此不是三选一。 */
        val AUTO_SYNC_MODES = listOf(AUTO_SYNC_MODE_OFF, AUTO_SYNC_MODE_LOCAL, AUTO_SYNC_MODE_REMOTE, AUTO_SYNC_MODE_BOTH)

        /** 由两个开关状态合成模式字符串，与旧配置共用同一字段，无需数据迁移。 */
        fun autoBackupModeOf(local: Boolean, remote: Boolean): String = when {
            local && remote -> AUTO_SYNC_MODE_BOTH
            local -> AUTO_SYNC_MODE_LOCAL
            remote -> AUTO_SYNC_MODE_REMOTE
            else -> AUTO_SYNC_MODE_OFF
        }

        /** 预设中的最小间隔，用于把越界值收敛回来；需与 [AUTO_BACKUP_INTERVAL_PRESETS] 首项保持一致。 */
        const val MIN_AUTO_BACKUP_INTERVAL_MINUTES = 15

        /** 默认间隔为一周。 */
        const val DEFAULT_AUTO_BACKUP_INTERVAL_MINUTES = 7 * 24 * 60

        /** 可选的自动备份间隔（分钟）：15 分钟到 12 小时，以及 1 天、2 天、3 天、5 天、1 周。 */
        val AUTO_BACKUP_INTERVAL_PRESETS = listOf(
            15,
            30,
            60,
            180,
            300,
            720,
            24 * 60,
            2 * 24 * 60,
            3 * 24 * 60,
            5 * 24 * 60,
            7 * 24 * 60,
        )

        const val AUTO_BACKUP_TRIGGER_ON_STOP = "on_stop"
        const val AUTO_BACKUP_TRIGGER_ON_LAUNCH = "on_launch"
        const val AUTO_BACKUP_TRIGGER_ON_BOTH = "on_both"
        val AUTO_BACKUP_TRIGGERS = listOf(AUTO_BACKUP_TRIGGER_ON_STOP, AUTO_BACKUP_TRIGGER_ON_LAUNCH, AUTO_BACKUP_TRIGGER_ON_BOTH)

        /** 默认每个目标保留最近 10 份自动备份。 */
        const val DEFAULT_AUTO_BACKUP_RETENTION_COUNT = 10

        /** 保留份数上限，用于把越界值收敛回来；需与 [AUTO_BACKUP_RETENTION_PRESETS] 中最大的正数一致。 */
        const val MAX_AUTO_BACKUP_RETENTION_COUNT = 30

        /** 可选的保留份数：3 / 5 / 10 / 20 / 30，以及 0 表示不清理、保留全部。 */
        val AUTO_BACKUP_RETENTION_PRESETS = listOf(3, 5, 10, 20, 30, 0)

        /** 触发时机是否包含本次调用场景；未知值按退到后台处理，保持旧配置行为。 */
        fun shouldRunOnTrigger(trigger: String, onLaunch: Boolean): Boolean = when (trigger) {
            AUTO_BACKUP_TRIGGER_ON_LAUNCH -> onLaunch
            AUTO_BACKUP_TRIGGER_ON_BOTH -> true
            else -> !onLaunch
        }

        private val BACKUP_NAME_PATTERN = Regex(
            """^fluxplayer_backup_(?:(.+)_)?(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}(?:_\d{3})?)(?:_[0-9A-Za-z]{8})?(_auto)?\.zip$""",
            RegexOption.IGNORE_CASE,
        )

        /** 解析备份文件名中的设备名、时间与是否自动备份，便于列表和提示弹窗友好展示。 */
        fun parseBackupFileName(fileName: String): BackupFileMeta {
            val match = BACKUP_NAME_PATTERN.matchEntire(fileName) ?: return BackupFileMeta()
            val device = match.groupValues[1].takeIf { it.isNotBlank() }
            val timeKey = match.groupValues[2]
            val isAuto = match.groupValues[3].isNotEmpty()
            val pattern = if (timeKey.length > 19) "yyyy-MM-dd_HH-mm-ss_SSS" else "yyyy-MM-dd_HH-mm-ss"
            val millis = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(timeKey)?.time
            }.getOrNull()
            return BackupFileMeta(deviceName = device, timestampMillis = millis, isAutomatic = isAuto)
        }
    }
}

/** 从备份文件名解析出的可读信息。 */
data class BackupFileMeta(
    val deviceName: String? = null,
    val timestampMillis: Long? = null,
    val isAutomatic: Boolean = false,
)
