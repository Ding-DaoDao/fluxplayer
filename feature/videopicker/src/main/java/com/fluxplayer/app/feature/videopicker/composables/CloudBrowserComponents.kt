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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenuItem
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


private enum class CloudHeaderMode { Default, Selection, Search }

@Composable
internal fun <T> BreadcrumbBar(
    providerName: String,
    searchActive: Boolean,
    searchBarContent: @Composable () -> Unit,
    searchFilterContent: @Composable () -> Unit,
    onSettingsClick: (() -> Unit)?,
    onSearchClick: (() -> Unit)?,
    onBackClick: (() -> Unit)? = null,
    selection: CloudBrowserSelection,
    items: List<WebDavResource>,
    sortKey: String,
    onSortChange: ((String) -> Unit)?,
    breadcrumbs: List<T>,
    breadcrumbLabel: (T) -> String,
    onNavigateToBreadcrumb: (Int) -> Unit,
    showTimeSort: Boolean = true,
    onSortClick: (() -> Unit)? = null,
    actions: @Composable (RowScope.() -> Unit)? = null,
    showMenu: Boolean = false,
    onMenuClick: (() -> Unit)? = null,
    onMenuDismiss: () -> Unit = {},
    menuContent: @Composable ColumnScope.() -> Unit = {},
    showSortMenu: Boolean = false,
    onSortMenuDismiss: () -> Unit = {},
    sortMenuContent: @Composable ColumnScope.() -> Unit = {},
) {
    var fieldMenuExpanded by remember { mutableStateOf(false) }
    val sorting = CloudListSort.fromKey(sortKey)
    var lastSelectionCount by remember { mutableIntStateOf(1) }
    if (selection.count > 0) lastSelectionCount = selection.count
    var lastAllSelected by remember { mutableStateOf(false) }
    if (selection.active) lastAllSelected = selection.allSelected(items)
    val headerMode = when {
        selection.active -> CloudHeaderMode.Selection
        searchActive -> CloudHeaderMode.Search
        else -> CloudHeaderMode.Default
    }
    Column {
        AnimatedContent(
            targetState = headerMode,
            transitionSpec = {
                val enteringOverlay = targetState != CloudHeaderMode.Default
                val enterSlide = slideInVertically(tween(220, easing = EaseOutCubic)) { if (enteringOverlay) -it / 5 else it / 5 }
                val exitSlide = slideOutVertically(tween(180, easing = EaseOutCubic)) { if (enteringOverlay) it / 5 else -it / 5 }
                (enterSlide + fadeIn(tween(180, easing = EaseOutCubic))) togetherWith (exitSlide + fadeOut(tween(120)))
            },
            label = "CloudHeaderTransition",
        ) { mode ->
            when (mode) {
                CloudHeaderMode.Selection -> {
                    val displayCount = if (selection.active && selection.count > 0) selection.count else lastSelectionCount
                    val displayAllSelected = if (selection.active) selection.allSelected(items) else lastAllSelected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(enabled = !selection.busy, onClick = { if (selection.active) selection.clear() }) { Text("取消") }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text("已选 $displayCount 个文件", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(enabled = !selection.busy, onClick = { if (selection.active) selection.toggleAll(items) }) {
                            Text(if (displayAllSelected) "取消全选" else "全选")
                        }
                    }
                }
                CloudHeaderMode.Search -> {
                    searchBarContent()
                }
                CloudHeaderMode.Default -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(start = if (onBackClick != null) 4.dp else 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onBackClick != null) {
                            IconButton(enabled = !selection.busy, onClick = onBackClick) {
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
                        if (onSearchClick != null) {
                            IconButton(enabled = !selection.busy, onClick = onSearchClick) {
                                Icon(NextIcons.Search, "搜索文件")
                            }
                        }
                        if (onSettingsClick != null) {
                            IconButton(enabled = !selection.busy, onClick = onSettingsClick) {
                                Icon(NextIcons.Settings, "设置")
                            }
                        }
                        if (onMenuClick != null) {
                            Box {
                                IconButton(onClick = onMenuClick) { Icon(NextIcons.MoreVert, "菜单") }
                                DropdownMenu(
                                    expanded = showMenu,
                                    onDismissRequest = onMenuDismiss,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.widthIn(min = 128.dp, max = 176.dp),
                                    content = menuContent,
                                )
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = headerMode == CloudHeaderMode.Search,
            enter = expandVertically(tween(220, easing = EaseOutCubic), expandFrom = Alignment.Top) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180, easing = EaseOutCubic), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
        ) {
            searchFilterContent()
        }
        AnimatedVisibility(
            visible = headerMode != CloudHeaderMode.Search,
            enter = expandVertically(tween(220, easing = EaseOutCubic), expandFrom = Alignment.Top) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180, easing = EaseOutCubic), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
        ) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val breadcrumbScrollState = rememberScrollState()
                LaunchedEffect(breadcrumbs.size) {
                    breadcrumbScrollState.animateScrollTo(breadcrumbScrollState.maxValue)
                }
                Row(Modifier.weight(1f).horizontalScroll(breadcrumbScrollState), verticalAlignment = Alignment.CenterVertically) {
                    breadcrumbs.forEachIndexed { index, crumb ->
                        TextButton(
                            enabled = !selection.active,
                            onClick = {
                                selection.clear()
                                onNavigateToBreadcrumb(index)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = breadcrumbLabel(crumb),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (index == breadcrumbs.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        if (index < breadcrumbs.lastIndex) Text("/", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (actions != null) {
                    AnimatedVisibility(
                        visible = !selection.active,
                        enter = fadeIn(tween(180)) + expandHorizontally(tween(200, easing = EaseOutCubic)),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(160, easing = EaseOutCubic)),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            actions.invoke(this)
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = headerMode == CloudHeaderMode.Default,
            enter = expandVertically(tween(220, easing = EaseOutCubic), expandFrom = Alignment.Top) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180, easing = EaseOutCubic), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onSortChange != null || onSortClick != null) {
                    Box {
                        TextButton(
                            enabled = !selection.busy,
                            onClick = { if (onSortChange != null) fieldMenuExpanded = true else onSortClick?.invoke() },
                            contentPadding = PaddingValues(start = 8.dp, end = 4.dp, top = 0.dp, bottom = 0.dp),
                        ) {
                            Text(sorting.label, style = MaterialTheme.typography.labelLarge)
                            Icon(
                                imageVector = Icons.Rounded.ArrowDropDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(expanded = fieldMenuExpanded, onDismissRequest = { fieldMenuExpanded = false }) {
                            CloudListSort.fields.forEach { (field, label) ->
                                if (!showTimeSort && field == "time") return@forEach
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    trailingIcon = { if (sorting.field == field) Icon(NextIcons.Check, null) },
                                    onClick = {
                                        fieldMenuExpanded = false
                                        onSortChange?.invoke(sorting.withField(field))
                                    },
                                )
                            }
                        }
                        DropdownMenu(expanded = showSortMenu, onDismissRequest = onSortMenuDismiss, content = sortMenuContent)
                    }
                    if (onSortChange != null) {
                        IconButton(enabled = !selection.busy, onClick = { onSortChange(sorting.reversedKey()) }) {
                            Icon(
                                if (sorting.descending) NextIcons.ArrowDownward else NextIcons.ArrowUpward,
                                if (sorting.descending) "当前降序，切换为升序" else "当前升序，切换为降序",
                                Modifier.size(18.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = ItemCounts.from(items).toSummaryText().orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DirectoryStackContent(
    entry: DirectoryState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    isLoadingMore: Boolean,
    onItemClick: (WebDavResource) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    videoProgress: Map<String, CloudVideoProgress> = emptyMap(),
    selection: CloudBrowserSelection? = null,
    listBottomPadding: Dp = 80.dp,
    enabled: Boolean = true,
    subtitleFooter: (@Composable (WebDavResource) -> Unit)? = null,
    trailingContent: (@Composable RowScope.(WebDavResource) -> Unit)? = null,
) {
    // 派生为布尔值，仅在翻转时触发，避免滚动每帧回调
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val nearLoadMore by remember(listState, entry.items.size) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            entry.items.isNotEmpty() && lastVisible >= entry.items.size - 5
        }
    }
    // Loading indicators and callback replacements must not retry the same page.
    LaunchedEffect(listState, entry.items.size, entry.isLoading) {
        if (!entry.isLoading) {
            snapshotFlow { nearLoadMore }.collect { if (it) currentOnLoadMore() }
        }
    }
    PullToRefreshBox(
        isRefreshing = entry.isLoading && entry.items.isNotEmpty(),
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                entry.isLoading && entry.items.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        com.fluxplayer.app.core.ui.components.MediaListSkeleton()
                    }
                }
                entry.items.isEmpty() && entry.error == null -> {
                    EmptyPlaceholder()
                }
                entry.error != null && entry.items.isEmpty() -> {
                    ErrorPlaceholder(
                        message = entry.error!!,
                        onRetry = onRefresh,
                    )
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = listBottomPadding),
                    ) {
                        items(entry.items, key = { it.path }) { item ->
                            ItemCard(
                                item = item,
                                playbackLabel = if (item.isVideo) videoProgress[item.path]?.label else null,
                                onClick = { onItemClick(item) },
                                selection = selection,
                                enabled = enabled,
                                subtitleFooter = if (subtitleFooter == null) null else ({ subtitleFooter(item) }),
                                trailingContent = if (trailingContent == null) null else ({ trailingContent(item) }),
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

/** 右上角更多菜单的紧凑条目：缩小行高、内边距和字号，避免弹窗过大。 */
@Composable
internal fun CloudCompactMenuItem(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.height(38.dp),
    )
}

/** 所有网盘目录列表与搜索结果共用的文件项样式，保持图标、缩略图、字幕与主题完全一致。 */
@Composable
internal fun ItemCard(
    item: WebDavResource,
    playbackLabel: String? = null,
    selection: CloudBrowserSelection? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subtitleExtra: (@Composable RowScope.() -> Unit)? = null,
    subtitleFooter: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val selected = selection?.contains(item) == true
    val colors = com.fluxplayer.app.core.ui.theme.FluxTheme.colorScheme
    val checkboxTint by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.outlineVariant,
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "ItemCheckboxTint",
    )
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .combinedClickable(
                    enabled = enabled && selection?.busy != true,
                    onClick = { if (selection?.active == true) selection.toggle(item) else onClick() },
                    onLongClick = selection?.let { state -> { state.select(item) } },
                    onLongClickLabel = "选择文件或文件夹",
                )
                .heightIn(min = 60.dp)
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileTypeIcon(item = item, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = remember(item) { buildItemSubtitle(item) }
                if (subtitle.isNotBlank() || playbackLabel != null || subtitleExtra != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                modifier = if (subtitleExtra == null) Modifier.weight(1f) else Modifier,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (subtitleExtra != null) {
                            subtitleExtra()
                        }
                        if (playbackLabel != null) {
                            Text(
                                text = playbackLabel,
                                modifier = Modifier.padding(start = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (subtitleFooter != null) {
                    subtitleFooter()
                }
            }
            if (trailingContent != null) {
                trailingContent()
            }
            if (selection != null) {
                IconToggleButton(
                    checked = selected,
                    enabled = enabled && !selection.busy,
                    onCheckedChange = { selection.toggle(item) },
                    modifier = Modifier.semantics { contentDescription = "选择：${item.name}" },
                ) {
                    Icon(
                        imageVector = if (selected) NextIcons.CheckBox else NextIcons.CheckBoxOutline,
                        contentDescription = null,
                        tint = checkboxTint,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 68.dp, end = 16.dp),
            color = com.fluxplayer.app.core.ui.theme.sectionDivider().copy(alpha = 0.55f),
        )
    }
}

fun buildItemSubtitle(item: WebDavResource): String {
    if (item.isDirectory) {
        val isEmpty = item.fileCount == 0
        val parts = buildList {
            if (isEmpty) {
                add("空目录")
            } else {
                item.fileCount?.let { if (it > 0) add("${it}个子项") }
                if (item.folderSize > 0) add(formatFileSize(item.folderSize))
            }
            val date = formatRelativeDate(item.createdAt)
            if (date != null) add(date)
        }
        return parts.joinToString(" · ")
    }

    val parts = buildList {
        val typeLabel = item.fileTypeLabel
        if (typeLabel.isNotBlank()) add(typeLabel)
        val date = formatRelativeDate(item.createdAt)
        if (date != null) add(date)
        if (item.size > 0) add(formatFileSize(item.size))
    }
    return parts.joinToString(" · ")
}

fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024 -> "${"%.1f".format(bytes / 1024.0)} KB"
        bytes < 1024L * 1024 * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024))} MB"
        bytes < 1024L * 1024 * 1024 * 1024 -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024))} GB"
        bytes < 1024L * 1024 * 1024 * 1024 * 1024 -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024 * 1024))} TB"
        else -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024 * 1024 * 1024))} PB"
    }
}

// ====================================================================
// 可复用错误 UI 组件
// ====================================================================

/** 全屏错误占位：图标 + 标题 + 描述 + 重试按钮 */
@Composable
fun ErrorPlaceholder(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    com.fluxplayer.app.core.ui.components.MediaEmptyState(
        icon = NextIcons.Priority,
        title = "加载失败",
        description = message,
        modifier = modifier,
        actionLabel = "重试",
        onAction = onRetry,
    )
}

/** 内联错误横幅：图标 + 消息 + 重试，用于已有部分数据时的错误提示 */
@Composable
fun ErrorBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = NextIcons.Priority,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) {
                Text("重试", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/** 空目录占位：文件夹图标 + 提示文字 */
@Composable
fun EmptyPlaceholder(
    modifier: Modifier = Modifier,
) {
    com.fluxplayer.app.core.ui.components.MediaEmptyState(
        icon = NextIcons.FolderOff,
        title = "此目录为空",
        modifier = modifier,
    )
}
