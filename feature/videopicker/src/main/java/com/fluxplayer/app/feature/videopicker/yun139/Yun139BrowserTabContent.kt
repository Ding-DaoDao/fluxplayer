package com.fluxplayer.app.feature.videopicker.yun139

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.feature.videopicker.cloudlogin.CloudWebLoginLauncher
import com.fluxplayer.app.feature.videopicker.cloudlogin.rememberCloudLoginLaunchState
import org.json.JSONObject
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.onCloudMediaClick
import com.fluxplayer.app.core.common.onCloudVideoClick
import com.fluxplayer.app.feature.videopicker.composables.CloudBrowserPanel as SharedCloudBrowserPanel
import com.fluxplayer.app.feature.videopicker.composables.ContextActionMenu
import com.fluxplayer.app.feature.videopicker.composables.CreateFolderDialog
import com.fluxplayer.app.feature.videopicker.composables.DownloadNotificationBar
import com.fluxplayer.app.feature.videopicker.composables.FolderPickerDialog
import com.fluxplayer.app.feature.videopicker.composables.ImageViewerScreen
import com.fluxplayer.app.feature.videopicker.composables.RenameDialog

/**
 * 移动云盘浏览器 Tab 内容
 */
@Composable
fun Yun139BrowserTabContent(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit,
    onLogoutReady: (() -> Unit) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onBackToBrowse: (() -> Unit)? = null,
    navigateToDirParam: Pair<String, String>? = null,
    onNavigateToDirConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: Yun139BrowserViewModel = hiltViewModel(),
) {
    LaunchedEffect(Unit) { onLogoutReady { viewModel.logout() } }

    val loginLaunchState = rememberCloudLoginLaunchState("yun139")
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

    val currentSortKey = remember(state.orderBy, state.orderDirection) {
        val dir = state.orderDirection.uppercase()
        when (state.orderBy) {
            "name" -> if (dir == "DESC") "name:desc" else "name:asc"
            "updated_at" -> if (dir == "ASC") "time:asc" else "time:desc"
            "size" -> if (dir == "ASC") "size:asc" else "size:desc"
            else -> "name:asc"
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        SharedCloudBrowserPanel(
            onAccountChanged = viewModel::reloadAccount,
            modifier = Modifier.fillMaxSize(),
            items = state.items, breadcrumbs = state.breadcrumbs,
            isLoading = state.isLoading, isConfigured = state.isLoggedIn,
            error = state.error, isLoadingMore = state.isLoadingMore, reLoginRequired = false,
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
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri("yun139", it.path, cloudFolderPath) },
                        onPlayVideos = onPlayVideos,
                        scope = scope,
                    )
                } else if (item.isVideo) {
                    onCloudVideoClick(
                        item = item,
                        allItems = state.items,
                        resolveUrl = { viewModel.resolveVideoUri(item) },
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri("yun139", it.path, cloudFolderPath) },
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
                val field = when (sortKey) {
                    "name:asc", "name:desc" -> "name"
                    "time:asc", "time:desc" -> "updated_at"
                    "size:asc", "size:desc" -> "size"
                    else -> "name"
                }
                val dir = if (sortKey.endsWith(":desc")) "DESC" else "ASC"
                viewModel.setSort(field, dir)
            },
            breadcrumbLabel = { it.label },
            loginContent = {
                CloudWebLoginLauncher(
                    provider = "yun139",
                    launchState = loginLaunchState,
                    busy = state.isLoading,
                    error = state.error,
                    onBackToBrowse = onBackToBrowse,
                    onCredentials = { raw ->
                        runCatching {
                            val credentials = JSONObject(raw)
                            viewModel.loginWithWeb(credentials.getString("authorization"), credentials.getString("userDomainId"))
                            true
                        }.getOrDefault(false)
                    },
                )
            },
            onCreateFolder = { showCreateFolderDialog = true },
            providerName = "移动云盘",
            onSettingsClick = onSettingsClick,
            onExitClick = { viewModel.logout() },
            playbackHistory = playbackHistory,
            cloudProviderKey = "yun139",
            notificationEvents = viewModel.messageEvents,
            providerFeatures = remember(viewModel.apiClient) { com.fluxplayer.app.core.data.cloud.CloudProviderFeatures.from(viewModel.apiClient) },
            isCurrentDirectoryComplete = !state.hasMore,
            currentFolderId = state.currentFolderId,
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
