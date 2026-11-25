package com.fluxplayer.app.core.data.pan123

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.fluxplayer.app.core.data.BaseCloudApiClient
import com.fluxplayer.app.core.data.CloudHttpClient
import com.fluxplayer.app.core.data.cloud.CloudListGate
import com.fluxplayer.app.core.data.cloud.CloudRateLimitException
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.security.CloudSessionFence
import com.fluxplayer.app.core.data.security.CloudTokenExpiry
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.data.webdav.readCancellable
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * 123 云盘客户端。
 *
 * 与 wenxi 的 `pan123.dart` 对齐：所有接口都走 Web 通道 `yun.123pan.cn/b/api`
 * （列表 / 分享 / 转存 / 下载信息），带 `auth-key`、`auth-value` 签名与 `loginuuid`。
 * 不再依赖 `apigate.123795.com` 的 Android 配置接口，也没有第二套设备头。
 */
class Pan123ApiClient(
    client: OkHttpClient = CloudHttpClient.DEFAULT,
) : BaseCloudApiClient(client) {

    companion object {
        private const val TAG = "Pan123Api"
        private const val WEB_API_BASE = "https://yun.123pan.cn/b/api"
        private const val LOGIN_URL = "https://user.123pan.cn/api/user/sign_in"

        /** 429 与 100011 都表示触发限流，交给 [CloudListGate] 退避重放。 */
        private val RATE_LIMIT_CODES = setOf(429, 100011)

        private val sessionRefreshLock = Mutex()
    }

    // region ==================== 认证 ====================

    private var authToken: String? = null
    private var sessionPreferences: SharedPreferences? = null

    private val uuid: String = UUID.randomUUID().toString().replace("-", "")

    private var accountId = com.fluxplayer.app.core.common.CloudAccountIdentity.active("pan123")

    private fun checkAccount() {
        check(accountId == com.fluxplayer.app.core.common.CloudAccountIdentity.active("pan123")) { "网盘账号已切换，请重新操作" }
    }

    fun configureSession(context: Context) {
        sessionPreferences = context.applicationContext.cloudPreferences("pan123", Context.MODE_PRIVATE)
        accountId = com.fluxplayer.app.core.common.CloudAccountIdentity.active("pan123")
        val prefs = checkNotNull(sessionPreferences)
        if (prefs.getString("login_uuid", null).isNullOrBlank()) prefs.edit().putString("login_uuid", uuid).apply()
    }

    fun setToken(token: String?) {
        this.authToken = token
    }

    fun setTokenDirectly(token: String) {
        this.authToken = token
    }

    fun getToken(): String? = authToken

    private fun loginUuid(): String = sessionPreferences?.getString("login_uuid", null) ?: uuid

    /** `Retry-After` 既可能是秒数也可能是 HTTP 日期，两种都认。 */
    private fun parseRetryAfterMs(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        value.toLongOrNull()?.let { return (it * 1000).coerceIn(0, 60_000) }
        val date = runCatching {
            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(value)
        }.getOrNull() ?: return null
        return (date.time - System.currentTimeMillis()).coerceIn(0, 60_000)
    }

    internal suspend fun featureRequest(path: String, body: JSONObject): JSONObject {
        val json = webRequest("$WEB_API_BASE/$path", body)
        check(json.optInt("code", -1) in setOf(0, 200)) {
            json.optString("message", "123 云盘请求失败")
        }
        return json
    }

    private suspend fun webRequest(url: String, body: JSONObject? = null, retry: Boolean = true): JSONObject {
        checkAccount()
        val revision = CloudSessionFence.current("pan123")
        val initial = authToken.orEmpty().removePrefix("Bearer ")
        if (retry && sessionPreferences?.getSecret("pan123", "token")?.removePrefix("Bearer ") == initial && CloudTokenExpiry.needsRefresh(CloudTokenExpiry.fromToken(initial))) refreshSession(initial)
        val expected = authToken.orEmpty().removePrefix("Bearer ")
        val signature = Pan123WebSignature.sign(url.toHttpUrl().encodedPath, System.currentTimeMillis() / 1000, java.security.SecureRandom().nextInt(10_000_000))
        val request = Request.Builder().url(url).apply {
            if (body == null) get() else post(body.toString().toRequestBody(jsonMediaType))
            buildWebHeaders().forEach { (key, value) -> header(key, value) }
            header("auth-key", signature.first).header("auth-value", signature.second)
            header("loginuuid", loginUuid())
        }.build()
        val response = executeRequestAndGetResponse(request)
        val retryAfter = response.header("Retry-After")
        val httpCode = response.code
        val text = response.use { it.body?.string() }.orEmpty()
        CloudSessionFence.checkCurrent("pan123", revision)
        val json = try {
            JSONObject(text)
        } catch (error: Exception) {
            if (httpCode == 429) throw CloudRateLimitException(parseRetryAfterMs(retryAfter))
            throw IllegalStateException("123 响应无效（HTTP $httpCode）", error)
        }
        if (httpCode == 429 || json.optInt("code", -1) in RATE_LIMIT_CODES) {
            throw CloudRateLimitException(parseRetryAfterMs(retryAfter))
        }
        if (httpCode == 401 || json.optInt("code") in setOf(401, 20101)) {
            if (retry && refreshSession(expected)) return webRequest(url, body, false)
            error("123 登录已失效，请重新登录")
        }
        check(httpCode in 200..299) { "123 请求失败（HTTP $httpCode）" }
        return json
    }

    private suspend fun refreshSession(expected: String): Boolean = sessionRefreshLock.withLock {
        val revision = CloudSessionFence.current("pan123")
        val prefs = sessionPreferences ?: return@withLock false
        val stored = prefs.getSecret("pan123", "token").orEmpty().removePrefix("Bearer ")
        if (stored != expected) {
            check(stored.isNotBlank() && prefs.getSecret("pan123", "previous_token") == expected) { "123 账号已退出或发生变化" }
            authToken = "Bearer $stored"
            return@withLock true
        }
        if (prefs.getBoolean("auto_login_blocked", false)) return@withLock false
        val passport = prefs.getSecret("pan123", "passport").orEmpty()
        val password = prefs.getSecret("pan123", "password").orEmpty()
        if (passport.isBlank() || password.isBlank()) return@withLock false
        // 自动续登沿用该账号持久化的设备标识，候选令牌仍独立验证。
        val candidate = Pan123ApiClient(client).also {
            it.sessionPreferences = prefs
            it.accountId = accountId
        }
        val result = candidate.loginVerified(passport, password, prefs.getSecret("pan123", "user_id").orEmpty()).getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            // 自动登录失败后暂停重试，由用户重新登录恢复，防止反复提交旧密码。
            CloudSessionFence.commit("pan123", revision) {
                if (prefs.getSecret("pan123", "token").orEmpty().removePrefix("Bearer ") == expected) prefs.edit().putBoolean("auto_login_blocked", true).commit()
            }
            throw IllegalStateException("123 自动登录失败，请重新登录", error)
        }
        check(prefs.getSecret("pan123", "token").orEmpty().removePrefix("Bearer ") == expected) { "123 账号已变化，请重新操作" }
        check(
            CloudSessionFence.commit("pan123", revision) {
                check(prefs.getSecret("pan123", "token").orEmpty().removePrefix("Bearer ") == expected) { "123 账号已变化，请重新操作" }
                check(prefs.edit().putSecret("pan123", "previous_token", expected).putSecret("pan123", "token", result.token).putLong("refresh_token_expire_time", result.refreshTokenExpireTime).putSecret("pan123", "user_id", result.userId).commit()) { "保存 123 登录信息失败" }
                authToken = "Bearer ${result.token}"
                Pan123AuthProvider.authorization = authToken.orEmpty()
            },
        ) { "123 账号已变化，请重新操作" }
        true
    }

    // endregion

    // region ==================== Headers ====================

    private fun buildWebHeaders(): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        authToken?.takeIf { it.isNotBlank() }?.let { headers["authorization"] = "Bearer ${it.removePrefix("Bearer ")}" }
        headers["content-type"] = "application/json; charset=UTF-8"
        headers["User-Agent"] = PAN123_WEB_USER_AGENT
        headers["Accept"] = "application/json, text/plain, */*"
        headers["platform"] = "web"
        headers["app-version"] = "3"
        headers["Referer"] = "https://yun.123pan.cn/"
        return headers
    }

    // endregion

    // region ==================== 登录 ====================

    /** 手动导入的令牌独立校验，不能借用旧账号密码修复候选会话。 */
    suspend fun verifyImportedToken(token: String): Result<Pan123UserInfo> = runCatching {
        val revision = CloudSessionFence.current("pan123")
        setTokenDirectly(token)
        val identity = getUserInfo(allowSessionRefresh = false).getOrThrow()
        CloudSessionFence.checkCurrent("pan123", revision)
        check(identity.uid > 0) { "123 未返回有效账号标识，请重新登录" }
        identity
    }

    suspend fun loginVerified(passport: String, password: String, expectedUserId: String = ""): Result<LoginResult> = runCatching {
        val revision = CloudSessionFence.current("pan123")
        val result = login(passport, password).getOrThrow()
        val identity = getUserInfo(allowSessionRefresh = false).getOrThrow()
        CloudSessionFence.checkCurrent("pan123", revision)
        check(identity.uid > 0) { "123 未返回有效账号标识，请重新登录" }
        val userId = identity.uid.toString()
        check(expectedUserId.isBlank() || expectedUserId == userId) { "123 登录账号校验不一致，请重新登录" }
        result.copy(userId = userId)
    }

    suspend fun login(passport: String, password: String): Result<LoginResult> = runCatching {
        require(passport.trim().isNotEmpty() && password.isNotEmpty()) { "请输入 123 账号和密码" }
        require(passport.trim().length <= 254 && password.length <= 256) { "账号或密码过长" }
        checkAccount()
        val loginRevision = CloudSessionFence.current("pan123")
        val body = JSONObject().apply {
            put("passport", passport.trim())
            put("password", password)
            put("remember", false)
        }
        val request = Request.Builder().url(LOGIN_URL)
            .post(body.toString().toRequestBody(jsonMediaType))
            .header("platform", "web")
            .header("app-version", "132")
            .header("loginuuid", loginUuid())
            .header("Origin", "https://user.123pan.cn")
            .header("Referer", "https://user.123pan.cn/")
            .header("User-Agent", PAN123_WEB_USER_AGENT)
            .build()
        // 密码请求不跟随重定向，也不使用可能回显凭据的通用异常正文。
        val result = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request).readCancellable { response ->
                parsePan123LoginResponse(response.code, response.body?.string().orEmpty())
            }
        check(CloudSessionFence.commit("pan123", loginRevision) { authToken = "Bearer ${result.token}" }) { "登录状态已改变，请重试" }
        result
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    // endregion

    // region ==================== 文件操作 ====================

    /**
     * 列出文件 — `GET https://yun.123pan.cn/b/api/file/list/new`
     *
     * 分页有两套口径，都有实测依据，这里两套都兼容：
     * - **页码模式**（docs/pan123-api.md，2026-10-05 真机验证）：必须发小写 `page`，
     *   服务端忽略大写 `Page`；响应通常不带 `Next`，靠 `items.size` 判断是否还有下一页。
     * - **游标模式**（wenxi `pan123.dart`）：上一页响应给出可用 `Next` 时，带上 `next` 继续翻。
     *
     * ⚠️ 不要在没有游标时发 `next=0`：服务端会按游标从头开始，`page` 被架空，
     * page=2 仍返回第 1 页（`bd5b07a` 真机踩坑）。[listFiles] 只在拿到真实游标后才附带 `next`。
     */
    private val listingGate = CloudListGate(600)

    suspend fun listFiles(
        parentFileId: String = "0",
        page: Int = 1,
        orderBy: String = "file_name",
        orderDirection: String = "asc",
        searchData: String = "",
        next: String? = null,
    ): Result<Pan123ListResult> = runCatching {
        listingGate.run {
            val builder = "$WEB_API_BASE/file/list/new".toHttpUrl().newBuilder()
                .addQueryParameter("driveId", "0")
                .addQueryParameter("limit", Pan123ListResult.PAGE_SIZE.toString())
                // 有服务端游标时按 wenxi 的口径固定 page=1、只推进游标；
                // 没有游标时才用小写 page 页码（大写 Page 属于分享接口，会被静默忽略）
                .addQueryParameter("page", if (next != null) "1" else page.toString())
                .addQueryParameter("orderBy", orderBy)
                .addQueryParameter("orderDirection", orderDirection)
                .addQueryParameter("parentFileId", parentFileId)
                .addQueryParameter("trashed", "false")
                .addQueryParameter("SearchData", searchData)
                .addQueryParameter("OnlyLookAbnormalFile", "0")
                .addQueryParameter("event", "homeListFile")
                .addQueryParameter("operateType", "1")
                .addQueryParameter("inDirectSpace", "false")
                .addQueryParameter("fileCategory", "0")
                .addQueryParameter("isSearchOrder", "false")
            if (next != null) builder.addQueryParameter("next", next)
            val url = builder.build().toString()

            val json = webRequest(url)

            val code = json.optInt("code", -1)
            if (code != 0) {
                val msg = json.optString("message", "未知错误")
                throw IllegalStateException("获取文件列表失败: $msg")
            }

            val data = json.optJSONObject("data")
            val infoList = data?.optJSONArray("InfoList") ?: data?.optJSONObject("InfoList")?.optJSONArray("list") ?: data?.optJSONArray("infoList")
                ?: throw IllegalStateException("123 文件列表响应不完整，请刷新重试")

            val items = (0 until infoList.length()).map { i ->
                val item = infoList.getJSONObject(i)
                val resolvedParentId = listOf("ParentFileId", "parentFileId", "Pid", "pid")
                    .firstNotNullOfOrNull { key ->
                        item.opt(key)?.takeIf { it != JSONObject.NULL }?.let { rawId ->
                            runCatching { parsePan123FileId(rawId) }.getOrNull()
                        }
                    }
                    .orEmpty()
                Pan123FileItem(
                    fileId = parsePan123FileId(item.get("FileId")),
                    fileName = item.getString("FileName"),
                    type = item.getInt("Type"),
                    size = item.optLong("Size", 0),
                    category = item.optInt("Category", 0),
                    etag = item.optString("Etag", ""),
                    s3keyFlag = item.optString("S3KeyFlag", ""),
                    downloadUrl = item.optString("DownloadUrl", ""),
                    createAt = item.optString("CreateAt", ""),
                    trashedAt = item.optString("TrashedAt", ""),
                    starredStatus = item.optInt("StarredStatus", 0),
                    thumbnailUrl = thumbnailUrl(item),
                    raw = item,
                    parentFileId = resolvedParentId,
                )
            }
            // 只有服务端真的下发可用游标时才按游标翻页；否则按「满一页才继续」判定
            Pan123ListResult(items, Pan123ListResult.usableCursor(data?.optString("Next")))
        }
    }

    /**
     * 缩略图口径与 wenxi 一致：只认 123 自己的缩略图变体，避免浏览时拉原图。
     *
     * `DownloadUrl` 的 `_24_24` 变体升级成 `_70_70` 并补 `w`/`h`/`trade_key`；
     * 列表直接给 `Thumbnail` 字段时作为兜底。
     */
    private fun thumbnailUrl(item: JSONObject): String? {
        val download = item.optString("DownloadUrl", "").trim()
        if (download.startsWith("https://") || download.startsWith("http://")) {
            val query = download.substringAfter('?', "")
            if (query.split("&").any { it == "trade_key=123pan-thumbnail" }) return download
            val base = download.substringBefore('?')
            if (base.endsWith("_24_24")) {
                val extra = query.split("&")
                    .filter { it.isNotBlank() && !it.startsWith("trade_key=") && !it.startsWith("w=") && !it.startsWith("h=") }
                    .joinToString("&")
                return buildString {
                    append(base.removeSuffix("_24_24"))
                    append("_70_70?trade_key=123pan-thumbnail&w=70&h=70")
                    if (extra.isNotEmpty()) append('&').append(extra)
                }
            }
        }
        return item.optString("Thumbnail", "").takeIf { it.isNotBlank() }
    }

    /** 下载与目录浏览复用 Web 会话和签名。 */
    suspend fun getFileDownloadInfo(item: Pan123FileItem): Result<DownloadInfo> = runCatching {
        val body = JSONObject().apply {
            put("driveId", 0)
            put("etag", item.etag)
            put("fileId", item.fileId.toLong())
            put("s3keyFlag", item.s3keyFlag)
            put("fileName", item.fileName)
            put("size", item.size)
            put("type", item.type)
        }
        // 与 wenxi 一致：下载使用 /api 路径，但继续携带 Web 会话签名。
        val json = webRequest("https://yun.123pan.cn/api/file/download_info", body)
        check(json.optInt("code", -1) in setOf(0, 200)) { json.optString("message").ifBlank { "123 下载信息获取失败" } }
        val data = json.optJSONObject("data") ?: error("123 未返回下载信息")
        val url = data.optString("DownloadUrl").ifBlank { data.optString("downloadUrl") }
        check(url.isNotBlank() && url != "null") { "123 未返回下载地址" }
        DownloadInfo(
            url = url,
            fileName = data.optString("fileName", item.fileName),
            size = data.optLong("size", item.size),
        )
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    /** 直链和请求头一起返回，避免解析时与播放时使用不同的来源。 */
    suspend fun getResolvedDownloadInfo(item: Pan123FileItem): Result<DownloadInfo> = runCatching {
        val downloadInfo = getFileDownloadInfo(item).getOrThrow()
        val finalUrl = resolveFinalDownloadUrl(downloadInfo.url)
        downloadInfo.copy(url = finalUrl, headers = buildDownloadHeaders(finalUrl))
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    /** 保留旧调用接口，内部兼容多种下载中转方式。 */
    suspend fun resolveDownloadUrlViaHead(item: Pan123FileItem): Result<String> = getResolvedDownloadInfo(item).map { it.url }

    // endregion

    suspend fun createFolder(name: String, parentFileId: String = "0"): Result<Boolean> = runCatching {
        val json = featureRequest("file/upload_request", JSONObject().put("driveId", 0).put("parentFileId", parentFileId.toLong()).put("fileName", name).put("size", 0).put("type", 1).put("etag", "").put("duplicate", 1).put("NotReuse", true).put("RequestSource", JSONObject.NULL))
        val data = json.getJSONObject("data")
        val id = data.optJSONObject("Info")?.optString("FileId").orEmpty().ifBlank { data.optString("FileId").ifBlank { data.optString("fileId") } }
        check(id.toLongOrNull()?.let { it > 0 } == true) { "123 未确认文件夹创建" }
        true
    }

    suspend fun renameFile(fileId: String, newName: String): Result<Boolean> = runCatching {
        featureRequest("file/rename", JSONObject().put("driveId", 0).put("fileId", fileId.toLong()).put("fileName", newName).put("duplicate", 1).put("event", "fileRename").put("operatePlace", "right").put("RequestSource", JSONObject.NULL))
        true
    }

    suspend fun moveFile(fileId: String, parentFileId: String): Result<Boolean> = runCatching {
        featureRequest("file/mod_pid", JSONObject().put("fileIdList", JSONArray().put(JSONObject().put("FileId", fileId.toLong()))).put("parentFileId", parentFileId.toLong()).put("event", "fileMove").put("operatePlace", 1).put("RequestSource", JSONObject.NULL))
        true
    }

    suspend fun moveFiles(fileIds: List<String>, parentFileId: String): Result<Boolean> = runCatching {
        require(fileIds.isNotEmpty()) { "请先选择文件" }
        featureRequest("file/mod_pid", JSONObject().put("fileIdList", JSONArray(fileIds.map { JSONObject().put("FileId", it.toLong()) })).put("parentFileId", parentFileId.toLong()).put("event", "fileMove").put("operatePlace", 1).put("RequestSource", JSONObject.NULL))
        true
    }

    /**
     * 删除文件（移入回收站）— 1:1 移植海阔视界 main.js 的 recycleDeleteFile()
     *
     * `POST /b/api/file/trash`
     * body: `{ driveId: 0, fileTrashInfoList: [列表原始完整对象], operation: true }`
     *
     * 注意:
     *   1. fileTrashInfoList 必须提交列表接口返回的【完整原始对象】（含 Pid、Status、
     *      Category、CreateAt 等全部字段），只拼部分字段会"返回成功但实际未删除"。
     *   2. FileId 等数值字段需保持数值类型（JS 中为 JSON number），不能序列化成字符串。
     */
    suspend fun trashFile(items: List<Pan123FileItem>): Result<Boolean> = runCatching {
        val trashInfoList = JSONArray()
        for (item in items) {
            if (item.raw != null) {
                // 原样提交列表返回的完整对象（与海阔视界 recycleDeleteFile(data) 一致）
                trashInfoList.put(item.raw)
            } else {
                // 无原始对象时的兜底构造：FileId/Size 尽量保持数值类型
                val obj = JSONObject().apply {
                    put("FileId", item.fileId.toLongOrNull() ?: item.fileId)
                    put("FileName", item.fileName)
                    put("Size", item.size)
                    put("Etag", item.etag)
                    put("S3KeyFlag", item.s3keyFlag)
                    put("Type", item.type)
                    put("Category", item.category)
                }
                trashInfoList.put(obj)
            }
        }
        val body = JSONObject().apply {
            put("driveId", 0)
            put("fileTrashInfoList", trashInfoList)
            put("operation", true)
            put("event", "intoRecycle")
            put("operatePlace", 1)
            put("safeBox", false)
        }
        featureRequest("file/trash", body)
        true
    }

    // endregion

    // region ==================== 用户信息 ====================

    suspend fun getUserInfo(allowSessionRefresh: Boolean = true): Result<Pan123UserInfo> = runCatching {
        val json = webRequest("$WEB_API_BASE/user/info", retry = allowSessionRefresh)
        check(json.optInt("code", -1) in setOf(0, 200)) { "123 用户信息获取失败，请重新登录" }
        val data = json.optJSONObject("data") ?: throw IllegalStateException("123 用户信息响应不完整")
        val vipInfos = data.optJSONArray("UserVipDetailInfos")
        val firstVip = if (vipInfos != null && vipInfos.length() > 0) vipInfos.getJSONObject(0) else null
        Pan123UserInfo(
            nickname = data.optString("Nickname", ""),
            uid = listOf("UID", "Uid", "uid", "UserId", "userId").firstNotNullOfOrNull { key ->
                data.optLong(key, 0).takeIf { it > 0 }
            } ?: 0,
            spaceUsed = data.optLong("SpaceUsed", 0),
            spacePermanent = data.optLong("SpacePermanent", 0),
            isVip = data.optBoolean("Vip", false),
            headImage = data.optString("HeadImage", ""),
            vipDesc = firstVip?.optString("VipDesc", "") ?: "",
            vipTimeDesc = firstVip?.optString("TimeDesc", "") ?: "",
        )
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    // endregion

    // region ==================== 下载辅助 ====================

    /** 将下载中转地址解析成可供播放器或下载器读取的最终地址。 */
    suspend fun resolveFinalDownloadUrl(intermediateUrl: String): String =
        Pan123DownloadResolver(client).resolve(intermediateUrl)

    /** 与 wenxi 保持一致，不再解密 ref 或注入旧版客户端专属请求头。 */
    @Suppress("UNUSED_PARAMETER")
    fun buildDownloadHeaders(finalUrl: String): Map<String, String> = pan123PlaybackHeaders()

    // endregion

    // region ==================== 分享链接 ====================

    fun parseShareUrl(url: String): Pair<String, String?>? {
        try {
            val normalized = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE).find(url)?.value ?: url.trim()
            val uri = java.net.URI(normalized)
            val host = uri.host?.removePrefix("www.")?.lowercase() ?: return null
            val path = uri.path ?: ""

            // 与 wenxi 的 pan123HostPattern 对齐：123pan.com/.cn 与 123xxx.com/.cn 系列，允许子域
            val isPanHost = Regex("^(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)*(?:123pan\\.(?:com|cn)|123\\d+\\.(?:com|cn))$").matches(host)
            if (isPanHost) {
                // 形如 /s/<key>、/123pan/<key>，或查询参数 sk=<key>
                val key = Regex("^/(?:s|123pan)/([A-Za-z0-9_-]+)/?$").find(path)?.groupValues?.get(1)
                    ?: uri.rawQuery?.let { query -> Regex("(?:^|&)sk=([A-Za-z0-9_-]+)").find(query)?.groupValues?.get(1) }
                    ?: return null
                if (!Regex("[A-Za-z0-9_-]+").matches(key)) return null
                val pwd = Regex("(?:[?&](?:pwd|password)=|提取码[:：\\s]*|访问码[:：\\s]*)([A-Za-z0-9]+)").find(url)?.groupValues?.get(1)
                return key to pwd
            }

            // https://1840976528.mshare.123pan.cn/123pan/cHCOTd-jVoM
            if (host.endsWith(".mshare.123pan.cn") && path.startsWith("/123pan/")) {
                val shareKey = path.substringAfter("/123pan/").trimEnd('/')
                if (shareKey.isBlank()) return null
                return shareKey to null
            }

            return null
        } catch (e: Exception) {
            Log.e(TAG, "parseShareUrl error: ${e.message}")
            return null
        }
    }

    fun isShareUrl(text: String): Boolean = parseShareUrl(text) != null

    /**
     * 分享目录 — `GET /b/api/share/get`（与 wenxi 一致，不再走 Android 配置端点）。
     *
     * 分页用 `Page` 递增，`limit=100`、`next=0`；`Next` 只作为「还有下一页」的提示。
     */
    suspend fun listShareFiles(
        shareKey: String,
        sharePwd: String?,
        parentFileId: String = "0",
        page: Int = 1,
    ): Result<Pan123ShareListing> = runCatching {
        val builder = "$WEB_API_BASE/share/get".toHttpUrl().newBuilder()
            .addQueryParameter("limit", "100")
            .addQueryParameter("next", "0")
            .addQueryParameter("orderBy", "file_name")
            .addQueryParameter("orderDirection", "asc")
            .addQueryParameter("shareKey", shareKey)
            .addQueryParameter("ParentFileId", parentFileId)
            .addQueryParameter("Page", page.toString())
        if (!sharePwd.isNullOrBlank()) builder.addQueryParameter("SharePwd", sharePwd)
        // 分享目录和普通目录共用同一个限流队列（与 wenxi 的 `_listingGate` 一致），
        // 否则快速翻页会把两条通道一起打进冷却。
        val url = builder.build().toString()
        val json = listingGate.run { webRequest(url) }

        val code = json.optInt("code", -1)
        if (code != 0) {
            val msg = json.optString("message", "获取分享内容失败")
            throw IllegalStateException(msg)
        }

        val data = json.optJSONObject("data")
            ?: throw IllegalStateException("分享内容为空")
        if (data.optBoolean("Expired")) throw IllegalStateException("123 分享已失效")
        val infoList = data.optJSONArray("InfoList") ?: data.optJSONObject("InfoList")?.optJSONArray("list") ?: data.optJSONArray("infoList")
            ?: throw IllegalStateException("123 分享列表响应不完整，请刷新重试")
        val items = mutableListOf<Pan123ShareFileItem>()
        for (i in 0 until infoList.length()) {
            val f = infoList.getJSONObject(i)
            items.add(
                Pan123ShareFileItem(
                    fileId = f.optString("FileId", ""),
                    fileName = f.optString("FileName", ""),
                    type = f.optInt("Type", 0),
                    size = f.optLong("Size", 0),
                    etag = f.optString("Etag", ""),
                    s3keyFlag = f.optString("S3KeyFlag", ""),
                    storageNode = f.optString("StorageNode", ""),
                ),
            )
        }
        // total 只在服务端给出时可信；缺失时不要用首页条数顶替，否则分页会提前结束
        Pan123ShareListing(files = items, total = data.optInt("total", data.optInt("Total", 0)))
    }

    /**
     * 转存分享文件 — 与 wenxi 一致，全部走分享节点上的 copy/save 任务接口。
     *
     * 旧版 `/b/api/copySaveFiles` 通道已删除：它只在缺少 `S3KeyFlag` 时兜底，
     * 而现代分享响应都带节点信息，两套并存只会让失败时的报错互相掩盖。
     */
    suspend fun copySaveFiles(
        shareKey: String,
        sharePwd: String?,
        files: List<Pan123ShareFileItem>,
        targetFolderId: String,
    ): Result<Boolean> = runCatching {
        require(files.isNotEmpty()) { "files 不能为空" }
        files.forEach { file ->
            require(file.s3keyFlag.isNotBlank()) { "123 分享文件缺少存储节点，请重新打开分享后重试" }
            copySaveModern(shareKey, sharePwd.orEmpty(), file, targetFolderId)
        }
        true
    }

    private suspend fun copySaveModern(shareKey: String, password: String, file: Pan123ShareFileItem, target: String) {
        val node = file.s3keyFlag.substringBefore('-')
        require(Regex("[A-Za-z0-9]+").matches(node)) { "123 分享节点无效" }
        val base = "https://$node.mshare.123pan.cn/b/api/restful/goapi/v1/file/copy/save"
        suspend fun request(url: String, payload: JSONObject?, retry: Boolean = true): JSONObject {
            val expected = authToken.orEmpty().removePrefix("Bearer ")
            val builder = Request.Builder().url(url)
                .header("Authorization", "Bearer $expected").header("LoginUuid", loginUuid())
                .header("platform", "web").header("User-Agent", "FluxPlayer")
            if (payload == null) builder.get() else builder.post(payload.toString().toRequestBody(jsonMediaType))
            val json = JSONObject(executeRequest(builder.build()))
            if (json.optInt("code") in setOf(401, 20101) && retry && refreshSession(expected)) return request(url, payload, false)
            check(json.optInt("code", -1) == 0) { json.optString("message", "123 转存失败") }
            return json.optJSONObject("data") ?: error("123 转存响应不完整")
        }
        val item = JSONObject().put("fileID", file.fileId.toLong()).put("fileId", file.fileId.toLong())
            .put("size", file.size).put("etag", file.etag).put("type", file.type)
            .put("parentFileID", target.toLong()).put("parentFileId", target.toLong()).put("fileName", file.fileName)
            .put("driveID", 0).put("driveId", 0).put("s3keyFlag", file.s3keyFlag).put("S3KeyFlag", file.s3keyFlag).put("StorageNode", file.storageNode)
        val response = request(
            base,
            JSONObject().put("fileList", JSONArray().put(item)).put("shareKey", shareKey)
                .put("sharePwd", password).put("currentLevel", 1).put("superAdmin", JSONObject.NULL),
        )
        val task = response.optString("taskID").also { check(it.isNotBlank() && it != "0") { "123 未返回转存任务编号" } }
        val taskUrl = "$base/get".toHttpUrl().newBuilder().addQueryParameter("taskID", task).build().toString()
        repeat(30) {
            val status = request(taskUrl, null)
            val state = status.optString("state").lowercase()
            check(state !in setOf("failed", "error", "cancelled") && status.optInt("status") !in setOf(4, 5, -1) && status.optInt("error_code") == 0) { "123 转存任务失败" }
            val finished = status.optBoolean("finished") ||
                status.optInt("status") in setOf(2, 3) ||
                state in setOf("success", "done", "2") ||
                listOf("newFileId", "FileId", "fileId").any { key -> status.optString(key).isNotBlank() }
            if (finished) return
            kotlinx.coroutines.delay(1000)
        }
        error("123 转存任务超时，请刷新目标目录确认，避免重复提交")
    }

    // endregion
}
