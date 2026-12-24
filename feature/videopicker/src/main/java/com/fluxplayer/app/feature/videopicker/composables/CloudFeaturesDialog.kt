package com.fluxplayer.app.feature.videopicker.composables

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.data.cloud.CloudCreatedShare
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.CloudShareOptions
import com.fluxplayer.app.core.data.cloud.CloudShareSession
import com.fluxplayer.app.core.data.cloud.CloudSpace
import com.fluxplayer.app.core.data.cloud.CloudUploadSource
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.cloud.accountUsage
import com.fluxplayer.app.core.data.cloud.listSpace
import com.fluxplayer.app.core.data.cloud.listSpaces
import com.fluxplayer.app.core.data.cloud.resolveSpaceFile
import com.fluxplayer.app.core.data.cloud.spaceFileUri
import com.fluxplayer.app.core.data.quark.UcTvService
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.components.FluxLinearProgressIndicator
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CloudFeaturesDialog(
    features: CloudProviderFeatures,
    parentId: String,
    currentItems: List<WebDavResource>,
    onRefresh: () -> Unit,
    onPlay: (Uri, String?) -> Unit,
    onDismiss: () -> Unit,
    isLoggedIn: Boolean = true,
    action: CloudFeatureAction = if (isLoggedIn) CloudFeatureAction.Create else CloudFeatureAction.Import,
    /** 已确认的分享直接打开，失败时保留链接和提取码供修改。 */
    initialShareLink: String? = null,
    initialSharePassword: String? = null,
    providerName: String = "",
    initialSortKey: String = "name:asc",
    currentLabel: String = "当前目录",
    currentItemsComplete: Boolean = true,
) {
    if (action == CloudFeatureAction.Search) {
        CloudSearchDialog(features, onPlay, onDismiss)
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tvService = remember(context) { UcTvService(context) }
    var showTvAuthorization by remember { mutableStateOf(false) }
    var tvAuthorized by remember { mutableStateOf(tvService.isAuthorized()) }
    // 播放偏好按来源 + 账号存放，和播放链路读取的偏好文件保持一致（旧版写在明文 "quark" 里的值回填一次）
    val playbackPreferences = remember(context, features.provider) {
        val scoped = context.cloudPreferences(features.provider, Context.MODE_PRIVATE)
        if (features.provider == "quark" && !scoped.contains("prefer_original_playback")) {
            val legacy = context.getSharedPreferences("quark", Context.MODE_PRIVATE).getBoolean("prefer_original_playback", false)
            if (legacy) scoped.edit().putBoolean("prefer_original_playback", true).apply()
        }
        scoped
    }
    var preferOriginal by remember { mutableStateOf(playbackPreferences.getBoolean("prefer_original_playback", false)) }
    val importing = action == CloudFeatureAction.Import
    var showSearch by remember { mutableStateOf(false) }
    var configuringShare by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf<com.fluxplayer.app.core.data.cloud.CloudAccountUsage?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var personalItems by remember { mutableStateOf(if (currentItemsComplete) currentItems else emptyList()) }
    var selected by remember { mutableStateOf(emptyList<CloudRemoteFile>()) }
    var title by remember { mutableStateOf("分享文件") }
    var password by remember { mutableStateOf("") }
    var sharePassword by remember { mutableStateOf(initialSharePassword.orEmpty()) }
    var expiry by remember { mutableStateOf<Int?>(null) }
    var createdShare by remember { mutableStateOf<CloudCreatedShare?>(null) }
    var shareLink by remember { mutableStateOf(initialShareLink.orEmpty()) }
    var autoOpening by remember { mutableStateOf(!initialShareLink.isNullOrBlank()) }
    var session by remember { mutableStateOf<CloudShareSession?>(null) }
    var remoteFiles by remember { mutableStateOf(emptyList<CloudRemoteFile>()) }
    var path by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var spaces by remember { mutableStateOf(emptyList<CloudSpace>()) }
    var space by remember { mutableStateOf<CloudSpace?>(null) }
    var target by remember { mutableStateOf(parentId) }
    var targetLabel by remember { mutableStateOf("当前目录") }
    var choosingTarget by remember { mutableStateOf(false) }
    var targetPath by remember { mutableStateOf(listOf(features.rootId to "根目录")) }
    var folders by remember { mutableStateOf(emptyList<CloudRemoteFile>()) }

    fun runOperation(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        job = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "操作失败，请重试"
            } finally {
                busy = false
                progress = -1f
            }
        }
    }

    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            runOperation {
                var completed = 0
                for (uri in uris) {
                    currentCoroutineContext().ensureActive()
                    message = "准备上传 ${completed + 1}/${uris.size}"
                    val upload = withContext(Dispatchers.IO) { prepareUpload(context, uri) }
                    try {
                        var lastProgressAt = 0L
                        val source = CloudUploadSource(upload.first, upload.second, context.contentResolver.getType(uri) ?: "application/octet-stream") { sent, total ->
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (sent == total || now - lastProgressAt >= 150) {
                                progress = if (total > 0) sent.toFloat() / total else 0f
                                lastProgressAt = now
                            }
                        }
                        message = "正在上传：${upload.second}（${completed + 1}/${uris.size}）"
                        features.upload(parentId, source)
                        completed++
                    } finally {
                        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { upload.first.delete() }
                        onRefresh()
                    }
                }
                message = "已完成 $completed 个文件上传"
            }
        }
    }

    fun openShare() {
        runOperation {
            try {
                val opened = features.openShare(shareLink, sharePassword)
                val files = features.listShare(opened, opened.rootId)
                session = opened
                path = listOf(opened.rootId to "分享根目录")
                remoteFiles = files
            } finally {
                autoOpening = false
            }
        }
    }

    fun browsePersonal(next: List<Pair<String, String>>) {
        runOperation {
            personalItems = features.listPersonalFiles(next.last().first).map { it.toBrowserResource() }
            path = next
        }
    }

    val personalRoot = listOf(parentId to currentLabel)
    val spaceTitle = if (features.provider == "alipan") "相册" else "家庭空间"
    val spaceRoot = listOf("spaces" to "全部空间")
    fun browseSpace(next: List<Pair<String, String>>) {
        if (next.size == 1 && space != null) {
            space = null
            path = emptyList()
            remoteFiles = emptyList()
            message = ""
            return
        }
        runOperation {
            if (next.size == 1) {
                spaces = features.listSpaces()
            } else {
                val candidate = space ?: spaces.first { it.id == next[1].first }
                val folder = if (next.size > 2) next.last().first else if (features.provider == "alipan") "root" else ""
                remoteFiles = features.listSpace(candidate, folder)
                space = candidate
                path = next
            }
        }
    }

    // 夸克/UC 登录态可直连分享文件，其它情况仍走「转存后播放/下载」
    val directShareEnabled = features.provider in setOf("quark", "uc") && isLoggedIn
    val sharePlayFragment = if (features.provider == "uc") "#ucPlay=true#" else "#quarkPlay=true#"

    fun download(url: String, file: CloudRemoteFile) {
        val host = Uri.parse(url).host.orEmpty()
        val referer = when (features.provider) {
            "alipan" -> com.fluxplayer.app.core.data.aliyun.AliyunAuthProvider.PLAY_REFERER
            "cloud189" -> "https://cloud.189.cn/"
            "yun139" -> "https://yun.139.com/"
            "uc" -> "https://drive.uc.cn/"
            "quark" -> "https://pan.quark.cn/"
            else -> "https://yun.123pan.cn/"
        }
        val headers = mapOf("Referer" to referer, "User-Agent" to "Mozilla/5.0") +
            com.fluxplayer.app.core.common.CloudPlayHeaders.getHeaders(host).filterKeys { !it.equals("Authorization", true) }
        val name = file.name.replace('/', '_').replace('\\', '_').ifBlank { "下载文件" }
        com.fluxplayer.app.core.common.CloudDownloadHelper(context).downloadFile(url, name, headers = headers)
        message = "已加入系统下载：$name"
    }

    LaunchedEffect(action) {
        when (action) {
            CloudFeatureAction.Import -> if (autoOpening) openShare()
            CloudFeatureAction.Upload -> uploadPicker.launch(arrayOf("*/*"))
            CloudFeatureAction.Create -> if (!currentItemsComplete) browsePersonal(personalRoot)
            CloudFeatureAction.Spaces -> browseSpace(spaceRoot)
            CloudFeatureAction.Account -> runOperation { usage = features.accountUsage() }
            else -> Unit
        }
    }

    fun stopOrClose() {
        if (busy) {
            job?.cancel()
            message = "已停止，请刷新网盘确认已完成的操作"
        } else {
            onDismiss()
        }
    }

    @Composable
    fun status() {
        if (busy) {
            // 与全站一致的加载动画：不确定进度用形状变换，确定进度仍用进度条
            FluxLinearProgressIndicator(progress = progress.takeIf { it >= 0f }, modifier = Modifier.fillMaxWidth())
        }
        if (message.isNotBlank()) Text(message, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }

    when {
        action == CloudFeatureAction.Upload -> CloudFeatureForm(
            title = "上传文件",
            onDismiss = ::stopOrClose,
            confirmLabel = if (busy) "停止上传" else "完成",
            onConfirm = ::stopOrClose,
        ) {
            Text("上传至当前网盘目录", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            status()
            if (!busy) TextButton(onClick = { uploadPicker.launch(arrayOf("*/*")) }) { Text("选择文件") }
        }
        action == CloudFeatureAction.Account -> CloudFeatureForm(
            title = "账号容量",
            onDismiss = ::stopOrClose,
            confirmLabel = "完成",
            onConfirm = ::stopOrClose,
        ) {
            usage?.let { account ->
                Text(account.name, style = MaterialTheme.typography.titleMedium)
                Text(android.text.format.Formatter.formatFileSize(context, account.usedBytes), style = MaterialTheme.typography.headlineMedium)
                Text("已使用 · 共 ${android.text.format.Formatter.formatFileSize(context, account.totalBytes)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (account.totalBytes > 0) LinearProgressIndicator(progress = { (account.usedBytes.toFloat() / account.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            status()
        }
        action == CloudFeatureAction.Playback -> CloudFeatureForm(
            title = "播放设置",
            onDismiss = onDismiss,
            confirmLabel = "完成",
            onConfirm = onDismiss,
        ) {
            if (features.provider == "quark") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("优先原画", style = MaterialTheme.typography.titleSmall)
                        Text("播放时优先使用快传原画链接", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(preferOriginal, {
                        preferOriginal = it
                        playbackPreferences.edit().putBoolean("prefer_original_playback", it).apply()
                        com.fluxplayer.app.core.common.CloudPlaylistCache.clearResolvedUrls(features.provider)
                    })
                }
            } else {
                Text(if (tvAuthorized) "TV 播放已授权" else "授权 TV 播放", style = MaterialTheme.typography.titleMedium)
                Text("授权后优先使用最高可用画质。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { showTvAuthorization = true }) { Text(if (tvAuthorized) "重新授权" else "扫码授权") }
                if (tvAuthorized) {
                    TextButton(onClick = {
                        tvService.clearAuthorization()
                        tvAuthorized = false
                    }) { Text("撤销授权") }
                }
            }
        }
        importing && session == null && !autoOpening -> CloudFeatureForm(
            title = "打开分享链接",
            onDismiss = ::stopOrClose,
            dismissLabel = if (busy) "停止" else "取消",
            confirmLabel = if (busy) "正在打开…" else "打开分享",
            confirmEnabled = !busy && shareLink.isNotBlank(),
            onConfirm = ::openShare,
        ) {
            Text("粘贴分享链接，浏览其中的文件", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = shareLink,
                onValueChange = {
                    if (shareLink == initialShareLink && sharePassword == initialSharePassword) sharePassword = ""
                    shareLink = it
                },
                label = { Text("分享链接") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                minLines = 2,
                maxLines = 4,
            )
            OutlinedTextField(sharePassword, { sharePassword = it }, label = { Text("提取码（选填）") }, modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
            status()
        }
        importing -> {
            val filesById = remember(remoteFiles) { remoteFiles.associateBy { it.id } }
            CloudDirectoryDialog(
                title = if (providerName.isBlank()) "分享文件" else "$providerName · 分享",
                resources = remoteFiles.browserResources(),
                path = path.ifEmpty { listOf("" to "分享根目录") },
                busy = busy || autoOpening,
                message = message,
                initialSortKey = initialSortKey,
                onNavigate = { next ->
                    runOperation {
                        remoteFiles = features.listShare(checkNotNull(session), next.last().first)
                        path = next
                    }
                },
                onClose = onDismiss,
                onStop = { if (session == null) onDismiss() else stopOrClose() },
                onSearch = { showSearch = true },
                selectable = isLoggedIn,
                fileActions = if (!isLoggedIn) null else ({ item ->
                    val file = filesById.getValue(item.path)
                    val media = item.isVideo || item.isAudio
                    val actionLabel = if (media) "播放" else "下载"
                    val label = if (directShareEnabled) actionLabel else "转存并$actionLabel"
                    listOf(label to {
                        runOperation {
                            val opened = checkNotNull(session)
                            val source = if (directShareEnabled) features.shareDirectSource(opened, file) else null
                            if (source != null) {
                                if (media) onPlay(Uri.parse(source.url + sharePlayFragment), file.name) else download(source.url, file)
                            } else {
                                val (id, url) = features.transferAndResolve(opened, file, target, forPlayback = media)
                                onRefresh()
                                if (media) {
                                    val uri = Uri.Builder().scheme("cloud").authority(features.provider).appendQueryParameter("account", features.accountId).appendPath(id).appendQueryParameter("extra_parent", target).appendQueryParameter("file_name", file.name).build()
                                    onPlay(uri, file.name)
                                } else {
                                    download(url, file)
                                }
                                if (directShareEnabled) message = "直链不可用，已转存后$actionLabel"
                            }
                        }
                    })
                }),
                bottomBar = if (!isLoggedIn || session == null) null else ({ selection ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("保存到", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(targetLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(enabled = !busy, onClick = {
                            runOperation {
                                folders = features.listFolders(features.rootId)
                                targetPath = listOf(features.rootId to "根目录")
                                choosingTarget = true
                            }
                        }) { Text("更改") }
                        if (selection.active) {
                            Button(enabled = !busy, onClick = {
                                val chosen = remoteFiles.filter { selection.containsPath(it.id) }
                                runOperation {
                                    val confirmed = features.saveShareConfirmed(checkNotNull(session), chosen, target)
                                    selection.clear()
                                    onRefresh()
                                    message = if (confirmed) "转存完成" else "已提交转存，目录索引稍后更新，请稍后刷新查看"
                                }
                            }) { Text("转存 (${selection.count})") }
                        }
                    }
                }),
            )
        }
        action == CloudFeatureAction.Create -> CloudDirectoryDialog(
            title = "选择分享文件",
            resources = personalItems,
            path = path.ifEmpty { personalRoot },
            initialSortKey = initialSortKey,
            busy = busy,
            message = if (personalItems.isEmpty() || configuringShare) "" else message,
            error = message.takeIf { personalItems.isEmpty() && it.isNotBlank() },
            onNavigate = ::browsePersonal,
            onClose = onDismiss,
            onStop = ::stopOrClose,
            selectable = true,
            bottomBar = { selection ->
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && selection.active,
                    onClick = {
                        selected = personalItems.filter(selection::contains).map { CloudRemoteFile(it.path, it.name, it.isDirectory, it.size) }
                        configuringShare = true
                    },
                ) { Text("下一步（${selection.count}）") }
            },
        )
        action == CloudFeatureAction.Spaces -> {
            val filesById = remember(remoteFiles) { remoteFiles.associateBy { it.id } }
            val spaceItems = remember(spaces) { spaces.map { WebDavResource(it.name, it.id, true) } }
            CloudDirectoryDialog(
                title = spaceTitle,
                resources = if (space == null) spaceItems else remoteFiles.browserResources(),
                path = path.ifEmpty { spaceRoot },
                initialSortKey = initialSortKey,
                busy = busy,
                message = message,
                onNavigate = ::browseSpace,
                onClose = onDismiss,
                onStop = ::stopOrClose,
                onSearch = if (space == null) null else ({ showSearch = true }),
                fileActions = { item ->
                    val file = filesById.getValue(item.path)
                    val activeSpace = checkNotNull(space)
                    buildList {
                        if (item.isVideo || item.isAudio) {
                            add("播放" to { runOperation { onPlay(features.spaceFileUri(activeSpace, file), file.name) } })
                        }
                        add("下载" to { runOperation { download(features.resolveSpaceFile(activeSpace, file), file) } })
                    }
                },
            )
        }
    }

    if (showSearch) {
        CloudSearchDialog(
            features, onPlay, onDismiss = { showSearch = false },
            rootId = if (importing) checkNotNull(session).rootId else if (features.provider == "alipan") "root" else "",
            rootLabel = if (importing) "分享" else checkNotNull(space).name,
            historyScope = if (importing) "share:${checkNotNull(session).id}" else "space:${checkNotNull(space).id}",
            readDirectory = { directory -> if (importing) features.listShare(checkNotNull(session), directory) else features.listSpace(checkNotNull(space), directory) },
            canAccessFiles = !importing || isLoggedIn,
            playLabel = if (importing && !directShareEnabled) "转存并播放" else "播放",
            downloadLabel = if (importing && !directShareEnabled) "转存并下载" else "下载",
            resolvePlay = { file ->
                if (importing) {
                    val source = if (directShareEnabled) features.shareDirectSource(checkNotNull(session), file) else null
                    if (source != null) {
                        Uri.parse(source.url + sharePlayFragment)
                    } else {
                        val (id, _) = features.transferAndResolve(checkNotNull(session), file, target)
                        onRefresh()
                        Uri.Builder().scheme("cloud").authority(features.provider).appendQueryParameter("account", features.accountId).appendPath(id).appendQueryParameter("extra_parent", target).appendQueryParameter("file_name", file.name).build()
                    }
                } else {
                    features.spaceFileUri(checkNotNull(space), file)
                }
            },
            resolveDownload = { file ->
                if (importing) {
                    val source = if (directShareEnabled) features.shareDirectSource(checkNotNull(session), file) else null
                    source?.url ?: features.transferAndResolve(checkNotNull(session), file, target, forPlayback = false).second.also { onRefresh() }
                } else {
                    features.resolveSpaceFile(checkNotNull(space), file)
                }
            },
        )
    }

    if (configuringShare) {
        val share = createdShare
        CloudFeatureForm(
            title = if (share == null) "创建分享" else "分享已创建",
            onDismiss = {
                if (busy) {
                    job?.cancel()
                } else {
                    configuringShare = false
                    createdShare = null
                }
            },
            dismissLabel = if (busy) "停止" else "取消",
            confirmLabel = if (share == null) (if (busy) "正在创建…" else "创建分享") else "复制分享链接",
            confirmEnabled = !busy && (share != null || title.isNotBlank()),
            onConfirm = {
                if (share == null) {
                    runOperation { createdShare = features.createShare(selected, CloudShareOptions(title, expiry, password)) }
                } else {
                    val text = share.url + if (share.password.isNotBlank()) " 提取码：${share.password}" else ""
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("网盘分享", text))
                    message = "分享链接已复制"
                    configuringShare = false
                    createdShare = null
                }
            },
        ) {
            if (share == null) {
                Text("已选择 ${selected.size} 个文件或文件夹", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(title, { title = it }, label = { Text("分享名称") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("有效期", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val choices = if (features.provider == "cloud189") listOf(null, 1, 7) else listOf(null, 1, 7, 30)
                    choices.forEach { days -> FilterChip(selected = expiry == days, enabled = !busy, onClick = { expiry = days }, label = { Text(days?.let { "$it 天" } ?: "永久") }) }
                }
                if (features.provider !in setOf("yun139", "cloud189")) OutlinedTextField(password, { password = it }, label = { Text("提取码（选填）") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth()) else Text("提取码由网盘自动生成", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SelectionContainer { Text(share.url, style = MaterialTheme.typography.bodyLarge) }
                        if (share.password.isNotBlank()) Text("提取码  ${share.password}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            status()
        }
    }
    if (choosingTarget) {
        CloudDirectoryDialog(
            title = "选择转存目录",
            resources = folders.browserResources(),
            initialSortKey = initialSortKey,
            path = targetPath,
            busy = busy,
            message = message,
            onNavigate = { next ->
                runOperation {
                    folders = features.listFolders(next.last().first)
                    targetPath = next
                }
            },
            onStop = ::stopOrClose,
            onClose = { choosingTarget = false },
            bottomBar = {
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    target = targetPath.last().first
                    targetLabel = targetPath.joinToString(" / ") { it.second }
                    choosingTarget = false
                }) { Text("保存到此目录") }
            },
        )
    }
    if (showTvAuthorization) {
        UcTvAuthorizationDialog(tvService) {
            showTvAuthorization = false
            tvAuthorized = tvService.isAuthorized()
        }
    }
}

private suspend fun prepareUpload(context: Context, uri: Uri): Pair<File, String> {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: "上传文件"
    val file = File.createTempFile("cloud-upload-", ".tmp", context.cacheDir)
    try {
        val coroutine = currentCoroutineContext()
        resolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutine.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        } ?: error("无法读取所选文件")
        return file to name
    } catch (error: Throwable) {
        file.delete()
        throw error
    }
}
