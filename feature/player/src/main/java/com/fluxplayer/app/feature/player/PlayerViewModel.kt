package com.fluxplayer.app.feature.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.FluxNotificationDelegate
import com.fluxplayer.app.core.common.extensions.getFilenameFromUri
import com.fluxplayer.app.core.common.sortedByNaturalName
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.danmaku.AutoMatchRequest
import com.fluxplayer.app.core.data.danmaku.DanmakuAutoMatcher
import com.fluxplayer.app.core.data.danmaku.VideoTitleParser
import com.fluxplayer.app.core.data.repository.DanmakuRepository
import com.fluxplayer.app.core.data.repository.MediaRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.domain.GetSortedPlaylistUseCase
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.DanmakuAutoMatchResult
import com.fluxplayer.app.core.model.DanmakuDownloadState
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.EpisodeInfo
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.model.LoopMode
import com.fluxplayer.app.core.model.PlayerPreferences
import com.fluxplayer.app.core.model.Video
import com.fluxplayer.app.core.model.VideoContentScale
import com.fluxplayer.app.feature.player.danmaku.Danmaku
import com.fluxplayer.app.feature.player.danmaku.DanmakuParser
import com.fluxplayer.app.feature.player.danmaku.DanmakuSearchViewMode
import com.fluxplayer.app.feature.player.state.SubtitleOptionsEvent
import com.fluxplayer.app.feature.player.state.VideoZoomEvent
import com.fluxplayer.app.feature.player.ui.QualityOption
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "PlayerViewModel"

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val preferencesRepository: PreferencesRepository,
    private val getSortedPlaylistUseCase: GetSortedPlaylistUseCase,
    private val danmakuRepository: DanmakuRepository,
    private val danmakuAutoMatcher: DanmakuAutoMatcher,
    private val cloudUriResolver: CloudUriResolver,
) : ViewModel() {
    // region ==================== 统一通知 ====================

    /** 通知事件委托 */
    val notifier = FluxNotificationDelegate(viewModelScope)

    /** 供 UI 层收集的通知事件流 */
    val messageEvents: SharedFlow<FluxMessageEvent> = notifier.events

    // endregion


    var playWhenReady: Boolean = true

    /** 音频章节名称列表（播放器 UI 使用） */
    var audioChapterNames: List<String> = emptyList()
    /** 音频章节总数 */
    var audioChapterCount: Int = 0

    private val internalUiState = MutableStateFlow(
        PlayerUiState(
            playerPreferences = preferencesRepository.playerPreferences.value,
        ),
    )
    val uiState = internalUiState.asStateFlow()

    // ── 弹幕状态 ────────────────────────────────────────

    /** 解析后的弹幕列表（null = 未加载） */
    private val _danmakuList = MutableStateFlow<List<Danmaku>?>(null)
    val danmakuList = _danmakuList.asStateFlow()

    /** 弹幕文件 URI（用于追加写入） */
    private val _danmakuFileUri = MutableStateFlow<Uri?>(null)
    val danmakuFileUri = _danmakuFileUri.asStateFlow()

    /** 弹幕渲染开关 */
    val danmakuEnabled = MutableStateFlow(false)

    /** 弹幕数据是否匹配当前剧集（切集后变 false，重新下载后变 true） */
    val danmakuForCurrentEpisode = MutableStateFlow(false)

    /** 播放速度（用于弹幕联动） */
    val playbackSpeed = MutableStateFlow(1.0f)

    // ── 弹幕 API 搜索状态 ──────────────────────────────

    /** 弹幕源列表 */
    val danmakuSources = MutableStateFlow<List<DanmakuSource>>(emptyList())

    /** 弹幕下载状态 */
    private val _danmakuDownloadState = MutableStateFlow<DanmakuDownloadState>(DanmakuDownloadState.Idle)
    val danmakuDownloadState = _danmakuDownloadState.asStateFlow()

    /** 各弹幕源的结果缓存（sourceId -> 搜索/剧集状态），切换源时即时恢复，无需重新请求 */
    private val danmakuResultCache = mutableMapOf<String, DanmakuDownloadState>()

    /** 各弹幕源的搜索结果独立缓存（不被剧集页覆盖，确保从任意源的剧集页返回都能回到该源搜索结果） */
    private val danmakuSearchResultCache = mutableMapOf<String, DanmakuDownloadState.SearchResult>()

    /** 当前缓存对应的搜索关键词（仅当真正用新关键词发起搜索时才清空旧缓存，避免编辑时页面闪空） */
    private var cachedSearchKeyword: String = ""

    /** 弹幕搜索/拉取剧集协程（切源或新搜索时取消旧请求，防止慢网络串台覆盖） */
    private var danmakuSearchJob: kotlinx.coroutines.Job? = null

    /** 当前正在展示结果的弹幕源 id（Idle/Ready 时为 null） */
    private val _activeDanmakuSourceId = MutableStateFlow<String?>(null)
    val activeDanmakuSourceId = _activeDanmakuSourceId.asStateFlow()

    /** 各弹幕源已缓存的结果数量（用于标签页角标） */
    private val _danmakuSourceResultCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val danmakuSourceResultCounts = _danmakuSourceResultCounts.asStateFlow()

    /** 当前选中的弹幕源 */
    private var currentSource: DanmakuSource? = null

    /** 上次选择的动漫信息（用于切集后回退到剧集列表） */
    private var lastAnimeInfo: DanmakuDownloadState.AnimeSelected? = null

    /** 上次搜索结果（用于从剧集列表退回搜索结果） */
    private var lastSearchResults: DanmakuDownloadState.SearchResult? = null

    /** 当前弹幕选择上下文（切集时用于自动加载相邻弹幕） */
    private var danmakuContext: DanmakuSelectionContext? = null

    /** 标记播放器正在退出，抑制所有切集回调 */
    private var isExiting = false

    /** 用户在当前播放会话中是否手动关闭了弹幕显示（切集时保持关闭） */
    private var userDisabledDanmakuInSession = false

    /** 当前播放媒体标识与目录 key（用于自动匹配和绑定记忆） */
    private var currentMediaId: String = ""
    private var currentDirKey: String = ""
    private var lastAutoMatchedMediaId: String = ""
    private var lastAutoMatchedTitle: String = ""

    private val danmakuLoadTask = LatestTask(viewModelScope)

    // ── 弹幕搜索弹窗 UI 状态（跨 show/hide 持久化） ──

    private val _danmakuSearchViewMode = MutableStateFlow(DanmakuSearchViewMode.SEARCH)
    val danmakuSearchViewMode = _danmakuSearchViewMode.asStateFlow()

    private val _danmakuLocalBrowserDir = MutableStateFlow<String?>(null)
    val danmakuLocalBrowserDir = _danmakuLocalBrowserDir.asStateFlow()

    private val _danmakuSearchKeyword = MutableStateFlow("")
    val danmakuSearchKeyword = _danmakuSearchKeyword.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesRepository.playerPreferences.collect { prefs ->
                internalUiState.update { it.copy(playerPreferences = prefs) }
                danmakuSources.value = DanmakuSource.filterValid(prefs.danmakuSources)
            }
        }
    }

    /**
     * 从 URI 加载弹幕文件并解析。
     */
    fun loadDanmaku(context: Context, uri: Uri) {
        danmakuLoadTask.launch(
            load = {
                withContext(Dispatchers.IO) {
                    val list = DanmakuParser.loadFromUri(context, uri) ?: error("无法解析弹幕文件")
                    val file = uri.path?.let { java.io.File(it) }
                    val selection = file?.parentFile?.let { dir ->
                        DanmakuSelectionContext.LocalFile(
                            dir = dir,
                            currentFile = file,
                            allFiles = dir.listFiles()
                                ?.filter { it.extension.lowercase() in listOf("xml", "json", "bilibili") }
                                ?.sortedByNaturalName() ?: emptyList(),
                        )
                    }
                    list to selection
                }
            },
            onSuccess = { (list, selection) ->
                publishDanmaku(uri, list)
                danmakuContext = selection
                notifier.success(context.getString(R.string.danmaku_loaded_toast, list.size))
            },
            onFailure = { error -> notifier.error(error.message ?: "弹幕加载失败") },
        )
    }

    /**
     * 切换弹幕显示开关。
     * 手动关闭后，当前播放会话切到下一集时保持关闭状态。
     */
    fun toggleDanmaku() {
        val next = !danmakuEnabled.value
        danmakuEnabled.value = next
        userDisabledDanmakuInSession = !next
    }

    /**
     * 用户发送一条弹幕：异步追加写入本地 XML 文件。
     * 渲染由调用方通过 DanmakuController 完成。
     */
    fun saveDanmakuToFile(context: Context, danmaku: Danmaku) {
        val uri = _danmakuFileUri.value
        if (uri != null) {
            viewModelScope.launch {
                // 文件追加写入移到 IO 线程，避免阻塞主线程
                withContext(Dispatchers.IO) {
                    DanmakuParser.appendToXml(context, uri, danmaku)
                }
            }
        }
    }

    // ── 弹幕 API 搜索与下载 ────────────────────────────

    /**
     * 通过 API 搜索弹幕。
     * @param source 弹幕源
     * @param keyword 搜索关键词
     */
    fun searchDanmaku(context: Context, source: DanmakuSource, keyword: String) {
        val trimmedKeyword = keyword.trim()
        if (trimmedKeyword.isEmpty()) return
        Log.d(TAG, "searchDanmaku: source=$source keyword=$trimmedKeyword")
        danmakuSearchJob?.cancel()
        if (trimmedKeyword != cachedSearchKeyword) {
            danmakuResultCache.clear()
            danmakuSearchResultCache.clear()
            _danmakuSourceResultCounts.value = emptyMap()
            lastSearchResults = null
            lastAnimeInfo = null
            cachedSearchKeyword = trimmedKeyword
        }
        currentSource = source
        _activeDanmakuSourceId.value = source.id
        _danmakuDownloadState.value = DanmakuDownloadState.Searching(source)
        danmakuSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val animes = danmakuRepository.searchAnime(source, trimmedKeyword)
                Log.d(TAG, "searchDanmaku: found ${animes.size} results for keyword=$trimmedKeyword")
                if (animes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        _danmakuDownloadState.value = DanmakuDownloadState.Error(
                            message = context.getString(R.string.danmaku_error_no_result),
                            source = source,
                            failedKeyword = trimmedKeyword,
                        )
                    }
                } else {
                    val result = DanmakuDownloadState.SearchResult(animes, source)
                    // 缓存与 UI 状态在主线程更新，避免与标签页切换的读操作竞争
                    withContext(Dispatchers.Main) {
                        lastSearchResults = result
                        danmakuSearchResultCache[source.id] = result
                        danmakuResultCache[source.id] = result
                        _activeDanmakuSourceId.value = source.id
                        _danmakuSourceResultCounts.update { it + (source.id to animes.size) }
                        _danmakuDownloadState.value = result
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "searchDanmaku failed", e)
                withContext(Dispatchers.Main) {
                    _danmakuDownloadState.value = DanmakuDownloadState.Error(
                        message = e.message ?: context.getString(R.string.danmaku_error_search_failed),
                        source = source,
                        failedKeyword = trimmedKeyword,
                    )
                }
            }
        }
    }

    /**
     * 选择动漫并获取剧集列表。
     */
    fun selectAnime(context: Context, anime: AnimeMatch, isRetry: Boolean = false) {
        val source = currentSource ?: return
        Log.d(TAG, "selectAnime: animeId=${anime.animeId} title=${anime.title} source=$source isRetry=$isRetry")
        danmakuSearchJob?.cancel()
        _activeDanmakuSourceId.value = source.id
        _danmakuDownloadState.value = DanmakuDownloadState.Searching(source)
        danmakuSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val episodes = danmakuRepository.getEpisodes(source, anime)
                Log.d(TAG, "selectAnime: got ${episodes.size} episodes for anime=${anime.title}")
                val state = DanmakuDownloadState.AnimeSelected(anime, episodes, source = source)
                withContext(Dispatchers.Main) {
                    lastAnimeInfo = state
                    danmakuResultCache[source.id] = state
                    _activeDanmakuSourceId.value = source.id
                    _danmakuDownloadState.value = state
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "selectAnime failed", e)
                val errorMsg = e.message ?: context.getString(R.string.danmaku_error_episodes_failed)
                withContext(Dispatchers.Main) {
                    if (isRetry) {
                        notifier.error(errorMsg)
                        restoreParentAfterError(sourceId = source.id, preferAnime = false)
                    } else {
                        _danmakuDownloadState.value = DanmakuDownloadState.Error(
                            message = errorMsg,
                            source = source,
                            animeTitle = anime.title,
                            failedAnime = anime,
                            canNavigateBack = findSearchResultFor(source.id) != null,
                        )
                    }
                }
            }
        }
    }

    /**
     * 选择剧集并下载弹幕。
     */
    fun selectEpisode(context: Context, episode: EpisodeInfo, isRetry: Boolean = false) {
        val source = currentSource ?: return
        Log.d(TAG, "selectEpisode: episodeId=${episode.episodeId} title=${episode.title} source=${source.id} url=${episode.url} isRetry=$isRetry")
        danmakuSearchJob?.cancel()
        val animeInfo = lastAnimeInfo?.takeIf { it.source == null || it.source?.id == source.id }
            ?: (danmakuResultCache[source.id] as? DanmakuDownloadState.AnimeSelected)
        val animeTitle = animeInfo?.anime?.title
        _activeDanmakuSourceId.value = source.id
        _danmakuDownloadState.value = DanmakuDownloadState.Downloading(source, animeTitle = animeTitle)
        danmakuLoadTask.launch(
            load = { downloadDanmaku(context, source, episode) },
            onSuccess = { (uri, list) ->
                publishDanmaku(uri, list, autoLoaded = false)
                _danmakuDownloadState.value = DanmakuDownloadState.Ready(uri.toString())
                _activeDanmakuSourceId.value = source.id
                notifier.success(context.getString(R.string.danmaku_loaded_toast, list.size))
                val updatedAnimeInfo = animeInfo?.copy(currentEpisode = episode)
                lastAnimeInfo = updatedAnimeInfo
                if (updatedAnimeInfo != null) {
                    danmakuResultCache[source.id] = updatedAnimeInfo
                }
                danmakuContext = animeInfo?.let {
                    DanmakuSelectionContext.Network(source, it.anime, episode, it.episodes)
                }
            },
            onFailure = { error ->
                val errorMsg = error.message ?: context.getString(R.string.danmaku_error_unknown)
                if (isRetry) {
                    // 重试下载依旧失败时，提示错误并退回上级（剧集列表 / 搜索结果），不重置到初始未搜索页
                    notifier.error(errorMsg)
                    restoreParentAfterError(sourceId = source.id, preferAnime = true, fallbackAnime = animeInfo)
                } else {
                    _danmakuDownloadState.value = DanmakuDownloadState.Error(
                        message = errorMsg,
                        source = source,
                        animeTitle = animeTitle,
                        failedEpisode = episode,
                        canNavigateBack = animeInfo != null || findSearchResultFor(source.id) != null,
                    )
                }
            },
        )
    }

    /**
     * 弹幕错误页点击「重试」：
     * - 下载失败 → 重新下载该剧集（再次失败则自动返回上级）
     * - 获取剧集失败 → 重新获取该动漫剧集（再次失败则自动返回搜索结果）
     * - 搜索失败 → 重新按原关键词搜索
     */
    fun retryDanmakuAction(context: Context) {
        val error = _danmakuDownloadState.value as? DanmakuDownloadState.Error ?: return
        val source = error.source ?: currentSource
        if (source != null) {
            currentSource = source
        }
        when {
            error.failedEpisode != null -> selectEpisode(context, error.failedEpisode!!, isRetry = true)
            error.failedAnime != null -> selectAnime(context, error.failedAnime!!, isRetry = true)
            !error.failedKeyword.isNullOrBlank() && source != null -> searchDanmaku(context, source, error.failedKeyword!!)
            else -> navigateDanmakuBack()
        }
    }

    private fun findSearchResultFor(sourceId: String?): DanmakuDownloadState.SearchResult? {
        sourceId?.let { danmakuSearchResultCache[it] }?.let { return it }
        val cachedResult = sourceId?.let { danmakuResultCache[it] } as? DanmakuDownloadState.SearchResult
        if (cachedResult != null) return cachedResult
        return lastSearchResults?.takeIf { sourceId == null || it.source?.id == sourceId }
    }

    private fun restoreParentAfterError(
        sourceId: String?,
        preferAnime: Boolean,
        fallbackAnime: DanmakuDownloadState.AnimeSelected? = null,
    ) {
        val animeState = if (preferAnime) {
            fallbackAnime
                ?: lastAnimeInfo?.takeIf { sourceId == null || it.source?.id == sourceId }
                ?: sourceId?.let { danmakuResultCache[it] as? DanmakuDownloadState.AnimeSelected }
        } else {
            null
        }
        val searchState = findSearchResultFor(sourceId)
        when {
            animeState != null -> {
                currentSource = animeState.source ?: currentSource
                _activeDanmakuSourceId.value = animeState.source?.id ?: sourceId
                _danmakuDownloadState.value = animeState
            }
            searchState != null -> {
                currentSource = searchState.source ?: currentSource
                _activeDanmakuSourceId.value = searchState.source?.id ?: sourceId
                _danmakuDownloadState.value = searchState
            }
            else -> {
                _danmakuDownloadState.value = DanmakuDownloadState.Idle
                _activeDanmakuSourceId.value = null
            }
        }
    }

    /**
     * 恢复到上次搜索状态（剧集列表）。
     */
    fun restoreLastSearchState() {
        lastAnimeInfo?.let {
            currentSource = it.source ?: currentSource
            _danmakuDownloadState.value = it
            _activeDanmakuSourceId.value = it.source?.id
        } ?: run {
            _danmakuDownloadState.value = DanmakuDownloadState.Idle
            _activeDanmakuSourceId.value = null
        }
    }

    fun resetDanmakuSearch() {
        danmakuSearchJob?.cancel()
        _danmakuDownloadState.value = DanmakuDownloadState.Idle
        currentSource = null
        lastAnimeInfo = null
        lastSearchResults = null
        cachedSearchKeyword = ""
        danmakuResultCache.clear()
        danmakuSearchResultCache.clear()
        _danmakuSourceResultCounts.value = emptyMap()
        _activeDanmakuSourceId.value = null
        danmakuContext = null
    }

    /**
     * 弹幕搜索弹窗内返回上一步：
     * - Error（下载失败）→ 回到剧集列表（或搜索结果）
     * - Error（获取剧集失败）→ 回到搜索结果
     * - AnimeSelected → 回到该源的搜索结果（优先取该源独立搜索缓存）
     * - SearchResult → 回到 Idle（缓存保留，切回该源仍可恢复结果）
     */
    fun navigateDanmakuBack() {
        danmakuSearchJob?.cancel()
        val current = _danmakuDownloadState.value
        when {
            current is DanmakuDownloadState.Error -> {
                val sourceId = current.source?.id ?: currentSource?.id
                restoreParentAfterError(
                    sourceId = sourceId,
                    preferAnime = current.failedEpisode != null,
                )
            }
            current is DanmakuDownloadState.AnimeSelected -> {
                val sourceId = current.source?.id ?: currentSource?.id
                val searchState = findSearchResultFor(sourceId)
                if (searchState != null) {
                    _danmakuDownloadState.value = searchState
                    _activeDanmakuSourceId.value = sourceId
                } else {
                    _danmakuDownloadState.value = DanmakuDownloadState.Idle
                }
            }
            current is DanmakuDownloadState.SearchResult -> {
                _danmakuDownloadState.value = DanmakuDownloadState.Idle
                lastSearchResults = null
            }
            else -> resetDanmakuSearch()
        }
    }

    /**
     * 切换弹幕源标签页：
     * - 关键词未变且有缓存 → 立即恢复该源的结果/剧集列表（不联网）
     * - 有关键词（无缓存或关键词已变） → 立即按当前关键词搜索该源
     * - 无关键词 → 选中该源并保持 Idle
     */
    fun selectDanmakuSource(context: Context, source: DanmakuSource) {
        danmakuSearchJob?.cancel()
        val keyword = _danmakuSearchKeyword.value.trim()
        val cached = if (keyword.isNotEmpty() && keyword == cachedSearchKeyword) {
            danmakuResultCache[source.id]
        } else {
            null
        }
        currentSource = source
        _activeDanmakuSourceId.value = source.id
        when {
            cached != null -> {
                when (cached) {
                    is DanmakuDownloadState.SearchResult -> lastSearchResults = cached
                    is DanmakuDownloadState.AnimeSelected -> lastAnimeInfo = cached
                    else -> {}
                }
                _danmakuDownloadState.value = cached
            }
            keyword.isNotEmpty() -> {
                searchDanmaku(context, source, keyword)
            }
            else -> {
                _danmakuDownloadState.value = DanmakuDownloadState.Idle
            }
        }
    }

    fun setDanmakuSearchViewMode(mode: DanmakuSearchViewMode) {
        _danmakuSearchViewMode.value = mode
    }

    fun setDanmakuLocalBrowserDir(path: String?) {
        _danmakuLocalBrowserDir.value = path
    }

    fun setDanmakuSearchKeyword(keyword: String) {
        if (keyword == _danmakuSearchKeyword.value) return
        _danmakuSearchKeyword.value = keyword
    }

    /**
     * 清空弹幕（切集时调用）。
     * 关闭显示，同时把下载状态回退到剧集列表（而非 "弹幕已加载"）。
     */
    fun clearDanmaku() {
        danmakuLoadTask.cancel()
        Log.d(TAG, "clearDanmaku: hiding danmaku (keeping list)")
        // 标记当前弹幕数据不匹配当前剧集（切集了）
        danmakuForCurrentEpisode.value = false
        // 回退到剧集列表界面，方便用户为新集选择弹幕
        lastAnimeInfo?.let {
            _danmakuDownloadState.value = it
            _activeDanmakuSourceId.value = it.source?.id
        }
        danmakuEnabled.value = false
    }

    /** 退出播放时调用，清除弹幕上下文防止 onMediaItemTransition 误触发弹幕加载 */
    fun onPlayerExit() {
        danmakuLoadTask.cancel()
        isExiting = true
        danmakuContext = null
        lastAutoMatchedMediaId = ""
        lastAutoMatchedTitle = ""
        currentMediaId = ""
        currentDirKey = ""
        playlistParentPath = ""
    }

    /** singleTask 复用 PlayerActivity 播放新视频时调用，恢复会话状态 */
    fun onNewPlaybackSession() {
        danmakuLoadTask.cancel()
        isExiting = false
        danmakuContext = null
        lastAutoMatchedMediaId = ""
        lastAutoMatchedTitle = ""
        currentMediaId = ""
        currentDirKey = ""
        playlistParentPath = ""
        userDisabledDanmakuInSession = false
        _danmakuList.value = null
        danmakuEnabled.value = false
        danmakuForCurrentEpisode.value = false
        _danmakuDownloadState.value = DanmakuDownloadState.Idle
        _activeDanmakuSourceId.value = null
        lastAnimeInfo = null
        lastSearchResults = null
        cachedSearchKeyword = ""
        danmakuSearchJob?.cancel()
        danmakuResultCache.clear()
        danmakuSearchResultCache.clear()
        _danmakuSourceResultCounts.value = emptyMap()
    }

    /**
     * 当当前播放的视频发生变化时调用（首次进入或任意切集/跳集）。
     *
     * 1. 若为相邻切集（|indexStep| == 1）且已有上下文，优先走快速相邻切集加载；
     * 2. 否则若开启了自动加载弹幕，启动 L0 -> L1 -> L2 -> L3 自动匹配流水线；
     * 3. 切集时若用户本会话已手动关闭弹幕显示，后台仍会准备好弹幕数据，但保持关闭状态。
     */
    fun onActiveMediaChanged(
        context: Context,
        mediaId: String,
        rawTitle: String,
        durationMs: Long,
        indexStep: Int,
        siblingTitles: List<String> = emptyList(),
    ) {
        if (isExiting || mediaId.isBlank()) return
        if (mediaId == lastAutoMatchedMediaId && danmakuForCurrentEpisode.value) return

        val isSameMedia = mediaId == lastAutoMatchedMediaId
        // 若同一视频上次触发时标题尚未补齐（为空），而现在拿到了真实标题，则放行重新自动匹配
        val titleJustArrived = isSameMedia && lastAutoMatchedTitle.isBlank() && rawTitle.isNotBlank()
        if (isSameMedia && !titleJustArrived) return

        lastAutoMatchedMediaId = mediaId
        lastAutoMatchedTitle = rawTitle
        currentMediaId = mediaId

        danmakuLoadTask.cancel()
        _danmakuList.value = null
        danmakuEnabled.value = false
        danmakuForCurrentEpisode.value = false

        // 1) 相邻切集快速通道（已有上下文时 0 搜索延迟）
        val ctx = danmakuContext
        if (ctx != null && kotlin.math.abs(indexStep) == 1) {
            val isForward = indexStep > 0
            when (ctx) {
                is DanmakuSelectionContext.LocalFile -> {
                    val currentIndex = ctx.allFiles.indexOf(ctx.currentFile)
                    val nextIndex = if (isForward) currentIndex + 1 else currentIndex - 1
                    if (nextIndex in ctx.allFiles.indices) {
                        val nextFile = ctx.allFiles[nextIndex]
                        danmakuContext = ctx.copy(currentFile = nextFile)
                        silentLoadLocalDanmaku(context, nextFile)
                        return
                    }
                }
                is DanmakuSelectionContext.Network -> {
                    val currentIndex = ctx.episodes.indexOf(ctx.currentEpisode)
                    val nextIndex = if (isForward) currentIndex + 1 else currentIndex - 1
                    if (nextIndex in ctx.episodes.indices) {
                        val nextEpisode = ctx.episodes[nextIndex]
                        danmakuContext = ctx.copy(currentEpisode = nextEpisode)
                        val updatedAnimeState = DanmakuDownloadState.AnimeSelected(
                            anime = ctx.anime,
                            episodes = ctx.episodes,
                            currentEpisode = nextEpisode,
                            source = ctx.source,
                        )
                        lastAnimeInfo = updatedAnimeState
                        danmakuResultCache[ctx.source.id] = updatedAnimeState
                        silentLoadNetworkDanmaku(context, ctx.source, ctx.anime, nextEpisode)
                        return
                    }
                }
            }
        }

        // 2) 未命中相邻快捷通道：若开启了自动搜索加载，启动自动匹配流水线
        val prefs = preferencesRepository.playerPreferences.value
        if (!prefs.autoLoadDanmaku) {
            clearDanmaku()
            return
        }

        launchAutoMatchDanmaku(
            context = context,
            mediaId = mediaId,
            rawTitle = rawTitle,
            durationMs = durationMs,
            prefs = prefs,
            siblingTitles = siblingTitles,
        )
    }

    private fun launchAutoMatchDanmaku(
        context: Context,
        mediaId: String,
        rawTitle: String,
        durationMs: Long,
        prefs: PlayerPreferences,
        siblingTitles: List<String> = emptyList(),
    ) {
        danmakuLoadTask.launch(
            load = {
                withContext(Dispatchers.IO) {
                    val video = mediaRepository.getVideoByUri(mediaId)
                    val localPath = video?.path?.takeIf { it.isNotBlank() }
                        ?: mediaId.takeIf { it.startsWith("file://") }?.let { Uri.parse(it).path }
                    val parentPath = resolveParentPathForTitle(mediaId, video?.parentPath, localPath)

                    val effectiveTitle = rawTitle
                        .ifBlank { video?.nameWithExtension.orEmpty() }
                        .ifBlank { runCatching { context.getFilenameFromUri(Uri.parse(mediaId)) }.getOrDefault("") }
                        .ifBlank { Uri.parse(mediaId).lastPathSegment.orEmpty() }
                    val durationSec = when {
                        durationMs > 0L -> durationMs / 1000L
                        video != null && video.duration > 0L -> video.duration / 1000L
                        else -> 0L
                    }
                    val parsedHint = VideoTitleParser.parse(
                        effectiveTitle,
                        VideoTitleParser.extractParentDirNames(parentPath),
                        siblingTitles,
                    )
                    // 首次进入时若 rawTitle 尚未由 MediaItemEnricher 补齐，且未能解析出有效剧名，
                    // 先静默等待 onMediaMetadataChanged / STATE_READY 补齐真实标题再匹配。
                    if (rawTitle.isBlank() && parsedHint.seriesTitle.isBlank()) {
                        return@withContext AutoLoadPayload.AwaitingTitle
                    }
                    val enabledSources = DanmakuSource.filterValid(prefs.danmakuSources).filter { it.enabled }
                    val primarySourceName = enabledSources
                        .firstOrNull { it.id == prefs.autoMatchPreferredSourceId }
                        ?.name
                        ?: enabledSources.firstOrNull()?.name.orEmpty()

                    var validatedNetworkPayload: AutoLoadPayload.Network? = null
                    val matchResult = danmakuAutoMatcher.autoMatch(
                        request = AutoMatchRequest(
                            mediaId = mediaId,
                            rawTitle = effectiveTitle,
                            localVideoPath = localPath,
                            parentPath = parentPath,
                            localDanmakuDir = prefs.localDanmakuPath,
                            durationSeconds = durationSec,
                            sources = prefs.danmakuSources,
                            preferredSourceId = prefs.autoMatchPreferredSourceId,
                            siblingTitles = siblingTitles,
                        ),
                        onSearchStarted = { source, keyword ->
                            notifier.info("正在用「${source.name}」搜索弹幕：$keyword…")
                        },
                        onValidateNetworkCandidate = { candidate ->
                            try {
                                val (uri, list) = downloadDanmaku(context, candidate.source, candidate.episode)
                                validatedNetworkPayload = AutoLoadPayload.Network(uri = uri, list = list, match = candidate)
                                true
                            } catch (e: Exception) {
                                Log.w(
                                    TAG,
                                    "Auto-match download failed on source=${candidate.source.id}",
                                    e,
                                )
                                false
                            }
                        },
                    ) ?: return@withContext AutoLoadPayload.NotFound(
                        parsedKeyword = parsedHint.seriesTitle,
                        enabledSourceCount = enabledSources.size,
                        primarySourceName = primarySourceName,
                    )

                    when (matchResult) {
                        is DanmakuAutoMatchResult.LocalFile -> {
                            val file = java.io.File(matchResult.filePath)
                            val uri = Uri.fromFile(file)
                            val list = DanmakuParser.loadFromUri(context, uri)
                                ?.takeIf { it.isNotEmpty() } ?: return@withContext AutoLoadPayload.NotFound(
                                parsedKeyword = parsedHint.seriesTitle,
                                enabledSourceCount = enabledSources.size,
                                primarySourceName = primarySourceName,
                            )
                            val selection = file.parentFile?.let { dir ->
                                DanmakuSelectionContext.LocalFile(
                                    dir = dir,
                                    currentFile = file,
                                    allFiles = dir.listFiles()
                                        ?.filter { it.extension.lowercase() in listOf("xml", "json", "bilibili") }
                                        ?.sortedByNaturalName() ?: emptyList(),
                                )
                            }
                            AutoLoadPayload.Local(uri = uri, list = list, file = file, selection = selection)
                        }
                        is DanmakuAutoMatchResult.Network -> {
                            validatedNetworkPayload ?: run {
                                val (uri, list) = downloadDanmaku(context, matchResult.source, matchResult.episode)
                                AutoLoadPayload.Network(uri = uri, list = list, match = matchResult)
                            }
                        }
                        is DanmakuAutoMatchResult.PartialSearch -> {
                            AutoLoadPayload.Partial(matchResult)
                        }
                    }
                }
            },
            onSuccess = { payload ->
                when (payload) {
                    null, AutoLoadPayload.AwaitingTitle -> {
                        Log.d(TAG, "Auto-match awaiting metadata title for mediaId=$mediaId")
                    }
                    is AutoLoadPayload.NotFound -> {
                        Log.d(
                            TAG,
                            "Auto-match missed: mediaId=$mediaId source='${payload.primarySourceName}' keyword='${payload.parsedKeyword}' enabledSources=${payload.enabledSourceCount}",
                        )
                        _danmakuDownloadState.value = DanmakuDownloadState.Idle
                        _activeDanmakuSourceId.value = null
                        lastAnimeInfo = null
                        lastSearchResults = null
                        danmakuContext = null
                        if (payload.parsedKeyword.isNotBlank()) {
                            _danmakuSearchKeyword.value = payload.parsedKeyword
                        }
                        val msg = when {
                            payload.enabledSourceCount == 0 -> "未启用任何弹幕源，无法自动匹配"
                            payload.primarySourceName.isNotBlank() && payload.parsedKeyword.isNotBlank() ->
                                "「${payload.primarySourceName}」未匹配到弹幕（${payload.parsedKeyword}）"
                            payload.parsedKeyword.isNotBlank() -> "未自动匹配到弹幕（${payload.parsedKeyword}）"
                            else -> "未自动匹配到合适弹幕"
                        }
                        notifier.info(msg)
                    }
                    is AutoLoadPayload.Partial -> {
                        val p = payload.partial
                        val searchState = DanmakuDownloadState.SearchResult(p.searchResults, p.source)
                        currentSource = p.source
                        _danmakuSearchKeyword.value = p.searchKeyword
                        cachedSearchKeyword = p.searchKeyword.trim()
                        lastSearchResults = searchState
                        lastAnimeInfo = null
                        danmakuSearchResultCache[p.source.id] = searchState
                        danmakuResultCache[p.source.id] = searchState
                        _danmakuSourceResultCounts.update { it + (p.source.id to p.searchResults.size) }
                        _activeDanmakuSourceId.value = p.source.id
                        _danmakuDownloadState.value = searchState
                        danmakuContext = null
                        notifier.info("「${p.source.name}」未自动定集，已保留搜索结果（${p.searchKeyword}）")
                    }
                    is AutoLoadPayload.Local -> {
                        publishDanmaku(payload.uri, payload.list, autoLoaded = true)
                        danmakuContext = payload.selection
                        notifier.success("已自动加载本地弹幕：${payload.file.name} (${payload.list.size}条)")
                    }
                    is AutoLoadPayload.Network -> {
                        val m = payload.match
                        publishDanmaku(payload.uri, payload.list, autoLoaded = true)
                        // 同步搜索面板状态：点开弹幕搜索按钮直接看到本次自动匹配的源和结果
                        currentSource = m.source
                        _danmakuSearchKeyword.value = m.searchKeyword
                        cachedSearchKeyword = m.searchKeyword.trim()
                        val searchList = m.searchResults.ifEmpty { listOf(m.anime) }
                        val searchState = DanmakuDownloadState.SearchResult(searchList, m.source)
                        val animeState = DanmakuDownloadState.AnimeSelected(
                            anime = m.anime,
                            episodes = m.episodes,
                            currentEpisode = m.episode,
                            source = m.source,
                        )
                        lastSearchResults = searchState
                        lastAnimeInfo = animeState
                        danmakuSearchResultCache[m.source.id] = searchState
                        danmakuResultCache[m.source.id] = animeState
                        _danmakuSourceResultCounts.update { it + (m.source.id to searchList.size) }
                        _activeDanmakuSourceId.value = m.source.id
                        _danmakuDownloadState.value = DanmakuDownloadState.Ready(payload.uri.toString())
                        danmakuContext = DanmakuSelectionContext.Network(
                            source = m.source,
                            anime = m.anime,
                            currentEpisode = m.episode,
                            episodes = m.episodes,
                        )
                        notifier.success("已自动加载弹幕：${m.anime.title} · ${m.episode.title} (${payload.list.size}条)")
                    }
                }
            },
            onFailure = { error ->
                Log.w(TAG, "Auto-match danmaku failed for mediaId=$mediaId", error)
                onAutomaticDanmakuFailure(error)
                notifier.error("自动加载弹幕失败")
            },
        )
    }

    private fun resolveParentPathForTitle(mediaId: String, dbParentPath: String?, localPath: String?): String? {
        if (!dbParentPath.isNullOrBlank()) return dbParentPath
        if (!localPath.isNullOrBlank()) return java.io.File(localPath).parent
        if (mediaId.startsWith("cloud:")) {
            val uri = Uri.parse(mediaId)
            return CloudUriScheme.getCloudFolder(uri)
        }
        return null
    }

    private fun computeMediaDirKey(mediaId: String, dbParentPath: String?): String {
        return when {
            mediaId.startsWith("content://") || mediaId.startsWith("file://") -> {
                val localParent = dbParentPath
                    ?: mediaId.substringAfter("file://").substringBeforeLast('/').takeIf { it.isNotEmpty() && it != mediaId }
                if (!localParent.isNullOrEmpty()) "local:$localParent" else ""
            }
            mediaId.startsWith("cloud:") -> {
                val uri = Uri.parse(mediaId)
                val folder = CloudUriScheme.getCloudFolder(uri)
                val provider = CloudUriScheme.getProvider(uri) ?: ""
                if (!folder.isNullOrEmpty()) {
                    "cloud:$provider/$folder"
                } else {
                    val cloudKey = mediaId.substringBeforeLast('/').takeIf { it.isNotEmpty() && it != mediaId }
                    if (!cloudKey.isNullOrEmpty()) "cloud:$cloudKey" else ""
                }
            }
            else -> {
                mediaId.substringBeforeLast('/').takeIf { it.isNotEmpty() && it != mediaId }
                    ?.let { "other:$it" } ?: ""
            }
        }
    }

    private sealed interface AutoLoadPayload {
        data object AwaitingTitle : AutoLoadPayload

        data class NotFound(
            val parsedKeyword: String,
            val enabledSourceCount: Int,
            val primarySourceName: String = "",
        ) : AutoLoadPayload

        data class Partial(
            val partial: DanmakuAutoMatchResult.PartialSearch,
        ) : AutoLoadPayload

        data class Local(
            val uri: Uri,
            val list: List<Danmaku>,
            val file: java.io.File,
            val selection: DanmakuSelectionContext.LocalFile?,
        ) : AutoLoadPayload

        data class Network(
            val uri: Uri,
            val list: List<Danmaku>,
            val match: DanmakuAutoMatchResult.Network,
        ) : AutoLoadPayload
    }

    /**
     * 切集时自动加载相邻弹幕。
     * indexStep = 新索引 - 旧索引。只在步数为 ±1（相邻切集）时自动加载，跳集时不加载。
     */
    fun onMediaItemTransition(indexStep: Int, context: Context) {
        if (isExiting) return
        danmakuLoadTask.cancel()
        // 先清空旧弹幕状态，防止异步加载窗口期旧数据残留到 DanmakuController
        _danmakuList.value = null
        danmakuEnabled.value = false
        danmakuForCurrentEpisode.value = false
        val ctx = danmakuContext ?: run {
            Log.d(TAG, "onMediaItemTransition: no danmaku context, clearing")
            clearDanmaku()
            return
        }
        Log.d(TAG, "onMediaItemTransition: indexStep=$indexStep, ctx=$ctx")

        // 跳集（步数绝对值 > 1）不自动加载弹幕
        if (kotlin.math.abs(indexStep) != 1) {
            Log.d(TAG, "onMediaItemTransition: skip auto-load (jumped $indexStep steps)")
            clearDanmaku()
            return
        }

        val isForward = indexStep > 0
        when (ctx) {
            is DanmakuSelectionContext.LocalFile -> {
                val currentIndex = ctx.allFiles.indexOf(ctx.currentFile)
                val nextIndex = if (isForward) currentIndex + 1 else currentIndex - 1
                if (nextIndex in ctx.allFiles.indices) {
                    val nextFile = ctx.allFiles[nextIndex]
                    danmakuContext = ctx.copy(currentFile = nextFile)
                    silentLoadLocalDanmaku(context, nextFile)
                } else {
                    Log.d(TAG, "onMediaItemTransition: local file index out of range ($nextIndex)")
                }
            }
            is DanmakuSelectionContext.Network -> {
                val currentIndex = ctx.episodes.indexOf(ctx.currentEpisode)
                val nextIndex = if (isForward) currentIndex + 1 else currentIndex - 1
                if (nextIndex in ctx.episodes.indices) {
                    val nextEpisode = ctx.episodes[nextIndex]
                    danmakuContext = ctx.copy(currentEpisode = nextEpisode)
                    silentLoadNetworkDanmaku(context, ctx.source, ctx.anime, nextEpisode)
                } else {
                    Log.d(TAG, "onMediaItemTransition: episode index out of range ($nextIndex)")
                }
            }
        }
    }

    /**
     * 静默加载本地弹幕文件（切集自动加载时调用）。
     * 不改变搜索 UI 状态，显示 Toast 提示。
     */
    private fun silentLoadLocalDanmaku(context: Context, file: java.io.File) {
        notifier.info(context.getString(R.string.danmaku_loading_toast, file.name))
        danmakuLoadTask.launch(
            load = {
                withContext(Dispatchers.IO) {
                    val uri = Uri.fromFile(file)
                    val list = DanmakuParser.loadFromUri(context, uri)
                    require(!list.isNullOrEmpty()) { "弹幕文件为空或无法解析" }
                    uri to list
                }
            },
            onSuccess = { (uri, list) ->
                publishDanmaku(uri, list, autoLoaded = true)
                notifier.success(context.getString(R.string.danmaku_loaded_count, list.size))
            },
            onFailure = { error -> onAutomaticDanmakuFailure(error) },
        )
    }

    /** 切集自动加载与手动选择共享任务，旧结果不能覆盖当前剧集。 */
    private fun silentLoadNetworkDanmaku(
        context: Context,
        source: DanmakuSource?,
        anime: AnimeMatch? = null,
        episode: EpisodeInfo,
    ) {
        if (source == null) return
        notifier.info(context.getString(R.string.danmaku_loading_toast, episode.title))
        danmakuLoadTask.launch(
            load = { downloadDanmaku(context, source, episode) },
            onSuccess = { (uri, list) ->
                publishDanmaku(uri, list, autoLoaded = true)
                _danmakuDownloadState.value = DanmakuDownloadState.Ready(uri.toString())
                _activeDanmakuSourceId.value = source.id
                notifier.success(context.getString(R.string.danmaku_loaded_count, list.size))
            },
            onFailure = { error -> onAutomaticDanmakuFailure(error) },
        )
    }

    private suspend fun downloadDanmaku(context: Context, source: DanmakuSource, episode: EpisodeInfo): Pair<Uri, List<Danmaku>> =
        withContext(Dispatchers.IO) {
            val uri = danmakuRepository.downloadAndCache(source, episode)
                ?: error(context.getString(R.string.danmaku_error_download_failed))
            val file = java.io.File(requireNotNull(uri.path))
            check(file.exists()) { context.getString(R.string.danmaku_error_cache_missing) }
            val list = file.inputStream().use { DanmakuParser.parseStream(it) }
            if (list.isEmpty()) {
                // 清理空或损坏缓存，避免重试时再次命中坏文件
                runCatching { file.delete() }
                error(context.getString(R.string.danmaku_error_parse_failed))
            }
            uri to list
        }

    private fun publishDanmaku(uri: Uri, list: List<Danmaku>, autoLoaded: Boolean = false) {
        _danmakuList.value = list
        _danmakuFileUri.value = uri
        if (autoLoaded) {
            // 自动加载时尊重用户本会话手动关闭弹幕的状态
            danmakuEnabled.value = !userDisabledDanmakuInSession
        } else {
            userDisabledDanmakuInSession = false
            danmakuEnabled.value = true
        }
        danmakuForCurrentEpisode.value = true
    }

    private fun onAutomaticDanmakuFailure(error: Exception) {
        Log.e(TAG, "自动加载弹幕失败", error)
        danmakuForCurrentEpisode.value = false
        danmakuEnabled.value = false
    }

    /**
     * 更新弹幕源列表（拖动排序后永久保存，同时让从左到右的顺序直接作为自动匹配优先顺序）。
     */
    fun updateDanmakuSources(sources: List<DanmakuSource>) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences {
                it.copy(
                    danmakuSources = sources,
                    autoMatchPreferredSourceId = null,
                )
            }
            danmakuSources.value = sources
        }
    }

    suspend fun getPlaylistFromUri(uri: Uri): List<Video> {
        return getSortedPlaylistUseCase.invoke(uri)
    }

    /**
     * 读取制定书籍的片头片尾跳过设置，返回 flow<Pair<片头秒数, 片尾秒数>>。
     */
    fun audioSkipSettings(bookPath: String) = preferencesRepository.applicationPreferences.map { prefs ->
        val entry = prefs.audiobookSkipSettings[bookPath]
        if (entry != null) {
            val parts = entry.split(",")
            val intro = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val outro = parts.getOrNull(1)?.toIntOrNull() ?: 0
            intro to outro
        } else {
            0 to 0
        }
    }

    fun updateVideoZoom(uri: String, zoom: Float) {
        viewModelScope.launch {
            mediaRepository.updateMediumZoom(uri, zoom)
        }
    }

    fun updateMediumIntroOutro(uri: String, introMs: Long, outroMs: Long) {
        viewModelScope.launch {
            mediaRepository.updateMediumIntroOutro(uri, introMs, outroMs)
        }
    }

    /** 当前播放列表的父目录路径，用作片头片尾持久化的 key */
    var playlistParentPath: String = ""

    /** 根据播放列表设置父目录路径（带来源前缀，确保本地/云端互不干扰） */
    suspend fun resolveParentDirFromPlaylist(playlist: List<String>) {
        if (playlist.isEmpty()) return
        val firstUri = playlist.first()
        playlistParentPath = when {
            firstUri.startsWith("content://") || firstUri.startsWith("file://") -> {
                val localPath = mediaRepository.getVideoByUri(firstUri)?.parentPath
                    ?: firstUri.substringAfter("file://").substringBeforeLast('/')
                if (localPath.isNotEmpty()) "local:$localPath" else ""
            }
            firstUri.startsWith("cloud:") -> {
                val uri = android.net.Uri.parse(firstUri)
                val folder = com.fluxplayer.app.core.common.CloudUriScheme.getCloudFolder(uri)
                val provider = com.fluxplayer.app.core.common.CloudUriScheme.getProvider(uri) ?: ""
                if (!folder.isNullOrEmpty()) {
                    "cloud:$provider/$folder"
                } else {
                    val cloudKey = firstUri.substringBeforeLast('/')
                    if (cloudKey.isNotEmpty() && cloudKey != firstUri) "cloud:$cloudKey" else ""
                }
            }
            else -> {
                val fallback = firstUri.substringBeforeLast('/')
                if (fallback.isNotEmpty() && fallback != firstUri) "other:$fallback" else ""
            }
        }
    }

    fun updatePlayerBrightness(value: Float) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences { it.copy(playerBrightness = value) }
        }
    }

    fun updateSpeedPresets(presets: List<Float>) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences { it.copy(speedPresets = presets) }
        }
    }

    fun updateDefaultPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            // 仅在用户主动选择倍速时更新全局设置，长按临时加速不经过此入口。
            preferencesRepository.updatePlayerPreferences { it.copy(defaultPlaybackSpeed = speed) }
        }
    }

    fun updateVideoContentScale(contentScale: VideoContentScale) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences { it.copy(playerVideoZoom = contentScale) }
        }
    }

    fun setLoopMode(loopMode: LoopMode) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences { it.copy(loopMode = loopMode) }
        }
    }

    fun onVideoZoomEvent(event: VideoZoomEvent) {
        when (event) {
            is VideoZoomEvent.ContentScaleChanged -> {
                updateVideoContentScale(event.contentScale)
            }
            is VideoZoomEvent.ZoomChanged -> {
                updateVideoZoom(event.mediaItem.mediaId, event.zoom)
            }
        }
    }

    fun onSubtitleOptionEvent(event: SubtitleOptionsEvent) {
        when (event) {
            is SubtitleOptionsEvent.DelayChanged -> {
                updateSubtitleDelay(event.mediaItem.mediaId, event.delay)
            }
            is SubtitleOptionsEvent.SpeedChanged -> {
                updateSubtitleSpeed(event.mediaItem.mediaId, event.speed)
            }
        }
    }

    fun updateDanmakuConfig(config: com.fluxplayer.app.core.model.DanmakuConfig) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences { it.copy(danmakuConfig = config) }
        }
    }

    /**
     * 刷新 123 云盘画质 URL（鉴权 token 可能过期）
     * 返回新的 QualityOption 列表，同时更新 VideoQualityCache
     */
    suspend fun refreshPan123QualityUrls(fileId: String, accountId: String = com.fluxplayer.app.core.common.CloudAccountIdentity.active("pan123")): List<QualityOption>? {
        val freshOptions = cloudUriResolver.refreshPan123QualityUrls(fileId, accountId) ?: return null
        return freshOptions.map { QualityOption(label = it.label, uri = android.net.Uri.parse(it.url)) }
    }

    private fun updateSubtitleDelay(uri: String, delay: Long) {
        viewModelScope.launch {
            mediaRepository.updateSubtitleDelay(uri, delay)
        }
    }

    private fun updateSubtitleSpeed(uri: String, speed: Float) {
        viewModelScope.launch {
            mediaRepository.updateSubtitleSpeed(uri, speed)
        }
    }
}

@Stable
data class PlayerUiState(
    val playerPreferences: PlayerPreferences? = null,
)

sealed interface PlayerEvent
