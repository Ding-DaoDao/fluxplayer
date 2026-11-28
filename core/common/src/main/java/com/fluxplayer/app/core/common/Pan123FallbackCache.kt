package com.fluxplayer.app.core.common

/**
 * 123 云盘 HLS 备用 URL 缓存。
 *
 * 部分 MKV 视频容器元数据损坏（SeekHead 偏移 > 实际文件大小），
 * 导致 ExoPlayer seek 时 CDN 返回 416 → Source error。
 * HLS (.m3u8) 没有容器级 seek 问题，作为备用播放路径。
 */
object Pan123FallbackCache {
    private const val MAX_ENTRIES = 500
    private val fallbackMap = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun put(fileId: String, hlsUrl: String) {
        fallbackMap["${CloudAccountIdentity.cacheKey("pan123")}:$fileId"] = hlsUrl
    }

    @Synchronized
    fun get(fileId: String): String? = fallbackMap["${CloudAccountIdentity.cacheKey("pan123")}:$fileId"]

    @Synchronized
    fun remove(fileId: String) {
        fallbackMap.remove("${CloudAccountIdentity.cacheKey("pan123")}:$fileId")
    }
}
