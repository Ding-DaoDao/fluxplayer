package com.fluxplayer.app.feature.videopicker.composables

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.components.MediaDropdownMenu
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.feature.videopicker.DirectoryStackEntry

internal fun CloudRemoteFile.toBrowserResource() = WebDavResource(
    name = name,
    path = id,
    isDirectory = directory,
    size = size,
    lastModified = lastModified,
    createdAt = lastModified,
    thumbnailUrl = thumbnailUrl,
)

@Composable
internal fun List<CloudRemoteFile>.browserResources() = remember(this) { map { it.toBrowserResource() } }

@Composable
internal fun CloudBrowserWindow(onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = onBack)
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding(), content = content)
        }
    }
}

/** 网盘的浏览、分享和目标选择沿用个人盘的顶栏、目录列表和选择交互。 */
@Composable
internal fun CloudDirectoryDialog(
    title: String,
    resources: List<WebDavResource>,
    path: List<Pair<String, String>>,
    busy: Boolean,
    message: String,
    onClose: () -> Unit,
    onStop: () -> Unit = onClose,
    onNavigate: ((List<Pair<String, String>>) -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    initialSortKey: String = "name:asc",
    onSearch: (() -> Unit)? = null,
    selectable: Boolean = false,
    error: String? = null,
    onItemClick: ((WebDavResource) -> Unit)? = null,
    subtitleFooter: (@Composable (WebDavResource) -> Unit)? = null,
    trailingAction: (@Composable (WebDavResource) -> Unit)? = null,
    fileActions: ((WebDavResource) -> List<Pair<String, () -> Unit>>)? = null,
    bottomBar: (@Composable (CloudBrowserSelection) -> Unit)? = null,
) {
    val selection = remember(path, selectable) { CloudBrowserSelection(null) }
    var sortKey by remember { mutableStateOf(initialSortKey) }
    var expandedId by remember(path) { mutableStateOf<String?>(null) }
    val hasTime = remember(resources) { resources.any { it.lastModified.isNotBlank() } }
    val effectiveSort = if (!hasTime && sortKey.startsWith("time:")) "name:asc" else sortKey
    val items = remember(resources, effectiveSort) {
        val sort = CloudListSort.fromKey(effectiveSort)
        val order = when (sort.field) {
            "size" -> compareBy<WebDavResource> { it.size }
            "time" -> compareBy { it.lastModified }
            else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        resources.sortedWith(compareByDescending<WebDavResource> { it.isDirectory }.then(if (sort.descending) order.reversed() else order))
    }
    val current = path.last()
    val scrollStates = remember(effectiveSort) { mutableMapOf<String, LazyListState>() }
    val listState = remember(scrollStates, current.first) { scrollStates.getOrPut(current.first) { LazyListState() } }
    LaunchedEffect(path) { scrollStates.keys.retainAll(path.map { it.first }.toSet()) }
    val back: () -> Unit = {
        when {
            busy -> onStop()
            selection.active -> selection.clear()
            path.size > 1 && onNavigate != null -> onNavigate(path.dropLast(1))
            else -> onClose()
        }
    }
    CloudBrowserWindow(onBack = back) {
        BreadcrumbBar(
            providerName = title,
            searchActive = false,
            searchBarContent = {},
            searchFilterContent = {},
            onSettingsClick = null,
            onSearchClick = onSearch?.let { { if (!busy) it() } },
            onBackClick = back,
            selection = selection,
            items = items,
            sortKey = effectiveSort,
            onSortChange = { sortKey = it },
            showTimeSort = hasTime,
            breadcrumbs = path,
            breadcrumbLabel = { it.second },
            onNavigateToBreadcrumb = { if (!busy && it < path.lastIndex) onNavigate?.invoke(path.take(it + 1)) },
        )
        if (message.isNotBlank()) Text(message, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(1f)) {
            DirectoryStackContent(
                entry = DirectoryStackEntry(current.first, current.second, items, isLoading = busy, error = error),
                listState = listState,
                isLoadingMore = false,
                onItemClick = { item ->
                    when {
                        onItemClick != null -> onItemClick(item)
                        item.isDirectory -> onNavigate?.invoke(path + (item.path to item.name))
                        fileActions != null -> expandedId = item.path
                        selectable -> selection.select(item)
                    }
                },
                onRefresh = {
                    if (!busy && !selection.active) {
                        if (onRefresh != null) onRefresh() else onNavigate?.invoke(path)
                    }
                },
                onLoadMore = {},
                selection = selection.takeIf { selectable },
                enabled = !busy,
                listBottomPadding = 16.dp,
                subtitleFooter = subtitleFooter,
                trailingContent = { item ->
                    trailingAction?.invoke(item)
                    if (!item.isDirectory && fileActions != null && !selection.active) {
                        Box {
                            IconButton(enabled = !busy, onClick = { expandedId = item.path }) {
                                Icon(NextIcons.MoreVert, "${item.name} 的更多操作")
                            }
                            MediaDropdownMenu(expanded = expandedId == item.path, onDismissRequest = { expandedId = null }) {
                                if (expandedId == item.path) fileActions(item).forEach { (label, action) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = {
                                        expandedId = null
                                        action()
                                    })
                                }
                            }
                        }
                    }
                },
            )
        }
        if (bottomBar != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { bottomBar(selection) }
        }
    }
}
