package com.fluxplayer.app.feature.tingshu

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.tingshu.JdrFolder
import com.fluxplayer.app.core.tingshu.ListeningBook
import com.fluxplayer.app.core.tingshu.ListeningErrors
import com.fluxplayer.app.core.tingshu.ListeningSource
import com.fluxplayer.app.core.tingshu.TingshuRepository
import com.fluxplayer.app.core.tingshu.WebLoginWarmUp
import com.github.eprendre.tingshu.utils.Book
import com.github.eprendre.tingshu.utils.CategoryMenu
import com.github.eprendre.tingshu.utils.ConfigItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 书源列表的排序方式。
 *
 * [DEFAULT] 完全沿用源返回的顺序——jar 源可以在自己的配置里排好序，
 * jdr 源按接口顺序返回，选中默认时不做任何二次排序。
 *
 * 维度对齐网盘网页版的排序菜单：名称 / 修改时间 / 大小，各给双向。
 */
enum class BookSortMode(val label: String) {
    DEFAULT("默认顺序"),
    NAME_ASC("名称 A-Z"),
    NAME_DESC("名称 Z-A"),
    NEWEST("最近更新"),
    OLDEST("最早更新"),
    LARGEST("大小 大→小"),
    SMALLEST("大小 小→大"),
}

/** 书源列表的展示样式。 */
enum class BookViewMode { GRID, LIST }

data class SourceBrowseState(
    val source: ListeningSource? = null,
    val menus: List<CategoryMenu> = emptyList(),
    val books: List<Book> = emptyList(),
    val folders: List<JdrFolder> = emptyList(),
    val shortcuts: List<JdrFolder> = emptyList(),
    val directoryId: String? = null,
    val browseNextPage: Int? = null,
    val detail: ListeningBook? = null,
    /** 播放确认弹窗预解析出的详情，就绪后可一键起播 */
    val pendingDetail: ListeningBook? = null,
    val pendingBook: Book? = null,
    val pendingBookUrl: String? = null,
    val pendingCoverRevision: Long = 0,
    val configMessage: String? = null,
    val title: String = "",
    val searchKeyword: String? = null,
    val page: Int = 0,
    val totalPages: Int = 0,
    val nextUrl: String = "",
    /** 当前分类的请求地址，下拉刷新时用它重新拉取 */
    val currentCategoryUrl: String = "",
    val loading: Boolean = false,
    val resolvingBook: Boolean = false,
    /** 下拉刷新中（列表保持显示，不闪空） */
    val refreshing: Boolean = false,
    /** 触底自动加载下一页中 */
    val loadingMore: Boolean = false,
    val error: String? = null,
    val configItems: List<ConfigItem>? = null,
    val configRevision: Int = 0,
    val webLoginAvailable: Boolean = false,
    val configReloadKeys: Set<String> = emptySet(),
    val loginButtonLabel: String = "打开网页登录",
    val canGoBack: Boolean = false,
    /** 待启动的书源 WebView 登录页，UI 侧消费后调SourceLoginActivity 并清空 */
    val pendingLogin: PendingLogin? = null,
    /** 列表排序方式（本地即时重排，网盘同时按所选规则重新请求） */
    val sortMode: BookSortMode = BookSortMode.DEFAULT,
    /** 网格 / 列表展示 */
    val viewMode: BookViewMode = BookViewMode.GRID,
)

/** 返回栈只保留页面内容，请求和弹窗状态不能随历史页面重新激活。 */
internal fun SourceBrowseState.forNavigation(): SourceBrowseState = copy(
    loading = false, resolvingBook = false, refreshing = false, loadingMore = false,
    error = null, pendingDetail = null, pendingBook = null, pendingBookUrl = null,
    pendingCoverRevision = 0, pendingLogin = null, configItems = null, configMessage = null,
)

/** 书源 WebView 登录所需的全部信息，由 SourceHost.loginInfo() 提供 */
data class PendingLogin(
    val sourceId: String,
    val sourceName: String,
    val url: String,
    val userAgent: String,
)

internal val ListeningSource.isCloudLibrary: Boolean
    get() = "browse" in capabilities || packageEntry in CLOUD_JAR_ENTRIES

