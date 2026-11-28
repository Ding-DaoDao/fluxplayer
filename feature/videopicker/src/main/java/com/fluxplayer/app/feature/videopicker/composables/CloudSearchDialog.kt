package com.fluxplayer.app.feature.videopicker.composables

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.data.cloud.CloudDirectorySearchCache
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.CloudSearchCategory
import com.fluxplayer.app.core.data.cloud.CloudSearchProgress
import com.fluxplayer.app.core.data.cloud.searchCloudWithFallback
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.components.MediaAlertDialog
import com.fluxplayer.app.core.ui.components.MediaDropdownMenu
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.components.MediaPageLoading
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.core.ui.theme.LocalMediaScrollBottomPadding
import com.fluxplayer.app.core.ui.theme.sectionDivider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private data class CloudSearchRowItem(
    val file: CloudRemoteFile,
    val resource: WebDavResource,
    val folderPath: String,
    val isMedia: Boolean,
)

private fun CloudRemoteFile.toRowItem(folderPath: String): CloudSearchRowItem {
    val resource = WebDavResource(
        name = name,
        path = id,
        isDirectory = directory,
        size = size,
        lastModified = lastModified,
        createdAt = lastModified,
        thumbnailUrl = thumbnailUrl,
    )
    return CloudSearchRowItem(
        file = this,
        resource = resource,
        folderPath = folderPath,
        isMedia = !directory && (resource.isAudio || resource.isVideo),
    )
}

