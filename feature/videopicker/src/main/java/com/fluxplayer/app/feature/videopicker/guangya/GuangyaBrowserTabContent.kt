package com.fluxplayer.app.feature.videopicker.guangya

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.feature.videopicker.cloudlogin.CloudLoginContract
import com.fluxplayer.app.feature.videopicker.cloudlogin.CloudLoginRequest
import com.fluxplayer.app.feature.videopicker.cloudlogin.LoginResultDisposition
import com.fluxplayer.app.feature.videopicker.cloudlogin.loginResultDisposition
import com.fluxplayer.app.feature.videopicker.composables.CloudBrowserPanel
import com.fluxplayer.app.feature.videopicker.composables.CloudLoginNavigation
import com.fluxplayer.app.feature.videopicker.composables.DownloadNotificationBar
import java.util.UUID
import kotlinx.coroutines.delay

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
            loginContent = {
                GuangyaLoginContent(
                    state = state,
                    onSendSmsCode = viewModel::sendSmsCode,
                    onSmsLogin = viewModel::loginWithSmsCode,
                    onWebCredentials = viewModel::login,
                    onBackToBrowse = onBackToBrowse,
                )
            },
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

@Composable
private fun GuangyaLoginContent(
    state: GuangyaBrowserState,
    onSendSmsCode: (String) -> Unit,
    onSmsLogin: (String) -> Unit,
    onWebCredentials: (String) -> Boolean,
    onBackToBrowse: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by rememberSaveable { mutableStateOf("") }
    var countdown by remember { mutableIntStateOf(0) }
    var pendingRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAccount by rememberSaveable { mutableStateOf<String?>(null) }
    val currentCredentials by rememberUpdatedState(onWebCredentials)

    val webLauncher = rememberLauncherForActivityResult(CloudLoginContract()) { result ->
        val expected = pendingRequest
        val account = pendingAccount
        pendingRequest = null
        pendingAccount = null
        when (loginResultDisposition(result, "guangya", CloudAccountIdentity.active("guangya"), account, expected)) {
            LoginResultDisposition.Accept -> currentCredentials(checkNotNull(result.credentials))
            LoginResultDisposition.Cancel, LoginResultDisposition.Ignore -> Unit
        }
    }

    LaunchedEffect(state.smsChallenge?.verificationId) {
        if (state.smsChallenge != null) {
            countdown = 60
        }
    }
    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
        }
    }

    val busy = state.loading || state.smsSending || pendingRequest != null

    fun openWebLogin() {
        if (busy) return
        val request = UUID.randomUUID().toString()
        val account = CloudAccountIdentity.active("guangya")
        pendingRequest = request
        pendingAccount = account
        webLauncher.launch(CloudLoginRequest("guangya", account, request, restore = false))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        CloudLoginNavigation("光鸭云盘登录", onBackToBrowse)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("短信验证码登录", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("手机号") },
                placeholder = { Text("例如 13800138000 或 +86 13800138000") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = smsCode,
                    onValueChange = { smsCode = it },
                    label = { Text("短信验证码") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { onSendSmsCode(phone) },
                    enabled = !busy && phone.isNotBlank() && countdown == 0,
                ) {
                    Text(
                        when {
                            state.smsSending -> "发送中…"
                            countdown > 0 -> "${countdown}s"
                            else -> "获取验证码"
                        },
                    )
                }
            }
            if (!state.smsInfo.isNullOrBlank()) {
                Text(
                    text = state.smsInfo,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (!state.error.isNullOrBlank()) {
                Text(
                    text = state.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = { onSmsLogin(smsCode) },
                enabled = !busy && state.smsChallenge != null && smsCode.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.loading) "正在登录…" else "短信登录")
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text(
                text = "若触发人机验证或更习惯扫码/密码登录，也可直接打开官网页面完成登录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = ::openWebLogin,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("使用官网网页登录")
            }
        }
    }
}
