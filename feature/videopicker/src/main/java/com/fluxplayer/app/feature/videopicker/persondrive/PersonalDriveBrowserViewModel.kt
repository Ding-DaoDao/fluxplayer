package com.fluxplayer.app.feature.videopicker.persondrive

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.common.CloudPlaylistCache
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.FluxNotificationDelegate
import com.fluxplayer.app.core.common.PickerUtils
import com.fluxplayer.app.core.data.cloud.CloudAccountScope
import com.fluxplayer.app.core.data.cloud.CloudAccountStore
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import com.fluxplayer.app.core.data.persondrive.*
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.security.CloudSessionFence
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.feature.videopicker.BaseCloudBrowserViewModel
import com.fluxplayer.app.feature.videopicker.downloadCloudSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class DriveFolder(val id: String, val name: String)
internal data class DriveBrowserState(
    val loggedIn: Boolean = false, val loading: Boolean = false, val loadingMore: Boolean = false,
    val error: String? = null, val files: List<WebDavResource> = emptyList(),
    val folders: List<DriveFolder> = emptyList(), val hasMore: Boolean = false, val sort: String = "name:asc",
)

/** 两家只复用交互和账号生命周期，各自的接口与分页仍由各自客户端处理。 */
abstract class PersonalDriveBrowserViewModel(
    application: Application,
    private val resolver: CloudUriResolver,
    history: PlaybackHistoryRepository,
    private val cloudDownloadRepository: CloudDownloadRepository,
    val provider: String,
    protected val client: PersonalDriveClient,
) : AndroidViewModel(application) {
    val providerName = if (provider == "pan115") "115 网盘" else "迅雷网盘"
    private val root = if (provider == "pan115") "0" else "root"
    private fun initial() = DriveBrowserState(folders = listOf(DriveFolder(root, "根目录")))
    private val mutableState = MutableStateFlow(initial())
    internal val state = mutableState.asStateFlow()
    val playbackHistory = history.getAllHistoryFlow()
    val notifier = FluxNotificationDelegate(viewModelScope)
    private var job: Job? = null
    private var playJob: Job? = null
    private var downloadJob: Job? = null
    private val _downloadProgress = MutableStateFlow<BaseCloudBrowserViewModel.DownloadProgressData?>(null)
    val downloadProgress: StateFlow<BaseCloudBrowserViewModel.DownloadProgressData?> = _downloadProgress.asStateFlow()
    private var generation = 0
    private var navigationVersion = 0
    private var cursor: String? = null
    private val cursors = mutableSetOf<String>()
    private val entries = linkedMapOf<String, DriveEntry>()

    init { reloadAccount() }
    private fun leaveDirectory() { navigationVersion++; playJob?.cancel() }
    fun reloadAccount() {
        job?.cancel(); generation++; leaveDirectory(); entries.clear(); cursors.clear(); cursor = null
        mutableState.value = initial()
        runCatching {
            val loginRequested = CloudAccountStore.consumeLogin(provider)
            if (!loginRequested && client.isConfigured()) {
                mutableState.update { it.copy(loggedIn = true) }; load()
            }
        }.onFailure { error -> mutableState.update { it.copy(error = error.message) } }
    }
    fun login(credentials: String): Boolean {
        if (mutableState.value.loading) return false
        val account = CloudAccountIdentity.active(provider)
        val version = ++generation
        mutableState.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                CloudAccountScope.withAccount(getApplication(), provider, account) { client.login(credentials) }
                if (version != generation || account != CloudAccountIdentity.active(provider)) return@launch
                mutableState.update { it.copy(loggedIn = true, loading = false) }; load()
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (version == generation) mutableState.update { it.copy(loading = false, error = error.message ?: "登录失败") }
            }
        }
        return true
    }
    fun logout() {
        job?.cancel(); generation++; leaveDirectory()
        CloudSessionFence.advance(provider)
        getApplication<Application>().cloudPreferences(provider).edit().clear().apply()
        CloudPlaylistCache.clearResolvedUrls(provider)
        entries.clear(); cursor = null; cursors.clear(); mutableState.value = initial()
    }
    internal fun open(folder: WebDavResource) {
        if (!folder.isDirectory) return
        leaveDirectory()
        mutableState.update { it.copy(folders = it.folders + DriveFolder(folder.path, folder.name)) }; load(clearFiles = true)
    }
    fun breadcrumb(index: Int) {
        if (index !in mutableState.value.folders.indices) return
        leaveDirectory(); mutableState.update { it.copy(folders = it.folders.take(index + 1)) }; load(clearFiles = true)
    }
    fun jumpToFolder(id: String, name: String) {
        leaveDirectory()
        mutableState.update { it.copy(folders = listOf(DriveFolder(root, "根目录")) +
            if (id in setOf("", root, "/")) emptyList() else listOf(DriveFolder(id, name.trimEnd('/').substringAfterLast('/').ifBlank { "目录" }))) }; load(clearFiles = true)
    }
    fun sort(key: String) { mutableState.update { it.copy(sort = key, files = sorted(it.files, key)) } }
    private fun sorted(files: List<WebDavResource>, key: String): List<WebDavResource> {
        val comparator = when (key.substringBefore(':')) {
            "size" -> compareBy<WebDavResource> { it.size }
            "time" -> compareBy<WebDavResource> { GuangyaProtocol.modifiedTime(it.lastModified) ?: 0 }
            else -> compareBy<WebDavResource> { it.name.lowercase() }
        }.let { if (key.endsWith(":desc")) it.reversed() else it }
        return files.sortedWith(compareByDescending<WebDavResource> { it.isDirectory }.then(comparator))
    }
    fun load(more: Boolean = false, clearFiles: Boolean = false) {
        val state = mutableState.value
        if (!state.loggedIn || more && (cursor == null || state.loading || state.loadingMore || state.error != null)) return
        job?.cancel()
        val version = ++generation
        val account = CloudAccountIdentity.active(provider)
        val parent = state.folders.last().id
        val requested = if (more) cursor!! else ""
        val keepExisting = more || !clearFiles
        mutableState.update {
            it.copy(
                loading = !more,
                loadingMore = more,
                error = null,
                files = if (keepExisting) it.files else emptyList(),
            )
        }
        job = viewModelScope.launch {
            try {
                val result = CloudAccountScope.withAccount(getApplication(), provider, account) { client.list(parent, requested) }
                if (version != generation || account != CloudAccountIdentity.active(provider)) return@launch
                if (!more) { entries.clear(); cursors.clear(); cursor = null }
                val incoming = result.entries.filter { it.file.path !in entries }
                check(result.entries.isEmpty() || incoming.isNotEmpty()) { "网盘目录分页重复，请刷新重试" }
                check(result.next == null || result.next != requested && result.next !in cursors) { "网盘分页游标重复，请刷新重试" }
                val parentLabel = mutableState.value.folders.joinToString("/") { it.name }
                result.entries.forEach { entry ->
                    entries[entry.file.path] = entry
                    CloudPlaylistCache.putFileMetadata(provider, entry.file.path, CloudPlaylistCache.FileMetadata(
                        entry.file.name, size = entry.file.size, pickCode = entry.pickCode,
                        parentPath = "$parent|$parentLabel"))
                }
                cursor = result.next
                result.next?.let(cursors::add)
                mutableState.update { it.copy(files = sorted(entries.values.map { row -> row.file }, it.sort), loading = false, loadingMore = false, hasMore = cursor != null) }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (version == generation) mutableState.update { it.copy(loading = false, loadingMore = false,
                    loggedIn = if (error is DriveLoginRequired) false else it.loggedIn, error = error.message ?: "目录加载失败") }
            }
        }
    }
    internal fun play(item: WebDavResource, callback: (List<Uri>, Uri, Boolean) -> Unit) {
        if (!item.isVideo && !item.isAudio) return
        val snapshot = mutableState.value
        if (item !in snapshot.files) return
        val version = navigationVersion
        val account = CloudAccountIdentity.active(provider)
        val media = snapshot.files.filter { if (item.isAudio) it.isAudio else it.isVideo }
        val selectedEntries = media.map { entries[it.path] ?: DriveEntry(it) }
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val result = CloudAccountScope.withAccount(getApplication(), provider, account) {
                    val folder = snapshot.folders.joinToString("/") { it.name }
                    val uris = selectedEntries.map { row ->
                        CloudUriScheme.buildCloudUri(provider, row.file.path, folder).buildUpon()
                            .appendQueryParameter("file_name", row.file.name).appendQueryParameter("size", row.file.size.toString())
                            .appendQueryParameter("parent_id", snapshot.folders.last().id).appendQueryParameter("parent_name", folder)
                            .appendQueryParameter("pick_code", row.pickCode).build()
                    }
                    val start = uris[media.indexOf(item)]
                    checkNotNull(resolver.resolve(start)) { "无法获取播放地址" }
                    uris to start
                }
                if (version == navigationVersion && account == CloudAccountIdentity.active(provider)) callback(result.first, result.second, item.isAudio)
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (version == navigationVersion && account == CloudAccountIdentity.active(provider)) {
                    if (error is DriveLoginRequired) {
                        job?.cancel()
                        generation++
                        mutableState.update { it.copy(loggedIn = false, loading = false, loadingMore = false, error = error.message) }
                    }
                    notifier.error(error.message ?: "播放失败")
                }
            }
        }
    }

    /** 选中后的批量操作复用当前客户端与登录态，避免第二份账号凭据。 */
    abstract fun features(): CloudProviderFeatures

    internal fun downloadCloudFiles(features: CloudProviderFeatures, files: List<CloudRemoteFile>) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch(CloudAccountIdentity.bindings.asContextElement(mapOf(features.provider to features.accountId))) {
            cloudDownloadRepository.downloadCloudSelection(
                appContext = getApplication(),
                features = features,
                files = files,
                headers = { url -> features.downloadHeadersFor(url) },
                onProgress = { name, fraction, downloaded, total, path ->
                    _downloadProgress.value = BaseCloudBrowserViewModel.DownloadProgressData(name, fraction, downloaded, total, path)
                },
                onFailure = { notifier.error(it) },
                onStart = { notifier.info(it) },
            )
        }
    }

    fun dismissDownloadProgress() {
        _downloadProgress.value = null
        downloadJob?.cancel()
    }

    fun openDownloadedFile(filePath: String) {
        val context = getApplication<Application>()
        val file = File(filePath)
        if (!file.exists()) {
            notifier.error("文件不存在")
            return
        }
        try {
            val uri = try {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            } catch (_: IllegalArgumentException) {
                Uri.fromFile(file)
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uri)
                type = PickerUtils.getMimeType(filePath)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "分享文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            Log.e("PersonalDriveVM", "打开文件失败", error)
            notifier.error("无法打开文件: ${error.message}")
        }
    }
}

@HiltViewModel
class Pan115BrowserViewModel @Inject constructor(
    application: Application,
    resolver: CloudUriResolver,
    history: PlaybackHistoryRepository,
    cloudDownloadRepository: CloudDownloadRepository,
) : PersonalDriveBrowserViewModel(application, resolver, history, cloudDownloadRepository, "pan115", Pan115ApiClient(application)) {
    override fun features(): CloudProviderFeatures = CloudProviderFeatures.from(client as Pan115ApiClient)
}

@HiltViewModel
class XunleiBrowserViewModel @Inject constructor(
    application: Application,
    resolver: CloudUriResolver,
    history: PlaybackHistoryRepository,
    cloudDownloadRepository: CloudDownloadRepository,
) : PersonalDriveBrowserViewModel(application, resolver, history, cloudDownloadRepository, "xunlei", XunleiApiClient(application)) {
    override fun features(): CloudProviderFeatures = CloudProviderFeatures.from(client as XunleiApiClient)
}
