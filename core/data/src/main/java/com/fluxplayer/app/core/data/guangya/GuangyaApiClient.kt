package com.fluxplayer.app.core.data.guangya

import android.content.Context
import android.content.SharedPreferences
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.data.CloudHttpClient
import com.fluxplayer.app.core.data.cloud.CloudAccountScope
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.security.CloudSessionFence
import com.fluxplayer.app.core.data.security.CloudTokenExpiry
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 每次请求绑定账号和会话版本，退出后的旧响应不能写回凭证。 */
class GuangyaApiClient(private val context: Context) {
    private val http = CloudHttpClient.NO_REDIRECT.newBuilder().cookieJar(CookieJar.NO_COOKIES).followSslRedirects(false).build()
    private val provider = GuangyaProtocol.PROVIDER
    private data class Session(val prefs: SharedPreferences, val revision: Long)

    private suspend fun <T> owned(block: suspend (Session) -> T): T {
        val account = CloudAccountIdentity.active(provider)
        return CloudAccountScope.withAccount(context, provider, account) {
            withContext(Dispatchers.IO) {
                val session = Session(context.cloudPreferences(provider), CloudSessionFence.current(provider))
                block(session).also { CloudSessionFence.checkCurrent(provider, session.revision) }
            }
        }
    }

    private fun headers(prefs: SharedPreferences, account: Boolean): Map<String, String> {
        val device = prefs.getSecret(provider, "device_id").orEmpty()
        val sign = prefs.getSecret(provider, "device_sign").orEmpty()
        return buildMap {
            putAll(GuangyaProtocol.playbackHeaders)
            put("Origin", GuangyaProtocol.WEB)
            put("Accept", "application/json, text/plain, */*")
            if (account) {
                val accountDevice = sign.substringAfter('.', "").take(32).takeIf { it.length == 32 } ?: device
                put("X-Client-Id", GuangyaProtocol.CLIENT_ID)
                put("X-Client-Version", "0.0.1")
                put("X-Device-Id", URLEncoder.encode(accountDevice, "UTF-8"))
                put("X-Device-Sign", URLEncoder.encode(sign, "UTF-8"))
                put("X-Device-Model", "chrome%2F131.0.0.0")
                put("X-Device-Name", "PC-Chrome")
                put("X-Os-Version", "Win32")
                put("X-Platform-Version", "1")
                put("X-Protocol-Version", "301")
                put("X-Sdk-Version", "9.1.3")
            } else {
                put("did", device)
                put("dt", "4")
                put("traceparent", "00-${UUID.randomUUID().toString().replace("-", "")}-${UUID.randomUUID().toString().replace("-", "").take(16)}-01")
            }
        }
    }

