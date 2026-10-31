package com.fluxplayer.app.core.data.pan123

import com.fluxplayer.app.core.data.webdav.readCancellable
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import org.json.JSONObject

internal const val PAN123_REFERER = "https://yun.123pan.cn/"
internal const val PAN123_WEB_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/127.0.0.0 Safari/537.36"
internal const val PAN123_PROBE_USER_AGENT = "Dart/3.12 (dart:io)"

/** 与 wenxi 的下载描述一致，实际播放使用浏览器标识和固定来源。 */
internal fun pan123PlaybackHeaders(): Map<String, String> = mapOf(
    "Referer" to PAN123_REFERER,
    "User-Agent" to PAN123_WEB_USER_AGENT,
)

/** 对齐 wenxi 的解包和辅助探测：探测失败不能直接否决播放器的真实读取。 */
internal class Pan123DownloadResolver(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun resolve(intermediateUrl: String): String {
        var url = unwrap(intermediateUrl)
        val visited = mutableSetOf<String>()
        repeat(5) {
            check(visited.add(url.toString())) { "123 下载地址循环跳转，请重新获取播放地址" }
            val request = Request.Builder().url(url).get()
                .header("Range", "bytes=0-8191")
                .header("Referer", PAN123_REFERER)
                .header("User-Agent", PAN123_PROBE_USER_AGENT)
                .build()
            val next = try {
                http.newCall(request).readCancellable { response ->
                    if (response.code in setOf(301, 302, 303, 307, 308)) {
                        val location = response.header("Location").orEmpty()
                        if (location.isBlank()) return@readCancellable null
                        return@readCancellable response.request.url.resolve(location)
                            ?: error("123 下载跳转地址无效")
                    }
                    // 210、403 等探测响应不等于实际播放失败；wenxi 同样保留当前地址。
                    val prefix = response.peekBody(8192).string().trimStart()
                    if (!prefix.startsWith("{")) return@readCancellable null
                    val json = runCatching { JSONObject(prefix) }.getOrNull() ?: return@readCancellable null
                    val target = json.optJSONObject("data")?.optString("redirect_url").orEmpty()
                    if (target.isBlank() || target == url.toString()) return@readCancellable null
                    response.request.url.resolve(target) ?: error("123 下载跳转地址无效")
                }
            } catch (_: IOException) {
                // 网络探测只是辅助步骤，最终是否可读由播放器判断；协程取消仍向外传播。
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
