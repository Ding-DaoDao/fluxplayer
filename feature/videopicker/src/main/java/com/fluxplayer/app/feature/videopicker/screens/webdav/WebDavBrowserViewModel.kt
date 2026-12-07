package com.fluxplayer.app.feature.videopicker.screens.webdav

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.common.CloudPlaylistCache
import com.fluxplayer.app.core.common.FluxNotificationDelegate
import com.fluxplayer.app.core.common.PickerUtils
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.data.repository.WebDavRepository
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.feature.videopicker.CommonStateSnapshot
import com.fluxplayer.app.feature.videopicker.DownloadNotificationHelper
import com.fluxplayer.app.feature.videopicker.PickerRequestTracker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WebDavBreadcrumb(val label: String, val path: String)

/**
 * 导航栈中每一层目录的状态
 */
data class WebDavDirectoryState(
    val path: String,
    val label: String,
    override val items: List<WebDavResource> = emptyList(),
    override val isLoading: Boolean = false,
    override val error: String? = null,
) : com.fluxplayer.app.feature.videopicker.DirectoryState {
    override val key: String get() = path
}

/**
 * WebDAV 浏览器 ViewModel
 *
 * 使用栈式叠加导航：每个目录层级有自己的 WebDavDirectoryState。
 * UI 通过 key(path) + rememberLazyListState() 为每层保持独立的滚动位置。
 */
