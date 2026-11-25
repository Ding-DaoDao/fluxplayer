package com.fluxplayer.app.core.data.persondrive

import android.content.Context
import android.content.SharedPreferences
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.data.CloudHttpClient
import com.fluxplayer.app.core.data.cloud.CloudAccountScope
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.security.CloudSessionFence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DriveEntry(val file: WebDavResource, val pickCode: String = "", val parentId: String = "")
data class DrivePage(val entries: List<DriveEntry>, val next: String? = null)
data class DrivePlayback(val url: String, val headers: Map<String, String>)
class DriveLoginRequired(providerName: String, message: String = "${providerName}登录已失效，请重新登录") : IllegalStateException(message)

/** 两家网盘共用账号归属与取消规则，各自实现真实接口，不共用登录凭据。 */
abstract class PersonalDriveClient(protected val context: Context, val provider: String) {
    protected data class Session(val prefs: SharedPreferences, val revision: Long)
    protected suspend fun <T> owned(block: suspend (Session) -> T): T {
        val account = CloudAccountIdentity.active(provider)
        return CloudAccountScope.withAccount(context, provider, account) {
            withContext(Dispatchers.IO) {
                val session = Session(context.cloudPreferences(provider), CloudSessionFence.current(provider))
                block(session).also { CloudSessionFence.checkCurrent(provider, session.revision) }
            }
        }
    }
    protected fun save(session: Session, action: SharedPreferences.Editor.() -> Unit) {
        check(CloudSessionFence.commit(provider, session.revision) { session.prefs.edit().apply(action).apply() }) { "账号已变化，请重新操作" }
    }
    abstract fun isConfigured(): Boolean
    abstract suspend fun login(credentials: String)
    abstract suspend fun list(parent: String, cursor: String): DrivePage
    abstract suspend fun playback(fileId: String, pickCode: String, size: Long): DrivePlayback
}

/** 接口响应只保留状态和必要头，不把账号 Cookie 自动带到 CDN 或跨站重定向。 */
internal object DriveHttp {
    private val client = CloudHttpClient.NO_REDIRECT.newBuilder().cookieJar(CookieJar.NO_COOKIES).followSslRedirects(false).build()
    data class Reply(val status: Int, val json: JSONObject, val cookies: List<String>)
    suspend fun execute(request: Request): Reply = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val text = it.body?.string().orEmpty()
                        val json = runCatching { JSONObject(text) }.getOrElse { _ ->
                            if (it.code in 200..299) throw IOException("网盘返回了验证页面，请在官网登录后重试")
                            JSONObject().put("message", "网盘请求失败（HTTP ${it.code}）")
                        }
                        Reply(it.code, json, it.headers.values("Set-Cookie"))
                    }
                }
                if (continuation.isActive) result.fold(continuation::resume, continuation::resumeWithException)
            }
        })
    }
}

internal object DriveJson {
    fun text(json: JSONObject, vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        json.opt(key)?.takeIf { it != JSONObject.NULL }?.toString()?.trim()?.takeIf(String::isNotEmpty)
    }.orEmpty()
    fun checkedUrl(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull()
        require(uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) { "网盘未返回有效播放地址" }
        return url
    }
}