/** 仅明确声明排序协议的源可以改写目录 ID，普通 browse 源保持原始契约。 */
internal val ListeningSource.supportsBrowseSort: Boolean
    get() = "browse-sort" in capabilities

private val SORT_DIRECTORY_PREFIX = Regex("^sort:(name|time|size):(asc|desc)~")

internal fun ListeningSource.sortedDirectory(mode: BookSortMode, directoryId: String?): String? {
    if (!supportsBrowseSort) return directoryId
    // 仅移除应用生成的排序前缀，真实目录中的分隔符必须原样保留。
    val realDirectory = directoryId.orEmpty().replaceFirst(SORT_DIRECTORY_PREFIX, "")
    val spec = when (mode) {
        BookSortMode.NAME_ASC -> "name:asc"
        BookSortMode.NAME_DESC -> "name:desc"
        BookSortMode.NEWEST -> "time:desc"
        BookSortMode.OLDEST -> "time:asc"
        BookSortMode.LARGEST -> "size:desc"
        BookSortMode.SMALLEST -> "size:asc"
        BookSortMode.DEFAULT -> return realDirectory.takeIf { it.isNotEmpty() }
    }
    return "sort:$spec~$realDirectory"
}

private val CLOUD_JAR_ENTRIES = setOf("sources_by_aliyun", "sources_by_aliyun_open", "sources_by_pan123", "sources_by_quark", "sources_by_cloud189", "sources_by_yun139")

/** 默认沿用源配置；明确选择时通过调用上下文传递，翻页与刷新使用同一规则。 */
internal fun BookSortMode.jarSortMode(): String? = when (this) {
    BookSortMode.DEFAULT -> null
    BookSortMode.NAME_ASC -> "名称 A-Z"
    BookSortMode.NAME_DESC -> "名称 Z-A"
    BookSortMode.NEWEST -> "最新优先"
    BookSortMode.OLDEST -> "最早更新"
    BookSortMode.LARGEST -> "大小 ↓"
    BookSortMode.SMALLEST -> "大小 ↑"
}

class TingshuViewModel(application: Application) : AndroidViewModel(application) {
    val repository = TingshuRepository.get(application)

    /** 排序按书源分别保存，网格/列表仍作为全局展示偏好。 */
    private val listPreferences = application.getSharedPreferences(PREF_SOURCE_LIST, Context.MODE_PRIVATE)

    private val mutableState = MutableStateFlow(freshState())
    val state = mutableState.asStateFlow()
    private val history = mutableListOf<SourceBrowseState>()
    private var loadJob: Job? = null
    private var retryAction: (suspend () -> Unit)? = null

    /**
     * 重建 state 时一律带上已保存的展示偏好。
     * 换源、重进、从设置页返回都会整块重建 state，不带上的话用户选的网格/排序会被重置。
     */
    private fun freshState(
        source: ListeningSource? = null,
        title: String = "",
        loading: Boolean = false,
    ): SourceBrowseState = SourceBrowseState(
        source = source,
        title = title,
        loading = loading,
        sortMode = storedSortMode(source?.id),
        viewMode = storedViewMode(),
    )

    private fun storedSortMode(sourceId: String?): BookSortMode =
        sourceId?.let { listPreferences.getString("$KEY_SORT_MODE.$it", null) }
            ?.let { name -> BookSortMode.values().firstOrNull { it.name == name } }
            ?: BookSortMode.DEFAULT

    private fun storedViewMode(): BookViewMode =
        listPreferences.getString(KEY_VIEW_MODE, null)
            ?.let { name -> BookViewMode.values().firstOrNull { it.name == name } }
            ?: BookViewMode.GRID

    fun importSource(uri: Uri) = operation { repository.importSource(uri) }

    fun enable(entry: String, enabled: Boolean) = operation { repository.setEnabled(entry, enabled) }

    fun remove(entry: String) = operation { repository.remove(entry) }