@HiltViewModel
class WebDavBrowserViewModel @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val preferencesRepository: PreferencesRepository,
    private val webDavRepository: WebDavRepository,
    private val cloudDownloadRepository: CloudDownloadRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val pickerRequests = PickerRequestTracker()
    private var pickerLoadJob: kotlinx.coroutines.Job? = null

    // region ==================== 统一通知 ====================

    /** 通知事件委托 */
    val notifier = FluxNotificationDelegate(viewModelScope)

    /** 供 UI 层收集的通知事件流 */
    val messageEvents: SharedFlow<FluxMessageEvent> = notifier.events

    // endregion

    /** 列表直接观察每个视频的完整进度，返回播放器后自动刷新百分比。 */
    val playbackHistoryFlow = playbackHistoryRepository.getAllHistoryFlow()

    companion object {
        private const val TAG = "WebDavBrowserVM"
        private const val PROVIDER_LABEL = "webdav"
    }

    // region ==================== 状态 ====================

    private val _navigationStack = MutableStateFlow(
        listOf(WebDavDirectoryState(path = "/", label = "根目录")),
    )
    val navigationStack: StateFlow<List<WebDavDirectoryState>> = _navigationStack.asStateFlow()

    /** 面包屑 —— 从 navigationStack 派生 */
    private val _stateFlow = MutableStateFlow(
        CommonStateSnapshot(
            breadcrumbs = listOf(WebDavBreadcrumb("根目录", "/")),
            orderBy = "name",
            orderDirection = "ASC",
        ),
    )
    val stateFlow: StateFlow<CommonStateSnapshot<WebDavBreadcrumb>> = _stateFlow.asStateFlow()

    // WebDAV 特有状态
    data class WebDavExtraState(
        val servers: List<WebDavServer> = emptyList(),
        val activeServers: List<WebDavServer> = emptyList(),
        val selectedServer: WebDavServer? = null,
        val isConfigured: Boolean = false,
        val playedUriStrings: Set<String> = emptySet(),
    )

    private val _extraState = MutableStateFlow(WebDavExtraState())
    val extraState: StateFlow<WebDavExtraState> = _extraState.asStateFlow()
    private var pendingServerId: String? = null

    /** 内存目录缓存 —— 已访问目录的列表，返回上级时直接恢复，不走网络 */
    private val directoryCache = mutableMapOf<String, List<WebDavResource>>()
    private val directoryRequests = DirectoryRequestTracker()
    private var directoryLoadJob: Job? = null

    /** 下载进度状态 */
    data class DownloadProgressData(
        val fileName: String = "",
        val progress: Float = 0f,
        val downloadedBytes: Long = 0,
        val totalBytes: Long = 0,
        val completedFilePath: String? = null,
    )
    private val _downloadProgress = MutableStateFlow<DownloadProgressData?>(null)
    val downloadProgress: StateFlow<DownloadProgressData?> = _downloadProgress.asStateFlow()
    private var downloadJob: Job? = null
    private var activeDownloadNotificationId: Int? = null

    // endregion

    // region ==================== 初始化 ====================

    init {
        // 观察播放历史 + 当前选中服务器，两者任一变化时重新计算 playedUriStrings
        viewModelScope.launch {
            combine(
                playbackHistoryRepository.getAllHistoryFlow(),
                _extraState.map { it.selectedServer }.distinctUntilChanged(),
            ) { history, server ->
                Pair(history, server)
            }.collect { (history, server) ->
                val basePath = server?.let {
                    Uri.parse(it.normalizedUrl).path?.trimEnd('/')
                }
                // 按 parentPath 分组，每组只保留最新一条
                val latestHistory = history
                    .filter { it.parentPath != null }
                    .groupBy { it.parentPath!! }
                    .mapValues { (_, list) -> list.maxByOrNull { it.lastPlayedTime }!! }
                    .values.toList()
                val historyUris = latestHistory.flatMap { item ->
                    val uri = item.uriString
                    val parts = mutableListOf(uri)
                    if (uri.startsWith("http://") || uri.startsWith("https://")) {
                        try {
                            val parsed = Uri.parse(uri)
                            val urlPath = parsed.path
                            if (!urlPath.isNullOrEmpty()) {
                                parts.add(urlPath)
                                if (basePath != null && !basePath.isNullOrEmpty() && urlPath.startsWith(basePath)) {
                                    val relative = urlPath.removePrefix(basePath)
                                    if (relative.isNotEmpty()) {
                                        parts.add(relative)
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    parts
                }.toSet()
                Log.d(TAG, "[Footprint] historySize=${history.size} latestPerDirSize=${latestHistory.size} playedUriSetSize=${historyUris.size}")
                val sample = historyUris.filter { it.startsWith("/") }.take(5).joinToString("|")
                Log.d(TAG, "[Footprint] sample paths: $sample")
                _extraState.update { it.copy(playedUriStrings = historyUris) }
            }
        }
        viewModelScope.launch {
            webDavRepository.servers.collect { servers ->
                _extraState.update { it.copy(servers = servers) }
            }
        }
        viewModelScope.launch {
            webDavRepository.activeServers.collect { actives ->
                val prevSelected = _extraState.value.selectedServer
                val targetServerId = pendingServerId ?: prevSelected?.id
                val resolvedServer = targetServerId?.let { targetId ->
                    actives.firstOrNull { it.id == targetId }
                } ?: actives.firstOrNull()
                if (resolvedServer != null && resolvedServer.id == pendingServerId) {
                    pendingServerId = null
                }
                _extraState.update {
                    it.copy(
                        activeServers = actives,
                        selectedServer = resolvedServer,
                        isConfigured = actives.isNotEmpty(),
                    )
                }
                val newSelected = _extraState.value.selectedServer
                if (newSelected != prevSelected) dismissPicker()
                if (newSelected != null && newSelected != prevSelected) {
                    cancelDirectoryLoad()
                    directoryCache.clear()
                    _navigationStack.value = listOf(WebDavDirectoryState(path = "/", label = "根目录"))
                    syncBreadcrumbs()
                    loadDirectory("/")
                } else if (newSelected == null) {
                    cancelDirectoryLoad()
                    directoryCache.clear()
                }
            }
        }
    }

    // endregion

    // region ==================== 目录加载 ====================

    fun loadDirectory(path: String) {
        val server = _extraState.value.selectedServer ?: return

        // 归一化 path：如果 path 包含 server baseUrl 的路径前缀（如 /webdav），则剥离，
        // 避免 WebDavClient 拼接时出现双重前缀（baseUrl + path = /webdav/webdav/...）
        val normalizedPath: String
        val basePath = Uri.parse(server.normalizedUrl).path?.trimEnd('/')
        normalizedPath = if (basePath.isNullOrEmpty()) {
            path
        } else if (path.startsWith("$basePath/")) {
            path.removePrefix(basePath).let { if (it.isEmpty()) "/" else it }
        } else if (path == basePath) {
            "/"
        } else {
            path
        }

        cancelDirectoryLoad()
        val ticket = directoryRequests.begin(server.id, normalizedPath)
        // 标记归一化后的目录，确保与返回结果的路径一致。
        updateStackTop(normalizedPath) { it.copy(isLoading = true, error = null) }

        val loadingPath = normalizedPath

        directoryLoadJob = viewModelScope.launch {
            val result = webDavRepository.listDirectory(
                baseUrl = server.normalizedUrl,
                path = loadingPath,
                authHeader = server.basicAuthHeader,
            )

            // 同一路径刷新、切换服务器及返回旧目录，都不能接收先前请求的结果。
            val currentTop = _navigationStack.value.lastOrNull()
            if (!directoryRequests.isCurrent(ticket, _extraState.value.selectedServer?.id, currentTop?.path)) return@launch

            result.fold(
                onSuccess = { resources ->
                    val filtered = resources.filter { res ->
                        !res.name.startsWith(".") && res.name.isNotBlank()
                    }
                    val sorted = sortItems(filtered, _stateFlow.value.orderBy, _stateFlow.value.orderDirection)
                    directoryCache[loadingPath] = sorted

                    // 将视频文件元数据写入 CloudPlaylistCache（供播放历史跳转使用）
                    val breadcrumbPath = _navigationStack.value.joinToString("/") { "${it.label}|${it.path}" }
                    sorted.filter { it.isVideo }.forEach { file ->
                        CloudPlaylistCache.putFileMetadata(
                            PROVIDER_LABEL, file.path,
                            CloudPlaylistCache.FileMetadata(
                                fileName = file.name,
                                parentPath = "$loadingPath|$breadcrumbPath",
                            ),
                        )
                    }

                    Log.d(TAG, "loadDirectory: cached path=$loadingPath, items=${filtered.size}")
                    updateStackTop(loadingPath) {
                        it.copy(items = sorted, isLoading = false, error = null)
                    }
                },
                onFailure = { error ->
                    val top = _navigationStack.value.lastOrNull()
                    if (top != null && top.path == loadingPath) {
                        updateStackTop(loadingPath) {
                            it.copy(isLoading = false, error = error.message ?: "加载失败")
                        }
                    }
                },
            )
        }
    }

    private fun cancelDirectoryLoad() {
        directoryRequests.invalidate()
        directoryLoadJob?.cancel()
        directoryLoadJob = null
        // 取消后恢复可加载状态，返回未完成的目录时允许重新请求。
        _navigationStack.update { stack -> stack.map { if (it.isLoading) it.copy(isLoading = false) else it } }
    }

    /** 更新栈中指定路径的条目（通常为栈顶） */
    private fun updateStackTop(path: String, transform: (WebDavDirectoryState) -> WebDavDirectoryState) {
        _navigationStack.update { stack ->
            val index = stack.indexOfLast { it.path == path }
            if (index < 0) return@update stack
            stack.toMutableList().apply {
                set(index, transform(get(index)))
            }
        }
    }

    // endregion

    // region ==================== 导航 ====================

    fun navigateToDir(index: Int) {
        val stack = _navigationStack.value
        val current = stack.lastOrNull() ?: return
        val item = current.items.getOrNull(index) ?: return
        if (!item.isDirectory) return

        val path = item.path
        val label = item.name

        // 从缓存或空列表创建新栈条目
        val cached = directoryCache[path]
        val newEntry = WebDavDirectoryState(
            path = path,
            label = label,
            items = cached ?: emptyList(),
            isLoading = cached == null,
        )

        cancelDirectoryLoad()
        _navigationStack.update { it + newEntry }
        syncBreadcrumbs()

        if (cached == null) {
            loadDirectory(path)
        }
    }

    fun navigateUp() {
        val stack = _navigationStack.value
        if (stack.size <= 1) return

        cancelDirectoryLoad()
        _navigationStack.update { it.dropLast(1) }
        syncBreadcrumbs()
        ensureTopLoaded()
    }

    fun navigateToBreadcrumb(index: Int) {
        val stack = _navigationStack.value
        if (index < 0 || index >= stack.size) return
        if (index == stack.lastIndex) return

        cancelDirectoryLoad()
        _navigationStack.update { it.take(index + 1) }
        syncBreadcrumbs()
        ensureTopLoaded()
    }

    /** 确保当前栈顶有数据：有缓存则恢复，无则触发网络加载 */
    private fun ensureTopLoaded() {
        val top = _navigationStack.value.lastOrNull() ?: return
        if (top.items.isNotEmpty() || top.isLoading) return
        val cached = directoryCache[top.path]
        if (cached != null) {
            val sorted = sortItems(cached, _stateFlow.value.orderBy, _stateFlow.value.orderDirection)
            updateStackTop(top.path) { it.copy(items = sorted) }
        } else {
            loadDirectory(top.path)
        }
    }

    fun refresh() {
        val current = _navigationStack.value.lastOrNull() ?: return
        directoryCache.remove(current.path)
        loadDirectory(current.path)
    }

    fun selectServer(id: String) {
        val server = _extraState.value.activeServers.firstOrNull { it.id == id }
        if (server == null) {
            pendingServerId = id
            return
        }
        pendingServerId = null
        val prevSelected = _extraState.value.selectedServer
        if (server == prevSelected) return
        dismissPicker()
        _extraState.update { it.copy(selectedServer = server) }

        // 重置栈为根目录
        _navigationStack.value = listOf(WebDavDirectoryState(path = "/", label = "根目录"))
        syncBreadcrumbs()
        directoryCache.clear()
        loadDirectory("/")
    }

    /** 从 navigationStack 同步面包屑到 stateFlow */
    private fun syncBreadcrumbs() {
        val crumbs = _navigationStack.value.map {
            WebDavBreadcrumb(it.label, it.path)
        }
        _stateFlow.update { it.copy(breadcrumbs = crumbs) }
    }

    /**
     * 从播放历史跳转到指定目录。
     * 直接从 dirPath 路径段重建面包屑层次，不再解析 label 字符串。
     * @param dirPath 目录路径（如 /Movies/2024，或含 basePath 的 /webdav/Movies/2024）
     * @param label   未使用（保留以兼容调用方）
     */
    fun jumpToFolder(dirPath: String, @Suppress("UNUSED_PARAMETER") label: String) {
        val server = _extraState.value.selectedServer

        // 归一化 dirPath：剥离 server baseUrl 的路径前缀
        val normalizedPath: String
        if (server != null) {
            val basePath = Uri.parse(server.normalizedUrl).path?.trimEnd('/')
            normalizedPath = if (basePath.isNullOrEmpty()) {
                dirPath
            } else if (dirPath.startsWith("$basePath/")) {
                dirPath.removePrefix(basePath).let { if (it.isEmpty()) "/" else it }
            } else if (dirPath == basePath) {
                "/"
            } else {
                dirPath
            }
        } else {
            normalizedPath = dirPath
        }

        val crumbs = mutableListOf<WebDavBreadcrumb>()
        crumbs.add(WebDavBreadcrumb("根目录", "/"))

        if (normalizedPath != "/") {
            val segments = normalizedPath.trimEnd('/').split("/").filter { it.isNotEmpty() }
            var accumulatedPath = ""
            for (seg in segments) {
                accumulatedPath += "/$seg"
                crumbs.add(WebDavBreadcrumb(seg, accumulatedPath))
            }
        }

        _navigationStack.value = crumbs.map { crumb ->
            val cachedItems = directoryCache[crumb.path]
            WebDavDirectoryState(
                path = crumb.path,
                label = crumb.label,
                items = cachedItems ?: emptyList(),
            )
        }
        syncBreadcrumbs()
        directoryCache.remove(normalizedPath)
        loadDirectory(normalizedPath)
    }

    // endregion

    // region ==================== 排序 ====================

    fun setSort(orderBy: String, orderDirection: String = "ASC") {
        _stateFlow.update { it.copy(orderBy = orderBy, orderDirection = orderDirection) }
        // 对当前栈顶数据重新排序
        val current = _navigationStack.value.lastOrNull() ?: return
        if (current.items.isNotEmpty()) {
            val sorted = sortItems(current.items, orderBy, orderDirection)
            updateStackTop(current.path) { it.copy(items = sorted) }
        }
    }

    private fun sortItems(items: List<WebDavResource>, orderBy: String, orderDirection: String): List<WebDavResource> {
        val modifiedTimestamps = if (orderBy == "modified") {
            items.associateWith { parseLastModifiedMillis(it.lastModified) }
        } else {
            emptyMap()
        }
        val comparator: Comparator<WebDavResource> = when (orderBy) {
            "name" -> compareBy { it.name.lowercase() }
            "size" -> compareBy { it.size }
            "modified" -> compareBy { modifiedTimestamps[it] ?: 0L }
            else -> compareBy { it.name.lowercase() }
        }
        val finalComparator = if (orderDirection.equals("DESC", ignoreCase = true)) comparator.reversed() else comparator
        return items.sortedWith(compareByDescending<WebDavResource> { it.isDirectory }.then(finalComparator))
    }

    private fun parseLastModifiedMillis(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0L
        trimmed.toLongOrNull()?.let { return it }
        val patterns = arrayOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
        )
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                    isLenient = true
                }
                val parsed = sdf.parse(trimmed)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    // endregion

    // region ==================== 文件操作 ====================

    fun createDirectory(name: String) {
        val server = _extraState.value.selectedServer ?: return
        val current = _navigationStack.value.lastOrNull() ?: return
        val parentPath = current.path.trimEnd('/')
        val newPath = "$parentPath/$name"

        viewModelScope.launch {
            val result = webDavRepository.createFolder(
                baseUrl = server.normalizedUrl,
                path = newPath,
                authHeader = server.basicAuthHeader,
            )
            result.fold(
                onSuccess = {
                    notifier.success("文件夹创建成功")
                    directoryCache.remove(current.path)
                    loadDirectory(current.path)
                },
                onFailure = { e ->
                    notifier.error("创建失败: ${e.message}")
                },
            )
        }
    }

    fun renameItem(index: Int, newName: String) {
        val server = _extraState.value.selectedServer ?: return
        val current = _navigationStack.value.lastOrNull() ?: return
        val item = current.items.getOrNull(index) ?: return

        val parentPath = current.path.trimEnd('/')
        val destPath = "$parentPath/$newName"

        viewModelScope.launch {
            val result = webDavRepository.move(
                baseUrl = server.normalizedUrl,
                sourcePath = item.path,
                destinationPath = destPath,
                authHeader = server.basicAuthHeader,
            )
            result.fold(
                onSuccess = {
                    notifier.success("重命名成功")
                    directoryCache.remove(current.path)
                    loadDirectory(current.path)
                },
                onFailure = { e ->
                    notifier.error("重命名失败: ${e.message}")
                },
            )
        }
    }

    fun deleteItem(index: Int) = deleteItems(listOf(index))

    fun deleteItems(indices: List<Int>) {
        val server = _extraState.value.selectedServer ?: return
        val current = _navigationStack.value.lastOrNull() ?: return
        val items = indices.distinct().mapNotNull { current.items.getOrNull(it) }
        if (items.isEmpty()) return

        viewModelScope.launch {
            var succeeded = 0
            var firstError: Throwable? = null
            for (item in items) {
                val result = webDavRepository.delete(
                    baseUrl = server.normalizedUrl,
                    path = item.path,
                    authHeader = server.basicAuthHeader,
                )
                if (result.isSuccess) {
                    succeeded++
                } else if (firstError == null) {
                    firstError = result.exceptionOrNull()
                }
            }
            if (succeeded > 0) {
                directoryCache.remove(current.path)
                loadDirectory(current.path)
            }
            if (firstError == null) {
                notifier.success(if (items.size > 1) "已删除 $succeeded 项" else "删除成功")
            } else if (succeeded > 0) {
                notifier.error("已删除 $succeeded/${items.size} 项，部分失败: ${firstError.message}")
            } else {
                notifier.error("删除失败: ${firstError.message}")
            }
        }
    }

    // endregion

    // region ==================== 移动 ====================

    private var pendingTransferPaths: List<String> = emptyList()

    fun startMove(index: Int) = startTransfer(listOf(index), "move")

    fun startCopy(index: Int) = startTransfer(listOf(index), "copy")

    fun startMoveItems(indices: List<Int>) = startTransfer(indices, "move")

    fun startCopyItems(indices: List<Int>) = startTransfer(indices, "copy")

    private fun startTransfer(indices: List<Int>, action: String) {
        dismissPicker()
        val current = _navigationStack.value.lastOrNull() ?: return
        val paths = indices.distinct().mapNotNull { current.items.getOrNull(it)?.path }
        if (paths.isEmpty()) return
        pendingTransferPaths = paths
        _stateFlow.update {
            it.copy(
                pendingAction = action,
                moveFileId = paths.first(),
            )
        }
        loadFoldersForPicker("/")
    }

    fun dismissPicker() {
        pickerRequests.invalidate()
        pickerLoadJob?.cancel()
        pendingTransferPaths = emptyList()
        _stateFlow.update {
            it.copy(
                pendingAction = null,
                moveFileId = null,
                pickerFolders = emptyList(),
                pickerIsLoading = false,
            )
        }
    }

    fun loadFoldersForPicker(path: String) {
        val server = _extraState.value.selectedServer ?: return
        _stateFlow.update { it.copy(pickerIsLoading = true) }

        pickerLoadJob?.cancel()
        val ticket = pickerRequests.begin()
        pickerLoadJob = viewModelScope.launch {
            val result = webDavRepository.listDirectory(
                baseUrl = server.normalizedUrl,
                path = path,
                authHeader = server.basicAuthHeader,
            )
            if (!pickerRequests.isCurrent(ticket)) return@launch
            result.fold(
                onSuccess = { resources ->
                    val excludedPaths = pendingTransferPaths.toSet().ifEmpty { setOfNotNull(_stateFlow.value.moveFileId) }
                    val folders = resources
                        .filter { it.isDirectory && it.path !in excludedPaths }
                    _stateFlow.update {
                        it.copy(pickerFolders = folders, pickerIsLoading = false)
                    }
                },
                onFailure = { e ->
                    _stateFlow.update {
                        it.copy(pickerFolders = emptyList(), pickerIsLoading = false)
                    }
                    notifier.error("加载文件夹失败: ${e.message}")
                },
            )
        }
    }

    fun createFolderInPicker(parentPath: String, name: String) {
        pickerLoadJob?.cancel()
        val ticket = pickerRequests.begin()
        val server = _extraState.value.selectedServer ?: return
        val newPath = parentPath.trimEnd('/') + "/" + name
        _stateFlow.update { it.copy(pickerIsLoading = true) }

        viewModelScope.launch {
            if (!pickerRequests.isCurrent(ticket)) return@launch
            val result = pickerRequests.awaitCurrent(ticket) {
                webDavRepository.createFolder(
                    baseUrl = server.normalizedUrl,
                    path = newPath,
                    authHeader = server.basicAuthHeader,
                )
            } ?: return@launch
            result.fold(
                onSuccess = {
                    notifier.success("文件夹创建成功")
                    loadFoldersForPicker(parentPath)
                },
                onFailure = { e ->
                    notifier.error("创建失败: ${e.message}")
                    _stateFlow.update { it.copy(pickerIsLoading = false) }
                },
            )
        }
    }

    fun transferTo(targetPath: String) {
        val server = _extraState.value.selectedServer ?: return
        val picker = _stateFlow.value
        val sourcePaths = pendingTransferPaths.ifEmpty { listOfNotNull(picker.moveFileId) }
        if (sourcePaths.isEmpty()) return
        val copy = picker.pendingAction == "copy"
        val actionLabel = if (copy) "复制" else "移动"
        val validPairs = sourcePaths.mapNotNull { sourcePath ->
            val fileName = sourcePath.trimEnd('/').substringAfterLast('/')
            val destPath = targetPath.trimEnd('/') + "/" + fileName
            if (sourcePath.trimEnd('/') == destPath) null else sourcePath to destPath
        }
        if (validPairs.isEmpty()) {
            notifier.error("请选择其他目标目录")
            return
        }
        dismissPicker()
        viewModelScope.launch {
            var succeeded = 0
            var firstError: Throwable? = null
            for ((sourcePath, destPath) in validPairs) {
                val result = if (copy) {
                    webDavRepository.copy(server.normalizedUrl, sourcePath, destPath, server.basicAuthHeader)
                } else {
                    webDavRepository.move(server.normalizedUrl, sourcePath, destPath, server.basicAuthHeader)
                }
                if (result.isSuccess) {
                    succeeded++
                } else if (firstError == null) {
                    firstError = result.exceptionOrNull()
                }
            }
            if (succeeded > 0) {
                directoryCache.remove(targetPath.ifEmpty { "/" })
                if (_extraState.value.selectedServer == server) {
                    val current = _navigationStack.value.lastOrNull()
                    if (current != null) {
                        directoryCache.remove(current.path)
                        loadDirectory(current.path)
                    }
                }
            }
            if (firstError == null) {
                notifier.success(if (validPairs.size > 1) "已${actionLabel} $succeeded 项" else "${actionLabel}成功")
            } else if (succeeded > 0) {
                notifier.error("已${actionLabel} $succeeded/${validPairs.size} 项，部分失败：${firstError.message}")
            } else {
                notifier.error("${actionLabel}失败：${firstError.message}")
            }
        }
    }

    // endregion

    // region ==================== 图片 URL 解析 ====================

    fun resolveImageUrl(item: WebDavResource): Pair<String, Map<String, String>>? {
        val server = _extraState.value.selectedServer ?: return null
        val baseUrl = server.normalizedUrl.trimEnd('/')
        val fullUrl = if (item.path.startsWith("/")) "$baseUrl${item.path}" else "$baseUrl/${item.path}"
        val headers = mapOf("Authorization" to buildBasicAuth(server.username, server.password))
        return fullUrl to headers
    }

    // endregion

    // region ==================== 下载 ====================

    fun downloadFile(index: Int) = downloadFiles(listOf(index))

    fun downloadFiles(indices: List<Int>) {
        val current = _navigationStack.value.lastOrNull() ?: return
        val files = indices.distinct().mapNotNull { current.items.getOrNull(it) }.filterNot { it.isDirectory }
        if (files.isEmpty()) return

        val server = _extraState.value.selectedServer ?: return

        activeDownloadNotificationId?.let { DownloadNotificationHelper.cancel(context, it) }
        downloadJob?.cancel()
        val progressNotificationId = DownloadNotificationHelper.nextNotificationId()
        activeDownloadNotificationId = progressNotificationId
        val isBatch = files.size > 1
        notifier.info(DownloadNotificationHelper.buildStartMessage(files.first().name, files.size))

        downloadJob = viewModelScope.launch {
            val downloadContext = kotlinx.coroutines.currentCoroutineContext()
            var completedCount = 0
            var currentFileName = files.first().name
            var replacedProgressNotification = false
            try {
                val baseUrl = server.normalizedUrl.trimEnd('/')
                val headers = mapOf("Authorization" to buildBasicAuth(server.username, server.password))
                for ((idx, item) in files.withIndex()) {
                    currentFileName = item.name
                    val fullUrl = if (item.path.startsWith("/")) "$baseUrl${item.path}" else "$baseUrl/${item.path}"
                    val label = if (isBatch) "${item.name} (${idx + 1}/${files.size})" else item.name

                    downloadContext.ensureActive()
                    _downloadProgress.value = DownloadProgressData(fileName = label, progress = 0f)
                    DownloadNotificationHelper.showProgress(
                        context = context,
                        notificationId = progressNotificationId,
                        fileName = item.name,
                        downloadedBytes = 0L,
                        totalBytes = 0L,
                        currentIndex = idx + 1,
                        totalCount = files.size,
                    )

                    val completed = cloudDownloadRepository.download(
                        url = fullUrl,
                        fileName = item.name,
                        headers = headers,
                        provider = "webdav",
                        onProgress = { event ->
                            downloadContext.ensureActive()
                            _downloadProgress.value = DownloadProgressData(
                                fileName = if (isBatch) "${event.fileName} (${idx + 1}/${files.size})" else event.fileName,
                                progress = event.progress,
                                downloadedBytes = event.downloadedBytes,
                                totalBytes = event.totalBytes,
                            )
                            DownloadNotificationHelper.showProgress(
                                context = context,
                                notificationId = progressNotificationId,
                                fileName = event.fileName,
                                downloadedBytes = event.downloadedBytes,
                                totalBytes = event.totalBytes,
                                currentIndex = idx + 1,
                                totalCount = files.size,
                            )
                        },
                    )
                    completedCount++
                    val isLastFile = idx == files.lastIndex
                    downloadContext.ensureActive()
                    _downloadProgress.value = DownloadProgressData(
                        fileName = if (isBatch) "${completed.fileName} ($completedCount/${files.size})" else completed.fileName,
                        progress = 1f,
                        downloadedBytes = completed.size,
                        totalBytes = completed.size,
                        completedFilePath = if (isLastFile) completed.filePath else null,
                    )
                    val completedNotificationId = if (isBatch) {
                        DownloadNotificationHelper.nextNotificationId()
                    } else {
                        replacedProgressNotification = true
                        progressNotificationId
                    }
                    DownloadNotificationHelper.showCompleted(
                        context = context,
                        notificationId = completedNotificationId,
                        filePath = completed.filePath,
                        fileName = completed.fileName,
                        totalCount = files.size,
                    )
                }
                if (isBatch) {
                    DownloadNotificationHelper.cancel(context, progressNotificationId)
                }
                if (activeDownloadNotificationId == progressNotificationId) {
                    activeDownloadNotificationId = null
                }
                downloadContext.ensureActive()
                notifier.success(if (isBatch) "已下载 $completedCount 个文件" else "下载完成: ${files.single().name}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (!replacedProgressNotification) {
                    DownloadNotificationHelper.cancel(context, progressNotificationId)
                }
                if (activeDownloadNotificationId == progressNotificationId) {
                    activeDownloadNotificationId = null
                }
                throw e
            } catch (e: Exception) {
                if (activeDownloadNotificationId == progressNotificationId) {
                    activeDownloadNotificationId = null
                }
                if (!downloadContext.isActive) {
                    if (!replacedProgressNotification) {
                        DownloadNotificationHelper.cancel(context, progressNotificationId)
                    }
                    throw kotlinx.coroutines.CancellationException("Download cancelled", e)
                }
                DownloadNotificationHelper.showFailed(
                    context = context,
                    notificationId = progressNotificationId,
                    fileName = currentFileName,
                    errorMessage = e.message,
                )
                val prefix = if (completedCount > 0) "已下载 $completedCount/${files.size} 个文件，" else ""
                notifier.error("${prefix}下载失败: ${e.message}")
                downloadContext.ensureActive()
                _downloadProgress.value = null
            }
        }
    }

    fun cancelDownload() {
        _downloadProgress.value = null
        activeDownloadNotificationId?.let { DownloadNotificationHelper.cancel(context, it) }
        activeDownloadNotificationId = null
        downloadJob?.cancel()
        downloadJob = null
    }

    fun dismissDownloadProgress() {
        val isCompleted = _downloadProgress.value?.completedFilePath != null
        _downloadProgress.value = null
        if (!isCompleted) {
            activeDownloadNotificationId?.let { DownloadNotificationHelper.cancel(context, it) }
            activeDownloadNotificationId = null
            downloadJob?.cancel()
            downloadJob = null
        }
    }

    fun openDownloadedFile(filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            notifier.info("文件不存在")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val mimeType = PickerUtils.getMimeType(filePath)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(viewIntent)
            } catch (_: ActivityNotFoundException) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    putExtra(Intent.EXTRA_STREAM, uri)
                    type = mimeType
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(
                    Intent.createChooser(shareIntent, "打开或分享文件")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } catch (e: Exception) {
            Log.e("WebDavVM", "打开文件失败", e)
            notifier.info("无法打开文件: ${e.message}")
        }
    }

    private fun buildBasicAuth(user: String, pass: String): String {
        val credentials = "$user:$pass"
        return "Basic ${Base64.encodeToString(credentials.toByteArray(), Base64.NO_WRAP)}"
    }

    // endregion
}
