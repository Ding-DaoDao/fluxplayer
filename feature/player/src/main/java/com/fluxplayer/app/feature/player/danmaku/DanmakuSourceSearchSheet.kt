package com.fluxplayer.app.feature.player.danmaku

import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.DanmakuDownloadState
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.EpisodeInfo
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.FluxCircularProgressIndicator
import com.fluxplayer.app.core.ui.components.FluxIconButton
import com.fluxplayer.app.core.ui.components.FluxText
import com.fluxplayer.app.core.ui.components.MediaLoadingRow
import java.io.File
import java.util.regex.Pattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// ── 主题色（跟随当前 ColorScheme，弹幕弹窗显示在强制深色的视频页上） ──
private val SurfaceColor: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
private val SurfaceVariantColor: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceContainerHighest
private val TextPrimaryColor: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface
private val TextSecondaryColor: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val AccentColor: Color
    @Composable get() = MaterialTheme.colorScheme.primary
private val AccentDimColor: Color
    @Composable get() = MaterialTheme.colorScheme.primaryContainer
private val DividerColor: Color
    @Composable get() = MaterialTheme.colorScheme.outlineVariant
private val ErrorColor: Color
    @Composable get() = MaterialTheme.colorScheme.error

/** 弹幕搜索弹窗的视图模式（跨 show/hide 持久化） */
enum class DanmakuSearchViewMode { SEARCH, LOCAL_FILE }

/**
 * 弹幕搜索弹窗 —— 可拖动、深色主题、整合搜索与本地文件浏览。
 * viewMode/keyword/localDir 由外部（ViewModel）管理，关闭再打开时画面保持不变。
 */
