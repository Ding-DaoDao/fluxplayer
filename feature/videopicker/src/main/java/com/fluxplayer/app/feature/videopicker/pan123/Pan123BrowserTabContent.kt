package com.fluxplayer.app.feature.videopicker.pan123

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.onCloudMediaClick
import com.fluxplayer.app.core.common.onCloudVideoClick
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.feature.videopicker.composables.CloudBrowserPanel as SharedCloudBrowserPanel
import com.fluxplayer.app.feature.videopicker.composables.CloudCompactMenuItem
import com.fluxplayer.app.feature.videopicker.composables.CreateFolderDialog
import com.fluxplayer.app.feature.videopicker.composables.FolderPickerDialog
import com.fluxplayer.app.feature.videopicker.composables.ImageViewerScreen

/**
 * 123云盘浏览器 Tab 内容（单账号模式，含登录风控验证与独立网盘扩展功能）。
 */
@Composable
fun Pan123BrowserTabContent(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit,
    onLogoutReady: (() -> Unit) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    navigateToDirParam: Pair<String, String>? = null,
    onNavigateToDirConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: Pan123BrowserViewModel = hiltViewModel(),
) {
    LaunchedEffect(Unit) { onLogoutReady { viewModel.logout() } }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playbackHistory by viewModel.playbackHistoryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val navigationStack by viewModel.navigationStack.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.isLoggedIn, navigateToDirParam) {
        val (fileId, label) = navigateToDirParam ?: return@LaunchedEffect
        if (state.isLoggedIn) {
            viewModel.jumpToFolder(fileId, label)
            onNavigateToDirConsumed()
        }
    }

    var pendingShare by remember { mutableStateOf<Pair<String, String?>?>(null) }
    LaunchedEffect(state.isLoggedIn) {
        if (state.isLoggedIn) viewModel.clipboardShareLink()?.let { pendingShare = it }
    }

    BackHandler(enabled = state.breadcrumbs.size > 1 && state.isLoggedIn) {
        viewModel.navigateUp()
    }

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var imageViewerIndex by remember { mutableIntStateOf(-1) }
    var scrollToTopSignal by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.orderBy, state.orderDirection) {
        scrollToTopSignal++
    }

    val cloudFolderPath = remember(navigationStack) { navigationStack.joinToString("/") { it.label } }

    val currentSortKey = remember(state.orderBy, state.orderDirection) {
        val dir = state.orderDirection.lowercase()
        when (state.orderBy) {
            "file_name" -> if (dir == "desc") "name:desc" else "name:asc"
            "update_time" -> if (dir == "asc") "time:asc" else "time:desc"
            "size" -> if (dir == "asc") "size:asc" else "size:desc"
            else -> "name:asc"
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        SharedCloudBrowserPanel(
            onAccountChanged = null,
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
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri("pan123", it.path, cloudFolderPath) },
                        onPlayVideos = onPlayVideos,
                        scope = scope,
                    )
                } else if (item.isVideo) {
                    onCloudVideoClick(
                        item = item,
                        allItems = state.items,
                        resolveUrl = { viewModel.resolveVideoUri(item) },
                        buildPlaylistUri = { CloudUriScheme.buildCloudUri("pan123", it.path, cloudFolderPath) },
                        onPlayVideos = onPlayVideos,
                        scope = scope,
                    )
                }
            },
            onBreadcrumbClick = { viewModel.navigateToBreadcrumb(it) },
            onRefresh = { viewModel.refresh() },
            onLoadMore = { viewModel.loadMore() },
            sortKey = currentSortKey,
            onSortChange = { sortKey ->
                val field = when (sortKey) {
                    "name:asc", "name:desc" -> "file_name"
                    "time:asc", "time:desc" -> "update_time"
                    "size:asc", "size:desc" -> "size"
                    else -> "file_name"
                }
                val dir = if (sortKey.endsWith(":desc")) "desc" else "asc"
                viewModel.setSort(field, dir)
            },
            breadcrumbLabel = { it.label },
            loginContent = {
                if (state.initializing) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MediaLoadingIndicator()
                    }
                } else {
                    LoginScreen(
                        isLoading = state.isLoading,
                        error = state.error,
                        onLogin = { passport, password -> viewModel.login(passport, password) },
                        onLoginWithToken = { token -> viewModel.loginWithToken(token) },
                    )
                }
            },
            onCreateFolder = { showCreateFolderDialog = true },
            providerName = if (state.inSafeBox) "123云盘·保险箱" else "123云盘",
            onSettingsClick = onSettingsClick,
            onExitClick = { viewModel.logout() },
            playbackHistory = playbackHistory,
            cloudProviderKey = "pan123",
            notificationEvents = viewModel.messageEvents,
            providerFeatures = remember(viewModel.apiClient) { CloudProviderFeatures.from(viewModel.apiClient) },
            onBatchDownload = { features, files -> viewModel.downloadCloudFiles(features, files) },
            isCurrentDirectoryComplete = !state.hasMore,
            currentFolderId = state.currentFileId,
            onPlayExtraFile = onPlayVideo,
            importRequest = pendingShare?.first,
            importRequestPassword = pendingShare?.second,
            onImportRequestHandled = { pendingShare = null },
            scrollToTopSignal = scrollToTopSignal,
            providerMenuItems = { onDismiss ->
                CloudCompactMenuItem(
                    text = "账号信息与安全",
                    onClick = {
                        onDismiss()
                        viewModel.loadUserInfo()
                    },
                )
                CloudCompactMenuItem(
                    text = "回收站",
                    onClick = {
                        onDismiss()
                        viewModel.openToolDialog(Pan123ToolDialog.TRASH)
                    },
                )
                CloudCompactMenuItem(
                    text = "我的分享",
                    onClick = {
                        onDismiss()
                        viewModel.openToolDialog(Pan123ToolDialog.SHARES)
                    },
                )
                CloudCompactMenuItem(
                    text = "离线下载",
                    onClick = {
                        onDismiss()
                        viewModel.openToolDialog(Pan123ToolDialog.OFFLINE)
                    },
                )
                CloudCompactMenuItem(
                    text = if (state.inSafeBox) "锁定并退出保险箱" else "保险箱",
                    onClick = {
                        onDismiss()
                        if (state.inSafeBox) {
                            viewModel.lockAndExitSafeBox()
                        } else {
                            viewModel.openToolDialog(Pan123ToolDialog.SAFE_BOX_UNLOCK)
                        }
                    },
                )
                CloudCompactMenuItem(
                    text = "更多工具",
                    onClick = {
                        onDismiss()
                        viewModel.openToolDialog(Pan123ToolDialog.TOOLBOX)
                    },
                )
            },
        )

        // 登录风控短信验证 + 阿里云滑块弹窗
        state.verifyPassport?.let { verifyPassport ->
            Pan123SmsVerifyDialog(
                title = "登录安全验证",
                passport = verifyPassport,
                onSendSms = { captcha -> viewModel.sendLoginSmsCode(verifyPassport, captcha) },
                onVerifyAndSubmit = { vCode -> viewModel.verifyLoginWithSms(verifyPassport, vCode) },
                onDismiss = { viewModel.dismissLoginVerify() },
            )
        }

        // 独立网盘扩展弹窗
        when (state.activeToolDialog) {
            Pan123ToolDialog.ACCOUNT_SECURITY -> {
                Pan123AccountSecurityDialog(
                    apiClient = viewModel.apiClient,
                    userInfo = state.userInfo,
                    savedPassport = viewModel.savedPassport(),
                    onRefreshUserInfo = { viewModel.refreshUserInfo() },
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.TOOLBOX -> {
                Pan123ToolboxDialog(
                    onSelect = { tool -> viewModel.openToolDialog(tool) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.TRASH -> {
                Pan123TrashDialog(
                    apiClient = viewModel.apiClient,
                    passport = viewModel.savedPassport(),
                    onMutated = { viewModel.refresh() },
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.SHARES -> {
                Pan123SharesDialog(
                    apiClient = viewModel.apiClient,
                    currentFolderId = state.currentFileId,
                    onSavedToFolder = { viewModel.refresh() },
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.OFFLINE -> {
                Pan123OfflineDialog(
                    apiClient = viewModel.apiClient,
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.SAFE_BOX_UNLOCK -> {
                Pan123SafeBoxUnlockDialog(
                    apiClient = viewModel.apiClient,
                    onUnlocked = { id -> viewModel.enterSafeBox(id) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.WEBDAV -> {
                Pan123WebdavDialog(
                    apiClient = viewModel.apiClient,
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.ARCHIVE -> {
                Pan123ArchiveDialog(
                    apiClient = viewModel.apiClient,
                    archives = viewModel.currentDirectoryFiles().filter { it.isArchive },
                    targetFolderId = state.currentFileId,
                    onUncompressed = { viewModel.refresh() },
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.FOLDER_STATS -> {
                Pan123FolderStatsDialog(
                    apiClient = viewModel.apiClient,
                    folders = viewModel.currentDirectoryFiles().filter { it.isDirectory },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.DIRECT_LINK -> {
                Pan123DirectLinkDialog(
                    apiClient = viewModel.apiClient,
                    files = viewModel.currentDirectoryFiles(),
                    onMutated = { viewModel.refresh() },
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            Pan123ToolDialog.FASTLINK -> {
                Pan123FastlinkDialog(
                    apiClient = viewModel.apiClient,
                    files = viewModel.currentDirectoryFiles(),
                    currentFolderId = state.currentFileId,
                    onImported = { viewModel.refresh() },
                    onMessage = { viewModel.notifier.success(it) },
                    onDismiss = { viewModel.dismissToolDialog() },
                )
            }
            null -> Unit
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
 * 123云盘登录界面 — 支持手机号/邮箱+密码（含风控短信验证与滑块） / Token 两种方式。
 */
@Composable
fun LoginScreen(
    isLoading: Boolean,
    error: String?,
    onLogin: (String, String) -> Unit,
    onLoginWithToken: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var useToken by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("123云盘", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    "支持手机号或邮箱登录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))

                if (useToken) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Bearer Token") },
                        singleLine = true,
                        enabled = !isLoading,
                    )
                } else {
                    OutlinedTextField(
                        value = account,
                        onValueChange = { account = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("手机号 / 邮箱") },
                        singleLine = true,
                        enabled = !isLoading,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("密码") },
                        singleLine = true,
                        enabled = !isLoading,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }

                Spacer(Modifier.height(20.dp))

                if (isLoading) {
                    MediaLoadingIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    val loginEnabled = if (useToken) {
                        token.isNotBlank()
                    } else {
                        account.isNotBlank() && password.isNotBlank()
                    }

                    Button(
                        onClick = {
                            if (useToken) {
                                onLoginWithToken(token)
                            } else {
                                onLogin(account, password)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = loginEnabled,
                    ) {
                        Text("登录")
                    }
                }

                Spacer(Modifier.height(12.dp))

                TextButton(onClick = { useToken = !useToken }) {
                    Text(
                        if (useToken) "账号密码登录" else "使用Token登录",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
