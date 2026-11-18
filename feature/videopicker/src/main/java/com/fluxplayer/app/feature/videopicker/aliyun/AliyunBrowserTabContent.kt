package com.fluxplayer.app.feature.videopicker.aliyun

import android.net.Uri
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.fluxplayer.app.feature.videopicker.cloudlogin.CloudWebLoginLauncher
import com.fluxplayer.app.feature.videopicker.cloudlogin.rememberCloudLoginLaunchState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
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
 * 阿里云盘浏览器 Tab 内容
 */
@Composable
fun AliyunBrowserTabContent(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit,
    onLogoutReady: (() -> Unit) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onBackToBrowse: (() -> Unit)? = null,
    navigateToDirParam: Pair<String, String>? = null,
    onNavigateToDirConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: AliyunBrowserViewModel = hiltViewModel(),
) {
    val loginLaunchState = rememberCloudLoginLaunchState("alipan")
    // 本地凭证恢复完成前不要自动弹网页登录，否则冷启动会先闪一次 WebView。
    // 不能用 rememberSaveable：进程被回收后恢复界面会带着 true 直接跳过判断。
    var restoreChecked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        viewModel.tryRestoreSession()
        restoreChecked = true
    }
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

    // 返回键：在子目录时返回上级；在根目录或未登录时不拦截（让系统处理）
    BackHandler(enabled = state.isLoggedIn && state.breadcrumbs.size > 1) {
        viewModel.navigateUp()
    }

    var contextMenuIndex by remember { mutableStateOf<Int?>(null) }
    var renameIndex by remember { mutableStateOf(-1) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showDriveMenu by remember { mutableStateOf(false) }

    var imageViewerIndex by remember { mutableIntStateOf(-1) }

    val cloudFolderPath = remember(navigationStack) { navigationStack.joinToString("/") { it.label } }

    val currentSortKey = remember(state.orderBy) {
        when (state.orderBy) {
            "name:ASC" -> "name:asc"
            "name:DESC" -> "name:desc"
            "updated_at:ASC" -> "time:asc"
            "updated_at:DESC" -> "time:desc"
            "size:ASC" -> "size:asc"
            "size:DESC" -> "size:desc"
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
            reLoginRequired = state.reLoginRequired,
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
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri("alipan", it.path, cloudFolderPath) },
                        onPlayVideos = onPlayVideos,
                        scope = scope,
                    )
                } else if (item.isVideo) {
                    onCloudVideoClick(
                        item = item,
                        allItems = state.items,
                        resolveUrl = { viewModel.resolveVideoUri(item) },
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri("alipan", it.path, cloudFolderPath) },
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
                    "name:asc" -> "name"
                    "name:desc" -> "name"
                    "time:asc" -> "updated_at"
                    "time:desc" -> "updated_at"
                    "size:asc" -> "size"
                    "size:desc" -> "size"
                    else -> "name"
                }
                val dir = if (sortKey.endsWith(":desc")) "DESC" else "ASC"
                viewModel.setSort(field, dir)
            },
            breadcrumbLabel = { it.label },
            breadcrumbActions = {
                if (state.driveOptions.size > 1) {
                    val currentName = state.driveOptions.find { it.driveId == state.currentDriveId }?.name
                        ?: state.driveOptions.firstOrNull()?.name ?: "切换驱动"
                    Box {
                        TextButton(onClick = { showDriveMenu = true }) {
                            Text(
                                text = currentName,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = showDriveMenu,
                            onDismissRequest = { showDriveMenu = false },
                        ) {
                            state.driveOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.name,
                                            fontWeight = if (option.driveId == state.currentDriveId) {
                                                FontWeight.Bold
                                            } else {
                                                FontWeight.Normal
                                            },
                                        )
                                    },
                                    onClick = {
                                        showDriveMenu = false
                                        if (option.driveId != state.currentDriveId) {
                                            viewModel.switchDrive(option.driveId)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            },
            loginContent = {
                if (!restoreChecked) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { MediaLoadingIndicator() }
                } else {
                    AliyunLoginScreen(
                        loginLaunchState = loginLaunchState,
                        busy = state.isLoading,
                        error = state.error,
                        onBackToBrowse = onBackToBrowse,
                        onLoginWithAuthorization = { auth -> viewModel.loginWithAuthorization(auth) },
                        onLoginWithTokenJson = { json -> viewModel.loginWithTokenJson(json) },
                        autoOpenWebView = state.reLoginRequired,
                    )
                }
            },
            onCreateFolder = { showCreateFolderDialog = true },
            providerName = "阿里云盘",
            onSettingsClick = onSettingsClick,
            onExitClick = { viewModel.logout() },
            playbackHistory = playbackHistory,
            cloudProviderKey = "alipan",
            notificationEvents = viewModel.messageEvents,
            providerFeatures = remember(viewModel.apiClient) { com.fluxplayer.app.core.data.cloud.CloudProviderFeatures.from(viewModel.apiClient) },
            isCurrentDirectoryComplete = state.nextMarker.isNullOrBlank(),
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

/** 阿里网页登录入口；原生窗口负责网页渲染和取消返回，不参与浏览页动画。 */
@Composable
fun AliyunLoginScreen(
    onLoginWithAuthorization: (String) -> Unit,
    onLoginWithTokenJson: (String) -> Unit,
    modifier: Modifier = Modifier,
    autoOpenWebView: Boolean = false,
    busy: Boolean = false,
    error: String? = null,
    onBackToBrowse: (() -> Unit)? = null,
    loginLaunchState: com.fluxplayer.app.feature.videopicker.cloudlogin.CloudLoginLaunchState = rememberCloudLoginLaunchState("alipan"),
) {
    CloudWebLoginLauncher(
        provider = "alipan", launchState = loginLaunchState, restore = autoOpenWebView, busy = busy, error = error,
        onBackToBrowse = onBackToBrowse,
        onCredentials = { raw -> onLoginWithTokenJson(raw); true }, modifier = modifier,
    )
}
