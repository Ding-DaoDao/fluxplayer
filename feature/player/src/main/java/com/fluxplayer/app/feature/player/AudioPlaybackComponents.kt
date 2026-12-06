package com.fluxplayer.app.feature.player

import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import com.fluxplayer.app.core.ui.cache.rememberBookCoverImageLoader
import com.fluxplayer.app.core.ui.components.ChapterDragScrollbar
import com.fluxplayer.app.core.ui.components.FluxNotificationBanner
import com.fluxplayer.app.core.ui.components.FluxNotificationState
import com.fluxplayer.app.core.ui.components.MediaBottomSheet as ModalBottomSheet
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.feature.player.service.AudioSleepTimer
import com.fluxplayer.app.feature.player.state.rememberMediaPresentationState
import com.fluxplayer.app.feature.player.state.rememberMetadataState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.fluxplayer.app.core.ui.R as coreUiR


// region ── 子组如 ──

/**
 * 统一弹窗标题栏：图标圆 + 标题 + 副标题 + 右上角关闭。
 */
@Composable
internal fun SheetHeader(
    title: String,
    icon: @Composable () -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = playerPrimary().copy(alpha = 0.12f),
            modifier = Modifier.size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                icon()
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = playerOnSurface(),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = playerOnSurfaceVariant(),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        trailingAction?.invoke()
        IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp)) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.audio_close),
                tint = playerOnSurfaceVariant(),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SleepModeTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) playerSurface() else Color.Transparent,
        border = if (selected) BorderStroke(0.5.dp, playerOutline()) else null,
        modifier = modifier,
    ) {
        Text(
            text = text,
            color = if (selected) playerPrimary() else playerOnSurfaceVariant(),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 9.dp),
        )
    }
}

@Composable
internal fun CircleNavButton(
    text: String,
    onClick: () -> Unit,
    selected: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) playerPrimary() else playerSurface(),
        border = if (selected) null else BorderStroke(0.5.dp, playerOutline()),
        modifier = Modifier.size(44.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                text = text,
                color = if (selected) playerOnPrimary() else playerOnSurfaceVariant(),
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

/** 标准滑块保留主题配色，并提供读屏、方向键与进度设置操作。 */
@Composable
internal fun CompactSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    modifier: Modifier = Modifier,
    label: String,
    enabled: Boolean = true,
) {
    Slider(
        value = value.coerceIn(valueRange),
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        colors = SliderDefaults.colors(
            thumbColor = playerPrimary(),
            activeTrackColor = playerPrimary(),
            inactiveTrackColor = playerOnSurface().copy(alpha = 0.15f),
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = label },
    )
}

/**
 * 滑块区域：标签行、可访问的标准滑块与两端刻度。
 */
@Composable
internal fun SliderBlock(
    title: String,
    valueText: String?,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    startLabel: String,
    endLabel: String,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = playerOnSurface(),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.weight(1f))
            if (valueText != null) {
                Text(
                    text = valueText,
                    color = playerPrimary(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        CompactSlider(
            value = value,
            label = title,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = startLabel, fontSize = 11.sp, color = playerOnSurfaceVariant())
            Text(text = endLabel, fontSize = 11.sp, color = playerOnSurfaceVariant())
        }
    }
}

