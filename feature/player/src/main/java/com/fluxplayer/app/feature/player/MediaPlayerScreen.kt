package com.fluxplayer.app.feature.player

import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.fluxplayer.app.core.model.ControlButtonsPosition
import com.fluxplayer.app.core.model.DanmakuDownloadState
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.model.PlayerPreferences
import com.fluxplayer.app.core.ui.R as coreUiR
import com.fluxplayer.app.core.ui.components.FluxNotificationBanner
import com.fluxplayer.app.core.ui.components.FluxNotificationState
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.extensions.copy
import com.fluxplayer.app.feature.player.buttons.NextButton
import com.fluxplayer.app.feature.player.buttons.PlayPauseButton
import com.fluxplayer.app.feature.player.buttons.PlayerButton
import com.fluxplayer.app.feature.player.buttons.PreviousButton
import com.fluxplayer.app.feature.player.danmaku.Danmaku
import com.fluxplayer.app.feature.player.danmaku.DanmakuController
import com.fluxplayer.app.feature.player.danmaku.DanmakuOverlay
import com.fluxplayer.app.feature.player.danmaku.DanmakuSearchSheet
import com.fluxplayer.app.feature.player.extensions.copy as mediaItemCopy
import com.fluxplayer.app.feature.player.extensions.formatted
import com.fluxplayer.app.feature.player.extensions.introMs
import com.fluxplayer.app.feature.player.extensions.nameRes
import com.fluxplayer.app.feature.player.extensions.outroMs
import com.fluxplayer.app.feature.player.state.ControlsVisibilityState
import com.fluxplayer.app.feature.player.state.VerticalGesture
import com.fluxplayer.app.feature.player.state.rememberBrightnessState
import com.fluxplayer.app.feature.player.state.rememberControlsVisibilityState
import com.fluxplayer.app.feature.player.state.rememberErrorState
import com.fluxplayer.app.feature.player.state.rememberIntroOutroState
import com.fluxplayer.app.feature.player.state.rememberMediaPresentationState
import com.fluxplayer.app.feature.player.state.rememberMetadataState
import com.fluxplayer.app.feature.player.state.rememberPictureInPictureState
import com.fluxplayer.app.feature.player.state.rememberRotationState
import com.fluxplayer.app.feature.player.state.rememberSeekGestureState
import com.fluxplayer.app.feature.player.state.rememberTapGestureState
import com.fluxplayer.app.feature.player.state.rememberVideoZoomAndContentScaleState
import com.fluxplayer.app.feature.player.state.rememberVolumeAndBrightnessGestureState
import com.fluxplayer.app.feature.player.state.rememberVolumeState
import com.fluxplayer.app.feature.player.state.seekAmountFormatted
import com.fluxplayer.app.feature.player.state.seekToPositionFormated
import com.fluxplayer.app.feature.player.ui.DoubleTapIndicator
import com.fluxplayer.app.feature.player.ui.OverlayShowView
import com.fluxplayer.app.feature.player.ui.OverlayView
import com.fluxplayer.app.feature.player.ui.QualityOption
import com.fluxplayer.app.feature.player.ui.SubtitleConfiguration
import com.fluxplayer.app.feature.player.ui.VerticalProgressView
import com.fluxplayer.app.feature.player.ui.controls.ControlsBottomView
import com.fluxplayer.app.feature.player.ui.controls.ControlsTopView
import com.fluxplayer.app.feature.player.ui.controls.CustomSpeedDialog
import com.fluxplayer.app.feature.player.ui.controls.SpeedBar
import com.fluxplayer.app.feature.player.ui.controls.speedMarkFraction
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val LocalControlsVisibilityState = compositionLocalOf<ControlsVisibilityState?> { null }

