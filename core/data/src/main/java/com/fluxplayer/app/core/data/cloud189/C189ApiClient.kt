package com.fluxplayer.app.core.data.cloud189

import android.util.Log
import com.fluxplayer.app.core.data.BaseCloudApiClient
import com.fluxplayer.app.core.data.CloudHttpClient
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class C189ApiClient(
    client: OkHttpClient = CloudHttpClient.DEFAULT,
) : BaseCloudApiClient(client.newBuilder().cookieJar(com.fluxplayer.app.core.data.security.CloudSessionCookieJar("cloud189", client.cookieJar)).build()) {

    companion object {
        private const val TAG = "C189Api"
        private const val API_BASE = "https://api.cloud.189.cn"
        private const val OPEN_API_BASE = "https://cloud.189.cn/api/open"
    }

    // 所有客户端读取同一份凭证，播放刷新后浏览页不会继续使用旧会话。
    var accessToken: String
        get() = C189AuthProvider.accessToken
        set(value) {
            C189AuthProvider.accessToken = value
        }
    var sessionKey: String
        get() = C189AuthProvider.sessionKey
        set(value) {
            C189AuthProvider.sessionKey = value
        }
    var sessionSecret: String
        get() = C189AuthProvider.sessionSecret
        set(value) {
            C189AuthProvider.sessionSecret = value
        }

    // ==================== 密码学工具 ====================

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5")
        return digest.digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun hmacSha1(key: ByteArray, data: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        // HMAC 的空密钥会补零到块长，避免 SecretKeySpec 拒绝空数组。
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(64) else key, "HmacSHA1"))
        val hash = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }

    private fun md5Signature(params: Map<String, String>): String {
        val sorted = params.entries.sortedBy { it.key }
        val raw = sorted.joinToString("&") { "${it.key}=${it.value}" }
        return md5(raw)
    }

    private fun buildDateHeader(): String {
        val sdf = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("GMT")
        return sdf.format(Date())
    }

    // ==================== 会话刷新辅助 ====================

    private suspend fun refreshSessionAndSync(expected: C189AuthProvider.Credentials): Boolean =
        C189AuthProvider.refreshMutex.withLock {
            if (C189AuthProvider.snapshot() !== expected) return@withLock C189AuthProvider.hasValidSession()
            try {
                val session = fetchSession(expected.accessToken)
                C189AuthProvider.replaceIfCurrent(expected, expected.copy(sessionKey = session.first, sessionSecret = session.second))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "恢复天翼会话失败", e)
                false
            }
        }

    private fun responseError(body: String, httpCode: Int): C189ApiException? {
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            null
        }
        val code = json?.let {
            listOf("errorCode", "res_code", "code").map { key -> it.optString(key, "") }
                .firstOrNull { value -> value.isNotBlank() && value != "0" && value != "200" && value != "SUCCESS" }
        }
        val message = json?.let {
            listOf("errorMsg", "res_message", "message", "msg").map { key -> it.optString(key, "") }
                .firstOrNull { value -> value.isNotBlank() }
        }.orEmpty()
        val errorMessage = if (json == null && C189SessionErrors.isAuthenticationError(body)) body else message
        return C189SessionErrors.classify(httpCode, code, errorMessage, json?.optBoolean("success", true) ?: true)
    }

    // ==================== API 请求 ====================

    /** GET — session HMAC-SHA1 签名 (api.cloud.189.cn) */
    private suspend fun signedGet(
        path: String,
        queryParams: Map<String, String> = emptyMap(),
        retry: Boolean = true,
    ): JSONObject {
        val requestRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val credentials = C189AuthProvider.snapshot()
        val sk = credentials.sessionKey
        val ss = credentials.sessionSecret
        if (sk.isBlank() || ss.isBlank()) {
            if (retry && (refreshSessionAndSync(credentials) || refreshAccessToken(credentials))) {
                return signedGet(path, queryParams, false)
            }
            throw C189ApiException("InvalidSessionKey", "未取得完整会话，请重新登录", true)
        }

        val date = buildDateHeader()
        val queryStr = if (queryParams.isNotEmpty()) {
            "?" + queryParams.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        } else {
            ""
        }

        val requestUri = path.substringBefore("?")
        val sigData = "SessionKey=$sk&Operate=GET&RequestURI=$requestUri&Date=$date"
        val sig = hmacSha1(ss.toByteArray(), sigData)

        val request = Request.Builder()
            .url("$API_BASE$path$queryStr")
            .get()
            .header("User-Agent", "okhttp/3.12.2")
            .header("accept", "application/json;charset=UTF-8")
            .header("sessionkey", sk)
            .header("signature", sig)
            .header("date", date)
            .build()

        Log.d(TAG, "signedGet: $path")

        val (httpCode, body) = executeRequestWithResponse(request) { resp ->
            resp.code to (resp.body?.string() ?: throw IllegalStateException("Empty response"))
        }
        val error = responseError(body, httpCode)
        com.fluxplayer.app.core.data.security.CloudSessionFence.checkCurrent("cloud189", requestRevision)
        if (error != null) {
            if (retry && error.authentication && (refreshSessionAndSync(credentials) || refreshAccessToken(credentials))) {
                return signedGet(path, queryParams, false)
            }
            throw error
        }
        return JSONObject(body)
    }

    /** POST — session HMAC-SHA1 签名 (api.cloud.189.cn) */
    private suspend fun signedPost(
        path: String,
        formParams: Map<String, String> = emptyMap(),
        retry: Boolean = true,
    ): JSONObject {
        val requestRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val credentials = C189AuthProvider.snapshot()
        val sk = credentials.sessionKey
        val ss = credentials.sessionSecret
        if (sk.isBlank() || ss.isBlank()) {
            if (retry && (refreshSessionAndSync(credentials) || refreshAccessToken(credentials))) {
                return signedPost(path, formParams, false)
            }
            throw C189ApiException("InvalidSessionKey", "未取得完整会话，请重新登录", true)
        }

        val date = buildDateHeader()
        val requestUri = path.substringBefore("?")
        val sigData = "SessionKey=$sk&Operate=POST&RequestURI=$requestUri&Date=$date"
        val sig = hmacSha1(ss.toByteArray(), sigData)

        val formBody = formParams.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }

        val request = Request.Builder()
            .url("$API_BASE$path")
            .post(formBody.toRequestBody(formUrlEncoded))
            .header("User-Agent", "okhttp/3.12.2")
            .header("accept", "application/json;charset=UTF-8")
            .header("sessionkey", sk)
            .header("signature", sig)
            .header("date", date)
            .build()

        Log.d(TAG, "signedPost: $path")

        val (httpCode, body) = executeRequestWithResponse(request) { resp ->
            resp.code to (resp.body?.string() ?: throw IllegalStateException("Empty response"))
        }
        val error = responseError(body, httpCode)
        com.fluxplayer.app.core.data.security.CloudSessionFence.checkCurrent("cloud189", requestRevision)
        if (error != null) {
            if (retry && error.authentication && (refreshSessionAndSync(credentials) || refreshAccessToken(credentials))) {
                return signedPost(path, formParams, false)
            }
            throw error
        }
        return JSONObject(body)
    }

    /** POST — accessToken + MD5 签名 → cloud.189.cn/api/open/ */
    private suspend fun openApiPost(
        actionPath: String,
        formParams: Map<String, String>,
        retry: Boolean = true,
    ): JSONObject {
        val requestRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val credentials = C189AuthProvider.snapshot()
        val at = credentials.accessToken
        if (at.isBlank()) throw IllegalStateException("未登录或 AccessToken 为空")

        val ts = System.currentTimeMillis().toString()
        val sigParams = linkedMapOf<String, String>()
        sigParams.putAll(formParams)
        sigParams["timestamp"] = ts
        sigParams["AccessToken"] = at
        val signature = md5Signature(sigParams)

        val formBody = formParams.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

        val request = Request.Builder()
            .url("$OPEN_API_BASE/$actionPath")
            .header("User-Agent", "Android")
            .header("Referer", "https://cloud.189.cn/web/main/")
            .header("accept", "application/json;charset=UTF-8")
            .header("Sign-Type", "1")
            .header("Signature", signature)
            .header("Timestamp", ts)
            .header("Accesstoken", at)
            .post(formBody.toRequestBody(formUrlEncoded))
            .build()

        Log.d(TAG, "openApiPost: $OPEN_API_BASE/$actionPath, ts=$ts")

        val (httpCode, respBody) = executeRequestWithResponse(request) { resp ->
            resp.code to (resp.body?.string() ?: throw IllegalStateException("Empty response"))
        }

        val error = responseError(respBody, httpCode)
        com.fluxplayer.app.core.data.security.CloudSessionFence.checkCurrent("cloud189", requestRevision)
        if (error != null) {
            if (retry && error.authentication && (refreshAccessToken(credentials))) {
                return openApiPost(actionPath, formParams, false)
            }
            throw error
        }
        return JSONObject(respBody)
    }

    /** GET — open API: cloud.189.cn/api/open/{actionPath} + MD5 签名 (参数放 URL) */
    private suspend fun openApiGet(
        actionPath: String,
        queryParams: Map<String, String>,
        retry: Boolean = true,
    ): JSONObject {
        val requestRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val credentials = C189AuthProvider.snapshot()
        val at = credentials.accessToken
        if (at.isBlank()) throw IllegalStateException("未登录或 AccessToken 为空")

        val ts = System.currentTimeMillis().toString()
        val sigParams = linkedMapOf<String, String>()
        sigParams.putAll(queryParams)
        sigParams["timestamp"] = ts
        sigParams["AccessToken"] = at
        val signature = md5Signature(sigParams)

        val queryStr = queryParams.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

        val request = Request.Builder()
            .url("$OPEN_API_BASE/$actionPath?$queryStr")
            .get()
            .header("User-Agent", "Android")
            .header("Referer", "https://cloud.189.cn/web/main/")
            .header("accept", "application/json;charset=UTF-8")
            .header("Sign-Type", "1")
            .header("Signature", signature)
            .header("Timestamp", ts)
            .header("Accesstoken", at)
            .build()

        val (httpCode, respBody) = executeRequestWithResponse(request) { resp ->
            resp.code to (resp.body?.string() ?: throw IllegalStateException("Empty response"))
        }

        val error = responseError(respBody, httpCode)
        com.fluxplayer.app.core.data.security.CloudSessionFence.checkCurrent("cloud189", requestRevision)
        if (error != null) {
            if (retry && error.authentication && (refreshAccessToken(credentials))) {
                return openApiGet(actionPath, queryParams, false)
            }
            throw error
        }
        return JSONObject(respBody)
    }

    // ==================== 登录 ====================

    suspend fun loginByCookies(cookies: String): Boolean {
        val loginRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val expected = C189AuthProvider.snapshot()
        try {
            val date = buildDateHeader()
            val requestUri = "/api/portal/loginByCookies.action"
            val sigData = "SessionKey=&Operate=GET&RequestURI=$requestUri&Date=$date"
            val signature = hmacSha1(ByteArray(0), sigData)

            val body = executeRequestWithResponse(
                Request.Builder()
                    .url("$API_BASE$requestUri")
                    .get()
                    .header("User-Agent", "okhttp/3.12.2")
                    .header("accept", "application/json;charset=UTF-8")
                    .header("sessionkey", "")
                    .header("signature", signature)
                    .header("date", date)
                    .header("Cookie", cookies)
                    .build(),
            ) { it.body?.string() } ?: return false
            val json = JSONObject(body)
            val token = json.optString("accessToken", "")
            val key = json.optString("sessionKey", "")
            val secret = json.optString("sessionSecret", "")
            if (token.isBlank() || key.isBlank() || secret.isBlank()) return false
            var accepted = false
            return com.fluxplayer.app.core.data.security.CloudSessionFence.commit("cloud189", loginRevision) {
                if (C189AuthProvider.snapshot() === expected) {
                    restoreCookies(cookies + ";" + saveCookies())
                    accepted = C189AuthProvider.replaceIfCurrent(expected, C189AuthProvider.Credentials(token, key, secret, json.optString("refreshToken", "")))
                }
            } && accepted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "loginByCookies failed", e)
        }
        return false
    }

    suspend fun loginByPassword(phone: String, password: String): Result<String> = runCatching {
        val loginRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val expected = C189AuthProvider.snapshot()
        val ua = C189AuthProvider.userAgent
        val appKey = "8025431004"
        val returnUrl = "https://m.cloud.189.cn/zhuanti/2020/loginErrorPc/index.html"

        // ---- 1) 获取加密公钥 ----
        val encryptRespBody = executeRequestOrNull(
            Request.Builder()
                .url("https://open.e.189.cn/api/logbox/config/encryptConf.do")
                .header("User-Agent", ua)
                .post("appId=$appKey".toRequestBody(formUrlEncoded))
                .build(),
        )
        if (encryptRespBody.isNullOrBlank()) throw IllegalStateException("[Step1] 获取加密配置失败: 空响应")

        val encryptJson = JSONObject(encryptRespBody)
        val encryptResult = encryptJson.optInt("result", -1)
        if (encryptResult != 0) throw IllegalStateException("[Step1] 加密配置失败: $encryptResult")
        val data = encryptJson.getJSONObject("data")
        val pubKey = data.getString("pubKey")
        val pre = data.getString("pre")

        // ---- 2) 获取登录页 lt / reqId / paramId ----
        val noRedirectClient = CloudHttpClient.NO_REDIRECT
        val unifyUrl = "https://cloud.189.cn/api/portal/unifyLoginForPC.action?" +
            "appId=$appKey&clientType=10020" +
            "&returnURL=${URLEncoder.encode(returnUrl, "UTF-8")}" +
            "&timeStamp=${System.currentTimeMillis()}"

        val location = withContext(Dispatchers.IO) {
            val resp = noRedirectClient.newCall(
                Request.Builder().url(unifyUrl).header("User-Agent", ua).get().build(),
            ).execute()
            val loc = resp.header("Location")
            resp.close()
            loc ?: throw IllegalStateException("[Step2] 未返回 302 Location")
        }

        val html = withContext(Dispatchers.IO) {
            val resp = noRedirectClient.newCall(
                Request.Builder().url(location).header("User-Agent", ua).get().build(),
            ).execute()
            val h = resp.body?.string()
            resp.close()
            h ?: throw IllegalStateException("[Step2] HTML 为空")
        }

        val lt = Regex("""lt\s*=\s*"([A-Fa-f0-9]+)"""").find(html)?.groupValues?.getOrNull(1)?.trim() ?: ""
        val reqId = Regex("""reqId\s*=\s*"([A-Fa-f0-9]+)"""").find(html)?.groupValues?.getOrNull(1)?.trim() ?: ""
        val paramId = Regex("""paramId\s*=\s*"([A-Fa-f0-9]+)"""").find(html)?.groupValues?.getOrNull(1)?.trim() ?: ""
        if (lt.isBlank()) throw IllegalStateException("[Step2] 未获取到 lt")

        // ---- 3) RSA 加密并提交登录 ----
        val rsaPhone = RsaHelper.encryptToRsaHex(phone, pubKey)
        val rsaPassword = RsaHelper.encryptToRsaHex(password, pubKey)

        val loginBody = buildString {
            append("appKey=$appKey")
            append("&accountType=02")
            append("&validateCode=")
            append("&captchaToken=")
            append("&dynamicCheck=FALSE")
            append("&clientType=1")
            append("&cb_SaveName=3")
            append("&isOauth2=false")
            append("&returnUrl=${URLEncoder.encode(returnUrl, "UTF-8")}")
            append("&paramId=$paramId")
            append("&userName=${URLEncoder.encode("$pre$rsaPhone", "UTF-8")}")
            append("&password=${URLEncoder.encode("$pre$rsaPassword", "UTF-8")}")
        }

        val loginRespBody = executeRequestOrNull(
            Request.Builder()
                .url("https://open.e.189.cn/api/logbox/oauth2/loginSubmit.do")
                .header("User-Agent", ua)
                .header("Referer", "https://open.e.189.cn/")
                .header("lt", lt)
                .header("REQID", reqId)
                .post(loginBody.toRequestBody(formUrlEncoded))
                .build(),
        )
        if (loginRespBody.isNullOrBlank()) throw IllegalStateException("[Step3] 登录请求返回空")

        val loginJson = JSONObject(loginRespBody)
        val loginResult = loginJson.optInt("result", -1)
        if (loginResult != 0) throw IllegalStateException("[Step3] 登录失败: ${loginJson.optString("msg")}")
        val toUrl = loginJson.optString("toUrl", "").ifBlank {
            throw IllegalStateException("[Step3] 无 toUrl")
        }

        // ---- 4) 获取 sessionKey / sessionSecret ----
        val sessionRespBody = withContext(Dispatchers.IO) {
            client.newCall(
                Request.Builder()
                    .url(
                        "https://api.cloud.189.cn/getSessionForPC.action?" +
                            "appId=$appKey&clientType=TELEPC&version=6.2" +
                            "&channelId=web_cloud.189.cn" +
                            "&rand=${System.currentTimeMillis()}" +
                            "&redirectURL=${URLEncoder.encode(toUrl, "UTF-8")}",
                    )
                    .header("User-Agent", ua)
                    .header("accept", "application/json;charset=UTF-8")
                    .post("".toRequestBody(null))
                    .build(),
            ).execute().use { it.body?.string() }
        }

        if (sessionRespBody.isNullOrBlank()) throw IllegalStateException("[Step4] 空响应")

        val sessionJson = JSONObject(sessionRespBody)
        val resCode = sessionJson.optString("res_code", "")
        if (resCode != "0") throw IllegalStateException("[Step4] 失败: $resCode ${sessionJson.optString("res_message")}")

        val sessionKey = sessionJson.getString("sessionKey")
        val sessionSecret = sessionJson.optString("sessionSecret", "")
        val refreshToken = sessionJson.optString("refreshToken", "")
        if (sessionKey.isBlank() || sessionSecret.isBlank()) throw IllegalStateException("登录未返回完整会话")

        // ---- 5) sessionKey 换 API accessToken ----
        val ts = System.currentTimeMillis().toString()
        val sigParams = mapOf("sessionKey" to sessionKey, "timestamp" to ts, "AppKey" to "600100422")
        val sig = md5Signature(sigParams)

        val atBody = withContext(Dispatchers.IO) {
            client.newCall(
                Request.Builder()
                    .url("https://cloud.189.cn/api/open/oauth2/getAccessTokenBySsKey.action?sessionKey=$sessionKey")
                    .header("User-Agent", ua)
                    .header("accept", "application/json;charset=UTF-8")
                    .header("Sign-Type", "1")
                    .header("Signature", sig)
                    .header("Timestamp", ts)
                    .header("AppKey", "600100422")
                    .get().build(),
            ).execute().use { it.body?.string() }
        } ?: "{}"
        val atJson = JSONObject(atBody)
        val accessToken = atJson.optString("accessToken", "")
        if (accessToken.isBlank()) throw IllegalStateException("[Step5] 换取 accessToken 失败: ${atBody.take(200)}")

        val loggedIn = C189AuthProvider.Credentials(accessToken, sessionKey, sessionSecret, refreshToken)
        var accepted = false
        check(com.fluxplayer.app.core.data.security.CloudSessionFence.commit("cloud189", loginRevision) {
            accepted = C189AuthProvider.replaceIfCurrent(expected, loggedIn)
            if (accepted) check(C189AuthProvider.savePassword(loggedIn, phone, password)) { "保存天翼自动登录信息失败" }
        } && accepted) { "登录状态已改变，请重试" }

        "ok"
    }

    // ==================== SMS 短信登录 ====================

    /**
     * 获取 SMS 登录用的 RSA 公钥 (GET 无 body, 不同于 PC 版)
     * @return Pair<pubKey, pre>
     */
    private suspend fun encryptConfForSms(): Pair<String, String> {
        val respBody = executeRequestOrNull(
            Request.Builder()
                .url("https://open.e.189.cn/api/logbox/config/encryptConf.do")
                .get()
                .header("User-Agent", C189AuthProvider.userAgent)
                .build(),
        ) ?: throw IllegalStateException("获取加密配置失败: 空响应")
        val json = JSONObject(respBody)
        val result = json.optInt("result", -1)
        if (result != 0) throw IllegalStateException("加密配置失败: result=$result")
        val data = json.getJSONObject("data")
        val pubKey = data.getString("pubKey")
        val pre = data.getString("pre")
        return Pair(pubKey, pre)
    }

    /** 解析 query-string 为 Map */
    private fun parseQueryString(qs: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (part in qs.split("&")) {
            val idx = part.indexOf('=')
            if (idx > 0) {
                map[part.substring(0, idx)] =
                    URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }
        }
        return map
    }

    /**
     * 发送短信验证码 (SMS 登录第 1-2 步)
     * @param phone 手机号
     * @return 成功返回 "ok", 失败抛异常
     */
    suspend fun sendSmsCode(phone: String): Result<String> = runCatching {
        // 1) 获取 RSA 公钥
        val (pubKey, pre) = encryptConfForSms()

        // 2) RSA 加密手机号
        val rsaPhone = RsaHelper.encryptToRsaHex(phone, pubKey)

        // 3) 发送验证码
        val body = buildString {
            append("apptype=wap")
            append("&appKey=cloud")
            append("&mobile=${URLEncoder.encode("$pre$rsaPhone", "UTF-8")}")
            append("&captchaToken=")
            append("&validateCode=")
            append("&guid=")
            append("&reqId=")
            append("&headerDeviceId=")
        }

        val respBody = executeRequestOrNull(
            Request.Builder()
                .url("https://open.e.189.cn/api/logbox/oauth2/sdk/sendSmsCode.do")
                .post(body.toRequestBody(formUrlEncoded))
                .header("User-Agent", C189AuthProvider.userAgent)
                .build(),
        ) ?: throw IllegalStateException("发送验证码失败: 空响应")

        val json = JSONObject(respBody)
        val result = json.optInt("result", -1)
        if (result != 0) {
            throw IllegalStateException("发送验证码失败: ${json.optString("message", "未知错误")}")
        }
        "ok"
    }

    /**
     * 短信验证码登录 (SMS 登录第 3-6 步，一站式完成)
     * @param phone 手机号
     * @param smsCode 验证码
     * @return 成功返回 "ok", 失败抛异常
     */
    suspend fun loginBySms(phone: String, smsCode: String): Result<String> = runCatching {
        val loginRevision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val expected = C189AuthProvider.snapshot()
        // 1) 获取 RSA 公钥
        val (pubKey, pre) = encryptConfForSms()

        // 2) RSA 加密手机号和验证码
        val rsaPhone = RsaHelper.encryptToRsaHex(phone, pubKey)
        val rsaCode = RsaHelper.encryptToRsaHex(smsCode, pubKey)

        // 3) 提交验证码登录
        val loginBody = buildString {
            append("apptype=wap")
            append("&loginType=2")
            append("&dynamicCheck=true")
            append("&appKey=cloud")
            append("&userName=${URLEncoder.encode("$pre$rsaPhone", "UTF-8")}")
            append("&password=${URLEncoder.encode("$pre$rsaCode", "UTF-8")}")
            append("&deviceInfo=")
            append("&jointWay=1|2")
            append("&jointVersion=v3.8.1")
            append("&operator=")
            append("&nwc=")
            append("&nws=2")
            append("&guid=")
            append("&reqId=")
            append("&headerDeviceId=")
        }

        val loginRespBody = executeRequestOrNull(
            Request.Builder()
                .url("https://open.e.189.cn/api/logbox/oauth2/oAuth2SdkLoginByPassword.do")
                .post(loginBody.toRequestBody(formUrlEncoded))
                .header("User-Agent", C189AuthProvider.userAgent)
                .build(),
        ) ?: throw IllegalStateException("[SMS Step3] 登录请求返回空")

        val loginJson = try {
            JSONObject(loginRespBody)
        } catch (e: Exception) {
            throw IllegalStateException("[SMS Step3] 响应非 JSON: ${loginRespBody.take(200)}", e)
        }
        val loginResult = loginJson.optInt("result", -1)
        if (loginResult != 0) {
            throw IllegalStateException("[SMS Step3] 登录失败(result=$loginResult): ${loginJson.optString("message", "未知错误")}")
        }

        // 4) 解析 returnParas → XXTEA 解密 paras → 获取 accessToken
        val returnParas = loginJson.optString("returnParas", "")
        if (returnParas.isBlank()) {
            throw IllegalStateException("[SMS Step4] returnParas 为空")
        }

        val returnParams = parseQueryString(returnParas)
        val encryptedParas = returnParams["paras"]
            ?: throw IllegalStateException("[SMS Step4] paras 字段缺失")

        val decryptedPars = try {
            XxteaHelper.decryptParas(encryptedParas)
        } catch (e: Exception) {
            throw IllegalStateException("[SMS Step4] XXTEA 解密失败: ${e.message}", e)
        }

        val parasMap = parseQueryString(decryptedPars)
        val smsAccessToken = parasMap["accessToken"]
            ?: throw IllegalStateException("[SMS Step4] accessToken 缺失")
        val smsRefreshToken = parasMap["refreshToken"] ?: ""
        val userId = parasMap["userId"] ?: ""

        // 5) 用 accessToken 换取 sessionKey (login4MergedClient)
        val session = login4MergedClient(smsAccessToken)
        var accepted = false
        check(com.fluxplayer.app.core.data.security.CloudSessionFence.commit("cloud189", loginRevision) {
            accepted = C189AuthProvider.replaceIfCurrent(expected, session.copy(refreshToken = smsRefreshToken))
        } && accepted) { "登录状态已改变，请重试" }

        "ok"
    }

    /**
     * 用 accessToken 换取移动端 sessionKey/sessionSecret (SMS 登录内部使用)
     * 调用 api.cloud.189.cn/login4MergedClient.action
     */
    private suspend fun login4MergedClient(at: String): C189AuthProvider.Credentials {
        val deviceModel = randomDeviceModel()
        val rand = System.currentTimeMillis().toString()

        val params = linkedMapOf(
            "rand" to rand,
            "accessToken" to at,
            "clientType" to "TELEANDROID",
            "version" to "8.9.0",
            "clientSn" to "",
            "model" to deviceModel,
            "osFamily" to "Android",
            "osVersion" to "29",
            "networkAccessMode" to "WIFI",
            "telecomsOperator" to "460011",
            "channelId" to "nearme",
        )

        val queryStr = params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }

        val body = executeRequestWithResponse(
            Request.Builder()
                .url("$API_BASE/login4MergedClient.action?$queryStr")
                .get()
                .header("User-Agent", "okhttp/3.12.2")
                .header("accept", "application/json;charset=UTF-8")
                .header("appkey", "600100885")
                .build(),
        ) { it.body?.string() }
            ?: throw IllegalStateException("[login4MergedClient] 空响应")

        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw IllegalStateException("[login4MergedClient] 响应非 JSON: ${body.take(200)}", e)
        }
        val resCode = json.optInt("res_code", -1)
        if (resCode != 0) {
            throw IllegalStateException(
                "[login4MergedClient] 失败: $resCode ${json.optString("res_message", "")}",
            )
        }

        val accessToken = json.optString("eAccessToken", at)
        val sessionKey = json.getString("sessionKey")
        val sessionSecret = json.optString("sessionSecret", "")
        check(sessionKey.isNotBlank() && sessionSecret.isNotBlank()) { "登录未返回完整会话" }

        // 同时保存 family 系列 token (家庭云)
        val familySk = json.optString("familySessionKey", "")
        val familySs = json.optString("familySessionSecret", "")
        if (familySk.isNotBlank()) {
            C189AuthProvider.setFamilyTokens(familySk, familySs)
        }

        return C189AuthProvider.Credentials(accessToken, sessionKey, sessionSecret)
    }

    /** 随机设备型号 (Xiaomi 系列, 来自海阔视界) */
    private fun randomDeviceModel(): String {
        val devices = arrayOf(
            "2312DRAABC", "2312DR AABI", "2312DR AABG", "2310RK86C", "2310RK86I",
            "2311RK78C", "2304FPN6DC", "2306EPN60G", "23026PC78C", "23026PC78I",
            "23013PC75G", "23013PC75I", "24122RKC7C", "24127RK2CC", "24108PN61G",
            "24108PN61I", "24097PN53G", "24097PN53I", "24129PN74C", "24129PN74G",
            "24129PN74I", "2412DRT0AC", "2412DPC0AG", "2412DPC0AI", "2510DRK44C",
            "25102RKBEC", "25087PN36C", "25098PN5AC", "25010PN30G", "25067PYE3C",
        )
        return devices[(Math.random() * devices.size).toInt()]
    }

    /** 尝试 URL 解码文件名（API 可能返回含百分号编码的中文）。
     * 仅在字符串包含 %XX 模式时才解码，并保护 literal '+' 不被误转为空格。 */
    internal fun String.tryUrlDecode(): String {
        if (!Regex("%[0-9A-Fa-f]{2}").containsMatchIn(this)) return this
        return try {
            URLDecoder.decode(this.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            this
        }
    }

    // ==================== Token 刷新 ====================

    suspend fun refreshAccessToken(expected: C189AuthProvider.Credentials = C189AuthProvider.snapshot()): Boolean =
        C189AuthProvider.refreshMutex.withLock {
            if (C189AuthProvider.snapshot() !== expected) return@withLock C189AuthProvider.hasValidSession()
            var current = expected
            try {
                if (current.refreshToken.isNotBlank()) {
                    val body = executeRequestOrNull(
                        Request.Builder()
                            .url("https://open.e.189.cn/api/oauth2/refreshToken.do")
                            .header("User-Agent", C189AuthProvider.userAgent)
                            .post(
                                (
                                    "clientId=8025431004&refreshToken=" + URLEncoder.encode(current.refreshToken, "UTF-8") +
                                        "&grantType=refresh_token&format=json"
                                    ).toRequestBody(formUrlEncoded),
                            )
                            .build(),
                    ) ?: throw IllegalStateException("刷新凭证响应为空")
                    val json = JSONObject(body)
                    val newToken = json.optString("accessToken", "")
                    if (newToken.isNotBlank()) {
                        val lifetime = json.optLong("expiresIn", json.optLong("expires_in", 0))
                        val refreshed = current.copy(
                            accessToken = newToken,
                            sessionKey = "",
                            sessionSecret = "",
                            refreshToken = json.optString("refreshToken", "").ifBlank { current.refreshToken },
                            expiresIn = if (lifetime > 0) System.currentTimeMillis() + lifetime * 1000 else 0,
                        )
                        // 刷新令牌可能轮换，先保存新凭证；后续会话请求超时也不能丢失它。
                        if (!C189AuthProvider.replaceIfCurrent(current, refreshed)) return@withLock false
                        current = C189AuthProvider.snapshot()
                    }
                }
                if (current === expected && current.sessionKey.isNotBlank()) {
                    val timestamp = System.currentTimeMillis().toString()
                    val signature = md5Signature(mapOf("sessionKey" to current.sessionKey, "timestamp" to timestamp, "AppKey" to "600100422"))
                    val body = executeRequestOrNull(
                        Request.Builder()
                            .url("$OPEN_API_BASE/oauth2/getAccessTokenBySsKey.action?sessionKey=${URLEncoder.encode(current.sessionKey, "UTF-8")}")
                            .header("User-Agent", C189AuthProvider.userAgent)
                            .header("Sign-Type", "1")
                            .header("Signature", signature)
                            .header("Timestamp", timestamp)
                            .header("AppKey", "600100422")
                            .build(),
                    ) ?: return@withLock false
                    val token = JSONObject(body).optString("accessToken", "")
                    if (token.isBlank()) return@withLock false
                    val refreshed = current.copy(accessToken = token, sessionKey = "", sessionSecret = "", expiresIn = 0)
                    if (!C189AuthProvider.replaceIfCurrent(current, refreshed)) return@withLock false
                    current = C189AuthProvider.snapshot()
                }
                if (current.accessToken.isBlank()) return@withLock false
                val session = fetchSession(current.accessToken)
                C189AuthProvider.replaceIfCurrent(current, current.copy(sessionKey = session.first, sessionSecret = session.second))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "刷新天翼凭证或会话失败", e)
                false
            }
        }

    /** 以实际返回的完整会话为准，不根据 res_code 猜测是否包含会话。 */
    private suspend fun fetchSession(token: String): Pair<String, String> {
        val encodedToken = URLEncoder.encode(token, "UTF-8")
        val urls = listOf(
            "$API_BASE/getSessionForPC.action?appId=8025431004&clientType=TELEPC&version=6.2&channelId=web_cloud.189.cn&accessToken=$encodedToken",
            "$API_BASE/loginByOpen189AccessToken.action?accessToken=$encodedToken",
            "$API_BASE/login4MergedClient.action?accessToken=$encodedToken&clientType=TELEANDROID&version=8.9.0",
        )
        for (url in urls) {
            val body = executeRequestOrNull(
                Request.Builder().url(url).header("User-Agent", "Android")
                    .header("accept", "application/json;charset=UTF-8")
                    .header("appkey", "600100885").build(),
            ) ?: continue
            val json = JSONObject(body)
            val key = json.optString("sessionKey", "")
            val secret = json.optString("sessionSecret", "")
            if (key.isNotBlank() && secret.isNotBlank()) return key to secret
        }
        throw C189ApiException("InvalidSessionKey", "无法恢复完整会话，请重新登录", true)
    }

    suspend fun keepAlive(): Result<Unit> = runCatching {
        signedGet("/keepUserSession.action", mapOf("clientType" to "TELEPC", "version" to "6.2", "channelId" to "web_cloud.189.cn"))
        Unit
    }

    fun getSessionCookie(): String = buildString {
        if (sessionKey.isNotBlank()) append("sessionKey=$sessionKey; ")
        if (sessionSecret.isNotBlank()) append("sessionSecret=$sessionSecret; ")
        if (accessToken.isNotBlank()) append("accessToken=$accessToken")
    }

    fun isLoggedIn(): Boolean = C189AuthProvider.hasValidSession()

    private data class FamilyAccess(val credentials: C189AuthProvider.Credentials, val cookie: String, val token: String)
    private var familyAccess: FamilyAccess? = null
    private val familyAccessMutex = kotlinx.coroutines.sync.Mutex()
    private val familyClient: OkHttpClient by lazy {
        client.newBuilder()
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .followRedirects(false)
            .build()
    }

    /** 网页扩展接口沿用网页登录 Cookie，上传和家庭云先取得网页会话。 */
    private suspend fun webFeatureRequest(
        path: String,
        params: Map<String, String> = emptyMap(),
        post: Boolean = false,
        jsonBody: Boolean = false,
        public: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
        jsonPayload: JSONObject? = null,
        retry: Boolean = true,
    ): JSONObject {
        val expected = C189AuthProvider.snapshot()
        val revision = com.fluxplayer.app.core.data.security.CloudSessionFence.current("cloud189")
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("cloud.189.cn").addPathSegments("api/$path")
        if (!post) params.forEach { (key, value) -> url.addQueryParameter(key, value) }
        url.addQueryParameter("noCache", System.currentTimeMillis().toString())
        val request = Request.Builder().url(url.build())
            .header("Accept", "application/json;charset=UTF-8").header("Referer", "https://cloud.189.cn/web/")
            .header("Origin", "https://cloud.189.cn").header("User-Agent", C189AuthProvider.userAgent).header("Sign-Type", "1")
        val cookies = saveCookies().ifBlank { getSessionCookie() }
        if (public) request.header("Cookie", "") else if (cookies.isNotBlank()) request.header("Cookie", cookies)
        extraHeaders.forEach { (key, value) -> request.header(key, value) }
        if (post) {
            val payload = jsonPayload ?: JSONObject(params).also { typed ->
                if (params.containsKey("fileIdList")) typed.put("fileIdList", JSONArray(params.getValue("fileIdList")))
            }
            request.post(if (jsonBody || jsonPayload != null) payload.toString().toRequestBody(jsonMediaType) else params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }.toRequestBody(formUrlEncoded))
        }
        val (code, text) = executeRequestWithResponse(request.build()) { response ->
            response.code to response.body?.string().orEmpty()
        }
        com.fluxplayer.app.core.data.security.CloudSessionFence.checkCurrent("cloud189", revision)
        val error = responseError(text, code)
        if (error != null) {
            if (!public && retry && error.authentication && renewWebSession(expected, revision)) {
                return webFeatureRequest(path, params, post, jsonBody, public, extraHeaders, jsonPayload, retry = false)
            }
            throw error
        }
        check(code in 200..299) { "天翼网页接口请求失败（HTTP $code）" }
        if (!public) C189AuthProvider.persist()
        return JSONObject(text)
    }

    private suspend fun renewWebSession(expected: C189AuthProvider.Credentials, revision: Long): Boolean =
        com.fluxplayer.app.core.data.security.CloudSessionFence.refreshMutex("cloud189-web").withLock {
            com.fluxplayer.app.core.data.security.CloudSessionFence.checkCurrent("cloud189", revision)
            if (C189AuthProvider.snapshot() !== expected) return@withLock C189AuthProvider.hasValidSession()
            val saved = C189AuthProvider.passwordFor(expected)
            if (saved == null) return@withLock refreshAccessToken(expected)
            val result = loginByPassword(saved.first, saved.second)
            if (result.isFailure) {
                val cause = result.exceptionOrNull()
                if (cause is CancellationException) throw cause
                C189AuthProvider.blockPassword(expected)
                return@withLock false
            }
            true
        }

    private suspend fun familyAccessToken(): String = familyAccessMutex.withLock {
        val expected = C189AuthProvider.snapshot()
        val cookie = saveCookies()
        familyAccess?.takeIf { it.credentials === expected && it.cookie == cookie }?.let { return@withLock it.token }
        val session = webFeatureRequest("portal/v2/getUserBriefInfo.action").optString("sessionKey")
        check(session.isNotBlank()) { "天翼未返回网页会话，请重新登录" }
        val timestamp = System.currentTimeMillis().toString()
        val headers = mapOf("AppKey" to "600100422", "Timestamp" to timestamp)
        val result = webFeatureRequest(
            "open/oauth2/getAccessTokenBySsKey.action",
            mapOf("sessionKey" to session),
            extraHeaders = headers + ("Signature" to md5Signature(headers + ("sessionKey" to session))),
        )
        val token = result.optString("accessToken")
        check(token.isNotBlank()) { "天翼未返回家庭云授权，请重新登录" }
        check(C189AuthProvider.snapshot() === expected) { "天翼账号已变化，请重新操作" }
        familyAccess = FamilyAccess(expected, saveCookies(), token)
        token
    }

    internal suspend fun featureRequest(path: String, params: Map<String, String>, post: Boolean = false, extraHeaders: Map<String, String> = emptyMap()): JSONObject {
        if (path.startsWith("family/")) {
            repeat(2) { attempt ->
                val token = familyAccessToken()
                val timestamp = System.currentTimeMillis().toString()
                val url = okhttp3.HttpUrl.Builder().scheme("https").host("api.cloud.189.cn").addPathSegments("open/$path")
                params.forEach { (key, value) -> url.addQueryParameter(key, value) }
                val request = Request.Builder().url(url.build())
                    .header("AccessToken", token).header("Timestamp", timestamp).header("Sign-Type", "1")
                    .header("Signature", md5Signature(params + mapOf("AccessToken" to token, "Timestamp" to timestamp)))
                    .header("Accept", "application/json;charset=UTF-8").header("User-Agent", C189AuthProvider.userAgent)
                    .header("Referer", "https://cloud.189.cn/web/").header("Origin", "https://cloud.189.cn").build()
                val (httpCode, isSuccessful, body) = withContext(Dispatchers.IO) {
                    familyClient.newCall(request).execute().use {
                        Triple(it.code, it.isSuccessful, it.body?.string().orEmpty())
                    }
                }
                val error = responseError(body, httpCode)
                if (error != null && error.authentication && attempt == 0) {
                    familyAccessMutex.withLock { if (familyAccess?.token == token) familyAccess = null }
                } else {
                    if (error != null) throw error
                    check(isSuccessful) { "天翼家庭云请求失败（HTTP $httpCode）" }
                    return JSONObject(body)
                }
            }
            error("天翼家庭云授权已失效，请重新登录")
        }
        if (path.startsWith("security/") || path.startsWith("portal/") || path in setOf("share/createBatchShare.action", "share/createShareLink.action")) {
            val webPath = if (path.startsWith("share/")) "open/$path" else path
            // 批量分享的 shareType/expireTime 服务端按数字解析，字符串化会被丢进默认值
            val batchPayload = if (path == "share/createBatchShare.action") {
                JSONObject().apply {
                    params["fileIdList"]?.let { put("fileIdList", JSONArray(it)) }
                    params["shareType"]?.toIntOrNull()?.let { put("shareType", it) }
                    params["expireTime"]?.toIntOrNull()?.let { put("expireTime", it) }
                }
            } else null
            return webFeatureRequest(webPath, params, post, jsonBody = batchPayload != null, jsonPayload = batchPayload, extraHeaders = extraHeaders)
        }
        return if (post) openApiPost(path, params) else openApiGet(path, params)
    }

    fun clearCookies() = C189Cookies.clear()
    fun saveCookies(): String = C189Cookies.save()
    fun restoreCookies(cookies: String) = C189Cookies.restore(cookies)

    // ==================== 文件操作 API ====================

    suspend fun listFiles(
        folderId: String = "-11",
        pageNum: Int = 1,
        pageSize: Int = 60,
        orderBy: String = "lastOpTime",
        descending: Boolean = true,
    ): Result<C189ListResult> = runCatching {
        val params = linkedMapOf(
            "folderId" to folderId,
            "pageNum" to pageNum.toString(),
            "pageSize" to pageSize.toString(),
            "mediaType" to "0",
            "iconOption" to "5",
            "orderBy" to orderBy,
            "descending" to descending.toString(),
        )
        // 直接用 openApi GET 请求（cloud.189.cn/api/open/），与 openApiPost 同样的 MD5 签名
        val json = openApiGet("file/listFiles.action", params)
        parseFileListResponse(json, defaultParentId = folderId)
    }

    /**
     * 服务端递归搜索（`open/file/searchFiles.action`）。
     * 支持从根目录（`-11`）或任意子目录递归搜索。
     * @param fileType `"0"`=全部、`"1"`=仅文件、`"2"`=仅文件夹
     */
    suspend fun searchFiles(
        filename: String,
        folderId: String = "-11",
        pageNum: Int = 1,
        pageSize: Int = 100,
        fileType: String = "0",
    ): Result<C189ListResult> = runCatching {
        val trimmed = filename.trim()
        require(trimmed.isNotBlank()) { "搜索关键词不能为空" }
        val params = linkedMapOf(
            "folderId" to folderId,
            "pageNum" to pageNum.toString(),
            "pageSize" to pageSize.toString(),
            "recursive" to "1",
            "fileType" to fileType,
            "mediaType" to "0",
            "iconOption" to "5",
            "filename" to trimmed,
        )
        val json = openApiGet("file/searchFiles.action", params)
        parseFileListResponse(json, defaultParentId = folderId)
    }

    private fun parseFileListResponse(json: JSONObject, defaultParentId: String): C189ListResult {
        // 尝试两种响应格式: "fileListAO"（或顶层 folderList/fileList） 或 "data" 数组
        val container = json.optJSONObject("fileListAO")
            ?: json.takeIf { it.has("folderList") || it.has("fileList") }
        val items = if (container != null) {
            val folders = container.optJSONArray("folderList") ?: JSONArray()
            val files = container.optJSONArray("fileList") ?: JSONArray()
            val result = mutableListOf<C189FileItem>()

            // 文件夹（isDir = true, 缩略图无）
            for (i in 0 until folders.length()) {
                val f = folders.getJSONObject(i)
                result.add(
                    C189FileItem(
                        id = f.optString("id", ""),
                        name = f.optString("name", ""),
                        isDir = true,
                        size = f.optLong("size", 0),
                        lastOpTime = f.optString("lastOpTime", ""),
                        createDate = f.optString("createDate", ""),
                        fileCount = f.optInt("fileCount", 0),
                        folderSize = f.optLong("fileListSize", 0),
                        mediaType = -1,
                        thumbnailUrl = null,
                        parentId = f.optString("parentId", "").ifBlank { defaultParentId },
                    ),
                )
            }

            // 文件（isDir = false, 缩略图取 icon 对象）
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val icon = f.optJSONObject("icon")
                result.add(
                    C189FileItem(
                        id = f.optString("id", ""),
                        name = f.optString("name", ""),
                        isDir = false,
                        size = f.optLong("size", 0),
                        lastOpTime = f.optString("lastOpTime", ""),
                        createDate = f.optString("createDate", ""),
                        fileCount = 0,
                        mediaType = f.optInt("mediaType", -1),
                        thumbnailUrl = icon?.optString("smallUrl", null) ?: icon?.optString("largeUrl", null),
                        parentId = f.optString("parentId", "").ifBlank { defaultParentId },
                    ),
                )
            }
            result
        } else {
            val itemsArray = json.optJSONArray("data") ?: JSONArray()
            (0 until itemsArray.length()).map { i ->
                val item = itemsArray.getJSONObject(i)
                C189FileItem(
                    id = item.optString("id", ""),
                    name = item.optString("name", ""),
                    isDir = item.optBoolean("isDir", false),
                    size = item.optLong("size", 0),
                    lastOpTime = item.optString("lastOpTime", ""),
                    createDate = item.optString("createDate", ""),
                    fileCount = item.optInt("fileCount", 0),
                    folderSize = item.optLong("fileListSize", 0),
                    mediaType = item.optInt("mediaType", -1),
                    thumbnailUrl = item.optString("thumbnailUrl", null),
                    parentId = item.optString("parentId", "").ifBlank { defaultParentId },
                )
            }
        }
        val total = container?.optInt("count", json.optInt("count", 0))
            ?: json.optInt("count", json.optInt("totalCount", 0))
        return C189ListResult(items, total)
    }

    suspend fun getVideoPlayUrl(fileId: String, retry: Boolean = true): Result<String> = runCatching {
        val credentials = C189AuthProvider.snapshot()
        // cloud.189.cn/api/portal/getNewVlcVideoPlayUrl.action — Cookie 认证，无需签名
        val (httpCode, body) = executeRequestWithResponse(
            Request.Builder()
                .url("https://cloud.189.cn/api/portal/getNewVlcVideoPlayUrl.action?fileId=$fileId&type=2")
                .header("Cookie", "COOKIE_LOGIN_USER=${credentials.accessToken}")
                .get()
                .header("User-Agent", "Android")
                .header("accept", "application/json;charset=UTF-8")
                .header("sign-type", "1")
                .build(),
        ) { resp ->
            resp.code to (resp.body?.string() ?: throw IllegalStateException("Empty response"))
        }
        val error = responseError(body, httpCode)
        if (error != null) {
            if (retry && error.authentication && refreshAccessToken(credentials)) {
                return@runCatching getVideoPlayUrl(fileId, false).getOrThrow()
            }
            throw error
        }
        val json = JSONObject(body)
        val url = json.optJSONObject("normal")?.optString("url", "").orEmpty()
            .ifBlank { json.optString("playUrl", "") }
            .ifBlank { json.optString("url", "") }
        check(url.isNotBlank()) { "天翼云盘未返回播放地址" }
        url
    }

    suspend fun getDownloadUrl(fileId: String): Result<String> = runCatching {
        val json = webFeatureRequest("open/file/getFileDownloadUrl.action", mapOf("fileId" to fileId, "dt" to "1"))
        json.optString("fileDownloadUrl", "").replace("&amp;", "&").also { check(it.startsWith("http://") || it.startsWith("https://")) { "天翼未返回有效下载链接" } }
    }

    suspend fun createFolder(parentFolderId: String, folderName: String): Result<Boolean> = runCatching {
        val json = webFeatureRequest("open/file/createFolder.action", mapOf("parentFolderId" to parentFolderId, "folderName" to folderName), post = true)
        check(json.optString("res_code") == "0" || json.optString("id").isNotBlank()) { "天翼未确认文件夹创建，请刷新目录确认" }
        true
    }

    suspend fun renameFile(fileId: String, newName: String, isFolder: Boolean = false): Result<Boolean> = runCatching {
        val params = if (isFolder) mapOf("folderId" to fileId, "destFolderName" to newName) else mapOf("fileId" to fileId, "destFileName" to newName)
        val json = webFeatureRequest(if (isFolder) "open/file/renameFolder.action" else "open/file/renameFile.action", params, post = true)
        check(json.optString("res_code") == "0" || json.optString("id") == fileId && json.optString("name") == newName) { "天翼未确认重命名结果，请刷新目录确认" }
        true
    }

    private suspend fun batchFiles(type: String, files: List<C189FileItem>, target: String? = null, shareId: String? = null, accessCode: String = ""): Boolean {
        require(files.isNotEmpty() && files.all { it.id.isNotBlank() && it.id != "-11" }) { "请选择有效的天翼文件" }
        val infos = JSONArray(files.map { JSONObject().put("fileId", it.id).put("fileName", it.name).put("isFolder", if (it.isDir) 1 else 0) })
        val params = mutableMapOf("type" to type, "taskInfos" to infos.toString())
        if (target != null) params["targetFolderId"] = target
        if (shareId != null) { params["shareId"] = shareId; params["copyType"] = "1" }
        val cookies = saveCookies().ifBlank { getSessionCookie() } + if (shareId != null && accessCode.isNotBlank()) "; share_$shareId=$accessCode" else ""
        val created = webFeatureRequest("open/batch/createBatchTask.action", params, post = true, extraHeaders = mapOf("Cookie" to cookies))
        val taskId = created.optString("taskId")
        check(taskId.isNotBlank()) { "天翼未返回文件操作任务编号，请刷新确认" }
        repeat(40) {
            val result = webFeatureRequest("open/batch/checkBatchTask.action", mapOf("taskId" to taskId, "type" to type), post = true)
            val status = result.optInt("taskStatus", -1)
            check(status != 2) { "天翼目标目录有同名文件，请更换目录或重命名后重试" }
            check(status in setOf(1, 3, 4) && result.optInt("failedCount", 0) == 0) { "天翼文件操作失败，请刷新目录确认" }
            if (status == 4) {
                val succeeded = result.optInt("successedCount", -1)
                check(result.optInt("failedCount", -1) == 0 && succeeded >= files.size && succeeded >= result.optInt("subTaskCount", 0)) { "天翼未确认全部文件操作完成，请刷新目录确认" }
                return true
            }
            kotlinx.coroutines.delay(750)
        }
        error("天翼文件操作仍在处理中，请稍后刷新确认，避免重复提交")
    }

    suspend fun deleteFiles(files: List<C189FileItem>): Result<Boolean> = runCatching { batchFiles("DELETE", files) }

    suspend fun moveFiles(files: List<C189FileItem>, targetFolderId: String): Result<Boolean> = runCatching {
        require(files.none { it.id == targetFolderId }) { "不能将文件夹移动到自身" }
        batchFiles("MOVE", files, targetFolderId)
    }

    suspend fun copyFiles(files: List<C189FileItem>, targetFolderId: String): Result<Boolean> = runCatching {
        require(files.none { it.id == targetFolderId }) { "不能将文件夹复制到自身" }
        batchFiles("COPY", files, targetFolderId)
    }

    // ==================== 分享 ====================

    data class ShareInfo(
        val shareKey: String,
        val sharePwd: String = "",
    ) {
        val normalizedUrl: String get() = "https://cloud.189.cn/t/$shareKey" +
            (if (sharePwd.isNotEmpty()) " 访问码：$sharePwd" else "")
    }

    /** 纯客户端解析分享链接，支持 /t/ 和 ?code= 两种格式 */
    fun parseShareUrl(rawUrl: String): ShareInfo? {
        val link = Regex("https?://cloud\\.189\\.cn/[^\\s]+", RegexOption.IGNORE_CASE).find(rawUrl.trim())?.value ?: return null
        val uri = try { java.net.URI(link) } catch (_: Exception) { return null }
        val shareKey = Regex("/t/([A-Za-z0-9]+)").find(uri.path.orEmpty())?.groupValues?.get(1)
            ?: Regex("(?:^|&)code=([A-Za-z0-9]+)").find(uri.rawQuery.orEmpty())?.groupValues?.get(1) ?: return null
        val pwd = Regex("[?&](?:accessCode|pwd|password|passcode)=([A-Za-z0-9]+)", RegexOption.IGNORE_CASE).find(link)?.groupValues?.get(1)
            ?: Regex("(?:访问码|提取码|密码)[:：\\s-]*([A-Za-z0-9]{1,12})").find(rawUrl)?.groupValues?.get(1).orEmpty()
        return ShareInfo(shareKey, pwd)
    }

    fun isShareUrl(url: String): Boolean =
        Regex("""cloud\.189\.cn/(?:t/|.*\?code=)[a-zA-Z0-9]+""", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /** 通过分享码获取分享基本信息（无需登录，accessCode 在 listShareDir 时使用） */
    suspend fun getShareInfoByCode(shareKey: String, sharePwd: String = ""): JSONObject {
        val info = webFeatureRequest("open/share/getShareInfoByCodeV2.action", mapOf("shareCode" to shareKey), public = true)
        val folder = info.optString("isFolder") in setOf("true", "1")
        info.put("isFolder", folder)
        check(!info.optBoolean("needAccessCode", info.optInt("shareType") == 3) || sharePwd.isNotBlank()) { "该天翼分享需要访问码，请补充后重试" }
        if (sharePwd.isNotBlank() || info.optString("shareId").isBlank()) {
            val checked = webFeatureRequest("open/share/checkAccessCode.action", mapOf("shareCode" to shareKey, "accessCode" to sharePwd), public = true)
            // 天翼有时把 shareId 返回成数字，optString 会做字符串化，避免直接 getString 抛异常
            info.put("shareId", checked.optString("shareId"))
        }
        check(info.optString("shareId").isNotBlank() && info.optString("fileId").isNotBlank()) { "天翼没有返回有效分享凭证，请确认访问码" }
        return info
    }

    /** 列出分享目录下的文件（无需登录） */
    suspend fun listShareDir(
        shareId: String,
        fileId: String,
        isFolder: Boolean,
        shareMode: Int,
        pageNum: Int = 1,
        pageSize: Int = 200,
        accessCode: String = "",
    ): C189ListResult {
        val params = linkedMapOf(
            "shareId" to shareId,
            "fileId" to fileId,
            "isFolder" to isFolder.toString(),
            "shareMode" to shareMode.toString(),
            "pageNum" to pageNum.toString(),
            "pageSize" to pageSize.toString(),
        )
        if (accessCode.isNotEmpty()) params["accessCode"] = accessCode
        if (isFolder) params["shareDirFileId"] = fileId
        params["iconOption"] = "5"
        params["orderBy"] = "lastOpTime"
        params["descending"] = "true"
        val json = webFeatureRequest("open/share/listShareDir.action", params, public = true, extraHeaders = if (accessCode.isNotBlank()) mapOf("Cookie" to "share_$shareId=$accessCode") else emptyMap())
        val fileListAO = json.optJSONObject("fileListAO")
            ?: throw IllegalStateException("响应中缺少 fileListAO")
        val folders = fileListAO.optJSONArray("folderList") ?: JSONArray()
        val files = fileListAO.optJSONArray("fileList") ?: JSONArray()
        val items = mutableListOf<C189FileItem>()
        for (i in 0 until folders.length()) {
            val f = folders.getJSONObject(i)
            items.add(
                C189FileItem(
                    id = f.optString("id", ""),
                    name = f.optString("name", "").tryUrlDecode(),
                    isDir = true,
                    size = f.optLong("size", 0),
                    lastOpTime = f.optString("lastOpTime", ""),
                    createDate = f.optString("createDate", ""),
                    fileCount = f.optInt("fileCount", 0),
                    folderSize = f.optLong("fileListSize", 0),
                    md5 = f.optString("md5", ""),
                ),
            )
        }
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            items.add(
                C189FileItem(
                    id = f.optString("id", ""),
                    name = f.optString("name", "").tryUrlDecode(),
                    isDir = false,
                    size = f.optLong("size", 0),
                    lastOpTime = f.optString("lastOpTime", ""),
                    createDate = f.optString("createDate", ""),
                    mediaType = f.optInt("mediaType", -1),
                    md5 = f.optString("md5", ""),
                ),
            )
        }
        return C189ListResult(items, fileListAO.optInt("count", 0))
    }

    /** 转存分享文件到自己的网盘（需要登录 + HMAC-SHA1 签名） */
    suspend fun shareSave(
        fileId: String,
        fileName: String,
        shareId: String,
        isFolder: Int,
        targetFolderId: String = "-11",
        accessCode: String = "",
    ): Boolean {
        return batchFiles("SHARE_SAVE", listOf(C189FileItem(fileId, fileName, isFolder == 1)), targetFolderId, shareId, accessCode)
    }

    // ==================== 签到 ====================

    suspend fun userSign(): Result<String> = runCatching {
        // 参考: post('/mkt/userSign.action') 无 body → GET
        val json = signedGet("/mkt/userSign.action")
        val result = json.optInt("result", -1)
        // result=1 签到成功, result=-1 已签到（也是正常情况）
        if (result != 1 && result != -1) {
            val tip = json.optString("resultTip", "")
            throw IllegalStateException(tip.ifBlank { "签到失败 (result=$result)" })
        }
        json.optString("resultTip", "签到成功")
    }

    // ==================== 用户信息 ====================

    /** 带设备参数的 GET（rand/clientType/version/model） */
    private suspend fun signedGetWithDevice(path: String): JSONObject {
        val deviceModel = randomDeviceModel()
        val rand = System.currentTimeMillis().toString()
        return signedGet(
            path,
            linkedMapOf(
                "rand" to rand,
                "clientType" to "TELEANDROID",
                "version" to "8.9.0",
                "model" to deviceModel,
            ),
        )
    }

    suspend fun getUserInfoExt(): JSONObject = signedGetWithDevice("/getUserInfoExt.action")
    suspend fun getUserInfo(): JSONObject = signedGetWithDevice("/getUserInfo.action")
    suspend fun getUserPrivileges(): JSONObject = signedGetWithDevice("/getUserPrivileges.action")
}
