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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.fluxplayer.app.core.ui.components.FluxNotificationBanner
import com.fluxplayer.app.core.ui.components.FluxNotificationState
import com.fluxplayer.app.core.ui.components.MediaBottomSheet
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.feature.player.service.AudioSleepTimer
import com.fluxplayer.app.feature.player.state.rememberMediaPresentationState
import com.fluxplayer.app.feature.player.state.rememberMetadataState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.fluxplayer.app.core.ui.R as coreUiR

// region ── 播放器主题颜色（如 FluxTheme.colorScheme 获取，自动适配 MD3 / MIUIX 双引擎） ──
// 播放器始终使用暗色模式（NextPlayerTheme(darkTheme = true)），但具体暗色值由引擎决定

/** 播放器背景色 如 从主题引擎获取暗如 background */
@Composable
internal fun playerBg() = FluxTheme.colorScheme.background

/** 主文字色（暗色背景上的白�?/浅色文字如 */
@Composable
internal fun playerOnSurface() = FluxTheme.colorScheme.onSurface

/** 次要文字如 */
@Composable
internal fun playerOnSurfaceVariant() = FluxTheme.colorScheme.onSurfaceVariant

/** 进度条轨道色 如 主文字色低透明 */
@Composable
internal fun playerTrackColor() = FluxTheme.colorScheme.onSurface.copy(alpha = 0.25f)

/** 弹窗/卡片表面如 */
@Composable
internal fun playerSurface() = FluxTheme.colorScheme.surface

/** 弹窗表面容器如 */
@Composable
internal fun playerSurfaceContainer() = FluxTheme.colorScheme.surfaceBright

/** 输入�?/次要表面如 */
@Composable
internal fun playerSurfaceVariant() = FluxTheme.colorScheme.surfaceVariant

/** 主色如 */
@Composable
internal fun playerPrimary() = FluxTheme.colorScheme.primary

/** 主色上的文字如 */
@Composable
internal fun playerOnPrimary() = FluxTheme.colorScheme.onPrimary

/** 边框如 */
@Composable
internal fun playerOutline() = FluxTheme.colorScheme.outline

