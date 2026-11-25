package com.fluxplayer.app.feature.videopicker.composables

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.manageBatch
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.components.MediaLoadingRow
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.core.ui.theme.LocalMediaPreferences
import com.fluxplayer.app.core.ui.theme.isFlatSurface
import com.fluxplayer.app.core.ui.theme.mediaGlass
import com.fluxplayer.app.core.ui.theme.mediaGlassEnabled
import com.fluxplayer.app.feature.videopicker.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 选择状态与目录、账号绑定，普通列表和批量操作共用同一份选择。 */
class CloudBatchSelection internal constructor(
    val features: CloudProviderFeatures,
    val parentId: String,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val onRefresh: () -> Unit,
    private val completeListing: () -> List<WebDavResource>? = { null },
) {
    var selected by mutableStateOf(emptyMap<String, CloudRemoteFile>())
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var progress by mutableStateOf(0 to 0)
        private set
    var selectingAll by mutableStateOf(false)
        private set
    private var allIds by mutableStateOf<Set<String>?>(null)
    val allSelected: Boolean
        get() {
            val ids = completeListing()?.map { it.path }?.toSet() ?: allIds
            return ids?.let { it.isNotEmpty() && it == selected.keys } == true
        }
    private var job: kotlinx.coroutines.Job? = null

    fun toggle(item: WebDavResource) {
        if (busy) return
        selected = if (item.path in selected) selected - item.path else selected + (item.path to CloudRemoteFile(item.path, item.name, item.isDirectory, item.size, parentId = parentId))
    }

    fun clear() {
        if (!busy) selected = emptyMap()
    }

    fun dismissMessage() {
        message = null
    }

    /** 已加载完整目录时直接复用列表，只有分页未读完才请求全部条目。 */
    fun toggleAll() {
        if (busy) return
        if (allSelected) {
            clear()
            return
        }
        val cached = completeListing()
        if (cached != null) {
            selected = cached.associate { it.path to CloudRemoteFile(it.path, it.name, it.isDirectory, it.size, parentId = parentId) }
            allIds = selected.keys.toSet()
            return
        }
        busy = true
        selectingAll = true
        message = null
        val owner = features.searchSessionKey()
        job = scope.launch {
            try {
                val files = features.listPersonalFiles(parentId)
                check(owner == features.searchSessionKey()) { "账号已变化，请重新打开目录" }
                selected = files.associateBy { it.id }
                allIds = selected.keys.toSet()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "读取完整目录失败，请重试全选"
            } finally {
                busy = false
                selectingAll = false
            }
        }
    }

    fun runBatch(target: String?) {
        if (busy || selected.isEmpty()) return
        val snapshot = selected.values.toList()
        busy = true
        message = null
        progress = 0 to snapshot.size
        job = scope.launch {
            try {
                val result = features.manageBatch(parentId, snapshot, target) { done, total -> progress = done to total }
                selected = selected - result.completedIds
                allIds = null
                message = if (result.message == null) {
                    "已${if (target == null) "删除" else "移动"} ${result.completedIds.size} 项"
                } else {
                    "已确认完成 ${result.completedIds.size}/${snapshot.size} 项。${result.message}"
                }
                val current = features.listPersonalFiles(parentId).map { it.id }.toSet()
                selected = selected.filterKeys { it in current }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "操作未完成，请刷新目录确认"
            } finally {
                busy = false
                onRefresh()
            }
        }
    }

    fun renameSelected(newName: String) {
        val file = selected.values.singleOrNull() ?: return
        if (busy || !features.supportsRename || newName.isBlank() || newName == file.name) return
        busy = true
        message = null
        progress = 0 to 0
        val owner = features.searchSessionKey()
        job = scope.launch {
            try {
                features.renamePersonalFile(file, newName.trim())
                check(owner == features.searchSessionKey()) { "账号已变化，请重新打开目录" }
                check(features.listPersonalFiles(parentId).any { it.id == file.id && it.name == newName.trim() }) { "重命名尚未确认，请刷新目录" }
                selected = emptyMap()
                allIds = null
                message = "已重命名"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "重命名失败"
            } finally {
                busy = false
                onRefresh()
            }
        }
    }

    fun runCopy(target: String) {
        if (busy || selected.isEmpty() || !features.supportsCopy) return
        val snapshot = selected.values.toList()
        busy = true
        message = null
        progress = 0 to snapshot.size
        val owner = features.searchSessionKey()
        job = scope.launch {
            try {
                for (file in snapshot) {
                    check(owner == features.searchSessionKey()) { "账号已变化，请重新打开目录" }
                    features.copyPersonalFiles(listOf(file), target)
                    selected = selected - file.id
                    progress = (progress.first + 1) to progress.second
                }
                message = "已复制 ${progress.first} 项"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = "已确认复制 ${progress.first}/${snapshot.size} 项。${error.message ?: "复制未完成"}"
            } finally {
                allIds = null
                busy = false
                onRefresh()
            }
        }
    }

    internal fun dispose() {
        job?.cancel()
    }
}