/**
 * 预设值胶囊行：横向均分，选中主色高亮，点选回调。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetChips(
    options: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { opt ->
            val isSelected = opt == selected
            Surface(
                onClick = { onSelect(opt) },
                shape = RoundedCornerShape(50),
                color = if (isSelected) playerPrimary() else playerSurfaceVariant(),
                border = if (isSelected) null else BorderStroke(0.5.dp, playerOutline()),
            ) {
                Text(
                    text = opt,
                    color = if (isSelected) playerOnPrimary() else playerOnSurfaceVariant(),
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
internal fun TopBar(onBackClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左：返回箭头
        IconButton(onClick = onBackClick, modifier = Modifier.size(44.dp)) {
            Icon(
                painter = painterResource(coreUiR.drawable.ic_arrow_left),
                contentDescription = stringResource(R.string.audio_back),
                tint = FluxTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
internal fun InfoTag(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = FluxTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
    ) {
        Text(
            text = text,
            color = FluxTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
        )
    }
}

@Composable
internal fun AudioSeekbar(
    position: Float,
    duration: Float,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        CompactSlider(
            value = position.coerceIn(0f, duration.coerceAtLeast(0f)),
            onValueChange = onSeek,
            onValueChangeFinished = onSeekFinished,
            valueRange = 0f..duration.coerceAtLeast(1f),
            label = stringResource(coreUiR.string.player_controls_progress),
            enabled = duration > 0f,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatTime(position.toLong()),
                fontSize = 12.sp,
                color = FluxTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
            Text(
                text = formatTime(duration.toLong()),
                fontSize = 12.sp,
                color = FluxTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
internal fun TransportRow(player: Player, isPlaying: Boolean, currentIndex: Int, chapterCount: Int, onSelectChapter: (Int) -> Unit) {
    val playPauseState = androidx.media3.ui.compose.state.rememberPlayPauseButtonState(player)
    val onSurface = FluxTheme.colorScheme.onSurface
    val primary = FluxTheme.colorScheme.primary

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 快退（对齐小梨 ic_player_backward）
        IconButton(onClick = {
            player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
        }) {
            Icon(
                painter = painterResource(R.drawable.ic_player_backward),
                contentDescription = stringResource(R.string.audio_rewind_10s),
                tint = onSurface.copy(alpha = 0.55f),
                modifier = Modifier.size(28.dp),
            )
        }

        // 上一集（对齐小梨 ic_player_seek_to_previous）
        IconButton(onClick = {
            if (currentIndex > 0) {
                onSelectChapter(currentIndex - 1)
            } else {
                player.seekTo(0)
            }
        }) {
            Icon(
                painter = painterResource(R.drawable.ic_player_seek_to_previous),
                contentDescription = stringResource(R.string.audio_previous_episode),
                tint = onSurface.copy(alpha = 0.55f),
                modifier = Modifier.size(28.dp),
            )
        }

        // 播放 / 暂停（透明背景 + 满尺寸大图标，三角圆润）
        Box(
            modifier = Modifier.size(80.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = { playPauseState.onClick() },
                modifier = Modifier.size(80.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (playPauseState.showPlay) {
                            R.drawable.ic_player_play
                        } else {
                            R.drawable.ic_player_pause
                        },
                    ),
                    contentDescription = if (playPauseState.showPlay) {
                        stringResource(R.string.audio_play)
                    } else {
                        stringResource(R.string.audio_pause)
                    },
                    tint = onSurface.copy(alpha = 0.9f),
                    modifier = Modifier.size(72.dp),
                )
            }
        }

        // 下一集（对齐小梨 ic_player_seek_to_next）
        val hasNext = currentIndex < chapterCount - 1
        IconButton(
            onClick = { if (hasNext) onSelectChapter(currentIndex + 1) },
            enabled = hasNext,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_player_seek_to_next),
                contentDescription = stringResource(R.string.audio_next_episode),
                tint = onSurface.copy(alpha = if (hasNext) 0.55f else 0.22f),
                modifier = Modifier.size(28.dp),
            )
        }

        // 快进（对齐小梨 ic_player_forward）
        IconButton(onClick = {
            player.seekTo((player.currentPosition + 10_000L).coerceAtMost(player.duration.coerceAtLeast(0)))
        }) {
            Icon(
                painter = painterResource(R.drawable.ic_player_forward),
                contentDescription = stringResource(R.string.audio_forward_10s),
                tint = onSurface.copy(alpha = 0.55f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
internal fun BottomFunctionRow(
    currentSpeed: Float,
    sleepRemaining: Int,
    sleepEpisodes: Int,
    introSkipSeconds: Int,
    outroSkipSeconds: Int,
    onSleepClick: () -> Unit,
    onSkipClick: () -> Unit,
    onSpeedClick: () -> Unit,
    onPlaylistClick: () -> Unit,
    downloadAction: (@Composable () -> Unit)? = null,
) {
    val sleepLabel = if (sleepRemaining > 0) {
        val mins = sleepRemaining / 60
        val secs = sleepRemaining % 60
        "$mins:%02d".format(secs)
    } else if (sleepEpisodes == 1) {
        "本章结束"
    } else if (sleepEpisodes > 1) {
        "再听${sleepEpisodes}集"
    } else {
        stringResource(R.string.audio_sleep_label)
    }
    val onSurfaceAlpha = FluxTheme.colorScheme.onSurface.copy(alpha = 0.8f)

    // 下载入口位于目录右侧，与已有功能按钮共用同一行。
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 定时（对齐小梨 ic_player_timing_btn）
        FunctionButton(
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_player_timing_btn),
                    contentDescription = null,
                    tint = if (sleepRemaining > 0 || sleepEpisodes > 0) FluxTheme.colorScheme.primary else onSurfaceAlpha,
                    modifier = Modifier.size(28.dp),
                )
            },
            label = sleepLabel,
            onClick = onSleepClick,
            modifier = Modifier.weight(1f),
        )

        // 跳过头尾（对齐小梨 ic_player_skip_btn）
        FunctionButton(
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_player_skip_btn),
                    contentDescription = null,
                    tint = if (introSkipSeconds > 0 || outroSkipSeconds > 0) FluxTheme.colorScheme.primary else onSurfaceAlpha,
                    modifier = Modifier.size(28.dp),
                )
            },
            label = if (introSkipSeconds > 0 || outroSkipSeconds > 0) "头${introSkipSeconds}s/尾${outroSkipSeconds}s" else stringResource(R.string.audio_skip_intro_outro),
            onClick = onSkipClick,
            modifier = Modifier.weight(1f),
        )

        // 倍速（对齐小梨 ic_player_speed_btn）
        FunctionButton(
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_player_speed_btn),
                    contentDescription = null,
                    tint = onSurfaceAlpha,
                    modifier = Modifier.size(28.dp),
                )
            },
            label = "${formatSpeed(currentSpeed)}x",
            onClick = onSpeedClick,
            modifier = Modifier.weight(1f),
        )

        // 目录（对齐小梨 ic_player_list_btn）
        FunctionButton(
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_player_list_btn),
                    contentDescription = null,
                    tint = onSurfaceAlpha,
                    modifier = Modifier.size(28.dp),
                )
            },
            label = stringResource(R.string.audio_list),
            onClick = onPlaylistClick,
            modifier = Modifier.weight(1f),
        )
        if (downloadAction != null) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                downloadAction()
            }
        }
    }
}

@Composable
fun AudioDownloadButton(onClick: () -> Unit) {
    FunctionButton(
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_player_download_btn),
                contentDescription = null,
                tint = FluxTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                modifier = Modifier.size(28.dp),
            )
        },
        label = "下载",
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FunctionButton(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 68.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(FluxTheme.colorScheme.onSurface.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) { icon() }
        Text(text = label, fontSize = 10.sp, color = FluxTheme.colorScheme.onSurfaceVariant, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.heightIn(min = 24.dp))
    }
}

// endregion

// region ── 工具函数 ──

internal fun formatTime(ms: Long): String {
    if (ms <= 0) return "00:00:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}

/** 倍速格式化：1.0 → "1"，1.25 → "1.25"，1.4 → "1.4"（先四舍五入到百分位，防浮点误差）。 */
internal fun formatSpeed(speed: Float): String {
    val rounded = (speed * 100f).roundToInt() / 100f
    if (rounded % 1f == 0f) return rounded.toInt().toString()
    return "%.2f".format(rounded).trimEnd('0').trimEnd('.')
}