    fun open(source: ListeningSource) {
        history.clear()
        mutableState.value = freshState(source = source, title = source.name)
        operation {
            if ("browse" in source.capabilities) {
                // 声明排序协议的源携带已保存规则；普通浏览源保留原始目录契约。
                val mode = storedSortMode(source.id)
                val initialDirectory = source.sortedDirectory(mode, null)
                val page = repository.browseJdr(source.id, initialDirectory)
                mutableState.update { it.copy(books = page.books, folders = page.folders, shortcuts = page.shortcuts, directoryId = page.directoryId, browseNextPage = page.nextPage, page = 1) }
                return@operation
            }
            val menus = repository.menus(source.id).filter { it.tabs.isNotEmpty() }
            val tabs = menus.flatMap { it.tabs }
            // 直接加载第一个入口：只有一个入口的源不再多一层「浏览书籍」，
            // 多入口的源则把入口留成顶部分类条，同时立刻显示第一类的内容。
            if (tabs.isNotEmpty()) {
                val selected = tabs.first()
                val category = loadCategory(source, selected.url)
                mutableState.update {
                    it.copy(
                        books = category.list,
                        page = category.currentPage,
                        totalPages = category.totalPage,
                        nextUrl = category.nextUrl,
                        currentCategoryUrl = selected.url,
                        title = selected.title.ifBlank { source.name },
                        menus = if (tabs.size > 1) menus else emptyList(),
                    )
                }
            } else {
                mutableState.update { it.copy(menus = menus) }
            }
        }
    }

    fun browseDirectory(id: String, name: String, append: Boolean = false, shortcut: Boolean = false) {
        val source = state.value.source ?: return
        val previous = state.value
        val pageNumber = if (append) previous.browseNextPage ?: return else 1
        operation {
            val page = repository.browseJdr(source.id, source.sortedDirectory(state.value.sortMode, id), pageNumber)
            if (shortcut) history.clear() else if (!append) history.add(previous.forNavigation())
            mutableState.update {
                it.copy(
                    books = if (append) (it.books + page.books).distinctBy { book -> book.bookUrl } else page.books,
                    folders = if (append) (it.folders + page.folders).distinctBy { folder -> folder.id } else page.folders,
                    shortcuts = page.shortcuts,
                    searchKeyword = null,
                    totalPages = 0,
                    nextUrl = "",
                    directoryId = page.directoryId,
                    browseNextPage = page.nextPage,
                    page = pageNumber,
                    menus = emptyList(),
                    title = name,
                    canGoBack = history.isNotEmpty(),
                )
            }
        }
    }

    /**
     * 切换列表排序。
     *
     * 先在本地立即重排（不闪、不等待网络），再让源去服务端重拉一次——
     * 仅声明排序协议的源重新请求服务端，普通浏览源只排序已加载列表。
     */
    fun setSortMode(mode: BookSortMode) {
        val current = mutableState.value
        val source = current.source ?: return
        listPreferences.edit().putString("$KEY_SORT_MODE.${source.id}", mode.name).apply()
        mutableState.update { it.copy(sortMode = mode) }

        // 搜索结果是 search() 一次性拿回来的，没有 directoryId 通道可以带排序参数；
        // 这时候重新 browse 会把搜索结果换成目录列表，所以只做本地重排。
        if (current.searchKeyword != null) return
        if ("browse" !in source.capabilities) {
            if (source.packageEntry !in CLOUD_JAR_ENTRIES || current.currentCategoryUrl.isBlank()) return
            mutableState.update { it.copy(refreshing = true, error = null) }
            operation {
                val category = loadCategory(source, current.currentCategoryUrl)
                mutableState.update {
                    it.copy(books = category.list, page = category.currentPage, totalPages = category.totalPage, nextUrl = category.nextUrl)
                }
            }
            return
        }

        if (!source.supportsBrowseSort) return
        val directory = source.sortedDirectory(mode, current.directoryId)
        mutableState.update { it.copy(refreshing = true) }
        operation {
            val page = repository.browseJdr(source.id, directory, 1)
            mutableState.update {
                it.copy(
                    books = page.books,
                    folders = page.folders,
                    shortcuts = page.shortcuts,
                    directoryId = page.directoryId,
                    browseNextPage = page.nextPage,
                    page = 1,
                )
            }
        }
    }

    /** 网格 / 列表来回切；选择会记住。 */
    fun toggleViewMode() {
        val next = if (mutableState.value.viewMode == BookViewMode.GRID) BookViewMode.LIST else BookViewMode.GRID
        listPreferences.edit().putString(KEY_VIEW_MODE, next.name).apply()
        mutableState.update { it.copy(viewMode = next) }
    }

