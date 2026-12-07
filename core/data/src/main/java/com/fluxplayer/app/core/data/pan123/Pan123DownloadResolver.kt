package com.fluxplayer.app.core.data.pan123

import com.fluxplayer.app.core.data.webdav.readCancellable
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import org.json.JSONObject

internal const val PAN123_REFERER = Pan123Config.MEDIA_REFERER

internal fun pan123PlaybackHeaders(): Map<String, String> = mapOf(
    "Referer" to Pan123Config.MEDIA_REFERER,
    "User-Agent" to Pan123DeviceIdentity.userAgent,
)

/** 直链地址判定（与 123Pan-Android 一致）：缩略图地址（_24_24 / trade_key）不能当媒体源。 */
fun isPan123DirectMediaUrl(url: String): Boolean {
    if (url.isBlank()) return false
    if (!url.startsWith("http://") && !url.startsWith("https://")) return false
    val noHash = url.substringBefore('#')
    if (Regex("(^\\?|&)trade_key=").containsMatchIn(noHash)) return false
    val path = url.split(Regex("[?#]")).firstOrNull().orEmpty()
    return !Regex("_\\d+_\\d+$").containsMatchIn(path)
}

/** 兼容兜底解包器：若上游返回 download-v2 包装地址或 302 中转时解包到真实 CDN 直链。 */
internal class Pan123DownloadResolver(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun resolve(intermediateUrl: String): String {
        var url = unwrap(intermediateUrl)
        val visited = mutableSetOf<String>()
        repeat(5) {
            check(visited.add(url.toString())) { "123 下载地址循环跳转，请重新获取播放地址" }
            val request = Request.Builder().url(url).get()
                .header("Range", "bytes=0-8191")
                .header("Referer", Pan123Config.MEDIA_REFERER)
                .header("User-Agent", Pan123DeviceIdentity.userAgent)
                .build()
            val next = try {
                http.newCall(request).readCancellable { response ->
                    if (response.code in setOf(301, 302, 303, 307, 308)) {
                        val location = response.header("Location").orEmpty()
                        if (location.isBlank()) return@readCancellable null
                        return@readCancellable response.request.url.resolve(location)
                            ?: error("123 下载跳转地址无效")
                    }
                    val prefix = response.peekBody(8192).string().trimStart()
                    if (!prefix.startsWith("{")) return@readCancellable null
                    val json = runCatching { JSONObject(prefix) }.getOrNull() ?: return@readCancellable null
                    val target = json.optJSONObject("data")?.optString("redirect_url").orEmpty()
                    if (target.isBlank() || target == url.toString()) return@readCancellable null
                    response.request.url.resolve(target) ?: error("123 下载跳转地址无效")
                }
            } catch (_: IOException) {
                return url.toString()
            }
            if (next == null) return url.toString()
            url = validate(next.toString())
        }
        error("123 下载地址跳转次数过多")
    }

    private fun unwrap(value: String): HttpUrl {
        val input = value.trim()
        val original = if (input.contains("://")) validate(input) else null
        val params = if (original == null) input else original.queryParameter("params")
        val decoded = params?.decodeBase64()?.utf8()?.toHttpUrlOrNull()
        if (decoded != null) return validate(decoded.toString())
        check(original != null && !original.encodedPath.contains("download-v2")) { "123 下载包装地址无法解码，请重新获取" }
        return original
    }

    private fun validate(value: String): HttpUrl {
        val url = value.toHttpUrlOrNull() ?: error("123 下载地址无效")
        check(url.username.isEmpty() && url.password.isEmpty()) { "123 下载地址无效" }
        return url
    }
}