private fun currentIntroOutroKey(player: Player, viewModel: PlayerViewModel): String {
    // 优先使用播放列表父目录（同目录共享片头片尾设置）
    val dirKey = viewModel.playlistParentPath
    if (dirKey.isNotEmpty()) return dirKey
    val currentMediaItem = player.currentMediaItem ?: return ""
    return currentMediaItem.mediaId.ifEmpty { currentMediaItem.localConfiguration?.uri?.toString() ?: "" }
}

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    player: Player?,
    viewModel: PlayerViewModel,
    playerPreferences: PlayerPreferences,
    danmakuList: List<Danmaku>?,
    danmakuFileUri: Uri?,
    danmakuEnabled: Boolean,
    danmakuForCurrentEpisode: Boolean = false,
    modifier: Modifier = Modifier,
    onSurfaceView: ((SurfaceView?) -> Unit)? = null,
    onSelectSubtitleClick: () -> Unit,
    onSubtitleFileSelected: (Uri) -> Unit = {},
    onDanmakuPickFile: () -> Unit,
    onDanmakuLocalFileSelected: ((Uri) -> Unit)? = null,
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current
    val vibrator = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(VibratorManager::class.java)
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }
    val notificationState = remember { FluxNotificationState() }
    LaunchedEffect(Unit) {
        viewModel.messageEvents.collect { notificationState.show(it) }
    }
    val volumeState = rememberVolumeState(
        player = player,
        showVolumePanelIfHeadsetIsOn = playerPreferences.showSystemVolumePanel,
    )
    player ?: return
    val metadataState = rememberMetadataState(player)
    val mediaPresentationState = rememberMediaPresentationState(player)
    val controlsVisibilityState = rememberControlsVisibilityState(
        player = player,
        hideAfter = playerPreferences.controllerAutoHideTimeout.seconds,
    )
    val tapGestureState = rememberTapGestureState(
        player = player,
        doubleTapGesture = playerPreferences.doubleTapGesture,
        seekIncrementMillis = playerPreferences.seekIncrement.seconds.inWholeMilliseconds,
        longPressSpeed = playerPreferences.longPressControlsSpeed,
        useDynamicLongPressSpeed = playerPreferences.useDynamicLongPressSpeed,
        dynamicLongPressMultiplier = playerPreferences.dynamicLongPressMultiplier,
    )
    val seekGestureState = rememberSeekGestureState(
        player = player,
        sensitivity = playerPreferences.seekSensitivity,
        enableSeekGesture = playerPreferences.useSeekControls,
    )
    val pictureInPictureState = rememberPictureInPictureState(
        player = player,
        autoEnter = playerPreferences.autoPip,
    )
    val videoZoomAndContentScaleState = rememberVideoZoomAndContentScaleState(
        player = player,
        initialContentScale = playerPreferences.playerVideoZoom,
        enableZoomGesture = playerPreferences.useZoomControls,
        enablePanGesture = playerPreferences.enablePanGesture,
        onEvent = viewModel::onVideoZoomEvent,
    )
    val brightnessState = rememberBrightnessState()
    val volumeAndBrightnessGestureState = rememberVolumeAndBrightnessGestureState(
        volumeState = volumeState,
        brightnessState = brightnessState,
        enableVolumeGesture = playerPreferences.enableVolumeSwipeGesture,
        enableBrightnessGesture = playerPreferences.enableBrightnessSwipeGesture,
        volumeGestureSensitivity = playerPreferences.volumeGestureSensitivity,
        brightnessGestureSensitivity = playerPreferences.brightnessGestureSensitivity,
    )
    val rotationState = rememberRotationState(
        player = player,
        screenOrientation = playerPreferences.playerScreenOrientation,
    )
    val errorState = rememberErrorState(player = player)

    // Intro/Outro 状态
    val introOutroState = rememberIntroOutroState()

    // 自动重试（rememberSaveable：旋转/重建后不重复触发重试）
    var hasAutoRetried by rememberSaveable { mutableStateOf(false) }

    // 清晰度选项和标签
    var qualityOptions by remember { mutableStateOf<List<QualityOption>>(emptyList()) }
    var videoResolution by rememberSaveable(
        stateSaver = listSaver(
            save = { listOf(it.first, it.second) },
            restore = { Pair(it[0], it[1]) },
        ),
    ) { mutableStateOf(Pair(0, 0)) }
    var selectedQualityLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var isSwitchingQuality by rememberSaveable { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    // 当前播放速度追踪
    var currentSpeed by remember { mutableStateOf(player.playbackParameters.speed) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                currentSpeed = playbackParameters.speed
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 从 VideoQualityCache 预加载清晰度选项（云盘视频）
    LaunchedEffect(player.currentMediaItem?.mediaId) {
        try {
            val uri = player.currentMediaItem?.localConfiguration?.uri ?: return@LaunchedEffect
            val uriStr = uri.toString()
            val mediaId = player.currentMediaItem?.mediaId.orEmpty()
            val ownerUri = android.net.Uri.parse(mediaId)
            val ownerProvider = com.fluxplayer.app.core.common.CloudUriScheme.getProvider(ownerUri)
            val ownerBindings = com.fluxplayer.app.core.common.CloudAccountIdentity.bindings.get().orEmpty() +
                (ownerProvider?.let { mapOf(it to (ownerUri.getQueryParameter("account") ?: "legacy")) } ?: emptyMap())
            val playUrl = uriStr.substringBefore("#")
            // SharedPreferences 全量扫描 + JSON 解析在后台线程执行，避免阻塞主线程
            val cachedOptions = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default + com.fluxplayer.app.core.common.CloudAccountIdentity.bindings.asContextElement(ownerBindings)) {
                val videoQualityCache = com.fluxplayer.app.core.common.VideoQualityCache(context.applicationContext)
                val options = when {
                    uriStr.contains("#pan123Play=true#") ->
                        videoQualityCache.getQualityOptionsByUrl("pan123", playUrl)
                    uriStr.contains("#ucPlay=true#") ->
                        videoQualityCache.getQualityOptionsByUrl("uc", playUrl)
                    uriStr.contains("#quarkPlay=true#") ->
                        videoQualityCache.getQualityOptionsByUrl("quark", playUrl)
                    uriStr.contains("#alipanPlay=true#") ->
                        videoQualityCache.getQualityOptionsByUrl("alipan", playUrl)
                    else -> null
                }
                // 反向索引查找失败时，直接扫描 SharedPreferences 匹配 URL
                if (options != null) {
                    options
                } else {
                    val provider = when {
                        uriStr.contains("#pan123Play=true#") -> "pan123"
                        uriStr.contains("#ucPlay=true#") -> "uc"
                        uriStr.contains("#quarkPlay=true#") -> "quark"
                        uriStr.contains("#alipanPlay=true#") -> "alipan"
                        else -> null
                    } ?: return@withContext null
                    val prefs = context.applicationContext.getSharedPreferences(
                        "video_quality_cache",
                        android.content.Context.MODE_PRIVATE,
                    )
                    prefs.all.entries
                        .filter { it.key.startsWith("${com.fluxplayer.app.core.common.CloudAccountIdentity.cacheKey(provider)}_") && !it.key.startsWith("url_index_") }
                        .firstNotNullOfOrNull { (_, value) ->
                            try {
                                val json = org.json.JSONObject(value as String)
                                val arr = json.getJSONArray("options")
                                val found = (0 until arr.length()).any { i ->
                                    arr.getJSONObject(i).getString("url") == playUrl
                                }
                                if (found) {
                                    (0 until arr.length()).map { i ->
                                        val opt = arr.getJSONObject(i)
                                        com.fluxplayer.app.core.common.VideoQualityCache.QualityOption(
                                            label = opt.getString("label"),
                                            url = opt.getString("url"),
                                        )
                                    }
                                } else {
                                    null
                                }
                            } catch (_: Exception) {
                                null
                            }
                        }
                }
            }
            if (cachedOptions != null) {
                qualityOptions = cachedOptions.map { opt ->
                    QualityOption(label = opt.label, uri = android.net.Uri.parse(opt.url))
                }
            }
        } catch (_: Exception) {}
    }

    // 监听视频尺寸变化，确保分辨率信息实时更新
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                videoResolution = Pair(videoSize.width, videoSize.height)
            }
        }
        // 同步当前已解码的视频尺寸
        val initialSize = player.videoSize
        if (initialSize.width > 0 && initialSize.height > 0) {
            videoResolution = Pair(initialSize.width, initialSize.height)
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 当前清晰度标签：优先 qualityOptions，其次分辨率兜底
    val currentQualityLabel: String = selectedQualityLabel
        ?: qualityOptions.firstOrNull()?.label
        ?: if (videoResolution.first > 0 && videoResolution.second > 0) {
            formatResolution(videoResolution.first, videoResolution.second)
        } else {
            ""
        }

    // 顶部像素分辨率行：格式 "1920x1080"
    val videoInfoLine = if (videoResolution.first > 0 && videoResolution.second > 0) {
        "${videoResolution.first}x${videoResolution.second}"
    } else {
        ""
    }

    // DanmakuController 引用
    var danmakuController by remember { mutableStateOf<DanmakuController?>(null) }

    LaunchedEffect(pictureInPictureState.isInPictureInPictureMode) {
        if (pictureInPictureState.isInPictureInPictureMode) {
            controlsVisibilityState.hideControls()
        }
    }

    LaunchedEffect(tapGestureState.isLongPressGestureInAction) {
        if (tapGestureState.isLongPressGestureInAction) {
            if (playerPreferences.hapticFeedbackStrength > 0f) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amplitude = (playerPreferences.hapticFeedbackStrength * 255).toInt().coerceIn(1, 255)
                    vibrator?.vibrate(VibrationEffect.createOneShot(50, amplitude))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(50)
                }
            }
            controlsVisibilityState.hideControls()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (playerPreferences.rememberPlayerBrightness) {
            brightnessState.setBrightness(playerPreferences.playerBrightness)
        }
    }

    LaunchedEffect(brightnessState.currentBrightness) {
        if (playerPreferences.rememberPlayerBrightness) {
            delay(300)
            viewModel.updatePlayerBrightness(brightnessState.currentBrightness)
        }
    }

    // rememberSaveable：旋转/重建后保留已跳过标记，避免片尾重复触发
    var lastSkippedOutroIndex by rememberSaveable { mutableStateOf(-1) }

    // 从 MediaItem metadata 恢复持久化的片头片尾状态（UI 标签 + 片尾检测用）
    // 注意：seek 逻辑统一由 PlayerService.playbackStateListener 处理，这里只做状态初始化
    DisposableEffect(player) {
        // 立即从当前 media item 的 metadata 初始化
        val currentItem = player.currentMediaItem
        if (currentItem != null) {
            val key = currentIntroOutroKey(player, viewModel)
            if (key.isNotEmpty()) {
                val currentTs = introOutroState.getTimestamps(key)
                currentItem.mediaMetadata.let { metadata ->
                    // metadata 里 -1 表示加载时还没设置，保留内存中已有的值
                    val savedIntro = metadata.introMs?.takeIf { it != -1L } ?: currentTs.introMs
                    val savedOutro = metadata.outroMs?.takeIf { it != -1L } ?: currentTs.outroMs
                    introOutroState.setIntro(key, savedIntro)
                    introOutroState.setOutro(key, savedOutro)
                }
            }
        }
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                lastSkippedOutroIndex = -1
                val key = currentIntroOutroKey(player, viewModel)
                if (key.isNotEmpty()) {
                    val currentTs = introOutroState.getTimestamps(key)
                    mediaItem?.mediaMetadata?.let { metadata ->
                        val savedIntro = metadata.introMs?.takeIf { it != -1L } ?: currentTs.introMs
                        val savedOutro = metadata.outroMs?.takeIf { it != -1L } ?: currentTs.outroMs
                        introOutroState.setIntro(key, savedIntro)
                        introOutroState.setOutro(key, savedOutro)
                    }
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 播放过程中检测是否到达片尾，自动跳过（保留设置跨剧集生效）；暂停时挂起避免空转轮询
    // outroMs 编码规则：-1L 未设置；< -1L 表示距片尾剩余时长（-outroMs）；> 0L 兼容旧版绝对时间戳
    LaunchedEffect(mediaPresentationState.isPlaying) {
        if (!mediaPresentationState.isPlaying) return@LaunchedEffect
        while (isActive) {
            delay(500)
            val key = currentIntroOutroKey(player, viewModel)
            val ts = introOutroState.getTimestamps(key)
            val currentIndex = player.currentMediaItemIndex
            val duration = player.duration
            val outroStartMs = when {
                ts.outroMs < -1L && duration > 0L && duration != androidx.media3.common.C.TIME_UNSET -> {
                    duration + ts.outroMs
                }
                ts.outroMs > 0L -> ts.outroMs
                else -> -1L
            }
            if (outroStartMs > 0L && currentIndex != lastSkippedOutroIndex &&
                player.isPlaying && player.currentPosition >= outroStartMs
            ) {
                lastSkippedOutroIndex = currentIndex
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                }
            }
        }
    }

    var overlayView by remember { mutableStateOf<OverlayView?>(null) }

    // 倍速横条显隐（rememberSaveable：旋转/重建后保持 UI 状态）
    var showSpeedBar by rememberSaveable { mutableStateOf(false) }
    // 自定义倍速弹窗
    var showCustomSpeedDialog by rememberSaveable { mutableStateOf(false) }

    // 同步 controls 自动隐藏状态：显示倍速相关组件或拖动进度条时保持 controls 显示
    LaunchedEffect(showSpeedBar, showCustomSpeedDialog, seekGestureState.isSeeking) {
        val suppress = showSpeedBar || showCustomSpeedDialog || seekGestureState.isSeeking
        controlsVisibilityState.suppressAutoHide = suppress
        if (!suppress && controlsVisibilityState.controlsVisible) {
            controlsVisibilityState.showControls()
        }
    }

    // 手动隐藏 controls 时（非自动隐藏），同步关闭倍速条
    LaunchedEffect(controlsVisibilityState.controlsVisible) {
        if (!controlsVisibilityState.controlsVisible) {
            showSpeedBar = false
            showCustomSpeedDialog = false
        }
    }

    val danmakuSources by viewModel.danmakuSources.collectAsStateWithLifecycle(emptyList())
    val danmakuDownloadState by viewModel.danmakuDownloadState.collectAsStateWithLifecycle(DanmakuDownloadState.Idle)
    val activeDanmakuSourceId by viewModel.activeDanmakuSourceId.collectAsStateWithLifecycle()
    val danmakuSourceResultCounts by viewModel.danmakuSourceResultCounts.collectAsStateWithLifecycle()
    val danmakuSearchViewMode by viewModel.danmakuSearchViewMode.collectAsStateWithLifecycle()
    val danmakuSearchKeyword by viewModel.danmakuSearchKeyword.collectAsStateWithLifecycle()
    val danmakuLocalBrowserDir by viewModel.danmakuLocalBrowserDir.collectAsStateWithLifecycle()

    // 自动搜索并加载弹幕（首次进入 + 任意切集/跳集）
    DisposableEffect(player) {
        var lastTrackedIndex = player.currentMediaItemIndex

        fun collectSiblingTitles(excludeIndex: Int): List<String> {
            val count = player.mediaItemCount
            if (count <= 1) return emptyList()
            val result = mutableListOf<String>()
            for (i in 0 until count) {
                if (i == excludeIndex) continue
                val t = player.getMediaItemAt(i).mediaMetadata.title?.toString().orEmpty()
                if (t.isNotBlank()) {
                    result += t
                    if (result.size >= 10) break
                }
            }
            return result
        }

        fun triggerAutoDanmaku(item: androidx.media3.common.MediaItem?, indexStep: Int) {
            val target = item ?: player.currentMediaItem ?: return
            val mediaId = target.mediaId.ifBlank { target.localConfiguration?.uri?.toString().orEmpty() }
            if (mediaId.isBlank()) return
            val title = target.mediaMetadata.title?.toString().orEmpty()
            val durationMs = player.duration.takeIf { it > 0L && it != androidx.media3.common.C.TIME_UNSET } ?: 0L
            viewModel.onActiveMediaChanged(
                context = context,
                mediaId = mediaId,
                rawTitle = title,
                durationMs = durationMs,
                indexStep = indexStep,
                siblingTitles = collectSiblingTitles(player.currentMediaItemIndex),
            )
        }

        if (player.currentMediaItem != null) {
            triggerAutoDanmaku(player.currentMediaItem, indexStep = 0)
        }

        val autoDanmakuListener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                val newIndex = player.currentMediaItemIndex
                val step = if (lastTrackedIndex >= 0 && newIndex >= 0) newIndex - lastTrackedIndex else 0
                lastTrackedIndex = newIndex
                triggerAutoDanmaku(mediaItem, indexStep = step)
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                val updatedTitle = mediaMetadata.title?.toString().orEmpty()
                if (updatedTitle.isNotBlank()) {
                    val target = player.currentMediaItem ?: return
                    val mediaId = target.mediaId.ifBlank { target.localConfiguration?.uri?.toString().orEmpty() }
                    if (mediaId.isBlank()) return
                    val durationMs = player.duration.takeIf { it > 0L && it != androidx.media3.common.C.TIME_UNSET } ?: 0L
                    viewModel.onActiveMediaChanged(
                        context = context,
                        mediaId = mediaId,
                        rawTitle = updatedTitle,
                        durationMs = durationMs,
                        indexStep = 0,
                        siblingTitles = collectSiblingTitles(player.currentMediaItemIndex),
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    if (lastTrackedIndex < 0) lastTrackedIndex = player.currentMediaItemIndex
                    triggerAutoDanmaku(player.currentMediaItem, indexStep = 0)
                }
            }
        }
        player.addListener(autoDanmakuListener)
        onDispose { player.removeListener(autoDanmakuListener) }
    }

    // 下载成功后自动关闭搜索 Sheet（仅当搜索面板打开时关闭，避免影响其他浮层）
    LaunchedEffect(danmakuDownloadState) {
        if (danmakuDownloadState is DanmakuDownloadState.Ready && overlayView == OverlayView.DANMAKU_SEARCH) {
            overlayView = null
        }
    }

    CompositionLocalProvider(LocalControlsVisibilityState provides controlsVisibilityState) {
        Box {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                PlayerContentFrame(
                    player = player,
                    pictureInPictureState = pictureInPictureState,
                    controlsVisibilityState = controlsVisibilityState,
                    tapGestureState = tapGestureState,
                    seekGestureState = seekGestureState,
                    videoZoomAndContentScaleState = videoZoomAndContentScaleState,
                    volumeAndBrightnessGestureState = volumeAndBrightnessGestureState,
                    onSurfaceView = onSurfaceView,
                    subtitleConfiguration = SubtitleConfiguration(
                        useSystemCaptionStyle = playerPreferences.useSystemCaptionStyle,
                        showBackground = playerPreferences.subtitleBackground,
                        font = playerPreferences.subtitleFont,
                        textSize = playerPreferences.subtitleTextSize,
                        textBold = playerPreferences.subtitleTextBold,
                        applyEmbeddedStyles = playerPreferences.applyEmbeddedStyles,
                    ),
                )

                // ── 弹幕叠加层 ──
                DanmakuOverlay(
                    player = player,
                    danmakuList = danmakuList,
                    config = playerPreferences.danmakuConfig,
                    enabled = danmakuEnabled && !pictureInPictureState.isInPictureInPictureMode,
                    modifier = Modifier.fillMaxSize(),
                    onController = { ctrl ->
                        danmakuController = ctrl
                    },
                    onMediaItemTransitioned = null,
                )

                AnimatedVisibility(
                    visible = controlsVisibilityState.controlsVisible && !controlsVisibilityState.controlsLocked,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Box(
                        modifier = modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.3f)),
                    )
                }

                if (mediaPresentationState.isBuffering) {
                    MediaLoadingIndicator(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(72.dp),
                    )
                }

                DoubleTapIndicator(tapGestureState = tapGestureState)

                AnimatedVisibility(
                    modifier = Modifier
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(top = 24.dp)
                        .align(Alignment.TopCenter),
                    visible = tapGestureState.isLongPressGestureInAction,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Surface(shape = CircleShape) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = 16.dp,
                                vertical = 8.dp,
                            ),
                        ) {
                            Text(
                                text = stringResource(coreUiR.string.fast_playback_speed, player.playbackParameters.speed),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }

                if (controlsVisibilityState.controlsVisible && controlsVisibilityState.controlsLocked) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        PlayerButton(
                            modifier = Modifier
                                .padding(start = 20.dp)
                                .size(48.dp),
                            containerColor = Color.Black.copy(0.5f),
                            onClick = { controlsVisibilityState.unlockControls() },
                        ) {
                            Icon(
                                painter = painterResource(coreUiR.drawable.ic_lock),
                                contentDescription = stringResource(coreUiR.string.controls_unlock),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                } else {
                    PlayerControlsView(
                        topView = {
                            AnimatedVisibility(
                                visible = controlsVisibilityState.controlsVisible,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                ControlsTopView(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent),
                                            ),
                                        ),
                                    title = metadataState.title ?: "",
                                    videoInfoLine = videoInfoLine,
                                    danmakuEnabled = danmakuEnabled,
                                    danmakuHasData = danmakuList != null && danmakuForCurrentEpisode,
                                    onSettingsClick = {
                                        controlsVisibilityState.hideControls()
                                        overlayView = OverlayView.PLAYER_SETTINGS
                                    },

                                    onDanmakuToggleClick = {
                                        controlsVisibilityState.hideControls()
                                        viewModel.toggleDanmaku()
                                    },
                                    onDanmakuSearchClick = {
                                        controlsVisibilityState.hideControls()
                                        // 已下载过弹幕，打开搜索时回到剧集列表
                                        if (danmakuDownloadState is DanmakuDownloadState.Ready) {
                                            viewModel.restoreLastSearchState()
                                        }
                                        overlayView = OverlayView.DANMAKU_SEARCH
                                    },
                                    onDanmakuSettingsClick = {
                                        controlsVisibilityState.hideControls()
                                        overlayView = OverlayView.DANMAKU_SETTINGS
                                    },

                                    onBackClick = onBackClick,
                                )
                            }
                        },
                        middleView = {
                            when {
                                seekGestureState.seekAmount != null -> InfoView(info = "${seekGestureState.seekAmountFormatted}\n[${seekGestureState.seekToPositionFormated}]")
                                videoZoomAndContentScaleState.isZooming -> InfoView(info = "${(videoZoomAndContentScaleState.zoom * 100).toInt()}%")
                                videoZoomAndContentScaleState.showContentScaleIndicator -> InfoView(info = stringResource(videoZoomAndContentScaleState.videoContentScale.nameRes()))
                                controlsVisibilityState.controlsVisible -> {
                                    ControlsMiddleView(player = player)
                                    // 锁按钮 - 屏幕中间左侧
                                    PlayerButton(
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .safeDrawingPadding()
                                            .padding(start = 20.dp)
                                            .size(48.dp),
                                        containerColor = Color.Black.copy(0.5f),
                                        onClick = {
                                            controlsVisibilityState.showControls()
                                            controlsVisibilityState.lockControls()
                                        },
                                    ) {
                                        Icon(
                                            painter = painterResource(coreUiR.drawable.ic_lock_open),
                                            contentDescription = stringResource(coreUiR.string.controls_lock),
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                    // 旋转按钮 - 屏幕中间右侧
                                    PlayerButton(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .safeDrawingPadding()
                                            .padding(end = 20.dp)
                                            .size(48.dp),
                                        containerColor = Color.Black.copy(0.5f),
                                        onClick = rotationState::rotate,
                                    ) {
                                        Icon(
                                            painter = painterResource(coreUiR.drawable.ic_screen_rotation),
                                            contentDescription = stringResource(coreUiR.string.screen_rotation),
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                                else -> Unit
                            }
                        },
                        bottomView = {
                            AnimatedVisibility(
                                visible = controlsVisibilityState.controlsVisible && !controlsVisibilityState.controlsLocked,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                val key = currentIntroOutroKey(player, viewModel)
                                val timestamps = introOutroState.getTimestamps(key)
                                val introLabel = if (timestamps.introMs < 0) {
                                    "片头"
                                } else {
                                    "片头 ${timestamps.introMs.milliseconds.formatted()}"
                                }
                                val outroLabel = when {
                                    timestamps.outroMs < -1L -> "片尾 -${(-timestamps.outroMs).milliseconds.formatted()}"
                                    timestamps.outroMs > 0L -> "片尾 ${timestamps.outroMs.milliseconds.formatted()}"
                                    else -> "片尾"
                                }

                                Box(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                Brush.verticalGradient(
                                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                                                ),
                                            ),
                                    ) {
                                        ControlsBottomView(
                                            player = player,
                                            mediaPresentationState = mediaPresentationState,
                                            controlsAlignment = when (playerPreferences.controlButtonsPosition) {
                                                ControlButtonsPosition.LEFT -> Alignment.Start
                                                ControlButtonsPosition.RIGHT -> Alignment.End
                                            },
                                            videoContentScale = videoZoomAndContentScaleState.videoContentScale,
                                            isPipSupported = pictureInPictureState.isPipSupported,
                                            onSeek = { position ->
                                                controlsVisibilityState.suppressAutoHide = true
                                                seekGestureState.onSeek(position)
                                            },
                                            onSeekEnd = {
                                                seekGestureState.onSeekEnd()
                                                val suppress = showSpeedBar || showCustomSpeedDialog
                                                controlsVisibilityState.suppressAutoHide = suppress
                                                if (!suppress && controlsVisibilityState.controlsVisible) {
                                                    controlsVisibilityState.showControls()
                                                }
                                            },
                                            onPlaylistClick = {
                                                controlsVisibilityState.hideControls()
                                                overlayView = OverlayView.PLAYLIST
                                            },
                                            onVideoContentScaleClick = {
                                                controlsVisibilityState.showControls()
                                                videoZoomAndContentScaleState.switchToNextVideoContentScale()
                                            },
                                            onVideoContentScaleLongClick = {
                                                controlsVisibilityState.hideControls()
                                                overlayView = OverlayView.VIDEO_CONTENT_SCALE
                                            },
                                            onPictureInPictureClick = {
                                                if (!pictureInPictureState.hasPipPermission) {
                                                    notificationState.show(
                                                        FluxMessageEvent.Info(context.getString(coreUiR.string.enable_pip_from_settings)),
                                                    )
                                                    pictureInPictureState.openPictureInPictureSettings()
                                                } else {
                                                    pictureInPictureState.enterPictureInPictureMode()
                                                }
                                            },
                                            qualityOptions = qualityOptions,
                                            currentQualityLabel = currentQualityLabel,
                                            onQualitySelected = { option ->
                                                val currentItem = player.currentMediaItem ?: return@ControlsBottomView
                                                val currentIndex = player.currentMediaItemIndex
                                                val currentPosition = player.currentPosition
                                                val playWhenReady = player.playWhenReady
                                                val previousLabel = selectedQualityLabel
                                                isSwitchingQuality = true
                                                errorState.dismiss()
                                                selectedQualityLabel = option.label
                                                videoResolution = Pair(0, 0)
                                                val originalFragment = currentItem.localConfiguration?.uri?.fragment
                                                val cloudMediaId = currentItem.mediaId
                                                val isPan123 = cloudMediaId.startsWith("cloud://pan123")

                                                coroutineScope.launch {
                                                    var finalUri = option.uri
                                                    if (isPan123) {
                                                        try {
                                                            val fileId = cloudMediaId.removePrefix("cloud://pan123/")
                                                                .substringBefore("?")
                                                            val freshOptions = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                                viewModel.refreshPan123QualityUrls(fileId, android.net.Uri.parse(cloudMediaId).getQueryParameter("account") ?: "legacy")
                                                            }
                                                            val match = freshOptions?.find { it.label == option.label }
                                                            if (match != null) finalUri = match.uri
                                                        } catch (e: Exception) {
                                                            Log.w("FluxQuality", "刷新 URL 失败: ${e.message}")
                                                        }
                                                    }

                                                    val newUri = if (!originalFragment.isNullOrEmpty()) {
                                                        android.net.Uri.parse("$finalUri#$originalFragment")
                                                    } else {
                                                        finalUri
                                                    }

                                                    val newMediaItem = androidx.media3.common.MediaItem.Builder()
                                                        .setUri(newUri)
                                                        .setMediaId(currentItem.mediaId)
                                                        .setMediaMetadata(currentItem.mediaMetadata)
                                                        .build()
                                                    val targetIndex = currentIndex.takeIf {
                                                        it in 0 until player.mediaItemCount &&
                                                            player.getMediaItemAt(it).mediaId == currentItem.mediaId
                                                    } ?: (0 until player.mediaItemCount).firstOrNull {
                                                        player.getMediaItemAt(it).mediaId == currentItem.mediaId
                                                    }
                                                    if (targetIndex == null) {
                                                        isSwitchingQuality = false
                                                        return@launch
                                                    }
                                                    player.replaceMediaItem(targetIndex, newMediaItem)
                                                    player.seekTo(currentPosition)
                                                    player.playWhenReady = playWhenReady
                                                    // 事件驱动等待切换结果：出错立即回退、就绪即成功；
                                                    // 10 秒仅作超时兜底，避免快速失败也要白等 10 秒
                                                    val switchSucceeded = kotlinx.coroutines.withTimeoutOrNull(10000L) {
                                                        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                                                            val switchListener = object : Player.Listener {
                                                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                                                    player.removeListener(this)
                                                                    if (cont.isActive) cont.resume(false) {}
                                                                }
                                                                override fun onPlaybackStateChanged(playbackState: Int) {
                                                                    if (playbackState == Player.STATE_READY) {
                                                                        player.removeListener(this)
                                                                        if (cont.isActive) cont.resume(true) {}
                                                                    }
                                                                }
                                                            }
                                                            player.addListener(switchListener)
                                                            cont.invokeOnCancellation { player.removeListener(switchListener) }
                                                        }
                                                    } ?: (
                                                        player.playerError == null &&
                                                            videoResolution.first > 0 && videoResolution.second > 0
                                                        )
                                                    if (!switchSucceeded) {
                                                        Log.w("FluxQuality", "切换失败, error=${player.playerError}")
                                                        selectedQualityLabel = previousLabel
                                                        val revertIndex = targetIndex.takeIf {
                                                            it in 0 until player.mediaItemCount &&
                                                                player.getMediaItemAt(it).mediaId == currentItem.mediaId
                                                        } ?: (0 until player.mediaItemCount).firstOrNull {
                                                            player.getMediaItemAt(it).mediaId == currentItem.mediaId
                                                        }
                                                        if (revertIndex != null) {
                                                            val revertItem = androidx.media3.common.MediaItem.Builder()
                                                                .setUri(currentItem.localConfiguration?.uri ?: Uri.EMPTY)
                                                                .setMediaId(currentItem.mediaId)
                                                                .setMediaMetadata(currentItem.mediaMetadata)
                                                                .build()
                                                            player.replaceMediaItem(revertIndex, revertItem)
                                                            player.seekTo(currentPosition)
                                                            player.prepare()
                                                            player.playWhenReady = true
                                                        }
                                                    }
                                                    isSwitchingQuality = false
                                                    errorState.dismiss()
                                                }
                                            },
                                            introLabel = introLabel,
                                            onIntroClick = {
                                                val pos = player.currentPosition
                                                introOutroState.setIntro(key, pos)
                                                viewModel.updateMediumIntroOutro(key, pos, timestamps.outroMs)
                                                // 更新后续 item 的片头片尾元数据，跳过当前 item
                                                // 替换当前 item 会导致播放器重新加载，出现"从头播放"的闪烁
                                                val p = player
                                                val currentIdx = p.currentMediaItemIndex
                                                val count = p.mediaItemCount
                                                for (i in 0 until count) {
                                                    if (i == currentIdx) continue
                                                    val item = p.getMediaItemAt(i)
                                                    val updated = item.mediaItemCopy(introMs = pos, outroMs = timestamps.outroMs)
                                                    p.replaceMediaItem(i, updated)
                                                }
                                            },
                                            onIntroLongClick = {
                                                introOutroState.setIntro(key, -1L)
                                                viewModel.updateMediumIntroOutro(key, -1L, timestamps.outroMs)
                                                val p = player
                                                val currentIdx = p.currentMediaItemIndex
                                                val count = p.mediaItemCount
                                                for (i in 0 until count) {
                                                    if (i == currentIdx) continue
                                                    val item = p.getMediaItemAt(i)
                                                    val updated = item.mediaItemCopy(
                                                        introMs = -1L,
                                                        outroMs = timestamps.outroMs,
                                                    )
                                                    p.replaceMediaItem(i, updated)
                                                }
                                            },
                                            outroLabel = outroLabel,
                                            onOutroClick = {
                                                val duration = player.duration
                                                if (duration <= 0L || duration == androidx.media3.common.C.TIME_UNSET) {
                                                    return@ControlsBottomView
                                                }
                                                val remainingMs = (duration - player.currentPosition).coerceAtLeast(0L)
                                                if (remainingMs <= 1L) return@ControlsBottomView
                                                val encodedOutroMs = -remainingMs
                                                // 标记当前集不立即触发跳过，避免刚设置片尾就跳到下一集
                                                lastSkippedOutroIndex = player.currentMediaItemIndex
                                                introOutroState.setOutro(key, encodedOutroMs)
                                                viewModel.updateMediumIntroOutro(key, timestamps.introMs, encodedOutroMs)
                                                notificationState.show(
                                                    FluxMessageEvent.Info(
                                                        "已设置片尾跳过 -${remainingMs.milliseconds.formatted()}（长按清除）",
                                                    ),
                                                )
                                                val p = player
                                                val currentIdx = p.currentMediaItemIndex
                                                val count = p.mediaItemCount
                                                for (i in 0 until count) {
                                                    if (i == currentIdx) continue
                                                    val item = p.getMediaItemAt(i)
                                                    val updated = item.mediaItemCopy(
                                                        introMs = timestamps.introMs,
                                                        outroMs = encodedOutroMs,
                                                    )
                                                    p.replaceMediaItem(i, updated)
                                                }
                                            },
                                            onOutroLongClick = {
                                                if (lastSkippedOutroIndex == player.currentMediaItemIndex) {
                                                    lastSkippedOutroIndex = -1
                                                }
                                                introOutroState.setOutro(key, -1L)
                                                viewModel.updateMediumIntroOutro(key, timestamps.introMs, -1L)
                                                notificationState.show(FluxMessageEvent.Info("已清除片尾跳过"))
                                                val p = player
                                                val currentIdx = p.currentMediaItemIndex
                                                val count = p.mediaItemCount
                                                for (i in 0 until count) {
                                                    if (i == currentIdx) continue
                                                    val item = p.getMediaItemAt(i)
                                                    val updated = item.mediaItemCopy(
                                                        introMs = timestamps.introMs,
                                                        outroMs = -1L,
                                                    )
                                                    p.replaceMediaItem(i, updated)
                                                }
                                            },
                                            currentSpeed = currentSpeed,
                                            onSpeedBarToggle = {
                                                showSpeedBar = !showSpeedBar
                                                controlsVisibilityState.suppressAutoHide =
                                                    showSpeedBar || showCustomSpeedDialog || seekGestureState.isSeeking
                                                controlsVisibilityState.showControls()
                                            },
                                            speedMarkFraction = if (showSpeedBar) speedMarkFraction(currentSpeed, playerPreferences.speedPresets) else null,
                                        )
                                    }

                                    // 倍速横条：底部居中显示
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .navigationBarsPadding()
                                            .padding(bottom = 96.dp),
                                    ) {
                                        // SpeedBar：倍速快捷选择条
                                        AnimatedVisibility(
                                            visible = showSpeedBar,
                                            enter = fadeIn(),
                                            exit = fadeOut(),
                                        ) {
                                            SpeedBar(
                                                currentSpeed = currentSpeed,
                                                presets = playerPreferences.speedPresets,
                                                onSpeedSelected = { speed ->
                                                    player.setPlaybackSpeed(speed)
                                                    viewModel.updateDefaultPlaybackSpeed(speed)
                                                },
                                                onCustomClick = {
                                                    showSpeedBar = false
                                                    showCustomSpeedDialog = true
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    )
                }

                val systemBarsPadding = WindowInsets.systemBars.asPaddingValues()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .displayCutoutPadding()
                        .padding(systemBarsPadding.copy(top = 0.dp, bottom = 0.dp))
                        .padding(24.dp),
                ) {
                    AnimatedVisibility(
                        modifier = Modifier.align(Alignment.CenterStart),
                        visible = volumeAndBrightnessGestureState.activeGesture == VerticalGesture.VOLUME,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        VerticalProgressView(
                            value = volumeState.volumePercentage,
                            maxValue = volumeState.maxVolumePercentage,
                            icon = painterResource(coreUiR.drawable.ic_volume),
                        )
                    }

                    AnimatedVisibility(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        visible = volumeAndBrightnessGestureState.activeGesture == VerticalGesture.BRIGHTNESS,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        VerticalProgressView(
                            value = brightnessState.brightnessPercentage,
                            icon = painterResource(coreUiR.drawable.ic_brightness),
                        )
                    }
                }
            }

            // 自定义倍速调节条：全屏透明遮罩 + 底部居中显示
            AnimatedVisibility(
                visible = showCustomSpeedDialog,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                showCustomSpeedDialog = false
                                showSpeedBar = true
                            },
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    CustomSpeedDialog(
                        currentSpeed = currentSpeed,
                        onSpeedChanged = { speed ->
                            player.setPlaybackSpeed(speed)
                            viewModel.updateDefaultPlaybackSpeed(speed)
                        },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(bottom = 96.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { },
                            ),
                    )
                }
            }

            OverlayShowView(
                player = player,
                overlayView = overlayView,
                videoContentScale = videoZoomAndContentScaleState.videoContentScale,
                danmakuConfig = playerPreferences.danmakuConfig,
                onDanmakuConfigChange = { viewModel.updateDanmakuConfig(it) },
                onDismiss = { overlayView = null },
                onSelectSubtitleClick = onSelectSubtitleClick,
                onSubtitleFileSelected = onSubtitleFileSelected,
                onSubtitleOptionEvent = viewModel::onSubtitleOptionEvent,
                onVideoContentScaleChanged = { videoZoomAndContentScaleState.onVideoContentScaleChanged(it) },
            )

            // ── 弹幕搜索弹窗（整合搜索 + 本地文件） ──
            DanmakuSearchSheet(
                show = overlayView == OverlayView.DANMAKU_SEARCH,
                sources = danmakuSources,
                downloadState = danmakuDownloadState,
                activeSourceId = activeDanmakuSourceId,
                sourceResultCounts = danmakuSourceResultCounts,
                currentViewMode = danmakuSearchViewMode,
                onViewModeChange = { viewModel.setDanmakuSearchViewMode(it) },
                currentKeyword = danmakuSearchKeyword,
                onKeywordChange = { viewModel.setDanmakuSearchKeyword(it) },
                currentLocalDir = File(danmakuLocalBrowserDir ?: playerPreferences.localDanmakuPath),
                onLocalDirChange = { viewModel.setDanmakuLocalBrowserDir(it.absolutePath) },
                browserRoot = playerPreferences.localDanmakuPath,
                onSearch = { source, keyword ->
                    if (keyword.isNotBlank()) {
                        viewModel.searchDanmaku(context, source, keyword)
                    }
                },
                onSelectSource = { viewModel.selectDanmakuSource(context, it) },
                onReorderSources = { viewModel.updateDanmakuSources(it) },
                onSelectAnime = { viewModel.selectAnime(context, it) },
                onSelectEpisode = { viewModel.selectEpisode(context, it) },
                onResetSearch = { viewModel.resetDanmakuSearch() },
                onRetry = { viewModel.retryDanmakuAction(context) },
                onNavigateBack = { viewModel.navigateDanmakuBack() },
                onFileSelected = { file ->
                    onDanmakuLocalFileSelected?.invoke(Uri.fromFile(file))
                },
                onDismiss = { overlayView = null },
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            FluxNotificationBanner(
                event = notificationState.currentEvent,
                onDismiss = { notificationState.dismiss() },
                modifier = Modifier,
            )
        }
    }

    errorState.error?.let { error ->
        // 正在切换清晰度时不弹出错误对话框，由 LaunchedEffect 静默回退
        if (isSwitchingQuality) return@let
        // 自动重试一次
        if (!hasAutoRetried) {
            LaunchedEffect(error) {
                hasAutoRetried = true
                player.prepare()
                player.play()
            }
        }
        NextDialog(
            onDismissRequest = { },
            title = {
                Text(text = stringResource(coreUiR.string.error_playing_video))
            },
            confirmButton = {
                if (player.hasNextMediaItem()) {
                    TextButton(
                        onClick = {
                            errorState.dismiss()
                            player.seekToNext()
                            player.play()
                        },
                    ) {
                        Text(text = stringResource(coreUiR.string.play_next_video))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        errorState.dismiss()
                        onBackClick()
                    },
                ) {
                    Text(text = stringResource(coreUiR.string.exit))
                }
            },
            content = {
                Text(text = error.message ?: stringResource(coreUiR.string.unknown_error))
            },
        )
    }

    BackHandler {
        when {
            controlsVisibilityState.controlsLocked -> {
                controlsVisibilityState.showControls()
            }
            showCustomSpeedDialog -> {
                showCustomSpeedDialog = false
            }
            showSpeedBar -> {
                showSpeedBar = false
            }
            overlayView != null -> {
                overlayView = null
            }
            else -> {
                onBackClick()
            }
        }
    }
}

