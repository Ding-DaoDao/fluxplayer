package com.fluxplayer.app.feature.player.service

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Player.DISCONTINUITY_REASON_AUTO_TRANSITION
import androidx.media3.common.Player.DISCONTINUITY_REASON_REMOVE
import androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.CommandButton
import androidx.media3.session.CommandButton.ICON_UNDEFINED
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import coil3.ImageLoader
import com.fluxplayer.app.core.common.CloudAwareCacheKeyRegistry
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.Pan123FallbackCache
import com.fluxplayer.app.core.common.extensions.deleteFiles
import com.fluxplayer.app.core.common.extensions.subtitleCacheDir
import com.fluxplayer.app.core.data.cache.PlaybackCacheManager
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.repository.AudiobookProgressRepository
import com.fluxplayer.app.core.data.repository.MediaRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.model.DecoderPriority
import com.fluxplayer.app.core.model.LoopMode
import com.fluxplayer.app.core.model.PlayerPreferences
import com.fluxplayer.app.core.model.Resume
import com.fluxplayer.app.core.ui.R as coreUiR
import com.fluxplayer.app.feature.player.LocalAudiobookPlayback
import com.fluxplayer.app.feature.player.LocalAudiobookPlaybackState
import com.fluxplayer.app.feature.player.PlayerActivity
import com.fluxplayer.app.feature.player.extensions.addAdditionalSubtitleConfiguration
import com.fluxplayer.app.feature.player.extensions.audioTrackIndex
import com.fluxplayer.app.feature.player.extensions.copy
import com.fluxplayer.app.feature.player.extensions.getManuallySelectedTrackIndex
import com.fluxplayer.app.feature.player.extensions.introMs
import com.fluxplayer.app.feature.player.extensions.outroMs
import com.fluxplayer.app.feature.player.extensions.playbackSpeed
import com.fluxplayer.app.feature.player.extensions.positionMs
import com.fluxplayer.app.feature.player.extensions.setIsScrubbingModeEnabled
import com.fluxplayer.app.feature.player.extensions.subtitleDelayMilliseconds
import com.fluxplayer.app.feature.player.extensions.subtitleSpeed
import com.fluxplayer.app.feature.player.extensions.subtitleTrackIndex
import com.fluxplayer.app.feature.player.extensions.switchTrack
import com.fluxplayer.app.feature.player.extensions.uriToSubtitleConfiguration
import com.fluxplayer.app.feature.player.listeningBitmapLoader
import com.fluxplayer.app.feature.player.localListeningBookPath
import com.fluxplayer.app.feature.player.localListeningItems
import com.fluxplayer.app.feature.player.localListeningUri
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import io.github.anilbeesetti.nextlib.media3ext.renderer.subtitleDelayMilliseconds
import io.github.anilbeesetti.nextlib.media3ext.renderer.subtitleSpeed
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class PlayerService : MediaSessionService() {

    private val serviceScope: CoroutineScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    /** 持久化写入专用 scope，不受 serviceScope 取消影响 */
    private val saveScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var mediaSession: MediaSession? = null
    private var artworkLoadJob: Job? = null

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var audiobookProgressRepository: AudiobookProgressRepository

    @Inject
    lateinit var cloudUriResolver: CloudUriResolver

    @Inject
    lateinit var mediaRepository: MediaRepository

    @Inject
    lateinit var playbackHistoryRepository: PlaybackHistoryRepository

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var playbackCacheManager: PlaybackCacheManager

    @Inject
    lateinit var cacheKeyRegistry: CloudAwareCacheKeyRegistry

    private lateinit var mediaSourceFactory: CloudAwareMediaSourceFactory
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var loadControl: DefaultLoadControl

    /** 播放状态持久化助手 */
    private lateinit var persistence: PlaybackPersistence

    /** 媒体项元数据增强助手 */
    private lateinit var mediaItemEnricher: MediaItemEnricher

    /** 下一集预加载助手 */
    private lateinit var nextEpisodePreloader: NextEpisodePreloader

    @Volatile
    private var loadedPlayerPreferences = PlayerPreferences()
    private val playerPreferences: PlayerPreferences
        get() = loadedPlayerPreferences

    private val customCommands = CustomCommands.asSessionCommands()

    private var isMediaItemReady = false

    /**
     * 当前播放器会话内的倍速。会话开始时初始化为全局默认倍速，用户修改倍速时更新，
     * 切集/切清晰度时重新应用，Service 销毁后随实例消失（下次进入重新取全局默认值）。
     * 这样可在未退出播放界面的情况下切集时保留用户设置的倍速。
     */
    private var sessionPlaybackSpeed: Float = 1.0f

    /**
     * 标记：当前 setPlaybackSpeed() 调用是否为系统自动恢复倍速（初始化/切集/重入），
     * 而非用户主动改变倍速。用于防止 onPlaybackParametersChanged 在恢复阶段
     * 用默认倍速覆盖 DB 中已保存的目录级倍速。
     */
    private var isRestoringPlaybackSpeed = false

    /**
     * 标记：当前会话是否为纯音频（听书）会话。在 onSetMediaItems/onAddMediaItems
     * 里根据 mediaItems 判断。听书章节必须自动连播，不受视频"自动连播"偏好的影响。
     */
    @Volatile
    private var isAudioSession = false
    private val isPlayingFlow = MutableStateFlow(false)
    private var nextAfterAudioSleep = false
    private var speedSaveJob: Job? = null

    private val decoderPolicy = RuntimeDecoderPolicy()
    private val volumeBoost = VolumeBoostController { audioSessionId ->
        val enhancer = LoudnessEnhancer(audioSessionId)
        object : VolumeBoostEffect {
            override fun setGain(gain: Int) {
                enhancer.setTargetGain(gain)
                enhancer.enabled = gain > 0
            }

            override fun release() = enhancer.release()
        }
    }

    companion object {
        private const val TAG = "PlayerService"
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "wav", "flac", "wma", "opus")
    }
    private val currentVolumeGain: Int get() = volumeBoost.gain

    private val playbackStateListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publishLocalAudiobook(player)
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
                saveLocalAudiobookProgress()
            }
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            // 听书被其他音频打断后明确暂停，使系统通知和续播操作保持一致。
            if (isAudioSession && playerPreferences.requireAudioFocus && playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                mediaSession?.player?.pause()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            super.onMediaItemTransition(mediaItem, reason)
            mediaSession?.setMediaButtonPreferences(notificationButtons())
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
            nextEpisodePreloader.cancel()
            isMediaItemReady = false
            // 听书章节始终自动连播；视频会话按"自动连播"偏好（此处运行在主线程）
            // MediaSession 暴露的是 Player 接口，pauseAtEndOfMediaItems 是 ExoPlayer 专属属性
            if (isAudioSession && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) AudioSleepTimer.finishEpisode()
            (mediaSession?.player as? ExoPlayer)?.pauseAtEndOfMediaItems =
                if (isAudioSession) AudioSleepTimer.state.value.remainingEpisodes == 1 else !playerPreferences.autoplay
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) nextAfterAudioSleep = false
            loadArtworkForCurrentMediaItem()
            // 听书会话：同步刷新通知栏点击的 PendingIntent，携带听书上下文
            updateSessionActivityForAudiobook()
            val meta = mediaItem?.mediaMetadata
            Log.d(
                TAG,
                "onMediaItemTransition: mediaId=${mediaItem?.mediaId}, " +
                    "positionMs=${meta?.positionMs}, playbackSpeed=${meta?.playbackSpeed}, " +
                    "introMs=${meta?.introMs}, outroMs=${meta?.outroMs}, " +
                    "sessionSpeed=$sessionPlaybackSpeed",
            )
            mediaItem?.mediaMetadata?.let { metadata ->
                mediaSession?.player?.run {
                    // 视频沿用会话倍速，初始值来自全局设置，避免旧目录或预加载剧集的记录覆盖新选择。
                    // 听书仍保留原有的章节倍速恢复逻辑。
                    if (isAudioSession) {
                        metadata.playbackSpeed?.let { speed ->
                            sessionPlaybackSpeed = speed
                        }
                    }
                    playerSpecificSubtitleDelayMilliseconds = metadata.subtitleDelayMilliseconds ?: 0L
                    playerSpecificSubtitleSpeed = metadata.subtitleSpeed ?: 1f
                    isRestoringPlaybackSpeed = true
                    setPlaybackSpeed(sessionPlaybackSpeed)
                    isRestoringPlaybackSpeed = false
                }

                // 计算 seek 目标：片头跳过 vs 续播位置，取较大值
                val introMs = metadata.introMs?.takeIf { it > 0 }
                val resumePos = metadata.positionMs?.takeIf { playerPreferences.resume == Resume.YES }
                val seekTargetMs = when {
                    introMs != null && resumePos != null -> maxOf(introMs, resumePos)
                    introMs != null -> introMs
                    resumePos != null -> resumePos
                    else -> null
                }
                Log.d(
                    TAG,
                    "onMediaItemTransition seek: intro=$introMs resume=$resumePos " +
                        "resumeEnabled=${playerPreferences.resume} target=$seekTargetMs",
                )
                seekTargetMs?.let { target ->
                    mediaSession?.player?.seekTo(target)
                }
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            super.onPositionDiscontinuity(oldPosition, newPosition, reason)
            val oldMediaItem = oldPosition.mediaItem ?: return

            when (reason) {
                DISCONTINUITY_REASON_SEEK,
                DISCONTINUITY_REASON_AUTO_TRANSITION,
                -> {
                    if (newPosition.mediaItem == null || oldMediaItem == newPosition.mediaItem) return

                    val updatedPosition = oldPosition.positionMs.takeIf { reason == DISCONTINUITY_REASON_SEEK } ?: C.TIME_UNSET
                    mediaSession?.player?.replaceMediaItem(
                        oldPosition.mediaItemIndex,
                        oldMediaItem.copy(positionMs = updatedPosition),
                    )
                    persistence.savePosition(oldMediaItem.mediaId, updatedPosition)
                    persistence.recordHistory(
                        mediaItem = oldMediaItem,
                        position = updatedPosition.takeIf { it != C.TIME_UNSET }
                            ?: oldPosition.positionMs,
                    )
                }

                DISCONTINUITY_REASON_REMOVE -> {
                    val durationMs = oldMediaItem.mediaMetadata.durationMs
                    val isAtEnd = durationMs != null && oldPosition.positionMs >= durationMs - 1000
                    persistence.savePosition(
                        oldMediaItem.mediaId,
                        if (isAtEnd) C.TIME_UNSET else oldPosition.positionMs,
                    )
                    persistence.recordHistory(oldMediaItem, oldPosition.positionMs)
                }

                else -> return
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            super.onTracksChanged(tracks)
            if (!isMediaItemReady && tracks.groups.isNotEmpty()) {
                isMediaItemReady = true

                if (!playerPreferences.rememberSelections) return
                mediaSession?.player?.mediaMetadata?.audioTrackIndex?.let {
                    mediaSession?.player?.switchTrack(C.TRACK_TYPE_AUDIO, it)
                }
                mediaSession?.player?.mediaMetadata?.subtitleTrackIndex?.let {
                    mediaSession?.player?.switchTrack(C.TRACK_TYPE_TEXT, it)
                }
            }
        }

        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
            super.onTrackSelectionParametersChanged(parameters)
            val player = mediaSession?.player ?: return
            val currentMediaItem = player.currentMediaItem ?: return

            val audioTrackIndex = player.getManuallySelectedTrackIndex(C.TRACK_TYPE_AUDIO)
            val subtitleTrackIndex = player.getManuallySelectedTrackIndex(C.TRACK_TYPE_TEXT)

            if (audioTrackIndex != null) {
                serviceScope.launch {
                    mediaRepository.updateMediumAudioTrack(
                        uri = currentMediaItem.mediaId,
                        audioTrackIndex = audioTrackIndex,
                    )
                }
            }

            if (subtitleTrackIndex != null) {
                serviceScope.launch {
                    mediaRepository.updateMediumSubtitleTrack(
                        uri = currentMediaItem.mediaId,
                        subtitleTrackIndex = subtitleTrackIndex,
                    )
                }
            }

            player.replaceMediaItem(
                player.currentMediaItemIndex,
                currentMediaItem.copy(
                    audioTrackIndex = audioTrackIndex,
                    subtitleTrackIndex = subtitleTrackIndex,
                ),
            )
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            super.onPlaybackParametersChanged(playbackParameters)
            val player = mediaSession?.player ?: return
            val currentMediaItem = player.currentMediaItem ?: return
            val playbackSpeed = playbackParameters.speed

            // 追踪当前会话倍速，切集/切清晰度时重新应用（而不是重置为全局默认）。
            sessionPlaybackSpeed = playbackSpeed

            // 系统自动恢复倍速（初始化/切集/重入）时不写入 DB，
            // 防止在 STATE_IDLE 等过渡阶段用默认倍速覆盖已保存的目录级倍速。
            if (!isRestoringPlaybackSpeed) {
                val mediaId = currentMediaItem.mediaId
                // 用 saveScope 保证不被 serviceScope 取消（与拆分前行为一致）
                speedSaveJob?.cancel()
                speedSaveJob = saveScope.launch {
                    // 拖动倍速时立即试听，停止调整后再保存最终值。
                    delay(300)
                    val dirKey = mediaItemEnricher.computeDirKey(mediaId)
                    if (dirKey.isNotEmpty()) {
                        persistence.savePlaybackSpeed(dirKey, playbackSpeed)
                    }
                }
            }
            player.replaceMediaItem(
                player.currentMediaItemIndex,
                currentMediaItem.copy(playbackSpeed = playbackSpeed),
            )
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            super.onTimelineChanged(timeline, reason)
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                mediaSession?.player?.let { nextEpisodePreloader.onPlaylistChanged(it) }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            super.onPlaybackStateChanged(playbackState)

            if (playbackState == Player.STATE_IDLE) {
                nextEpisodePreloader.cancel()
            }

            if (isAudioSession && playbackState == Player.STATE_ENDED) {
                AudioSleepTimer.cancel()
                mediaSession?.player?.pause()
            }

            if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                mediaSession?.player?.trackSelectionParameters = TrackSelectionParameters.DEFAULT
                // 不再在此处调用 setPlaybackSpeed。倍速恢复统一由
                // onMediaItemTransition 处理（视频沿用会话倍速，听书恢复章节记录），
                // 此处调用会导致在 STATE_IDLE 过渡阶段用默认倍速触发
                // onPlaybackParametersChanged，进而覆盖 DB 中已保存的目录级倍速。
            }

            if (playbackState == Player.STATE_READY) {
                mediaSession?.player?.let { player ->
                    serviceScope.launch {
                        mediaRepository.updateMediumLastPlayedTime(
                            uri = player.currentMediaItem?.mediaId ?: return@launch,
                            lastPlayedTime = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            super.onPlayWhenReadyChanged(playWhenReady, reason)

            if (playWhenReady) {
                com.fluxplayer.app.feature.player.PlaybackCoordinator.shared.claim(this@PlayerService) {
                    mediaSession?.player?.pause()
                }
            }

            if (isAudioSession && playWhenReady && nextAfterAudioSleep) {
                nextAfterAudioSleep = false
                mediaSession?.player?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
            }

            if (isAudioSession && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && AudioSleepTimer.state.value.remainingEpisodes > 0) {
                AudioSleepTimer.finishEpisode()
                nextAfterAudioSleep = mediaSession?.player?.hasNextMediaItem() == true
                mediaSession?.player?.let(::publishLocalAudiobook)
                saveLocalAudiobookProgress()
                return
            }

            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                if (mediaSession?.player?.repeatMode == Player.REPEAT_MODE_ONE) {
                    mediaSession?.player?.seekTo(0)
                    mediaSession?.player?.play()
                }
                // autoplay == false（含 REPEAT_MODE_OFF / REPEAT_MODE_ALL）时停留在当前集末尾，
                // 不清空播放列表、不停止服务，方便用户重播或手动切换下一集。
                return
            }
        }

        override fun onRenderedFirstFrame() {
            super.onRenderedFirstFrame()
            val player = mediaSession?.player ?: return
            val currentMediaItem = player.currentMediaItem ?: return
            val duration = player.duration
            val index = player.currentMediaItemIndex
            // Update the media metadata duration so that it will be used later in position discontinuity handling
            if (
                duration > 0L &&
                duration != C.TIME_UNSET &&
                index in 0 until player.mediaItemCount &&
                currentMediaItem.mediaMetadata.durationMs != duration
            ) {
                player.replaceMediaItem(
                    index,
                    currentMediaItem.copy(durationMs = duration),
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            super.onIsPlayingChanged(isPlaying)
            isPlayingFlow.value = isPlaying
            mediaSession?.run {
                persistence.savePosition(
                    uri = player.currentMediaItem?.mediaId ?: return@run,
                    position = player.currentPosition,
                )
            }
            // 暂停时才记录播放历史（播放时不记录）
            if (isPlaying) return
            val player = mediaSession?.player ?: return
            // 播放器 IDLE 状态时由 STOP_PLAYER_SESSION 统一处理，避免重复覆盖
            if (player.playbackState == Player.STATE_IDLE) return
            val currentMediaItem = player.currentMediaItem ?: return
            persistence.recordHistory(currentMediaItem, player.currentPosition)
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            super.onRepeatModeChanged(repeatMode)
            serviceScope.launch {
                preferencesRepository.updatePlayerPreferences {
                    it.copy(
                        loopMode = when (repeatMode) {
                            Player.REPEAT_MODE_OFF -> LoopMode.OFF
                            Player.REPEAT_MODE_ONE -> LoopMode.ONE
                            Player.REPEAT_MODE_ALL -> LoopMode.ALL
                            else -> LoopMode.OFF
                        },
                    )
                }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            super.onAudioSessionIdChanged(audioSessionId)
            updateVolumeBoost(playerPreferences.enableVolumeBoost, audioSessionId)
        }

        /** 捕获播放错误并详细记录 */
        override fun onPlayerError(error: PlaybackException) {
            super.onPlayerError(error)
            Log.e(TAG, "========== onPlayerError ==========")
            Log.e(TAG, "onPlayerError: errorCode=${error.errorCode}, errorCodeName=${error.errorCodeName}")
            Log.e(TAG, "onPlayerError: message=${error.message}")

            // 获取当前播放的媒体项信息
            val currentMediaItem = mediaSession?.player?.currentMediaItem
            val currentUri = currentMediaItem?.localConfiguration?.uri
            Log.e(TAG, "onPlayerError: currentMediaItem=${currentMediaItem?.mediaId}")
            Log.e(TAG, "onPlayerError: currentMediaItem URI=$currentUri")

            // pan123 HLS fallback: MP4 直链失败时自动切换到 HLS
            if (currentMediaItem != null && currentUri != null && currentUri.toString().contains("#pan123Play=true#")) {
                val provider = CloudUriScheme.getProvider(currentMediaItem.mediaId.toUri())
                val fileId = CloudUriScheme.getFileId(currentMediaItem.mediaId.toUri())
                if (provider == "pan123" && fileId != null) {
                    val owner = currentMediaItem.mediaId.toUri().getQueryParameter("account") ?: "legacy"
                    val hlsUrl = com.fluxplayer.app.core.common.CloudAccountIdentity.runAs("pan123", owner) { Pan123FallbackCache.get(fileId) }
                    if (hlsUrl != null) {
                        Log.w(TAG, "onPlayerError: PAN123 HLS fallback - switching to HLS URL")
                        val newUri = hlsUrl + "#pan123Play=true#"
                        val newItem = currentMediaItem.buildUpon().setUri(newUri).build()
                        mediaSession?.player?.replaceMediaItem(
                            mediaSession?.player?.currentMediaItemIndex ?: 0,
                            newItem,
                        )
                        mediaSession?.player?.prepare()
                        mediaSession?.player?.play()
                        return
                    }
                }
            }

            // 记录详细的错误信息
            when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> {
                    Log.e(TAG, "onPlayerError: Network connection failed")
                }
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> {
                    Log.e(TAG, "onPlayerError: File not found")
                }
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> {
                    Log.e(TAG, "onPlayerError: Decoder init failed")
                    handleDecoderFallback()
                }
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> {
                    Log.e(TAG, "onPlayerError: Malformed container")
                }
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> {
                    Log.e(TAG, "onPlayerError: Malformed manifest")
                }
                else -> {
                    Log.e(TAG, "onPlayerError: Other error code=${error.errorCode}")
                }
            }

            // 打印完整的堆栈跟踪
            Log.e(TAG, "onPlayerError: stack trace:", error)
            Log.e(TAG, "========== onPlayerError END ==========")
        }
    }

    private fun setEnhancerTargetGain(gain: Int) {
        try {
            volumeBoost.setGain(gain)
        } catch (error: Exception) {
            Log.w(TAG, "设置音量增强失败", error)
        }
    }

    private fun updateVolumeBoost(enabled: Boolean, audioSessionId: Int) {
        try {
            volumeBoost.configure(enabled, audioSessionId)
        } catch (error: Exception) {
            Log.w(TAG, "更新音量增强器失败", error)
            runCatching { volumeBoost.configure(false, 0) }
        }
        VolumeBoostAvailability.supported.value = volumeBoost.supported
    }

    private val mediaSessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val connectionResult = super.onConnect(session, controller)
            val sessionCommands = if (controller.packageName == packageName) {
                connectionResult.availableSessionCommands
                    .buildUpon()
                    .addSessionCommands(customCommands)
                    .build()
            } else {
                connectionResult.availableSessionCommands
            }
            return MediaSession.ConnectionResult.accept(
                sessionCommands,
                connectionResult.availablePlayerCommands,
            )
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future(Dispatchers.Default) {
            // 纯音频模式：跳过 DB 查询、字幕扫描、artwork 加载
            // 仍需从 mediaId 重建 URI（localConfiguration 可能在 IPC 传输中丢失）
            if (mediaItems.isNotEmpty() && mediaItems.all { it.mediaMetadata.extras?.containsKey("local_book_path") == true || persistence.isAudioFile(it.mediaId) }) {
                isAudioSession = true
                // 听书倍速独立于视频播放设置，从 DataStore 读取上次保存的倍速
                sessionPlaybackSpeed = preferencesRepository.applicationPreferences.value.audiobookPlaybackSpeed
                val updatedItems = mediaItems.map { item ->
                    item.buildUpon()
                        .setUri(localListeningUri(item.mediaId))
                        .build()
                }
                return@future MediaSession.MediaItemsWithStartPosition(updatedItems, startIndex, startPositionMs)
            }
            isAudioSession = false
            val updatedMediaItems = mediaItemEnricher.enrich(mediaItems)
            return@future MediaSession.MediaItemsWithStartPosition(updatedMediaItems, startIndex, startPositionMs)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = serviceScope.future(Dispatchers.Default) {
            // 纯音频模式：跳过 metadata 增强，但仍需从 mediaId 重建 URI
            if (mediaItems.isNotEmpty() && mediaItems.all { it.mediaMetadata.extras?.containsKey("local_book_path") == true || persistence.isAudioFile(it.mediaId) }) {
                isAudioSession = true
                sessionPlaybackSpeed = preferencesRepository.applicationPreferences.value.audiobookPlaybackSpeed
                val updatedItems = mediaItems.map { item ->
                    item.buildUpon()
                        .setUri(localListeningUri(item.mediaId))
                        .build()
                }
                return@future updatedItems.toMutableList()
            }
            isAudioSession = false
            val updatedMediaItems = mediaItemEnricher.enrich(mediaItems)
            return@future updatedMediaItems.toMutableList()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = serviceScope.future {
            if (controller.packageName != packageName) {
                return@future SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED)
            }
            val command = CustomCommands.fromSessionCommand(customCommand)
                ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)

            when (command) {
                CustomCommands.SAVE_AUDIOBOOK_PROGRESS -> {
                    mediaSession?.player?.let(::publishLocalAudiobook)
                    saveLocalAudiobookProgress()
                    localProgressSaveJob?.join()
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.START_AUDIOBOOK -> {
                    val chapterUri = args.getString("chapter_uri")?.let(Uri::parse)
                        ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                    val cover = args.getString("cover_uri")?.let(Uri::parse)
                    val items = withContext(Dispatchers.IO) { localListeningItems(this@PlayerService, chapterUri, cover) }
                    val index = items.indexOfFirst { localListeningUri(it.mediaId) == chapterUri }
                    if (index < 0) return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                    val player = mediaSession?.player ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                    saveLocalAudiobookProgress()
                    isAudioSession = true
                    sessionPlaybackSpeed = preferencesRepository.applicationPreferences.value.audiobookPlaybackSpeed
                    player.setPlaybackSpeed(sessionPlaybackSpeed)
                    player.setMediaItems(items, index, args.getLong("position").coerceAtLeast(0))
                    player.prepare()
                    player.play()
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.ADD_SUBTITLE_TRACK -> {
                    val subtitleUri = args.getString(CustomCommands.SUBTITLE_TRACK_URI_KEY)?.toUri()
                        ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)

                    val newSubConfiguration = uriToSubtitleConfiguration(
                        uri = subtitleUri,
                        subtitleEncoding = playerPreferences.subtitleTextEncoding,
                    )
                    mediaSession?.player?.let { player ->
                        val currentMediaItem = player.currentMediaItem ?: return@let
                        val textTracks = player.currentTracks.groups.filter {
                            it.type == C.TRACK_TYPE_TEXT && it.isSupported
                        }

                        mediaRepository.updateMediumPosition(
                            uri = currentMediaItem.mediaId,
                            position = player.currentPosition,
                        )
                        mediaRepository.updateMediumSubtitleTrack(
                            uri = currentMediaItem.mediaId,
                            subtitleTrackIndex = textTracks.size,
                        )
                        mediaRepository.addExternalSubtitleToMedium(
                            uri = currentMediaItem.mediaId,
                            subtitleUri = subtitleUri,
                        )
                        player.addAdditionalSubtitleConfiguration(newSubConfiguration)
                    }
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.SET_SKIP_SILENCE_ENABLED -> {
                    val enabled = args.getBoolean(CustomCommands.SKIP_SILENCE_ENABLED_KEY)
                    mediaSession?.player?.playerSpecificSkipSilenceEnabled = enabled
                    mediaSession?.sessionExtras = Bundle().apply {
                        putBoolean(CustomCommands.SKIP_SILENCE_ENABLED_KEY, enabled)
                    }
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.GET_SKIP_SILENCE_ENABLED -> {
                    val enabled = mediaSession?.player?.playerSpecificSkipSilenceEnabled ?: false
                    return@future SessionResult(
                        SessionResult.RESULT_SUCCESS,
                        Bundle().apply {
                            putBoolean(CustomCommands.SKIP_SILENCE_ENABLED_KEY, enabled)
                        },
                    )
                }

                CustomCommands.SET_IS_SCRUBBING_MODE_ENABLED -> {
                    val enabled = args.getBoolean(CustomCommands.IS_SCRUBBING_MODE_ENABLED_KEY)
                    mediaSession?.player?.setIsScrubbingModeEnabled(enabled)
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.IS_LOUDNESS_GAIN_SUPPORTED -> {
                    val isSupported = volumeBoost.supported
                    return@future SessionResult(
                        SessionResult.RESULT_SUCCESS,
                        Bundle().apply {
                            putBoolean(CustomCommands.IS_LOUDNESS_GAIN_SUPPORTED_KEY, isSupported)
                        },
                    )
                }

                CustomCommands.SET_LOUDNESS_GAIN -> {
                    val gain = args.getInt(CustomCommands.LOUDNESS_GAIN_KEY, 0)
                    setEnhancerTargetGain(gain)
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.GET_LOUDNESS_GAIN -> {
                    return@future SessionResult(
                        SessionResult.RESULT_SUCCESS,
                        Bundle().apply {
                            putInt(CustomCommands.LOUDNESS_GAIN_KEY, currentVolumeGain)
                        },
                    )
                }

                CustomCommands.GET_SUBTITLE_DELAY -> {
                    val subtitleDelay = mediaSession?.player?.playerSpecificSubtitleDelayMilliseconds ?: 0
                    return@future SessionResult(
                        SessionResult.RESULT_SUCCESS,
                        Bundle().apply {
                            putLong(CustomCommands.SUBTITLE_DELAY_KEY, subtitleDelay)
                        },
                    )
                }

                CustomCommands.SET_SUBTITLE_DELAY -> {
                    val subtitleDelay = args.getLong(CustomCommands.SUBTITLE_DELAY_KEY)
                    mediaSession?.player?.playerSpecificSubtitleDelayMilliseconds = subtitleDelay
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.GET_SUBTITLE_SPEED -> {
                    val subtitleSpeed = mediaSession?.player?.playerSpecificSubtitleSpeed ?: 0f
                    return@future SessionResult(
                        SessionResult.RESULT_SUCCESS,
                        Bundle().apply {
                            putFloat(CustomCommands.SUBTITLE_SPEED_KEY, subtitleSpeed)
                        },
                    )
                }

                CustomCommands.SET_SUBTITLE_SPEED -> {
                    val subtitleSpeed = args.getFloat(CustomCommands.SUBTITLE_SPEED_KEY)
                    mediaSession?.player?.playerSpecificSubtitleSpeed = subtitleSpeed
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }

                CustomCommands.STOP_PLAYER_SESSION -> {
                    val stopMediaItem = mediaSession?.player?.currentMediaItem
                    val stopPosition = mediaSession?.player?.currentPosition ?: 0L
                    val stopMediaId = stopMediaItem?.mediaId
                    Log.d(TAG, "STOP_PLAYER_SESSION: mediaId=$stopMediaId, position=$stopPosition, hasMediaItem=${stopMediaItem != null}")
                    if (stopMediaId != null) {
                        persistence.savePosition(stopMediaId, stopPosition)
                        Log.d(TAG, "STOP_PLAYER_SESSION: position saved to DB for $stopMediaId")
                    }
                    if (stopMediaItem != null) {
                        persistence.recordHistory(stopMediaItem, stopPosition)
                    }
                    nextEpisodePreloader.cancel()
                    mediaSession?.run {
                        player.clearMediaItems()
                        player.stop()
                    }
                    stopSelf()
                    return@future SessionResult(SessionResult.RESULT_SUCCESS)
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onCreate() {
        super.onCreate()
        loadedPlayerPreferences = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            kotlinx.coroutines.withTimeoutOrNull(300L) {
                preferencesRepository.persistedPlayerPreferences.first()
            } ?: preferencesRepository.playerPreferences.value
        }

        persistence = PlaybackPersistence(applicationContext, mediaRepository, playbackHistoryRepository, saveScope)
        mediaItemEnricher = MediaItemEnricher(
            context = applicationContext,
            mediaRepository = mediaRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            cloudUriResolver = cloudUriResolver,
            preferencesRepository = preferencesRepository,
            imageLoader = imageLoader,
            cacheKeyRegistry = cacheKeyRegistry,
        )

        trackSelector = DefaultTrackSelector(applicationContext).apply {
            setParameters(
                buildUponParameters()
                    .setPreferredAudioLanguage(playerPreferences.preferredAudioLanguage)
                    .setPreferredTextLanguage(playerPreferences.preferredSubtitleLanguage)
                    .setTunnelingEnabled(playerPreferences.tunneledPlayback)
                    .setPreferredAudioMimeTypes(*if (playerPreferences.preferAacAudio) arrayOf(androidx.media3.common.MimeTypes.AUDIO_AAC) else emptyArray()),
            )
        }

        loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                playerPreferences.bufferDurationSeconds.coerceIn(10, 120) * 1000,
                playerPreferences.bufferDurationSeconds.coerceIn(10, 120) * 1000,
                2500,
                5000,
            )
            .setBackBuffer(5000, false)
            .setTargetBufferBytes(64 * 1024 * 1024) // 64MB cap to avoid OOM
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        mediaSourceFactory = CloudAwareMediaSourceFactory(
            authAwareFactory = AuthAwareDataSourceFactory(applicationContext),
            cacheKeyRegistry = cacheKeyRegistry,
            playbackCacheManager = playbackCacheManager,
        ).also {
            if (playerPreferences.playbackCacheEnabled) {
                it.updateCacheSettings(playerPreferences.playbackCacheMaxSize.bytes)
            }
        }

        nextEpisodePreloader = NextEpisodePreloader(
            scope = serviceScope,
            cloudUriResolver = cloudUriResolver,
            cacheKeyRegistry = cacheKeyRegistry,
            mediaSourceFactory = mediaSourceFactory,
            isPlaybackCacheEnabled = { playerPreferences.playbackCacheEnabled },
        )

        val player = createExoPlayer(playerPreferences.decoderPriority)
        configurePlayer(player)

        buildMediaSession(player)

        com.fluxplayer.app.feature.player.ListeningHistorySessions.register(
            this,
            key = { if (isAudioSession) localListeningBookPath(mediaSession?.player?.currentMediaItem)?.let { "local:$it" } else null },
            reset = {
                isAudioSession = false
                isPlayingFlow.value = false
                localProgressSaveJob?.cancel()
                mediaSession?.player?.apply {
                    pause()
                    clearMediaItems()
                    stop()
                }
                LocalAudiobookPlayback.mutableState.value = LocalAudiobookPlaybackState()
                AudioSleepTimer.cancel()
                nextAfterAudioSleep = false
            },
        )

        serviceScope.launch {
            AudioSleepTimer.state.collect { timer ->
                (mediaSession?.player as? ExoPlayer)?.pauseAtEndOfMediaItems =
                    if (isAudioSession) timer.remainingEpisodes == 1 else !playerPreferences.autoplay
            }
        }

        // 音轨偏好与隧道参数实时交给现有轨道选择器，同时同步持久化后的播放配置。
        serviceScope.launch {
            var appliedInitialPrefs = false
            preferencesRepository.persistedPlayerPreferences
                .onEach { prefs ->
                    loadedPlayerPreferences = prefs
                    val currentPlayer = mediaSession?.player
                    (currentPlayer as? ExoPlayer)?.pauseAtEndOfMediaItems =
                        if (isAudioSession) AudioSleepTimer.state.value.remainingEpisodes == 1 else !prefs.autoplay
                    val targetRepeatMode = when (prefs.loopMode) {
                        LoopMode.OFF -> Player.REPEAT_MODE_OFF
                        LoopMode.ONE -> Player.REPEAT_MODE_ONE
                        LoopMode.ALL -> Player.REPEAT_MODE_ALL
                    }
                    if (currentPlayer != null && currentPlayer.repeatMode != targetRepeatMode) {
                        currentPlayer.repeatMode = targetRepeatMode
                    }
                    if (!appliedInitialPrefs) {
                        appliedInitialPrefs = true
                        if (!isAudioSession && currentPlayer != null && currentPlayer.mediaItemCount == 0) {
                            sessionPlaybackSpeed = prefs.defaultPlaybackSpeed
                            isRestoringPlaybackSpeed = true
                            currentPlayer.setPlaybackSpeed(sessionPlaybackSpeed)
                            isRestoringPlaybackSpeed = false
                        }
                    }
                }
                .map { TrackPreferences(it.tunneledPlayback, it.preferAacAudio, it.preferredAudioLanguage, it.preferredSubtitleLanguage) }
                .distinctUntilChanged()
                .collect { (tunneling, aac, audioLanguage, subtitleLanguage) ->
                    trackSelector.setParameters(
                        trackSelector.buildUponParameters()
                            .setPreferredAudioLanguage(audioLanguage)
                            .setPreferredTextLanguage(subtitleLanguage)
                            .setTunnelingEnabled(tunneling)
                            .setPreferredAudioMimeTypes(*if (aac) arrayOf(androidx.media3.common.MimeTypes.AUDIO_AAC) else emptyArray()),
                    )
                }
        }

        serviceScope.launch {
            preferencesRepository.persistedPlayerPreferences
                .map { it.enableVolumeBoost }
                .distinctUntilChanged()
                .collect { enabled ->
                    val sessionId = (mediaSession?.player as? ExoPlayer)?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
                    updateVolumeBoost(enabled, sessionId)
                }
        }

        // 音频共存开关即时更新现有播放器，本地听书和视频使用相同规则。
        serviceScope.launch {
            preferencesRepository.persistedPlayerPreferences
                .map { it.pauseOnHeadsetDisconnect }
                .distinctUntilChanged()
                .collect { enabled ->
                    (mediaSession?.player as? ExoPlayer)?.setHandleAudioBecomingNoisy(enabled)
                }
        }
        serviceScope.launch {
            preferencesRepository.persistedPlayerPreferences
                .map { it.requireAudioFocus }
                .distinctUntilChanged()
                .collect { required ->
                    loadedPlayerPreferences = loadedPlayerPreferences.copy(requireAudioFocus = required)
                    (mediaSession?.player as? ExoPlayer)?.let { current ->
                        current.setAudioAttributes(current.audioAttributes, required)
                    }
                }
        }

        // 监听缓存开关变化，实时更新 MediaSourceFactory
        serviceScope.launch {
            preferencesRepository.playerPreferences
                .map { it.playbackCacheEnabled to it.playbackCacheMaxSize }
                .distinctUntilChanged()
                .collect { (enabled, maxSize) ->
                    if (enabled) {
                        mediaSourceFactory.updateCacheSettings(
                            maxSize.bytes,
                        )
                    } else {
                        nextEpisodePreloader.cancel()
                        mediaSourceFactory.disableCache()
                    }
                }
        }

        // 下一集预加载：仅在视频播放中轮询，暂停/停止/销毁时自动取消
        serviceScope.launch {
            isPlayingFlow.collectLatest { playing ->
                if (!playing) return@collectLatest
                while (true) {
                    val currentPlayer = mediaSession?.player
                    if (currentPlayer != null && !isAudioSession) {
                        nextEpisodePreloader.onProgressTick(currentPlayer)
                    }
                    delay(NextEpisodePreloader.TICK_INTERVAL_MS)
                }
            }
        }

        // 睡眠定时（按分钟）倒计时与听书周期任务：仅在播放中或定时激活时运行，暂停且无定时挂起不空转。
        // 逻辑放在 Service 内，Activity 重建（旋转/息屏）不影响定时器
        serviceScope.launch {
            combine(
                isPlayingFlow,
                AudioSleepTimer.state.map { it.remainingSeconds > 0 }.distinctUntilChanged(),
            ) { playing, hasSleepTimer -> playing || hasSleepTimer }
                .distinctUntilChanged()
                .collectLatest { active ->
                    if (!active) {
                        val currentPlayer = mediaSession?.player
                        if (isAudioSession && LocalAudiobookPlayback.state.value.playing && currentPlayer != null) {
                            localProgressTicks = 0
                            publishLocalAudiobook(currentPlayer)
                        } else if (!isAudioSession && LocalAudiobookPlayback.state.value.bookPath.isNotEmpty()) {
                            localProgressTicks = 0
                            LocalAudiobookPlayback.mutableState.value = LocalAudiobookPlaybackState()
                        }
                        return@collectLatest
                    }
                    while (true) {
                        delay(1000)
                        val currentPlayer = mediaSession?.player ?: continue
                        if (isAudioSession) {
                            if (currentPlayer.isPlaying) {
                                publishLocalAudiobook(currentPlayer)
                                applyLocalAudiobookSkip(currentPlayer)
                                if (++localProgressTicks >= 5) {
                                    localProgressTicks = 0
                                    saveLocalAudiobookProgress()
                                }
                            } else if (LocalAudiobookPlayback.state.value.playing) {
                                localProgressTicks = 0
                                publishLocalAudiobook(currentPlayer)
                            }
                        } else if (LocalAudiobookPlayback.state.value.bookPath.isNotEmpty()) {
                            localProgressTicks = 0
                            LocalAudiobookPlayback.mutableState.value = LocalAudiobookPlaybackState()
                        }
                        if (AudioSleepTimer.state.value.remainingSeconds <= 0) continue
                        if (currentPlayer.isPlaying && AudioSleepTimer.tickSecond()) {
                            currentPlayer.pause()
                        }
                    }
                }
        }
    }

    private var localProgressTicks = 0

    /** 跳过逻辑由服务驱动，退出页面或息屏后仍然生效。 */
    private fun applyLocalAudiobookSkip(player: Player) {
        if (!isAudioSession || !player.isPlaying || player.duration <= 0) return
        val path = localListeningBookPath(player.currentMediaItem) ?: return
        val values = preferencesRepository.applicationPreferences.value.audiobookSkipSettings[path].orEmpty().split(',')
        val intro = ((values.getOrNull(0)?.toLongOrNull() ?: 0) * 1000).coerceIn(0, (player.duration - 1000).coerceAtLeast(0))
        val outro = ((values.getOrNull(1)?.toLongOrNull() ?: 0) * 1000).coerceIn(0, (player.duration - intro - 1000).coerceAtLeast(0))
        if (player.currentPosition < intro) player.seekTo(intro)
        if (outro > 0 && player.currentPosition >= player.duration - outro) {
            if (AudioSleepTimer.finishEpisode()) {
                nextAfterAudioSleep = player.hasNextMediaItem()
                player.pause()
            } else if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
            } else {
                AudioSleepTimer.cancel()
                player.pause()
            }
        }
    }

    private fun publishLocalAudiobook(player: Player) {
        val item = player.currentMediaItem
        if (!isAudioSession || item == null) {
            LocalAudiobookPlayback.mutableState.value = LocalAudiobookPlaybackState()
            return
        }
        val path = localListeningBookPath(item) ?: return
        val previous = LocalAudiobookPlayback.state.value
        val started = previous.bookPath != path || (player.isPlaying && !previous.playing)
        LocalAudiobookPlayback.mutableState.value = LocalAudiobookPlaybackState(
            bookPath = path,
            title = item.mediaMetadata.albumTitle?.toString() ?: File(path).name,
            chapterUri = localListeningUri(item.mediaId).toString(),
            chapterTitle = item.mediaMetadata.title?.toString() ?: File(item.mediaId).nameWithoutExtension,
            coverUri = item.mediaMetadata.artworkUri?.toString(),
            index = player.currentMediaItemIndex.coerceAtLeast(0),
            position = player.currentPosition.coerceAtLeast(0),
            duration = player.duration.coerceAtLeast(0),
            playing = player.isPlaying,
            playWhenReady = player.playWhenReady,
            loading = player.playbackState == Player.STATE_BUFFERING,
            lastPlayedAt = if (started) System.currentTimeMillis() else previous.lastPlayedAt,
        )
    }

    private var localProgressSaveJob: Job? = null

    private fun saveLocalAudiobookProgress() {
        val state = LocalAudiobookPlayback.state.value
        if (state.bookPath.isBlank() || state.duration <= 0) return
        val previous = localProgressSaveJob
        localProgressSaveJob = saveScope.launch {
            // 按采样顺序落盘，避免旧的周期保存晚于定时暂停记录完成。
            previous?.join()
            audiobookProgressRepository.save(
                state.bookPath,
                state.index,
                state.position,
                state.duration,
                state.lastPlayedAt,
                state.chapterUri,
            )
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // mediaSession 可能为 null（服务已销毁或重建中），强解会导致 NPE
        val player = mediaSession?.player ?: run {
            stopSelf()
            return
        }
        if (!player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        com.fluxplayer.app.core.mcp.McpPlaybackRegistry.unregister("video")
        com.fluxplayer.app.feature.player.ListeningHistorySessions.unregister(this)
        com.fluxplayer.app.feature.player.PlaybackCoordinator.shared.release(this)

        isPlayingFlow.value = false
        mediaSession?.player?.let(::publishLocalAudiobook)
        saveLocalAudiobookProgress()
        LocalAudiobookPlayback.mutableState.value = LocalAudiobookPlaybackState()
        // 播放会话结束，睡眠定时随之失效
        AudioSleepTimer.cancel()

        // 退出前保存当前播放状态（使用 saveScope，不受 serviceScope 取消影响）
        val currentPlayer = mediaSession?.player
        val currentUri = currentPlayer?.currentMediaItem?.mediaId
        val currentPos = currentPlayer?.currentPosition ?: 0L
        val currentSpeed = sessionPlaybackSpeed
        Log.d(
            TAG,
            "onDestroy: mediaId=$currentUri, position=$currentPos, speed=$currentSpeed, " +
                "willSave=${currentUri != null && currentPos > 0}",
        )
        if (currentUri != null) {
            if (currentPos > 0) {
                persistence.savePosition(currentUri, currentPos)
                Log.d(TAG, "onDestroy: position saved to DB for $currentUri")
            }
            if (currentSpeed != 1.0f) {
                saveScope.launch {
                    val dirKey = mediaItemEnricher.computeDirKey(currentUri)
                    if (dirKey.isNotEmpty()) {
                        persistence.savePlaybackSpeed(dirKey, currentSpeed)
                        Log.d(TAG, "onDestroy: speed saved to DB for dirKey=$dirKey")
                    }
                }
            }
        }

        artworkLoadJob?.cancel()
        mediaSourceFactory.disableCache()
        if (::nextEpisodePreloader.isInitialized) {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeoutOrNull(300L) {
                    nextEpisodePreloader.cancelAndJoin()
                }
            }
        }
        updateVolumeBoost(false, 0)
        mediaSession?.run {
            player.clearMediaItems()
            player.stop()
            player.removeListener(playbackStateListener)
            player.release()
            release()
            mediaSession = null
        }
        playbackCacheManager.release()
        val staleSubtitleFiles = subtitleCacheDir.listFiles()?.toList().orEmpty()
        if (staleSubtitleFiles.isNotEmpty()) {
            saveScope.launch { staleSubtitleFiles.forEach { it.delete() } }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * 创建 ExoPlayer 实例，接受 [decoderPriority] 以支持解码失败时软件解码降级重试。
     */
    private fun createExoPlayer(decoderPriority: DecoderPriority): ExoPlayer {
        decoderPolicy.created(decoderPriority)
        val renderersFactory = NextRenderersFactory(applicationContext)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                when (decoderPriority) {
                    DecoderPriority.DEVICE_ONLY -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                    DecoderPriority.PREFER_DEVICE -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    DecoderPriority.PREFER_APP -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                },
            )

        return ExoPlayer.Builder(applicationContext)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                playerPreferences.requireAudioFocus,
            )
            .setHandleAudioBecomingNoisy(playerPreferences.pauseOnHeadsetDisconnect)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }

    /** 配置播放器通用参数（监听器、播放模式、倍速等），用于初始化或降级重建。 */
    private fun configurePlayer(player: ExoPlayer) {
        with(player) {
            addListener(playbackStateListener)
            pauseAtEndOfMediaItems = !playerPreferences.autoplay
            repeatMode = when (playerPreferences.loopMode) {
                LoopMode.OFF -> Player.REPEAT_MODE_OFF
                LoopMode.ONE -> Player.REPEAT_MODE_ONE
                LoopMode.ALL -> Player.REPEAT_MODE_ALL
            }
            sessionPlaybackSpeed = playerPreferences.defaultPlaybackSpeed
            isRestoringPlaybackSpeed = true
            setPlaybackSpeed(sessionPlaybackSpeed)
            isRestoringPlaybackSpeed = false
        }
    }

    private fun notificationButtons(): List<CommandButton> = if (isAudioSession) {
        // 本地章节使用播放器原生按钮，避免和自定义按钮重复显示。
        emptyList()
    } else {
        listOf(
            // 上一章/下一章（听书章节或播放列表切换）；播放器不支持时自动隐藏
            CommandButton.Builder(ICON_UNDEFINED)
                .setCustomIconResId(coreUiR.drawable.ic_skip_prev)
                .setDisplayName(getString(coreUiR.string.player_controls_previous))
                .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .setEnabled(true)
                .build(),
            CommandButton.Builder(ICON_UNDEFINED)
                .setCustomIconResId(coreUiR.drawable.ic_skip_next)
                .setDisplayName(getString(coreUiR.string.player_controls_next))
                .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .setEnabled(true)
                .build(),
            CommandButton.Builder(ICON_UNDEFINED)
                .setCustomIconResId(coreUiR.drawable.ic_close)
                .setDisplayName(getString(coreUiR.string.stop_player_session))
                .setSessionCommand(CustomCommands.STOP_PLAYER_SESSION.sessionCommand)
                .setEnabled(true)
                .build(),
        )
    }

    /** 构建 MediaSession，用于初始化或降级重建。 */
    private fun buildMediaSession(player: ExoPlayer) {
        com.fluxplayer.app.core.mcp.McpPlaybackRegistry.register("video", player)
        try {
            mediaSession = MediaSession.Builder(this, player).apply {
                // 本地与视频播放器使用独立标识，避免与书源播放服务冲突。
                setId("fluxplayer.main")
                setShowPlayButtonIfPlaybackIsSuppressed(true)
                setSessionActivity(
                    PendingIntent.getActivity(
                        this@PlayerService,
                        0,
                        Intent(this@PlayerService, PlayerActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                setCallback(mediaSessionCallback)
                setBitmapLoader(listeningBitmapLoader(this@PlayerService))
                setMediaButtonPreferences(notificationButtons())
            }.build()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 听书（纯音频）会话时，把通知栏点击的 PendingIntent 更新为携带听书上下文，
     * 保证 Activity 已被返回销毁后，从通知栏点回仍以听书 UI 打开
     * （audio_only + 当前章节 URI + 封面）。视频会话保持默认（无 extra），
     * 由 PlayerActivity 按会话状态自行恢复。
     */
    private fun updateSessionActivityForAudiobook() {
        if (!isAudioSession) return
        val player = mediaSession?.player ?: return
        val currentItem = player.currentMediaItem ?: return
        val intent = Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            data = currentItem.localConfiguration?.uri
            putExtra("audio_only", true)
            putExtra("reopen_audiobook", true)
            currentItem.mediaMetadata.artworkUri?.toString()?.let { putExtra("cover_uri", it) }
        }
        mediaSession?.setSessionActivity(
            PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
    }

    /**
     * 解码器初始化失败时的降级处理。
     * 如果当前不是软件解码优先，则强制切换到 FFmpeg 软件解码重建播放器重试。
     * 常见触发场景：Dolby Vision / HDR 内容在低端设备/平板上硬件解码失败。
     *
     * 注意：此方法从 Player.Listener 回调中触发，重建逻辑投递到主线程执行以避免
     * 在监听器回调内部 release 播放器。
     */
    private fun handleDecoderFallback() {
        val currentPlayer = mediaSession?.player ?: return

        if (!decoderPolicy.beginSoftwareFallback()) {
            Log.e(TAG, "handleDecoderFallback: current decoder policy does not allow software retry")
            return
        }

        Log.w(TAG, "handleDecoderFallback: retrying with FFmpeg software decoder")

        // 保存当前播放状态（必须在 release 前捕获）
        val savedItems = (0 until currentPlayer.mediaItemCount).map { currentPlayer.getMediaItemAt(it) }
        val savedIndex = currentPlayer.currentMediaItemIndex
        val savedPosition = currentPlayer.currentPosition
        val wasPlaying = currentPlayer.playWhenReady

        // 投递到主线程执行 player 原地切换，避免销毁 MediaSession 导致控制器断开
        serviceScope.launch {
            // 软件回退仅用于本次实例，不改动用户保存的偏好。
            val session = mediaSession ?: return@launch
            if (session.player !== currentPlayer) return@launch
            updateVolumeBoost(false, 0)
            if (::nextEpisodePreloader.isInitialized) {
                nextEpisodePreloader.cancel()
            }
            currentPlayer.removeListener(playbackStateListener)
            currentPlayer.stop()

            // 用软件解码优先重建播放器并原地替换到现有 MediaSession
            val newPlayer = createExoPlayer(DecoderPriority.PREFER_APP)
            configurePlayer(newPlayer)
            com.fluxplayer.app.core.mcp.McpPlaybackRegistry.register("video", newPlayer)
            session.setPlayer(newPlayer)
            currentPlayer.release()

            // 恢复播放
            if (savedItems.isNotEmpty()) {
                newPlayer.setMediaItems(savedItems, savedIndex, savedPosition)
                newPlayer.playWhenReady = wasPlaying
                newPlayer.prepare()
            }

            Log.w(
                TAG,
                "handleDecoderFallback: player rebuilt with PREFER_APP, " +
                    "items=${savedItems.size}, index=$savedIndex, position=$savedPosition",
            )
        }
    }

    private fun loadArtworkForCurrentMediaItem() {
        artworkLoadJob?.cancel()
        artworkLoadJob = serviceScope.launch(Dispatchers.Main) {
            val player = mediaSession?.player ?: return@launch
            val currentMediaItem = player.currentMediaItem ?: return@launch
            if (currentMediaItem.mediaMetadata.artworkData != null) return@launch
            // 书籍入口已经提供封面时，不再用音频内嵌图或通用缩略图替换。
            val existingArtwork = currentMediaItem.mediaMetadata.artworkUri
            if (existingArtwork != null && existingArtwork != mediaItemEnricher.getDefaultArtworkUri()) return@launch

            val artworkUri = mediaItemEnricher.loadArtworkForMediaItem(currentMediaItem) ?: return@launch

            val updatedPlayer = mediaSession?.player ?: return@launch
            val updatedMediaItem = updatedPlayer.currentMediaItem ?: return@launch
            if (updatedMediaItem.mediaId != currentMediaItem.mediaId) return@launch

            updatedPlayer.replaceMediaItem(
                updatedPlayer.currentMediaItemIndex,
                updatedMediaItem.buildUpon()
                    .setMediaMetadata(
                        updatedMediaItem.mediaMetadata.buildUpon()
                            .setArtworkUri(artworkUri)
                            .build(),
                    )
                    .build(),
            )
        }
    }
}

@get:UnstableApi
@set:UnstableApi
private var Player.playerSpecificSkipSilenceEnabled: Boolean
    @OptIn(UnstableApi::class)
    get() = when (this) {
        is ExoPlayer -> this.skipSilenceEnabled
        else -> false
    }
    set(value) {
        when (this) {
            is ExoPlayer -> this.skipSilenceEnabled = value
        }
    }

@get:UnstableApi
@set:UnstableApi
private var Player.playerSpecificSubtitleDelayMilliseconds: Long
    @OptIn(UnstableApi::class)
    get() = when (this) {
        is ExoPlayer -> this.subtitleDelayMilliseconds
        else -> 0L
    }
    set(value) {
        when (this) {
            is ExoPlayer -> this.subtitleDelayMilliseconds = value
        }
    }

@get:UnstableApi
@set:UnstableApi
private var Player.playerSpecificSubtitleSpeed: Float
    @OptIn(UnstableApi::class)
    get() = when (this) {
        is ExoPlayer -> this.subtitleSpeed
        else -> 0f
    }
    set(value) {
        when (this) {
            is ExoPlayer -> this.subtitleSpeed = value
        }
    }

private data class TrackPreferences(
    val tunneling: Boolean,
    val aac: Boolean,
    val audioLanguage: String?,
    val subtitleLanguage: String?,
)
