package com.fluxplayer.app.core.tingshu

import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** 只读取下载地址的响应头，不把探测响应当成下载任务。 */
internal class DownloadResourceProbe(private val client: OkHttpClient) {
    suspend fun size(url: String, headers: Map<String, String>): Long = runInterruptible {
        DownloadProbePolicy.validateResource(url.toHttpUrl().encodedPath, null)
        fun request(range: Boolean): Long? {
            val request = Request.Builder().url(url).apply {
                headers.forEach { (name, value) -> header(name, value) }
                header("Accept-Encoding", "identity")
                if (range) {
                    header("Range", "bytes=0-0")
                } else {
                    removeHeader("Range")
                    head()
                }
            }.build()
            val call = client.newCall(request)
            try {
                return call.execute().use { response ->
                    // 响应头已经取得，先取消网络读取，再关闭响应，避免关闭时排空响应体。
                    call.cancel()
                    if (range) {
                        DownloadProbePolicy.validateResource(response.request.url.encodedPath, response.header("Content-Type"))
                        DownloadProbePolicy.rangeSize(response.code, response.header("Content-Range"), response.header("Content-Length"))
                    } else {
                        val size = DownloadProbePolicy.headSize(response.code, response.header("Content-Length"))
                        if (response.code == 200) DownloadProbePolicy.validateResource(response.request.url.encodedPath, response.header("Content-Type"))
                        size
                    }
                }
            } finally {
                // 探测只读取响应头；即使服务器忽略 Range，也立即取消，避免读取完整音频。
                call.cancel()
            }
        }
        request(false) ?: checkNotNull(request(true))
    }
}