    private suspend fun loadCategory(source: ListeningSource, url: String) = repository.category(
        source.id,
        url,
        state.value.sortMode.jarSortMode().takeIf { source.packageEntry in CLOUD_JAR_ENTRIES },
    )

    fun category(url: String, title: String, append: Boolean = false) {
        val source = state.value.source ?: return
        val previous = state.value
        operation {
            val category = loadCategory(source, url)
            if (!append) history.add(previous.forNavigation())
            mutableState.update {
                it.copy(
                    books = if (append) (it.books + category.list).distinctBy { book -> book.bookUrl } else category.list,
                    menus = if (append) it.menus else emptyList(),
                    title = title,
                    page = category.currentPage,
                    totalPages = category.totalPage,
                    nextUrl = category.nextUrl,
                    // 翻页时 url 是 nextUrl，不能覆盖分类入口，否则下拉刷新和分类高亮都会跑到下一页。
                    currentCategoryUrl = if (append) it.currentCategoryUrl else url,
                    canGoBack = history.isNotEmpty(),
                )
            }
        }
    }

    /**
     * 顶部分类条切分类：保留分类条，不把这一次切换塞进返回栈。
     * 翻页/刷新仍复用 [category]，只是不经过「先回首页再点卡片」的中间层。
     */
    fun selectCategory(url: String, title: String) {
        val source = state.value.source ?: return
        if (state.value.currentCategoryUrl == url && state.value.books.isNotEmpty()) return
        operation {
            val category = loadCategory(source, url)
            mutableState.update {
                it.copy(
                    books = category.list,
                    folders = emptyList(),
                    title = title,
                    page = category.currentPage,
                    totalPages = category.totalPage,
                    nextUrl = category.nextUrl,
                    currentCategoryUrl = url,
                    searchKeyword = null,
                    canGoBack = history.isNotEmpty(),
                )
            }
        }
    }

    fun search(keyword: String, append: Boolean = false) {
        val query = keyword.trim().takeIf { it.isNotEmpty() } ?: return
        val previous = state.value
        val source = previous.source ?: return
        val page = if (append) previous.page + 1 else 1
        if (append) mutableState.update { it.copy(loadingMore = true) }
        operation {
            val (books, total) = repository.search(source.id, query, page)
            if (!append && previous.searchKeyword == null) history.add(previous.forNavigation())
            mutableState.update {
                it.copy(
                    books = if (append) (it.books + books).distinctBy { book -> book.bookUrl } else books,
                    folders = emptyList(), menus = emptyList(), directoryId = null, browseNextPage = null,
                    nextUrl = "", searchKeyword = query, page = page, totalPages = total,
                    title = "搜索：$query", canGoBack = history.isNotEmpty(),
                )
            }
        }
    }

    fun nextPage() {
        val state = state.value
        if (state.loading || state.loadingMore) return
        if (!hasMore(state)) return
        if (state.searchKeyword != null) {
            search(state.searchKeyword, true)
        } else if (state.directoryId != null && state.browseNextPage != null) {
            browseDirectory(state.directoryId, state.title, true)
        } else if (state.nextUrl.isNotBlank()) {
            category(state.nextUrl, state.title, true)
        }
    }

    /** 是否还有下一页：网盘看 browseNextPage，分类看 nextUrl。 */
    private fun hasMore(state: SourceBrowseState): Boolean =
        state.browseNextPage != null || state.nextUrl.isNotBlank() || (state.searchKeyword != null && state.page < state.totalPages)

    /** 供列表触底回调：返回是否真的发起了加载（已到末页或正在加载时为 false）。 */
    fun loadMoreIfNeeded(): Boolean {
        val state = state.value
        if (state.loading || state.loadingMore || state.error != null || state.pendingBookUrl != null || !hasMore(state)) return false
        nextPage()
        return true
    }

