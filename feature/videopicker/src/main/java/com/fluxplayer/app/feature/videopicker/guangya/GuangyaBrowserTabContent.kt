package com.fluxplayer.app.feature.videopicker.guangya

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.feature.videopicker.cloudlogin.CloudWebLoginLauncher
import com.fluxplayer.app.feature.videopicker.cloudlogin.rememberCloudLoginLaunchState
import com.fluxplayer.app.feature.videopicker.composables.CloudBrowserPanel
import com.fluxplayer.app.feature.videopicker.composables.DownloadNotificationBar

@Composable
fun GuangyaBrowserTabContent(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit,
    onLogoutReady: (() -> Unit) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onBackToBrowse: (() -> Unit)? = null,
    navigateToDirParam: Pair<String, String>? = null,
    onNavigateToDirConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: GuangyaBrowserViewModel = hiltViewModel(),
) {
    val loginLaunchState = rememberCloudLoginLaunchState("guangya")
    val state by viewModel.state.collectAsStateWithLifecycle()
    val history by viewModel.playbackHistory.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val features = remember(viewModel, state.loggedIn) { viewModel.features() }
    LaunchedEffect(viewModel) { onLogoutReady(viewModel::logout) }
    LaunchedEffect(state.loggedIn, navigateToDirParam) {
        if (state.loggedIn && navigateToDirParam != null) {
            viewModel.jumpToFolder(navigateToDirParam.first, navigateToDirParam.second)
            onNavigateToDirConsumed()
        }
    }
    BackHandler(enabled = state.loggedIn && state.folders.size > 1) { viewModel.breadcrumb(state.folders.lastIndex - 1) }
    Box(modifier.fillMaxSize()) {
        CloudBrowserPanel(
            items = state.files,
            breadcrumbs = state.folders,
            isLoading = state.loading,
            isConfigured = state.loggedIn,
            error = state.error,
            isLoadingMore = state.loadingMore,
            onItemClick = { if (it.isDirectory) viewModel.open(it) else viewModel.play(it, onPlayVideos) },
            onBreadcrumbClick = viewModel::breadcrumb,
            onRefresh = { viewModel.load() },
            onLoadMore = { viewModel.load(more = true) },
            breadcrumbLabel = { it.name },
            loginContent = { CloudWebLoginLauncher("guangya", loginLaunchState, state.loading, state.error,
                onBackToBrowse = onBackToBrowse, onCredentials = viewModel::login) },
            sortKey = state.sort,
            onSortChange = viewModel::sort,
            providerName = "光鸭云盘",
            cloudProviderKey = "guangya",
            onExitClick = viewModel::logout,
            onSettingsClick = onSettingsClick,
            onAccountChanged = viewModel::reloadAccount,
            playbackHistory = history,
            notificationEvents = viewModel.notifier.events,
            currentFolderId = state.folders.last().id,
            isCurrentDirectoryComplete = !state.hasMore,
            onPlayExtraFile = onPlayVideo,
            providerFeatures = features,
            onBatchDownload = { providerFeatures, files -> viewModel.downloadCloudFiles(providerFeatures, files) },
            modifier = Modifier.fillMaxSize(),
        )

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
    }
}
