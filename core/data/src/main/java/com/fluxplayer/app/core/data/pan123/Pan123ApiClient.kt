package com.fluxplayer.app.core.data.pan123

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.fluxplayer.app.core.data.BaseCloudApiClient
import com.fluxplayer.app.core.data.CloudHttpClient
import com.fluxplayer.app.core.data.cloud.CloudListGate
import com.fluxplayer.app.core.data.cloud.CloudRateLimitException
import com.fluxplayer.app.core.data.security.CloudTokenExpiry
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.data.webdav.readCancellable
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * 123 云盘客户端（单账号模式，接口与签名完全对齐 123Pan-Android）。
 *
 * - 主通道：https://api.123278.com/api（platform=android, app-version=3200, x-app-version=3.2.0, x-channel=1007）
 * - 辅助通道：webApi（yun.123pan.com/b/api）与 webDetail（api.123278.com/b/api）
 * - 签名：Pan123ApiSigner（北京时间 UTC+8、CRC32 十进制、URL query 签名）
 */
class Pan123ApiClient(
    client: OkHttpClient = CloudHttpClient.DEFAULT,
) : BaseCloudApiClient(client) {

    companion object {
        private const val TAG = "Pan123Api"
        private val RATE_LIMIT_CODES = setOf(429, 100011)
        private val TRASH_SUCCESS_CODES = setOf(0, 1, 200)
        private val CLEAR_TRASH_SUCCESS_CODES = setOf(0, 200, 7301)
        private val SHARE_HOST_REGEX = Regex(
            "https?://(?:[A-Za-z0-9-]+\\.)*(?:123pan\\.(?:com|cn)|123\\d+\\.(?:com|cn))/(?:s|ps|123pan)/([0-9a-zA-Z_-]+)(?:\\.html)?([^\\s]*)",
            RegexOption.IGNORE_CASE,
        )
        private val sessionRefreshLock = Mutex()
        private val secureRandom = SecureRandom()

        fun shareUrl(shareKey: String, password: String): String {
            val key = shareKey.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringAfterLast('/')
                .removeSuffix(".html")
            val base = "https://www.123865.com/s/$key"
            return if (password.isBlank()) base else "$base?pwd=$password"
        }
    }

    // region ==================== 会话状态 ====================

    @Volatile
    private var authToken: String? = null
    private var sessionPreferences: SharedPreferences? = null
    private val listingGate = CloudListGate(600)

    fun configureSession(context: Context) {
        sessionPreferences = context.applicationContext.getSharedPreferences("pan123", Context.MODE_PRIVATE)
    }

    fun setToken(token: String?) {
        this.authToken = token
    }

    fun setTokenDirectly(token: String) {
        this.authToken = token
    }

    fun getToken(): String? = authToken

    private fun rawToken(): String = authToken.orEmpty().removePrefix("Bearer ").trim()

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun buildSignedUrl(
        profile: Pan123Config.Profile,
        path: String,
        query: Map<String, String> = emptyMap(),
    ): String {
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val random = secureRandom.nextInt(10_000_000).toLong()
        val signed = Pan123ApiSigner.signed(
            now = System.currentTimeMillis(),
            random = random,
            path = "${profile.apiPath}$normalizedPath",
            platform = profile.platform,
            signVersion = profile.signVersion,
            fractionalTimestamp = true,
        )
        val all = LinkedHashMap<String, String>(query.size + 1)
        all.putAll(query)
        all[signed.key] = signed.value
        val encoded = all.entries.joinToString("&") { (k, v) -> "${encodeQuery(k)}=${encodeQuery(v)}" }
        return "${profile.apiBase}$normalizedPath?$encoded"
    }

    private fun Request.Builder.applyCommonHeaders(
        profile: Pan123Config.Profile,
        token: String?,
        includeJsonContentType: Boolean = false,
    ): Request.Builder {
        header("platform", profile.platform)
        header("origin", profile.origin)
        header("referer", profile.referer)
        header("accept", "application/json, text/plain, */*")
        header("accept-language", "zh-CN")
        header("app-version", Pan123Config.SIGN_VERSION)
        header("x-app-version", Pan123Config.APP_VERSION)
        header("x-channel", Pan123Config.CHANNEL)
        if (!token.isNullOrBlank()) {
            header("Authorization", "Bearer $token")
        }
        Pan123DeviceIdentity.headers().forEach { (k, v) -> header(k, v) }
        if (includeJsonContentType) {
            header("Content-Type", "application/json;charset=UTF-8")
        }
        return this
    }

    private fun parseRetryAfterMs(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        value.toLongOrNull()?.let { return (it * 1000).coerceIn(0, 60_000) }
        val date = runCatching {
            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(value)
        }.getOrNull() ?: return null
        return (date.time - System.currentTimeMillis()).coerceIn(0, 60_000)
    }

    internal suspend fun featureRequest(
        path: String,
        body: JSONObject? = null,
        query: Map<String, String> = emptyMap(),
    ): JSONObject {
        val normalized = if (path.startsWith("/")) path else "/$path"
        val root = executeSigned(
            method = if (body == null) "GET" else "POST",
            path = normalized,
            query = query,
            body = body,
            profile = Pan123Config.APP_PROFILE,
        )
        val code = root.optInt("code", -1)
        if (code != 0 && code != 200) {
            throw Pan123ApiException(root.optString("message").ifBlank { "123 云盘请求失败（$code）" }, code)
        }
        return root
    }

    private suspend fun apiGet(
        path: String,
        query: Map<String, String> = emptyMap(),
        profile: Pan123Config.Profile = Pan123Config.APP_PROFILE,
        allowSessionRefresh: Boolean = true,
    ): JSONObject? {
        val root = executeSigned("GET", path, query, null, profile, allowSessionRefresh)
        val code = root.optInt("code", 0)
        if (code != 0 && code != 200) {
            throw Pan123ApiException(root.optString("message").ifBlank { "123 接口错误（$code）" }, code)
        }
        return root.optJSONObject("data")
    }

    private suspend fun apiPost(
        path: String,
        body: JSONObject,
        profile: Pan123Config.Profile = Pan123Config.APP_PROFILE,
        allowSessionRefresh: Boolean = true,
    ): JSONObject? {
        val root = executeSigned("POST", path, emptyMap(), body, profile, allowSessionRefresh)
        val code = root.optInt("code", 0)
        if (code != 0 && code != 200) {
            throw Pan123ApiException(root.optString("message").ifBlank { "123 接口错误（$code）" }, code)
        }
        return root.optJSONObject("data")
    }

    private suspend fun apiPostEnvelope(
        path: String,
        body: JSONObject,
        profile: Pan123Config.Profile = Pan123Config.APP_PROFILE,
    ): JSONObject = executeSigned("POST", path, emptyMap(), body, profile, allowSessionRefresh = true)

    private suspend fun executeSigned(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        body: JSONObject? = null,
        profile: Pan123Config.Profile = Pan123Config.APP_PROFILE,
        allowSessionRefresh: Boolean = true,
        retriedRateLimit: Boolean = false,
    ): JSONObject {
        val initial = rawToken()
        if (allowSessionRefresh && initial.isNotEmpty() &&
            sessionPreferences?.getSecret("pan123", "token")?.removePrefix("Bearer ") == initial &&
            CloudTokenExpiry.needsRefresh(CloudTokenExpiry.fromToken(initial))
        ) {
            runCatching { refreshSession(initial) }
        }
        val expected = rawToken()
        if (expected.isEmpty()) throw Pan123ApiException("123 未登录，请先登录", 401)
        val url = buildSignedUrl(profile, path, query)
        val request = Request.Builder()
            .url(url)
            .applyCommonHeaders(profile, expected, includeJsonContentType = body != null)
            .apply {
                when (method) {
                    "GET" -> get()
                    "POST" -> post((body?.toString() ?: "{}").toRequestBody(jsonMediaType))
                    else -> throw IllegalArgumentException("Unsupported method $method")
                }
            }
            .build()

        val (retryAfter, httpCode, text) = executeRequestWithResponse(request) { response ->
            Triple(response.header("Retry-After"), response.code, response.body?.string().orEmpty())
        }
        val root = try {
            JSONObject(text)
        } catch (error: Exception) {
            if (httpCode == 429) throw CloudRateLimitException(parseRetryAfterMs(retryAfter))
            throw Pan123ApiException("123 接口返回异常（HTTP $httpCode）", httpCode)
        }
        val code = root.optInt("code", 0)
        val message = root.optString("message").orEmpty()

        if (httpCode == 401 || httpCode == 403 || code == 401 || code == 403 || code == 20101) {
            if (allowSessionRefresh && refreshSession(expected)) {
                return executeSigned(method, path, query, body, profile, allowSessionRefresh = false, retriedRateLimit = retriedRateLimit)
            }
            throw Pan123ApiException("123 登录已失效，请重新登录", 401)
        }

        val isVerifyCode = code == Pan123ApiException.CODE_NEED_VERIFY ||
            code == Pan123ApiException.CODE_VERIFY_REJECTED
        val hardRateLimit = httpCode == 429 || code in RATE_LIMIT_CODES
        val softRateLimit = !isVerifyCode && (message.contains("频繁") || message.contains("稍后"))
        if (hardRateLimit || softRateLimit) {
            if (!retriedRateLimit) {
                delay(parseRetryAfterMs(retryAfter) ?: 1200L)
                return executeSigned(method, path, query, body, profile, allowSessionRefresh, retriedRateLimit = true)
            }
            if (hardRateLimit) {
                throw CloudRateLimitException(parseRetryAfterMs(retryAfter))
            }
        }

        if (httpCode >= 400) {
            throw Pan123ApiException(message.ifBlank { "123 接口返回异常（HTTP $httpCode）" }, httpCode)
        }
        return root
    }

    private suspend fun refreshSession(expected: String): Boolean = sessionRefreshLock.withLock {
        val prefs = sessionPreferences ?: return@withLock false
        val stored = prefs.getSecret("pan123", "token").orEmpty().removePrefix("Bearer ")
        if (stored.isNotBlank() && stored != expected) {
            authToken = "Bearer $stored"
            return@withLock true
        }
        if (prefs.getBoolean("auto_login_blocked", false)) return@withLock false
        val passport = prefs.getSecret("pan123", "passport").orEmpty()
        val password = prefs.getSecret("pan123", "password").orEmpty()
        if (passport.isBlank() || password.isBlank()) return@withLock false

        val candidate = Pan123ApiClient(client).also { it.sessionPreferences = prefs }
        val outcome = candidate.loginOutcome(passport, password)
        if (outcome !is Pan123LoginOutcome.Ok) {
            prefs.edit().putBoolean("auto_login_blocked", true).apply()
            return@withLock false
        }
        val token = outcome.result.token
        prefs.edit()
            .putSecret("pan123", "token", token)
            .putLong("refresh_token_expire_time", outcome.result.refreshTokenExpireTime)
            .putBoolean("auto_login_blocked", false)
            .apply()
        authToken = "Bearer $token"
        Pan123AuthProvider.authorization = "Bearer $token"
        true
    }

    // endregion

    // region ==================== 登录与风控验证 ====================

    private suspend fun executeLoginPost(url: String, body: JSONObject): Pair<Int, String> {
        val request = Request.Builder()
            .url(url)
            .applyCommonHeaders(Pan123Config.APP_PROFILE, token = null, includeJsonContentType = true)
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        return client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request)
            .readCancellable { response ->
                response.code to response.body?.string().orEmpty()
            }
    }

    private suspend fun executeLoginGet(url: String): Pair<Int, String> {
        val request = Request.Builder()
            .url(url)
            .applyCommonHeaders(Pan123Config.APP_PROFILE, token = null)
            .get()
            .build()
        return client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request)
            .readCancellable { response ->
                response.code to response.body?.string().orEmpty()
            }
    }

    /** 账密登录（支持手机号 type=1 与邮箱 type=2），返回 Ok / NeedVerify / Failure。 */
    suspend fun loginOutcome(passport: String, password: String): Pan123LoginOutcome {
        val account = passport.trim()
        if (account.isEmpty() || password.isEmpty()) {
            return Pan123LoginOutcome.Failure("请输入 123 账号和密码")
        }
        if (account.length > 254 || password.length > 256) {
            return Pan123LoginOutcome.Failure("账号或密码过长")
        }
        return try {
            val body = JSONObject().apply {
                if (account.contains('@')) {
                    put("mail", account)
                    put("password", password)
                    put("type", 2)
                    put("operateType", 2)
                } else {
                    put("passport", account)
                    put("password", password)
                    put("type", 1)
                }
                put("remember", true)
                put("gray", true)
            }
            val (status, text) = executeLoginPost("${Pan123Config.LOGIN_BASE}/user/sign_in", body)
            val outcome = parsePan123LoginOutcome(status, text, account)
            if (outcome is Pan123LoginOutcome.Ok) {
                authToken = "Bearer ${outcome.result.token}"
            }
            outcome
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Pan123LoginOutcome.Failure(error.message ?: "网络异常，请稍后重试")
        }
    }

    /** 登录安全验证发短信（免签名，operation=15）。 */
    suspend fun sendLoginSmsCode(passport: String, captcha: String) {
        val body = JSONObject().apply {
            put("operation", Pan123ApiException.OPERATION_LOGIN)
            put("passport", passport.trim())
            put("platformAttr", "web")
            put("captcha", captcha)
            put("sceneId", Pan123ApiException.VERIFY_SCENE_ID)
        }
        val (status, text) = executeLoginPost("${Pan123Config.LOGIN_BASE}/user/get_vCodeV2", body)
        val root = runCatching { JSONObject(text) }.getOrElse {
            throw Pan123ApiException("发送验证码失败（HTTP $status）", status)
        }
        val code = root.optInt("code", 0)
        if (status in 200..299 && (code == 0 || code == 200)) return
        val message = root.optString("message").orEmpty()
        if (code == 11003) throw Pan123ApiException("安全校验未通过，请重试", code)
        throw Pan123ApiException(message.ifBlank { "发送验证码失败（$code）" }, code)
    }

    /** 登录安全验证校验短信（免签名，operation=15）。 */
    suspend fun checkLoginSmsCode(passport: String, vCode: String) {
        val query = "operation=${Pan123ApiException.OPERATION_LOGIN}" +
            "&passport=${encodeQuery(passport.trim())}" +
            "&vCode=${encodeQuery(vCode.trim())}&verifyType=0"
        val (status, text) = executeLoginGet("${Pan123Config.LOGIN_BASE}/v_code/check?$query")
        val root = runCatching { JSONObject(text) }.getOrElse {
            throw Pan123ApiException("验证失败（HTTP $status）", status)
        }
        val code = root.optInt("code", 0)
        if (status in 200..299 && (code == 0 || code == 200)) return
        val message = root.optString("message").orEmpty()
        if (code == Pan123ApiException.CODE_VERIFY_REJECTED) {
            throw Pan123ApiException("验证码错误，请重新输入", code)
        }
        throw Pan123ApiException(message.ifBlank { "验证失败（$code）" }, code)
    }

    /** 安全验证通过后短信登录（type=3）。 */
    suspend fun loginWithVCode(passport: String, vCode: String): Pan123LoginOutcome {
        val account = passport.trim()
        val codeValue = vCode.trim()
        if (account.isEmpty() || codeValue.isEmpty()) {
            return Pan123LoginOutcome.Failure("请输入短信验证码")
        }
        if (account.contains('@')) {
            return Pan123LoginOutcome.Failure("邮箱账号暂不支持短信安全验证，请先在官方客户端完成验证后重试")
        }
        return try {
            val body = JSONObject().apply {
                put("passport", account)
                put("v_code", codeValue)
                put("type", 3)
                put("remember", true)
                put("gray", true)
            }
            val (status, text) = executeLoginPost("${Pan123Config.LOGIN_BASE}/user/sign_in", body)
            val outcome = parsePan123LoginOutcome(status, text, account)
            when (outcome) {
                is Pan123LoginOutcome.Ok -> {
                    authToken = "Bearer ${outcome.result.token}"
                    outcome
                }
                is Pan123LoginOutcome.NeedVerify -> Pan123LoginOutcome.Failure("安全验证未通过，请重新获取验证码")
                is Pan123LoginOutcome.Failure -> outcome
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Pan123LoginOutcome.Failure(error.message ?: "网络异常，请稍后重试")
        }
    }

    /** 兼容旧调用：账密登录并返回 Result<LoginResult>。 */
    suspend fun login(passport: String, password: String): Result<LoginResult> = runCatching {
        when (val outcome = loginOutcome(passport, password)) {
            is Pan123LoginOutcome.Ok -> outcome.result
            is Pan123LoginOutcome.NeedVerify -> throw Pan123ApiException("需要短信安全验证", Pan123ApiException.CODE_NEED_VERIFY)
            is Pan123LoginOutcome.Failure -> throw Pan123ApiException(outcome.message)
        }
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun loginVerified(passport: String, password: String): Result<LoginResult> = runCatching {
        val result = login(passport, password).getOrThrow()
        val identity = getUserInfo(allowSessionRefresh = false).getOrThrow()
        check(identity.uid > 0) { "123 未返回有效账号标识，请重新登录" }
        result.copy(userId = identity.uid.toString())
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun verifyImportedToken(token: String): Result<Pan123UserInfo> = runCatching {
        setTokenDirectly(token)
        val identity = getUserInfo(allowSessionRefresh = false).getOrThrow()
        check(identity.uid > 0) { "123 未返回有效账号标识，请重新登录" }
        identity
    }.onFailure { if (it is CancellationException) throw it }

    /** 已登录态的 11000/5002 安全验证发短信（如彻底删除 operation=11、踢设备 operation=6）。 */
    suspend fun sendVerifySmsCode(passport: String, captcha: String, operation: Int) {
        apiPost(
            "/user/get_vCodeV2",
            JSONObject().apply {
                put("operation", operation)
                put("passport", passport.trim())
                put("platformAttr", "web")
                put("captcha", captcha)
                put("sceneId", Pan123ApiException.VERIFY_SCENE_ID)
            },
        )
    }

    /** 已登录态校验安全验证短信。 */
    suspend fun checkVerifySmsCode(passport: String, vCode: String, operation: Int) {
        apiGet(
            "/v_code/check",
            linkedMapOf(
                "operation" to operation.toString(),
                "passport" to passport.trim(),
                "vCode" to vCode.trim(),
                "verifyType" to "0",
            ),
        )
    }

    // endregion

    // region ==================== 文件列表、详情与写操作 ====================

    suspend fun listFiles(
        parentFileId: String = "0",
        page: Int = 1,
        orderBy: String = "file_name",
        orderDirection: String = "asc",
        searchData: String = "",
        next: String? = null,
        fileTypeFilter: Int? = null,
    ): Result<Pan123ListResult> = runCatching {
        listingGate.run {
            val query = linkedMapOf(
                "driveId" to "0",
                "limit" to if (searchData.isBlank()) Pan123Config.PAGE_LIMIT.toString() else "200",
                "next" to "0",
                "orderBy" to orderBy,
                "orderDirection" to orderDirection,
                "parentFileId" to parentFileId,
                "trashed" to "false",
            )
            if (searchData.isNotBlank()) {
                query["page"] = page.toString()
                query["searchData"] = searchData.trim()
            } else {
                query["Page"] = page.toString()
                query["event"] = "homeListFile"
                query["operateType"] = "4"
            }
            if (fileTypeFilter != null) {
                query["fileTypes[]"] = fileTypeFilter.toString()
            }

            val data = apiGet("/file/list/new", query)
                ?: throw Pan123ApiException("123 文件列表未返回数据")
            val infoList = data.optJSONArray("InfoList")
                ?: data.optJSONObject("InfoList")?.optJSONArray("list")
                ?: data.optJSONArray("infoList")
                ?: data.optJSONArray("fileList")
                ?: JSONArray()
            val items = (0 until infoList.length()).map { i -> parseFileItem(infoList.getJSONObject(i)) }
            val rawNext = data.optString("Next").ifBlank { data.optString("next", "-1") }
            val lastPage = rawNext.trim() == "-1"
            Pan123ListResult(
                items = items,
                nextCursor = null,
                explicitHasMore = items.isNotEmpty() && !lastPage,
            )
        }
    }.onFailure { if (it is CancellationException) throw it }

    /** 按 fileId 查单个文件元数据（POST /file/info）。 */
    suspend fun getFileInfo(fileId: String): Result<Pan123FileItem?> = runCatching {
        getFilesByIds(listOf(fileId)).getOrThrow().firstOrNull()
    }.onFailure { if (it is CancellationException) throw it }

    /** 按 fileId 批量查元数据（每批 33 个，避免服务端截断）。 */
    suspend fun getFilesByIds(fileIds: List<String>): Result<List<Pan123FileItem>> = runCatching {
        if (fileIds.isEmpty()) return@runCatching emptyList()
        val byId = LinkedHashMap<String, Pan123FileItem>()
        for (batch in fileIds.chunked(33)) {
            val body = JSONObject().put(
                "fileIdList",
                JSONArray().apply {
                    batch.forEach { id -> put(JSONObject().put("fileId", id.toLongOrNull() ?: 0L)) }
                },
            )
            val data = apiPost("/file/info", body) ?: continue
            val rows = data.optJSONArray("InfoList")
                ?: data.optJSONArray("infoList")
                ?: data.optJSONArray("fileList")
                ?: continue
            for (i in 0 until rows.length()) {
                val item = parseFileItem(rows.getJSONObject(i))
                if (item.fileId.isNotBlank() && item.trashedAt.isBlank()) {
                    byId[item.fileId] = item
                }
            }
        }
        fileIds.mapNotNull { byId[it] }
    }.onFailure { if (it is CancellationException) throw it }

    private fun parseFileItem(item: JSONObject): Pan123FileItem {
        val resolvedParentId = listOf("ParentFileId", "parentFileId", "Pid", "pid")
            .firstNotNullOfOrNull { key ->
                item.opt(key)?.takeIf { it != JSONObject.NULL }?.let { rawId ->
                    runCatching { parsePan123FileId(rawId) }.getOrNull()
                }
            }
            .orEmpty()
        return Pan123FileItem(
            fileId = parsePan123FileId(item.get("FileId")),
            fileName = item.optString("FileName", "未命名文件"),
            type = item.optInt("Type", 0),
            size = item.optLong("Size", 0L),
            category = item.optInt("Category", 0),
            etag = listOf("Etag", "etag").firstNotNullOfOrNull { k ->
                item.optString(k).takeIf { it.isNotBlank() && it != "null" }
            }.orEmpty(),
            s3keyFlag = listOf("S3KeyFlag", "s3KeyFlag", "s3keyFlag", "S3keyFlag").firstNotNullOfOrNull { k ->
                item.optString(k).takeIf { it.isNotBlank() && it != "null" }
            }.orEmpty(),
            downloadUrl = listOf("DownloadUrl", "downloadUrl", "DownloadURL").firstNotNullOfOrNull { k ->
                item.optString(k).takeIf { it.isNotBlank() && it != "null" }
            }.orEmpty(),
            createAt = item.optString("CreateAt", ""),
            trashedAt = item.optString("TrashedAt").ifBlank { item.optString("TrashAt", "") },
            starredStatus = item.optInt("StarredStatus", 0),
            thumbnailUrl = thumbnailUrl(item),
            raw = item,
            parentFileId = resolvedParentId,
            directLink = item.optInt("DirectLink", 0),
            updateAt = item.optString("UpdateAt", ""),
        )
    }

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

    suspend fun createFolder(name: String, parentFileId: String = "0"): Result<Boolean> = runCatching {
        val body = JSONObject().apply {
            put("fileName", name)
            put("parentFileId", parentFileId.toLongOrNull() ?: 0L)
            put("driveId", 0)
            put("etag", "")
            put("size", 0)
            put("type", 1)
            put("duplicate", 1)
            put("NotReuse", true)
        }
        val data = apiPost("/file/upload_request", body)
            ?: throw Pan123ApiException("创建文件夹失败：接口未返回数据")
        val info = data.optJSONObject("Info") ?: data.optJSONObject("info")
        val dirId = info?.optLong("FileId", 0L)?.takeIf { it > 0L }
            ?: info?.optLong("FileID", 0L)?.takeIf { it > 0L }
            ?: data.optLong("fileID", 0L).takeIf { it > 0L }
            ?: data.optLong("fileId", 0L)
        check(dirId > 0L) { "123 未确认文件夹创建" }
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun renameFile(fileId: String, newName: String): Result<Boolean> = runCatching {
        val body = JSONObject().apply {
            put("fileId", fileId.toLongOrNull() ?: 0L)
            put("fileName", newName)
            put("driveId", 0)
        }
        apiPost("/file/rename", body)
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun moveFile(fileId: String, parentFileId: String): Result<Boolean> =
        moveFiles(listOf(fileId), parentFileId)

    suspend fun moveFiles(fileIds: List<String>, parentFileId: String): Result<Boolean> = runCatching {
        require(fileIds.isNotEmpty()) { "请先选择文件" }
        val body = JSONObject().apply {
            put(
                "fileIdList",
                JSONArray().apply {
                    fileIds.forEach { id -> put(JSONObject().put("FileId", id.toLongOrNull() ?: 0L)) }
                },
            )
            put("parentFileId", parentFileId)
            put("operatePlace", 1)
            put("event", "fileMove")
            put("RequestSource", JSONObject.NULL)
        }
        apiPost("/file/mod_pid", body)
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 移入回收站（服务端返回 0/1/200 均视为成功）。 */
    suspend fun trashFile(items: List<Pan123FileItem>): Result<Boolean> =
        trashFileIds(items.map { it.fileId })

    suspend fun trashFileIds(fileIds: List<String>): Result<Boolean> = runCatching {
        if (fileIds.isEmpty()) return@runCatching true
        val body = JSONObject().apply {
            put(
                "fileTrashInfoList",
                JSONArray().apply {
                    fileIds.forEach { id -> put(JSONObject().put("fileId", id.toLongOrNull() ?: 0L)) }
                },
            )
            put("driveId", 0)
            put("event", "intoRecycle")
            put("operation", true)
            put("operatePlace", 1)
            put("RequestSource", JSONObject.NULL)
        }
        val root = apiPostEnvelope("/file/trash", body)
        val code = root.optInt("code", -1)
        if (code !in TRASH_SUCCESS_CODES) {
            throw Pan123ApiException(root.optString("message").ifBlank { "删除失败（$code）" }, code)
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    /**
     * 批量云端复制：POST yun.123pan.com/b/api/restful/goapi/v1/file/copy/async + 轮询任务。
     * 改进 123Pan-Android 的局限：文件夹允许空 etag，非文件夹缺少 etag 时自动通过 /file/info 回源补全。
     */
    suspend fun copyFiles(files: List<Pan123FileItem>, targetParentId: String): Result<Boolean> = runCatching {
        require(files.isNotEmpty()) { "请先选择文件" }
        val needBackfill = files.filter { !it.isDirectory && it.etag.isBlank() }.map { it.fileId }
        val backfilled = if (needBackfill.isNotEmpty()) {
            getFilesByIds(needBackfill).getOrDefault(emptyList()).associateBy { it.fileId }
        } else {
            emptyMap()
        }
        val resolved = files.map { file -> backfilled[file.fileId] ?: file }
        val missing = resolved.count { !it.isDirectory && it.etag.isBlank() }
        require(missing == 0) { "有 $missing 个文件缺少校验信息（etag），请刷新列表后重试" }
        val body = JSONObject().apply {
            put(
                "fileList",
                JSONArray().apply {
                    resolved.forEach { file ->
                        put(
                            JSONObject().apply {
                                put("fileId", file.fileId.toLongOrNull() ?: 0L)
                                put("size", file.size)
                                put("etag", file.etag)
                                put("type", if (file.isDirectory) 1 else 0)
                                put("parentFileId", file.parentFileId.toLongOrNull() ?: 0L)
                                put("fileName", file.fileName)
                            },
                        )
                    }
                },
            )
            put("targetFileId", targetParentId.toLongOrNull() ?: 0L)
        }
        val data = apiPost("/restful/goapi/v1/file/copy/async", body, Pan123Config.WEB_API_PROFILE)
            ?: return@runCatching true
        val mode = data.optLong("mode", data.optLong("Mode", 0L))
        if (mode == 2L) return@runCatching true
        val taskId = data.optString("taskId").ifBlank { data.optString("TaskId").ifBlank { data.optString("taskID") } }
        if (taskId.isBlank()) throw Pan123ApiException("复制接口未返回任务 ID")
        repeat(30) {
            delay(500)
            val task = runCatching {
                apiGet(
                    "/restful/goapi/v1/file/copy/task",
                    linkedMapOf("taskId" to taskId),
                    Pan123Config.WEB_API_PROFILE,
                )
            }.getOrNull() ?: return@repeat
            when (task.optLong("status", task.optLong("Status", 0L))) {
                2L -> return@runCatching true
                0L, 1L -> Unit
                else -> throw Pan123ApiException(task.optString("reason").ifBlank { task.optString("Reason", "复制失败") })
            }
        }
        throw Pan123ApiException("复制任务仍在处理中，请稍后刷新查看")
    }.onFailure { if (it is CancellationException) throw it }

    // endregion

    // region ==================== 回收站 ====================

    suspend fun listTrash(page: Int = 1): Result<Pan123ListResult> = runCatching {
        val query = linkedMapOf(
            "driveId" to "0",
            "limit" to "100",
            "next" to "0",
            "orderBy" to "update_time",
            "orderDirection" to "desc",
            "parentFileId" to "0",
            "trashed" to "true",
            "Page" to page.toString(),
            "event" to "recycleListFile",
            "operateType" to "4",
        )
        val data = apiGet("/file/list/new", query) ?: throw Pan123ApiException("回收站接口未返回数据")
        val infoList = data.optJSONArray("InfoList")
            ?: data.optJSONArray("infoList")
            ?: data.optJSONArray("fileList")
            ?: JSONArray()
        val items = (0 until infoList.length()).map { i -> parseFileItem(infoList.getJSONObject(i)) }
        val next = data.optString("Next", "-1").trim()
        Pan123ListResult(items = items, nextCursor = null, explicitHasMore = items.isNotEmpty() && next != "-1")
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun restoreTrash(fileIds: List<String>): Result<Boolean> = runCatching {
        if (fileIds.isEmpty()) return@runCatching true
        val body = JSONObject().apply {
            put(
                "fileTrashInfoList",
                JSONArray().apply {
                    fileIds.forEach { id -> put(JSONObject().put("fileId", id.toLongOrNull() ?: 0L)) }
                },
            )
            put("driveId", 0)
            put("event", "recycleRestore")
            put("operation", false)
            put("operatePlace", 1)
            put("RequestSource", JSONObject.NULL)
        }
        val root = apiPostEnvelope("/file/trash", body)
        val code = root.optInt("code", -1)
        if (code !in TRASH_SUCCESS_CODES) {
            throw Pan123ApiException(root.optString("message").ifBlank { "还原失败（$code）" }, code)
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun deleteForever(fileIds: List<String>, vCode: String = ""): Result<Boolean> = runCatching {
        if (fileIds.isEmpty()) return@runCatching true
        val body = JSONObject().apply {
            if (vCode.isNotBlank()) put("vCode", vCode)
            put(
                "fileIdList",
                JSONArray().apply {
                    fileIds.forEach { id -> put(JSONObject().put("fileId", id.toLongOrNull() ?: 0L)) }
                },
            )
            put("operatePlace", 1)
            put("event", "recycleDelete")
            put("RequestSource", JSONObject.NULL)
        }
        val root = apiPostEnvelope("/file/delete", body)
        val code = root.optInt("code", -1)
        if (code !in TRASH_SUCCESS_CODES) {
            throw Pan123ApiException(root.optString("message").ifBlank { "彻底删除失败（$code）" }, code)
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun clearTrash(vCode: String = ""): Result<Boolean> = runCatching {
        val body = JSONObject().apply {
            if (vCode.isNotBlank()) put("vCode", vCode)
        }
        val root = apiPostEnvelope("/file/trash_delete_all", body)
        val code = root.optInt("code", -1)
        if (code !in CLEAR_TRASH_SUCCESS_CODES) {
            throw Pan123ApiException(root.optString("message").ifBlank { "清空回收站失败（$code）" }, code)
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    // endregion

    // region ==================== 直链空间 & 文件夹统计 ====================

    suspend fun enableDirectLink(fileId: String): Result<Boolean> = runCatching {
        apiPost("/cdn-link/enable", JSONObject().put("fileID", fileId.toLongOrNull() ?: 0L))
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun disableDirectLink(fileId: String): Result<Boolean> = runCatching {
        apiPost("/cdn-link/disable", JSONObject().put("fileID", fileId.toLongOrNull() ?: 0L))
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun shortDirectLink(fileId: String): Result<String> = runCatching {
        val body = JSONObject().apply {
            put("fileIds", JSONArray().put(fileId.toLongOrNull() ?: 0L))
            put("linkType", 1)
        }
        val data = apiPost("/restful/goapi/v1/cdnLink/links", body)
            ?: throw Pan123ApiException("短链接口未返回数据")
        val list = data.optJSONArray("list") ?: throw Pan123ApiException("短链接口未返回目标文件")
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("fileId") == fileId || item.optLong("fileId").toString() == fileId) {
                val url = item.optString("url")
                if (url.isNotBlank()) return@runCatching url
                throw Pan123ApiException(item.optString("reason").ifBlank { "未启用直链空间或短链不可用" })
            }
        }
        throw Pan123ApiException("短链接口未返回目标文件")
    }.onFailure { if (it is CancellationException) throw it }

    /** 文件夹递归大小统计：webApi /file/details + webDetail SSE /file/detail/query。 */
    suspend fun folderStats(fileId: String): Result<Pan123FolderStats> = runCatching {
        val numericId = fileId.toLongOrNull() ?: throw Pan123ApiException("文件 ID 无效")
        val init = apiPost(
            "/restful/goapi/v1/file/details",
            JSONObject().put("file_ids", JSONArray().put(numericId)),
            Pan123Config.WEB_API_PROFILE,
        ) ?: throw Pan123ApiException("文件夹统计未返回数据")
        if (init.optBoolean("completed", false)) {
            return@runCatching parseFolderStats(init)
        }
        val taskId = init.optString("taskId").ifBlank { init.optString("TaskId") }
        if (taskId.isBlank()) throw Pan123ApiException("文件夹统计任务创建失败")

        var stats: Pan123FolderStats? = null
        withTimeout(45_000L) {
            withContext(Dispatchers.IO) {
                val token = rawToken()
                val url = buildSignedUrl(
                    Pan123Config.WEB_DETAIL_PROFILE,
                    "/restful/goapi/v1/file/detail/query",
                    linkedMapOf("taskId" to taskId),
                )
                val request = Request.Builder()
                    .url(url)
                    .applyCommonHeaders(Pan123Config.WEB_DETAIL_PROFILE, token)
                    .header("accept", "text/event-stream")
                    .header("cache-control", "no-cache")
                    .header("origin", "https://yun.123pan.cn")
                    .header("referer", "https://yun.123pan.cn/")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw Pan123ApiException("文件夹统计流连接失败（HTTP ${response.code}）", response.code)
                    }
                    val source = response.body?.source() ?: throw Pan123ApiException("统计流为空")
                    val buffer = StringBuilder()
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (buffer.isNotEmpty()) {
                                    val raw = buffer.toString()
                                    buffer.clear()
                                    val root = runCatching { JSONObject(raw) }.getOrNull()
                                    val payload = root?.optJSONObject("data") ?: root
                                    if (payload != null && payload.optBoolean("completed", false)) {
                                        stats = parseFolderStats(payload)
                                        break
                                    }
                                }
                            }
                            line.startsWith("data:") -> buffer.append(line.removePrefix("data:").trim())
                        }
                    }
                }
            }
        }
        stats ?: throw Pan123ApiException("文件夹统计未完成")
    }.onFailure { if (it is CancellationException) throw it }

    private fun parseFolderStats(obj: JSONObject): Pan123FolderStats = Pan123FolderStats(
        size = obj.optLong("totalSize", obj.optLong("TotalSize", 0L)),
        files = obj.optLong("fileNum", obj.optLong("FileNum", obj.optLong("totalFileNum", obj.optLong("TotalFileNum", 0L)))),
        dirs = obj.optLong("dirNum", obj.optLong("DirNum", obj.optLong("totalDirNum", obj.optLong("TotalDirNum", 0L)))),
    )

    // endregion

    // region ==================== 播放 / 下载直链 ====================

    /**
     * 按 fileId 取原画直链：
     * 1. etag + s3keyFlag 齐全时优先走 POST api.123278.com/b/api/v2/file/download_info（与 123Pan-Android 一致）；
     * 2. 若缺少 s3keyFlag，兜底走 POST /file/download_info + 解包跳转。
     */
    suspend fun getFileDownloadInfo(item: Pan123FileItem): Result<DownloadInfo> = runCatching {
        if (item.etag.isNotBlank() && item.s3keyFlag.isNotBlank()) {
            val body = JSONObject().apply {
                put("driveId", 0)
                put("etag", item.etag)
                put("fileId", item.fileId)
                put("s3keyFlag", item.s3keyFlag)
                put("FileName", item.fileName)
                put("Size", item.size.toString())
            }
            val data = apiPost("/v2/file/download_info", body, Pan123Config.WEB_DETAIL_PROFILE)
                ?: throw Pan123ApiException("下载信息未返回数据")
            val path = data.optString("downloadPath").ifBlank { data.optString("DownloadPath") }
            if (path.isBlank()) throw Pan123ApiException("下载信息未返回直链")
            val list = data.optJSONArray("dispatchList") ?: data.optJSONArray("DispatchList") ?: JSONArray()
            for (i in 0 until list.length()) {
                val node = list.optJSONObject(i) ?: continue
                val prefix = node.optString("prefix").ifBlank { node.optString("Prefix") }
                if (prefix.isNotBlank()) {
                    val url = "${prefix.trimEnd('/')}/${path.trimStart('/')}"
                    return@runCatching DownloadInfo(
                        url = url,
                        fileName = item.fileName,
                        size = item.size,
                        headers = buildDownloadHeaders(url),
                    )
                }
            }
            throw Pan123ApiException("下载信息未返回可用节点")
        }

        // 兜底：部分历史文件或 /file/info 未返回 s3KeyFlag 时走 /file/download_info
        val legacyBody = JSONObject().apply {
            put("driveId", 0)
            put("etag", item.etag)
            put("fileId", item.fileId.toLongOrNull() ?: 0L)
            put("s3keyFlag", item.s3keyFlag)
            put("fileName", item.fileName)
            put("size", item.size)
            put("type", item.type)
        }
        val legacyData = apiPost("/file/download_info", legacyBody, Pan123Config.APP_PROFILE)
            ?: throw Pan123ApiException("下载信息未返回数据")
        val rawUrl = legacyData.optString("DownloadUrl").ifBlank { legacyData.optString("downloadUrl") }
        if (rawUrl.isBlank() || rawUrl == "null") {
            throw Pan123ApiException("下载信息未返回直链")
        }
        val finalUrl = resolveFinalDownloadUrl(rawUrl)
        DownloadInfo(
            url = finalUrl,
            fileName = item.fileName,
            size = item.size,
            headers = buildDownloadHeaders(finalUrl),
        )
    }.onFailure { if (it is CancellationException) throw it }

    /**
     * 解析最终播放/下载直链（与 123Pan-Android 的 MediaSourceRepository 一致）：
     * 1. 若列表已返回有效直链 DownloadUrl（排除缩略图 _24_24 / trade_key），直接使用；
     * 2. 否则调用 v2/file/download_info 一次拿回真实 CDN 直链。
     */
    suspend fun getResolvedDownloadInfo(item: Pan123FileItem): Result<DownloadInfo> = runCatching {
        if (isPan123DirectMediaUrl(item.downloadUrl)) {
            return@runCatching DownloadInfo(
                url = item.downloadUrl,
                fileName = item.fileName,
                size = item.size,
                headers = buildDownloadHeaders(item.downloadUrl),
            )
        }
        getFileDownloadInfo(item).getOrThrow()
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun resolveDownloadUrlViaHead(item: Pan123FileItem): Result<String> =
        getResolvedDownloadInfo(item).map { it.url }

    suspend fun resolveFinalDownloadUrl(intermediateUrl: String): String =
        Pan123DownloadResolver(client).resolve(intermediateUrl)

    @Suppress("UNUSED_PARAMETER")
    fun buildDownloadHeaders(finalUrl: String): Map<String, String> = pan123PlaybackHeaders()

    // endregion

    // region ==================== 用户信息与账号安全 ====================

    suspend fun getUserInfo(allowSessionRefresh: Boolean = true): Result<Pan123UserInfo> = runCatching {
        val data = apiGet("/user/info", allowSessionRefresh = allowSessionRefresh)
            ?: throw Pan123ApiException("123 用户信息响应不完整")
        val permanent = data.optLong("SpacePermanentTotal", data.optLong("SpacePermanent", 0L))
        val temp = data.optLong("SpaceTemp", 0L)
        val used = data.optLong("SpaceUsed", data.optLong("UseSpace", 0L))
        val vipInfos = data.optJSONArray("UserVipDetailInfos")
        val firstVip = if (vipInfos != null && vipInfos.length() > 0) vipInfos.optJSONObject(0) else null
        Pan123UserInfo(
            nickname = data.optString("Nickname").ifBlank { data.optString("NickName", "") },
            uid = listOf("UID", "UserID", "Uid", "uid", "UserId", "userId").firstNotNullOfOrNull { key ->
                data.optLong(key, 0L).takeIf { it > 0L }
            } ?: 0L,
            spaceUsed = used,
            spacePermanent = permanent.takeIf { it > 0L } ?: data.optLong("SpaceUsedTotal", 0L),
            isVip = data.optBoolean("Vip", data.optBoolean("IsVip", false)),
            headImage = data.optString("HeadImage").ifBlank { data.optString("HeadImg", "") },
            vipDesc = firstVip?.optString("VipDesc", "") ?: "",
            vipTimeDesc = firstVip?.optString("TimeDesc", "") ?: data.optString("VipExpire", ""),
            spaceTemp = temp,
            passport = data.optString("Passport", ""),
            mail = data.optString("Mail").ifBlank { data.optString("Email", "") },
            isAuthenticated = data.optBoolean("IsAuthentication", false),
            vipLevel = data.optInt("VipLevel", 0),
            vipExpire = data.optString("VipExpire", ""),
            fileCount = data.optLong("FileCount", 0L),
            safeBoxFileId = data.optLong("SafeBoxFileId", data.optLong("safeBoxFileId", 0L)),
        )
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun modifyNickname(nickname: String): Result<Boolean> = runCatching {
        apiPost("/user/modify_info", JSONObject().put("nickname", nickname.trim()))
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 修改头像：POST /user/upload_user_photo，multipart 字段名 head-pic。 */
    suspend fun uploadAvatar(
        data: ByteArray,
        fileName: String,
        contentType: String = "image/jpeg",
    ): Result<Boolean> = runCatching {
        val token = rawToken()
        if (token.isEmpty()) throw Pan123ApiException("123 未登录，请先登录", 401)
        val url = buildSignedUrl(Pan123Config.APP_PROFILE, "/user/upload_user_photo")
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("head-pic", fileName, data.toRequestBody(contentType.toMediaType()))
            .build()
        val request = Request.Builder()
            .url(url)
            .applyCommonHeaders(Pan123Config.APP_PROFILE, token)
            .post(body)
            .build()
        val (_, httpCode, text) = executeRequestWithResponse(request) { response ->
            Triple(response.header("Retry-After"), response.code, response.body?.string().orEmpty())
        }
        val root = runCatching { JSONObject(text) }.getOrElse {
            throw Pan123ApiException("上传头像失败（HTTP $httpCode）", httpCode)
        }
        val code = root.optInt("code", 0)
        if (httpCode >= 400 || (code != 0 && code != 200)) {
            throw Pan123ApiException(root.optString("message").ifBlank { "上传头像失败（$code）" }, code)
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun sendPasswordCode(passport: String, validate: String): Result<Boolean> = runCatching {
        val data = apiPost(
            "/user/get_vcode",
            JSONObject().apply {
                put("operateType", 8)
                put("operation", 1)
                put("passport", passport.trim().toLongOrNull() ?: 0L)
                put("step", 1)
                put("validate", validate)
            },
        )
        if (data?.optBoolean("VerifyUser", false) == true) {
            throw Pan123ApiException("请先完成安全验证")
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun resetPassword(passport: String, password: String, vcode: String): Result<Boolean> = runCatching {
        apiPost(
            "/user/forget_pwd",
            JSONObject().apply {
                put("passport", passport.trim().toLongOrNull() ?: 0L)
                put("password", password)
                put("password2", password)
                put("timestamp", System.currentTimeMillis())
                put("vcode", vcode.trim())
            },
        )
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 邮箱验证码：type 1=绑定、2=解绑。 */
    suspend fun sendMailCode(mail: String, type: Int): Result<Boolean> = runCatching {
        apiPost("/get/mail_code", JSONObject().put("type", type).put("mail", mail.trim()))
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun updateEmail(mail: String, mailCode: String, type: Int): Result<Boolean> = runCatching {
        apiPost(
            "/option/mail",
            JSONObject().put("mail", mail.trim()).put("mail_code", mailCode.trim()).put("type", type),
        )
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun modifyPassportGate(): Result<Pan123ModifyPassportGate> = runCatching {
        val data = apiGet("/user/whether/modify_passport")
        Pan123ModifyPassportGate(
            allowed = data?.optBoolean("status", false) == true,
            reason = data?.optString("text", "").orEmpty().trim(),
        )
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun identifyProfile(): Result<Pan123IdentifyProfile> = runCatching {
        val data = apiGet("/identify/info")
        Pan123IdentifyProfile(
            identified = data?.optInt("identified", 0) == 1,
            certName = data?.optString("certName", "").orEmpty().trim(),
            certNo = data?.optString("certNo", "").orEmpty().trim(),
        )
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun changePassport(
        oldPassport: String,
        newPassport: String,
        certName: String = "",
        certNo: String = "",
    ): Result<Boolean> = runCatching {
        val body = JSONObject().apply {
            put("oldPassport", oldPassport.trim())
            put("newPassport", newPassport.trim())
            if (certName.isNotBlank() && certNo.isNotBlank()) {
                put("certName", certName.trim())
                put("certNo", certNo.trim())
            }
        }
        apiPost("/v2/user/modify_passport", body)
        true
    }.onFailure { if (it is CancellationException) throw it }

    // endregion

    // region ==================== 分享与转存 ====================

    fun parseShareUrl(url: String): Pair<String, String?>? {
        try {
            val match = SHARE_HOST_REGEX.find(url)
            if (match != null) {
                val key = match.groupValues[1]
                val tail = match.groupValues[2]
                val pwdPatterns = listOf(
                    Regex("[?&](?:pwd|p|password)=([0-9a-zA-Z]{1,16})", RegexOption.IGNORE_CASE),
                    Regex("(?:提取码|访问码)\\s*[:：=]?\\s*([0-9a-zA-Z]{1,16})"),
                )
                val pwd = pwdPatterns.firstNotNullOfOrNull { pattern ->
                    pattern.find(tail)?.groupValues?.get(1) ?: pattern.find(url)?.groupValues?.get(1)
                }
                return key to pwd
            }
            val normalized = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE).find(url)?.value ?: url.trim()
            val uri = java.net.URI(normalized)
            val host = uri.host?.removePrefix("www.")?.lowercase() ?: return null
            val isPanHost = Regex("^(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)*(?:123pan\\.(?:com|cn)|123\\d+\\.(?:com|cn))$").matches(host)
            if (!isPanHost) return null
            val key = uri.rawQuery?.let { query -> Regex("(?:^|&)sk=([A-Za-z0-9_-]+)").find(query)?.groupValues?.get(1) }
                ?: return null
            val pwd = Regex("(?:[?&](?:pwd|p|password)=|(?:提取码|访问码)[:：\\s=]*)([A-Za-z0-9]+)").find(url)?.groupValues?.get(1)
            return key to pwd
        } catch (e: Exception) {
            Log.e(TAG, "parseShareUrl error: ${e.message}")
            return null
        }
    }

    fun isShareUrl(text: String): Boolean = parseShareUrl(text) != null

    suspend fun getShareInfo(shareKey: String): Result<Pan123ShareInfo> = runCatching {
        val data = apiGet("/share/info", linkedMapOf("shareKey" to shareKey))
            ?: throw Pan123ApiException("分享不存在或已失效")
        Pan123ShareInfo(
            shareName = data.optString("ShareName").ifBlank { data.optString("shareName") },
            sharerName = data.optString("UserNickName").ifBlank { data.optString("userNickName") },
            sharerAvatar = data.optString("HeadImage").ifBlank { data.optString("headImage") },
            hasPwd = data.optBoolean("HasPwd", data.optBoolean("hasPwd", false)),
            expired = data.optBoolean("Expired", data.optBoolean("expired", false)),
            expiration = data.optString("Expiration").ifBlank { data.optString("expiration") },
        )
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun listShareFiles(
        shareKey: String,
        sharePwd: String?,
        parentFileId: String = "0",
        page: Int = 1,
    ): Result<Pan123ShareListing> = runCatching {
        val parentLong = parentFileId.toLongOrNull() ?: 0L
        val query = linkedMapOf(
            "limit" to "100",
            "next" to "0",
            "orderBy" to "file_name",
            "orderDirection" to "asc",
            "ParentFileId" to parentFileId,
            "Page" to page.toString(),
            "event" to "homeListFile",
            "operateType" to if (parentLong > 0L && page == 1) "4" else "1",
            "shareKey" to shareKey,
        )
        if (!sharePwd.isNullOrBlank()) query["SharePwd"] = sharePwd
        val data = listingGate.run { apiGet("/share/get", query) }
            ?: throw Pan123ApiException("分享内容为空")
        if (data.optBoolean("Expired", false)) throw Pan123ApiException("123 分享已失效")
        val infoList = data.optJSONArray("InfoList")
            ?: data.optJSONObject("InfoList")?.optJSONArray("list")
            ?: data.optJSONArray("infoList")
            ?: JSONArray()
        val items = mutableListOf<Pan123ShareFileItem>()
        for (i in 0 until infoList.length()) {
            val f = infoList.optJSONObject(i) ?: continue
            val name = f.optString("FileName").ifBlank { f.optString("fileName") }
            if (name.isBlank()) continue
            items.add(
                Pan123ShareFileItem(
                    fileId = f.optString("FileId").ifBlank { f.optString("fileId") },
                    fileName = name,
                    type = f.optInt("Type", f.optInt("type", 0)),
                    size = f.optLong("Size", f.optLong("size", 0L)),
                    etag = f.optString("Etag").ifBlank { f.optString("etag") },
                    s3keyFlag = f.optString("S3KeyFlag").ifBlank { f.optString("s3keyFlag") },
                    storageNode = f.optString("StorageNode").ifBlank { f.optString("storageNode") },
                ),
            )
        }
        val next = data.optString("Next").ifBlank { data.optString("next", "-1") }.trim()
        Pan123ShareListing(
            files = items,
            total = data.optInt("total", data.optInt("Total", 0)),
            hasMore = items.isNotEmpty() && next != "-1",
        )
    }.onFailure { if (it is CancellationException) throw it }

    /** 分享内搜索：GET https://app.share.123pan.cn/api/search/link。 */
    suspend fun searchShareFiles(
        shareKey: String,
        sharePwd: String?,
        keyword: String,
        next: String = "0",
    ): Result<Pair<List<Pan123ShareFileItem>, String>> = runCatching {
        val params = mutableListOf(
            "share_key=${encodeQuery(shareKey)}",
            "query=${encodeQuery(keyword.trim())}",
            "limit=100",
            "next=${encodeQuery(next)}",
        )
        if (!sharePwd.isNullOrBlank()) params += "share_pwd=${encodeQuery(sharePwd)}"
        val request = Request.Builder()
            .url("https://app.share.123pan.cn/api/search/link?" + params.joinToString("&"))
            .header("platform", "web")
            .header("App-Version", "3")
            .get()
            .build()
        val text = executeRequest(request)
        val root = JSONObject(text)
        if (root.optInt("code", -1) != 0) {
            throw Pan123ApiException(root.optString("message").ifBlank { "分享内搜索失败" }, root.optInt("code", -1))
        }
        val data = root.optJSONObject("data") ?: throw Pan123ApiException("分享内搜索无返回")
        val batch = data.optJSONArray("InfoList") ?: JSONArray()
        val items = (0 until batch.length()).mapNotNull { i ->
            val f = batch.optJSONObject(i) ?: return@mapNotNull null
            val name = f.optString("FileName").ifBlank { f.optString("fileName") }
            if (name.isBlank()) return@mapNotNull null
            Pan123ShareFileItem(
                fileId = f.optString("FileId").ifBlank { f.optString("fileId") },
                fileName = name,
                type = f.optInt("Type", f.optInt("type", 0)),
                size = f.optLong("Size", f.optLong("size", 0L)),
                etag = f.optString("Etag").ifBlank { f.optString("etag") },
            )
        }
        items to data.optString("Next", data.optString("next", "-1")).ifBlank { "-1" }
    }.onFailure { if (it is CancellationException) throw it }

    /**
     * 批量转存分享文件（与 123Pan-Android 的 SharedLinkApi.save 完全对齐）：
     * 主域 POST /restful/goapi/v1/file/copy/save，mode=4 同步完成，否则轮询 /copy/save/get 到 status=4。
     */
    suspend fun copySaveFiles(
        shareKey: String,
        sharePwd: String?,
        files: List<Pan123ShareFileItem>,
        targetFolderId: String,
    ): Result<Boolean> = runCatching {
        require(files.isNotEmpty()) { "请先选择要转存的内容" }
        val targetId = targetFolderId.toLongOrNull() ?: 0L
        val body = JSONObject().apply {
            put("share_key", shareKey)
            put("share_pwd", sharePwd.orEmpty())
            put(
                "file_list",
                JSONArray().apply {
                    files.forEach { file ->
                        put(
                            JSONObject().apply {
                                put("drive_id", 0)
                                put("etag", file.etag)
                                put("file_id", file.fileId.toLongOrNull() ?: 0L)
                                put("file_name", file.fileName)
                                put("parent_file_id", targetId)
                                put("size", file.size)
                                put("type", if (file.isDirectory) 1 else 0)
                            },
                        )
                    }
                },
            )
            put("current_level", 0)
            put("event", "transfer")
        }
        val data = apiPost("/restful/goapi/v1/file/copy/save", body)
            ?: throw Pan123ApiException("转存请求未返回受理结果")
        if (data.optLong("mode", 0L) == 4L) return@runCatching true
        val taskId = data.optString("taskID").ifBlank { data.optString("taskId") }
        if (taskId.isBlank()) throw Pan123ApiException("转存任务未返回 taskID")
        repeat(30) {
            delay(500)
            val task = runCatching {
                apiGet("/restful/goapi/v1/file/copy/save/get", linkedMapOf("taskID" to taskId))
            }.getOrNull() ?: return@runCatching true
            when (task.optLong("status", 0L)) {
                4L -> return@runCatching true
                6L -> throw Pan123ApiException(task.optString("reason").ifBlank { "转存失败" })
            }
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 我的分享列表：GET /share/list。 */
    suspend fun listMyShares(
        cursor: String = "",
        keyword: String = "",
        limit: Int = 200,
    ): Result<Pan123SharePage> = runCatching {
        val query = linkedMapOf(
            "driveId" to "0",
            "limit" to limit.toString(),
            "next" to cursor.ifBlank { "0" },
            "orderBy" to "share_id",
            "orderDirection" to "desc",
            "operateType" to "1",
        )
        val trimmed = keyword.trim()
        if (trimmed.isNotEmpty()) {
            query["event"] = "shareListFile"
            query["SearchData"] = trimmed
        }
        val data = apiGet("/share/list", query) ?: return@runCatching Pan123SharePage(emptyList(), "", false)
        val batch = data.optJSONArray("InfoList") ?: data.optJSONArray("infoList") ?: JSONArray()
        val records = (0 until batch.length()).mapNotNull { i ->
            val item = batch.optJSONObject(i) ?: return@mapNotNull null
            val key = item.optString("ShareKey").ifBlank { item.optString("shareKey") }
                .ifBlank { item.optJSONArray("ShareKeyList")?.optString(0).orEmpty() }
            if (key.isBlank()) return@mapNotNull null
            val expiredFlag = item.optBoolean("Expired", item.optBoolean("expired", false)) ||
                item.optInt("Status", item.optInt("status", 0)) == 2
            val fileIds = parseShareFileIds(item.opt("FileIdList") ?: item.opt("fileIdList"))
            Pan123ShareRecord(
                shareId = item.optString("ShareId").ifBlank { item.optString("shareId") },
                shareName = item.optString("ShareName").ifBlank { item.optString("shareName") },
                shareKey = key,
                sharePwd = item.optString("SharePwd").ifBlank { item.optString("sharePwd") },
                fileCount = item.optInt("FileCount", item.optInt("fileCount", 1)).coerceAtLeast(1),
                createAt = item.optString("CreateAt").ifBlank { item.optString("createAt") },
                expiration = item.optString("Expiration").ifBlank { item.optString("expiration") },
                expired = expiredFlag,
                previewCount = item.optInt("PreviewCount", item.optInt("previewCount", 0)),
                downloadCount = item.optInt("DownloadCount", item.optInt("downloadCount", 0)),
                saveCount = item.optInt("SaveCount", item.optInt("saveCount", 0)),
                fileIds = fileIds,
            )
        }
        val next = data.optString("Next").ifBlank { data.optString("next", "-1") }.ifBlank { "-1" }
        val hasMore = batch.length() > 0 && next.isNotBlank() && next != "-1"
        Pan123SharePage(records, if (hasMore) next else "", hasMore)
    }.onFailure { if (it is CancellationException) throw it }

    private fun parseShareFileIds(raw: Any?): List<String> = when (raw) {
        is String -> raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        is JSONArray -> (0 until raw.length()).mapNotNull { idx ->
            when (val entry = raw.opt(idx)) {
                is JSONObject -> entry.optLong("FileId", entry.optLong("fileId", 0L)).takeIf { it > 0L }?.toString()
                null, JSONObject.NULL -> null
                else -> entry.toString().takeIf { it.isNotBlank() }
            }
        }
        else -> emptyList()
    }

    suspend fun createShare(
        name: String,
        fileIds: List<String>,
        password: String = "",
        expiration: String = "2099-12-12T08:00:00+08:00",
    ): Result<String> = runCatching {
        require(fileIds.isNotEmpty()) { "没有可分享的文件" }
        val body = JSONObject().apply {
            put("fileIdList", fileIds.joinToString(","))
            put("shareName", name)
            put("sharePwd", password)
            put("expiration", expiration)
            put("driveId", 0)
            put("event", "shareCreate")
            put("fileNum", fileIds.size)
            put("fillPwdSwitch", 0)
            put("isPayShare", false)
            put("renameVisible", false)
            put("shareModality", 4)
            put("trafficLimitSwitch", 1)
            put("trafficSwitch", 1)
        }
        val data = apiPost("/share/create", body) ?: throw Pan123ApiException("创建分享失败：接口未返回数据")
        val key = data.optString("ShareKey")
            .ifBlank { data.optString("shareKey") }
            .ifBlank { data.optJSONObject("Info")?.optString("ShareKey").orEmpty() }
        if (key.isBlank()) throw Pan123ApiException("创建分享未返回分享链接")
        key
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun cancelShare(shareId: String): Result<Boolean> = runCatching {
        val numericId = shareId.toLongOrNull() ?: 0L
        val body = JSONObject().apply {
            put("shareInfoList", JSONArray().put(JSONObject().put("shareId", numericId)))
            put("driveId", 0)
            put("event", "shareCancel")
            put("isPayShare", false)
            put("operatePlace", 1)
            put("shareId", numericId)
        }
        apiPost("/share/delete", body)
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 全量拉取我的分享（用于 CSV 导出，单页 500、页间 600ms 停顿防限流）。 */
    suspend fun listAllMyShares(keyword: String = ""): Result<Pair<List<Pan123ShareRecord>, Boolean>> = runCatching {
        val all = mutableListOf<Pan123ShareRecord>()
        var cursor = ""
        repeat(200) {
            val page = listMyShares(cursor = cursor, keyword = keyword, limit = 500).getOrElse { err ->
                if (err is Pan123ApiException && err.code == 401) throw err
                return@runCatching all to false
            }
            all += page.records
            if (!page.hasMore || page.nextCursor == cursor) {
                return@runCatching all to true
            }
            cursor = page.nextCursor
            delay(600)
        }
        all to false
    }.onFailure { if (it is CancellationException) throw it }

    /** 创建或复用同名同文件 ID 的永久分享（与 123Pan-Android 的 createSharesForFiles 一致）。 */
    suspend fun createOrReuseShare(file: Pan123FileItem, password: String? = null): Result<Pair<String, Boolean>> = runCatching {
        var cursor = ""
        repeat(20) {
            val page = listMyShares(cursor = cursor, keyword = file.fileName, limit = 200).getOrThrow()
            val existing = page.records.firstOrNull { rec ->
                rec.shareName == file.fileName && rec.fileIds.contains(file.fileId) && !rec.expired
            }
            if (existing != null) {
                return@runCatching shareUrl(existing.shareKey, existing.sharePwd) to true
            }
            if (!page.hasMore || page.nextCursor == cursor) return@repeat
            cursor = page.nextCursor
            delay(600)
        }
        val pwd = password ?: buildString(4) {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            repeat(4) { append(alphabet[secureRandom.nextInt(alphabet.length)]) }
        }
        val key = createShare(file.fileName, listOf(file.fileId), pwd).getOrThrow()
        shareUrl(key, pwd) to false
    }.onFailure { if (it is CancellationException) throw it }

    fun buildSharesCsv(records: List<Pan123ShareRecord>): String {
        fun cell(value: String): String {
            val text = value.replace("\"", "\"\"")
            return if (text.contains(',') || text.contains('"') || text.contains('\n')) "\"$text\"" else text
        }
        val headers = listOf("名称", "分享链接", "提取码", "带密码链接", "预览人数", "下载人数", "转存人数", "创建时间", "过期时间")
        val rows = records.mapNotNull { rec ->
            val link = rec.plainUrl
            if (link.isBlank()) return@mapNotNull null
            listOf(
                rec.shareName,
                link,
                rec.sharePwd,
                rec.url,
                rec.previewCount.toString(),
                rec.downloadCount.toString(),
                rec.saveCount.toString(),
                rec.createAt,
                rec.expiration,
            ).joinToString(",") { cell(it) }
        }
        return "\uFEFF" + headers.joinToString(",") + "\n" +
            rows.joinToString("\n") + if (rows.isNotEmpty()) "\n" else ""
    }

    // endregion

    // region ==================== 离线下载 ====================

    suspend fun listOfflineTasks(
        page: Int = 1,
        pageSize: Int = 20,
        statuses: List<Int> = emptyList(),
    ): Result<Pair<List<Pan123OfflineTask>, Boolean>> = runCatching {
        val body = JSONObject().apply {
            put("current_page", page)
            put("page_size", pageSize)
            if (statuses.isNotEmpty()) put("status_arr", JSONArray(statuses))
        }
        val data = apiPost("/offline_download/task/list", body, Pan123Config.APP_PROFILE)
            ?: return@runCatching emptyList<Pan123OfflineTask>() to false
        val list = data.optJSONArray("list") ?: JSONArray()
        val tasks = (0 until list.length()).mapNotNull { i ->
            val obj = list.optJSONObject(i) ?: return@mapNotNull null
            val status = obj.optInt("status", 4).takeIf { it in 0..4 } ?: 4
            Pan123OfflineTask(
                id = obj.optString("task_id"),
                name = obj.optString("name").ifBlank { "未命名任务" },
                size = obj.optLong("size", 0L),
                downloaded = obj.optLong("downloaded", 0L),
                progress = obj.optInt("progress", 0).coerceIn(0, 100),
                speed = obj.optLong("speed", 0L),
                status = status,
                failReason = obj.optString("fail_reason", ""),
                createTime = obj.optString("create_time", ""),
                finishTime = if (status == 2) obj.optString("finish_time", "") else "",
                type = obj.optInt("type", 0),
            )
        }
        val total = data.optLong("total", 0L)
        val hasMore = tasks.size >= pageSize && (total == 0L || page.toLong() * pageSize < total)
        tasks to hasMore
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun resolveOfflineUrl(url: String): Result<Pan123OfflineResolved> = runCatching {
        val data = apiPost(
            "/v2/offline_download/task/resolve",
            JSONObject().put("urls", url.trim()),
            Pan123Config.WEB_API_PROFILE,
        ) ?: throw Pan123ApiException("链接解析失败")
        val item = data.optJSONArray("list")?.optJSONObject(0) ?: throw Pan123ApiException("链接解析失败")
        if (item.optInt("result", -1) != 0) {
            val code = item.optInt("err_code", 0)
            val fallback = if (code == 3) "链接无法解析或离线流量不足（3）" else "链接无法解析（$code）"
            throw Pan123ApiException(item.optString("err_msg").ifBlank { fallback }, code)
        }
        val resourceId = item.optString("id")
        if (resourceId.isBlank()) throw Pan123ApiException("链接解析失败：缺少资源 id")
        val filesArr = item.optJSONArray("files") ?: JSONArray()
        val fileIds = (0 until filesArr.length()).mapNotNull { i ->
            filesArr.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() && it != "0" }
        }
        Pan123OfflineResolved(
            resourceId = resourceId,
            name = item.optString("name").ifBlank { "离线任务" },
            size = item.optLong("size", 0L),
            fileIds = fileIds.ifEmpty { listOf("0") },
        )
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun submitOfflineTask(resourceId: String, fileIds: List<String>): Result<Boolean> = runCatching {
        val body = JSONObject().put(
            "resource_list",
            JSONArray().put(
                JSONObject().apply {
                    put("resource_id", resourceId)
                    put("select_file_id", JSONArray(fileIds.map { it.toLongOrNull() ?: 0L }))
                },
            ),
        )
        val data = apiPost("/v2/offline_download/task/submit", body, Pan123Config.WEB_API_PROFILE)
        val receipt = data?.optJSONArray("task_list")?.optJSONObject(0)
        if (receipt != null && receipt.optInt("result", 0) != 0) {
            throw Pan123ApiException(receipt.optString("err_msg").ifBlank { "提交离线任务失败" })
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun abortOfflineTasks(ids: List<String>, abort: Boolean = true): Result<Boolean> = runCatching {
        if (ids.isEmpty()) return@runCatching true
        val body = JSONObject().apply {
            put("all", false)
            put("is_abort", abort)
            put("task_ids", JSONArray(ids))
        }
        apiPost("/offline_download/task/abort", body, Pan123Config.WEB_API_PROFILE)
        true
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun removeOfflineTasks(ids: List<String>): Result<Boolean> = runCatching {
        if (ids.isEmpty()) return@runCatching true
        apiPost("/offline_download/task/delete", JSONObject().put("task_ids", JSONArray(ids)), Pan123Config.WEB_API_PROFILE)
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 按状态批量清理离线任务（如 [2] 清空已完成，[1] 清空失败）。 */
    suspend fun removeOfflineTasksByStatus(statuses: List<Int>): Result<Boolean> = runCatching {
        if (statuses.isEmpty()) return@runCatching true
        apiPost(
            "/offline_download/task/delete",
            JSONObject().put("status_arr", JSONArray(statuses)),
            Pan123Config.WEB_API_PROFILE,
        )
        true
    }.onFailure { if (it is CancellationException) throw it }

    /** 供秒传助手使用的底层上传/秒传方法。 */
    internal suspend fun uploadRequestRaw(
        name: String,
        parentId: String,
        size: Long,
        md5: String,
        duplicate: Int = 1,
        notReuse: Boolean = false,
        overwriteOnDuplicate: Boolean = false,
    ): JSONObject {
        fun buildBody(dup: Int) = JSONObject().apply {
            put("driveId", 0)
            put("etag", md5)
            put("fileName", name)
            put("parentFileId", parentId.toLongOrNull() ?: 0L)
            put("size", size)
            put("type", 0)
            put("NotReuse", notReuse)
            put("duplicate", dup)
        }
        return try {
            apiPost("/file/upload_request", buildBody(duplicate))
                ?: throw Pan123ApiException("上传请求未返回数据")
        } catch (err: Pan123ApiException) {
            if (!overwriteOnDuplicate || err.code != 5060) throw err
            apiPost("/file/upload_request", buildBody(2))
                ?: throw Pan123ApiException("上传请求未返回数据")
        }
    }

    internal suspend fun prepareSingleUploadRaw(storageNode: String, bucket: String, key: String): JSONObject =
        apiPost(
            "/file/s3_upload_object/auth",
            JSONObject().put("storage_node", storageNode).put("bucket", bucket).put("key", key),
        ) ?: throw Pan123ApiException("预签名未返回数据")

    internal suspend fun completeUploadRaw(
        fileId: String,
        uploadId: String,
        storageNode: String,
        bucket: String,
        key: String,
        size: Long,
        multipart: Boolean = false,
    ): String {
        val data = apiPost(
            "/file/upload_complete/v2",
            JSONObject().apply {
                put("upload_id", uploadId)
                put("file_id", fileId.toLongOrNull() ?: 0L)
                put("is_multipart", multipart)
                put("isReuse", false)
                put("file_source_page", 0)
            },
        )
        var resolvedId = data?.optJSONObject("file_info")?.optLong("FileId", 0L)?.takeIf { it > 0L }?.toString()
            ?: fileId.takeIf { it.isNotBlank() && it != "0" }
            ?: ""
        if (resolvedId.isBlank()) {
            var waitSec = data?.optLong("duration", 1L)?.coerceIn(1L, 10L) ?: 1L
            for (round in 0 until 60) {
                if (round > 0) delay(waitSec * 1000L)
                val poll = apiGet(
                    "/file/upload_complete/result",
                    linkedMapOf(
                        "file_id" to fileId.ifBlank { "0" },
                        "storage_node" to storageNode,
                        "bucket" to bucket,
                        "key" to key,
                        "upload_id" to uploadId,
                        "file_size" to size.toString(),
                    ),
                )
                val pollId = poll?.optJSONObject("file_info")?.optLong("FileId", 0L) ?: 0L
                if (pollId > 0L) {
                    resolvedId = pollId.toString()
                    break
                }
                waitSec = poll?.optLong("duration", waitSec)?.coerceIn(1L, 10L) ?: waitSec
            }
        }
        return resolvedId
    }

    internal suspend fun putBytesRaw(url: String, headers: Map<String, String>, bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                ?: "application/json"
            val builder = Request.Builder()
                .url(url)
                .put(bytes.toRequestBody(contentType.toMediaTypeOrNull()))
            headers.forEach { (k, v) ->
                if (!k.equals("Content-Length", ignoreCase = true) && !k.equals("Content-Type", ignoreCase = true)) {
                    builder.addHeader(k, v)
                }
            }
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw Pan123ApiException("上传数据失败（HTTP ${response.code}）", response.code)
                }
            }
        }
    }

    internal suspend fun downloadBytesRaw(url: String, headers: Map<String, String>): ByteArray =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url).get()
            headers.forEach { (k, v) -> builder.header(k, v) }
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw Pan123ApiException("读取种子失败（HTTP ${response.code}）", response.code)
                }
                response.body?.bytes() ?: ByteArray(0)
            }
        }

    // endregion

    // region ==================== 保险箱 ====================

    suspend fun unlockSafeBox(password: String): Result<Long> = runCatching {
        val data = apiPost(
            "/restful/goapi/v1/file/safe_box/auth/unlockbox",
            JSONObject().put("password", password),
        ) ?: throw Pan123ApiException("保险箱解锁失败")
        val id = data.optLong("fileId", data.optLong("fileID", data.optLong("FileId", 0L)))
        if (id <= 0L) throw Pan123ApiException("解锁失败：未返回保险箱目录")
        id
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun lockSafeBox(): Result<Boolean> = runCatching {
        apiPost("/restful/goapi/v1/file/safe_box/auth/lock", JSONObject())
        true
    }.onFailure { if (it is CancellationException) throw it }

    // endregion

    // region ==================== 云端解压 ====================

    suspend fun listArchive(fileId: String, password: String = ""): Result<Pan123ArchiveListResult> = runCatching {
        var data = apiGet(
            "/restful/goapi/v1/archive/file/list",
            linkedMapOf("fileId" to fileId, "password" to password),
            Pan123Config.WEB_API_PROFILE,
        ) ?: throw Pan123ApiException("获取压缩包列表失败")
        val taskId = data.optLong("taskId", 0L)
        val direct = parseArchiveNodes(data)
        if (direct.isNotEmpty()) return@runCatching Pan123ArchiveListResult(taskId, direct)
        if (taskId <= 0L) return@runCatching Pan123ArchiveListResult(0L, emptyList())
        repeat(40) {
            delay(900)
            data = apiGet(
                "/restful/goapi/v1/archive/file/status",
                linkedMapOf("fileId" to fileId, "taskId" to taskId.toString(), "taskType" to "1"),
                Pan123Config.WEB_API_PROFILE,
            ) ?: throw Pan123ApiException("获取压缩包列表失败")
            val err = data.optInt("errCode", 0)
            if (err == 7003 || err == 6003) {
                throw Pan123ArchivePasswordRequired(data.optString("errMsg").ifBlank { "需要压缩包密码" })
            }
            when (data.optInt("state", 0)) {
                2 -> return@runCatching Pan123ArchiveListResult(taskId, parseArchiveNodes(data))
                3 -> throw Pan123ApiException(data.optString("errMsg").ifBlank { "获取压缩包列表失败" })
            }
        }
        throw Pan123ApiException("获取压缩包列表超时")
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun uncompressArchive(
        fileId: String,
        password: String,
        targetFileId: String,
        payloads: List<JSONObject>,
        taskId: Long,
    ): Result<Long> = runCatching {
        val body = JSONObject().apply {
            put("fileId", fileId.toLongOrNull() ?: 0L)
            put("password", password)
            put("targetFileId", targetFileId.toLongOrNull() ?: 0L)
            put("list", JSONArray().apply { payloads.forEach { put(it) } })
            put("taskId", taskId)
        }
        val data = apiPost("/restful/goapi/v1/archive/file/uncompress", body, Pan123Config.WEB_API_PROFILE)
            ?: throw Pan123ApiException("解压失败")
        val newTask = data.optLong("taskId", 0L)
        if (newTask <= 0L) throw Pan123ApiException(data.optString("errMsg").ifBlank { "解压失败" })
        repeat(60) {
            delay(1000)
            val status = apiGet(
                "/restful/goapi/v1/archive/file/status",
                linkedMapOf("fileId" to fileId, "taskId" to newTask.toString(), "taskType" to "2"),
                Pan123Config.WEB_API_PROFILE,
            ) ?: throw Pan123ApiException("解压失败")
            val err = status.optInt("errCode", 0)
            if (err == 6003 || err == 7003) {
                throw Pan123ArchivePasswordRequired(status.optString("errMsg").ifBlank { "需要压缩包密码" })
            }
            if (err == 6004) return@runCatching newTask
            if (err != 0) throw Pan123ApiException(status.optString("errMsg").ifBlank { "解压失败" })
            when (status.optInt("state", 0)) {
                2 -> return@runCatching newTask
                3 -> throw Pan123ApiException(status.optString("errMsg").ifBlank { "解压失败" })
            }
        }
        throw Pan123ApiException("解压超时，请稍后在文件列表查看")
    }.onFailure { if (it is CancellationException) throw it }

    private fun parseArchiveNodes(data: JSONObject): List<Pan123ArchiveNode> {
        val list = data.optJSONArray("list") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            list.optJSONObject(i)?.toArchiveNode("")
        }
    }

    private fun JSONObject.toArchiveNode(parent: String): Pan123ArchiveNode? {
        val name = optString("fileName")
        if (name.isBlank()) return null
        val key = if (parent.isEmpty()) name else "$parent/$name"
        val childArr = optJSONArray("childFiles") ?: JSONArray()
        val children = (0 until childArr.length()).mapNotNull { i ->
            childArr.optJSONObject(i)?.toArchiveNode(key)
        }
        return Pan123ArchiveNode(
            key = key,
            name = name,
            size = optLong("fileSize", 0L),
            isFolder = optInt("fileType", 0) == 1,
            children = children,
            payload = this,
        )
    }

    // endregion

    // region ==================== WebDAV 挂载管理 ====================

    suspend fun listWebdavAccounts(): Result<Pan123WebdavList> = runCatching {
        val data = apiGet("/restful/goapi/v1/webdav/account/list", profile = Pan123Config.WEB_API_PROFILE)
            ?: return@runCatching Pan123WebdavList(emptyList(), "", "")
        val list = data.optJSONArray("list") ?: JSONArray()
        val accounts = (0 until list.length()).mapNotNull { i ->
            list.optJSONObject(i)?.toWebdavAccount()
        }
        Pan123WebdavList(
            accounts = accounts,
            serverAddress = data.optString("serverAddress", ""),
            passport = data.optString("passport", ""),
        )
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun createWebdavAccount(app: String, fileId: Long = 0L, permission: Int = 2): Result<Pan123WebdavAccount> = runCatching {
        val body = JSONObject().apply {
            put("app", app.trim())
            put("fileID", fileId)
            put("permission", permission)
        }
        val data = apiPost("/restful/goapi/v1/webdav/account/create", body, Pan123Config.WEB_API_PROFILE)
            ?: throw Pan123ApiException("创建 WebDAV 账号失败")
        data.toWebdavAccount()
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun deleteWebdavAccount(id: Long): Result<Boolean> = runCatching {
        apiGet("/restful/goapi/v1/webdav/account/del", linkedMapOf("id" to id.toString()), Pan123Config.WEB_API_PROFILE)
        true
    }.onFailure { if (it is CancellationException) throw it }

    private fun JSONObject.toWebdavAccount(): Pan123WebdavAccount {
        val pathArr = optJSONArray("filePath") ?: JSONArray()
        val paths = (0 until pathArr.length()).mapNotNull { i ->
            pathArr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }
        }
        return Pan123WebdavAccount(
            id = optLong("id", 0L),
            app = optString("app").ifBlank { "WebDAV" },
            filePath = paths.joinToString(" / ").ifBlank { "我的文件" },
            password = optString("password", ""),
            permission = optInt("permission", 2).takeIf { it == 1 || it == 2 } ?: 2,
            date = optString("date", ""),
        )
    }

    // endregion

    // region ==================== 登录设备管理 ====================

    suspend fun listDevices(): Result<Pan123DeviceListResult> = runCatching {
        val data = apiGet("/user/device_list") ?: return@runCatching Pan123DeviceListResult(emptyList(), false)
        val arr = data.optJSONArray("DeviceS") ?: JSONArray()
        val devices = (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            Pan123DeviceItem(
                key = obj.optString("key"),
                name = obj.optString("device_name").ifBlank { "未知设备" },
                deviceType = obj.optString("device_type").ifBlank { "未知设备" },
                lastLoginTime = obj.optString("last_login_time", ""),
                ip = obj.optString("ip", ""),
                address = obj.optString("login_address", ""),
                isCurrent = obj.optBoolean("cur_device", false),
            )
        }
        Pan123DeviceListResult(devices, data.optBoolean("del_device_power", false))
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun kickDevice(key: String, vCode: String = "", passport: String = ""): Result<Boolean> = runCatching {
        val body = JSONObject().apply {
            put("del_derive", key)
            put("event", "deviceLogout")
            if (vCode.isNotBlank()) {
                put("v_code", vCode.trim())
                put("passport", passport.trim())
            }
        }
        val root = apiPostEnvelope("/user/kick_device", body)
        val code = root.optInt("code", -1)
        if (code != 0 && code != 200) {
            throw Pan123ApiException(root.optString("message").ifBlank { "退出设备失败（$code）" }, code)
        }
        true
    }.onFailure { if (it is CancellationException) throw it }

    // endregion
}
