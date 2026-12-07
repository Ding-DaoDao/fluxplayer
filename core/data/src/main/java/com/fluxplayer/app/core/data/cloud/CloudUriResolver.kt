package com.fluxplayer.app.core.data.cloud

import android.content.Context
import android.net.Uri
import android.util.Log
import com.fluxplayer.app.core.common.CloudPlayHeaders
import com.fluxplayer.app.core.common.CloudPlaylistCache
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.Pan123FallbackCache
import com.fluxplayer.app.core.common.VideoQualityCache
import com.fluxplayer.app.core.common.sanitizeUrl
import com.fluxplayer.app.core.data.aliyun.AliyunApiClient
import com.fluxplayer.app.core.data.aliyun.AliyunAuthProvider
import com.fluxplayer.app.core.data.cloud189.C189ApiClient
import com.fluxplayer.app.core.data.cloud189.C189AuthProvider
import com.fluxplayer.app.core.data.guangya.GuangyaApiClient
import com.fluxplayer.app.core.data.pan123.PAN123_REFERER
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.pan123.Pan123AuthProvider
import com.fluxplayer.app.core.data.persondrive.Pan115ApiClient
import com.fluxplayer.app.core.data.persondrive.XunleiApiClient
import com.fluxplayer.app.core.data.quark.QuarkApiClient
import com.fluxplayer.app.core.data.quark.quarkPlaybackAuth
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.yun139.Yun139ApiClient
import com.fluxplayer.app.core.data.yun139.Yun139AuthProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Singleton
class CloudUriResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val videoQualityCache: VideoQualityCache,
) {
    companion object {
        private const val TAG = "CloudUriResolver"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 播放上下文独立选择，不清除其他网盘仍在使用的登录凭据。 */
    private fun selectPlaybackProvider(provider: String) {
        CloudPlayHeaders.activeProvider = provider
    }

    /**
     * 夸克和 UC 各有一份播放鉴权（[QuarkAuthProvider] / [UcAuthProvider]），
     * 开始播放前只写本次播放那一家，另一家不受影响。
     */
    private fun useQuarkAuthProviderFor(client: QuarkApiClient, cookie: String, provider: String) {
        val headers = client.featureHeaders()
        // 夸克与 UC 各自一份鉴权状态，这里只写本次播放那一家
        val auth = quarkPlaybackAuth(provider)
        auth.isActive = true
        auth.cookie = cookie
        headers["User-Agent"]?.let { auth.userAgent = it }
        auth.referer = headers["referer"]
            ?: if (provider == "uc") "https://drive.uc.cn/" else "https://drive.quark.cn/"
    }

    suspend fun resolve(uri: Uri): Uri? {
        if (!CloudUriScheme.isCloudUri(uri)) return null
        val provider = CloudUriScheme.getProvider(uri) ?: return null
        if (provider !in CloudAccountStore.providers) return null
        val account = uri.getQueryParameter("account") ?: "legacy"
        return CloudAccountScope.withAccount(context, provider, account) { resolveOwned(uri) }
    }

    private suspend fun resolveOwned(uri: Uri): Uri? {
        val provider = checkNotNull(CloudUriScheme.getProvider(uri))
        val fileId = CloudUriScheme.getFileId(uri) ?: return null
        if (provider in setOf("guangya", "pan115", "xunlei") && CloudPlaylistCache.getFileMetadata(provider, fileId) == null) {
            val name = uri.getQueryParameter("file_name")
            val parent = uri.getQueryParameter("parent_id")
            if (!name.isNullOrBlank() && parent != null) {
                // 重启后仍能从持久化播放 URI 恢复标题和返回目录信息。
                CloudPlaylistCache.putFileMetadata(provider, fileId, CloudPlaylistCache.FileMetadata(
                    fileName = name,
                    size = uri.getQueryParameter("size")?.toLongOrNull(),
                    pickCode = uri.getQueryParameter("pick_code"),
                    parentPath = com.fluxplayer.app.core.data.guangya.GuangyaProtocol.historyParent(parent, uri.getQueryParameter("parent_name").orEmpty()),
                ))
            }
        }
        val prefs = context.cloudPreferences(provider)
        when (provider) {
            "cloud189" -> C189AuthProvider.initialize(context)
            "alipan" -> {
                AliyunAuthProvider.authorization = prefs.getSecret(provider, "authorization").orEmpty()
                AliyunAuthProvider.isActive = AliyunAuthProvider.authorization.isNotBlank()
            }
            "yun139" -> {
                Yun139ApiClient().apply {
                    configureSession(context)
                    setToken(prefs.getSecret(provider, "authorization").orEmpty(), prefs.getSecret(provider, "phoneNumber").orEmpty(), prefs.getSecret(provider, "userDomainId").orEmpty())
                }
                Yun139AuthProvider.cookie = prefs.getSecret(provider, "cookies").orEmpty()
            }
        }
        selectPlaybackProvider(provider)

        if (uri.getQueryParameter("space") != null || uri.getQueryParameter("extra_parent") != null) {
            val features = extraFeatures(provider) ?: return null
            val spaceId = uri.getQueryParameter("space")
            val cacheProvider = if (spaceId == null) provider else "$provider:space:$spaceId"
            val url = CloudPlaylistCache.getResolvedUrl(cacheProvider, fileId) ?: if (spaceId != null) {
                features.resolveSpaceFile(
                    CloudSpace(spaceId, uri.getQueryParameter("space_name").orEmpty()),
                    CloudRemoteFile(
                        fileId,
                        uri.getQueryParameter("file_name").orEmpty(),
                        false,
                        token = uri.getQueryParameter("space_path").orEmpty(),
                        parentId = uri.getQueryParameter("space_parent").orEmpty(),
                    ),
                )
            } else {
                features.resolvePersonalFile(fileId, uri.getQueryParameter("extra_parent").orEmpty())
            }
            CloudPlaylistCache.putResolvedUrl(cacheProvider, fileId, url)
            val host = Uri.parse(url).host.orEmpty()
            if (!CloudPlayHeaders.isExplicitlyAnonymous(host)) CloudPlayHeaders.registerFor(provider, host, features.downloadHeadersFor(url))
            return Uri.parse(url)
        }

        // Check cache first
        val cachedUrl = CloudPlaylistCache.getResolvedUrl(provider, fileId)
        if (cachedUrl != null) {
            // 缓存命中但画质选项缺失时，异步补缓存（不阻塞本次播放）
            // 场景：首次播放时 getVideoPlayInfo 失败走了下载兜底，
            // CloudPlaylistCache 存了兜底 URL，15min 内 resolvePan123 不会再被调用
            if (provider == "pan123" && !videoQualityCache.hasQualityOptions(provider, fileId)) {
                Log.d(TAG, "resolve: CloudPlaylistCache hit but quality options missing for $fileId, backfilling...")
                scope.launch {
                    try {
                        CloudAccountScope.withAccount(context, provider, uri.getQueryParameter("account") ?: "legacy") { resolveUrl(provider, fileId) }
                        Log.d(TAG, "resolve: quality options backfilled for $fileId")
                    } catch (e: Exception) {
                        Log.w(TAG, "resolve: backfill quality options failed for $fileId: ${e.message}")
                    }
                }
            }
            return Uri.parse(cachedUrl)
        }

        val resolvedUrl = resolveUrl(provider, fileId) ?: return null
        CloudPlaylistCache.putResolvedUrl(provider, fileId, resolvedUrl)
        return Uri.parse(resolvedUrl)
    }

    private fun extraFeatures(provider: String): CloudProviderFeatures? {
        val prefs = context.cloudPreferences(provider, Context.MODE_PRIVATE)
        return when (provider) {
            "alipan" -> {
                val auth = prefs.getSecret(provider, "authorization").orEmpty()
                if (auth.isBlank()) return null
                CloudProviderFeatures.from(
                    AliyunApiClient().apply {
                        configureSession(context)
                        authorization = auth
                        driveId = prefs.getString("drive_id", "").orEmpty()
                        prefs.getSecret(provider, "device_id")?.let { setDeviceId(it) }
                        prefs.getSecret(provider, "signature")?.let { setSignature(it) }
                    },
                )
            }
            "pan123" -> {
                val token = prefs.getSecret(provider, "token").orEmpty()
                if (token.isBlank()) return null
                CloudProviderFeatures.from(
                    Pan123ApiClient().apply {
                        configureSession(context)
                        setToken("Bearer ${token.removePrefix("Bearer ")}")
                    },
                )
            }
            "quark", "uc" -> {
                val cookie = prefs.getSecret(provider, "cookie").orEmpty()
                if (cookie.isBlank()) return null
                CloudProviderFeatures.from(
                    QuarkApiClient(provider = provider).apply {
                        configureSession(context)
                        setCookie(cookie)
                    },
                    provider,
                )
            }
            "yun139" -> {
                val token = prefs.getSecret(provider, "authorization").orEmpty()
                if (token.isBlank()) return null
                CloudProviderFeatures.from(
                    Yun139ApiClient().apply {
                        configureSession(context)
                        setToken(token, prefs.getSecret(provider, "phoneNumber").orEmpty(), prefs.getSecret(provider, "userDomainId").orEmpty())
                        Yun139AuthProvider.cookie = prefs.getSecret(provider, "cookies").orEmpty()
                    },
                )
            }
            "cloud189" -> {
                C189AuthProvider.restoreSavedSession()
                if (!C189AuthProvider.hasValidSession()) return null
                CloudProviderFeatures.from(C189ApiClient())
            }
            "pan115" -> {
                val client = Pan115ApiClient(context)
                if (!client.isConfigured()) return null
                CloudProviderFeatures.from(client)
            }
            "xunlei" -> {
                val client = XunleiApiClient(context)
                if (!client.isConfigured()) return null
                CloudProviderFeatures.from(client)
            }
            "guangya" -> {
                val client = GuangyaApiClient(context)
                if (!client.isConfigured()) return null
                CloudProviderFeatures.from(client)
            }
            else -> null
        }
    }

    /**
     * 刷新 123 云盘画质 URL（鉴权 token 可能过期，切换画质前调用）
     * 返回新的 QualityOption 列表，同时更新 VideoQualityCache
     */
    suspend fun refreshPan123QualityUrls(fileId: String, accountId: String = com.fluxplayer.app.core.common.CloudAccountIdentity.active("pan123")): List<VideoQualityCache.QualityOption>? {
        return CloudAccountScope.withAccount(context, "pan123", accountId) { refreshPan123QualityUrlsOwned(fileId) }
    }

    private suspend fun refreshPan123QualityUrlsOwned(fileId: String): List<VideoQualityCache.QualityOption>? {
        val url = resolvePan123(fileId) ?: return null
        CloudPlaylistCache.putResolvedUrl("pan123", fileId, url)
        return listOf(VideoQualityCache.QualityOption(label = "原画", url = url.substringBefore('#')))
    }

    suspend fun resolveUrl(provider: String, fileId: String): String? {
        return try {
            when (provider) {
                "alipan" -> resolveAlipan(fileId)
                "pan123" -> resolvePan123(fileId)
                "quark" -> resolveQuark(fileId)
                "uc" -> resolveUC(fileId)
                "cloud189" -> resolveCloud189(fileId)
                "yun139" -> resolveYun139(fileId)
                "guangya" -> resolveGuangya(fileId)
                "pan115", "xunlei" -> resolvePersonalDrive(provider, fileId)
                else -> null
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException || provider in setOf("pan123", "guangya", "pan115", "xunlei")) throw e
            Log.e(TAG, "resolveUrl failed: provider=$provider fileId=$fileId error=${e.message}", e)
            null
        }
    }

    private suspend fun resolvePersonalDrive(provider: String, fileId: String): String {
        val client: com.fluxplayer.app.core.data.persondrive.PersonalDriveClient = if (provider == "pan115") {
            com.fluxplayer.app.core.data.persondrive.Pan115ApiClient(context)
        } else {
            com.fluxplayer.app.core.data.persondrive.XunleiApiClient(context)
        }
        val metadata = CloudPlaylistCache.getFileMetadata(provider, fileId)
        val playback = client.playback(fileId, metadata?.pickCode.orEmpty(), metadata?.size ?: -1)
        CloudPlayHeaders.registerFor(provider, java.net.URI(playback.url).host, playback.headers)
        return playback.url
    }

    private suspend fun resolveGuangya(fileId: String): String {
        val url = com.fluxplayer.app.core.data.guangya.GuangyaApiClient(context).downloadUrl(fileId)
        val host = java.net.URI(url).host
        CloudPlayHeaders.registerFor("guangya", host, com.fluxplayer.app.core.data.guangya.GuangyaProtocol.playbackHeaders)
        return url
    }

    private suspend fun resolvePan123(fileId: String): String? {
        Log.d(TAG, "========== resolvePan123 START: fileId=$fileId ==========")

        val prefs = context.applicationContext.getSharedPreferences("pan123", Context.MODE_PRIVATE)
        val token = prefs.getSecret("pan123", "token").orEmpty()
        if (token.isBlank()) {
            Log.e(TAG, "resolvePan123: token is BLANK! Cannot proceed.")
            return null
        }

        val client = Pan123ApiClient().apply { configureSession(context) }
        client.setToken("Bearer ${token.removePrefix("Bearer ")}")

        // 注册 pan123 播放认证，播放器数据源自动注入
        selectPlaybackProvider("pan123")
        Pan123AuthProvider.authorization = "Bearer ${token.removePrefix("Bearer ")}"
        Pan123AuthProvider.isActive = true

        CloudPlayHeaders.registerSuffix(".123295.com") { Pan123AuthProvider.getPlayHeaders() }
        CloudPlayHeaders.registerSuffix(".123pan.cn") { Pan123AuthProvider.getPlayHeaders() }
        CloudPlayHeaders.registerSuffix(".123pan.com") { Pan123AuthProvider.getPlayHeaders() }

        val cached = CloudPlaylistCache.getFileMetadata("pan123", fileId)
        val cachedDirectUrl = cached?.downloadUrl.orEmpty()
        val item = if (cached != null && (com.fluxplayer.app.core.data.pan123.isPan123DirectMediaUrl(cachedDirectUrl) || (!cached.etag.isNullOrBlank() && cached.size != null && !cached.s3keyFlag.isNullOrBlank()))) {
            com.fluxplayer.app.core.data.pan123.Pan123FileItem(
                fileId = fileId,
                fileName = cached.fileName,
                type = 0,
                size = cached.size ?: 0L,
                etag = cached.etag ?: "",
                s3keyFlag = cached.s3keyFlag ?: "",
                downloadUrl = cachedDirectUrl,
                createAt = "",
                trashedAt = "",
                starredStatus = 0,
            )
        } else {
            // 缓存缺失或字段不全时，走 /file/info 按 fileId 回源补查并与已有缓存合并
            val fetched = client.getFileInfo(fileId).getOrNull()
            when {
                fetched != null -> {
                    val merged = fetched.copy(
                        etag = fetched.etag.ifBlank { cached?.etag.orEmpty() },
                        s3keyFlag = fetched.s3keyFlag.ifBlank { cached?.s3keyFlag.orEmpty() },
                        downloadUrl = fetched.downloadUrl.ifBlank { cachedDirectUrl },
                    )
                    CloudPlaylistCache.putFileMetadata(
                        "pan123",
                        fileId,
                        CloudPlaylistCache.FileMetadata(
                            fileName = merged.fileName,
                            etag = merged.etag,
                            size = merged.size,
                            s3keyFlag = merged.s3keyFlag,
                            downloadUrl = merged.downloadUrl,
                            parentPath = cached?.parentPath,
                        ),
                    )
                    merged
                }
                cached != null -> com.fluxplayer.app.core.data.pan123.Pan123FileItem(
                    fileId = fileId,
                    fileName = cached.fileName,
                    type = 0,
                    size = cached.size ?: 0L,
                    etag = cached.etag ?: "",
                    s3keyFlag = cached.s3keyFlag ?: "",
                    downloadUrl = cachedDirectUrl,
                    createAt = "",
                    trashedAt = "",
                    starredStatus = 0,
                )
                else -> null
            }
        }

        if (item != null) {
            val downloadInfo = client.getResolvedDownloadInfo(item).getOrThrow()
            Pan123AuthProvider.referer = downloadInfo.headers["Referer"] ?: PAN123_REFERER
            Pan123AuthProvider.userAgent = checkNotNull(downloadInfo.headers["User-Agent"])
            java.net.URI(downloadInfo.url).host?.let { host ->
                CloudPlayHeaders.registerFor("pan123", host, downloadInfo.headers)
            }
            val options = listOf(VideoQualityCache.QualityOption(label = "原画", url = downloadInfo.url))
            videoQualityCache.cacheQualityOptions("pan123", fileId, fileId, options)
            Pan123FallbackCache.remove(fileId)
            return downloadInfo.url + "#pan123Play=true#"
        }

        Log.e(TAG, "========== resolvePan123 FAILED: fileMetadata not found for fileId=$fileId ==========")
        return null
    }

    private suspend fun resolveQuark(fileId: String): String? {
        val prefs = context.cloudPreferences("quark", Context.MODE_PRIVATE)
        val cookie = prefs.getSecret("quark", "cookie").orEmpty()
        if (cookie.isBlank() || !cookie.contains("__uid=")) {
            Log.w(TAG, "resolveQuark: cookie invalid")
            return null
        }

        val client = QuarkApiClient(provider = "quark")
        client.setCookie(cookie)
        // API 响应中的 Set-Cookie 实时写回 SharedPreferences，防止后续操作使用过期的旧 cookie
        selectPlaybackProvider("quark")
        // 只同步本次播放那一家（夸克/UC 已各有独立鉴权），另一家的状态保持不动。
        useQuarkAuthProviderFor(client, cookie, "quark")

        // 注册夸克播放头（后缀匹配覆盖所有 *.quark.cn 子域名，带来源隔离）
        CloudPlayHeaders.registerSuffixFor("quark", ".quark.cn") { client.featureHeaders() }

        if (prefs.getBoolean("prefer_original_playback", false)) {
            val original = client.getOriginalPlaybackUrl(fileId, CloudPlaylistCache.getFileMetadata("quark", fileId)?.fileName ?: "视频").getOrNull()
            if (!original.isNullOrBlank()) return original + "#quarkPlay=true&quarkOriginal=true"
        }

        val playResult = client.getVideoPlayInfo(fileId).getOrNull()
        if (playResult != null && playResult.urls.isNotEmpty()) {
            Log.d(TAG, "resolveQuark: playUrl=${sanitizeUrl(playResult.urls.first())}, qualities=${playResult.urls.size}")
            // 缓存所有清晰度选项，供播放器切换
            if (playResult.urls.size > 1) {
                val options = playResult.urls.zip(playResult.names).map { (u, n) ->
                    VideoQualityCache.QualityOption(label = n, url = u)
                }
                videoQualityCache.cacheQualityOptions("quark", fileId, fileId, options)
            }
            return playResult.urls.first() + "#quarkPlay=true#"
        }

        Log.w(TAG, "resolveQuark: trying downloadUrl")
        val dlUrl = client.getDownloadUrl(fileId).getOrNull()
        if (dlUrl != null) return dlUrl + "#quarkPlay=true#"
        return null
    }

    private suspend fun resolveUC(fileId: String): String? {
        val prefs = context.cloudPreferences("uc", Context.MODE_PRIVATE)
        val cookie = prefs.getSecret("uc", "cookie").orEmpty()
        if (cookie.isBlank() || !cookie.contains("__uid=")) return null

        val tvService = com.fluxplayer.app.core.data.quark.UcTvService(context)
        if (tvService.isAuthorized()) {
            // TV 地址是预签名链接，不能注入账号头；但匿名标记只对 UC 生效，
            // 否则会把夸克同一 CDN 域名上的播放头一起屏蔽掉。
            selectPlaybackProvider("uc")
            val qualities = tvService.playback(fileId)
            qualities.forEach { (url, _) -> Uri.parse(url).host?.let { host -> CloudPlayHeaders.registerAnonymous(host, "uc") } }
            val options = qualities.map { (url, name) -> VideoQualityCache.QualityOption(label = name, url = url) }
            videoQualityCache.cacheQualityOptions("uc", fileId, fileId, options)
            return qualities.first().first
        }

        val client = QuarkApiClient(provider = "uc")
        client.setCookie(cookie)
        // API 响应中的 Set-Cookie 实时写回 SharedPreferences，防止后续操作使用过期的旧 cookie
        selectPlaybackProvider("uc")
        useQuarkAuthProviderFor(client, cookie, "uc")

        // 注册 UC 播放头（后缀匹配覆盖 *.quark.cn 和 *.uc.cn 子域名）。
        // 取本次播放账号自己的头快照，不与夸克共用。
        CloudPlayHeaders.registerSuffixFor("uc", ".quark.cn") { client.featureHeaders() }
        CloudPlayHeaders.registerSuffixFor("uc", ".uc.cn") { client.featureHeaders() }

        val playResult = client.getVideoPlayInfo(fileId).getOrNull()
        if (playResult != null && playResult.urls.isNotEmpty()) {
            // 缓存所有清晰度选项，供播放器切换
            if (playResult.urls.size > 1) {
                val options = playResult.urls.zip(playResult.names).map { (u, n) ->
                    VideoQualityCache.QualityOption(label = n, url = u)
                }
                videoQualityCache.cacheQualityOptions("uc", fileId, fileId, options)
            }
            return playResult.urls.first() + "#ucPlay=true#"
        }
        val dlUrl = client.getDownloadUrl(fileId).getOrNull()
        if (dlUrl != null) return dlUrl + "#ucPlay=true#"
        return null
    }

    private suspend fun resolveCloud189(fileId: String): String? {
        C189AuthProvider.restoreSavedSession()
        if (!C189AuthProvider.isActive) {
            Log.w(TAG, "resolveCloud189: C189AuthProvider is not active")
            return null
        }

        selectPlaybackProvider("cloud189")
        // 注册天翼云盘播放头（后缀匹配覆盖所有 *.189.cn 子域名）
        CloudPlayHeaders.registerSuffix(".189.cn") { C189AuthProvider.getPlayHeaders() }

        val client = C189ApiClient()
        val url = client.getVideoPlayUrl(fileId).getOrNull()
        Log.d(TAG, "resolveCloud189 fileId=$fileId url=${url?.let(::sanitizeUrl)}")
        if (url != null) return url + "#189Play=true#"
        // 转码地址只覆盖已完成转码的视频；其它情况退回原始文件下载地址（与 wenxi 的 playback=download 一致）
        val downloadUrl = client.getDownloadUrl(fileId).getOrNull()
        Log.d(TAG, "resolveCloud189 fallback downloadUrl=${downloadUrl?.let(::sanitizeUrl)}")
        if (downloadUrl != null) return downloadUrl + "#189Play=true#"
        return null
    }

    private suspend fun resolveYun139(fileId: String): String? {
        if (!Yun139AuthProvider.isActive) return null

        selectPlaybackProvider("yun139")
        // 注册移动云盘播放头（后缀匹配覆盖所有 *.139.com 子域名）
        CloudPlayHeaders.registerSuffix(".139.com") { Yun139AuthProvider.getPlayHeaders() }

        val fileMetadata = CloudPlaylistCache.getFileMetadata("yun139", fileId)
        val client = Yun139ApiClient().apply { configureSession(context) }

        val playUrl = client.getVideoPreviewUrl(fileId).getOrNull()
        if (playUrl != null) return playUrl + "#yun139Play=true#"

        // 预览地址只对有转码的视频可用，其余（音频、未转码）退回下载地址。
        // 元数据只在进入过视频列表时才有，所以文件名缺失也要继续尝试。
        val dlUrl = client.getDownloadUrl(fileId, fileMetadata?.fileName.orEmpty()).getOrNull()
        if (dlUrl != null) return dlUrl + "#yun139Play=true#"
        return null
    }

    private suspend fun resolveAlipan(fileId: String): String? {
        if (!AliyunAuthProvider.isActive) return null

        val prefs = context.cloudPreferences("alipan", Context.MODE_PRIVATE)
        val auth = prefs.getSecret("alipan", "authorization").orEmpty()
        if (auth.isBlank()) return null

        val client = AliyunApiClient().apply { configureSession(context) }
        client.authorization = auth
        selectPlaybackProvider("alipan")
        AliyunAuthProvider.authorization = auth
        AliyunAuthProvider.isActive = true

        val driveId = prefs.getString("drive_id", "") ?: ""
        if (driveId.isNotBlank()) client.driveId = driveId

        val deviceId = prefs.getSecret("alipan", "device_id")
        if (!deviceId.isNullOrBlank()) client.setDeviceId(deviceId)

        val signature = prefs.getSecret("alipan", "signature")
        if (!signature.isNullOrBlank()) client.setSignature(signature)

        // 注册阿里云播放头（后缀匹配覆盖所有 *.alipan.com 子域名）
        CloudPlayHeaders.registerSuffix(".alipan.com") { AliyunAuthProvider.getPlayHeaders() }

        val playResult = client.getVideoPreviewPlayInfo(fileId)
            .onFailure { Log.w(TAG, "resolveAlipan: 获取视频播放信息失败: ${it.message}") }
            .getOrNull()
        if (playResult != null && playResult.urls.isNotEmpty()) {
            // 缓存所有清晰度选项，供播放器切换
            if (playResult.urls.size > 1) {
                val options = playResult.urls.zip(playResult.names).map { (u, n) ->
                    VideoQualityCache.QualityOption(label = n, url = u)
                }
                videoQualityCache.cacheQualityOptions("alipan", fileId, fileId, options)
            }
            return playResult.urls.first() + "#alipanPlay=true#"
        }

        val dlUrl = client.getDownloadUrl(fileId)
            .onFailure { Log.w(TAG, "resolveAlipan: 获取下载地址失败: ${it.message}") }
            .getOrNull()
        if (dlUrl != null) return dlUrl + "#alipanPlay=true#"
        return null
    }
}