// endregion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlaybackScreen(
    player: Player,
    onBackClick: () -> Unit,
    coverArtworkUri: Uri? = null,
    bookPath: String? = null,
    bookName: String? = null,
    chapterNames: List<String> = emptyList(),
    chapterPaths: List<String> = emptyList(),
    introSkipSeconds: Int = 0,
    outroSkipSeconds: Int = 0,
    onSkipSettingsChanged: (Int, Int) -> Unit = { _, _ -> },
    onSaveResume: (Int, Long, Long) -> Unit = { _, _, _ -> },
    onSpeedChanged: (Float) -> Unit = {},
    chapterProgress: Map<Int, Pair<Long, Long>> = emptyMap(),
    currentChapterIndex: Int? = null,
    onSelectChapter: ((Int) -> Unit)? = null,
    sleepState: AudioSleepTimer.State? = null,
    onSleepChange: ((Int, Int) -> Unit)? = null,
    coverModel: Any? = null,
    loading: Boolean = false,
    loadingLabel: String? = null,
    downloadAction: (@Composable () -> Unit)? = null,
    onRefreshDirectory: (() -> Unit)? = null,
    directoryRefreshing: Boolean = false,
    directoryRefreshEnabled: Boolean = true,
    directoryMessage: String? = null,
    playbackError: String? = null,
    playbackErrorContent: (@Composable () -> Unit)? = null,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val lightBackground = FluxTheme.colorScheme.background.luminance() > 0.5f
    LaunchedEffect(lightBackground) {
        val activity = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>().firstOrNull()
        activity?.let {
            androidx.core.view.WindowCompat.getInsetsController(it.window, view).apply {
                isAppearanceLightStatusBars = lightBackground
                isAppearanceLightNavigationBars = lightBackground
            }
        }
    }
    val metadataState = rememberMetadataState(player)
    val mediaState = rememberMediaPresentationState(player)

    val title = metadataState.title ?: chapterNames.getOrNull(currentChapterIndex ?: 0).orEmpty()
    val selectedIndex = currentChapterIndex ?: player.currentMediaItemIndex.coerceAtLeast(0)
    fun selectChapter(index: Int) {
        if (index !in chapterNames.indices) return
        if (onSelectChapter != null) {
            onSelectChapter(index)
        } else {
            player.seekToDefaultPosition(index)
            player.playWhenReady = true
        }
    }

    val artworkUri: Uri? = coverArtworkUri
        ?: player.currentMediaItem?.mediaMetadata?.artworkUri

    // ── 拖拽状如 ──
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosition by remember { mutableFloatStateOf(0f) }
    val displayPosition = if (isScrubbing) scrubPosition else mediaState.position.toFloat()

    // ── 速度菜单 ──
    var showSpeedSheet by remember { mutableStateOf(false) }
    var currentSpeed by remember { mutableStateOf(player.playbackParameters.speed) }
    LaunchedEffect(player.playbackParameters) { currentSpeed = player.playbackParameters.speed }

    // ── 定时关闭（状态由 AudioSleepTimer 单例持有、Service 驱动倒计时，Activity 重建不丢） ──
    val localSleepState by AudioSleepTimer.state.collectAsStateWithLifecycle()
    val sleepTimerState = sleepState ?: localSleepState
    val sleepRemaining = sleepTimerState.remainingSeconds
    val sleepEpisodes = sleepTimerState.remainingEpisodes
    fun changeSleep(seconds: Int = 0, episodes: Int = 0) {
        if (onSleepChange != null) {
            onSleepChange(seconds, episodes)
        } else {
            when {
                episodes > 0 -> AudioSleepTimer.startEpisodes(episodes, selectedIndex)
                seconds > 0 -> AudioSleepTimer.startMinutes(seconds)
                else -> AudioSleepTimer.cancel()
            }
        }
    }
    var showSleepSheet by remember { mutableStateOf(false) }
    var sleepModeMinutes by remember { mutableStateOf(true) } // 定时弹窗：true=按分钟，false=按集数
    var sleepHourIdx by remember { mutableIntStateOf(0) } // 定时弹窗：小时滚轮索引
    var sleepMinIdx by remember { mutableIntStateOf(0) } // 定时弹窗：分钟滚轮索引
    var sleepEpisodeIdx by remember { mutableIntStateOf(0) } // 定时弹窗：集数滚轮索引
    LaunchedEffect(showSleepSheet) {
        if (showSleepSheet) {
            // 打开弹窗时回显：按当前激活状态设置模式与滚轮位置
            when {
                sleepRemaining > 0 && sleepEpisodes == 0 -> {
                    sleepModeMinutes = true
                    sleepHourIdx = (sleepRemaining / 3600).coerceIn(0, 23)
                    sleepMinIdx = ((sleepRemaining % 3600) / 60).coerceIn(0, 59)
                }
                sleepEpisodes > 0 -> {
                    sleepModeMinutes = false
                    sleepEpisodeIdx = sleepEpisodes.coerceIn(0, 10)
                }
                else -> {
                    sleepModeMinutes = true
                    sleepHourIdx = 0
                    sleepMinIdx = 0
                }
            }
        }
    }

    // ── 定时保存播放进度（本地进度每 5 秒刷新，落盘节流到每 20 秒） ──
    // 落盘写的是全量 preferences map，高频写放大明显；切章与退出另有即时保存兜底
    val chapterIndexByPath = remember(chapterPaths) {
        chapterPaths.withIndex().associate { it.value to it.index }
    }
    var localProgress by remember { mutableStateOf(chapterProgress) }
    LaunchedEffect(mediaState.isPlaying, currentChapterIndex, chapterIndexByPath) {
        if (onSelectChapter != null) return@LaunchedEffect
        if (!mediaState.isPlaying) return@LaunchedEffect
        var tick = 0
        while (true) {
            delay(5000)
            val mediaId = player.currentMediaItem?.mediaId
            // 如 mediaId 在 chapterPaths 中反查真实章节索引，兜底 currentMediaItemIndex
            val idx = if (mediaId != null && chapterIndexByPath.isNotEmpty()) {
                (chapterIndexByPath[mediaId] ?: player.currentMediaItemIndex).coerceAtLeast(0)
            } else {
                player.currentMediaItemIndex.coerceAtLeast(0)
            }
            val pos = player.currentPosition
            val dur = player.duration
            // duration 未就绪（C.TIME_UNSET）时跳过，避免存入无效数据
            if (dur > 0) {
                localProgress = localProgress + (idx to (pos to dur))
                if (++tick % 4 == 0) {
                    onSaveResume(idx, pos, dur)
                }
            }
        }
    }

    LaunchedEffect(chapterProgress) { localProgress = chapterProgress }

    // ── 切章时立即保存上一章进度 ──
    // 心跳保存每 5 秒一次，快速连点下一章时上一章进度会丢；自然播完的章节记为已播完
    DisposableEffect(player, chapterPaths) {
        var lastIndex = player.currentMediaItemIndex
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                if (onSelectChapter != null) return
                val prevIndex = lastIndex
                lastIndex = player.currentMediaItemIndex
                if (prevIndex == player.currentMediaItemIndex) return
                val prev = localProgress[prevIndex] ?: return
                val (_, dur) = prev
                if (dur > 0) {
                    val pos = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        dur // 自然播完：整章已听完
                    } else {
                        prev.first.coerceIn(0, dur) // 手动切走：用最近一次心跳的位置
                    }
                    onSaveResume(prevIndex, pos, dur)
                    localProgress = localProgress + (prevIndex to (pos to dur))
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 播放列表弹窗显示状态。
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var reverseChapterOrder by remember(bookPath) { mutableStateOf(false) }

    // 倍速弹窗（居中 Dialog：预设 + 大数字 + 滑块 0.1 粒度，滑动即生效）
    if (showSpeedSheet) {
        Dialog(onDismissRequest = { showSpeedSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(playerSurfaceContainer())
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                // 标题栏
                SheetHeader(
                    title = stringResource(R.string.audio_playback_speed),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_player_speed_btn),
                            contentDescription = null,
                            tint = playerPrimary(),
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onDismiss = { showSpeedSheet = false },
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 预设倍速（点选即生效）—— 含听书常用档位
                val speedPresets = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f)
                PresetChips(
                    options = speedPresets.map { formatSpeed(it) + "x" },
                    selected = speedPresets
                        .firstOrNull { kotlin.math.abs(it - currentSpeed) < 0.01f }
                        ?.let { formatSpeed(it) + "x" },
                    onSelect = { label ->
                        val speed = label.removeSuffix("x").toFloatOrNull() ?: 1.0f
                        currentSpeed = speed
                        player.setPlaybackSpeed(speed)
                        onSpeedChanged(speed)
                    },
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 支持每次微调 0.05 倍，预设和滑块使用相同精度。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(enabled = currentSpeed > 0.5f, onClick = {
                        currentSpeed = ((currentSpeed * 20).roundToInt() - 1).coerceAtLeast(10) / 20f
                        player.setPlaybackSpeed(currentSpeed)
                        onSpeedChanged(currentSpeed)
                    }) { Text("−", fontSize = 24.sp) }
                    Text(
                        text = formatSpeed(currentSpeed),
                        color = playerPrimary(),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "x",
                        color = playerOnSurfaceVariant(),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                    TextButton(enabled = currentSpeed < 4f, onClick = {
                        currentSpeed = ((currentSpeed * 20).roundToInt() + 1).coerceAtMost(80) / 20f
                        player.setPlaybackSpeed(currentSpeed)
                        onSpeedChanged(currentSpeed)
                    }) { Text("＋", fontSize = 24.sp) }
                }
                Text("调整立即试听，松手后保存。", color = playerOnSurfaceVariant(), fontSize = 12.sp)

                Spacer(modifier = Modifier.height(4.dp))

                // 滑块与微调按钮均使用 0.05 倍精度，拖动立即试听。
                CompactSlider(
                    value = currentSpeed,
                    label = stringResource(coreUiR.string.select_playback_speed),
                    onValueChange = { speed ->
                        currentSpeed = speed
                        player.setPlaybackSpeed(speed)
                    },
                    onValueChangeFinished = { onSpeedChanged(currentSpeed) },
                    valueRange = 0.5f..4.0f,
                    steps = 69,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(4.dp))

                // 两端刻度
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = "0.5x", fontSize = 11.sp, color = playerOnSurfaceVariant())
                    Text(text = "4.0x", fontSize = 11.sp, color = playerOnSurfaceVariant())
                }
            }
        }
    }

    // 鈹€鈹€ 閫熷害鑿滃崟 鈹€鈹€

    // 每次打开都读取当前书籍设置，草稿在确认后才生效。
    var showSkipSheet by remember(bookPath) { mutableStateOf(false) }
    var editIntro by remember(bookPath) { mutableIntStateOf(introSkipSeconds) }
    var editOutro by remember(bookPath) { mutableIntStateOf(outroSkipSeconds) }
    var introText by remember(bookPath) { mutableStateOf("") }
    var outroText by remember(bookPath) { mutableStateOf("") }
    LaunchedEffect(showSkipSheet, bookPath, introSkipSeconds, outroSkipSeconds) {
        if (showSkipSheet) {
            editIntro = introSkipSeconds.coerceIn(0, 300)
            editOutro = outroSkipSeconds.coerceIn(0, 300)
            introText = editIntro.toString()
            outroText = editOutro.toString()
        }
    }
    if (showSkipSheet) {
        Dialog(onDismissRequest = { showSkipSheet = false }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(playerSurfaceContainer())
                    .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                SheetHeader(title = stringResource(R.string.audio_skip_title), icon = { Icon(painterResource(R.drawable.ic_player_skip_btn), null, tint = playerPrimary()) }, onDismiss = { showSkipSheet = false })
                Text("应用于本书所有章节，保存后生效。", color = playerOnSurfaceVariant(), fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = introText,
                    onValueChange = {
                        introText = it.filter(Char::isDigit).take(3)
                        editIntro = introText.toIntOrNull()?.coerceIn(0, 300) ?: 0
                    },
                    label = { Text("片头秒数（0–300）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                SliderBlock(
                    title = "跳过片头", valueText = "$editIntro 秒", value = editIntro.toFloat(),
                    onValueChange = {
                        editIntro = it.roundToInt()
                        introText = editIntro.toString()
                    },
                    onValueChangeFinished = {}, valueRange = 0f..300f, steps = 59, startLabel = "0秒", endLabel = "300秒",
                )
                PresetChips(
                    options = listOf("0秒", "30秒", "60秒", "120秒"),
                    selected = "${editIntro}秒",
                    onSelect = {
                        editIntro = it.removeSuffix("秒").toInt()
                        introText = editIntro.toString()
                    },
                )
                TextButton(onClick = {
                    editIntro = (player.currentPosition / 1000).toInt().coerceIn(0, 300)
                    introText = editIntro.toString()
                }) { Text("当前位置设为片头结束（最多300秒）") }
                OutlinedTextField(
                    value = outroText,
                    onValueChange = {
                        outroText = it.filter(Char::isDigit).take(3)
                        editOutro = outroText.toIntOrNull()?.coerceIn(0, 300) ?: 0
                    },
                    label = { Text("片尾秒数（0–300）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                SliderBlock(
                    title = "跳过片尾", valueText = "$editOutro 秒", value = editOutro.toFloat(),
                    onValueChange = {
                        editOutro = it.roundToInt()
                        outroText = editOutro.toString()
                    },
                    onValueChangeFinished = {}, valueRange = 0f..300f, steps = 59, startLabel = "0秒", endLabel = "300秒",
                )
                PresetChips(
                    options = listOf("0秒", "30秒", "60秒", "120秒"),
                    selected = "${editOutro}秒",
                    onSelect = {
                        editOutro = it.removeSuffix("秒").toInt()
                        outroText = editOutro.toString()
                    },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = {
                        editIntro = 0
                        editOutro = 0
                        introText = "0"
                        outroText = "0"
                    }) { Text("全部归零") }
                    TextButton(
                        enabled = (introText.toIntOrNull() ?: -1) in 0..300 && (outroText.toIntOrNull() ?: -1) in 0..300,
                        onClick = {
                            onSkipSettingsChanged(editIntro, editOutro)
                            showSkipSheet = false
                        },
                    ) { Text("保存设置") }
                }
            }
        }
    }

    // 自定义定时先编辑，确认后启动；打开弹窗不会重置已有倒计时。
    if (showSleepSheet) {
        Dialog(onDismissRequest = { showSleepSheet = false }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(playerSurfaceContainer())
                    .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                SheetHeader(title = stringResource(R.string.audio_sleep_timer), icon = { Icon(painterResource(R.drawable.ic_player_timing_btn), null, tint = playerPrimary()) }, onDismiss = { showSleepSheet = false })
                if (sleepRemaining > 0) Text("当前剩余 ${sleepRemaining / 60}分${sleepRemaining % 60}秒", color = playerPrimary())
                if (sleepEpisodes > 0) Text(if (sleepEpisodes == 1) "当前设置：本章结束后停止" else "当前设置：再听 $sleepEpisodes 集", color = playerPrimary())
                TextButton(onClick = {
                    changeSleep(episodes = 1)
                    showSleepSheet = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("播完本章后停止")
                }
                PresetChips(
                    options = listOf("15分钟", "30分钟", "45分钟", "60分钟"),
                    selected = null,
                    onSelect = {
                        changeSleep(seconds = it.removeSuffix("分钟").toInt() * 60)
                        showSleepSheet = false
                    },
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SleepModeTab(text = "按时长", selected = sleepModeMinutes, onClick = { sleepModeMinutes = true }, modifier = Modifier.weight(1f))
                    SleepModeTab(text = "按集数", selected = !sleepModeMinutes, onClick = { sleepModeMinutes = false }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                if (sleepModeMinutes) {
                    Text("按实际收听时长计时，暂停和缓冲期间不计时。", color = playerOnSurfaceVariant(), fontSize = 12.sp)
                    SliderBlock(
                        title = "小时", valueText = "$sleepHourIdx 小时", value = sleepHourIdx.toFloat(),
                        onValueChange = { sleepHourIdx = it.roundToInt() }, onValueChangeFinished = {},
                        valueRange = 0f..23f, steps = 22, startLabel = "0小时", endLabel = "23小时",
                    )
                    SliderBlock(
                        title = "分钟", valueText = "$sleepMinIdx 分钟", value = sleepMinIdx.toFloat(),
                        onValueChange = { sleepMinIdx = it.roundToInt() }, onValueChangeFinished = {},
                        valueRange = 0f..59f, steps = 58, startLabel = "0分钟", endLabel = "59分钟",
                    )
                } else {
                    Text("包含当前章节；手动切章不消耗集数。", color = playerOnSurfaceVariant(), fontSize = 12.sp)
                    PresetChips(
                        options = listOf("2集", "5集", "10集"),
                        selected = "${sleepEpisodeIdx}集",
                        onSelect = { sleepEpisodeIdx = it.removeSuffix("集").toInt() },
                    )
                    SliderBlock(
                        title = "集数", valueText = "$sleepEpisodeIdx 集", value = sleepEpisodeIdx.toFloat(),
                        onValueChange = { sleepEpisodeIdx = it.roundToInt() }, onValueChangeFinished = {},
                        valueRange = 0f..10f, steps = 9, startLabel = "0集", endLabel = "10集",
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = sleepRemaining > 0 || sleepEpisodes > 0, onClick = {
                        changeSleep()
                        showSleepSheet = false
                    }) { Text("取消定时") }
                    TextButton(
                        enabled = if (sleepModeMinutes) sleepHourIdx * 3600 + sleepMinIdx * 60 > 0 else sleepEpisodeIdx > 0,
                        onClick = {
                            if (sleepModeMinutes) changeSleep(seconds = sleepHourIdx * 3600 + sleepMinIdx * 60) else changeSleep(episodes = sleepEpisodeIdx)
                            showSleepSheet = false
                        },
                    ) { Text("开始定时") }
                }
            }
        }
    }

    // ── 播放列表弹窗 ──
    if (showPlaylistSheet && chapterNames.isNotEmpty()) {
        ListeningPlaylistSheet(
            bookIdentity = bookPath,
            bookTitle = bookName?.takeIf { it.isNotBlank() } ?: title,
            coverModel = coverModel,
            fallbackArtwork = artworkUri,
            chapterNames = chapterNames,
            currentChapterIndex = selectedIndex,
            reverseChapterOrder = reverseChapterOrder,
            onReverseChapterOrderChange = { reverseChapterOrder = it },
            isPlaying = mediaState.isPlaying,
            chapterProgress = localProgress,
            directoryMessage = directoryMessage,
            directoryRefreshing = directoryRefreshing,
            directoryRefreshEnabled = directoryRefreshEnabled,
            onRefreshDirectory = onRefreshDirectory,
            onDismiss = { showPlaylistSheet = false },
            onSelectChapter = { index ->
                selectChapter(index)
                showPlaylistSheet = false
            },
        )
    }

    val notificationState = remember { FluxNotificationState() }
    val playbackArtwork = coverModel ?: artworkUri
    val displayBookTitle = bookName?.takeIf { it.isNotBlank() } ?: title
    var artworkTint by remember(playbackArtwork) { mutableStateOf(Color.Transparent) }
    var artworkBackdrop by remember(playbackArtwork) { mutableStateOf<ImageBitmap?>(null) }
    val artworkBreath = rememberArtworkBreath(mediaState.isPlaying)

    // 进入页面时轻微上移并淡入；切章、缓冲和播放状态变化不会重播动画。
    val entranceProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entranceProgress.animateTo(1f, tween(durationMillis = 260, easing = FastOutSlowInEasing))
    }

    // ── UI ──
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(playerBg()),
    ) {
        PlaybackArtworkBackground(artworkTint, artworkBackdrop, artworkBreath, Modifier.matchParentSize())
        // 当前章节索引
        val currentIndex = selectedIndex
        val chapterTitle = chapterNames.getOrElse(currentIndex) { title }
        val hasChapters = chapterNames.isNotEmpty()
        // 书名和章节名相同时只显示一次，避免重复
        val showChapterName = hasChapters && chapterTitle.isNotEmpty() && chapterTitle != displayBookTitle

        PlaybackPageLayout(
            modifier = Modifier.graphicsLayer {
                alpha = entranceProgress.value
                translationY = 16.dp.toPx() * (1f - entranceProgress.value)
            },
        ) { compact ->
            TopBar(onBackClick = onBackClick)

            // 常规高度使用剩余空间，小高度使用固定封面并允许整页滚动。
            PlaybackAlbumCover(
                artwork = playbackArtwork,
                title = displayBookTitle,
                onColor = { artworkTint = it },
                onBackdrop = { artworkBackdrop = it },
                breath = artworkBreath,
                modifier = Modifier.fillMaxWidth().then(if (compact) Modifier.height(180.dp) else Modifier.weight(1f)),
            )

            Spacer(modifier = Modifier.height(12.dp))

            // 保留最小高度，同时允许三行文字按系统字号自然扩展。
            Column(
                Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = displayBookTitle,
                    color = playerOnSurface(),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth().basicMarquee(initialDelayMillis = 2500),
                )
                if (showChapterName) {
                    Text(
                        text = chapterTitle,
                        color = playerOnSurfaceVariant(),
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth().basicMarquee(initialDelayMillis = 4500),
                    )
                }
                if (hasChapters) {
                    Text(
                        text = "第 ${currentIndex + 1} / ${chapterNames.size} 集",
                        modifier = Modifier.padding(top = 6.dp),
                        color = playerOnSurfaceVariant().copy(alpha = 0.7f),
                        fontSize = 11.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // ── 功能按钮行（对齐小梨：进度条上方，marginTop 32） ──
            BottomFunctionRow(
                currentSpeed = currentSpeed,
                sleepRemaining = sleepRemaining,
                sleepEpisodes = sleepEpisodes,
                introSkipSeconds = introSkipSeconds,
                outroSkipSeconds = outroSkipSeconds,
                onSleepClick = { showSleepSheet = true },
                onSkipClick = { showSkipSheet = true },
                onSpeedClick = { showSpeedSheet = true },
                onPlaylistClick = { showPlaylistSheet = true },
                downloadAction = downloadAction,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // ── 进度条 ──
            AudioSeekbar(
                position = displayPosition,
                duration = mediaState.duration.toFloat(),
                onSeek = {
                    scrubPosition = it
                    isScrubbing = true
                },
                onSeekFinished = {
                    player.seekTo(scrubPosition.toLong())
                    isScrubbing = false
                },
            )

            Spacer(modifier = Modifier.height(8.dp))

            // ── 控制条（最底部） ──
            TransportRow(player = player, isPlaying = mediaState.isPlaying, currentIndex = selectedIndex, chapterCount = chapterNames.size, onSelectChapter = ::selectChapter)

            Spacer(modifier = Modifier.height(32.dp))
        }

        if (mediaState.isBuffering || loading) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.6f),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MediaLoadingIndicator(
                        modifier = Modifier.size(48.dp),
                        color = Color.White,
                        strokeWidth = 3.dp,
                    )
                    loadingLabel?.let {
                        Text(
                            text = it,
                            color = Color.White,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (playbackError != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(20.dp),
            ) {
                if (playbackErrorContent != null) {
                    playbackErrorContent()
                } else {
                    Surface(shape = RoundedCornerShape(16.dp), color = playerSurfaceContainer()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(playbackError, color = FluxTheme.colorScheme.error)
                            androidx.compose.material3.TextButton(onClick = onRetry) { Text("重试本章") }
                        }
                    }
                }
            }
        }
        FluxNotificationBanner(
            event = notificationState.currentEvent,
            onDismiss = { notificationState.dismiss() },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