@Composable
fun rememberCloudBatchSelection(features: CloudProviderFeatures, parentId: String, loadedFiles: List<WebDavResource>, directoryComplete: Boolean, onRefresh: () -> Unit): CloudBatchSelection {
    val scope = rememberCoroutineScope()
    val refresh by androidx.compose.runtime.rememberUpdatedState(onRefresh)
    val complete by androidx.compose.runtime.rememberUpdatedState(if (directoryComplete) loadedFiles else null)
    val state = remember(features.searchSessionKey(), parentId) { CloudBatchSelection(features, parentId, scope, { refresh() }, { complete }) }
    androidx.compose.runtime.DisposableEffect(state) { onDispose { state.dispose() } }
    return state
}

private data class CloudActionCardSnapshot(
    val downloadEnabled: Boolean,
    val copyEnabled: Boolean,
    val moveEnabled: Boolean,
    val deleteEnabled: Boolean,
    val renameEnabled: Boolean,
    val detailsEnabled: Boolean,
    val status: String?,
)

/** 底部操作卡片由所有网盘共用，缺少接口的操作保留在原位置。 */
@Composable
internal fun CloudSelectionActionCard(
    onDownload: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    onMove: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onDetails: (() -> Unit)?,
    status: String? = null,
) {
    val shape = RoundedCornerShape(24.dp)
    val colors = FluxTheme.colorScheme
    val glass = mediaGlassEnabled()
    val flat = isFlatSurface()
    val translucency = LocalMediaPreferences.current.glassTranslucency.coerceIn(0f, 1f)
    val containerColor = when {
        glass -> colors.surfaceContainer.copy(alpha = 0.78f - translucency * 0.48f)
        flat -> colors.surfaceContainer
        else -> colors.surfaceContainerLow
    }
    var lastStatus by remember { mutableStateOf("") }
    if (status != null) lastStatus = status
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .mediaGlass(shape)
            .border(1.dp, colors.outlineVariant.copy(alpha = if (glass) 0.24f else 0.6f), shape),
        shape = shape,
        color = containerColor,
        contentColor = colors.onSurface,
        shadowElevation = if (glass || flat) 0.dp else 8.dp,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                CloudBatchAction("下载", R.drawable.ic_cloud_action_download, onDownload)
                CloudBatchAction("复制到", R.drawable.ic_cloud_action_copy, onCopy)
                CloudBatchAction("移动到", R.drawable.ic_cloud_action_move, onMove)
            }
            Row(Modifier.fillMaxWidth()) {
                CloudBatchAction("删除", R.drawable.ic_cloud_action_delete, onDelete)
                CloudBatchAction("重命名", R.drawable.ic_cloud_action_rename, onRename)
                CloudBatchAction("查看详情", R.drawable.ic_cloud_action_info, onDetails)
            }
            AnimatedVisibility(
                visible = status != null,
                enter = expandVertically(tween(200, easing = EaseOutCubic)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(160, easing = EaseOutCubic)) + fadeOut(tween(120)),
            ) {
                Text(
                    lastStatus,
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun CloudBatchToolbar(
    state: CloudBatchSelection,
    onDownload: ((List<CloudRemoteFile>) -> Unit)?,
    onDetails: (() -> Unit)?,
    interactive: Boolean = true,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var destinationForCopy by remember { mutableStateOf<Boolean?>(null) }
    var renameFile by remember { mutableStateOf<CloudRemoteFile?>(null) }
    val files = state.selected.values.toList()
    val canAct = files.isNotEmpty() && !state.busy
    val liveSnapshot = CloudActionCardSnapshot(
        downloadEnabled = onDownload != null && canAct && files.none { it.directory },
        copyEnabled = canAct && state.features.supportsCopy,
        moveEnabled = canAct,
        deleteEnabled = canAct,
        renameEnabled = canAct && files.size == 1 && state.features.supportsRename,
        detailsEnabled = onDetails != null && canAct,
        status = when {
            state.selectingAll -> "正在选择当前目录的全部文件…"
            state.busy && state.progress.second > 0 -> "正在处理 ${state.progress.first}/${state.progress.second} 项…"
            state.busy -> "正在处理…"
            state.message != null -> state.message
            !state.features.supportsCopy -> "当前网盘暂不支持复制到"
            else -> null
        },
    )
    var frozenSnapshot by remember { mutableStateOf(liveSnapshot) }
    if (interactive) frozenSnapshot = liveSnapshot
    val display = if (interactive) liveSnapshot else frozenSnapshot
    CloudSelectionActionCard(
        onDownload = cloudAction(display.downloadEnabled) { if (interactive) onDownload?.invoke(files) },
        onCopy = cloudAction(display.copyEnabled) { if (interactive) destinationForCopy = true },
        onMove = cloudAction(display.moveEnabled) { if (interactive) destinationForCopy = false },
        onDelete = cloudAction(display.deleteEnabled) { if (interactive) confirmDelete = true },
        onRename = cloudAction(display.renameEnabled) { if (interactive) files.singleOrNull()?.let { renameFile = it } },
        onDetails = cloudAction(display.detailsEnabled) { if (interactive) onDetails?.invoke() },
        status = display.status,
    )
    if (confirmDelete) {
        CloudSelectionDeleteDialog(
            names = files.map { it.name },
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                state.runBatch(null)
            },
        )
    }
    renameFile?.let { file ->
        RenameDialog(
            name = file.name,
            onDismiss = { renameFile = null },
            onDone = { name ->
                renameFile = null
                state.renameSelected(name)
            },
        )
    }
    destinationForCopy?.let { copyMode ->
        CloudBatchDestinationDialog(
            state.features,
            state.parentId,
            files.filter { it.directory }.map { it.id }.toSet(),
            copyMode = copyMode,
            onDismiss = { destinationForCopy = null },
            onConfirm = { target ->
                destinationForCopy = null
                if (copyMode) state.runCopy(target) else state.runBatch(target)
            },
        )
    }
}

@Composable
internal fun CloudLocalSelectionToolbar(
    items: List<WebDavResource>,
    onDownload: ((WebDavResource) -> Unit)?,
    onCopy: ((WebDavResource) -> Unit)?,
    onMove: ((WebDavResource) -> Unit)?,
    onDelete: ((WebDavResource) -> Unit)?,
    onRename: ((WebDavResource, String) -> Unit)?,
    onDetails: (() -> Unit)?,
    onDownloadBatch: ((List<WebDavResource>) -> Unit)? = null,
    onCopyBatch: ((List<WebDavResource>) -> Unit)? = null,
    onMoveBatch: ((List<WebDavResource>) -> Unit)? = null,
    onDeleteBatch: ((List<WebDavResource>) -> Unit)? = null,
    interactive: Boolean = true,
) {
    var deleteItems by remember { mutableStateOf<List<WebDavResource>>(emptyList()) }
    var renameItem by remember { mutableStateOf<WebDavResource?>(null) }
    val item = items.singleOrNull()
    val multi = items.size > 1
    val liveSnapshot = CloudActionCardSnapshot(
        downloadEnabled = items.isNotEmpty() && items.none { it.isDirectory } && if (multi) onDownloadBatch != null else (onDownload != null || onDownloadBatch != null),
        copyEnabled = items.isNotEmpty() && if (multi) onCopyBatch != null else (onCopy != null || onCopyBatch != null),
        moveEnabled = items.isNotEmpty() && if (multi) onMoveBatch != null else (onMove != null || onMoveBatch != null),
        deleteEnabled = items.isNotEmpty() && if (multi) onDeleteBatch != null else (onDelete != null || onDeleteBatch != null),
        renameEnabled = item != null && onRename != null,
        detailsEnabled = onDetails != null,
        status = when {
            onDownload == null && onDownloadBatch == null && onMove == null && onMoveBatch == null && onDelete == null && onDeleteBatch == null -> "当前网盘暂只支持查看详情"
            multi && onMoveBatch == null && onDeleteBatch == null -> "当前网盘每次只能操作一项"
            onCopy == null && onCopyBatch == null -> "当前网盘暂不支持复制到"
            else -> null
        },
    )
    var frozenSnapshot by remember { mutableStateOf(liveSnapshot) }
    if (interactive) frozenSnapshot = liveSnapshot
    val display = if (interactive) liveSnapshot else frozenSnapshot
    CloudSelectionActionCard(
        onDownload = cloudAction(display.downloadEnabled) {
            if (!interactive) return@cloudAction
            if (multi) onDownloadBatch?.invoke(items) else item?.let { file -> onDownload?.invoke(file) ?: onDownloadBatch?.invoke(listOf(file)) }
        },
        onCopy = cloudAction(display.copyEnabled) {
            if (!interactive) return@cloudAction
            if (multi) onCopyBatch?.invoke(items) else item?.let { file -> onCopy?.invoke(file) ?: onCopyBatch?.invoke(listOf(file)) }
        },
        onMove = cloudAction(display.moveEnabled) {
            if (!interactive) return@cloudAction
            if (multi) onMoveBatch?.invoke(items) else item?.let { file -> onMove?.invoke(file) ?: onMoveBatch?.invoke(listOf(file)) }
        },
        onDelete = cloudAction(display.deleteEnabled) { if (interactive && items.isNotEmpty()) deleteItems = items },
        onRename = cloudAction(display.renameEnabled) { if (interactive) renameItem = item },
        onDetails = cloudAction(display.detailsEnabled) { if (interactive) onDetails?.invoke() },
        status = display.status,
    )
    if (deleteItems.isNotEmpty()) {
        val pending = deleteItems
        CloudSelectionDeleteDialog(
            names = pending.map { it.name },
            onDismiss = { deleteItems = emptyList() },
            onConfirm = {
                deleteItems = emptyList()
                if (pending.size > 1) {
                    onDeleteBatch?.invoke(pending)
                } else {
                    pending.singleOrNull()?.let { file -> onDelete?.invoke(file) ?: onDeleteBatch?.invoke(listOf(file)) }
                }
            },
        )
    }
    renameItem?.let { file ->
        RenameDialog(
            name = file.name,
            onDismiss = { renameItem = null },
            onDone = { name ->
                renameItem = null
                onRename?.invoke(file, name)
            },
        )
    }
}

internal fun cloudAction(enabled: Boolean, action: () -> Unit): (() -> Unit)? = action.takeIf { enabled }

@Composable
internal fun CloudSelectionDeleteDialog(names: List<String>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除 ${names.size} 项？") },
        text = { Text("${names.take(3).joinToString("\n")}\n\n所选文件夹及其中的内容也会删除。") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("确认删除") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudSelectionDetails(file: WebDavResource, location: String, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("文件详情", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FileTypeIcon(file, Modifier.size(40.dp))
                Text(file.name, style = MaterialTheme.typography.titleMedium)
            }
            val type = if (file.isDirectory) "文件夹" else file.fileTypeLabel.ifBlank { "文件" }
            Text("类型：$type")
            if (!file.isDirectory && file.size > 0L) Text("大小：${formatFileSize(file.size)}")
            if (location.isNotBlank()) Text("位置：$location")
            if (file.lastModified.isNotBlank()) Text("修改时间：${file.lastModified}")
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("关闭") }
        }
    }
}

