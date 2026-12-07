package com.fluxplayer.app.feature.videopicker.yun139

import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.feature.videopicker.DownloadNotificationHelper
import com.fluxplayer.app.feature.videopicker.downloadCloudSelection
import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.common.CloudPlayHeaders
import com.fluxplayer.app.core.common.CloudPlaylistCache
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.FluxNotificationDelegate
import com.fluxplayer.app.core.common.PickerUtils
import com.fluxplayer.app.core.data.GlobalCookieJar
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.data.yun139.Yun139ApiClient
import com.fluxplayer.app.core.data.yun139.Yun139AuthProvider
import com.fluxplayer.app.core.data.yun139.Yun139FileItem
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.feature.videopicker.CloudDirectoryCache
import com.fluxplayer.app.feature.videopicker.DirectoryStackEntry
import com.fluxplayer.app.feature.videopicker.PickerRequestTracker
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Yun139Breadcrumb(val label: String, val fileId: String)

@HiltViewModel
class Yun139BrowserViewModel @Inject constructor(
    application: Application,
    private val preferencesRepository: PreferencesRepository,
    private val cloudUriResolver: CloudUriResolver,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val cloudDownloadRepository: CloudDownloadRepository,
) : androidx.lifecycle.AndroidViewModel(application) {

    private val pickerRequests = PickerRequestTracker()
    private var pickerLoadJob: kotlinx.coroutines.Job? = null

    // region ==================== 统一通知 ====================

    /** 通知事件委托 */
    val notifier = FluxNotificationDelegate(viewModelScope)

    /** 供 UI 层收集的通知事件流 */
    val messageEvents: SharedFlow<FluxMessageEvent> = notifier.events

    // endregion

    companion object {
        private const val TAG = "Yun139BrowserVM"
        private const val PREF_NAME = "yun139"
    }

    // region ==================== API Client ====================

    var apiClient = Yun139ApiClient().apply { configureSession(getApplication()) }
        private set

    // endregion

    // region ==================== 状态 ====================

    private val _uiState = MutableStateFlow(Yun139BrowserUiState())
    val uiState: StateFlow<Yun139BrowserUiState> = _uiState.asStateFlow()

    private val _navigationStack = MutableStateFlow(
        listOf(DirectoryStackEntry(fileId = "/", label = "根目录")),
    )
    val navigationStack: StateFlow<List<DirectoryStackEntry>> = _navigationStack.asStateFlow()

    private fun syncStackTop(transform: (DirectoryStackEntry) -> DirectoryStackEntry) {
        _navigationStack.update { stack ->
            if (stack.isEmpty()) return@update stack
            stack.toMutableList().apply { set(lastIndex, transform(get(lastIndex))) }
        }
    }

    private var loadSequence: Int = 0
    private var loadDirectoryJob: kotlinx.coroutines.Job? = null
    private var loadMoreJob: kotlinx.coroutines.Job? = null
    private var loadingMore: Boolean = false
    private val directoryCache = mutableMapOf<String, List<WebDavResource>>()
    private val directoryCursorCache = mutableMapOf<String, String>()
    private var downloadJob: Job? = null

    data class DownloadProgressData(
        val fileName: String = "",
        val progress: Float = 0f,
        val downloadedBytes: Long = 0,
        val totalBytes: Long = 0,
        val completedFilePath: String? = null,
    )

    private val _downloadProgress = MutableStateFlow<DownloadProgressData?>(null)
    val downloadProgress: StateFlow<DownloadProgressData?> = _downloadProgress.asStateFlow()

    // endregion

    // region ==================== 足迹 ====================

    private var accountRevisions = com.fluxplayer.app.core.data.cloud.CloudAccountStore.revisions.value

    init { observeHistory() }

    /** 列表直接观察每个视频的完整进度，返回播放器后自动刷新百分比。 */
    val playbackHistoryFlow = playbackHistoryRepository.getAllHistoryFlow()

    private fun observeHistory() {
        viewModelScope.launch {
            playbackHistoryRepository.getAllHistoryFlow().collect { history ->
                val latestPerDir = history
                    .filter { it.parentPath != null && com.fluxplayer.app.core.common.CloudAccountIdentity.isCurrentCloudUri(it.uriString) }
                    .groupBy { it.parentPath!! }
                    .mapValues { (_, list) -> list.maxByOrNull { it.lastPlayedTime }!! }
                    .values.flatMap { item ->
                        val uri = item.uriString
                        val parts = mutableListOf(uri)
                        if (uri.startsWith("cloud://")) {
                            val baseUri = uri.substringBefore("?")
                            if (baseUri != uri) parts.add(baseUri)
                        }
                        parts
                    }.toSet()
                _uiState.update { it.copy(playedUriStrings = latestPerDir) }
            }
        }
    }

    // endregion

    // region ==================== 登录 — autoLogin ====================

    init {
        try {
            autoLogin()
        } catch (e: Exception) {
            Log.e(TAG, "autoLogin failed in init", e)
        }
    }

    private fun autoLogin() {
        val prefs = getApplication<Application>().cloudPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val authorization = prefs.getSecret(PREF_NAME, "authorization").orEmpty()
        val phoneNumber = prefs.getSecret(PREF_NAME, "phoneNumber").orEmpty()
        val userDomainId = prefs.getSecret(PREF_NAME, "userDomainId").orEmpty()
        Yun139AuthProvider.cookie = prefs.getSecret(PREF_NAME, "cookies").orEmpty()
        val lastRefresh = prefs.getLong("lastRefresh", 0L)

        if (authorization.isBlank()) return

        // 直接设置 token 并加载目录，跳过前置验证（loadDirectory 内已处理认证失败）
        apiClient.setToken(authorization, phoneNumber, userDomainId)
        Yun139AuthProvider.authorization = authorization
        Yun139AuthProvider.isActive = true
        CloudPlayHeaders.registerSuffixFor("yun139", ".139.com") { Yun139AuthProvider.getPlayHeaders() }
        CloudPlayHeaders.registerSuffixFor("yun139", "cmecloud.cn") { Yun139AuthProvider.getPlayHeaders() }
        updateUiState { it.copy(isLoggedIn = true, isLoading = true) }
        syncStackTop { it.copy(isLoading = true, error = null) }
        // 从磁盘缓存预填根目录，加速子目录导航
        CloudDirectoryCache.get(getApplication(), "yun139", "/")?.let { directoryCache["/"] = it }
        loadDirectory("/")

        // 超过7天自动刷新token
        val sevenDays = 7L * 24 * 60 * 60 * 1000
        if (System.currentTimeMillis() - lastRefresh >= sevenDays) {
            viewModelScope.launch {
                try {
                    val refreshResult = apiClient.refreshToken()
                    if (refreshResult.isSuccess) Log.d(TAG, "移动登录状态续期完成")
                } catch (_: Exception) {}
            }
        }
    }

    // endregion

    // region ==================== 登录 — loginWithWeb ====================

    fun loginWithWeb(authorization: String, userDomainId: String) {
        Yun139AuthProvider.cookie = android.webkit.CookieManager.getInstance().getCookie("https://yun.139.com").orEmpty()
        try {
            // 解码 cookie 中的 authorization 并重新编码为 mobile:phone:authToken 格式
            val base64Part = authorization.removePrefix("Basic ").trim()
            val decoded = String(Base64.decode(base64Part, Base64.DEFAULT), Charsets.UTF_8)
            val phoneNumber = Regex("\\d{11}").find(decoded)?.value ?: ""
            val authToken = decoded.split(":").getOrNull(2) ?: decoded.split(":").last()
            val tokenValue = "Basic " + Base64.encodeToString(
                "mobile:$phoneNumber:$authToken".toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP,
            )

            com.fluxplayer.app.core.data.security.CloudSessionFence.advance("yun139")
            apiClient.setToken(tokenValue, phoneNumber, userDomainId)
            Yun139AuthProvider.authorization = tokenValue
            Yun139AuthProvider.isActive = true
            CloudPlayHeaders.registerSuffixFor("yun139", ".139.com") { Yun139AuthProvider.getPlayHeaders() }
            CloudPlayHeaders.registerSuffixFor("yun139", "cmecloud.cn") { Yun139AuthProvider.getPlayHeaders() }

            val prefs = getApplication<Application>().cloudPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putSecret(PREF_NAME, "authorization", tokenValue)
                .putSecret(PREF_NAME, "phoneNumber", phoneNumber)
                .putSecret(PREF_NAME, "userDomainId", userDomainId)
                .putSecret(PREF_NAME, "cookies", Yun139AuthProvider.cookie)
                .putLong("lastRefresh", System.currentTimeMillis())
                .apply()

            updateUiState { it.copy(isLoggedIn = true) }
            loadDirectory("/")
        } catch (e: Exception) {
            Log.e(TAG, "loginWithWeb failed", e)
            updateUiState { it.copy(error = "登录信息解析失败: ${e.message}") }
        }
    }

    // endregion

    // region ==================== 登出 ====================

    fun reloadAccount() {
        val provider = "yun139"
        val latest = com.fluxplayer.app.core.data.cloud.CloudAccountStore.revisions.value
        if ((latest[provider] ?: 0L) == (accountRevisions[provider] ?: 0L)) return
        accountRevisions = latest
        viewModelScope.coroutineContext[kotlinx.coroutines.Job]?.children?.filter { it !== downloadJob }?.forEach { it.cancel() }
        resetAccount(true)
        apiClient = Yun139ApiClient().apply { configureSession(getApplication()) }
        if (!com.fluxplayer.app.core.data.cloud.CloudAccountStore.consumeLogin(provider)) autoLogin()
        observeHistory()
        observeAccountChanges()
    }

    fun logout() = resetAccount(false)

    private fun resetAccount(keepCredentials: Boolean) {
        dismissPicker()
        if (!keepCredentials) apiClient.logout()
        // 内存中的 Cookie 也要清掉，否则后续请求仍会带上旧账号的会话头
        if (!keepCredentials) Yun139AuthProvider.clear()

        // 清除 OkHttp GlobalCookieJar 中旧账号的 Cookie
        if (!keepCredentials) GlobalCookieJar.clearHost("yun.139.com")
        if (!keepCredentials) GlobalCookieJar.clearHost("api.139.com")

        directoryCache.clear()
        directoryCursorCache.clear()
        CloudDirectoryCache.clear(getApplication(), "yun139")
        val prefs = getApplication<Application>().cloudPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (!keepCredentials) prefs.edit().clear().apply()
        // 清除 WebView 痕迹
        try {
            val cookieManager = android.webkit.CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {}
        _uiState.value = Yun139BrowserUiState()
        _navigationStack.value = listOf(DirectoryStackEntry(fileId = "/", label = "根目录"))
    }

    // endregion

    // region ==================== 目录加载 ====================

    fun loadDirectory(parentFileId: String) {
        loadDirectoryJob?.cancel()
        loadMoreJob?.cancel()
        loadingMore = false
        loadSequence++
        val seq = loadSequence
        updateUiState { it.copy(isLoading = true, error = null, currentFolderId = parentFileId) }
        syncStackTop { it.copy(isLoading = true, error = null) }

        loadDirectoryJob = viewModelScope.launch {
            val result = apiClient.listFiles(
                parentFileId,
                orderBy = _uiState.value.orderBy,
                orderDirection = _uiState.value.orderDirection,
            )
            if (seq != loadSequence) return@launch

            result.fold(
                onSuccess = { listResult ->
                    // 缓存文件元数据到 CloudPlaylistCache，供播放器显示标题
                    val currentFileId = _navigationStack.value.lastOrNull()?.fileId ?: "/"
                    val fullPathLabel = _navigationStack.value.joinToString("/") { "${it.label}|${it.fileId}" }
                    listResult.items.forEach { file ->
                        if (file.isVideo) {
                            CloudPlaylistCache.putFileMetadata(
                                "yun139", file.fileId,
                                CloudPlaylistCache.FileMetadata(
                                    fileName = file.fileName,
                                    parentPath = "$currentFileId|$fullPathLabel",
                                ),
                            )
                        }
                    }
                    val resources = listResult.items.map { fileToResource(it) }
                    directoryCache[parentFileId] = resources
                    CloudDirectoryCache.put(getApplication(), "yun139", parentFileId, resources)
                    val nextCursor = listResult.nextMarker.ifBlank { null }.takeIf { it != "null" }
                    // 游标非空即还有下一页，不能按本页是否满 100 条截断
                    val hasMore = nextCursor != null && listResult.items.isNotEmpty()
                    if (hasMore && nextCursor != null) {
                        directoryCursorCache[parentFileId] = nextCursor
                    } else {
                        directoryCursorCache.remove(parentFileId)
                    }
                    updateUiState {
                        it.copy(
                            items = resources,
                            isLoading = false,
                            hasMore = hasMore,
                            nextPageCursor = if (hasMore) nextCursor else null,
                        )
                    }
                    syncStackTop { it.copy(items = resources, isLoading = false, error = null) }
                },
                onFailure = { e ->
                    Log.e(TAG, "loadDirectory failed for $parentFileId", e)
                    val msg = e.message ?: "未知错误"
                    val friendly = when {
                        msg.contains("<!DOCTYPE", ignoreCase = true) ||
                            msg.contains("cannot be converted to JSONObject", ignoreCase = true) ->
                            "认证失败，请使用正确的 Authorization Token 登录"
                        msg.contains("require login", ignoreCase = true) ||
                            msg.contains("token", ignoreCase = true) ||
                            msg.contains("401") -> "登录已过期，请重新登录"
                        msg.contains("timeout", ignoreCase = true) ||
                            msg.contains("Timeout", ignoreCase = true) ||
                            msg.contains("timed out", ignoreCase = true) ->
                            "请求超时，请重试"
                        else -> "加载失败: ${msg.take(100)}"
                    }
                    updateUiState { it.copy(error = friendly, isLoading = false) }
                    syncStackTop { it.copy(error = friendly, isLoading = false) }
                },
            )
        }
    }

    // endregion

    // region ==================== 缓存加载 ====================

    private fun loadDirectoryCached(fileId: String) {
        val cached = directoryCache[fileId]
        if (cached != null) {
            loadMoreJob?.cancel()
            loadingMore = false
            val cursor = directoryCursorCache[fileId]
            updateUiState {
                it.copy(
                    items = cached,
                    currentFolderId = fileId,
                    isLoading = false,
                    isLoadingMore = false,
                    error = null,
                    hasMore = cursor != null,
                    nextPageCursor = cursor,
                )
            }
            syncStackTop { it.copy(items = cached, isLoading = false, error = null) }
        } else {
            updateUiState { it.copy(items = emptyList(), currentFolderId = fileId) }
            syncStackTop { it.copy(items = emptyList(), isLoading = true, error = null) }
            loadDirectory(fileId)
        }
    }

    // endregion

    // region ==================== 加载更多 ====================

    fun loadMore() {
        val state = _uiState.value
        if (!state.hasMore || loadingMore || state.isLoading) return
        val cursor = state.nextPageCursor
        if (cursor.isNullOrBlank()) return
        loadingMore = true
        updateUiState { it.copy(isLoadingMore = true) }

        loadMoreJob = viewModelScope.launch {
            try {
                val result = apiClient.listFiles(
                    state.currentFolderId, pageCursor = cursor,
                    orderBy = state.orderBy, orderDirection = state.orderDirection,
                )
                result.fold(
                    onSuccess = { listResult ->
                        val newItems = listResult.items.map { fileToResource(it) }
                        val existingPaths = _uiState.value.items.map { it.path }.toSet()
                        val filtered = newItems.filter { it.path !in existingPaths }
                        if (filtered.isEmpty()) {
                            updateUiState { it.copy(isLoadingMore = false, hasMore = false, nextPageCursor = null) }
                            directoryCursorCache.remove(state.currentFolderId)
                            return@fold
                        }
                        val allItems = _uiState.value.items + filtered
                        val nextCursor = listResult.nextMarker.ifBlank { null }.takeIf { it != "null" }
                        val hasMore = nextCursor != null && listResult.items.isNotEmpty()
                        directoryCache[state.currentFolderId] = allItems
                        if (hasMore && nextCursor != null) {
                            directoryCursorCache[state.currentFolderId] = nextCursor
                        } else {
                            directoryCursorCache.remove(state.currentFolderId)
                        }
                        updateUiState {
                            it.copy(
                                items = allItems, isLoadingMore = false,
                                hasMore = hasMore,
                                nextPageCursor = if (hasMore) nextCursor else null,
                            )
                        }
                        syncStackTop { it.copy(items = allItems, isLoading = false, error = null) }
                    },
                    onFailure = { e ->
                        if (e !is kotlinx.coroutines.CancellationException) {
                            updateUiState { it.copy(isLoadingMore = false, error = "加载更多失败: ${e.message}") }
                        }
                    },
                )
            } finally {
                loadingMore = false
                updateUiState { it.copy(isLoadingMore = false) }
            }
        }
    }

    // endregion

    // region ==================== 导航 ====================

    fun navigateToDir(index: Int) {
        val state = _uiState.value
        val item = state.items.getOrNull(index) ?: return
        if (!item.isDirectory) return
        val parentKey = state.breadcrumbs.joinToString("/") { it.label }
        updateUiState {
            it.copy(
                breadcrumbs = state.breadcrumbs + Yun139Breadcrumb(item.name, item.path),
                scrollTargetIndex = index,
                scrollTargetParentKey = parentKey,
            )
        }
        _navigationStack.update { it + DirectoryStackEntry(fileId = item.path, label = item.name) }
        loadDirectoryCached(item.path)
    }

    fun clearScrollTarget() {
        updateUiState { it.copy(scrollTargetIndex = -1) }
    }

    fun navigateUp() {
        val breadcrumbs = _uiState.value.breadcrumbs
        if (breadcrumbs.size <= 1) return
        val target = breadcrumbs[breadcrumbs.size - 2]
        updateUiState { it.copy(breadcrumbs = breadcrumbs.dropLast(1)) }
        _navigationStack.update { if (it.size > 1) it.dropLast(1) else it }
        loadDirectoryCached(target.fileId)
    }

    fun navigateToBreadcrumb(index: Int) {
        val breadcrumbs = _uiState.value.breadcrumbs
        if (index >= breadcrumbs.size) return
        val target = breadcrumbs[index]
        if (target.fileId.isEmpty()) return
        updateUiState { it.copy(breadcrumbs = breadcrumbs.subList(0, index + 1)) }
        _navigationStack.update { it.take(index + 1) }
        loadDirectoryCached(target.fileId)
    }

    fun jumpToFolder(fileId: String, label: String) {
        val segments = label.split("/").filter { it.isNotBlank() }
        val pathCrumbs = segments.map { seg ->
            val parts = seg.split("|", limit = 2)
            Yun139Breadcrumb(parts[0], if (parts.size > 1) parts[1] else "")
        }
        if (pathCrumbs.isEmpty()) return
        updateUiState { it.copy(breadcrumbs = pathCrumbs) }
        _navigationStack.value = pathCrumbs.map { DirectoryStackEntry(fileId = it.fileId, label = it.label) }
        loadDirectoryCached(fileId)
    }

    // endregion

    // region ==================== 排序 ====================

    fun setSort(orderBy: String, orderDirection: String = "ASC") {
        updateUiState { it.copy(orderBy = orderBy, orderDirection = orderDirection) }
        loadDirectory(_uiState.value.currentFolderId)
    }

    // endregion

    // region ==================== 刷新 ====================

    fun refresh() {
        loadDirectory(_uiState.value.currentFolderId)
    }

    // endregion

    // region ==================== CRUD ====================

    fun createDirectory(name: String) {
        viewModelScope.launch {
            val state = _uiState.value
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.createFolder(state.currentFolderId, name)
            result.fold(
                onSuccess = {
                    notifier.success("文件夹创建成功")
                    refresh()
                },
                onFailure = { e ->
                    notifier.error("创建失败: ${e.message}")
                    updateUiState { it.copy(isLoading = false) }
                },
            )
        }
    }

    fun deleteItem(index: Int) {
        val item = _uiState.value.items.getOrNull(index) ?: return
        viewModelScope.launch {
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.deleteFiles(listOf(item.path))
            result.fold(
                onSuccess = {
                    notifier.success("删除成功")
                    refresh()
                },
                onFailure = { e ->
                    notifier.error("删除失败: ${e.message}")
                    updateUiState { it.copy(isLoading = false) }
                },
            )
        }
    }

    fun renameItem(index: Int, newName: String) {
        val item = _uiState.value.items.getOrNull(index) ?: return
        viewModelScope.launch {
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.renameFile(item.path, newName)
            result.fold(
                onSuccess = {
                    notifier.success("重命名成功")
                    refresh()
                },
                onFailure = { e ->
                    notifier.error("重命名失败: ${e.message}")
                    updateUiState { it.copy(isLoading = false) }
                },
            )
        }
    }

    // endregion

    // region ==================== 移动 / 复制 ====================

    fun startMove(index: Int) {
        dismissPicker()
        val item = _uiState.value.items.getOrNull(index) ?: return
        updateUiState { it.copy(pendingAction = "move", moveFileId = item.path) }
    }

    fun dismissPicker() {
        pickerRequests.invalidate()
        pickerLoadJob?.cancel()
        updateUiState {
            it.copy(
                pendingAction = null,
                moveFileId = null,
                pickerFolders = emptyList(),
                pickerIsLoading = false,
            )
        }
    }

    fun loadFoldersForPicker(folderId: String) {
        pickerLoadJob?.cancel()
        val ticket = pickerRequests.begin()
        pickerLoadJob = viewModelScope.launch {
            val state = _uiState.value
            updateUiState { it.copy(pickerIsLoading = true) }
            val actualFolderId = folderId.ifEmpty { "/" }
            val result = apiClient.listFiles(actualFolderId)
            if (!pickerRequests.isCurrent(ticket)) return@launch
            result.fold(
                onSuccess = { listResult ->
                    val folders = listResult.items
                        .filter { it.isDir && it.fileId != state.moveFileId }
                        .map { fileToResource(it) }
                    updateUiState { it.copy(pickerFolders = folders, pickerIsLoading = false) }
                },
                onFailure = { e ->
                    updateUiState { it.copy(pickerFolders = emptyList(), pickerIsLoading = false) }
                    notifier.error("加载文件夹失败: ${e.message}")
                },
            )
        }
    }

    fun createFolderInPicker(parentFolderId: String, name: String) {
        pickerLoadJob?.cancel()
        val ticket = pickerRequests.begin()
        viewModelScope.launch {
            if (!pickerRequests.isCurrent(ticket)) return@launch
            updateUiState { it.copy(pickerIsLoading = true) }
            val actualParentId = parentFolderId.ifEmpty { "/" }
            val result = pickerRequests.awaitCurrent(ticket) {
                apiClient.createFolder(actualParentId, name)
            } ?: return@launch
            result.fold(
                onSuccess = {
                    notifier.success("文件夹创建成功")
                    loadFoldersForPicker(parentFolderId)
                },
                onFailure = { e ->
                    notifier.error("创建失败: ${e.message}")
                    updateUiState { it.copy(pickerIsLoading = false) }
                },
            )
        }
    }

    fun moveTo(targetFolderId: String) {
        val fileId = _uiState.value.moveFileId ?: return
        val actualTargetId = targetFolderId.ifEmpty { "/" }
        viewModelScope.launch {
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.moveFiles(listOf(fileId), actualTargetId)
            result.fold(
                onSuccess = {
                    notifier.success("移动成功")
                    dismissPicker()
                    refresh()
                },
                onFailure = { e ->
                    notifier.error("移动失败: ${e.message}")
                    updateUiState { it.copy(isLoading = false) }
                },
            )
        }
    }

    // endregion

    // region ==================== 视频播放 ====================

    suspend fun resolveVideoUri(item: WebDavResource): android.net.Uri? {
        return cloudUriResolver.resolve(CloudUriScheme.buildCloudUri("yun139", item.path))
    }

    suspend fun resolveImageUrl(item: WebDavResource): Pair<String, Map<String, String>>? {
        val url = apiClient.getDownloadUrl(item.path, item.name).getOrNull() ?: return null
        return url to Yun139AuthProvider.getPlayHeaders()
    }

    // endregion

    // region ==================== 下载 ====================

    fun downloadCloudFiles(features: CloudProviderFeatures, files: List<CloudRemoteFile>) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch(CloudAccountIdentity.bindings.asContextElement(mapOf(features.provider to features.accountId))) {
            cloudDownloadRepository.downloadCloudSelection(
                appContext = getApplication(),
                features = features,
                files = files,
                headers = { Yun139AuthProvider.getDownloadHeaders() },
                onProgress = { name, fraction, downloaded, total, path ->
                    _downloadProgress.value = DownloadProgressData(name, fraction, downloaded, total, path)
                },
                onFailure = { notifier.error(it) },
                onStart = { notifier.info(it) },
            )
        }
    }

    fun downloadFile(index: Int) {
        val res = _uiState.value.items.getOrNull(index) ?: return

        val appContext = getApplication<Application>()
        val downloadOwner = com.fluxplayer.app.core.common.CloudAccountIdentity.active("yun139")
        val downloadClient = apiClient
        downloadJob?.cancel()
        val notificationId = DownloadNotificationHelper.nextNotificationId()
        notifier.info(DownloadNotificationHelper.buildStartMessage(res.name))
        downloadJob = viewModelScope.launch(com.fluxplayer.app.core.common.CloudAccountIdentity.bindings.asContextElement(mapOf("yun139" to downloadOwner))) {
            val downloadContext = kotlinx.coroutines.currentCoroutineContext()
            try {
                val urlResult = downloadClient.getDownloadUrl(res.path, res.name)
                urlResult.fold(
                    onSuccess = { url ->
                        downloadContext.ensureActive()
                        _downloadProgress.value = DownloadProgressData(fileName = res.name, progress = 0f)
                        DownloadNotificationHelper.showProgress(
                            context = appContext,
                            notificationId = notificationId,
                            fileName = res.name,
                            downloadedBytes = 0L,
                            totalBytes = 0L,
                        )

                        val completed = cloudDownloadRepository.download(
                            url = url,
                            fileName = res.name,
                            headers = Yun139AuthProvider.getDownloadHeaders(),
                            provider = "yun139",
                            onProgress = { event ->
                                downloadContext.ensureActive()
                                _downloadProgress.value = DownloadProgressData(
                                    fileName = event.fileName, progress = event.progress,
                                    downloadedBytes = event.downloadedBytes, totalBytes = event.totalBytes,
                                )
                                DownloadNotificationHelper.showProgress(
                                    context = appContext,
                                    notificationId = notificationId,
                                    fileName = event.fileName,
                                    downloadedBytes = event.downloadedBytes,
                                    totalBytes = event.totalBytes,
                                )
                            },
                        )
                        downloadContext.ensureActive()
                        _downloadProgress.value = DownloadProgressData(
                            fileName = completed.fileName, progress = 1f,
                            downloadedBytes = completed.size, totalBytes = completed.size,
                            completedFilePath = completed.filePath,
                        )
                        DownloadNotificationHelper.showCompleted(
                            context = appContext,
                            notificationId = notificationId,
                            filePath = completed.filePath,
                            fileName = completed.fileName,
                        )
                        downloadContext.ensureActive()
                        notifier.success("下载完成: ${completed.fileName}")
                    },
                    onFailure = { e ->
                        DownloadNotificationHelper.showFailed(appContext, notificationId, res.name, e.message)
                        downloadContext.ensureActive()
                        notifier.error("获取下载链接失败: ${e.message}")
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                DownloadNotificationHelper.cancel(appContext, notificationId)
                throw e
            } catch (e: Exception) {
                DownloadNotificationHelper.showFailed(appContext, notificationId, res.name, e.message)
                downloadContext.ensureActive()
                notifier.error("下载失败: ${e.message}")
                downloadContext.ensureActive()
                _downloadProgress.value = null
            }
        }
    }

    fun dismissDownloadProgress() {
        _downloadProgress.value = null
        downloadJob?.cancel()
    }

    fun openDownloadedFile(filePath: String) {
        val context = getApplication<Application>()
        val file = File(filePath)
        if (!file.exists()) {
            notifier.info("文件不存在")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uri)
                type = PickerUtils.getMimeType(filePath)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "分享文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.e("Yun139VM", "分享文件失败", e)
            notifier.info("无法打开文件: ${e.message}")
        }
    }

    // endregion

    // region ==================== 工具方法 ====================

    private fun updateUiState(transform: (Yun139BrowserUiState) -> Yun139BrowserUiState) {
        while (true) {
            val current = _uiState.value
            val next = transform(current)
            if (_uiState.compareAndSet(current, next)) break
        }
    }

    private fun fileToResource(file: Yun139FileItem): WebDavResource {
        return WebDavResource(
            path = file.fileId, name = file.fileName,
            isDirectory = file.isDir, size = file.fileSize,
            lastModified = file.lastOpTime.ifEmpty { file.createDate },
            thumbnailUrl = file.thumbnailUrl,
            folderSize = if (file.isDir) file.fileSize else 0,
            category = file.contentType,
            createdAt = file.createDate.ifEmpty { file.lastOpTime },
        )
    }

    // endregion
    // 账号在设置恢复或隐藏标签页期间变化时，也要刷新存活的浏览器实例。
    private fun observeAccountChanges() {
        viewModelScope.launch {
            com.fluxplayer.app.core.data.cloud.CloudAccountStore.revisions.collect { latest ->
                val provider = "yun139"
                if ((latest[provider] ?: 0L) != (accountRevisions[provider] ?: 0L)) reloadAccount()
            }
        }
    }

    init { observeAccountChanges() }

}
