package com.fluxplayer.app.feature.videopicker.quark

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.onCloudMediaClick
import com.fluxplayer.app.core.common.onCloudVideoClick
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.feature.videopicker.composables.CloudBrowserPanel as SharedCloudBrowserPanel
import com.fluxplayer.app.feature.videopicker.composables.ContextActionMenu
import com.fluxplayer.app.feature.videopicker.composables.CreateFolderDialog
import com.fluxplayer.app.feature.videopicker.composables.DownloadNotificationBar
import com.fluxplayer.app.feature.videopicker.composables.FolderPickerDialog
import com.fluxplayer.app.feature.videopicker.composables.ImageViewerScreen
import com.fluxplayer.app.feature.videopicker.composables.RenameDialog

/**
 * 夸克网盘浏览器 Tab 内容
 */
@Composable
fun QuarkBrowserTabContent(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit,
    onLogoutReady: (() -> Unit) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    navigateToDirParam: Pair<String, String>? = null,
    onNavigateToDirConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: QuarkLikeBrowserViewModel,
) {
    LaunchedEffect(Unit) { onLogoutReady { viewModel.logout() } }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playbackHistory by viewModel.playbackHistoryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val navigationStack by viewModel.navigationStack.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    // 从历史页面跳转到云盘指定目录
    LaunchedEffect(state.isLoggedIn, navigateToDirParam) {
        val (fileId, label) = navigateToDirParam ?: return@LaunchedEffect
        if (state.isLoggedIn) {
            viewModel.jumpToFolder(fileId, label)
            onNavigateToDirConsumed()
        }
    }

    BackHandler(enabled = state.breadcrumbs.size > 1 && state.isLoggedIn) {
        viewModel.navigateUp()
    }

    var contextMenuIndex by remember { mutableStateOf<Int?>(null) }
    var renameIndex by remember { mutableStateOf(-1) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }

    var imageViewerIndex by remember { mutableIntStateOf(-1) }

    val cloudFolderPath = remember(navigationStack) { navigationStack.joinToString("/") { it.label } }

    val currentSortKey = remember(state.orderBy) {
        when (state.orderBy) {
            "file_name:asc" -> "name:asc"
            "file_name:desc" -> "name:desc"
            "updated_at:asc" -> "time:asc"
            "updated_at:desc" -> "time:desc"
            "size:asc" -> "size:asc"
            "size:desc" -> "size:desc"
            else -> "name:asc"
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        SharedCloudBrowserPanel(
            onAccountChanged = viewModel::reloadAccount,
            modifier = Modifier.fillMaxSize(),
            items = state.items,
            breadcrumbs = state.breadcrumbs,
            isLoading = state.isLoading,
            isConfigured = state.isLoggedIn,
            error = state.error,
            isLoadingMore = state.isLoadingMore,
            reLoginRequired = false,
            navigationStack = navigationStack,
            onItemClick = { item ->
                if (item.isDirectory) {
                    viewModel.navigateToDir(state.items.indexOf(item))
                } else if (item.isImage) {
                    imageViewerIndex = state.items.indexOf(item)
                } else if (item.isAudio) {
                    onCloudMediaClick(
                        item = item,
                        allItems = state.items,
                        mediaFilter = { it.isAudio },
                        resolveUrl = { viewModel.resolveVideoUri(item) },
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri(viewModel.provider, it.path, cloudFolderPath) },
                        onPlayVideos = onPlayVideos,
                        scope = scope,
                    )
                } else if (item.isVideo) {
                    onCloudVideoClick(
                        item = item,
                        allItems = state.items,
                        resolveUrl = { viewModel.resolveVideoUri(item) },
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri(viewModel.provider, it.path, cloudFolderPath) },
                        onPlayVideos = onPlayVideos,
                        scope = scope,
                    )
                }
            },
            onItemMoreClick = { index -> contextMenuIndex = index },
            expandedMenuIndex = contextMenuIndex,
            onMenuDismiss = { contextMenuIndex = null },
            menuContent = { index, onDismiss ->
                val item = state.items.getOrNull(index)
                if (item != null) {
                    ContextActionMenu(
                        item = item,
                        onDismiss = onDismiss,
                        onMove = {
                            onDismiss()
                            viewModel.startMove(index)
                        },
                        onDelete = {
                            onDismiss()
                            viewModel.deleteItem(index)
                        },
                        onRename = {
                            renameIndex = index
                            onDismiss()
                        },
                        onDownload = {
                            onDismiss()
                            viewModel.downloadFile(index)
                        },
                    )
                }
            },
            onBreadcrumbClick = { viewModel.navigateToBreadcrumb(it) },
            onRefresh = { viewModel.refresh() },
            onLoadMore = { viewModel.loadMore() },
            sortKey = currentSortKey,
            onSortChange = { sortKey ->
                val providerOrderBy = when (sortKey) {
                    "name:asc" -> "file_name:asc"
                    "name:desc" -> "file_name:desc"
                    "time:asc" -> "updated_at:asc"
                    "time:desc" -> "updated_at:desc"
                    "size:asc" -> "size:asc"
                    "size:desc" -> "size:desc"
                    else -> "file_name:asc"
                }
                viewModel.setSort(providerOrderBy)
            },
            breadcrumbLabel = { it.label },
            loginContent = {
                QuarkLoginScreen(
                    provider = viewModel.provider,
                    onLoginWithCookie = { cookie -> viewModel.loginWithCookie(cookie) },
                    loginUrl = if (viewModel.isUc) "https://drive.uc.cn/" else "https://pan.quark.cn/",
                    cookieDomains = if (viewModel.isUc) listOf("drive.uc.cn", "pc-api.uc.cn") else listOf("pan.quark.cn", "drive-pc.quark.cn"),
                )
            },
            onCreateFolder = { showCreateFolderDialog = true },
            providerName = if (viewModel.isUc) "UC网盘" else "夸克网盘",
            onSettingsClick = onSettingsClick,
            onExitClick = { viewModel.logout() },
            playbackHistory = playbackHistory,
            cloudProviderKey = viewModel.provider,
            notificationEvents = viewModel.messageEvents,
            providerFeatures = remember(viewModel.apiClient) { com.fluxplayer.app.core.data.cloud.CloudProviderFeatures.from(viewModel.apiClient, viewModel.provider) },
            isCurrentDirectoryComplete = !state.hasMore,
            currentFolderId = state.currentFileId,
            onPlayExtraFile = onPlayVideo,
        )

        val renameItem = state.items.getOrNull(renameIndex)
        if (renameItem != null) {
            RenameDialog(
                name = renameItem.name,
                onDismiss = { renameIndex = -1 },
                onDone = { newName ->
                    viewModel.renameItem(renameIndex, newName)
                    renameIndex = -1
                },
            )
        }

        if (showCreateFolderDialog) {
            CreateFolderDialog(
                onDismiss = { showCreateFolderDialog = false },
                onCreate = { name ->
                    viewModel.createDirectory(name)
                    showCreateFolderDialog = false
                },
            )
        }

        // 移动文件 —— 目标文件夹选择器
        if (state.pendingAction == "move") {
            FolderPickerDialog(
                action = "move",
                folders = state.pickerFolders,
                isLoading = state.pickerIsLoading,
                onDismiss = { viewModel.dismissPicker() },
                onConfirm = { targetFolderId -> viewModel.moveTo(targetFolderId) },
                onNavigateToFolder = { folderId -> viewModel.loadFoldersForPicker(folderId) },
                onCreateFolder = { parentFolderId, name -> viewModel.createFolderInPicker(parentFolderId, name) },
            )
        }

        // 下载进度
        downloadProgress?.let { dp ->
            DownloadNotificationBar(
                progress = dp.progress,
                fileName = dp.fileName,
                completedFilePath = dp.completedFilePath,
                downloadedBytes = dp.downloadedBytes,
                totalBytes = dp.totalBytes,
                onCancel = { viewModel.dismissDownloadProgress() },
                onOpenFile = { path -> viewModel.openDownloadedFile(path) },
                onDismiss = { viewModel.dismissDownloadProgress() },
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding(),
            )
        }

        // 图片全屏查看器
        if (imageViewerIndex >= 0) {
            val allImages = state.items.filter { it.isImage }
            val clickedItem = state.items.getOrNull(imageViewerIndex)
            ImageViewerScreen(
                images = allImages,
                initialIndex = allImages.indexOf(clickedItem).coerceAtLeast(0),
                imageResolver = { viewModel.resolveImageUrl(it) },
                onClose = { imageViewerIndex = -1 },
            )
        }
    }
}

