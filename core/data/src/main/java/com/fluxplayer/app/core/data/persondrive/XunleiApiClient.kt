package com.fluxplayer.app.core.data.persondrive

import android.content.Context
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.security.CloudSessionFence
import com.fluxplayer.app.core.data.security.CloudTokenExpiry
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

class XunleiApiClient(context: Context) : PersonalDriveClient(context, "xunlei") {
    /** 迅雷直链要带同一套客户端头，按 URL 留最近几条给下载器取。 */
    private val downloadHeaders = object : LinkedHashMap<String, Map<String, String>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>): Boolean = size > 4
    }
    private data class Token(var access: String, var refresh: String, val device: String, var captcha: String, var expiry: Long)
    override fun isConfigured(): Boolean = context.cloudPreferences(provider).getSecret(provider, "accessToken").orEmpty().isNotBlank()
    private fun token(session: Session) = Token(session.prefs.getSecret(provider, "accessToken").orEmpty(),
        session.prefs.getSecret(provider, "refresh_token").orEmpty(), session.prefs.getSecret(provider, "device_id").orEmpty(),
        session.prefs.getSecret(provider, "captcha_token").orEmpty(), session.prefs.getLong("expires_at", 0))
    private fun headers(t: Token, authorized: Boolean = true): Map<String, String> = buildMap {
        put("User-Agent", Pan115Protocol.USER_AGENT)
        put("Origin", XunleiDriveProtocol.ORIGIN)
        put("Referer", XunleiDriveProtocol.ORIGIN + "/")
        put("X-Device-Id", t.device)
        put("X-Client-Id", XunleiDriveProtocol.CLIENT_ID)
        put("X-Client-Version", XunleiDriveProtocol.VERSION)
        if (authorized) put("Authorization", "Bearer ${t.access}")
        if (t.captcha.isNotBlank()) put("X-Captcha-Token", t.captcha)
    }
    private suspend fun raw(url: String, t: Token, body: JSONObject? = null, authorized: Boolean = true, method: String = "POST"): DriveHttp.Reply {
        val request = Request.Builder().url(url).apply { headers(t, authorized).forEach { (k, v) -> header(k, v) } }
        if (body != null) request.method(method, body.toString().toRequestBody("application/json".toMediaType())) else request.get()
        return DriveHttp.execute(request.build())
    }
    private fun persist(session: Session, t: Token) = save(session) {
        putSecret(provider, "accessToken", t.access)
        putSecret(provider, "refresh_token", t.refresh)
        putSecret(provider, "device_id", t.device)
        putSecret(provider, "captcha_token", t.captcha)
        putLong("expires_at", t.expiry)
    }
    private suspend fun renew(session: Session, t: Token, managed: Boolean) = CloudSessionFence.refreshMutex(provider).withLock {
        CloudSessionFence.checkCurrent(provider, session.revision)
        if (managed) {
            val latest = token(session)
            t.refresh = latest.refresh
            t.captcha = latest.captcha
            if (latest.access != t.access && latest.access.isNotBlank()) {
                t.access = latest.access; t.refresh = latest.refresh; t.captcha = latest.captcha; t.expiry = latest.expiry
                return@withLock
            }
        }
        if (t.refresh.isBlank()) throw DriveLoginRequired("迅雷网盘")
        val reply = raw(XunleiDriveProtocol.AUTH + "/v1/auth/token", t,
            JSONObject().put("grant_type", "refresh_token").put("client_id", XunleiDriveProtocol.CLIENT_ID).put("refresh_token", t.refresh), false)
        if (reply.status in setOf(400, 401)) throw DriveLoginRequired("迅雷网盘")
        val data = XunleiDriveProtocol.checked(reply.status, reply.json)
        val access = DriveJson.text(data, "access_token", "accessToken")
        check(access.isNotBlank()) { "迅雷续期未返回凭据" }
        val oldOwner = XunleiDriveProtocol.subject(t.access)
        val newOwner = XunleiDriveProtocol.subject(access)
        check(oldOwner.isBlank() || newOwner.isBlank() || oldOwner == newOwner) { "迅雷续期账号不匹配，请重新登录" }
        t.access = access
        t.refresh = DriveJson.text(data, "refresh_token", "refreshToken").ifBlank { t.refresh }
        t.expiry = CloudTokenExpiry.fromResponse(data, access)
        if (managed) persist(session, t)
    }
    private suspend fun captcha(session: Session, t: Token, action: String, managed: Boolean) = CloudSessionFence.refreshMutex(provider).withLock {
        CloudSessionFence.checkCurrent(provider, session.revision)
        if (managed) {
            val latest = token(session)
            t.access = latest.access; t.refresh = latest.refresh; t.expiry = latest.expiry; t.captcha = latest.captcha
        }
        val timestamp = System.currentTimeMillis().toString()
        val body = JSONObject().put("client_id", XunleiDriveProtocol.CLIENT_ID).put("device_id", t.device)
            .put("action", action).put("captcha_token", t.captcha).put("meta", JSONObject()
                .put("client_version", XunleiDriveProtocol.VERSION).put("package_name", "pan.xunlei.com")
                .put("timestamp", timestamp).put("captcha_sign", XunleiDriveProtocol.captchaSign(t.device, timestamp))
                .put("user_id", XunleiDriveProtocol.subject(t.access)))
        val reply = raw(XunleiDriveProtocol.AUTH + "/v1/shield/captcha/init", t, body, false)
        val data = XunleiDriveProtocol.checked(reply.status, reply.json)
        if (DriveJson.text(data, "url").isNotBlank()) throw DriveLoginRequired("迅雷网盘", "迅雷需要安全验证，请在官网页面完成登录后重试")
        val token = DriveJson.text(data, "captcha_token")
        if (token.isBlank()) throw DriveLoginRequired("迅雷网盘", "迅雷操作验证未完成，请重新网页登录")
        t.captcha = token
        if (managed) save(session) { putSecret(provider, "captcha_token", t.captcha) }
    }
    private suspend fun pan(
        session: Session,
        t: Token,
        path: String,
        params: Map<String, String> = emptyMap(),
        managed: Boolean = true,
        method: String = "GET",
        body: JSONObject? = null,
        baseUrl: String = XunleiDriveProtocol.API,
    ): JSONObject {
        if (t.access.isBlank() || CloudTokenExpiry.needsRefresh(t.expiry)) renew(session, t, managed)
        val url = (baseUrl + path).toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val retry = XunleiRetryPolicy()
        repeat(4) {
            CloudSessionFence.checkCurrent(provider, session.revision)
            val response = raw(url.toString(), t, body, true, method)
            CloudSessionFence.checkCurrent(provider, session.revision)
            val error = DriveJson.text(response.json, "error")
            when (retry.next(response.status, error)) {
                XunleiRetryPolicy.Action.RenewToken -> renew(session, t, managed)
                XunleiRetryPolicy.Action.RenewCaptcha -> captcha(session, t, "$method:$path", managed)
                XunleiRetryPolicy.Action.Finish -> return XunleiDriveProtocol.checked(response.status, response.json)
            }
        }
        throw DriveLoginRequired("迅雷网盘")
    }
    override suspend fun login(credentials: String) {
        CloudSessionFence.advance(provider)
        owned { session ->
            val data = GuangyaProtocol.credentials(credentials)
            val access = DriveJson.text(data, "access_token", "accessToken")
            val refresh = DriveJson.text(data, "refresh_token", "refreshToken")
            require(access.isNotBlank() || refresh.isNotBlank()) { "迅雷网页登录尚未完成" }
            val device = DriveJson.text(data, "device_id", "deviceId").ifBlank { UUID.randomUUID().toString().replace("-", "") }
            val t = Token(access, refresh, device, DriveJson.text(data, "captcha_token", "captchaToken"), CloudTokenExpiry.fromToken(access))
            val user = pan(session, t, "/drive/v1/about", managed = false)
            val quota = requireNotNull(user.optJSONObject("quota")) { "迅雷未返回有效账号信息" }
            check(quota.optLong("usage", -1) >= 0 && quota.optLong("limit", -1) > 0) { "迅雷账号验证未通过" }
            persist(session, t)
        }
    }
    override suspend fun list(parent: String, cursor: String): DrivePage = owned { session ->
        XunleiDriveProtocol.page(pan(session, token(session), "/drive/v1/files", mapOf("parent_id" to parent.takeUnless { it == "root" }.orEmpty(), "page_token" to cursor,
            "limit" to "100", "with_audit" to "true", "filters" to "{\"trashed\":{\"eq\":false}}")), cursor)
    }

    /** 服务端搜索（`GET https://api-gateway-pan.xunlei.com/xlppc.searcher.api/drive_file_search`），支持全盘与指定目录。 */
    suspend fun searchFiles(
        keyword: String,
        parent: String = "",
        cursor: String = "",
        onlyFolders: Boolean = false,
    ): DrivePage = owned { session ->
        val t = token(session)
        if (t.access.isBlank() || CloudTokenExpiry.needsRefresh(t.expiry)) renew(session, t, managed = true)
        val defaultParent = parentId(parent)
        val params = XunleiDriveProtocol.searchParams(
            keyword = keyword,
            parent = defaultParent,
            cursor = cursor,
            userId = XunleiDriveProtocol.subject(t.access),
            onlyFolders = onlyFolders,
        )
        val data = pan(session, t, XunleiDriveProtocol.SEARCH_PATH, params, baseUrl = XunleiDriveProtocol.GATEWAY_API)
        XunleiDriveProtocol.searchPage(data, defaultParent, cursor)
    }
    override suspend fun playback(fileId: String, pickCode: String, size: Long): DrivePlayback = owned { session ->
        require(fileId.isNotBlank() && !fileId.contains('/') && fileId !in setOf(".", "..")) { "迅雷文件标识无效" }
        val encoded = okhttp3.HttpUrl.Builder().scheme("https").host("api-pan.xunlei.com").addPathSegment(fileId).build().encodedPath.removePrefix("/")
        XunleiDriveProtocol.playback(pan(session, token(session), "/drive/v1/files/$encoded", mapOf("_magic" to "2021", "usage" to "PLAY",
            "thumbnail_size" to "SIZE_LARGE", "with" to "[\"hdr10\",\"subtitle_files\",\"task\",\"public_share_tag\"]")), size)
    }

    fun cachedDownloadHeaders(url: String): Map<String, String> = synchronized(downloadHeaders) { downloadHeaders[url].orEmpty() }

    suspend fun downloadSpec(file: CloudRemoteFile): DrivePlayback {
        require(!file.directory) { "文件夹不能直接下载" }
        val spec = playback(file.id, "", file.size)
        synchronized(downloadHeaders) { downloadHeaders[spec.url] = spec.headers }
        return spec
    }

    private fun encodedId(id: String): String {
        require(id.isNotBlank() && !id.contains('/') && id !in setOf(".", "..", "root")) { "迅雷文件标识无效，请刷新目录后重试" }
        return okhttp3.HttpUrl.Builder().scheme("https").host("api-pan.xunlei.com").addPathSegment(id).build().encodedPath.removePrefix("/")
    }

    /** 根目录在迅雷接口里是空 parent_id，界面里用 "root" 表示。 */
    private fun parentId(target: String): String = target.takeUnless { it == "root" }.orEmpty()

    private fun ids(files: List<CloudRemoteFile>): org.json.JSONArray {
        require(files.isNotEmpty()) { "请先选择文件" }
        require(files.none { it.id == "root" }) { "不能对根目录执行此操作" }
        return org.json.JSONArray(files.map { it.id })
    }

    suspend fun deleteFiles(files: List<CloudRemoteFile>) = owned { session ->
        pan(session, token(session), "/drive/v1/files:batchTrash", method = "POST",
            body = JSONObject().put("ids", ids(files)).put("space", ""))
        Unit
    }

    suspend fun moveFiles(files: List<CloudRemoteFile>, target: String) = owned { session ->
        require(files.none { it.directory && it.id == target }) { "不能移动到所选文件夹自身" }
        pan(session, token(session), "/drive/v1/files:batchMove", method = "POST",
            body = JSONObject().put("ids", ids(files))
                .put("to", JSONObject().put("parent_id", parentId(target)).put("space", ""))
                .put("space", ""))
        Unit
    }

    suspend fun copyFiles(files: List<CloudRemoteFile>, target: String) = owned { session ->
        require(files.none { it.directory && it.id == target }) { "不能复制到所选文件夹自身" }
        pan(
            session,
            token(session),
            "/drive/v1/files:batchCopy",
            method = "POST",
            body = JSONObject().put("ids", ids(files))
                .put("to", JSONObject().put("parent_id", parentId(target)).put("space", ""))
                .put("space", ""),
        )
        Unit
    }

    suspend fun renameFile(file: CloudRemoteFile, newName: String) = owned { session ->
        val name = newName.trim()
        require(name.isNotEmpty() && name.none { it == '/' || it == '\\' || it.code < 32 }) { "文件名称无效" }
        pan(session, token(session), "/drive/v1/files/${encodedId(file.id)}", method = "PATCH", body = JSONObject().put("name", name))
        Unit
    }

    suspend fun createFolder(parent: String, name: String) = owned { session ->
        val folderName = name.trim()
        require(folderName.isNotEmpty() && folderName.none { it == '/' || it == '\\' || it.code < 32 }) { "文件夹名称无效" }
        pan(session, token(session), "/drive/v1/files", method = "POST", body = JSONObject()
            .put("kind", "drive#folder").put("name", folderName).put("parent_id", parentId(parent)).put("space", ""))
        Unit
    }
}
