package com.fluxplayer.app.core.data.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.fluxplayer.app.core.data.aliyun.AliyunAuthProvider
import com.fluxplayer.app.core.data.cache.PlaybackCacheManager
import com.fluxplayer.app.core.data.cloud.CloudAccountStore
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.cloud189.C189AuthProvider
import com.fluxplayer.app.core.data.repository.AudiobookProgressRepository
import com.fluxplayer.app.core.data.repository.WebDavRepository
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.data.webdav.WebDavClient.WebDavException
import com.fluxplayer.app.core.data.yun139.Yun139AuthProvider
import com.fluxplayer.app.core.database.dao.MediumStateDao
import com.fluxplayer.app.core.database.dao.PlaybackHistoryDao
import com.fluxplayer.app.core.database.entities.MediumStateEntity
import com.fluxplayer.app.core.database.entities.PlaybackHistoryEntity
import com.fluxplayer.app.core.datastore.datasource.AppPreferencesDataSource
import com.fluxplayer.app.core.datastore.datasource.BackupWebDavDataSource
import com.fluxplayer.app.core.datastore.datasource.PlayerPreferencesDataSource
import com.fluxplayer.app.core.datastore.datasource.SearchHistoryDataSource
import com.fluxplayer.app.core.datastore.datasource.WebDavServersDataSource
import com.fluxplayer.app.core.model.AlipanBackupConfig
import com.fluxplayer.app.core.model.BackupData
import com.fluxplayer.app.core.model.BackupWebDavConfig
import com.fluxplayer.app.core.model.Cloud189BackupConfig
import com.fluxplayer.app.core.model.DanmakuFont
import com.fluxplayer.app.core.model.MediaStateBackup
import com.fluxplayer.app.core.model.OpenListBackupConfig
import com.fluxplayer.app.core.model.Pan123BackupConfig
import com.fluxplayer.app.core.model.PlaybackHistoryBackup
import com.fluxplayer.app.core.model.QuarkBackupConfig
import com.fluxplayer.app.core.model.SearchHistory
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.model.Yun139BackupConfig
import com.fluxplayer.app.core.tingshu.SourceHost
import com.fluxplayer.app.core.tingshu.TingshuRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class BackupManager @Inject constructor(
    private val appPreferencesDataSource: AppPreferencesDataSource,
    private val playerPreferencesDataSource: PlayerPreferencesDataSource,
    private val audiobookProgressRepository: AudiobookProgressRepository,
    private val webDavRepository: WebDavRepository,
    private val webDavServersDataSource: WebDavServersDataSource,
    private val backupWebDavDataSource: BackupWebDavDataSource,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val mediumStateDao: MediumStateDao,
    private val searchHistoryDataSource: SearchHistoryDataSource,
    private val playbackCacheManager: PlaybackCacheManager,
    @ApplicationContext private val context: Context,
) {
    private val operationMutex = Mutex()

    /** 供界面监听备份配置，例如启动时提示“发现新备份”。 */
    val backupConfig: Flow<BackupWebDavConfig> = backupWebDavDataSource.config

    /** 用户已经看到提示（或选择稍后处理），清除待提示标记。 */
    suspend fun dismissPendingNewBackup() {
        backupWebDavDataSource.update { it.copy(hasPendingNewBackup = false) }
    }

    private fun encodeArchive(archive: BackupArchive): ByteArray = BackupArchiveCodec.encode(archive)

    private fun decodeArchive(bytes: ByteArray): BackupArchive =
        ByteArrayInputStream(bytes).use { BackupArchiveCodec.decode(it) }.also { validateRestoreData(it.data) }

    /** 检查嵌套数据，避免在写入其他模块后才发现备份内容无效。 */
    private fun validateRestoreData(backup: BackupData) {
        BackupArchiveCodec.validate(backup)
        backup.onlineListeningLibrary?.let { TingshuRepository.validateLibraryBackup(it) }
        backup.cloudAccounts?.let(CloudAccountStore::validateData)
    }

    /** 直接读取持久化设置，避免启动阶段的默认状态被误备份。 */
    private suspend fun createArchive(): BackupArchive {
        val tingshu = TingshuRepository.get(context)
        val cloudExport = CloudAccountStore.exportDataForBackup(context)
        val rawPlayerPrefs = playerPreferencesDataSource.preferences.first()
        val (exportPlayerPrefs, danmakuFontFiles) = exportDanmakuFontForBackup(rawPlayerPrefs)
        // 备份包只装"重建不回来"的内容：设置、登录凭证、听书书库与播放记录。
        // 所有网盘多账号凭证已由 cloudAccounts 统一承载，不再重复写入旧版单账号字段。
        val data = BackupData(
            appPreferences = audiobookProgressRepository.exportTo(appPreferencesDataSource.preferences.first()),
            playerPreferences = exportPlayerPrefs,
            webDavServers = webDavServersDataSource.webDavServers.first(),
            openListConfig = readOpenListConfig(),
            backupWebDavConfig = backupWebDavDataSource.config.first().copy(
                hasPendingNewBackup = false,
                lastSeenRemoteBackup = "",
                lastSeenRemoteBackupAt = 0,
                lastAutoBackupAt = 0,
                lastLocalAutoBackupAt = null,
                lastRemoteAutoBackupAt = null,
                lastLocalBackupAt = 0L,
                lastRemoteBackupAt = 0L,
            ),
            onlineListeningLibrary = tingshu.exportLibrary(),
            cloudAccounts = cloudExport.data,
            // 查询本身按最近播放倒序，只带最近的若干条，避免历史无限增长把包撑大。
            playbackHistory = playbackHistoryDao.getAll().take(MAX_BACKUP_HISTORY_ITEMS).map { it.toBackup() },
            mediaStates = mediumStateDao.getAll().first().map { it.toBackup() },
            searchHistory = searchHistoryDataSource.searchHistory.first(),
            // 书源配置落盘时是本机加密的，这里导出明文，换设备恢复才有意义。
            listeningSourceConfig = SourceHost.exportConfig().takeIf { it.isNotEmpty() },
        )
        return BackupArchive(
            data = data,
            warnings = cloudExport.skippedAccounts,
            danmakuFontFiles = danmakuFontFiles,
        )
    }

    /**
     * 只有用户确认后才写入数据。
     *
     * 旧备份包里的 OpenList 数据库与听书封面不再落盘：它们分别是原设备扫描出的索引和下载缓存，
     * 换设备后本就不适用，交回应用重新生成比覆盖新机的数据更安全。
     */
    suspend fun restoreFromBackup(archive: BackupArchive) = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val backup = archive.data
            validateRestoreData(backup)
            backup.onlineListeningLibrary?.let { TingshuRepository.get(context).restoreLibrary(it) }
            audiobookProgressRepository.restore(backup.appPreferences)
            appPreferencesDataSource.updateOrThrow { AudiobookProgressRepository.withoutLegacyProgress(backup.appPreferences) }
            val restoredPlayerPrefs = restoreDanmakuFontFromBackup(backup.playerPreferences, archive.danmakuFontFiles)
            playerPreferencesDataSource.updateOrThrow { restoredPlayerPrefs }
            restorePlaybackHistory(backup.playbackHistory)
            restoreMediaStates(backup.mediaStates)
            backup.searchHistory?.let { restoreSearchHistory(it) }
            backup.listeningSourceConfig?.takeIf { it.isNotEmpty() }?.let {
                check(SourceHost.importConfig(it)) { "保存听书书源配置失败" }
            }
            webDavServersDataSource.updateOrThrow { backup.webDavServers }
            backup.openListConfig?.let(::restoreOpenListConfig)
            if (backup.cloudAccounts != null) {
                CloudAccountStore.importData(context, requireNotNull(backup.cloudAccounts))
            } else {
                backup.alipanConfig?.let(::restoreAlipanConfig)
                backup.cloud189Config?.let(::restoreCloud189Config)
                backup.pan123Config?.let(::restorePan123Config)
                backup.quarkConfig?.let(::restoreQuarkConfig)
                backup.yun139Config?.let(::restoreYun139Config)
                CloudAccountStore.notifyCredentialsRestored()
            }
            // 备份设置只迁移“行为偏好”。本机已经配置过服务器时，地址、账号与运行状态保持本机值：
            // 否则同机恢复旧包会悄悄把备份写到包里的另一台服务器，且自动备份被静默关闭。
            backup.backupWebDavConfig?.let { restored ->
                backupWebDavDataSource.updateOrThrow { current ->
                    if (current.isConfigured) {
                        current.copy(
                            autoBackupIntervalMinutes = restored.autoBackupIntervalMinutes,
                            autoBackupTrigger = restored.autoBackupTrigger,
                            autoBackupRetentionCount = restored.autoBackupRetentionCount,
                            backupPath = "",
                        )
                    } else {
                        current.copy(
                            url = restored.url,
                            username = restored.username,
                            password = restored.password,
                            subfolder = restored.subfolder,
                            autoBackupIntervalMinutes = restored.autoBackupIntervalMinutes,
                            autoBackupTrigger = restored.autoBackupTrigger,
                            autoBackupRetentionCount = restored.autoBackupRetentionCount,
                            backupPath = "",
                        )
                    }
                }
            }
            // 凭证被替换后，旧账号下载的云盘缓存与已过期的签名清单不能再复用，
            // 否则从历史记录重新播放时会直接报 source error。
            playbackCacheManager.clearCloudEntries()
        }
    }

    /** 若用户导入了本地自定义弹幕字体（且不超过体积上限），将其打入备份包并记录文件名以便跨设备恢复。 */
    private fun exportDanmakuFontForBackup(
        prefs: com.fluxplayer.app.core.model.PlayerPreferences,
    ): Pair<com.fluxplayer.app.core.model.PlayerPreferences, Map<String, ByteArray>> {
        val path = prefs.danmakuConfig.customFontPath
        if (prefs.danmakuConfig.fontFamily != DanmakuFont.CUSTOM || path.isNullOrBlank()) {
            return prefs to emptyMap()
        }
        val file = File(path)
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_DANMAKU_FONT_BACKUP_BYTES) {
            return prefs to emptyMap()
        }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return prefs to emptyMap()
        val updated = prefs.copy(
            danmakuConfig = prefs.danmakuConfig.copy(customFontPath = file.name),
        )
        return updated to mapOf(file.name to bytes)
    }

    /** 将备份包中的自定义弹幕字体解包到本机目录，并更新为当前设备上的真实路径。 */
    private fun restoreDanmakuFontFromBackup(
        prefs: com.fluxplayer.app.core.model.PlayerPreferences,
        fontFiles: Map<String, ByteArray>,
    ): com.fluxplayer.app.core.model.PlayerPreferences {
        if (fontFiles.isEmpty()) return prefs
        val dir = File(context.filesDir, DANMAKU_FONTS_DIR).apply { mkdirs() }
        val restoredPaths = mutableMapOf<String, String>()
        fontFiles.forEach { (name, bytes) ->
            val target = File(dir, name)
            runCatching {
                target.writeBytes(bytes)
                restoredPaths[name] = target.absolutePath
            }.onFailure { Log.w(TAG, "恢复自定义弹幕字体失败：$name", it) }
        }
        val savedPath = prefs.danmakuConfig.customFontPath ?: return prefs
        val matched = restoredPaths[savedPath] ?: restoredPaths[File(savedPath).name] ?: return prefs
        return prefs.copy(
            danmakuConfig = prefs.danmakuConfig.copy(customFontPath = matched),
        )
    }

    /** 按 URI 合并播放历史：本机已有更新的记录时保留本机，避免旧备份把进度回退。 */
    private suspend fun restorePlaybackHistory(items: List<PlaybackHistoryBackup>) {
        items.forEach { item ->
            val existing = playbackHistoryDao.getByUri(item.uri)
            if (existing != null && existing.lastPlayedTime >= item.lastPlayedTime) return@forEach
            playbackHistoryDao.upsertPreservingThumbnail(
                uriString = item.uri,
                title = item.title,
                source = item.source,
                lastPlayedTime = item.lastPlayedTime,
                playbackPosition = item.playbackPosition,
                duration = item.duration,
                originalUriString = item.originalUri,
                // 缩略图是本机缓存路径，备份里不带；本机已有就沿用。
                thumbnailPath = existing?.thumbnailPath,
                parentPath = item.parentPath,
            )
        }
    }

    /** 播放状态同样按 URI 合并，保留较新的一份。 */
    private suspend fun restoreMediaStates(items: List<MediaStateBackup>) {
        items.forEach { item ->
            val existing = mediumStateDao.get(item.uri)
            if (existing != null && (existing.lastPlayedTime ?: 0L) >= (item.lastPlayedTime ?: 0L)) return@forEach
            mediumStateDao.upsert(item.toEntity())
        }
    }

    /** 本机最近的搜索优先，其次补上备份里的记录，去重后仍只保留上限条数。 */
    private suspend fun restoreSearchHistory(restored: SearchHistory) {
        searchHistoryDataSource.updateOrThrow { current ->
            SearchHistory((current.queries + restored.queries).distinct().take(SearchHistory.MAX_HISTORY_SIZE))
        }
    }

    private fun PlaybackHistoryEntity.toBackup(): PlaybackHistoryBackup = PlaybackHistoryBackup(
        uri = uriString,
        title = title,
        source = source,
        lastPlayedTime = lastPlayedTime,
        playbackPosition = playbackPosition,
        duration = duration,
        originalUri = originalUriString,
        parentPath = parentPath,
    )

    private fun MediumStateEntity.toBackup(): MediaStateBackup = MediaStateBackup(
        uri = uriString,
        playbackPosition = playbackPosition,
        audioTrackIndex = audioTrackIndex,
        subtitleTrackIndex = subtitleTrackIndex,
        playbackSpeed = playbackSpeed,
        lastPlayedTime = lastPlayedTime,
        externalSubs = externalSubs,
        videoScale = videoScale,
        subtitleDelayMilliseconds = subtitleDelayMilliseconds,
        subtitleSpeed = subtitleSpeed,
        introMs = introMs,
        outroMs = outroMs,
    )

    private fun MediaStateBackup.toEntity(): MediumStateEntity = MediumStateEntity(
        uriString = uri,
        playbackPosition = playbackPosition,
        audioTrackIndex = audioTrackIndex,
        subtitleTrackIndex = subtitleTrackIndex,
        playbackSpeed = playbackSpeed,
        lastPlayedTime = lastPlayedTime,
        externalSubs = externalSubs,
        videoScale = videoScale,
        subtitleDelayMilliseconds = subtitleDelayMilliseconds,
        subtitleSpeed = subtitleSpeed,
        introMs = introMs,
        outroMs = outroMs,
    )

    /** 本地、远程和自动备份均导出同一套无密码 ZIP 归档。先在内存中生成完整字节再建文件，降低异常/杀进程残留空文件的风险。 */
    suspend fun exportToDirectory(directory: Uri, fileName: String): BackupExportResult = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val archive = createArchive()
            val bytes = encodeArchive(archive)
            val parent = DocumentsContract.buildDocumentUriUsingTree(directory, DocumentsContract.getTreeDocumentId(directory))
            val target = checkNotNull(DocumentsContract.createDocument(context.contentResolver, parent, "application/zip", fileName)) { "无法在所选目录创建备份，请重新选择目录" }
            try {
                writeArchiveBytes(target, bytes)
                val now = System.currentTimeMillis()
                backupResult {
                    backupWebDavDataSource.updateOrThrow { current ->
                        if (current.localDirectoryUri == directory.toString()) current.copy(lastLocalBackupAt = now) else current
                    }
                }.onFailure { Log.w(TAG, "本地备份已写入，但未能更新上次备份时间", it) }
                BackupExportResult(fileName = fileName, warnings = archive.warnings)
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, target) }
                }
                throw error
            }
        }
    }

    suspend fun exportToUri(uri: Uri) = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val archive = createArchive()
            val bytes = encodeArchive(archive)
            writeArchiveBytes(uri, bytes)
            BackupExportResult(warnings = archive.warnings)
        }
    }

    private fun writeArchiveBytes(uri: Uri, bytes: ByteArray) {
        val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "无法写入备份文件" }
        output.use {
            it.write(bytes)
            it.flush()
        }
    }

    /** 仅导入当前版本创建的无密码 ZIP，不兼容旧备份。 */
    suspend fun importFromUri(uri: Uri): Result<BackupArchive> = withContext(Dispatchers.IO) {
        backupResult {
            val input = checkNotNull(context.contentResolver.openInputStream(uri)) { "无法打开备份文件" }
            input.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= BackupArchiveCodec.MAX_ARCHIVE_BYTES + 128) { "备份文件过大" }
                    output.write(buffer, 0, count)
                }
                decodeArchive(output.toByteArray())
            }
        }
    }

    /** 新建子目录后上传，旧备份始终保留，返回本次实际创建的文件名。 */
    suspend fun uploadToCloud(
        config: BackupWebDavConfig,
        automatic: Boolean = false,
    ): Result<BackupExportResult> = withContext(Dispatchers.IO) {
        backupResult {
            operationMutex.withLock {
                require(config.isConfigured) { "请先配置有效的 WebDAV 地址" }
                val archive = createArchive()
                val bytes = encodeArchive(archive)
                var folder = ""
                config.subfolder.trim('/').split('/').filter { it.isNotBlank() }.forEach { part ->
                    require(part != "." && part != ".." && !part.contains('\\')) { "无效的 WebDAV 子文件夹" }
                    folder += "/$part"
                    val listed = webDavRepository.listDirectory(config.url, "$folder/", config.basicAuthHeader)
                    if (listed.isFailure) {
                        // 只有“目录不存在”才去创建；鉴权失败、超时等直接上抛，避免把 MKCOL 的 405 错误丢给用户。
                        val missing = (listed.exceptionOrNull() as? WebDavException)?.statusCode == 404
                        if (!missing) listed.getOrThrow()
                        webDavRepository.createFolder(config.url, folder, config.basicAuthHeader).getOrThrow()
                    }
                }
                val name = config.generateBackupFileName(automatic)
                webDavRepository.uploadFile(config.url, config.remoteBackupPath(name), config.basicAuthHeader, bytes).getOrThrow()
                backupResult {
                    val now = System.currentTimeMillis()
                    backupWebDavDataSource.updateOrThrow {
                        if (!it.hasSameRemoteTarget(config)) return@updateOrThrow it
                        it.copy(
                            lastSeenRemoteBackup = name,
                            lastSeenRemoteBackupAt = backupFileTimestampMillis(name) ?: now,
                            lastRemoteBackupAt = now,
                            hasPendingNewBackup = false,
                        )
                    }
                }.onFailure { Log.w(TAG, "备份已上传，但未能更新远程备份提示", it) }
                BackupExportResult(name, archive.warnings)
            }
        }
    }

    /** 从云端下载并解析普通备份。 */
    suspend fun downloadFromCloud(
        config: BackupWebDavConfig,
        path: String,
    ): Result<BackupArchive> = withContext(Dispatchers.IO) {
        backupResult {
            val bytes = webDavRepository.downloadFile(config.url, path, config.basicAuthHeader).getOrThrow()
            decodeArchive(bytes)
        }
    }

    suspend fun listRemoteBackupFiles(config: BackupWebDavConfig): Result<List<WebDavResource>> = withContext(Dispatchers.IO) {
        backupResult {
            require(config.isConfigured) { "请先配置有效的 WebDAV 地址" }
            webDavRepository.listDirectory(config.url, config.remoteBackupDir(), config.basicAuthHeader).getOrThrow()
                .filter { !it.isDirectory && isBackupFileName(it.name) }
                .sortedWith(
                    compareByDescending<WebDavResource> { backupFreshnessMillis(it.name, it.lastModified) }
                        .thenByDescending { backupFileTimestampKey(it.name).orEmpty() }
                        .thenByDescending { it.name },
                )
        }
    }

    /** 列举本地备份目录里可恢复的备份文件，与远端保持同一过滤规则，按时间从新到旧排列。 */
    suspend fun listLocalBackupFiles(directory: Uri): Result<List<LocalBackupFile>> = withContext(Dispatchers.IO) {
        backupResult {
            listLocalDocuments(directory)
                .filter { isBackupFileName(it.name) }
                .sortedWith(
                    compareByDescending<LocalBackupDocument> { localBackupFreshnessMillis(it.name, it.lastModified) }
                        .thenByDescending { backupFileTimestampKey(it.name).orEmpty() }
                        .thenByDescending { it.name },
                )
                .map { LocalBackupFile(it.name, it.uri, it.sizeBytes, it.lastModified) }
        }
    }

    /** 本地目录里的一份备份，恢复时直接使用它的文档 URI。 */
    data class LocalBackupFile(
        val name: String,
        val uri: Uri,
        val sizeBytes: Long = 0L,
        val lastModified: Long = 0L,
    )

    /** 记录用户已经看过或恢复过的远程备份，避免下次启动重复提示。 */
    suspend fun markRemoteBackupSeen(fileName: String) {
        if (fileName.isBlank()) return
        backupWebDavDataSource.updateOrThrow { current ->
            current.copy(
                lastSeenRemoteBackup = fileName,
                lastSeenRemoteBackupAt = maxOf(current.lastSeenRemoteBackupAt, backupFileTimestampMillis(fileName) ?: 0),
                hasPendingNewBackup = false,
            )
        }
    }

    // ==================== 旧备份清理 ====================

    /** 本地目录里的一份文档，保留排序、展示与删除所需的最小信息。 */
    private data class LocalBackupDocument(
        val name: String,
        val uri: Uri,
        val lastModified: Long = 0L,
        val sizeBytes: Long = 0L,
    )

    /** 列举本地备份目录下的直接子文件（不递归、排除子目录），需要已持久化的目录授权。 */
    private fun listLocalDocuments(directory: Uri): List<LocalBackupDocument> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getTreeDocumentId(directory))
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val documents = mutableListOf<LocalBackupDocument>()
        context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mimeType = cursor.getString(2)
                if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val lastModified = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                val sizeBytes = if (cursor.isNull(4)) 0L else cursor.getLong(4)
                documents += LocalBackupDocument(name, DocumentsContract.buildDocumentUriUsingTree(directory, id), lastModified, sizeBytes)
            }
        }
        return documents
    }

    /**
     * 清理本地目录中的旧备份，只保留最近 [keep] 份；自动与手动备份统一计数。
     *
     * 三条安全底线：只删文件名严格匹配备份格式的文件（[isPrunableBackupFileName]）；
     * [keep] 非正数表示不清理；[except]（本次刚创建的文件）永不删除。
     * 单个文件删除失败只记日志，不影响其余文件，也不影响备份结果。返回实际删除的份数。
     */
    suspend fun pruneLocalBackups(directory: Uri, keep: Int, except: String): Result<Int> = withContext(Dispatchers.IO) {
        backupResult {
            if (keep <= 0) return@backupResult 0
            val stale = listLocalDocuments(directory)
                .filter { isPrunableBackupFileName(it.name) }
                .sortedByDescending { backupFileTimestampKey(it.name).orEmpty() }
                .drop(keep)
                .filter { it.name != except }
            stale.count { document ->
                backupResult { DocumentsContract.deleteDocument(context.contentResolver, document.uri) }
                    .onFailure { Log.w(TAG, "删除本地旧备份失败：${document.name}", it) }
                    .getOrDefault(false)
            }
        }
    }

    /** 清理 WebDAV 上的旧备份，只保留最近 [keep] 份；自动与手动备份统一计数，规则与 [pruneLocalBackups] 相同。 */
    suspend fun pruneRemoteBackups(config: BackupWebDavConfig, keep: Int, except: String): Result<Int> = withContext(Dispatchers.IO) {
        backupResult {
            if (keep <= 0) return@backupResult 0
            require(config.isConfigured) { "请先配置有效的 WebDAV 地址" }
            val stale = webDavRepository.listDirectory(config.url, config.remoteBackupDir(), config.basicAuthHeader)
                .getOrThrow()
                .filter { !it.isDirectory && isPrunableBackupFileName(it.name) }
                .sortedByDescending { backupFileTimestampKey(it.name).orEmpty() }
                .drop(keep)
                .filter { it.name != except }
            stale.count { file ->
                webDavRepository.delete(config.url, config.remoteBackupPath(file.name), config.basicAuthHeader)
                    .onFailure { Log.w(TAG, "删除远端旧备份失败：${file.name}", it) }
                    .isSuccess
            }
        }
    }

    // ==================== OpenList 配置 ====================

    private fun readOpenListConfig(): OpenListBackupConfig? {
        val prefs = context.cloudPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val autoStart = prefs.getBoolean(PREF_AUTO_START, false)
        val password = prefs.getSecret(PREFS_NAME, PREF_PASSWORD)
        return if (prefs.contains(PREF_AUTO_START) || password != null) {
            OpenListBackupConfig(
                autoStart = autoStart,
                adminPassword = password,
            )
        } else {
            null
        }
    }

    private fun restoreOpenListConfig(config: OpenListBackupConfig) {
        val prefs = context.cloudPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        check(
            prefs.edit()
                .putBoolean(PREF_AUTO_START, config.autoStart)
                .putSecret(PREFS_NAME, PREF_PASSWORD, config.adminPassword)
                .commit(),
        ) { "保存 OpenList 配置失败" }
    }

    // ==================== 旧版单账号恢复兼容 ====================

    private fun restoreAlipanConfig(config: AlipanBackupConfig) {
        saveCredentials(
            ALIPAN_PREFS,
            mapOf(
                "authorization" to config.authorization,
                "drive_id" to config.driveId,
                "refresh_token" to config.refreshToken,
                "device_id" to config.deviceId,
                "signature" to config.signature,
                "cookies" to config.cookies,
                "device_private_key" to config.devicePrivateKey,
                "expires_at" to config.expiresAt,
                "user_id" to config.userId,
                "device_session_expires_at" to config.deviceSessionExpiresAt,
                "previous_authorization" to null,
            ),
        )
        // 恢复 WebView Cookie，以便 token 过期时通过 WebView 会话自动续期获取全权限 token
        if (!config.cookies.isNullOrBlank()) {
            try {
                val cookieManager = android.webkit.CookieManager.getInstance()
                config.cookies.orEmpty().split(';').map(String::trim).filter { it.isNotBlank() }.forEach { cookieManager.setCookie("https://www.alipan.com", it) }
                cookieManager.flush()
            } catch (_: Exception) {}
        }
        // 同步内存中的 AuthProvider
        AliyunAuthProvider.authorization = config.authorization.orEmpty()
        AliyunAuthProvider.isActive = !config.authorization.isNullOrBlank()
    }

    private fun restoreCloud189Config(config: Cloud189BackupConfig) {
        C189AuthProvider.clear()
        saveCredentials(
            CLOUD189_PREFS,
            mapOf(
                "accessToken" to config.accessToken,
                "sessionKey" to config.sessionKey,
                "sessionSecret" to config.sessionSecret,
                "refreshToken" to config.refreshToken,
                "expiresIn" to config.expiresIn,
                "cookies" to config.cookies,
                "username" to config.username,
                "password" to config.password,
                "auto_login_blocked" to config.autoLoginBlocked,
            ),
        )
        C189AuthProvider.familySessionKey = ""
        C189AuthProvider.familySessionSecret = ""
        com.fluxplayer.app.core.data.cloud189.C189ApiClient().restoreCookies(config.cookies.orEmpty())
        C189AuthProvider.setTokens(
            config.accessToken.orEmpty(),
            config.sessionKey.orEmpty(),
            config.sessionSecret.orEmpty(),
            config.refreshToken.orEmpty(),
            config.expiresIn,
        )
        C189AuthProvider.isActive = !config.accessToken.isNullOrBlank() || !config.refreshToken.isNullOrBlank()
    }

    private fun restorePan123Config(config: Pan123BackupConfig) {
        saveCredentials(PAN123_PREFS, mapOf("user_id" to config.userId, "passport" to config.passport, "password" to config.password, "token" to config.token, "login_uuid" to config.loginUuid, "refresh_token_expire_time" to config.refreshTokenExpireTime, "auto_login_blocked" to config.autoLoginBlocked, "previous_token" to null))
    }

    private fun restoreQuarkConfig(config: QuarkBackupConfig) {
        config.quarkCookie?.let { saveCredentials(QUARK_PREFS, mapOf("cookie" to it, "cookie_refreshed_at" to config.quarkRefreshedAt)) }
        config.ucCookie?.let { saveCredentials(UC_PREFS, mapOf("cookie" to it, "cookie_refreshed_at" to config.ucRefreshedAt, "tv_access_token" to config.tvAccessToken, "tv_refresh_token" to config.tvRefreshToken, "tv_owner" to config.tvOwner, "tv_device" to config.tvDevice, "tv_expires_at" to config.tvExpiresAt, "tv_generation" to config.tvGeneration)) }
    }

    private fun restoreYun139Config(config: Yun139BackupConfig) {
        saveCredentials(
            YUN139_PREFS,
            mapOf(
                "authorization" to config.authorization,
                "phoneNumber" to config.phoneNumber,
                "userDomainId" to config.userDomainId,
                "lastRefresh" to config.lastRefresh,
                "cookies" to config.cookies,
            ),
        )
        Yun139AuthProvider.authorization = config.authorization.orEmpty()
        Yun139AuthProvider.cookie = config.cookies.orEmpty()
        Yun139AuthProvider.phoneNumber = config.phoneNumber.orEmpty()
        Yun139AuthProvider.userDomainId = config.userDomainId.orEmpty()
        Yun139AuthProvider.isActive = !config.authorization.isNullOrBlank()
    }

    /** 该字段是否走加密存储；读写两侧必须用同一判定，否则会互相读不到。 */
    private fun shouldEncrypt(scope: String, key: String): Boolean =
        scope in ENCRYPTED_SCOPES && key !in PLAINTEXT_KEYS

    /** 使用同步提交报告磁盘写入失败，并移除备份中缺失的旧账号字段。 */
    private fun saveCredentials(name: String, values: Map<String, Any?>) {
        com.fluxplayer.app.core.data.security.CloudSessionFence.advance(name)
        val editor = context.cloudPreferences(name, Context.MODE_PRIVATE).edit()
        values.forEach { (key, value) ->
            when (value) {
                null -> editor.remove(key)
                is String ->
                    if (shouldEncrypt(name, key)) {
                        editor.putSecret(name, key, value)
                    } else {
                        editor.putString(key, value)
                    }
                is Long -> editor.putLong(key, value)
                is Boolean -> editor.putBoolean(key, value)
            }
        }
        check(editor.commit()) { "保存账号配置失败" }
    }

    companion object {
        private const val TAG = "BackupManager"
        private const val PREFS_NAME = "openlist_prefs"
        private const val PREF_PASSWORD = "admin_password"
        private const val PREF_AUTO_START = "openlist_auto_start"

        /** 单个备份携带的播放记录上限；更早的历史保留在原设备，不随包迁移。 */
        private const val MAX_BACKUP_HISTORY_ITEMS = 500
        private const val DANMAKU_FONTS_DIR = "danmaku_fonts"
        private const val MAX_DANMAKU_FONT_BACKUP_BYTES = 16L * 1024 * 1024

        private const val ALIPAN_PREFS = "alipan"
        private const val CLOUD189_PREFS = "cloud189"
        private const val PAN123_PREFS = "pan123"
        private const val QUARK_PREFS = "quark"
        private const val UC_PREFS = "uc"
        private const val YUN139_PREFS = "yun139"

        /**
         * 已迁移到 Android Keystore 加密存储的 prefs 文件（见 [CredentialCrypto]）。
         * 天翼读写和旧数据迁移已统一使用同一加密入口。
         */
        private val ENCRYPTED_SCOPES = setOf(
            ALIPAN_PREFS,
            CLOUD189_PREFS,
            PAN123_PREFS,
            QUARK_PREFS,
            UC_PREFS,
            YUN139_PREFS,
            PREFS_NAME,
        )

        /** 非机密字段：多处按明文读写，保持原样，避免与既有读法不一致。 */
        private val PLAINTEXT_KEYS = setOf("drive_id", "login_uuid", "tv_owner", "tv_device", "tv_generation")
    }
}
