package com.fluxplayer.app.core.tingshu

/** 下载探测只接受完整文件；范围响应中的长度必须来自整个资源。 */
internal object DownloadProbePolicy {
    fun validateResource(path: String, contentType: String?) {
        val normalizedPath = path.lowercase()
        val type = contentType.orEmpty().substringBefore(';').trim().lowercase()
        require(!normalizedPath.endsWith(".mpd") && !normalizedPath.endsWith(".m3u8") && !normalizedPath.endsWith(".m3u") && !type.contains("mpegurl") && type != "application/dash+xml") {
            "该章节使用分段流媒体，暂不支持离线下载"
        }
        require(!type.contains("html") && !type.contains("json")) { "该地址不是可直接下载的音频文件" }
    }

    fun headSize(status: Int, contentLength: String?): Long? {
        if (status == 405 || status == 501) return null
        check(status == 200) { "无法检查下载文件（HTTP $status），请重试" }
        return contentLength?.toLongOrNull()?.takeIf { it > 0 }
    }

    fun rangeSize(status: Int, contentRange: String?, contentLength: String?): Long {
        check(status == 206) { "书源不支持安全的范围探测（HTTP $status）" }
        val match = Regex("bytes 0-0/([0-9]+)", RegexOption.IGNORE_CASE).matchEntire(contentRange.orEmpty().trim())
        val total = match?.groupValues?.get(1)?.toLongOrNull()
        require(total != null && total > 0 && (contentLength == null || contentLength.toLongOrNull() == 1L)) {
            "书源未提供有效文件大小，暂无法安全安排离线下载"
        }
        return total
    }
}