/**
 * 夸克网盘登录界面 —— 纯 WebView 登录
 *
 * 加载夸克网盘 PC 版页面，用户扫码或账号登录后自动提取 cookie 凭证
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun QuarkLoginScreen(
    provider: String,
    onLoginWithCookie: (String) -> Unit,
    loginUrl: String = "https://pan.quark.cn/",
    cookieDomains: List<String> = listOf("pan.quark.cn", "drive-pc.quark.cn"),
    modifier: Modifier = Modifier,
) {
    val providerName = if (provider == "uc") "UC网盘" else "夸克网盘"
    var statusText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var loginTriggered by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部状态提示
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isLoading && !loginTriggered) {
                    MediaLoadingIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = statusText.ifEmpty { "正在加载${providerName}登录页面..." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        // WebView 登录
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                    // 清除所有旧 Cookie，确保夸克/UC 登录凭证完全隔离
                    val cm = CookieManager.getInstance()
                    cm.removeAllCookies(null)
                    cm.flush()

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                            isLoading = true
                            statusText = "正在加载..."
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            if (loginTriggered) return
                            isLoading = false
                            statusText = "请在页面中完成登录（扫码或账号密码）"

                            val allCookies = cookieDomains
                                .map { domain ->
                                    CookieManager.getInstance().getCookie("https://$domain") ?: ""
                                }
                                .filter { it.isNotBlank() }
                                .joinToString("; ")

                            if (allCookies.isNotBlank() && allCookies.contains("__uid=")) {
                                loginTriggered = true
                                statusText = "登录成功，正在获取凭证..."
                                onLoginWithCookie(allCookies)
                            }
                        }
                    }
                    loadUrl(loginUrl)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
