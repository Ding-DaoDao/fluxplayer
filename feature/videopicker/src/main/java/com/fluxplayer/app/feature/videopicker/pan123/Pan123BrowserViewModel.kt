package com.fluxplayer.app.feature.videopicker.pan123

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.common.CloudPlayHeaders
import com.fluxplayer.app.core.common.CloudPlaylistCache
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.FluxNotificationDelegate
import com.fluxplayer.app.core.common.PickerUtils
import com.fluxplayer.app.core.data.GlobalCookieJar
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.pan123.Pan123AuthProvider
import com.fluxplayer.app.core.data.pan123.Pan123Config
import com.fluxplayer.app.core.data.pan123.Pan123DeviceIdentity
import com.fluxplayer.app.core.data.pan123.Pan123FileItem
import com.fluxplayer.app.core.data.pan123.Pan123LoginOutcome
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.data.security.CloudTokenExpiry
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.feature.videopicker.CloudDirectoryCache
import com.fluxplayer.app.feature.videopicker.DirectoryStackEntry
import com.fluxplayer.app.feature.videopicker.DownloadNotificationHelper
import com.fluxplayer.app.feature.videopicker.PickerRequestTracker
import com.fluxplayer.app.feature.videopicker.downloadCloudSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Pan123Breadcrumb(val label: String, val fileId: String)

