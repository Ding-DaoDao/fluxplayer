package com.fluxplayer.app.feature.videopicker.screens.history

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.VideoSource
import com.fluxplayer.app.core.ui.components.FluxIcon
import com.fluxplayer.app.core.ui.components.FluxText
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.ContinuousCard
import com.fluxplayer.app.core.ui.theme.LocalMediaScrollBottomPadding
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** 云盘 Source → BrowseTabs provider ID 映射 */
private fun cloudSourceToProvider(source: VideoSource): String? = when (source) {
    VideoSource.ALIYUN -> "alipan"
    VideoSource.PAN123 -> "pan123"
    VideoSource.QUARK -> "quark"
    VideoSource.UC -> "uc"
    VideoSource.CLOUD189 -> "cloud189"
    VideoSource.YUN139 -> "yun139"
    VideoSource.GUANGYA -> "guangya"
    VideoSource.PAN115 -> "pan115"
    VideoSource.XUNLEI -> "xunlei"
    VideoSource.WEBDAV -> "webdav"
    VideoSource.OPENLIST -> "openlist"
    else -> null
}

/** 从 URI 字符串提取父目录路径（用于旧格式/无缓存记录跳转） */
private fun extractParentDirFromUri(uriString: String, providerId: String): String? {
    val uri = Uri.parse(uriString)
    val path = when (providerId) {
        "webdav" -> uri.path
        "openlist" -> uri.path?.removePrefix("/d")
        else -> return null
    } ?: return null
    val segments = path.trimEnd('/').split("/").filter { it.isNotEmpty() }
    if (segments.size <= 1) return "/"
    return "/" + segments.dropLast(1).joinToString("/")
}

private enum class HistoryTimeBucket(val label: String) {
    TODAY("今天"),
    YESTERDAY("昨天"),
    THIS_WEEK("近 7 天"),
    EARLIER("更早"),
}

