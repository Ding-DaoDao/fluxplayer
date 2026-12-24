package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.data.cloud.CloudDirectorySearchCache
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.CloudSearchCategory
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.CancelButton
import com.fluxplayer.app.core.ui.components.DoneButton
import com.fluxplayer.app.core.ui.components.FluxNotificationBanner
import com.fluxplayer.app.core.ui.components.FluxNotificationState
import com.fluxplayer.app.core.ui.components.MediaDropdownMenu as DropdownMenu
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.components.MediaPullToRefreshBox as PullToRefreshBox
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.LocalMediaBackdrop
import com.fluxplayer.app.core.ui.theme.LocalMediaScrollBottomPadding
import com.fluxplayer.app.core.ui.theme.mediaGlassEnabled
import com.fluxplayer.app.feature.videopicker.DirectoryState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.flow.SharedFlow

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
internal val LocalCloudSelectionChanged = staticCompositionLocalOf<(Boolean) -> Unit> { {} }
internal val LocalCloudNavigateBack = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun <T> CloudBrowserPanel(
    items: List<WebDavResource>,
    breadcrumbs: List<T>,
    isLoading: Boolean,
    isConfigured: Boolean,
    error: String?,
    isLoadingMore: Boolean,
    onItemClick: (WebDavResource) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    breadcrumbLabel: (T) -> String,
    loginContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    reLoginRequired: Boolean = false,
    navigationStack: List<DirectoryState> = emptyList(),
    breadcrumbActions: @Composable (RowScope.() -> Unit)? = null,
    sortKey: String = "name:asc",
    onSortChange: ((String) -> Unit)? = null,
    onSortClick: (() -> Unit)? = null,
    onCreateFolder: (() -> Unit)? = null,
    providerName: String = "",
    onSettingsClick: (() -> Unit)? = null,
    onExitClick: (() -> Unit)? = null,
    onBackClick: (() -> Unit)? = LocalCloudNavigateBack.current,
    showSortMenu: Boolean = false,
    onSortMenuDismiss: () -> Unit = {},
    sortMenuContent: @Composable ColumnScope.() -> Unit = {},
    playbackHistory: List<PlaybackHistory> = emptyList(),
    playbackServer: WebDavServer? = null,
    cloudProviderKey: String = "",
    providerMenuItems: @Composable ((onDismiss: () -> Unit) -> Unit) = {},
    notificationEvents: SharedFlow<FluxMessageEvent>? = null,
    providerFeatures: com.fluxplayer.app.core.data.cloud.CloudProviderFeatures? = null,
    currentFolderId: String = "",
    onPlayExtraFile: (android.net.Uri, String?) -> Unit = { _, _ -> },
    isCurrentDirectoryComplete: Boolean = false,
    onAccountChanged: (() -> Unit)? = null,
    onBatchDownload: ((com.fluxplayer.app.core.data.cloud.CloudProviderFeatures, List<CloudRemoteFile>) -> Unit)? = null,
    onSelectionDownload: ((Int) -> Unit)? = null,
    onSelectionCopy: ((Int) -> Unit)? = null,
    onSelectionMove: ((Int) -> Unit)? = null,
    onSelectionDelete: ((Int) -> Unit)? = null,
    onSelectionRename: ((Int, String) -> Unit)? = null,
    onSelectionDownloadBatch: ((List<Int>) -> Unit)? = null,
    onSelectionCopyBatch: ((List<Int>) -> Unit)? = null,
    onSelectionMoveBatch: ((List<Int>) -> Unit)? = null,
    onSelectionDeleteBatch: ((List<Int>) -> Unit)? = null,
    /** 每次自增即把当前列表滚回顶部（本地重排后需要，例如切换排序）。 */
    scrollToTopSignal: Int = 0,
) {
    // 从 navigationStack 或扁平参数获取当前目录状态
    val topEntry = navigationStack.lastOrNull()
    val curItems = topEntry?.items ?: items
    val curLoading = topEntry?.isLoading ?: isLoading
    val curError = topEntry?.error ?: error
    var showAccounts by remember { mutableStateOf(false) }
    val recoveryRequired by com.fluxplayer.app.core.data.cloud.CloudAccountStore.recoveryRequired.collectAsStateWithLifecycle()
    val accountRevisions by com.fluxplayer.app.core.data.cloud.CloudAccountStore.revisions.collectAsStateWithLifecycle()
    val initialRevision = remember(cloudProviderKey) { accountRevisions[cloudProviderKey] ?: 0L }
    val revision = accountRevisions[cloudProviderKey] ?: 0L
    LaunchedEffect(revision, cloudProviderKey) {
        if (revision != initialRevision) onAccountChanged?.invoke()
    }
    if (showAccounts) CloudAccountsDialog(cloudProviderKey) { showAccounts = false }
    var showExitConfirm by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val entryShare = LocalCloudShareLink.current
    var importSeed by remember(cloudProviderKey, revision) { mutableStateOf(entryShare?.takeIf { it.provider == providerFeatures?.provider }) }
    var featureAction by remember(cloudProviderKey, revision) { mutableStateOf<CloudFeatureAction?>(null) }

    val searchSession = providerFeatures?.searchSessionKey().orEmpty()
    var searchVisible by remember(searchSession, currentFolderId, isConfigured) { mutableStateOf(false) }
    var searchQuery by remember(searchSession, isConfigured) { mutableStateOf("") }
    var submittedQuery by remember(searchSession, isConfigured) { mutableStateOf<String?>(null) }
    var entireDrive by remember(searchSession) { mutableStateOf(true) }
    var category by remember(searchSession) { mutableStateOf(CloudSearchCategory.All) }
    val history = rememberSearchHistory(searchSession + ":personal")
    var searchRequest by remember(providerFeatures, isConfigured) { mutableIntStateOf(0) }
    val searchCache = remember(searchSession, isConfigured) { CloudDirectorySearchCache() }
    val keyboard = LocalSoftwareKeyboardController.current
    val batchSelection = if (providerFeatures != null && isConfigured) {
        rememberCloudBatchSelection(providerFeatures, currentFolderId, curItems, isCurrentDirectoryComplete && !curLoading && curError == null) {
            searchCache.clear()
            onRefresh()
        }
    } else {
        null
    }
    val selection = remember(batchSelection, cloudProviderKey, revision, currentFolderId, breadcrumbs, isConfigured, reLoginRequired) { CloudBrowserSelection(batchSelection) }
    val onSelectionChanged by rememberUpdatedState(LocalCloudSelectionChanged.current)
    val showSelection = selection.active && submittedQuery == null && isConfigured && !reLoginRequired
    LaunchedEffect(showSelection) { onSelectionChanged(showSelection) }
    DisposableEffect(Unit) { onDispose { onSelectionChanged(false) } }
    var detailFile by remember(selection) { mutableStateOf<WebDavResource?>(null) }
    androidx.activity.compose.BackHandler(enabled = showSelection) { selection.clear() }
    val progressAccount = CloudAccountIdentity.active(cloudProviderKey)
    val videoProgress = remember(playbackHistory, cloudProviderKey, progressAccount, playbackServer) {
        cloudVideoProgress(playbackHistory, cloudProviderKey, progressAccount, playbackServer)
    }
    val batchBusy = selection.busy
    val refreshDirectory = {
        if (!batchBusy) {
            selection.clear()
            searchCache.clear()
            onRefresh()
        }
    }
    fun submitSearch() {
        if (batchBusy || searchQuery.isBlank() && category == CloudSearchCategory.All) return
        selection.clear()
        history.remember(searchQuery)
        submittedQuery = searchQuery.trim()
        searchRequest++
        keyboard?.hide()
    }
    LaunchedEffect(curItems, currentFolderId, curLoading, isCurrentDirectoryComplete, searchCache) {
        searchCache.invalidate(currentFolderId)
        if (!curLoading && curError == null && isCurrentDirectoryComplete) {
            searchCache.put(
                currentFolderId,
                curItems.map {
                    CloudRemoteFile(
                        it.path,
                        it.name,
                        it.isDirectory,
                        it.size,
                        parentId = currentFolderId,
                        thumbnailUrl = it.thumbnailUrl,
                        lastModified = it.lastModified,
                    )
                },
            )
        }
    }
    LaunchedEffect(currentFolderId) {
        searchQuery = ""
        submittedQuery = null
    }

    fun closeSearch() {
        searchVisible = false
        searchQuery = ""
        submittedQuery = null
        keyboard?.hide()
    }
    androidx.activity.compose.BackHandler(enabled = searchVisible) { closeSearch() }

    // 缓存每层目录的 LazyListState，使得返回时滚动位置保持不变
    val listStateCache = remember { mutableStateMapOf<String, androidx.compose.foundation.lazy.LazyListState>() }

    // 当栈缩小时，清理已不在栈中的 listState，避免内存泄漏
    val stackKeys = remember(navigationStack) { navigationStack.map { it.key } }
    LaunchedEffect(stackKeys) {
        val currentKeys = stackKeys.toSet()
        listStateCache.keys.filter { it !in currentKeys }.forEach { listStateCache.remove(it) }
    }

    val selectionVisibilityState = remember { MutableTransitionState(false) }
    selectionVisibilityState.targetState = showSelection
    val selectionVisibleOrAnimating = selectionVisibilityState.currentState || selectionVisibilityState.targetState
    val scrollBottomPadding = LocalMediaScrollBottomPadding.current
    val listBottomPadding by animateDpAsState(
        targetValue = if (showSelection) 176.dp else maxOf(80.dp, scrollBottomPadding),
        animationSpec = tween(220, easing = EaseOutCubic),
        label = "CloudListBottomPadding",
    )
    val errorBannerBottomPadding by animateDpAsState(
        targetValue = if (showSelection) 176.dp else scrollBottomPadding,
        animationSpec = tween(220, easing = EaseOutCubic),
        label = "CloudErrorBannerBottomPadding",
    )
    val directoryBackdrop = rememberLayerBackdrop()
    val recordDirectory = mediaGlassEnabled() && selectionVisibleOrAnimating
    Box(modifier = modifier.fillMaxSize()) {
        // 只录入底栏后方的目录内容，避免操作卡片采样自身。
        Column(
            modifier = Modifier.fillMaxSize().then(if (recordDirectory) Modifier.layerBackdrop(directoryBackdrop) else Modifier),
        ) {
            if (!isConfigured) {
                Column(Modifier.fillMaxSize().padding(bottom = scrollBottomPadding)) {
                    if (onBackClick != null || providerName.isNotBlank()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(start = if (onBackClick != null) 4.dp else 16.dp, end = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onBackClick != null) {
                                IconButton(onClick = onBackClick) {
                                    Icon(NextIcons.ArrowBack, "返回")
                                }
                            }
                            Text(
                                text = providerName,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                    if (onAccountChanged != null) TextButton(onClick = { showAccounts = true }) { Text("账号管理与恢复") }
                    Box(Modifier.weight(1f)) {
                        if (cloudProviderKey in recoveryRequired) Text("本地账号数据无法读取，请通过账号管理恢复。原数据已保留。", Modifier.padding(24.dp)) else key(revision) { loginContent() }
                    }
                    if (providerFeatures != null && providerFeatures.supportsExtendedMenu) {
                        TextButton(onClick = { featureAction = CloudFeatureAction.Import }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text("浏览分享链接")
                        }
                    }
                }
            } else {
                val searchActive = providerFeatures != null && searchVisible
                // 顶栏（普通 / 多选 / 搜索三态平滑过渡）+ 面包屑 + 排序行
                run {
                    BreadcrumbBar(
                        providerName = providerName,
                        searchActive = searchActive,
                        searchBarContent = {
                            CloudSearchInputBar(
                                query = searchQuery,
                                onQueryChange = {
                                    searchQuery = it
                                    if (it.isBlank()) submittedQuery = null
                                },
                                onSubmit = ::submitSearch,
                                onClear = {
                                    searchQuery = ""
                                    submittedQuery = null
                                },
                                canSubmit = searchQuery.isNotBlank() || category != CloudSearchCategory.All,
                                enabled = !batchBusy,
                                onBack = ::closeSearch,
                                autoFocus = true,
                            )
                        },
                        searchFilterContent = {
                            CloudSearchFilterBar(
                                category = category,
                                onCategory = {
                                    category = it
                                    if (it == CloudSearchCategory.All && searchQuery.isBlank()) {
                                        submittedQuery = null
                                    } else if (submittedQuery != null || it != CloudSearchCategory.All) {
                                        submitSearch()
                                    }
                                },
                                entireDrive = entireDrive,
                                onScope = {
                                    entireDrive = it
                                    if (submittedQuery != null) submitSearch()
                                },
                            )
                        },
                        onSettingsClick = onSettingsClick,
                        onSearchClick = if (providerFeatures != null) {
                            (
                                {
                                    selection.clear()
                                    searchVisible = true
                                }
                                )
                        } else {
                            null
                        },
                        onBackClick = if (breadcrumbs.size > 1) {
                            { if (!batchBusy) onBreadcrumbClick(breadcrumbs.lastIndex - 1) }
                        } else {
                            onBackClick
                        },
                        selection = selection,
                        items = curItems,
                        sortKey = sortKey,
                        onSortChange = onSortChange,
                        breadcrumbs = breadcrumbs,
                        breadcrumbLabel = breadcrumbLabel,
                        onNavigateToBreadcrumb = { if (!batchBusy) onBreadcrumbClick(it) },
                        onSortClick = if (batchBusy) null else onSortClick,
                        actions = breadcrumbActions,
                        showMenu = showMenu,
                        onMenuClick = if ((onExitClick != null || providerFeatures != null) && !batchBusy) ({ showMenu = true }) else null,
                        onMenuDismiss = { showMenu = false },
                        menuContent = {
                            if (onAccountChanged != null) {
                                CloudCompactMenuItem(
                                    text = "账号管理与恢复",
                                    onClick = {
                                        showMenu = false
                                        showAccounts = true
                                    },
                                    enabled = !batchBusy,
                                )
                            }
                            providerMenuItems.invoke({ showMenu = false })
                            if (providerFeatures != null) {
                                val actions = buildList {
                                    if (providerFeatures.supportsUpload) {
                                        add(CloudFeatureAction.Upload)
                                    }
                                    if (providerFeatures.supportsExtendedMenu) {
                                        add(CloudFeatureAction.Create)
                                        add(CloudFeatureAction.Import)
                                    }
                                    if (providerFeatures.provider in setOf("alipan", "yun139", "cloud189")) add(CloudFeatureAction.Spaces)
                                    if (providerFeatures.provider in setOf("alipan", "quark", "uc", "yun139")) add(CloudFeatureAction.Account)
                                    if (providerFeatures.provider in setOf("quark", "uc")) add(CloudFeatureAction.Playback)
                                }
                                if (actions.isNotEmpty()) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                                    actions.forEach { action ->
                                        CloudCompactMenuItem(
                                            text = if (action == CloudFeatureAction.Spaces && providerFeatures.provider == "alipan") "相册" else action.label,
                                            onClick = {
                                                showMenu = false
                                                featureAction = action
                                            },
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            CloudCompactMenuItem(
                                text = "退出",
                                onClick = {
                                    showMenu = false
                                    showExitConfirm = true
                                },
                            )
                        },
                        showSortMenu = showSortMenu,
                        onSortMenuDismiss = onSortMenuDismiss,
                        sortMenuContent = sortMenuContent,
                    )
                }

                AnimatedContent(
                    targetState = searchActive,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val enterSlide = slideInVertically(tween(220, easing = EaseOutCubic)) { if (targetState) it / 24 else -it / 24 }
                        val exitSlide = slideOutVertically(tween(180, easing = EaseOutCubic)) { if (targetState) -it / 24 else it / 24 }
                        (enterSlide + fadeIn(tween(200, easing = EaseOutCubic))) togetherWith (exitSlide + fadeOut(tween(140)))
                    },
                    label = "CloudSearchBodyTransition",
                ) { inSearchMode ->
                    if (inSearchMode && providerFeatures != null) {
                        AnimatedContent(
                            targetState = submittedQuery != null,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                fadeIn(tween(180, easing = EaseOutCubic)) togetherWith fadeOut(tween(120))
                            },
                            label = "CloudSearchResultsOrHistory",
                        ) { hasSubmitted ->
                            if (hasSubmitted) {
                                CloudSearchDialog(
                                    providerFeatures,
                                    onPlayExtraFile,
                                    onDismiss = {
                                        closeSearch()
                                    },
                                    embedded = true,
                                    queryRequest = submittedQuery,
                                    requestId = searchRequest,
                                    directoryCache = searchCache,
                                    categoryRequest = category,
                                    rootId = if (entireDrive) providerFeatures.rootId else currentFolderId.ifBlank { providerFeatures.rootId },
                                    rootLabel = if (entireDrive) providerName.ifBlank { "网盘" } else breadcrumbs.lastOrNull()?.let(breadcrumbLabel) ?: "当前文件夹",
                                    sessionKeyRequest = searchSession,
                                    videoProgress = videoProgress,
                                )
                            } else {
                                CloudSearchHistoryPane(
                                    history = history,
                                    onHistory = {
                                        searchQuery = it
                                        submitSearch()
                                    },
                                    providerLabel = providerName.ifBlank { "网盘" },
                                    bottomPadding = maxOf(24.dp, scrollBottomPadding),
                                )
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            if (navigationStack.isNotEmpty()) {
                                // 栈式渲染 + 目录导航动画
                                var prevStackSize by remember { mutableIntStateOf(navigationStack.size) }
                                var stackGrowing by remember { mutableStateOf(true) }
                                LaunchedEffect(navigationStack.size) {
                                    stackGrowing = navigationStack.size >= prevStackSize
                                    prevStackSize = navigationStack.size
                                }

                                val dirTween = tween<IntOffset>(280, easing = EaseOutCubic)
                                val dirAlphaTween = tween<Float>(280, easing = EaseOutCubic)

                                Box(modifier = Modifier.weight(1f)) {
                                    AnimatedContent(
                                        targetState = navigationStack.lastOrNull()?.key,
                                        transitionSpec = {
                                            if (stackGrowing) {
                                                slideInHorizontally(dirTween) { it / 4 } + fadeIn(dirAlphaTween) togetherWith
                                                    slideOutHorizontally(dirTween) { -it / 4 } + fadeOut(dirAlphaTween)
                                            } else {
                                                slideInHorizontally(dirTween) { -it / 4 } + fadeIn(dirAlphaTween) togetherWith
                                                    slideOutHorizontally(dirTween) { it / 4 } + fadeOut(dirAlphaTween)
                                            }.using(SizeTransform(clip = false))
                                        },
                                        label = "DirectoryTransition",
                                    ) { targetKey ->
                                        val entry = if (targetKey != null) {
                                            navigationStack.lastOrNull { it.key == targetKey }
                                        } else {
                                            null
                                        }
                                        if (targetKey != null && entry != null) {
                                            key(entry.key) {
                                                val listState = listStateCache.getOrPut(entry.key) { rememberLazyListState() }
                                                // 本地重排（如切换排序）后列表顺序会变，滚动位置必须回到顶部
                                                LaunchedEffect(scrollToTopSignal) {
                                                    if (scrollToTopSignal > 0 && entry.items.isNotEmpty()) listState.scrollToItem(0)
                                                }
                                                DirectoryStackContent(
                                                    entry = entry,
                                                    listState = listState,
                                                    isLoadingMore = isLoadingMore,
                                                    onItemClick = { if (!batchBusy) onItemClick(it) },
                                                    selection = if (entry === navigationStack.lastOrNull()) selection else null,
                                                    onRefresh = refreshDirectory,
                                                    onLoadMore = onLoadMore,
                                                    videoProgress = videoProgress,
                                                    listBottomPadding = listBottomPadding,
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                        val flatListState = key(currentFolderId) { rememberLazyListState() }
                        PullToRefreshBox(
                            isRefreshing = curLoading && curItems.isNotEmpty(),
                            onRefresh = refreshDirectory,
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                when {
                                    curLoading && curItems.isEmpty() -> {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            com.fluxplayer.app.core.ui.components.MediaListSkeleton()
                                        }
                                    }
                                    curItems.isEmpty() && curError == null -> {
                                        EmptyPlaceholder()
                                    }
                                    curError != null && curItems.isEmpty() -> {
                                        ErrorPlaceholder(
                                            message = curError ?: "未知错误",
                                            onRetry = refreshDirectory,
                                        )
                                    }
                                    else -> {
                                        LaunchedEffect(scrollToTopSignal) {
                                            if (scrollToTopSignal > 0 && curItems.isNotEmpty()) flatListState.scrollToItem(0)
                                        }
                                        // 派生为布尔值，仅在翻转时触发，避免滚动每帧回调
                                        val currentOnLoadMore by rememberUpdatedState(onLoadMore)
                                        val nearLoadMore by remember(flatListState, curItems.size) {
                                            derivedStateOf {
                                                val info = flatListState.layoutInfo
                                                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                                                curItems.isNotEmpty() && lastVisible >= curItems.size - 5
                                            }
                                        }
                                        // Only restart for new data or a directory refresh, not loading/error recompositions.
                                        LaunchedEffect(flatListState, curItems.size, curLoading) {
                                            if (!curLoading) {
                                                snapshotFlow { nearLoadMore }.collect { if (it) currentOnLoadMore() }
                                            }
                                        }
                                        LazyColumn(
                                            state = flatListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(bottom = listBottomPadding),
                                        ) {
                                            items(curItems, key = { it.path }) { item ->
                                                ItemCard(
                                                    item = item,
                                                    playbackLabel = if (item.isVideo) videoProgress[item.path]?.label else null,
                                                    onClick = { if (!batchBusy) onItemClick(item) },
                                                    selection = selection,
                                                    modifier = Modifier.animateItem(
                                                        fadeInSpec = tween(200, easing = EaseOutCubic),
                                                        fadeOutSpec = tween(160, easing = EaseOutCubic),
                                                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                    ),
                                                )
                                            }

                                            if (isLoadingMore) {
                                                item {
                                                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                                        MediaLoadingIndicator(modifier = Modifier.size(24.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (curError != null && curItems.isNotEmpty()) {
                        ErrorBanner(
                            message = curError ?: "",
                            onRetry = refreshDirectory,
                            modifier = Modifier.padding(bottom = errorBannerBottomPadding),
                        )
                    }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visibleState = selectionVisibilityState,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(),
            enter = slideInVertically(tween(240, easing = EaseOutCubic)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200, easing = EaseOutCubic)) { it } + fadeOut(tween(150)),
        ) {
            key(selection) {
                val selectedItems = curItems.filter { selection.contains(it) }
                val selectedItem = if (selection.count == 1) {
                    selectedItems.singleOrNull() ?: batchSelection?.selected?.values?.singleOrNull()?.let {
                        WebDavResource(it.name, it.id, it.directory, it.size)
                    }
                } else {
                    null
                }
                val onDetails = selectedItem?.let { item -> { detailFile = item } }
                fun indicesOf(files: List<WebDavResource>): List<Int> {
                    val paths = files.map { it.path }.toSet()
                    return curItems.mapIndexedNotNull { index, item -> index.takeIf { item.path in paths } }
                }
                CompositionLocalProvider(LocalMediaBackdrop provides directoryBackdrop.takeIf { recordDirectory }) {
                    if (batchSelection != null) {
                        CloudBatchToolbar(
                            state = batchSelection,
                            onDownload = onBatchDownload?.let { download ->
                                { files ->
                                    download(batchSelection.features, files)
                                    selection.clear()
                                }
                            },
                            onDetails = onDetails,
                            interactive = showSelection,
                        )
                    } else {
                        CloudLocalSelectionToolbar(
                            items = selectedItems,
                            onDownload = onSelectionDownload?.let { action ->
                                { file ->
                                    curItems.indexOfFirst { it.path == file.path }.takeIf { it >= 0 }?.let(action)
                                    selection.clear()
                                }
                            },
                            onCopy = onSelectionCopy?.let { action ->
                                { file ->
                                    curItems.indexOfFirst { it.path == file.path }.takeIf { it >= 0 }?.let(action)
                                    selection.clear()
                                }
                            },
                            onMove = onSelectionMove?.let { action ->
                                { file ->
                                    curItems.indexOfFirst { it.path == file.path }.takeIf { it >= 0 }?.let(action)
                                    selection.clear()
                                }
                            },
                            onDelete = onSelectionDelete?.let { action ->
                                { file ->
                                    curItems.indexOfFirst { it.path == file.path }.takeIf { it >= 0 }?.let(action)
                                    selection.clear()
                                }
                            },
                            onRename = onSelectionRename?.let { action ->
                                { file, name ->
                                    curItems.indexOfFirst { it.path == file.path }.takeIf { it >= 0 }?.let { action(it, name) }
                                    selection.clear()
                                }
                            },
                            onDetails = onDetails,
                            onDownloadBatch = onSelectionDownloadBatch?.let { action ->
                                { files ->
                                    indicesOf(files).takeIf { it.isNotEmpty() }?.let(action)
                                    selection.clear()
                                }
                            },
                            onCopyBatch = onSelectionCopyBatch?.let { action ->
                                { files ->
                                    indicesOf(files).takeIf { it.isNotEmpty() }?.let(action)
                                    selection.clear()
                                }
                            },
                            onMoveBatch = onSelectionMoveBatch?.let { action ->
                                { files ->
                                    indicesOf(files).takeIf { it.isNotEmpty() }?.let(action)
                                    selection.clear()
                                }
                            },
                            onDeleteBatch = onSelectionDeleteBatch?.let { action ->
                                { files ->
                                    indicesOf(files).takeIf { it.isNotEmpty() }?.let(action)
                                    selection.clear()
                                }
                            },
                            interactive = showSelection,
                        )
                    }
                }
            }
        }

        if (showSelection) {
            detailFile?.let { file ->
                CloudSelectionDetails(file, breadcrumbs.joinToString(" / ", transform = breadcrumbLabel)) { detailFile = null }
            }
        }

        val batchToastMessage = batchSelection?.message?.takeIf { !showSelection }
        var lastBatchToastMessage by remember { mutableStateOf("") }
        if (batchToastMessage != null) lastBatchToastMessage = batchToastMessage
        AnimatedVisibility(
            visible = batchToastMessage != null,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 96.dp),
            enter = fadeIn(tween(220)) + slideInVertically(tween(240, easing = EaseOutCubic)) { it / 2 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(200, easing = EaseOutCubic)) { it / 2 },
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                shadowElevation = 6.dp,
            ) {
                Text(lastBatchToastMessage, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
        LaunchedEffect(batchSelection, batchToastMessage) {
            if (batchSelection != null && batchToastMessage != null) {
                kotlinx.coroutines.delay(4000)
                batchSelection.dismissMessage()
            }
        }

        // 统一通知浮层
        notificationEvents?.let { flow ->
            val notificationState = remember { FluxNotificationState() }
            LaunchedEffect(flow) {
                flow.collect { notificationState.show(it) }
            }
            FluxNotificationBanner(
                event = notificationState.currentEvent,
                onDismiss = { notificationState.dismiss() },
                onRetry = { refreshDirectory() },
                modifier = Modifier
                    .align(Alignment.BottomCenter),
            )
        }
    }

    val pendingShare = importSeed
    if (pendingShare != null && featureAction == null) {
        CloudFeatureForm(
            title = "打开分享链接？",
            confirmLabel = "打开分享",
            onConfirm = { featureAction = CloudFeatureAction.Import },
            onDismiss = { importSeed = null },
        ) {
            Text("在剪贴板中发现${providerName}分享链接。")
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    val host = android.net.Uri.parse(pendingShare.url).host.orEmpty()
                    Text("$host · ${pendingShare.id}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    if (pendingShare.password.isNotEmpty()) {
                        Text("已识别提取码", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (featureAction != null && providerFeatures != null) {
        key(providerFeatures, featureAction) {
            CloudFeaturesDialog(
                features = providerFeatures,
                parentId = currentFolderId,
                currentItems = curItems,
                onRefresh = refreshDirectory,
                onPlay = onPlayExtraFile,
                onDismiss = {
                    featureAction = null
                    importSeed = null
                },
                isLoggedIn = isConfigured,
                action = checkNotNull(featureAction),
                initialShareLink = importSeed?.url,
                initialSharePassword = importSeed?.password,
                providerName = providerName,
                initialSortKey = sortKey,
                currentLabel = breadcrumbs.lastOrNull()?.let(breadcrumbLabel) ?: "当前目录",
                currentItemsComplete = isCurrentDirectoryComplete && !curLoading && curError == null,
            )
        }
    }

    // 退出确认对话框
    if (showExitConfirm) {
        NextDialog(
            onDismissRequest = { showExitConfirm = false },
            title = {
                Text(
                    text = stringResource(id = R.string.logout_confirmation_title),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                DoneButton(onClick = {
                    showExitConfirm = false
                    onExitClick?.invoke()
                })
            },
            dismissButton = {
                CancelButton(onClick = { showExitConfirm = false })
            },
            content = {
                Text(text = stringResource(id = R.string.logout_confirmation_message))
            },
        )
    }
}