    /**
     * 下拉刷新：重载当前视图。
     * 书库首页 → 重新加载书源入口；分类子页 → 重新拉当前页（列表保持显示，不闪空）。
     */
    fun refresh() {
        val state = state.value
        val source = repository.sources.value.firstOrNull { it.id == state.source?.id } ?: state.source ?: return
        mutableState.update { it.copy(source = source) }
        if (state.refreshing) return
        mutableState.update { it.copy(refreshing = true, error = null) }
        if (state.searchKeyword != null) {
            search(state.searchKeyword)
            return
        }
        operation {
            if ("browse" in source.capabilities) {
                // 刷新与目录跳转共用排序协议，避免重新加载时丢失当前规则。
                val page = repository.browseJdr(source.id, source.sortedDirectory(state.sortMode, state.directoryId))
                mutableState.update { it.copy(books = page.books, folders = page.folders, shortcuts = page.shortcuts, directoryId = page.directoryId, browseNextPage = page.nextPage, page = 1) }
                return@operation
            }
            // 已经进过分类就刷新当前分类；还在入口层则重新加载第一个入口。
            var menus = state.menus
            var target = state.currentCategoryUrl
            if (target.isBlank()) {
                menus = repository.menus(source.id).filter { it.tabs.isNotEmpty() }
                target = menus.flatMap { it.tabs }.firstOrNull()?.url.orEmpty()
            }
            if (target.isBlank()) {
                mutableState.update { it.copy(menus = menus) }
                return@operation
            }
            val category = loadCategory(source, target)
            val tabTitle = menus.flatMap { it.tabs }.firstOrNull { it.url == target }?.title.orEmpty()
            mutableState.update {
                it.copy(
                    books = category.list,
                    page = category.currentPage,
                    totalPages = category.totalPage,
                    nextUrl = category.nextUrl,
                    currentCategoryUrl = target,
                    title = tabTitle.ifBlank { it.title },
                    menus = if (menus.flatMap { menu -> menu.tabs }.size > 1) menus else emptyList(),
                    canGoBack = history.isNotEmpty(),
                )
            }
        }
    }

    /** 进入书籍详情页（保留给测试与未来可能的"查看详情"入口；列表点击已改走 [resolveForPlayback]）。 */
    fun detail(book: Book) {
        val source = state.value.source ?: return
        operation {
            val detail = repository.detail(source.id, book)
            mutableState.update { it.copy(detail = detail) }
        }
    }

    /**
     * 解析书籍详情并直接交给播放页，跳过详情页。
     * 不写入 state.detail —— 否则列表页会短暂切到详情页再被播放页盖住。
     * 解析失败时错误落在 state.error，由列表页的错误条展示。
     * [onReady] 在 viewModelScope（主线程）回调，可安全启动 Activity。
     */
    fun resolveForPlayback(book: Book, onReady: (ListeningBook) -> Unit) {
        val source = state.value.source ?: return
        operation {
            val detail = repository.detail(source.id, book)
            onReady(detail)
        }
    }

    /**
     * 解析书籍详情用于填充播放确认弹窗（章节数等），不启动播放。
     * 先用持久化详情填充弹窗，再从书源更新目录；用户确认后才起播。
     */
    fun resolvePending(book: Book, refresh: Boolean = false) {
        val source = state.value.source ?: return
        val sameBook = state.value.pendingBookUrl == book.bookUrl
        mutableState.update {
            it.copy(
                pendingDetail = if (sameBook) it.pendingDetail else null,
                pendingBook = book,
                pendingBookUrl = book.bookUrl,
                pendingCoverRevision = if (refresh) System.nanoTime() else if (sameBook) it.pendingCoverRevision else 0,
            )
        }
        operation(resolvingBook = true) {
            if (!refresh) {
                repository.cachedBook(source.id, book.bookUrl)?.let { cached ->
                    mutableState.update { it.copy(pendingDetail = cached) }
                }
            }
            val detail = repository.detail(source.id, book, refreshMetadata = refresh)
            mutableState.update { current ->
                current.copy(
                    pendingDetail = detail,
                    books = current.books.map { listed ->
                        if (listed.bookUrl != detail.url) {
                            listed
                        } else {
                            Book(detail.coverUrl, detail.url, detail.title, listed.author, detail.intro).apply {
                                sourceId = source.id
                                jdrExtras = detail.jdrBookExtras
                            }
                        }
                    },
                )
            }
        }
    }

    fun consumePendingDetail() {
        if (state.value.pendingBookUrl != null) loadJob?.cancel()
        mutableState.update { it.copy(pendingDetail = null, pendingBook = null, pendingBookUrl = null, pendingCoverRevision = 0, resolvingBook = false, error = null) }
    }

