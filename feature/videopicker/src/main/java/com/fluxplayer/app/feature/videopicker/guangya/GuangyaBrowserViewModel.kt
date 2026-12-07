package com.fluxplayer.app.feature.videopicker.guangya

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
import com.fluxplayer.app.core.data.guangya.GuangyaApiClient
import com.fluxplayer.app.core.data.guangya.GuangyaLoginRequired
import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import com.fluxplayer.app.core.data.guangya.GuangyaSmsChallenge
import com.fluxplayer.app.core.data.guangya.GuangyaSmsSendResult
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

internal data class GuangyaFolder(val id: String, val name: String)
internal data class GuangyaBrowserState(
    val loggedIn: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val files: List<WebDavResource> = emptyList(),
    val folders: List<GuangyaFolder> = listOf(GuangyaFolder("root", "根目录")),
    val hasMore: Boolean = false,
    val sort: String = "name:asc",
    val smsSending: Boolean = false,
    val smsChallenge: GuangyaSmsChallenge? = null,
    val smsInfo: String? = null,
    val smsCaptchaRequired: Boolean = false,
)

@HiltViewModel
class GuangyaBrowserViewModel @Inject constructor(
    application: Application,
    private val resolver: CloudUriResolver,
    history: PlaybackHistoryRepository,
    private val cloudDownloadRepository: CloudDownloadRepository,
) : AndroidViewModel(application) {
    private val provider = "guangya"
    internal val api = GuangyaApiClient(application)
    private val mutableState = MutableStateFlow(GuangyaBrowserState())
    internal val state = mutableState.asStateFlow()
    val playbackHistory = history.getAllHistoryFlow()
    val notifier = FluxNotificationDelegate(viewModelScope)
    private var job: Job? = null
    private var downloadJob: Job? = null
    private val _downloadProgress = MutableStateFlow<BaseCloudBrowserViewModel.DownloadProgressData?>(null)
    val downloadProgress: StateFlow<BaseCloudBrowserViewModel.DownloadProgressData?> = _downloadProgress.asStateFlow()
    private var generation = 0
    private var page = 0

    init { reloadAccount() }

    fun reloadAccount() {
        job?.cancel()
        generation++
        mutableState.value = GuangyaBrowserState()
        runCatching {
            val newLogin = CloudAccountStore.consumeLogin(provider)
            if (!newLogin && api.isConfigured()) {
                mutableState.update { it.copy(loggedIn = true) }
                load()
            }
        }.onFailure { mutableState.update { state -> state.copy(error = it.message) } }
    }

    fun login(credentials: String): Boolean {
        if (mutableState.value.loading) return false
        val account = CloudAccountIdentity.active(provider)
        val version = ++generation
        mutableState.update { it.copy(loading = true, error = null, smsInfo = null, smsCaptchaRequired = false) }
        job = viewModelScope.launch {
            try {
                CloudAccountScope.withAccount(getApplication(), provider, account) { api.login(credentials) }
                if (version != generation || account != CloudAccountIdentity.active(provider)) return@launch
                mutableState.update { it.copy(loggedIn = true, loading = false, smsChallenge = null, smsInfo = null, smsCaptchaRequired = false) }
                load()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (version == generation) mutableState.update { it.copy(loading = false, error = error.message ?: "光鸭登录失败") }
            }
        }
        return true
    }

    fun sendSmsCode(phoneNumber: String) {
        if (mutableState.value.loading || mutableState.value.smsSending) return
        val account = CloudAccountIdentity.active(provider)
        val version = ++generation
        mutableState.update { it.copy(smsSending = true, error = null, smsInfo = null, smsCaptchaRequired = false) }
        job = viewModelScope.launch {
            try {
                val result = CloudAccountScope.withAccount(getApplication(), provider, account) {
                    api.sendSmsCode(phoneNumber)
                }
                if (version != generation || account != CloudAccountIdentity.active(provider)) return@launch
                when (result) {
                    is GuangyaSmsSendResult.Sent -> mutableState.update {
                        it.copy(
                            smsSending = false,
                            smsChallenge = result.challenge,
                            smsInfo = "验证码已发送至 ${result.challenge.phoneNumber}",
                            smsCaptchaRequired = false,
                        )
                    }
                    is GuangyaSmsSendResult.CaptchaRequired -> mutableState.update {
                        it.copy(
                            smsSending = false,
                            smsCaptchaRequired = true,
                            error = "当前手机号触发了安全人机验证，请点击下方「使用官网网页登录」完成验证",
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (version == generation) {
                    mutableState.update { it.copy(smsSending = false, error = error.message ?: "发送短信验证码失败") }
                }
            }
        }
    }

    fun loginWithSmsCode(code: String) {
        val challenge = mutableState.value.smsChallenge
        if (challenge == null) {
            mutableState.update { it.copy(error = "请先获取短信验证码") }
            return
        }
        if (mutableState.value.loading || mutableState.value.smsSending) return
        val account = CloudAccountIdentity.active(provider)
        val version = ++generation
        mutableState.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                CloudAccountScope.withAccount(getApplication(), provider, account) {
                    api.signInWithSms(challenge, code)
                }
                if (version != generation || account != CloudAccountIdentity.active(provider)) return@launch
                mutableState.update { it.copy(loggedIn = true, loading = false, smsChallenge = null, smsInfo = null, smsCaptchaRequired = false) }
                load()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (version == generation) {
                    mutableState.update { it.copy(loading = false, error = error.message ?: "光鸭短信登录失败") }
                }
            }
        }
    }

    fun logout() {
        job?.cancel()
        generation++
        CloudSessionFence.advance(provider)
        getApplication<Application>().cloudPreferences(provider).edit().clear().apply()
        CloudPlaylistCache.clearResolvedUrls(provider)
        mutableState.value = GuangyaBrowserState()
    }

    internal fun open(folder: WebDavResource) {
        if (!folder.isDirectory) return
        mutableState.update { it.copy(folders = it.folders + GuangyaFolder(folder.path, folder.name)) }
        load(clearFiles = true)
    }

    fun breadcrumb(index: Int) {
        if (index !in mutableState.value.folders.indices) return
        mutableState.update { it.copy(folders = it.folders.take(index + 1)) }
        load(clearFiles = true)
    }

    fun jumpToFolder(id: String, name: String) {
        mutableState.update { it.copy(folders = listOf(GuangyaFolder("root", "根目录")) +
            if (id in setOf("root", "", "/")) emptyList() else listOf(GuangyaFolder(id, name.trimEnd('/').substringAfterLast('/').ifBlank { "目录" }))) }
        load(clearFiles = true)
    }

    fun sort(key: String) {
        mutableState.update { it.copy(sort = key, files = sorted(it.files, key)) }
    }

    private fun sorted(files: List<WebDavResource>, key: String): List<WebDavResource> {
        val comparator = when (key.substringBefore(':')) {
            "size" -> compareBy<WebDavResource> { it.size }
            "time" -> compareBy<WebDavResource> { GuangyaProtocol.modifiedTime(it.lastModified) ?: 0L }
            else -> compareBy<WebDavResource> { it.name.lowercase() }
        }.let { if (key.endsWith(":desc")) it.reversed() else it }
        return files.sortedWith(compareByDescending<WebDavResource> { it.isDirectory }.then(comparator))
    }

    fun load(more: Boolean = false, clearFiles: Boolean = false) {
        val state = mutableState.value
        if (!state.loggedIn || more && (!state.hasMore || state.loading || state.loadingMore)) return
        job?.cancel()
        val version = ++generation
        val account = CloudAccountIdentity.active(provider)
        val parent = state.folders.last().id
        val requestedPage = if (more) page + 1 else 0
        val keepExisting = more || !clearFiles
        mutableState.update {
            it.copy(
                loading = !more,
                loadingMore = more,
                error = null,
                files = if (keepExisting) it.files else emptyList(),
                hasMore = if (more) it.hasMore else false,
            )
        }
        job = viewModelScope.launch {
            try {
                val result = CloudAccountScope.withAccount(getApplication(), provider, account) { api.list(parent, requestedPage) }
                if (version != generation || account != CloudAccountIdentity.active(provider)) return@launch
                val old = if (more) mutableState.value.files else emptyList()
                val merged = GuangyaProtocol.appendPage(old, result)
                val files = merged.files
                val parentLabel = mutableState.value.folders.joinToString("/") { it.name }
                files.forEach {
                    CloudPlaylistCache.putFileMetadata(provider, it.path,
                        CloudPlaylistCache.FileMetadata(it.name, size = it.size, parentPath = GuangyaProtocol.historyParent(parent, parentLabel)))
                }
                page = requestedPage
                mutableState.update { it.copy(files = sorted(files, it.sort), loading = false, loadingMore = false, hasMore = merged.hasMore) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (version != generation) return@launch
                mutableState.update { it.copy(loading = false, loadingMore = false,
                    loggedIn = if (error is GuangyaLoginRequired) false else it.loggedIn,
                    error = error.message ?: "光鸭目录加载失败") }
            }
        }
    }

    internal fun play(item: WebDavResource, callback: (List<Uri>, Uri, Boolean) -> Unit) {
        if (!item.isVideo && !item.isAudio) return
        val snapshot = mutableState.value
        val version = generation
        val account = CloudAccountIdentity.active(provider)
        viewModelScope.launch {
            try {
                val playlist = CloudAccountScope.withAccount(getApplication(), provider, account) {
                    val folder = snapshot.folders.joinToString("/") { it.name }
                    val files = snapshot.files.filter { if (item.isAudio) it.isAudio else it.isVideo }
                    val uris = files.map { file ->
                        CloudUriScheme.buildCloudUri(provider, file.path, folder).buildUpon()
                            .appendQueryParameter("file_name", file.name)
                            .appendQueryParameter("parent_id", snapshot.folders.last().id)
                            .appendQueryParameter("parent_name", folder)
                            .appendQueryParameter("size", file.size.toString())
                            .build()
                    }
                    val start = uris[files.indexOf(item)]
                    checkNotNull(resolver.resolve(start)) { "无法获取光鸭播放地址" }
                    uris to start
                }
                if (generation == version && account == CloudAccountIdentity.active(provider)) callback(playlist.first, playlist.second, item.isAudio)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation == version) notifier.error(error.message ?: "光鸭播放失败")
            }
        }
    }

    internal fun features(): CloudProviderFeatures = CloudProviderFeatures.from(api)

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
            Log.e("GuangyaBrowserVM", "打开文件失败", error)
            notifier.error("无法打开文件: ${error.message}")
        }
    }
}