@Composable
private fun RowScope.CloudBatchAction(label: String, @DrawableRes icon: Int, onClick: (() -> Unit)?) {
    val colors = FluxTheme.colorScheme
    TextButton(
        modifier = Modifier.weight(1f),
        enabled = onClick != null,
        onClick = { onClick?.invoke() },
        colors = ButtonDefaults.textButtonColors(
            contentColor = colors.onSurface,
            disabledContentColor = colors.onSurface.copy(alpha = 0.38f),
        ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(26.dp))
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun CloudBatchDestinationDialog(
    features: CloudProviderFeatures,
    source: String,
    excludedFolders: Set<String>,
    copyMode: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var path by remember { mutableStateOf(listOf(features.rootId to "根目录")) }
    var folders by remember { mutableStateOf(emptyList<CloudRemoteFile>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val current = path.last()
    fun navigate(next: List<Pair<String, String>>) {
        loading = true
        error = null
        path = next
    }
    LaunchedEffect(current.first, revision) {
        loading = true
        error = null
        folders = emptyList()
        try {
            folders = features.listFolders(current.first).filter { it.id !in excludedFolders }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "目标目录读取失败"
        } finally {
            loading = false
        }
    }
    BackHandler { if (path.size > 1) navigate(path.dropLast(1)) else onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${if (copyMode) "复制到" else "移动到"}：${current.second}") },
        text = {
            Column(Modifier.fillMaxWidth().height(360.dp)) {
                if (path.size > 1) TextButton(onClick = { navigate(path.dropLast(1)) }) { Text("返回上一级") }
                Text("所选文件夹及其子目录不可作为目标", style = MaterialTheme.typography.bodySmall)
                if (loading) MediaLoadingRow(Modifier.fillMaxWidth().padding(top = 8.dp))
                error?.let {
                    Text(it)
                    TextButton(onClick = { revision++ }) { Text("重试") }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(folders, key = { it.id }) { folder ->
                        ListItem(
                            headlineContent = { Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { FileTypeIcon(WebDavResource(folder.name, folder.id, true), Modifier.size(32.dp)) },
                            modifier = Modifier.clickable { navigate(path + (folder.id to folder.name)) },
                        )
                    }
                }
                if (!loading && error == null && folders.isEmpty()) Text("此目录没有可选的子文件夹")
            }
        },
        confirmButton = {
            val sameDirectory = current.first == source ||
                (features.provider == "xunlei" && current.first in setOf("", "root") && source in setOf("", "root"))
            Button(enabled = !loading && error == null && !sameDirectory, onClick = { onConfirm(current.first) }) {
                Text(if (copyMode) "复制到此处" else "移动到此处")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