private fun groupHistoryByTime(items: List<PlaybackHistory>): List<Pair<HistoryTimeBucket, List<PlaybackHistory>>> {
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = cal.timeInMillis
    val yesterdayStart = todayStart - TimeUnit.DAYS.toMillis(1)
    val weekStart = todayStart - TimeUnit.DAYS.toMillis(6)

    val grouped = linkedMapOf<HistoryTimeBucket, MutableList<PlaybackHistory>>()
    items.forEach { item ->
        val bucket = when {
            item.lastPlayedTime >= todayStart -> HistoryTimeBucket.TODAY
            item.lastPlayedTime >= yesterdayStart -> HistoryTimeBucket.YESTERDAY
            item.lastPlayedTime >= weekStart -> HistoryTimeBucket.THIS_WEEK
            else -> HistoryTimeBucket.EARLIER
        }
        grouped.getOrPut(bucket) { mutableListOf() }.add(item)
    }
    return HistoryTimeBucket.entries.mapNotNull { bucket ->
        grouped[bucket]?.let { bucket to it }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HistoryTabContent(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit = { _, _, _ -> },
    onNavigateToCloudDir: (String, String, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var itemToDelete by remember { mutableStateOf<PlaybackHistory?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }

    val isSelectionMode = selectedUris.isNotEmpty()
    val allUris = remember(uiState.historyList) { uiState.historyList.map { it.uriString }.toSet() }

    LaunchedEffect(allUris) {
        if (selectedUris.isNotEmpty()) {
            selectedUris = selectedUris.intersect(allUris)
        }
    }

    BackHandler(enabled = isSelectionMode) {
        selectedUris = emptySet()
    }

    if (uiState.isLoading) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            com.fluxplayer.app.core.ui.components.MediaListSkeleton()
        }
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (uiState.historyList.isEmpty()) {
            com.fluxplayer.app.core.ui.components.MediaEmptyState(
                icon = NextIcons.History,
                title = "暂无播放记录",
                description = "播放过的视频会显示在这里，方便继续观看。",
            )
        } else {
            val sections = remember(uiState.historyList) { groupHistoryByTime(uiState.historyList) }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp + LocalMediaScrollBottomPadding.current),
            ) {
                // 顶部栏：普通态展示记录数与清空，多选态切换为批量操作栏
                item(key = "history_header") {
                    AnimatedContent(
                        targetState = isSelectionMode,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "history-header-mode",
                    ) { selecting ->
                        if (selecting) {
                            val allSelected = selectedUris.size == allUris.size && allUris.isNotEmpty()
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = { selectedUris = emptySet() },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            imageVector = NextIcons.Close,
                                            contentDescription = "取消多选",
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                    Text(
                                        text = "已选 ${selectedUris.size} 项",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            selectedUris = if (allSelected) emptySet() else allUris
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = if (allSelected) "取消全选" else "全选",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                    TextButton(
                                        onClick = { showBatchDeleteDialog = true },
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(
                                            imageVector = NextIcons.Delete,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "删除",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "共 ${uiState.historyList.size} 条播放记录",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(
                                    onClick = { showClearDialog = true },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Icon(
                                        imageVector = NextIcons.DeleteSweep,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(text = "清空全部", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                sections.forEach { (bucket, bucketItems) ->
                    item(key = "section_${bucket.name}") {
                        Text(
                            text = bucket.label,
                            modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 2.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(
                        items = bucketItems,
                        key = { item -> item.uriString },
                    ) { historyItem ->
                        val isSelected = historyItem.uriString in selectedUris
                        HistoryCard(
                            history = historyItem,
                            isSelectionMode = isSelectionMode,
                            isSelected = isSelected,
                            onClick = historyClick@ {
                                if (isSelectionMode) {
                                    selectedUris = if (isSelected) {
                                        selectedUris - historyItem.uriString
                                    } else {
                                        selectedUris + historyItem.uriString
                                    }
                                    return@historyClick
                                }
                                val hasParentFileId = historyItem.parentPath?.contains("|") == true
                                val parentFileId: String?
                                val displayLabel: String?
                                if (hasParentFileId) {
                                    val parts = historyItem.parentPath!!.split("|", limit = 2)
                                    parentFileId = parts[0].takeIf { it.isNotBlank() }
                                    displayLabel = parts.getOrNull(1)
                                } else {
                                    parentFileId = null
                                    displayLabel = historyItem.parentPath
                                }

                                val providerId = cloudSourceToProvider(historyItem.source)
                                if (providerId in setOf("guangya", "pan115", "xunlei") && !com.fluxplayer.app.core.common.CloudAccountIdentity.isCurrentCloudUri(historyItem.uriString)) {
                                    onPlayVideo(Uri.parse(historyItem.uriString), null)
                                    return@historyClick
                                }
                                if (providerId != null) {
                                    if (parentFileId != null) {
                                        onNavigateToCloudDir(providerId, parentFileId, displayLabel ?: "目录")
                                    } else {
                                        val dirPath = extractParentDirFromUri(historyItem.uriString, providerId)
                                        if (dirPath != null) {
                                            onNavigateToCloudDir(providerId, dirPath, displayLabel ?: "目录")
                                        } else {
                                            val uri = historyItem.originalUriString?.let { Uri.parse(it) }
                                                ?: Uri.parse(historyItem.uriString)
                                            onPlayVideo(uri, null)
                                        }
                                    }
                                } else {
                                    val uri = historyItem.originalUriString?.let { Uri.parse(it) }
                                        ?: Uri.parse(historyItem.uriString)
                                    onPlayVideo(uri, null)
                                }
                            },
                            onLongClick = {
                                selectedUris = if (isSelected) {
                                    selectedUris - historyItem.uriString
                                } else {
                                    selectedUris + historyItem.uriString
                                }
                            },
                            onDeleteClick = { itemToDelete = historyItem },
                        )
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        NextDialog(
            onDismissRequest = { showClearDialog = false },
            title = { FluxText("清除全部历史") },
            content = { FluxText("确定清除所有播放记录吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAll()
                        selectedUris = emptySet()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    FluxText("清除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    FluxText("取消")
                }
            },
        )
    }

    if (showBatchDeleteDialog && selectedUris.isNotEmpty()) {
        val deleteCount = selectedUris.size
        NextDialog(
            onDismissRequest = { showBatchDeleteDialog = false },
            title = { FluxText("批量删除历史记录") },
            content = { FluxText("确定删除选中的 $deleteCount 条播放记录吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteItems(selectedUris)
                        selectedUris = emptySet()
                        showBatchDeleteDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    FluxText("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteDialog = false }) {
                    FluxText("取消")
                }
            },
        )
    }

    itemToDelete?.let { item ->
        NextDialog(
            onDismissRequest = { itemToDelete = null },
            title = { FluxText("删除历史记录") },
            content = { FluxText("确定删除「${item.title}」的播放记录吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteItem(item.uriString)
                        itemToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    FluxText("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToDelete = null }) {
                    FluxText("取消")
                }
            },
        )
    }
}

/** 紧凑横向历史卡片：缩略图集成进度条与时长角标，支持长按进入批量选择删除。 */
@Composable
private fun HistoryCard(
    history: PlaybackHistory,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val cardShape = ContinuousCard
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) {
            colors.primaryContainer.copy(alpha = 0.55f)
        } else {
            colors.surfaceBright
        },
        animationSpec = tween(180),
        label = "history-card-bg",
    )
    val folderLabel = remember(history.parentPath) {
        history.parentPath
            ?.substringAfter('|', history.parentPath.orEmpty())
            ?.substringAfterLast('/')
            ?.substringBefore('|')
            .orEmpty()
    }
    val metaLine = remember(folderLabel, history.lastPlayedTime) {
        listOfNotNull(
            folderLabel.takeIf { it.isNotBlank() },
            formatRelativeTime(history.lastPlayedTime),
        ).joinToString(" · ")
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = cardShape,
        color = containerColor,
        border = if (isSelected) BorderStroke(1.5.dp, colors.primary) else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HistoryThumbnail(
                thumbnailPath = history.thumbnailPath,
                source = history.source,
                playbackPosition = history.playbackPosition,
                duration = history.duration,
                playedPercentage = history.playedPercentage,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = history.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onSurface,
                )

                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val progressText = if (history.duration > 0) {
                        "已看 ${(history.playedPercentage * 100).toInt().coerceIn(0, 100)}%"
                    } else {
                        "已看 ${formatPlaybackPosition(history.playbackPosition)}"
                    }
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        fontWeight = FontWeight.Medium,
                    )
                    if (isSelectionMode) {
                        Icon(
                            imageVector = if (isSelected) NextIcons.CheckBox else NextIcons.CheckBoxOutline,
                            contentDescription = if (isSelected) "已选中" else "未选中",
                            modifier = Modifier.size(20.dp),
                            tint = if (isSelected) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    } else {
                        IconButton(
                            onClick = onDeleteClick,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = NextIcons.Delete,
                                contentDescription = "删除",
                                modifier = Modifier.size(16.dp),
                                tint = colors.onSurfaceVariant.copy(alpha = 0.65f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun sourceIcon(source: VideoSource) = when (source) {
    VideoSource.LOCAL -> NextIcons.Movie
    VideoSource.WEBDAV -> NextIcons.Folder
    VideoSource.OPENLIST -> NextIcons.Link
    VideoSource.ALIYUN,
    VideoSource.PAN123,
    VideoSource.QUARK,
    VideoSource.UC,
    VideoSource.CLOUD189,
    VideoSource.YUN139,
    VideoSource.GUANGYA,
    VideoSource.PAN115,
    VideoSource.XUNLEI,
    -> NextIcons.Storage
    VideoSource.OTHER -> NextIcons.Play
}

private fun sourceLabel(source: VideoSource) = when (source) {
    VideoSource.LOCAL -> "本地"
    VideoSource.WEBDAV -> "WebDAV"
    VideoSource.OPENLIST -> "OpenList"
    VideoSource.ALIYUN -> "阿里云盘"
    VideoSource.PAN123 -> "123云盘"
    VideoSource.QUARK -> "夸克"
    VideoSource.UC -> "UC"
    VideoSource.CLOUD189 -> "天翼云盘"
    VideoSource.YUN139 -> "移动云盘"
    VideoSource.GUANGYA -> "光鸭云盘"
    VideoSource.PAN115 -> "115网盘"
    VideoSource.XUNLEI -> "迅雷网盘"
    VideoSource.OTHER -> "其他"
}

private fun formatPlaybackPosition(position: Long): String {
    val seconds = (position.coerceAtLeast(0L) / 1000L)
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$remainder" else "$minutes:$remainder"
}

private fun formatRelativeTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = (now - timestamp).coerceAtLeast(0L)

    return when {
        diff < TimeUnit.MINUTES.toMillis(1) -> "刚刚"
        diff < TimeUnit.HOURS.toMillis(1) -> "${TimeUnit.MILLISECONDS.toMinutes(diff)}分钟前"
        diff < TimeUnit.DAYS.toMillis(1) -> "${TimeUnit.MILLISECONDS.toHours(diff)}小时前"
        else -> "${TimeUnit.MILLISECONDS.toDays(diff)}天前"
    }
}

@Composable
private fun HistoryThumbnail(
    thumbnailPath: String?,
    source: VideoSource,
    playbackPosition: Long,
    duration: Long,
    playedPercentage: Float,
) {
    val context = LocalContext.current
    val thumbShape = remember { RoundedCornerShape(12.dp) }
    Box(
        modifier = Modifier
            .width(min(132.dp, LocalConfiguration.current.screenWidthDp.dp * 0.34f))
            .aspectRatio(16f / 9f)
            .clip(thumbShape)
            .background(MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)),
    ) {
        // 图标常驻底层，缩略图加载成功时覆盖
        FluxIcon(
            imageVector = sourceIcon(source),
            contentDescription = source.name,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
            modifier = Modifier
                .align(Alignment.Center)
                .size(28.dp),
        )
        if (thumbnailPath != null) {
            val request = remember(context, thumbnailPath) {
                ImageRequest.Builder(context)
                    .data(thumbnailPath)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 底部暗角渐变，保证时长角标与进度条在亮色画面下也清晰可读
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)),
                    ),
                ),
        )

        // 左上角来源标签
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(5.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.56f))
                .padding(horizontal = 5.dp, vertical = 2.dp),
        ) {
            Text(
                text = sourceLabel(source),
                color = Color.White,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        // 右下角时间进度角标
        val timeBadge = if (duration > 0) {
            "${formatPlaybackPosition(playbackPosition)} / ${formatPlaybackPosition(duration)}"
        } else {
            formatPlaybackPosition(playbackPosition)
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(start = 6.dp, end = 6.dp, bottom = if (duration > 0) 6.dp else 4.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color.Black.copy(alpha = 0.62f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            Text(
                text = timeBadge,
                color = Color.White,
                fontSize = 9.sp,
                lineHeight = 11.sp,
            )
        }

        // 贴底集成进度条
        if (duration > 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.BottomCenter)
                    .background(Color.White.copy(alpha = 0.28f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(playedPercentage.coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}