    private suspend fun raw(url: String, body: JSONObject?, headers: Map<String, String>): Pair<Int, JSONObject> {
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) -> builder.header(key, value) }
        if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(builder.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            val text = it.body?.string().orEmpty()
                            it.code to if (it.code == 401) JSONObject().put("code", 401) else JSONObject(text)
                        }
                    }
                    if (continuation.isActive) result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    private suspend fun refresh(session: Session, rejected: String? = null) = CloudSessionFence.refreshMutex(provider).withLock {
        CloudSessionFence.checkCurrent(provider, session.revision)
        val access = session.prefs.getSecret(provider, "accessToken").orEmpty()
        if (rejected != null && access != rejected) return@withLock
        if (rejected == null && !CloudTokenExpiry.needsRefresh(session.prefs.getLong("expires_at", 0))) return@withLock
        val refresh = session.prefs.getSecret(provider, "refresh_token").orEmpty()
        if (refresh.isBlank()) throw GuangyaLoginRequired()
        val response = raw(
            "${GuangyaProtocol.ACCOUNT}/v1/auth/token",
            JSONObject().put("client_id", GuangyaProtocol.CLIENT_ID).put("grant_type", "refresh_token").put("refresh_token", refresh),
            headers(session.prefs, true) + ("X-Action" to "401"),
        )
        if (response.first == 400 || response.first == 401) throw GuangyaLoginRequired()
        val data = GuangyaProtocol.checked(response.first, response.second)
        val token = GuangyaProtocol.first(data, "access_token", "accessToken")
        check(token.isNotBlank()) { "光鸭续期未返回凭据" }
        check(CloudSessionFence.commit(provider, session.revision) {
            session.prefs.edit().putSecret(provider, "accessToken", token)
                .putSecret(provider, "refresh_token", GuangyaProtocol.first(data, "refresh_token", "refreshToken").ifBlank { refresh })
                .putLong("expires_at", CloudTokenExpiry.fromResponse(data, token)).apply()
        }) { "账号已变化，请重新操作" }
    }

    private suspend fun request(session: Session, path: String, body: JSONObject?, account: Boolean = false): JSONObject {
        refresh(session)
        repeat(2) { attempt ->
            CloudSessionFence.checkCurrent(provider, session.revision)
            val token = session.prefs.getSecret(provider, "accessToken").orEmpty()
            if (token.isBlank()) throw GuangyaLoginRequired()
            val response = raw((if (account) GuangyaProtocol.ACCOUNT else GuangyaProtocol.API) + path, body,
                headers(session.prefs, account) + ("Authorization" to "Bearer $token"))
            CloudSessionFence.checkCurrent(provider, session.revision)
            try {
                return GuangyaProtocol.checked(response.first, response.second)
            } catch (error: GuangyaLoginRequired) {
                if (attempt == 1) throw error
                refresh(session, token)
            }
        }
        throw GuangyaLoginRequired()
    }

    fun isConfigured(): Boolean = context.cloudPreferences(provider).getSecret(provider, "accessToken").orEmpty().isNotBlank()

    suspend fun login(rawCredentials: String) {
        val account = CloudAccountIdentity.active(provider)
        CloudAccountScope.withAccount(context, provider, account) {
            CloudSessionFence.advance(provider)
            loginOwned(rawCredentials)
        }
    }

    private suspend fun loginOwned(rawCredentials: String) = owned { session ->
        val data = GuangyaProtocol.credentials(rawCredentials)
        val access = GuangyaProtocol.first(data, "access_token", "accessToken")
        val refresh = GuangyaProtocol.first(data, "refresh_token", "refreshToken")
        require(access.isNotBlank() && refresh.isNotBlank()) { "网页登录尚未完成，请继续登录" }
        val device = GuangyaProtocol.first(data, "device_id", "deviceId").ifBlank { UUID.randomUUID().toString().replace("-", "") }
        val sign = GuangyaProtocol.first(data, "device_sign", "deviceSign").ifBlank { "wdi10.${UUID.randomUUID().toString().replace("-", "")}xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" }
        // 候选凭证先向服务器验证，通过后才替换现有账号配置。
        val accountDevice = sign.substringAfter('.', "").take(32).takeIf { it.length == 32 } ?: device
        val loginHeaders = headers(session.prefs, true) + mapOf(
            "Authorization" to "Bearer $access", "X-Device-Id" to URLEncoder.encode(accountDevice, "UTF-8"),
            "X-Device-Sign" to URLEncoder.encode(sign, "UTF-8"),
        )
        val response = raw("${GuangyaProtocol.ACCOUNT}/v1/user/me", null, loginHeaders)
        val user = GuangyaProtocol.checked(response.first, response.second)
        check(GuangyaProtocol.first(user, "sub", "user_id", "userId").isNotBlank()) { "光鸭未返回有效账号信息" }
        val rawExpiry = GuangyaProtocol.first(data, "expires_at", "expiresAt").toLongOrNull() ?: 0
        val expiresAt = when {
            rawExpiry in 1..9999999999L -> rawExpiry * 1000
            rawExpiry >= 10000000000L -> rawExpiry
            else -> CloudTokenExpiry.fromResponse(data, access)
        }
        check(CloudSessionFence.commit(provider, session.revision) {
            session.prefs.edit().putSecret(provider, "accessToken", access).putSecret(provider, "refresh_token", refresh)
                .putSecret(provider, "device_id", device).putSecret(provider, "device_sign", sign)
                .putLong("expires_at", expiresAt).apply()
        }) { "账号已变化，请重新登录" }
    }

    suspend fun list(parent: String, page: Int): GuangyaProtocol.Page = owned { session ->
        val data = request(session, "/userres/v1/file/get_file_list", JSONObject()
            .put("parentId", parent.takeUnless { it in setOf("root", "0", "/") }.orEmpty())
            .put("page", page).put("pageSize", 100).put("orderBy", 0).put("sortType", 0))
        GuangyaProtocol.page(data, page)
    }

    /** 服务端搜索（`POST https://api.guangyapan.com/userres/v1/file/search_files`），支持全盘与指定目录。 */
    suspend fun searchFiles(
        keyword: String,
        parent: String = "root",
        page: Int = 0,
        pageSize: Int = 100,
    ): GuangyaProtocol.SearchPage = owned { session ->
        val body = GuangyaProtocol.searchRequestBody(keyword, parent, page, pageSize)
        val data = request(session, "/userres/v1/file/search_files", body)
        GuangyaProtocol.searchPage(data, parent.ifBlank { "root" }, page, pageSize)
    }

    suspend fun downloadUrl(fileId: String): String = owned { session ->
        GuangyaProtocol.downloadUrl(request(session, "/userres/v1/get_res_download_url", JSONObject().put("fileId", fileId)))
    }

    /** 光鸭的根目录在接口里是空 parentId。 */
    private fun parentId(parent: String): String = parent.takeUnless { it in setOf("root", "0", "/") }.orEmpty()

    private fun fileIds(files: List<String>): org.json.JSONArray {
        require(files.isNotEmpty()) { "请先选择文件" }
        require(files.none { it.isBlank() }) { "光鸭文件标识无效，请刷新目录后重试" }
        return org.json.JSONArray(files)
    }

    /** 光鸭的写操作都是异步任务，必须等到任务成功才算完成。 */
    private suspend fun waitTask(session: Session, result: JSONObject) {
        val taskId = GuangyaProtocol.first(result, "taskId", "task_id")
        if (taskId.isBlank()) return
        repeat(80) {
            kotlinx.coroutines.delay(750)
            val data = request(session, "/userres/v1/get_task_status", JSONObject().put("taskId", taskId))
            val status = data.optInt("status", -1)
            val detail = data.optJSONObject("detail")
            if (status == 2 || status == 3) {
                check(status == 2 && (detail?.optInt("code", 0) ?: 0) == 0) {
                    GuangyaProtocol.first(detail ?: JSONObject(), "msg", "message").ifBlank { "光鸭文件操作失败，请刷新目录后重试" }
                }
                return
            }
            check(status == 0 || status == 1) { "光鸭返回的任务状态异常，请刷新目录确认" }
        }
        error("光鸭操作仍在处理中，请稍后刷新目录确认结果")
    }

    suspend fun deleteFiles(files: List<com.fluxplayer.app.core.data.cloud.CloudRemoteFile>) = owned { session ->
        waitTask(session, request(session, "/userres/v1/file/delete_file", JSONObject().put("fileIds", fileIds(files.map { it.id }))))
    }

    suspend fun moveFiles(files: List<com.fluxplayer.app.core.data.cloud.CloudRemoteFile>, target: String) = owned { session ->
        require(files.none { it.directory && it.id == target }) { "不能移动到所选文件夹自身" }
        require(files.none { it.parentId == target }) { "所选文件已在目标目录中" }
        waitTask(
            session,
            request(session, "/userres/v1/file/move_file", JSONObject().put("fileIds", fileIds(files.map { it.id })).put("parentId", parentId(target))),
        )
    }

    suspend fun copyFiles(files: List<com.fluxplayer.app.core.data.cloud.CloudRemoteFile>, target: String) = owned { session ->
        require(files.none { it.directory && it.id == target }) { "不能复制到所选文件夹自身" }
        waitTask(
            session,
            request(session, "/nd.bizuserres.s/v1/file/copy_file", JSONObject().put("fileIds", fileIds(files.map { it.id })).put("parentId", parentId(target))),
        )
    }

    suspend fun fileDetail(fileId: String): com.fluxplayer.app.core.model.WebDavResource = owned { session ->
        require(fileId.isNotBlank()) { "文件标识无效" }
        val data = request(session, "/nd.bizuserres.s/v1/file/get_file_detail", JSONObject().put("fileId", fileId))
        GuangyaProtocol.file(data)
    }

    internal suspend fun featurePost(path: String, body: JSONObject): JSONObject = owned { session ->
        request(session, path, body)
    }

    private fun smsAccountHeaders(deviceId: String, deviceSign: String, extra: Map<String, String> = emptyMap()): Map<String, String> = buildMap {
        putAll(GuangyaProtocol.playbackHeaders)
        put("Origin", GuangyaProtocol.WEB)
        put("Accept", "*/*")
        put("X-Client-Id", GuangyaProtocol.CLIENT_ID)
        put("X-Client-Version", "0.0.1")
        put("X-Device-Id", URLEncoder.encode(deviceId, "UTF-8"))
        put("X-Device-Sign", URLEncoder.encode(deviceSign, "UTF-8"))
        put("X-Device-Model", "chrome%2F131.0.0.0")
        put("X-Device-Name", "PC-Chrome")
        put("X-Net-Work-Type", "NONE")
        put("X-Os-Version", "Win32")
        put("X-Platform-Version", "1")
        put("X-Protocol-Version", "301")
        put("X-Provider-Name", "NONE")
        put("X-Sdk-Version", "9.1.3")
        putAll(extra)
    }

    suspend fun sendSmsCode(rawPhone: String, captchaToken: String? = null): GuangyaSmsSendResult = withContext(Dispatchers.IO) {
        val phone = GuangyaProtocol.normalizeSmsPhone(rawPhone)
        val deviceId = UUID.randomUUID().toString().replace("-", "")
        val deviceSign = "wdi10.$deviceId${UUID.randomUUID().toString().replace("-", "")}"
        val accountHeaders = smsAccountHeaders(deviceId, deviceSign)
        val initBody = JSONObject()
            .put("client_id", GuangyaProtocol.CLIENT_ID)
            .put("action", "POST:/v1/auth/verification")
            .put("device_id", deviceId)
            .put("meta", JSONObject().put("phone_number", phone))
        if (!captchaToken.isNullOrBlank()) initBody.put("captcha_token", captchaToken)
        val (initCode, initJson) = raw("${GuangyaProtocol.ACCOUNT}/v1/shield/captcha/init", initBody, accountHeaders)
        val initData = GuangyaProtocol.checked(initCode, initJson)
        val token = GuangyaProtocol.first(initData, "captcha_token", "captchaToken")
        val captchaUrl = GuangyaProtocol.first(initData, "url", "captcha_url")
        if (token.isBlank()) {
            if (captchaUrl.isNotBlank()) return@withContext GuangyaSmsSendResult.CaptchaRequired(captchaUrl)
            error("光鸭未返回短信验证凭据，请改用网页登录")
        }
        val sendBody = JSONObject()
            .put("phone_number", phone)
            .put("target", "ANY")
            .put("client_id", GuangyaProtocol.CLIENT_ID)
        val (sendCode, sendJson) = raw(
            "${GuangyaProtocol.ACCOUNT}/v1/auth/verification",
            sendBody,
            smsAccountHeaders(deviceId, deviceSign, mapOf("X-Captcha-Token" to token)),
        )
        val sendData = GuangyaProtocol.checked(sendCode, sendJson)
        val verificationId = GuangyaProtocol.first(sendData, "verification_id", "verificationId")
        check(verificationId.isNotBlank()) { "光鸭未返回短信验证编号，请稍后重试" }
        GuangyaSmsSendResult.Sent(
            GuangyaSmsChallenge(
                phoneNumber = phone,
                verificationId = verificationId,
                captchaToken = token,
                deviceId = deviceId,
                deviceSign = deviceSign,
            ),
        )
    }

    suspend fun signInWithSms(challenge: GuangyaSmsChallenge, rawCode: String) {
        val code = rawCode.trim()
        require(code.isNotEmpty()) { "请输入短信验证码" }
        val credentialsJson = withContext(Dispatchers.IO) {
            val verifyBody = JSONObject()
                .put("verification_id", challenge.verificationId)
                .put("verification_code", code)
                .put("client_id", GuangyaProtocol.CLIENT_ID)
            val (verifyCode, verifyJson) = raw(
                "${GuangyaProtocol.ACCOUNT}/v1/auth/verification/verify",
                verifyBody,
                smsAccountHeaders(challenge.deviceId, challenge.deviceSign),
            )
            val verifyData = GuangyaProtocol.checked(verifyCode, verifyJson)
            val verificationToken = GuangyaProtocol.first(verifyData, "verification_token", "verificationToken")
            check(verificationToken.isNotBlank()) { "短信验证码校验失败，请重试" }

            val signInBody = JSONObject()
                .put("verification_code", code)
                .put("verification_token", verificationToken)
                .put("username", challenge.phoneNumber)
                .put("client_id", GuangyaProtocol.CLIENT_ID)
            val (signInCode, signInJson) = raw(
                "${GuangyaProtocol.ACCOUNT}/v1/auth/signin",
                signInBody,
                smsAccountHeaders(challenge.deviceId, challenge.deviceSign, mapOf("X-Captcha-Token" to challenge.captchaToken)),
            )
            val signInData = GuangyaProtocol.checked(signInCode, signInJson)
            val accessToken = GuangyaProtocol.first(signInData, "access_token", "accessToken")
            val refreshToken = GuangyaProtocol.first(signInData, "refresh_token", "refreshToken")
            check(accessToken.isNotBlank() && refreshToken.isNotBlank()) { "光鸭短信登录未返回有效凭据" }
            JSONObject(signInData.toString())
                .put("device_id", challenge.deviceId)
                .put("device_sign", challenge.deviceSign)
                .toString()
        }
        login(credentialsJson)
    }

    suspend fun renameFile(file: com.fluxplayer.app.core.data.cloud.CloudRemoteFile, newName: String) = owned { session ->
        val name = newName.trim()
        require(name.isNotEmpty() && name.none { it == '/' || it == '\\' || it.code < 32 }) { "文件名称无效" }
        waitTask(session, request(session, "/userres/v1/file/rename", JSONObject().put("fileId", file.id).put("newName", name)))
    }

    suspend fun createFolder(parent: String, name: String): String = owned { session ->
        val folderName = name.trim()
        require(folderName.isNotEmpty()) { "文件夹名称不能为空" }
        val data = request(
            session,
            "/userres/v1/file/create_dir",
            JSONObject().put("parentId", parentId(parent)).put("dirName", folderName).put("failIfNameExist", true),
        )
        GuangyaProtocol.first(data, "fileId", "file_id", "id").also { require(it.isNotBlank()) { "光鸭未返回新文件夹标识" } }
    }
}

data class GuangyaSmsChallenge(
    val phoneNumber: String,
    val verificationId: String,
    val captchaToken: String,
    val deviceId: String,
    val deviceSign: String,
)

sealed interface GuangyaSmsSendResult {
    data class Sent(val challenge: GuangyaSmsChallenge) : GuangyaSmsSendResult
    data class CaptchaRequired(val url: String) : GuangyaSmsSendResult
}