    fun openSavedBook(key: String) = operation {
        history.clear()
        mutableState.value = freshState(loading = true)
        val book = repository.book(key)
        mutableState.update { it.copy(detail = book) }
    }

    /**
     * 最近收听书籍直达播放页：解析出详情后立即回调，跳过详情页。
     * 只置 loading 标记，不重建 state —— 避免把 source 清空导致后续操作失效。
     */
    fun playSavedBook(key: String, onReady: (ListeningBook) -> Unit) = operation {
        history.clear()
        mutableState.update { it.copy(loading = true, error = null) }
        val book = repository.book(key)
        onReady(book)
    }

    fun configure(source: ListeningSource) {
        mutableState.value = freshState(source = source)
        configure()
    }

    fun configure() {
        val source = state.value.source ?: return
        operation {
            val items = repository.config(source.id)
            val webLoginAvailable = repository.loginInfo(source.id) != null
            val configReloadKeys = repository.configReloadKeys(source.id)
            val loginButtonLabel = repository.loginButtonLabel(source.id)
            mutableState.update {
                it.copy(
                    configItems = items,
                    webLoginAvailable = webLoginAvailable,
                    configReloadKeys = configReloadKeys,
                    loginButtonLabel = loginButtonLabel,
                )
            }
        }
    }

    /** 保存配置；成功后再回调 [onSaved]（例如关闭面板），失败时面板留着并显示错误。 */
    fun saveConfig(values: Map<String, String>, onSaved: () -> Unit = {}) {
        val source = state.value.source ?: return
        operation {
            repository.saveConfig(source.id, values)
            mutableState.update { it.copy(configItems = null) }
            onSaved()
        }
    }

    /** 先保存当前表单，再切换配置分支，保留另一种登录方式的设置和凭证。 */
    fun reloadDynamicConfig(values: Map<String, String>) = operation {
        val source = state.value.source ?: return@operation
        repository.saveConfig(source.id, values)
        val items = repository.config(source.id)
        val webLoginAvailable = repository.loginInfo(source.id) != null
        val loginButtonLabel = repository.loginButtonLabel(source.id)
        mutableState.update {
            it.copy(
                configItems = items,
                configRevision = it.configRevision + 1,
                webLoginAvailable = webLoginAvailable,
                loginButtonLabel = loginButtonLabel,
                configMessage = "登录方式已切换，另一种方式的登录状态已保留",
            )
        }
    }

    fun configAction(action: () -> Unit, values: Map<String, String>) = operation {
        val source = state.value.source ?: return@operation
        repository.saveConfig(source.id, values)
        val message = repository.configAction(action)
        val items = repository.config(source.id)
        mutableState.update {
            it.copy(configItems = items, configRevision = it.configRevision + 1, configMessage = message)
        }
    }

    /**
     * 登录页返回后把配置项整份重读一遍。
     *
     * [completed] 为 true 表示用户点了「完成登录」（RESULT_OK）：先调书源的登录完成回调
     * （新版 JAR 实现 WebLoginCookieSource），让移动/夸克/天翼这类 Cookie 源当场抓取凭证，
     * 重读后输入框/登录态立即可见；旧版 JAR 没有回调，保持首次进源才抓取的旧行为。
     * 阿里云这类源走令牌回传（[completeWebLogin]），不经过这里。
     * 不再猜「是否已登录」——Cookie 存在不代表凭证可用，判断交给书源自己。
     */
    fun reloadConfigAfterLogin(completed: Boolean = false) = operation {
        val source = state.value.source ?: return@operation
        val feedback = if (completed) repository.finishCookieWebLogin(source.id) else null
        val items = repository.config(source.id)
        mutableState.update {
            it.copy(
                configItems = items,
                configRevision = it.configRevision + 1,
                configMessage = feedback ?: if (completed) "已从登录页返回，配置项已刷新" else "已返回书源配置",
            )
        }
    }

