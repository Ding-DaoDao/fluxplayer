package com.fluxplayer.app.feature.videopicker.composables

import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.VideoSource
import com.fluxplayer.app.core.model.WebDavServer
import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

internal data class CloudVideoProgress(val percent: Int?) {
    val label: String get() = percent?.let { "已播放 $it%" } ?: "已播放（进度未知）"
}

/** 兼容早期直接拼接的播放地址，仅转义路径中的非法字符，保留主机和已有的百分号编码。 */
private fun parsePlaybackHistoryUri(value: String): URI? = runCatching { URI(value) }.recoverCatching {
    val schemeEnd = value.indexOf("://")
    require(schemeEnd >= 0)
    val pathStart = value.indexOf('/', schemeEnd + 3)
    require(pathStart >= 0)
    val encodedPath = value.substring(pathStart)
        .replace(Regex("[\\x00-\\x20<>\"{}|\\\\^`\\[\\]]")) { match -> URLEncoder.encode(match.value, "UTF-8").replace("+", "%20") }
        .replace(Regex("%(?![0-9a-fA-F]{2})"), "%25")
    URI(value.substring(0, pathStart) + encodedPath)
}.getOrNull()

/** 按资源身份匹配全部视频历史，保留每个文件最新的进度，避免同目录或不同账号之间串用。 */
internal fun cloudVideoProgress(
    history: List<PlaybackHistory>,
    provider: String,
    account: String,
    server: WebDavServer? = null,
): Map<String, CloudVideoProgress> {
    val result = mutableMapOf<String, CloudVideoProgress>()
    val serverUri = server?.let { parsePlaybackHistoryUri(it.normalizedUrl) }
    history.sortedByDescending { it.lastPlayedTime }.forEach { item ->
        val uri = parsePlaybackHistoryUri(item.uriString) ?: return@forEach
        val path = when {
            uri.scheme == "cloud" && uri.host == provider -> {
                val parameters = uri.rawQuery.orEmpty().split('&').associate { part ->
                    val key = part.substringBefore('=')
                    val value = runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
                    key to value
                }
                if ((parameters["account"] ?: "legacy") != account) return@forEach
                uri.path?.trimStart('/')
            }
            provider == "openlist" && item.source == VideoSource.OPENLIST -> {
                uri.path?.takeIf { it.startsWith("/d/") }?.removePrefix("/d")
            }
            provider.startsWith("webdav") && item.source == VideoSource.WEBDAV && server != null && serverUri != null -> {
                fun port(value: URI): Int = if (value.port >= 0) value.port else if (value.scheme == "https") 443 else 80
                if (!uri.host.equals(serverUri.host, ignoreCase = true) || uri.scheme != serverUri.scheme || port(uri) != port(serverUri)) return@forEach
                val username = runCatching { URLDecoder.decode(uri.rawUserInfo.orEmpty().substringBefore(':').replace("+", "%2B"), "UTF-8") }.getOrNull()
                if (username != server.username) return@forEach
                val base = serverUri.path.orEmpty().trimEnd('/')
                val fullPath = uri.path ?: return@forEach
                if (!fullPath.startsWith("$base/")) return@forEach
                fullPath.removePrefix(base)
            }
            else -> null
        } ?: return@forEach
        if (path.isBlank() || result.containsKey(path)) return@forEach
        val percent = if (item.duration > 0) {
            // 精确整除避免整数百分比少显示 1%，同时避免长整型乘法溢出。
            BigInteger.valueOf(item.playbackPosition.coerceIn(0L, item.duration))
                .multiply(BigInteger.valueOf(100L))
                .divide(BigInteger.valueOf(item.duration))
                .toInt()
        } else {
            null
        }
        result[path] = CloudVideoProgress(percent)
    }
    return result
}
