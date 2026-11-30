package com.fluxplayer.app.feature.videopicker.screens.audiobook

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.tingshu.ListeningSource
import com.fluxplayer.app.core.ui.base.DataState
import com.fluxplayer.app.core.ui.components.MediaPageLoading as AudiobookLoadingIndicator
import com.fluxplayer.app.core.ui.components.MediaPullToRefreshBox as PullToRefreshBox
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.core.ui.theme.LocalMediaScrollBottomPadding
import com.fluxplayer.app.feature.player.AudiobookBookCard
import com.fluxplayer.app.feature.player.PlayConfirmDialog
import com.fluxplayer.app.feature.tingshu.TingshuSourceConfigPanel
import com.fluxplayer.app.feature.tingshu.TingshuSourceContent
import com.fluxplayer.app.feature.tingshu.TingshuViewModel
import com.fluxplayer.app.feature.videopicker.model.AudioBook

data class AudiobookNavigation(val title: String, val onBack: () -> Unit)

@Composable
fun AudiobookTabContent(
    viewModel: AudiobookViewModel = hiltViewModel(),
    onPlayChapter: (Uri, Uri?, Long, List<Uri>, Int) -> Unit = { _, _, _, _, _ -> },
    onShowingDetailChanged: (Boolean) -> Unit = {},
    onNavigationChanged: (AudiobookNavigation?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val sourceViewModel: TingshuViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val sources by sourceViewModel.repository.sources.collectAsStateWithLifecycle()
    val localState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var destination by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var showingDetail by remember { mutableStateOf(false) }
    // 长按书源卡片时就地弹出该源的配置面板，无需绕到「设置 → 听书配置」
    var configuringSource by remember { mutableStateOf<ListeningSource?>(null) }
    val sourceState by sourceViewModel.state.collectAsStateWithLifecycle()

    val detailChanged: (Boolean) -> Unit = {
        showingDetail = it
        onShowingDetailChanged(it)
    }
    val navigateBack: () -> Unit = {
        if (destination == "local") {
            destination = null
        } else {
            sourceViewModel.back()
            if (sourceViewModel.state.value.source == null) destination = null
        }
    }
    androidx.activity.compose.BackHandler(destination != null && !showingDetail, onBack = navigateBack)
    DisposableEffect(Unit) {
        onDispose { onNavigationChanged(null) }
    }
    LaunchedEffect(destination, sourceState.title, sourceState.canGoBack, showingDetail, sources) {
        onNavigationChanged(
            if (destination == null || showingDetail) {
                null
            } else {
                AudiobookNavigation(
                    title = if (destination == "local") {
                        "本地书库"
                    } else {
                        sourceState.title.ifBlank { sources.firstOrNull { it.id == destination }?.name ?: "最近听过" }
                    },
                    onBack = navigateBack,
                )
            },
        )
    }
    LaunchedEffect(destination) { if (destination == null) detailChanged(false) }
    if (destination == null) {
        com.fluxplayer.app.feature.tingshu.ListeningLibraryHome(
            sources = sources,
            localBookCount = (localState.scanState as? DataState.Success)?.value?.size ?: localState.partialBooks.size,
            hasLocalPath = localState.rootUri != null,
            onLocalClick = {
                destination = "local"
            },
            localBooks = (((localState.scanState as? DataState.Success)?.value ?: localState.partialBooks) + localState.recentLocalBooks)
                .distinctBy { it.folderPath },
            localResume = localState.resumeStates,
            localChapterProgress = localState.chapterProgress,
            localLastPlayedAt = localState.lastPlayedAt,
            onSourceClick = { source ->
                sourceViewModel.open(source)
                destination = source.id
            },
            onSourceLongClick = { source ->
                configuringSource = source
            },
            modifier = modifier,
        )
    } else {
        Column(modifier.fillMaxSize()) {
            if (destination == "local") {
                LocalAudiobookTabContent(
                    viewModel,
                    onPlayChapter,
                    detailChanged,
                    Modifier.weight(1f),
                )
            } else {
                TingshuSourceContent(onExit = { destination = null }, viewModel = sourceViewModel, modifier = Modifier.weight(1f), onShowingDetailChanged = detailChanged)
            }
        }
    }
    // 长按书源弹出的配置面板；设置页「听书配置」复用同一入口
    TingshuSourceConfigPanel(
        source = configuringSource,
        viewModel = sourceViewModel,
        onDismiss = { configuringSource = null },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalAudiobookTabContent(
    viewModel: AudiobookViewModel = hiltViewModel(),
    onPlayChapter: (Uri, Uri?, Long, List<Uri>, Int) -> Unit = { _, _, _, _, _ -> },
    onShowingDetailChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val directoryPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                viewModel.setRootUri(uri.toString())
            } catch (_: SecurityException) {
                viewModel.reportDirectoryError("目录授权失败，请选择可读取的文件夹")
            }
        }
    }

    uiState.scanError?.let { message ->
        Column {
            Text(message, color = FluxTheme.colorScheme.error)
            androidx.compose.material3.TextButton(onClick = { directoryPicker.launch(null) }) { Text("重新选择目录") }
        }
    }
    // 待确认播放的书籍：点击书籍只弹确认窗，确认后才起播
    var pendingBook by remember { mutableStateOf<AudioBook?>(null) }

    pendingBook?.let { book ->
        val resumeEntry = uiState.resumeStates[book.folderPath].orEmpty()
        val resumeIndex = resumeEntry.substringBefore('|').toIntOrNull()?.takeIf { it >= 0 }
        val uris = remember(book) { book.chapters.map { it.uri } }
        val startIndex = resumeIndex?.coerceIn(0, (uris.lastIndex).coerceAtLeast(0)) ?: 0
        val startMs = resumeEntry.substringAfter('|').toLongOrNull() ?: 0L
        PlayConfirmDialog(
            title = book.title,
            chapterCount = book.chapters.size,
            coverModel = book.coverUri,
            resumeLabel = resumeIndex?.let { "继续收听第 ${it + 1} 集" } ?: if (resumeEntry.startsWith("-1|")) "原章节已移除，将从第一章开始" else null,
            onDismiss = { pendingBook = null },
            onPlay = {
                pendingBook = null
                uris.getOrNull(startIndex)?.let { uri ->
                    onPlayChapter(uri, book.coverUri, startMs, uris, startIndex)
                }
            },
        )
    }

    if (uiState.rootUri == null) {
        // 空状态：未选择听书目录
        EmptySelectionView(
            onSelectDirectory = {
                directoryPicker.launch(null)
            },
            modifier = modifier,
        )
    } else {
        when (val state = uiState.scanState) {
            is DataState.Loading -> {
                val partialBooks = uiState.partialBooks
                if (partialBooks.isEmpty()) {
                    // 尚未扫到任何书：全屏转圈
                    Box(
                        modifier = modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        AudiobookLoadingIndicator("正在扫描本地书库…")
                    }
                } else {
                    // 已扫到部分书：立即展示书架，顶部提示扫描进度
                    Column(modifier = modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AudiobookLoadingIndicator("扫描中… 已发现 ${partialBooks.size} 本")
                        }
                        BookshelfList(
                            books = partialBooks,
                            onBookClick = { pendingBook = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            is DataState.Error -> {
                Box(
                    modifier = modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "扫描失败",
                            style = FluxTheme.typography.bodyLarge,
                            color = FluxTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = viewModel::refresh) {
                            Text("重试")
                        }
                    }
                }
            }

            is DataState.Success -> {
                val books = state.value
                if (books.isEmpty()) {
                    EmptyBooksView(
                        onChangeDirectory = { directoryPicker.launch(null) },
                        modifier = modifier,
                    )
                } else {
                    // 按最近播放排序（未播放过的保持扫描顺序）
                    val sortedBooks = remember(books, uiState.lastPlayedAt) {
                        books.sortedWith(
                            compareByDescending<AudioBook> {
                                uiState.lastPlayedAt[it.folderPath] ?: 0L
                            },
                        )
                    }
                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = { viewModel.refreshBooks() },
                        modifier = modifier,
                    ) {
                        BookshelfList(
                            books = sortedBooks,
                            resumeStates = uiState.resumeStates,
                            onBookClick = { pendingBook = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySelectionView(
    onSelectDirectory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp),
        ) {
            // 图标
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = FluxTheme.colorScheme.primary.copy(alpha = 0.15f),
                modifier = Modifier.size(120.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Icon(
                        imageVector = NextIcons.Audio,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = FluxTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            Text(
                text = "开始你的听书之旅",
                style = FluxTheme.typography.headlineSmall,
                color = FluxTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "请在设置 → 听书配置中选择本地书库路径，系统将自动整理书籍",
                style = FluxTheme.typography.bodyMedium,
                color = FluxTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 22.sp,
            )

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun EmptyBooksView(
    onChangeDirectory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "该目录下未找到书籍",
                style = FluxTheme.typography.bodyLarge,
                color = FluxTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "请确保每本书都在独立的子文件夹中",
                style = FluxTheme.typography.bodySmall,
                color = FluxTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text("请到设置 → 听书配置更换路径", color = FluxTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun BookshelfList(
    books: List<AudioBook>,
    onBookClick: (AudioBook) -> Unit,
    resumeStates: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    val bottomPadding = LocalMediaScrollBottomPadding.current
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp + bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(books, key = { it.folderPath }) { book ->
            AudiobookBookCard(
                book = book,
                resumeChapterIndex = resumeStates[book.folderPath]
                    ?.substringBefore('|')?.toIntOrNull(),
                onClick = { onBookClick(book) },
            )
        }
    }
}