@Composable
fun InfoView(
    modifier: Modifier = Modifier,
    info: String,
    textStyle: TextStyle = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = info,
            style = textStyle,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .background(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 20.dp, vertical = 10.dp),
        )
    }
}

@Composable
fun ControlsMiddleView(modifier: Modifier = Modifier, player: Player) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(40.dp, alignment = Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PreviousButton(player = player)
        PlayPauseButton(player = player)
        NextButton(player = player)
    }
}

@Composable
fun PlayerControlsView(
    modifier: Modifier = Modifier,
    topView: @Composable () -> Unit,
    middleView: @Composable BoxScope.() -> Unit,
    bottomView: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column {
            topView()
            Spacer(modifier = Modifier.weight(1f))
            bottomView()
        }

        middleView()
    }
}

/**
 * 格式化视频分辨率显示。
 */
private fun formatResolution(width: Int, height: Int): String {
    return when {
        width >= 3840 || height >= 2160 -> "4K"
        width >= 2560 || height >= 1440 -> "1440p"
        width >= 1920 || height >= 1080 -> "1080p"
        width >= 1280 || height >= 720 -> "720p"
        width >= 854 || height >= 480 -> "480p"
        width >= 640 || height >= 360 -> "360p"
        else -> "$width×$height"
    }
}