@HiltViewModel
class Pan123BrowserViewModel @Inject constructor(
    application: Application,
    private val preferencesRepository: PreferencesRepository,
    private val cloudUriResolver: CloudUriResolver,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val cloudDownloadRepository: CloudDownloadRepository,
) : AndroidViewModel(application) {

    private val pickerRequests = PickerRequestTracker()
    private var pickerLoadJob: Job? = null

    val notifier = FluxNotificationDelegate(viewModelScope)
    val messageEvents: SharedFlow<FluxMessageEvent> = notifier.events

    companion object {
        private const val TAG = "Pan123BrowserVM"
        private const val PREF_NAME = "pan123"
    }

    var apiClient = Pan123ApiClient().apply { configureSession(application) }
        private set
    private var cachedFileItems: List<Pan123FileItem> = emptyList()

    private val _uiState = MutableStateFlow(Pan123BrowserUiState())
    val uiState: StateFlow<Pan123BrowserUiState> = _uiState.asStateFlow()

    private val _navigationStack = MutableStateFlow(
        listOf(DirectoryStackEntry(fileId = "0", label = "根目录")),
    )
    val navigationStack: StateFlow<List<DirectoryStackEntry>> = _navigationStack.asStateFlow()

    private fun syncStackTop(transform: (DirectoryStackEntry) -> DirectoryStackEntry) {
        _navigationStack.update { stack ->
            if (stack.isEmpty()) return@update stack
            stack.toMutableList().apply { set(lastIndex, transform(get(lastIndex))) }
        }
    }

    private fun prefs() = getApplication<Application>().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private var loadSequence: Int = 0
    private var loadDirectoryJob: Job? = null
    private var loadMoreJob: Job? = null
    private var loadingMore: Boolean = false
    private val directoryCache = mutableMapOf<String, List<WebDavResource>>()
    private val directoryPaginationCache = mutableMapOf<String, Pair<String?, Boolean>>()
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

    val playbackHistoryFlow = playbackHistoryRepository.getAllHistoryFlow()

    init {
        observeHistory()
        autoLogin()
    }

    private fun observeHistory() {
        viewModelScope.launch {
            playbackHistoryRepository.getAllHistoryFlow().collect { history ->
                val latestPerDir = history
                    .filter { it.parentPath != null }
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

    // region ==================== 登录与风控短信验证 ====================

    private fun activatePlayHeaders(token: String) {
        val bearer = "Bearer ${token.removePrefix("Bearer ")}"
        apiClient.setToken(bearer)
        Pan123AuthProvider.authorization = bearer
        Pan123AuthProvider.referer = Pan123Config.MEDIA_REFERER
        Pan123AuthProvider.userAgent = Pan123DeviceIdentity.userAgent
        Pan123AuthProvider.isActive = true
        CloudPlayHeaders.registerSuffixFor("pan123", ".123pan.cn") { Pan123AuthProvider.getPlayHeaders() }
        CloudPlayHeaders.registerSuffixFor("pan123", ".123pan.com") { Pan123AuthProvider.getPlayHeaders() }
        CloudPlayHeaders.registerSuffixFor("pan123", ".123295.com") { Pan123AuthProvider.getPlayHeaders() }
        CloudPlayHeaders.registerSuffixFor("pan123", "cjjd19.com") { Pan123AuthProvider.getPlayHeaders() }
    }

    private fun autoLogin() {
        val p = prefs()
        val passport = p.getSecret(PREF_NAME, "passport").orEmpty()
        val password = p.getSecret(PREF_NAME, "password").orEmpty()
        val token = p.getSecret(PREF_NAME, "token").orEmpty()
        val expireTime = p.getLong("refresh_token_expire_time", 0L)
        val now = System.currentTimeMillis() / 1000
        val automaticLoginAllowed = !p.getBoolean("auto_login_blocked", false)

        if (token.isNotBlank()) {
            if (automaticLoginAllowed && expireTime > 0 && now >= expireTime - 60 && passport.isNotBlank() && password.isNotBlank()) {
                login(passport, password, isAutoLogin = true)
                return
            }
            activatePlayHeaders(token)
            updateUiState { it.copy(isLoggedIn = true, isLoading = true, initializing = false) }
            syncStackTop { it.copy(isLoading = true, error = null) }
            CloudDirectoryCache.get(getApplication(), "pan123", "0")?.let { directoryCache["0"] = it }
            viewModelScope.launch {
                runCatching { loadDirectory("0") }
            }
            return
        }

        if (automaticLoginAllowed && passport.isNotBlank() && password.isNotBlank()) {
            login(passport, password, isAutoLogin = true)
        } else {
            updateUiState { it.copy(initializing = false) }
        }
    }

    fun login(passport: String, password: String, isAutoLogin: Boolean = false) {
        updateUiState { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            when (val outcome = apiClient.loginOutcome(passport, password)) {
                is Pan123LoginOutcome.Ok -> {
                    val info = apiClient.getUserInfo(allowSessionRefresh = false).getOrNull()
                    prefs().edit()
                        .putSecret(PREF_NAME, "passport", passport.trim())
                        .putSecret(PREF_NAME, "password", password)
                        .putSecret(PREF_NAME, "token", outcome.result.token)
                        .putSecret(PREF_NAME, "user_id", (info?.uid ?: 0L).toString())
                        .putBoolean("auto_login_blocked", false)
                        .putLong("refresh_token_expire_time", outcome.result.refreshTokenExpireTime)
                        .apply()
                    activatePlayHeaders(outcome.result.token)
                    updateUiState {
                        it.copy(
                            isLoading = false,
                            initializing = false,
                            isLoggedIn = true,
                            userInfo = info ?: it.userInfo,
                            verifyPassport = null,
                        )
                    }
                    loadDirectory("0")
                }
                is Pan123LoginOutcome.NeedVerify -> {
                    if (isAutoLogin) prefs().edit().putBoolean("auto_login_blocked", true).apply()
                    updateUiState {
                        it.copy(
                            isLoading = false,
                            initializing = false,
                            verifyPassport = outcome.passport,
                            error = null,
                        )
                    }
                }
                is Pan123LoginOutcome.Failure -> {
                    if (isAutoLogin) prefs().edit().putBoolean("auto_login_blocked", true).apply()
                    updateUiState {
                        it.copy(
                            isLoading = false,
                            initializing = false,
                            error = "登录失败: ${outcome.message}",
                        )
                    }
                }
            }
        }
    }

    suspend fun sendLoginSmsCode(passport: String, captcha: String) {
        apiClient.sendLoginSmsCode(passport, captcha)
    }

    suspend fun verifyLoginWithSms(passport: String, vCode: String) {
        apiClient.checkLoginSmsCode(passport, vCode)
        when (val outcome = apiClient.loginWithVCode(passport, vCode)) {
            is Pan123LoginOutcome.Ok -> {
                val info = apiClient.getUserInfo(allowSessionRefresh = false).getOrNull()
                prefs().edit()
                    .putSecret(PREF_NAME, "passport", passport.trim())
                    .putSecret(PREF_NAME, "token", outcome.result.token)
                    .putSecret(PREF_NAME, "user_id", (info?.uid ?: 0L).toString())
                    .putBoolean("auto_login_blocked", false)
                    .putLong("refresh_token_expire_time", outcome.result.refreshTokenExpireTime)
                    .apply()
                activatePlayHeaders(outcome.result.token)
                updateUiState {
                    it.copy(
                        isLoading = false,
                        initializing = false,
                        isLoggedIn = true,
                        verifyPassport = null,
                        userInfo = info ?: it.userInfo,
                        error = null,
                    )
                }
                loadDirectory("0")
            }
            is Pan123LoginOutcome.NeedVerify -> error("安全验证未通过，请重新获取验证码")
            is Pan123LoginOutcome.Failure -> error(outcome.message)
        }
    }

    fun dismissLoginVerify() {
        updateUiState { it.copy(verifyPassport = null) }
    }

    fun loginWithToken(token: String) {
        val trimmed = token.trim()
        val raw = trimmed.removePrefix("Bearer ").trim()
        if (raw.isBlank()) {
            notifier.error("请输入有效的 Token")
            return
        }
        val bearer = "Bearer $raw"
        val candidate = Pan123ApiClient().apply { configureSession(getApplication()) }
        updateUiState { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val result = candidate.verifyImportedToken(bearer)
            result.fold(
                onSuccess = { identity ->
                    prefs().edit()
                        .remove("passport")
                        .remove("password")
                        .putSecret(PREF_NAME, "token", raw)
                        .putSecret(PREF_NAME, "user_id", identity.uid.toString())
                        .putBoolean("auto_login_blocked", false)
                        .putLong("refresh_token_expire_time", CloudTokenExpiry.fromToken(raw) / 1000)
                        .apply()
                    apiClient = candidate
                    activatePlayHeaders(raw)
                    updateUiState {
                        it.copy(
                            isLoggedIn = true,
                            isLoading = false,
                            initializing = false,
                            userInfo = identity,
                        )
                    }
                    loadDirectory("0")
                },
                onFailure = { error ->
                    updateUiState { it.copy(isLoading = false, initializing = false, error = error.message) }
                },
            )
        }
    }

    fun logout() {
        dismissPicker()
        loadDirectoryJob?.cancel()
        loadMoreJob?.cancel()
        loadSequence++
        loadingMore = false
        Pan123AuthProvider.clear()
        GlobalCookieJar.clearHost("api.123278.com")
        GlobalCookieJar.clearHost("yun.123pan.com")
        GlobalCookieJar.clearHost("yun.123pan.cn")
        apiClient.setToken("")
        prefs().edit().clear().apply()
        directoryCache.clear()
        directoryPaginationCache.clear()
        CloudDirectoryCache.clear(getApplication(), "pan123")
        _uiState.value = Pan123BrowserUiState(initializing = false)
        _navigationStack.value = listOf(DirectoryStackEntry(fileId = "0", label = "根目录"))
    }

    fun savedPassport(): String =
        _uiState.value.userInfo?.passport?.takeIf { it.isNotBlank() }
            ?: prefs().getSecret(PREF_NAME, "passport").orEmpty()

    // endregion

    // region ==================== 目录加载 ====================

    fun loadDirectory(parentFileId: String) {
        loadDirectoryJob?.cancel()
        loadMoreJob?.cancel()
        loadingMore = false
        loadSequence++
        val seq = loadSequence
        updateUiState { it.copy(isLoading = true, isLoadingMore = false, error = null, currentFileId = parentFileId) }
        syncStackTop { it.copy(isLoading = true, error = null) }

        loadDirectoryJob = viewModelScope.launch {
            val result = apiClient.listFiles(
                parentFileId,
                page = 1,
                orderBy = _uiState.value.orderBy,
                orderDirection = _uiState.value.orderDirection,
            )
            if (seq != loadSequence) return@launch

            result.fold(
                onSuccess = { listResult ->
                    cachedFileItems = listResult.items
                    val currentFileId = _navigationStack.value.lastOrNull()?.fileId ?: "0"
                    val fullPathLabel = _navigationStack.value.joinToString("/") { "${it.label}|${it.fileId}" }
                    listResult.items.forEach { file ->
                        if (file.isVideo) {
                            CloudPlaylistCache.putFileMetadata(
                                "pan123",
                                file.fileId,
                                CloudPlaylistCache.FileMetadata(
                                    fileName = file.fileName,
                                    etag = file.etag,
                                    size = file.size,
                                    s3keyFlag = file.s3keyFlag,
                                    downloadUrl = file.downloadUrl,
                                    parentPath = "$currentFileId|$fullPathLabel",
                                ),
                            )
                        }
                    }
                    val resources = listResult.items.map { fileToResource(it) }
                    directoryCache[parentFileId] = resources
                    CloudDirectoryCache.put(getApplication(), "pan123", parentFileId, resources)
                    val hasMore = listResult.hasMore
                    directoryPaginationCache[parentFileId] = listResult.nextCursor to hasMore
                    updateUiState {
                        it.copy(
                            items = resources,
                            isLoading = false,
                            hasMore = hasMore,
                            currentPage = 1,
                        )
                    }
                    syncStackTop { it.copy(items = resources, isLoading = false, error = null) }
                },
                onFailure = { e ->
                    val msg = e.message ?: "未知错误"
                    val friendly = when {
                        msg.contains("require login", ignoreCase = true) ||
                            msg.contains("token", ignoreCase = true) ||
                            msg.contains("401") -> "登录已过期，请重新登录"
                        else -> "加载失败: $msg"
                    }
                    updateUiState { it.copy(error = friendly, isLoading = false) }
                    syncStackTop { it.copy(error = friendly, isLoading = false) }
                },
            )
        }
    }

    private fun loadDirectoryCached(fileId: String) {
        val cached = directoryCache[fileId]
        if (cached != null) {
            loadDirectoryJob?.cancel()
            loadMoreJob?.cancel()
            loadingMore = false
            loadSequence++
            val pagination = directoryPaginationCache[fileId]
            updateUiState {
                it.copy(
                    items = cached,
                    currentFileId = fileId,
                    isLoading = false,
                    isLoadingMore = false,
                    error = null,
                    hasMore = pagination?.second ?: false,
                    currentPage = maxOf(1, (cached.size + 99) / 100),
                )
            }
            syncStackTop { it.copy(items = cached, isLoading = false, error = null) }
            if (pagination == null) {
                loadDirectory(fileId)
            }
        } else {
            updateUiState { it.copy(items = emptyList(), currentFileId = fileId) }
            syncStackTop { it.copy(items = emptyList(), isLoading = true, error = null) }
            loadDirectory(fileId)
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (!state.hasMore || loadingMore || state.isLoading) return
        val paginationKey = state.currentFileId
        val cursor = directoryPaginationCache[paginationKey]?.first
        val nextPage = state.currentPage + 1
        val seq = loadSequence
        loadingMore = true
        updateUiState { it.copy(isLoadingMore = true, error = null) }
        syncStackTop { it.copy(error = null) }

        loadMoreJob = viewModelScope.launch {
            try {
                val result = apiClient.listFiles(
                    parentFileId = state.currentFileId,
                    page = nextPage,
                    orderBy = state.orderBy,
                    orderDirection = state.orderDirection,
                    next = cursor,
                )
                if (seq != loadSequence) return@launch
                result.fold(
                    onSuccess = { listResult ->
                        cachedFileItems = cachedFileItems + listResult.items
                        val currentFileId = _navigationStack.value.lastOrNull()?.fileId ?: "0"
                        val fullPathLabel = _navigationStack.value.joinToString("/") { "${it.label}|${it.fileId}" }
                        listResult.items.forEach { file ->
                            if (file.isVideo) {
                                CloudPlaylistCache.putFileMetadata(
                                    "pan123",
                                    file.fileId,
                                    CloudPlaylistCache.FileMetadata(
                                        fileName = file.fileName,
                                        etag = file.etag,
                                        size = file.size,
                                        s3keyFlag = file.s3keyFlag,
                                        downloadUrl = file.downloadUrl,
                                        parentPath = "$currentFileId|$fullPathLabel",
                                    ),
                                )
                            }
                        }
                        val newItems = listResult.items.map { fileToResource(it) }
                        val existingPaths = _uiState.value.items.map { it.path }.toSet()
                        val filtered = newItems.filter { it.path !in existingPaths }
                        if (filtered.isEmpty()) {
                            directoryPaginationCache[paginationKey] = null to false
                            updateUiState { it.copy(isLoadingMore = false, hasMore = false) }
                            return@fold
                        }
                        val allItems = _uiState.value.items + filtered
                        val hasMore = listResult.hasMore
                        directoryCache[state.currentFileId] = allItems
                        directoryPaginationCache[paginationKey] = listResult.nextCursor to hasMore
                        updateUiState {
                            it.copy(
                                items = allItems,
                                isLoadingMore = false,
                                hasMore = hasMore,
                                currentPage = nextPage,
                            )
                        }
                        syncStackTop { it.copy(items = allItems, isLoading = false, error = null) }
                    },
                    onFailure = { e ->
                        if (e !is CancellationException) {
                            val message = "加载更多失败: ${e.message}"
                            updateUiState { it.copy(isLoadingMore = false, error = message) }
                            syncStackTop { it.copy(error = message) }
                        }
                    },
                )
            } finally {
                if (seq == loadSequence) {
                    loadingMore = false
                    updateUiState { it.copy(isLoadingMore = false) }
                }
            }
        }
    }

    // endregion

    // region ==================== 导航与保险箱 ====================

    fun navigateToDir(index: Int) {
        val state = _uiState.value
        val item = state.items.getOrNull(index) ?: return
        if (!item.isDirectory) return
        val parentKey = state.breadcrumbs.joinToString("/") { it.label }
        updateUiState {
            it.copy(
                breadcrumbs = state.breadcrumbs + Pan123Breadcrumb(item.name, item.path),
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
            Pan123Breadcrumb(parts[0], if (parts.size > 1) parts[1] else "")
        }
        if (pathCrumbs.isEmpty()) return
        updateUiState { it.copy(breadcrumbs = pathCrumbs) }
        _navigationStack.value = pathCrumbs.map { DirectoryStackEntry(fileId = it.fileId, label = it.label) }
        loadDirectoryCached(fileId)
    }

    fun enterSafeBox(safeBoxFileId: Long) {
        val id = safeBoxFileId.toString()
        val crumbs = listOf(Pan123Breadcrumb("保险箱", id))
        updateUiState {
            it.copy(
                inSafeBox = true,
                activeToolDialog = null,
                breadcrumbs = crumbs,
            )
        }
        _navigationStack.value = listOf(DirectoryStackEntry(fileId = id, label = "保险箱"))
        loadDirectory(id)
    }

    fun lockAndExitSafeBox() {
        viewModelScope.launch {
            apiClient.lockSafeBox()
            val crumbs = listOf(Pan123Breadcrumb("根目录", "0"))
            updateUiState { it.copy(inSafeBox = false, breadcrumbs = crumbs) }
            _navigationStack.value = listOf(DirectoryStackEntry(fileId = "0", label = "根目录"))
            notifier.info("保险箱已锁定")
            loadDirectory("0")
        }
    }

    // endregion

    // region ==================== 排序、刷新、CRUD 与扩展工具 ====================

    fun setSort(orderBy: String, orderDirection: String = "asc") {
        val state = _uiState.value
        if (state.orderBy == orderBy && state.orderDirection == orderDirection) return
        updateUiState { it.copy(orderBy = orderBy, orderDirection = orderDirection) }
        loadDirectory(state.currentFileId)
    }

    fun refresh() {
        loadDirectory(_uiState.value.currentFileId)
    }

    fun openToolDialog(dialog: Pan123ToolDialog, file: Pan123FileItem? = null) {
        updateUiState { it.copy(activeToolDialog = dialog, selectedToolFile = file) }
    }

    fun dismissToolDialog() {
        updateUiState { it.copy(activeToolDialog = null, selectedToolFile = null) }
    }

    fun findCachedFile(fileId: String): Pan123FileItem? =
        cachedFileItems.firstOrNull { it.fileId == fileId }

    fun currentDirectoryFiles(): List<Pan123FileItem> = cachedFileItems

    fun createDirectory(name: String) {
        viewModelScope.launch {
            val state = _uiState.value
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.createFolder(name = name, parentFileId = state.currentFileId)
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
        val fileItem = cachedFileItems.find { it.fileId == item.path } ?: return
        viewModelScope.launch {
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.trashFile(listOf(fileItem))
            result.fold(
                onSuccess = {
                    notifier.success("已移入回收站")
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
            val actualFolderId = folderId.ifEmpty { "0" }
            val result = runCatching { listAllFolders(actualFolderId) }
            if (!pickerRequests.isCurrent(ticket)) return@launch
            result.fold(
                onSuccess = { items ->
                    val folders = items
                        .filter { it.type == 1 && it.fileId != state.moveFileId }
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
            val actualParentId = parentFolderId.ifEmpty { "0" }
            val result = pickerRequests.awaitCurrent(ticket) {
                apiClient.createFolder(name = name, parentFileId = actualParentId)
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
        val actualTargetId = targetFolderId.ifEmpty { "0" }
        viewModelScope.launch {
            updateUiState { it.copy(isLoading = true) }
            val result = apiClient.moveFile(fileId = fileId, parentFileId = actualTargetId)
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

    // region ==================== 视频播放与下载 ====================

    suspend fun resolveVideoUri(item: WebDavResource): Uri? {
        return try {
            cloudUriResolver.resolve(CloudUriScheme.buildCloudUri("pan123", item.path)).also {
                if (it == null) notifier.error("未获取到 123 云盘播放地址，请刷新目录后重试")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            notifier.error("123 云盘播放失败：${error.message ?: "请稍后重试"}")
            null
        }
    }

    suspend fun resolveImageUrl(item: WebDavResource): Pair<String, Map<String, String>>? {
        val fileItem = cachedFileItems.find { it.fileId == item.path }
            ?: apiClient.getFileInfo(item.path).getOrNull()
            ?: return null
        val info = apiClient.getResolvedDownloadInfo(fileItem).getOrNull() ?: return null
        return info.url to info.headers
    }

    fun downloadCloudFiles(features: CloudProviderFeatures, files: List<CloudRemoteFile>) {
        val downloadClient = apiClient
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            cloudDownloadRepository.downloadCloudSelection(
                appContext = getApplication(),
                features = features,
                files = files,
                headers = { url -> downloadClient.buildDownloadHeaders(url) },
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
        val fileItem = cachedFileItems.find { it.fileId == res.path } ?: return
        val appContext = getApplication<Application>()
        val downloadClient = apiClient
        downloadJob?.cancel()
        val notificationId = DownloadNotificationHelper.nextNotificationId()
        notifier.info(DownloadNotificationHelper.buildStartMessage(res.name))
        downloadJob = viewModelScope.launch {
            val downloadContext = kotlinx.coroutines.currentCoroutineContext()
            try {
                val resolved = downloadClient.getResolvedDownloadInfo(fileItem).getOrThrow()
                downloadContext.ensureActive()
                _downloadProgress.value = DownloadProgressData(fileName = res.name, progress = 0f)
                DownloadNotificationHelper.showProgress(appContext, notificationId, res.name, 0L, 0L)
                val completed = cloudDownloadRepository.download(
                    url = resolved.url,
                    fileName = res.name,
                    headers = resolved.headers,
                    provider = "pan123",
                    onProgress = { event ->
                        downloadContext.ensureActive()
                        _downloadProgress.value = DownloadProgressData(
                            fileName = event.fileName,
                            progress = event.progress,
                            downloadedBytes = event.downloadedBytes,
                            totalBytes = event.totalBytes,
                        )
                        DownloadNotificationHelper.showProgress(
                            appContext,
                            notificationId,
                            event.fileName,
                            event.downloadedBytes,
                            event.totalBytes,
                        )
                    },
                )
                downloadContext.ensureActive()
                _downloadProgress.value = DownloadProgressData(
                    fileName = completed.fileName,
                    progress = 1f,
                    downloadedBytes = completed.size,
                    totalBytes = completed.size,
                    completedFilePath = completed.filePath,
                )
                DownloadNotificationHelper.showCompleted(appContext, notificationId, completed.filePath, completed.fileName)
                downloadContext.ensureActive()
                notifier.success("下载完成: ${completed.fileName}")
            } catch (e: CancellationException) {
                DownloadNotificationHelper.cancel(appContext, notificationId)
                throw e
            } catch (e: Exception) {
                DownloadNotificationHelper.showFailed(appContext, notificationId, res.name, e.message)
                downloadContext.ensureActive()
                notifier.error("下载失败: ${e.message}")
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
            val uri = try {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            } catch (_: IllegalArgumentException) {
                Uri.fromFile(file)
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uri)
                type = PickerUtils.getMimeType(filePath)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "分享文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.e(TAG, "打开文件失败", e)
            notifier.info("无法打开文件: ${e.message}")
        }
    }

    // endregion

    // region ==================== 账号信息 & 剪贴板分享 ====================

    fun loadUserInfo() {
        updateUiState { it.copy(activeToolDialog = Pan123ToolDialog.ACCOUNT_SECURITY) }
        viewModelScope.launch {
            apiClient.getUserInfo().fold(
                onSuccess = { info -> updateUiState { it.copy(userInfo = info) } },
                onFailure = { e -> notifier.error("获取账号信息失败: ${e.message}") },
            )
        }
    }

    fun refreshUserInfo() {
        viewModelScope.launch {
            apiClient.getUserInfo().onSuccess { info ->
                updateUiState { it.copy(userInfo = info) }
            }
        }
    }

    fun clipboardShareLink(): Pair<String, String?>? {
        return try {
            val context = getApplication<Application>()
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            val clip = clipboard.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val text = clip.getItemAt(0).text?.toString()?.trim().orEmpty()
            if (!apiClient.isShareUrl(text)) return null
            val parsed = apiClient.parseShareUrl(text) ?: return null
            val p = prefs()
            val currentHash = text.hashCode().toString()
            if (p.getString("lastClipboardShareHash", "") == currentHash) return null
            p.edit().putString("lastClipboardShareHash", currentHash).apply()
            text to parsed.second
        } catch (_: Exception) {
            null
        }
    }

    // endregion

    // region ==================== 工具方法 ====================

    private suspend fun listAllFolders(parentFileId: String): List<Pan123FileItem> {
        val all = mutableListOf<Pan123FileItem>()
        val seen = mutableSetOf<String>()
        var page = 1
        var cursor: String? = null
        val seenCursors = mutableSetOf<String>()
        repeat(100) {
            val result = apiClient.listFiles(parentFileId = parentFileId, page = page, next = cursor).getOrThrow()
            result.items.forEach { if (seen.add(it.fileId)) all += it }
            if (!result.hasMore) return all
            result.nextCursor?.let { next ->
                check(seenCursors.add(next)) { "目录分页重复，请刷新重试" }
                cursor = next
            }
            page += 1
        }
        return all
    }

    private fun updateUiState(transform: (Pan123BrowserUiState) -> Pan123BrowserUiState) {
        while (true) {
            val current = _uiState.value
            val next = transform(current)
            if (_uiState.compareAndSet(current, next)) break
        }
    }

    private fun fileToResource(file: Pan123FileItem): WebDavResource {
        return WebDavResource(
            path = file.fileId,
            name = file.fileName,
            isDirectory = file.type == 1,
            size = file.size,
            lastModified = file.updateAt.ifBlank { file.createAt },
            thumbnailUrl = file.thumbnailUrl,
            folderSize = if (file.isDirectory) file.size else 0L,
            category = pan123CategoryToLabel(file.category),
            createdAt = file.createAt,
        )
    }

    private fun pan123CategoryToLabel(category: Int): String = when (category) {
        4 -> "doc"
        10 -> "archive"
        else -> ""
    }

    // endregion
}
