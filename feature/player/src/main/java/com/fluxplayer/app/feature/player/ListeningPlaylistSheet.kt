package com.fluxplayer.app.feature.player

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.fluxplayer.app.core.ui.cache.rememberBookCoverImageLoader
import com.fluxplayer.app.core.ui.components.ChapterDragScrollbar
import com.fluxplayer.app.core.ui.components.MediaBottomSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.fluxplayer.app.core.ui.R as coreUiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningPlaylistSheet(
    bookIdentity: String?,
    bookTitle: String,
    coverModel: Any?,
    fallbackArtwork: Uri?,
    chapterNames: List<String>,
    currentChapterIndex: Int,
    reverseChapterOrder: Boolean,
    onReverseChapterOrderChange: (Boolean) -> Unit,
    isPlaying: Boolean,
    chapterProgress: Map<Int, Pair<Long, Long>>,
    directoryMessage: String?,
    directoryRefreshing: Boolean,
    directoryRefreshEnabled: Boolean,
    onRefreshDirectory: (() -> Unit)?,
    onDismiss: () -> Unit,
    onSelectChapter: (Int) -> Unit,
) {
    var query by remember(bookIdentity) { mutableStateOf("") }
    var chapterNumber by remember(bookIdentity) { mutableStateOf("") }
    var locatedIndex by remember(bookIdentity) { mutableStateOf<Int?>(null) }
    val matching = remember(chapterNames, query, reverseChapterOrder) {
        val base = matchingListeningChapters(chapterNames, query)
        if (reverseChapterOrder) base.asReversed() else base
    }
    val currentIndex = currentChapterIndex.coerceIn(chapterNames.indices)
    val initialListPosition = if (reverseChapterOrder) chapterNames.lastIndex - currentIndex else currentIndex
    val playlistListState = rememberLazyListState(initialFirstVisibleItemIndex = initialListPosition)
    val playedChapterIndexes = remember(chapterProgress) {
        chapterProgress.filterValues { (position, duration) -> duration > 0 && position > 0 }.keys
    }
    val displayedPlayedChapters = remember(playedChapterIndexes, reverseChapterOrder, chapterNames.size) {
        if (reverseChapterOrder) playedChapterIndexes.map { chapterNames.lastIndex - it }.toSet() else playedChapterIndexes
    }
    val playlistScope = rememberCoroutineScope()
    val jumpIndex = listeningChapterNumber(chapterNumber, chapterNames.size)

    MediaBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 2.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val artwork = coverModel ?: fallbackArtwork
                Surface(shape = RoundedCornerShape(14.dp), color = playerPrimary().copy(alpha = 0.12f), modifier = Modifier.size(48.dp)) {
                    if (artwork != null) {
                        AsyncImage(
                            model = artwork,
                            imageLoader = rememberBookCoverImageLoader(),
                            contentDescription = "$bookTitle 封面",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                painter = painterResource(R.drawable.ic_player_list_btn),
                                contentDescription = null,
                                tint = playerPrimary(),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("章节目录", color = playerOnSurface(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = bookTitle,
                        color = playerOnSurfaceVariant(),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(shape = CircleShape, color = playerPrimary().copy(alpha = 0.12f)) {
                    Text(
                        text = "${chapterNames.size} 章",
                        color = playerPrimary(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
                if (onRefreshDirectory != null) {
                    IconButton(
                        onClick = onRefreshDirectory,
                        enabled = directoryRefreshEnabled && !directoryRefreshing,
                        modifier = Modifier.size(42.dp),
                    ) {
                        if (directoryRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "更新目录", tint = playerOnSurfaceVariant())
                        }
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭目录", tint = playerOnSurfaceVariant(), modifier = Modifier.size(20.dp))
                }
            }

            PlaylistSearchField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistAction(
                    text = if (reverseChapterOrder) "↓ 倒序" else "↑ 正序",
                    onClick = { onReverseChapterOrderChange(!reverseChapterOrder) },
                    modifier = Modifier.width(82.dp).height(42.dp),
                    emphasized = false,
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = playerSurfaceVariant().copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, playerOutline().copy(alpha = 0.35f)),
                    modifier = Modifier.weight(1f).height(42.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("跳至", color = playerOnSurfaceVariant(), fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (chapterNumber.isEmpty()) {
                                Text("章数", color = playerOnSurfaceVariant().copy(alpha = 0.65f), fontSize = 13.sp)
                            }
                            BasicTextField(
                                value = chapterNumber,
                                onValueChange = { chapterNumber = it.filter(Char::isDigit).take(8) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                textStyle = TextStyle(color = playerOnSurface(), fontSize = 14.sp),
                                cursorBrush = SolidColor(playerPrimary()),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text("章", color = playerOnSurfaceVariant(), fontSize = 12.sp)
                    }
                }
                PlaylistAction(
                    text = "定位",
                    onClick = {
                        val index = jumpIndex ?: return@PlaylistAction
                        query = ""
                        val targetPosition = if (reverseChapterOrder) chapterNames.lastIndex - index else index
                        playlistScope.launch {
                            while (playlistListState.layoutInfo.totalItemsCount != chapterNames.size) withFrameNanos { }
                            playlistListState.scrollToItem(targetPosition)
                            locatedIndex = index
                            delay(1800)
                            if (locatedIndex == index) locatedIndex = null
                        }
                    },
                    modifier = Modifier.width(62.dp).height(42.dp),
                    emphasized = jumpIndex != null,
                    enabled = jumpIndex != null,
                )
            }

            if (directoryMessage != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = playerPrimary().copy(alpha = 0.08f),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = directoryMessage,
                        color = playerOnSurfaceVariant(),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }
            if (query.isNotBlank()) {
                Text(
                    text = "找到 ${matching.size} 章",
                    color = playerOnSurfaceVariant(),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 22.dp, top = 4.dp, bottom = 2.dp),
                )
            }

            if (matching.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("没有匹配的章节，试试其他关键词", color = playerOnSurfaceVariant(), fontSize = 14.sp)
                }
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = playlistListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 52.dp, top = 6.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(matching, key = { _, index -> "${bookIdentity.orEmpty()}:$index" }) { _, index ->
                            val progress = chapterProgress[index]
                            val progressLabel = if (progress != null && progress.second > 0) {
                                val percent = (progress.first * 100 / progress.second).coerceIn(0, 100)
                                if (percent >= 95) "已听完" else if (percent > 0) "听了 $percent%" else null
                            } else {
                                null
                            }
                            val isCurrent = index == currentIndex
                            PlaylistChapterRow(
                                index = index,
                                title = chapterNames[index],
                                isCurrent = isCurrent,
                                isPlaying = isPlaying,
                                progressLabel = progressLabel,
                                isLocated = locatedIndex == index,
                                onClick = { onSelectChapter(index) },
                            )
                        }
                    }
                    if (query.isBlank()) {
                        ChapterDragScrollbar(
                            listState = playlistListState,
                            totalCount = chapterNames.size,
                            playedChapters = displayedPlayedChapters,
                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
                        )
                    }
                }
            }

            if (query.isBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaylistAction(
                        text = stringResource(R.string.audio_nav_top),
                        onClick = { playlistScope.launch { playlistListState.scrollToItem(0) } },
                        modifier = Modifier.weight(1f).height(38.dp),
                        emphasized = false,
                    )
                    PlaylistAction(
                        text = stringResource(R.string.audio_nav_current),
                        onClick = {
                            val targetPosition = if (reverseChapterOrder) chapterNames.lastIndex - currentIndex else currentIndex
                            playlistScope.launch { playlistListState.scrollToItem(targetPosition.coerceIn(chapterNames.indices)) }
                        },
                        modifier = Modifier.weight(1f).height(38.dp),
                        emphasized = true,
                    )
                    PlaylistAction(
                        text = stringResource(R.string.audio_nav_bottom),
                        onClick = { playlistScope.launch { playlistListState.scrollToItem(chapterNames.lastIndex) } },
                        modifier = Modifier.weight(1f).height(38.dp),
                        emphasized = false,
                    )
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun PlaylistSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = playerSurfaceVariant().copy(alpha = 0.45f),
        border = BorderStroke(1.dp, playerOutline().copy(alpha = 0.35f)),
        modifier = modifier.height(50.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = playerOnSurfaceVariant(), modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text("搜索章节名称", color = playerOnSurfaceVariant().copy(alpha = 0.72f), fontSize = 14.sp)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(color = playerOnSurface(), fontSize = 14.sp),
                    cursorBrush = SolidColor(playerPrimary()),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty()) {
                Surface(
                    onClick = { onValueChange("") },
                    shape = CircleShape,
                    color = playerSurfaceContainer(),
                ) {
                    Text("清除", color = playerOnSurfaceVariant(), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun PlaylistAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = when {
            !enabled -> playerSurfaceVariant().copy(alpha = 0.25f)
            emphasized -> playerPrimary()
            else -> playerSurfaceVariant().copy(alpha = 0.4f)
        },
        border = if (emphasized && enabled) null else BorderStroke(1.dp, playerOutline().copy(alpha = 0.3f)),
        modifier = modifier,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                text = text,
                color = if (emphasized && enabled) playerOnPrimary() else playerOnSurfaceVariant(),
                fontSize = 12.sp,
                fontWeight = if (emphasized && enabled) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlaylistChapterRow(
    index: Int,
    title: String,
    isCurrent: Boolean,
    isPlaying: Boolean,
    progressLabel: String?,
    isLocated: Boolean,
    onClick: () -> Unit,
) {
    val highlight = isCurrent || isLocated
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = when {
            isCurrent -> playerPrimary().copy(alpha = 0.14f)
            isLocated -> playerPrimary().copy(alpha = 0.08f)
            else -> playerSurface()
        },
        border = if (isCurrent) BorderStroke(1.dp, playerPrimary().copy(alpha = 0.28f)) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = if (isCurrent) playerPrimary() else playerSurfaceVariant().copy(alpha = 0.55f),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    if (isCurrent) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = playerOnPrimary(), modifier = Modifier.size(20.dp))
                    } else {
                        Text(
                            text = "${index + 1}",
                            color = playerOnSurfaceVariant(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = if (isCurrent) playerOnSurface() else playerOnSurfaceVariant(),
                    fontSize = 14.sp,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val supportingText = if (isCurrent) {
                    if (isPlaying) "正在播放" else "已暂停"
                } else {
                    progressLabel
                }
                if (supportingText != null) {
                    Text(
                        text = supportingText,
                        color = if (highlight) playerPrimary() else playerOnSurfaceVariant(),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}