@Composable
internal fun CloudSearchDialog(
    features: CloudProviderFeatures,
    onPlay: (Uri, String?) -> Unit,
    onDismiss: () -> Unit,
    rootId: String = features.rootId,
    rootLabel: String = "网盘",
    readDirectory: (suspend (String) -> List<CloudRemoteFile>)? = null,
    resolvePlay: (suspend (CloudRemoteFile) -> Uri)? = null,
    resolveDownload: (suspend (CloudRemoteFile) -> String)? = null,
    canAccessFiles: Boolean = true,
    playLabel: String = "播放",
    downloadLabel: String = "下载",
    embedded: Boolean = false,
    queryRequest: String? = null,
    requestId: Int = 0,
    directoryCache: CloudDirectorySearchCache? = null,
    categoryRequest: CloudSearchCategory? = null,
    sessionKeyRequest: String? = null,
    historyScope: String = "personal",
    videoProgress: Map<String, CloudVideoProgress> = emptyMap(),
) {
    val colors = FluxTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(CloudSearchProgress(emptyList(), 0, 0, 0)) }
    var busy by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val isPersonalDrive = readDirectory == null
    val effectiveReadDirectory: suspend (String) -> List<CloudRemoteFile> = readDirectory ?: features::listPersonalFiles
    var message by remember { mutableStateOf("") }
    var folderError by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var folders by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var lastFolder by remember { mutableStateOf<Pair<String, String>?>(null) }
    val folderListings = remember { mutableStateMapOf<String, List<CloudRemoteFile>>() }
    val folderListStates = remember { mutableStateMapOf<String, LazyListState>() }
    val searchListState = rememberLazyListState()
    val sessionKey = sessionKeyRequest ?: features.searchSessionKey()
    val history = rememberSearchHistory("$sessionKey:$historyScope")
    var category by remember(sessionKey) { mutableStateOf(categoryRequest ?: CloudSearchCategory.All) }
    var showIssues by remember { mutableStateOf(false) }
    val cache = directoryCache ?: remember(sessionKey, rootId, rootLabel) { CloudDirectorySearchCache() }
    var operation by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val bottomPadding = maxOf(24.dp, LocalMediaScrollBottomPadding.current)
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    fun run(
        replace: Boolean = false,
        isSearch: Boolean = false,
        forFolder: Boolean = false,
        block: suspend () -> Unit,
    ) {
        if (busy && !replace) return
        if (replace) job?.cancel()
        val generation = ++operation
        busy = true
        searching = isSearch
        if (forFolder) folderError = "" else message = ""
        job = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val text = error.message ?: "操作失败，请重试"
                if (forFolder) folderError = text else message = text
            } finally {
                if (generation == operation) {
                    busy = false
                    searching = false
                }
            }
        }
    }

    fun search(refresh: Boolean = false) {
        if (query.isBlank() && category == CloudSearchCategory.All) {
            job?.cancel()
            operation++
            busy = false
            searching = false
            progress = CloudSearchProgress(emptyList(), 0, 0, 0)
            message = ""
            folders = emptyList()
            return
        }
        if (refresh) {
            cache.clear()
            folderListings.clear()
        }
        if (!embedded) history.remember(query)
        keyboard?.hide()
        folders = emptyList()
        folderError = ""
        val keyword = query
        val selectedCategory = category
        val expectedSession = features.searchSessionKey()
        val canUseRemote = isPersonalDrive && features.supportsRemoteSearch(rootId)
        val remotePage: (suspend (String, String?) -> com.fluxplayer.app.core.data.cloud.CloudRemoteSearchPage)? =
            if (canUseRemote) {
                { q, cursor -> features.searchPersonalPage(q, rootId, selectedCategory, cursor) }
            } else {
                null
            }
        progress = CloudSearchProgress(emptyList(), 0, 0, 0, serverSearch = remotePage != null && keyword.isNotBlank())
        run(replace = true, isSearch = true) {
            val result = searchCloudWithFallback(
                query = keyword,
                root = rootId,
                rootLabel = rootLabel,
                read = effectiveReadDirectory,
                onProgress = { progress = it },
                cache = cache,
                category = selectedCategory,
                validate = {
                    check(features.searchSessionKey() == expectedSession) { "账号或盘空间已变化，请重新搜索" }
                },
                remoteSearchPage = remotePage,
            )
            message = when {
                result.limited -> "已达到搜索上限，显示已找到的结果"
                result.failedFolders > 0 -> if (result.serverSearch) "搜索部分完成，后续分页加载失败" else "搜索完成，${result.failedFolders} 个目录未能读取"
                else -> "搜索完成，共找到 ${result.hits.size} 项"
            }
        }
    }

    // 立即切入目标目录浮层（命中缓存零等待，未命中时在目录层内异步加载），返回一步直达原搜索结果并保留滚动位置。
    fun openFolder(targetId: String, label: String, resetStack: Boolean) {
        val entry = targetId to label
        lastFolder = entry
        folderError = ""
        folders = if (resetStack || folders.isEmpty()) listOf(entry) else folders + entry
        val cached = folderListings[targetId] ?: cache.get(targetId)?.also { folderListings[targetId] = it }
        if (cached != null) return
        run(replace = true, forFolder = true) {
            val listing = effectiveReadDirectory(targetId)
            cache.put(targetId, listing)
            folderListings[targetId] = listing
        }
    }

    fun browse(file: CloudRemoteFile) = openFolder(file.id, file.name, resetStack = false)

    fun openParentFolder(file: CloudRemoteFile, path: String) = openFolder(file.parentId, path, resetStack = true)

    fun playFile(file: CloudRemoteFile) {
        if (resolvePlay == null) {
            val uri = Uri.Builder().scheme("cloud").authority(features.provider)
                .appendQueryParameter("account", features.accountId)
                .appendPath(file.id)
                .appendQueryParameter("extra_parent", file.parentId)
                .appendQueryParameter("file_name", file.name)
                .build()
            onPlay(uri, file.name)
            return
        }
        run(replace = true, forFolder = folders.isNotEmpty()) {
            onPlay(resolvePlay.invoke(file), file.name)
        }
    }

    fun downloadFile(file: CloudRemoteFile) = run(replace = true, forFolder = folders.isNotEmpty()) {
        val url = resolveDownload?.invoke(file) ?: features.resolvePersonalDownload(file)
        com.fluxplayer.app.core.common.CloudDownloadHelper(context).downloadFile(
            url,
            file.name.replace('/', '_').replace('\\', '_'),
            headers = features.downloadHeadersFor(url),
        )
        val tip = "已加入系统下载：${file.name}"
        if (folders.isNotEmpty()) folderError = tip else message = tip
    }

    LaunchedEffect(queryRequest, requestId, categoryRequest, rootId, sessionKey) {
        if (queryRequest != null) {
            category = categoryRequest ?: category
            query = queryRequest
            search()
        }
    }

    if (showIssues) {
        MediaAlertDialog(
            onDismissRequest = { showIssues = false },
            title = { Text("未能读取的目录") },
            text = {
                LazyColumn {
                    items(progress.issues, key = { "${it.path}|${it.message}" }) { issue ->
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(issue.path, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                            Text(issue.message, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showIssues = false }) { Text("关闭") } },
        )
    }

    val handleBack: () -> Unit = {
        if (busy && !searching) {
            job?.cancel()
            operation++
            busy = false
        }
        folderError = ""
        if (folders.size > 1) {
            val previous = folders.dropLast(1)
            val target = previous.last()
            lastFolder = target
            folders = previous
            val targetId = target.first
            if (folderListings[targetId] == null) {
                val cached = cache.get(targetId)
                if (cached != null) {
                    folderListings[targetId] = cached
                } else {
                    run(replace = true, forFolder = true) {
                        val listing = effectiveReadDirectory(targetId)
                        cache.put(targetId, listing)
                        folderListings[targetId] = listing
                    }
                }
            }
        } else if (folders.isNotEmpty()) {
            folders = emptyList()
        } else {
            onDismiss()
        }
    }

    val stopSearch: () -> Unit = {
        job?.cancel()
        operation++
        busy = false
        searching = false
        message = "已停止搜索，保留已找到的结果"
    }

    // 设备返回键优先级：在文件夹内始终直接退回搜索结果；在搜索结果页且正在搜索时先停止搜索，再次返回关闭搜索。
    val handleDeviceBack: () -> Unit = {
        when {
            folders.isNotEmpty() -> handleBack()
            busy && searching -> stopSearch()
            else -> onDismiss()
        }
    }

    val searchRowItems = remember(progress.hits) {
        progress.hits.map { it.file.toRowItem(it.folderPath) }
    }

    CloudSearchSurface(
        embedded = embedded,
        title = "搜索网盘",
        subtitle = folders.lastOrNull()?.second ?: "搜索${rootLabel}中的文件和文件夹",
        busy = folders.isEmpty() && busy && searching,
        onBack = handleDeviceBack,
        onStop = stopSearch,
        onClose = onDismiss,
        showBusyIndicator = false,
        bottomBar = {},
    ) {
        if (!embedded && folders.isEmpty()) {
            CloudSearchInputBar(
                query = query,
                onQueryChange = {
                    query = it
                    if (it.isBlank()) search()
                },
                onSubmit = { search() },
                onClear = {
                    query = ""
                    search()
                },
                canSubmit = query.isNotBlank() || category != CloudSearchCategory.All,
                placeholder = "文件名关键词",
                autoFocus = true,
            )
            CloudSearchFilterBar(
                category = category,
                onCategory = {
                    category = it
                    search()
                },
            )
            HorizontalDivider(color = sectionDivider().copy(alpha = 0.55f))
        }

        val standaloneIdle = !embedded && folders.isEmpty() && progress.folders == 0 && !busy && message.isBlank()

        // 底层常驻搜索结果列表（保留 LazyListState 与已组合条目），进入文件夹时浮层平滑盖上，返回零重建零卡顿。
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (standaloneIdle) {
                CloudSearchHistoryPane(
                    history = history,
                    onHistory = {
                        query = it
                        search()
                    },
                    providerLabel = rootLabel,
                    bottomPadding = bottomPadding,
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AnimatedVisibility(
                            visible = busy && searching,
                            enter = fadeIn(tween(140)) + expandHorizontally(tween(160, easing = EaseOutCubic)),
                            exit = fadeOut(tween(110)) + shrinkHorizontally(tween(140, easing = EaseOutCubic)),
                        ) {
                            MediaLoadingIndicator(Modifier.size(16.dp))
                        }
                        Text(
                            text = if (busy && searching) {
                                if (progress.serverSearch) "正在服务端搜索 · 已找到 ${progress.hits.size} 项"
                                else "已搜索 ${progress.folders} 个目录 · 找到 ${progress.hits.size} 项"
                            } else {
                                message.ifBlank { "输入关键词，开始搜索" }
                            },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (progress.issues.isNotEmpty()) {
                            Surface(
                                shape = CircleShape,
                                color = colors.errorContainer.copy(alpha = 0.78f),
                                modifier = Modifier.clip(CircleShape).clickable { showIssues = true },
                            ) {
                                Text(
                                    text = "查看失败详情（${progress.failedFolders}）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                        if (embedded && busy && searching) {
                            TextButton(
                                onClick = stopSearch,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text("停止", style = MaterialTheme.typography.labelMedium) }
                        }
                        if (!busy && (query.isNotBlank() || category != CloudSearchCategory.All)) {
                            TextButton(
                                onClick = { search(refresh = true) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text("重新搜索", style = MaterialTheme.typography.labelMedium) }
                        }
                    }

                    when {
                        searchRowItems.isEmpty() && busy && searching -> Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            MediaPageLoading("正在查找文件")
                        }
                        searchRowItems.isEmpty() -> CloudSearchEmptyView(
                            title = "暂无搜索结果",
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = bottomPadding),
                        )
                        else -> LazyColumn(
                            state = searchListState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding),
                        ) {
                            items(searchRowItems, key = { "${it.file.parentId}/${it.file.id}" }) { row ->
                                val file = row.file
                                val actions = if (file.directory || !canAccessFiles) {
                                    emptyList()
                                } else {
                                    buildList {
                                        if (row.isMedia) add(playLabel to { playFile(file) })
                                        add(downloadLabel to { downloadFile(file) })
                                    }
                                }
                                CloudSearchProviderItem(
                                    file = file,
                                    resource = row.resource,
                                    playbackLabel = if (row.resource.isVideo) videoProgress[row.resource.path]?.label else null,
                                    enabled = true,
                                    folderBadge = row.folderPath,
                                    onPrimaryClick = when {
                                        file.directory -> ({ browse(file) })
                                        row.isMedia && canAccessFiles -> ({ playFile(file) })
                                        else -> null
                                    },
                                    onOpenFolder = { openParentFolder(file, row.folderPath) },
                                    actions = actions,
                                )
                            }
                        }
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = folders.isNotEmpty(),
                modifier = Modifier.fillMaxSize(),
                enter = slideInHorizontally(tween(200, easing = EaseOutCubic)) { it / 3 } + fadeIn(tween(160, easing = EaseOutCubic)),
                exit = slideOutHorizontally(tween(160, easing = EaseOutCubic)) { it / 3 } + fadeOut(tween(130, easing = EaseOutCubic)),
            ) {
                val activeEntry = folders.lastOrNull() ?: lastFolder
                val activeDepth = folders.size.coerceAtLeast(1)
                Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
                    Column(Modifier.fillMaxSize()) {
                        if (embedded && activeEntry != null) {
                            Surface(color = colors.surfaceContainerLow) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = handleBack,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Icon(NextIcons.ArrowBack, null, Modifier.size(16.dp).padding(end = 4.dp))
                                        Text("返回", style = MaterialTheme.typography.labelLarge)
                                    }
                                    Text(
                                        text = activeEntry.second,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (folderError.isNotBlank()) {
                            Text(
                                text = folderError,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                        if (activeEntry != null) {
                            val dirTween = tween<IntOffset>(200, easing = EaseOutCubic)
                            val dirAlpha = tween<Float>(160, easing = EaseOutCubic)
                            AnimatedContent(
                                targetState = activeEntry.first to activeDepth,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                transitionSpec = {
                                    if (targetState.second >= initialState.second) {
                                        slideInHorizontally(dirTween) { it / 4 } + fadeIn(dirAlpha) togetherWith
                                            slideOutHorizontally(dirTween) { -it / 4 } + fadeOut(dirAlpha)
                                    } else {
                                        slideInHorizontally(dirTween) { -it / 4 } + fadeIn(dirAlpha) togetherWith
                                            slideOutHorizontally(dirTween) { it / 4 } + fadeOut(dirAlpha)
                                    }.using(SizeTransform(clip = false))
                                },
                                label = "CloudSearchFolderDrill",
                            ) { (folderId, _) ->
                                val listing = folderListings[folderId]
                                val folderRows = remember(listing) {
                                    listing?.map { it.toRowItem("") }
                                }
                                val listState = remember(folderId) {
                                    folderListStates.getOrPut(folderId) { LazyListState() }
                                }
                                when {
                                    folderRows == null && busy -> Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MediaPageLoading("正在读取目录")
                                    }
                                    folderRows.isNullOrEmpty() -> CloudSearchEmptyView(
                                        title = "此目录暂无文件",
                                        modifier = Modifier.fillMaxSize().padding(bottom = bottomPadding),
                                    )
                                    else -> LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding),
                                    ) {
                                        items(folderRows, key = { "${it.file.parentId}/${it.file.id}" }) { row ->
                                            val file = row.file
                                            val actions = if (file.directory || !canAccessFiles) {
                                                emptyList()
                                            } else {
                                                buildList {
                                                    if (row.isMedia) add(playLabel to { playFile(file) })
                                                    add(downloadLabel to { downloadFile(file) })
                                                }
                                            }
                                            CloudSearchProviderItem(
                                                file = file,
                                                resource = row.resource,
                                                playbackLabel = if (row.resource.isVideo) videoProgress[row.resource.path]?.label else null,
                                                enabled = true,
                                                folderBadge = null,
                                                onPrimaryClick = when {
                                                    file.directory -> ({ browse(file) })
                                                    row.isMedia && canAccessFiles -> ({ playFile(file) })
                                                    else -> null
                                                },
                                                onOpenFolder = null,
                                                actions = actions,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudSearchEmptyView(title: String, modifier: Modifier = Modifier) {
    val colors = FluxTheme.colorScheme
    Box(modifier = modifier.padding(32.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = NextIcons.FolderOutline,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = colors.onSurfaceVariant.copy(alpha = 0.45f),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** 复用各网盘浏览页 ItemCard 样式：完整保留 FileTypeIcon/缩略图、字幕与主题适配。 */
@Composable
private fun CloudSearchProviderItem(
    file: CloudRemoteFile,
    resource: WebDavResource,
    playbackLabel: String?,
    enabled: Boolean,
    folderBadge: String?,
    onPrimaryClick: (() -> Unit)?,
    onOpenFolder: (() -> Unit)?,
    actions: List<Pair<String, () -> Unit>>,
    modifier: Modifier = Modifier,
) {
    val colors = FluxTheme.colorScheme
    var expanded by remember(file.id) { mutableStateOf(false) }
    ItemCard(
        item = resource,
        playbackLabel = playbackLabel,
        enabled = enabled && (onPrimaryClick != null || actions.isNotEmpty()),
        onClick = {
            if (onPrimaryClick != null) onPrimaryClick() else expanded = true
        },
        modifier = modifier,
        subtitleFooter = if (!folderBadge.isNullOrBlank() && onOpenFolder != null) {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled, onClick = onOpenFolder)
                        .padding(end = 6.dp, top = 1.dp, bottom = 1.dp)
                        .semantics { contentDescription = "打开所在文件夹：${file.name}" },
                ) {
                    Icon(
                        imageVector = NextIcons.FolderOutline,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = colors.primary.copy(alpha = 0.85f),
                    )
                    Text(
                        text = folderBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            null
        },
        trailingContent = {
            if (actions.isNotEmpty()) {
                Box {
                    IconButton(onClick = { expanded = true }, enabled = enabled) {
                        Icon(NextIcons.MoreVert, "${file.name} 的更多操作", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                    }
                    MediaDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        actions.forEach { (label, action) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    expanded = false
                                    action()
                                },
                            )
                        }
                    }
                }
            }
            if (file.directory && onPrimaryClick != null) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ChevronRight, "打开文件夹", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                }
            }
        },
    )
}

/** 根目录内直接显示搜索结果，分享和空间仍复用独立浏览页。 */
@Composable
private fun CloudSearchSurface(
    embedded: Boolean,
    title: String,
    subtitle: String,
    busy: Boolean,
    onBack: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    showBusyIndicator: Boolean,
    bottomBar: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (embedded) {
        BackHandler { if (busy) onStop() else onBack() }
        Column(Modifier.fillMaxSize()) { content() }
    } else {
        CloudFeatureBrowser(title, subtitle, busy, onBack, onClose, onStop, showBusyIndicator, bottomBar = bottomBar, content = content)
    }
}