@Composable
fun DanmakuSearchSheet(
    show: Boolean,
    sources: List<DanmakuSource>,
    downloadState: DanmakuDownloadState,
    activeSourceId: String?,
    sourceResultCounts: Map<String, Int>,
    currentViewMode: DanmakuSearchViewMode,
    onViewModeChange: (DanmakuSearchViewMode) -> Unit,
    currentKeyword: String,
    onKeywordChange: (String) -> Unit,
    currentLocalDir: File,
    onLocalDirChange: (File) -> Unit,
    browserRoot: String,
    onSearch: (DanmakuSource, String) -> Unit,
    onSelectSource: (DanmakuSource) -> Unit,
    onReorderSources: (List<DanmakuSource>) -> Unit = {},
    onSelectAnime: (AnimeMatch) -> Unit,
    onSelectEpisode: (EpisodeInfo) -> Unit,
    onDismiss: () -> Unit,
    onResetSearch: () -> Unit = onDismiss,
    onRetry: () -> Unit = onResetSearch,
    onNavigateBack: () -> Unit = onResetSearch,
    onFileSelected: (File) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (!show) return

    val context = LocalContext.current

    // 文件列表状态（由 localDir 驱动刷新，跨 show/hide 不需要持久化）
    var fileList by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var isLoadingFiles by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(checkStoragePermission()) }

    LaunchedEffect(currentViewMode, currentLocalDir, hasPermission) {
        if (currentViewMode != DanmakuSearchViewMode.LOCAL_FILE) return@LaunchedEffect
        if (!hasPermission) {
            fileList = emptyList()
            isLoadingFiles = false
            return@LaunchedEffect
        }
        isLoadingFiles = true
        fileList = withContext(Dispatchers.IO) {
            try {
                val dir = if (currentLocalDir.isDirectory) currentLocalDir else File("/storage/emulated/0/Video")
                val files = listFilesInDirectory(dir, context)
                files.sortedWith(naturalFileComparator()).mapNotNull { file ->
                    if (file.isDirectory) {
                        FileItem(file.name, file, true)
                    } else if (file.name.endsWith(".xml", true) ||
                        file.name.endsWith(".json", true) ||
                        file.name.endsWith(".bilibili", true)
                    ) {
                        FileItem(file.name, file, false)
                    } else {
                        null
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        isLoadingFiles = false
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 半透明背景 — 点击关闭
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.3f))
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        )

        Card(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .widthIn(min = 300.dp, max = 360.dp),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceColor),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding(),
            ) {
                when (currentViewMode) {
                    DanmakuSearchViewMode.SEARCH -> {
                        // ── 标题栏（合并/自适应：剧集页、下载中/错误页保留动漫名，可返回上级时显示返回箭头） ──
                        val animeSelected = downloadState as? DanmakuDownloadState.AnimeSelected
                        val errorState = downloadState as? DanmakuDownloadState.Error
                        val downloadingState = downloadState as? DanmakuDownloadState.Downloading
                        val showBackButton = animeSelected != null || errorState?.canNavigateBack == true
                        val headerTitle = animeSelected?.anime?.title
                            ?: downloadingState?.animeTitle
                            ?: errorState?.animeTitle
                            ?: "弹幕搜索"
                        val effectiveActiveSourceId = activeSourceId
                            ?: sources.firstOrNull { it.enabled }?.id
                            ?: sources.firstOrNull()?.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showBackButton) {
                                FluxIconButton(
                                    onClick = onNavigateBack,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_arrow_left),
                                        contentDescription = "返回",
                                        tint = TextPrimaryColor,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.size(44.dp))
                            }
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = headerTitle,
                                    color = TextPrimaryColor,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FluxIconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = "关闭",
                                    tint = TextSecondaryColor,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        // ── 搜索框（紧凑型：左侧清空按钮 + 右侧搜索按钮，按当前选中源搜索） ──
                        var keywordFieldValue by remember {
                            mutableStateOf(TextFieldValue(currentKeyword, TextRange(currentKeyword.length)))
                        }
                        LaunchedEffect(currentKeyword) {
                            if (keywordFieldValue.text != currentKeyword) {
                                keywordFieldValue = TextFieldValue(currentKeyword, TextRange(currentKeyword.length))
                            }
                        }
                        val triggerSearch = {
                            val targetSource = sources.firstOrNull { it.id == effectiveActiveSourceId }
                                ?: sources.firstOrNull { it.enabled }
                                ?: sources.firstOrNull()
                            val kw = keywordFieldValue.text.trim()
                            if (kw.isNotEmpty() && targetSource != null) {
                                onSearch(targetSource, kw)
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceVariantColor)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (keywordFieldValue.text.isNotEmpty()) {
                                FluxIconButton(
                                    onClick = {
                                        keywordFieldValue = TextFieldValue("")
                                        onKeywordChange("")
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = "清空搜索框",
                                        tint = TextSecondaryColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier.size(44.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_search),
                                        contentDescription = null,
                                        tint = TextSecondaryColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (keywordFieldValue.text.isEmpty()) {
                                    Text(
                                        "搜索动漫...",
                                        color = TextSecondaryColor.copy(alpha = 0.5f),
                                        fontSize = 13.sp,
                                    )
                                }
                                BasicTextField(
                                    value = keywordFieldValue,
                                    onValueChange = { newValue ->
                                        val changed = keywordFieldValue.text != newValue.text
                                        keywordFieldValue = newValue
                                        if (changed) onKeywordChange(newValue.text)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    textStyle = TextStyle(color = TextPrimaryColor, fontSize = 13.sp),
                                    singleLine = true,
                                    cursorBrush = SolidColor(AccentColor),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Text,
                                        imeAction = ImeAction.Search,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onSearch = { triggerSearch() },
                                    ),
                                )
                            }
                            if (keywordFieldValue.text.isNotBlank()) {
                                FluxIconButton(
                                    onClick = triggerSearch,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_search),
                                        contentDescription = "搜索",
                                        tint = AccentColor,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        // ── 本地文件入口 ──
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onViewModeChange(DanmakuSearchViewMode.LOCAL_FILE)
                                    hasPermission = checkStoragePermission()
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_danmaku),
                                contentDescription = null,
                                tint = AccentColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "本地文件",
                                color = TextPrimaryColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.weight(1f))
                            Text("›", color = TextSecondaryColor, fontSize = 14.sp)
                        }

                        // ── 弹幕源标签栏（支持长按拖动永久调整顺序，全程可见） ──
                        ReorderableSourceTabRow(
                            sources = sources,
                            activeSourceId = effectiveActiveSourceId,
                            sourceResultCounts = sourceResultCounts,
                            onSelectSource = onSelectSource,
                            onReorderSources = onReorderSources,
                        )

                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(DividerColor),
                        )

                        // ── 当前已加载弹幕固定提示条（无需往下翻即可一眼看到正在使用的结果） ──
                        val currentAnimeState = downloadState as? DanmakuDownloadState.AnimeSelected
                        val loadedEp = currentAnimeState?.currentEpisode
                        if (loadedEp != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AccentDimColor.copy(alpha = 0.6f))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "当前使用",
                                    color = AccentColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.width(6.dp))
                                val sourceLabel = currentAnimeState.source?.name?.takeIf { it.isNotBlank() }
                                val epLabel = loadedEp.title.ifBlank { "第${loadedEp.episodeNumber}集" }
                                Text(
                                    text = if (sourceLabel != null) "$sourceLabel · $epLabel" else epLabel,
                                    color = TextPrimaryColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        // ── 小节标签（结果数/剧集数提示） ──
                        val sectionLabel = when (val state = downloadState) {
                            is DanmakuDownloadState.SearchResult ->
                                "搜索结果 · ${state.animeList.size} 项"
                            is DanmakuDownloadState.AnimeSelected ->
                                "选择剧集 · 共 ${state.episodes.size} 集"
                            is DanmakuDownloadState.Idle -> "尚未搜索"
                            else -> null
                        }
                        sectionLabel?.let {
                            Text(
                                text = it,
                                color = TextSecondaryColor,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }

                        // ── 内容区域 ──
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            when (val state = downloadState) {
                                is DanmakuDownloadState.Idle -> IdleHint()
                                is DanmakuDownloadState.Searching -> SearchingStep()
                                is DanmakuDownloadState.SearchResult -> SearchResultList(
                                    animeList = state.animeList,
                                    onSelectAnime = onSelectAnime,
                                )
                                is DanmakuDownloadState.AnimeSelected -> EpisodeSelectionList(
                                    episodes = state.episodes,
                                    currentEpisodeId = state.currentEpisode?.episodeId,
                                    onSelectEpisode = onSelectEpisode,
                                )
                                is DanmakuDownloadState.Downloading -> DownloadingStep()
                                is DanmakuDownloadState.Ready -> {}
                                is DanmakuDownloadState.Error -> ErrorStep(
                                    message = state.message,
                                    onRetry = onRetry,
                                    onNavigateBack = if (state.canNavigateBack) onNavigateBack else null,
                                )
                            }
                        }
                    }

                    DanmakuSearchViewMode.LOCAL_FILE -> {
                        val parent = currentLocalDir.parentFile
                        val canGoUp = parent != null &&
                            parent != currentLocalDir &&
                            currentLocalDir.absolutePath != browserRoot &&
                            (parent.absolutePath + "/").startsWith(browserRoot + "/")

                        // 返回 + 标题
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FluxIconButton(
                                onClick = {
                                    if (canGoUp) {
                                        onLocalDirChange(parent!!)
                                    } else {
                                        onViewModeChange(DanmakuSearchViewMode.SEARCH)
                                    }
                                },
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_left),
                                    contentDescription = "返回",
                                    tint = TextPrimaryColor,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "选择弹幕文件",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimaryColor,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        // 当前路径
                        Text(
                            text = currentLocalDir.absolutePath,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryColor.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                        )

                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(DividerColor),
                        )

                        // 文件列表
                        if (!hasPermission) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    "需要存储权限才能浏览文件",
                                    color = TextSecondaryColor,
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(12.dp))
                                TextButton(
                                    onClick = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            context.startActivity(
                                                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                                            )
                                        }
                                    },
                                ) {
                                    FluxText("授予权限", color = AccentColor)
                                }
                            }
                        } else if (isLoadingFiles) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                FluxCircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        } else if (fileList.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                FluxText(
                                    "未找到弹幕文件",
                                    color = TextSecondaryColor.copy(alpha = 0.6f),
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                items(fileList, key = { it.file.absolutePath }) { item ->
                                    FileItemRow(
                                        item = item,
                                        onClick = {
                                            if (item.isDirectory) {
                                                onLocalDirChange(item.file)
                                            } else {
                                                onFileSelected(item.file)
                                            }
                                        },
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

// ── 搜索相关步骤 ──

@Composable
private fun IdleHint() {
    Box(
        modifier = Modifier
            .fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "输入关键字，点击搜索源开始搜索",
            color = TextSecondaryColor.copy(alpha = 0.4f),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun SearchingStep() {
    Box(
        modifier = Modifier
            .fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FluxCircularProgressIndicator(
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text("正在搜索…", color = TextSecondaryColor, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SearchResultList(
    animeList: List<AnimeMatch>,
    onSelectAnime: (AnimeMatch) -> Unit,
) {
    if (animeList.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text("未找到匹配结果", color = TextSecondaryColor.copy(alpha = 0.4f), fontSize = 12.sp)
        }
    } else {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(
                items = animeList,
                key = { index, anime -> "${anime.animeId}:${anime.url.orEmpty()}:$index" },
            ) { _, anime ->
                AnimeItem(anime = anime, onClick = { onSelectAnime(anime) })
            }
        }
    }
}

@Composable
private fun AnimeItem(anime: AnimeMatch, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(AccentDimColor, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = anime.title.take(1),
                color = AccentColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = anime.title,
                color = TextPrimaryColor,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (anime.type.isNotBlank()) {
                    Text(anime.type, color = AccentColor, fontSize = 11.sp)
                }
                if (anime.episodeCount > 0) {
                    Text(
                        "共${anime.episodeCount}集",
                        color = TextSecondaryColor,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeSelectionList(
    episodes: List<EpisodeInfo>,
    currentEpisodeId: Int? = null,
    onSelectEpisode: (EpisodeInfo) -> Unit,
) {
    if (episodes.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text("暂无剧集信息", color = TextSecondaryColor.copy(alpha = 0.4f), fontSize = 12.sp)
        }
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(currentEpisodeId, episodes) {
            if (currentEpisodeId != null) {
                val targetIndex = episodes.indexOfFirst { it.episodeId == currentEpisodeId }
                if (targetIndex >= 0) {
                    listState.scrollToItem((targetIndex - 2).coerceAtLeast(0))
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(
                items = episodes,
                key = { index, episode -> "${episode.episodeId}:${episode.url.orEmpty()}:$index" },
            ) { _, episode ->
                val isCurrent = currentEpisodeId != null && episode.episodeId == currentEpisodeId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isCurrent) AccentDimColor.copy(alpha = 0.45f) else Color.Transparent)
                        .clickable { onSelectEpisode(episode) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = episode.title.ifBlank { "第${episode.episodeNumber}集" },
                        color = if (isCurrent) AccentColor else TextPrimaryColor,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (isCurrent) "当前" else "下载",
                        color = AccentColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * 支持长按左右拖动调整顺序的弹幕源标签栏（从左到右即自动匹配优先顺序）。
 *
 * 使用 Row + horizontalScroll + 确定性位移阈值计算，彻底避免 LazyRow 布局帧延迟导致的抖动与无法拖动：
 * - 单一 pointerInput 区分短按点击与长按拖动，零手势竞争；
 * - 记录每个标签的真实像素宽度，跨过邻居半宽即单向交换并精确补偿位移；
 * - 拖动到左右边缘时自动平滑滚动，任意源（含末尾自定义源、B站源等）均可一路拖到最左侧首位。
 */
@Composable
private fun ReorderableSourceTabRow(
    sources: List<DanmakuSource>,
    activeSourceId: String?,
    sourceResultCounts: Map<String, Int>,
    onSelectSource: (DanmakuSource) -> Unit,
    onReorderSources: (List<DanmakuSource>) -> Unit,
) {
    val scrollState = rememberScrollState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val spacingPx = with(density) { 6.dp.toPx() }
    val horizontalPaddingPx = with(density) { 12.dp.toPx() }

    val latestSources by rememberUpdatedState(sources)
    val latestOnSelect by rememberUpdatedState(onSelectSource)
    val latestOnReorder by rememberUpdatedState(onReorderSources)

    var localSources by remember { mutableStateOf(sources) }
    var draggingSourceId by remember { mutableStateOf<String?>(null) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    val itemWidths = remember { mutableStateMapOf<String, Float>() }

    LaunchedEffect(sources) {
        if (draggingSourceId == null) {
            localSources = sources
        }
    }

    fun tryDeterministicSwap(activeId: String) {
        while (true) {
            val from = localSources.indexOfFirst { it.id == activeId }
            if (from !in localSources.indices) return

            if (dragOffsetX > 0f && from < localSources.lastIndex) {
                val nextId = localSources[from + 1].id
                val nextStep = (itemWidths[nextId] ?: 120f) + spacingPx
                if (dragOffsetX > nextStep / 2f) {
                    val mutable = localSources.toMutableList()
                    val moved = mutable.removeAt(from)
                    mutable.add(from + 1, moved)
                    localSources = mutable
                    dragOffsetX -= nextStep
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    continue
                }
            } else if (dragOffsetX < 0f && from > 0) {
                val prevId = localSources[from - 1].id
                val prevStep = (itemWidths[prevId] ?: 120f) + spacingPx
                if (dragOffsetX < -prevStep / 2f) {
                    val mutable = localSources.toMutableList()
                    val moved = mutable.removeAt(from)
                    mutable.add(from - 1, moved)
                    localSources = mutable
                    dragOffsetX += prevStep
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    continue
                }
            }
            break
        }
    }

    // 计算当前拖动项在内容坐标系中的左边缘 X
    fun computeItemContentLeft(index: Int): Float {
        var x = horizontalPaddingPx
        for (i in 0 until index) {
            x += (itemWidths[localSources[i].id] ?: 120f) + spacingPx
        }
        return x
    }

    // 拖动靠近左右边缘时自动平滑滚动
    LaunchedEffect(draggingSourceId) {
        val activeId = draggingSourceId ?: return@LaunchedEffect
        while (isActive && draggingSourceId == activeId) {
            val from = localSources.indexOfFirst { it.id == activeId }
            if (from in localSources.indices && viewportWidthPx > 0f) {
                val itemWidth = itemWidths[activeId] ?: 120f
                val visualLeftInViewport = computeItemContentLeft(from) + dragOffsetX - scrollState.value
                val visualRightInViewport = visualLeftInViewport + itemWidth
                val edgeThreshold = 48f
                val scrollDelta = when {
                    visualLeftInViewport < edgeThreshold && scrollState.value > 0 -> -14f
                    visualRightInViewport > viewportWidthPx - edgeThreshold &&
                        scrollState.value < scrollState.maxValue -> 14f
                    else -> 0f
                }
                if (scrollDelta != 0f) {
                    val consumed = scrollState.scrollBy(scrollDelta)
                    if (consumed != 0f) {
                        dragOffsetX += consumed
                        tryDeterministicSwap(activeId)
                    }
                }
            }
            delay(16L)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { viewportWidthPx = it.width.toFloat() }
            .horizontalScroll(scrollState, enabled = draggingSourceId == null)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        localSources.forEach { source ->
            key(source.id) {
                val isDragging = source.id == draggingSourceId
                SourceTab(
                    source = source,
                    active = source.id == activeSourceId,
                    resultCount = sourceResultCounts[source.id] ?: 0,
                    modifier = Modifier
                        .onSizeChanged { itemWidths[source.id] = it.width.toFloat() }
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer {
                            if (isDragging) {
                                translationX = dragOffsetX
                                scaleX = 1.06f
                                scaleY = 1.06f
                                shadowElevation = 8f
                            }
                        }
                        .pointerInput(source.id) {
                            val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val isLongPress = try {
                                    val up = withTimeout(longPressTimeout) {
                                        waitForUpOrCancellation()
                                    }
                                    if (up != null) {
                                        // 短按未移动 → 选中该弹幕源
                                        latestOnSelect(source)
                                    }
                                    false
                                } catch (_: PointerEventTimeoutCancellationException) {
                                    // 仅在真正按住不放达到长按阈值时进入拖动模式
                                    true
                                }
                                if (!isLongPress) return@awaitEachGesture

                                draggingSourceId = source.id
                                dragOffsetX = 0f
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                try {
                                    drag(down.id) { change ->
                                        val dx = change.positionChange().x
                                        change.consume()
                                        if (dx != 0f) {
                                            dragOffsetX += dx
                                            tryDeterministicSwap(source.id)
                                        }
                                    }
                                } finally {
                                    // 拖动排序后自动确保被拖动的源处于启用状态，使其立刻按新优先级参与自动匹配
                                    val finalOrder = localSources.map { item ->
                                        if (item.id == source.id && !item.enabled) item.copy(enabled = true) else item
                                    }
                                    localSources = finalOrder
                                    draggingSourceId = null
                                    dragOffsetX = 0f
                                    if (finalOrder != latestSources) {
                                        latestOnReorder(finalOrder)
                                    }
                                }
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun SourceTab(
    source: DanmakuSource,
    active: Boolean,
    resultCount: Int,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .graphicsLayer { alpha = if (source.enabled || active) 1f else 0.55f }
            .clip(shape)
            .background(if (active) AccentColor else SurfaceVariantColor)
            .border(
                width = if (active) 1.5.dp else 1.dp,
                color = if (active) {
                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.35f)
                } else {
                    DividerColor.copy(alpha = 0.5f)
                },
                shape = shape,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onPrimary),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = source.name,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) MaterialTheme.colorScheme.onPrimary else TextPrimaryColor.copy(alpha = 0.85f),
            maxLines = 1,
        )
        if (resultCount > 0) {
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (active) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.22f)
                        } else {
                            AccentColor.copy(alpha = 0.18f)
                        },
                    )
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = resultCount.toString(),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else AccentColor,
                )
            }
        }
    }
}

@Composable
private fun DownloadingStep() {
    Box(
        modifier = Modifier
            .fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MediaLoadingRow(
                modifier = Modifier.fillMaxWidth(0.6f),
                color = AccentColor,
                trackColor = AccentDimColor,
            )
            Spacer(Modifier.height(8.dp))
            Text("正在下载弹幕…", color = TextSecondaryColor, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ErrorStep(
    message: String,
    onRetry: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Text("加载失败", color = ErrorColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                color = TextSecondaryColor,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentColor),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                ) {
                    Text("重试", color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp)
                }
                if (onNavigateBack != null) {
                    TextButton(
                        onClick = onNavigateBack,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("返回上级", color = TextSecondaryColor, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

// ── 本地文件浏览器内部组件 ──

@Composable
private fun FileItemRow(item: FileItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FluxText(
            text = if (item.isDirectory) "📁" else "📄",
            modifier = Modifier.size(18.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = item.name,
            color = TextPrimaryColor,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private data class FileItem(
    val name: String,
    val file: File,
    val isDirectory: Boolean,
)

private fun checkStoragePermission(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        true
    }
}

private fun listFilesInDirectory(dir: File, context: android.content.Context): List<File> {
    val directFiles = dir.listFiles()
    if (directFiles != null) return directFiles.toList()

    return try {
        val files = mutableListOf<File>()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.MIME_TYPE,
        )
        val selection = "${MediaStore.Files.FileColumns.DATA} LIKE ?"
        val selectionArgs = arrayOf("${dir.absolutePath}/%")
        val cursor = context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            projection,
            selection,
            selectionArgs,
            null,
        )
        cursor?.use {
            val dataColumn = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
            val seen = mutableSetOf<String>()
            while (it.moveToNext()) {
                val path = it.getString(dataColumn) ?: continue
                val relativePath = path.removePrefix(dir.absolutePath + "/")
                if (relativePath.contains("/")) {
                    val dirName = relativePath.substringBefore("/")
                    val childDir = File(dir, dirName)
                    if (seen.add(dirName) && childDir.isDirectory) {
                        files.add(childDir)
                    }
                } else {
                    if (seen.add(relativePath)) {
                        files.add(File(path))
                    }
                }
            }
        }
        files
    } catch (_: Exception) {
        emptyList()
    }
}

private fun naturalFileComparator(): Comparator<File> {
    val digitPattern = Pattern.compile("\\d+")
    return Comparator { a, b ->
        val nameA = a.name
        val nameB = b.name
        val matcherA = digitPattern.matcher(nameA)
        val matcherB = digitPattern.matcher(nameB)
        var indexA = 0
        var indexB = 0
        while (indexA < nameA.length && indexB < nameB.length) {
            val hasNumA = matcherA.find(indexA)
            val hasNumB = matcherB.find(indexB)
            if (hasNumA && hasNumB && matcherA.start() == indexA && matcherB.start() == indexB) {
                val numA = nameA.substring(matcherA.start(), matcherA.end()).toLong()
                val numB = nameB.substring(matcherB.start(), matcherB.end()).toLong()
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return@Comparator cmp
                indexA = matcherA.end()
                indexB = matcherB.end()
            } else {
                val charA = nameA[indexA]
                val charB = nameB[indexB]
                val cmp = charA.compareTo(charB)
                if (cmp != 0) return@Comparator cmp
                indexA++
                indexB++
            }
        }
        (nameA.length - indexA).compareTo(nameB.length - indexB)
    }
}