// endregion

// region ── Loading 界面 ──

/**
 * player 未就绪时如 loading 界面，避免黑屏�?
 * 显示模糊封面背景 + 居中进度指示器�?
 */
@Composable
fun AudioLoadingScreen(coverArtworkUri: Uri? = null, title: String? = null) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(FluxTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (coverArtworkUri != null) {
                Box(
                    modifier = Modifier
                        .size(width = 150.dp, height = 200.dp)
                        .shadow(20.dp, RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .background(FluxTheme.colorScheme.surface),
                ) {
                    AsyncImage(
                        imageLoader = rememberBookCoverImageLoader(),
                        model = coverArtworkUri,
                        contentDescription = stringResource(R.string.audio_album_cover),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(modifier = Modifier.height(28.dp))
            }
            if (title != null) {
                Text(
                    text = title,
                    color = FluxTheme.colorScheme.onSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 32.dp),
                )
                Spacer(modifier = Modifier.height(16.dp))
            }
            MediaLoadingIndicator(
                modifier = Modifier.size(40.dp),
                color = FluxTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }
    }
}

// endregion

/** 小高度与大字号时启用滚动并给封面有限高度，保证底部控制始终可达。 */
@Composable
internal fun PlaybackPageLayout(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(compact: Boolean) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(
        modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        val compact = maxHeight < 640.dp || fontScale > 1.3f
        Column(
            Modifier.fillMaxSize()
                .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 24.dp),
        ) {
            content(compact)
        }
    }
}