    fun completeWebLogin(sourceId: String, tokenJson: String) {
        if (state.value.source?.id != sourceId) return
        operation {
            // 书源可能拒收不完整的令牌（只发提示不抛异常），成功与否以书源实际状态为准，
            // 不再无条件显示「登录成功，授权已保存」。
            val feedback = repository.completeWebLogin(sourceId, tokenJson)
            val accepted = repository.isWebLoggedIn(sourceId)
            val items = repository.config(sourceId)
            mutableState.update {
                it.copy(
                    configItems = items,
                    configRevision = it.configRevision + 1,
                    configMessage = feedback ?: if (accepted) "登录成功，授权已保存" else "登录未成功：书源未接受返回的凭证，请重新登录",
                )
            }
        }
    }

    fun dismissConfig() = mutableState.update { it.copy(configItems = null, configMessage = null) }

    /**
     * 打开书源 WebView 登录页。
     *
     * 天翼/夸克/移动等网盘源实现了 ILogin，登录页地址由书源提供；登录成功后 Cookie
     * 由 WebView 写入系统 CookieManager，书源随后自行读取，无需在此校验结果。
     * JDR 源有各自的登录实现，不走这条路径。
     *
     * 登录信息写入 [TingshuUiState.pendingLogin]，由 UI 侧消费后启动登录页。
     */
    fun startWebLogin(source: ListeningSource, values: Map<String, String>? = null) {
        if (source.id.startsWith("jdr:")) return
        operation {
            // 先保存表单草稿，登录返回重读配置时才不会覆盖用户编辑。
            if (values != null) repository.saveConfig(source.id, values)
            val info = repository.loginInfo(source.id)
            if (info == null) {
                mutableState.update { it.copy(error = "该书源未提供 WebView 登录页") }
            } else {
                mutableState.update { it.copy(pendingLogin = PendingLogin(source.id, source.name, info.url, info.userAgent)) }
            }
        }
    }

    /**
     * 预热登录页：配置面板一打开就先把 WebView 提供者和登录页拉起来，
     * 等用户点「打开网页登录」时只剩渲染时间。失败不影响后续流程。
     */
    fun warmUpWebLogin(source: ListeningSource) {
        if (source.id.startsWith("jdr:")) return
        viewModelScope.launch {
            val info = repository.loginInfo(source.id) ?: return@launch
            WebLoginWarmUp.warm(getApplication(), info.url, info.userAgent)
        }
    }

    fun consumePendingLogin() = mutableState.update { it.copy(pendingLogin = null) }

    fun dismissError() = mutableState.update { it.copy(error = null) }

    fun retry() {
        retryAction?.let { operation(resolvingBook = state.value.pendingBookUrl != null, action = it) }
    }

    fun back() {
        loadJob?.cancel()
        when {
            state.value.detail != null -> mutableState.update { it.copy(detail = null, loading = false, error = null) }
            history.isNotEmpty() -> {
                val restored = history.removeAt(history.lastIndex).forNavigation()
                val sortMode = storedSortMode(restored.source?.id)
                mutableState.value = restored.copy(sortMode = sortMode, viewMode = storedViewMode())
                // 服务端排序变化后重新从第一页拉取，避免旧页与新规则的下一页混排。
                if (sortMode != restored.sortMode && restored.searchKeyword == null &&
                    (restored.source?.supportsBrowseSort == true || restored.source?.packageEntry in CLOUD_JAR_ENTRIES)
                ) {
                    refresh()
                }
            }
            else -> mutableState.value = freshState()
        }
    }

    private fun operation(resolvingBook: Boolean = false, action: suspend () -> Unit) {
        loadJob?.cancel()
        retryAction = action
        loadJob = viewModelScope.launch {
            mutableState.update { it.copy(loading = !resolvingBook, resolvingBook = resolvingBook, error = null) }
            try {
                action()
                mutableState.update { it.copy(loading = false, resolvingBook = false, loadingMore = false, refreshing = false) }
            } catch (error: Throwable) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                mutableState.update {
                    it.copy(
                        loading = false,
                        resolvingBook = false,
                        loadingMore = false,
                        refreshing = false,
                        error = ListeningErrors.describe(error, if (it.pendingBookUrl != null) "章节加载失败" else "书源操作失败"),
                    )
                }
            }
        }
    }

    private companion object {
        const val PREF_SOURCE_LIST = "tingshu_source_list"
        const val KEY_SORT_MODE = "sort_mode"
        const val KEY_VIEW_MODE = "view_mode"
    }
}
