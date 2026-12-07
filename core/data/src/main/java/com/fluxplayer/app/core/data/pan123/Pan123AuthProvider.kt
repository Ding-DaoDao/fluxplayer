package com.fluxplayer.app.core.data.pan123

/**
 * 123 云盘单账号播放鉴权状态（与 123Pan-Android 对齐）。
 */
object Pan123AuthProvider {
    @Volatile var authorization: String = ""

    @Volatile var referer: String = Pan123Config.MEDIA_REFERER

    @Volatile var isActive: Boolean = false

    @Volatile var userAgent: String = Pan123DeviceIdentity.userAgent

    fun clear() {
        authorization = ""
        referer = Pan123Config.MEDIA_REFERER
        userAgent = Pan123DeviceIdentity.userAgent
        isActive = false
    }

    fun clearAll() = clear()

    fun getPlayHeaders(): Map<String, String> {
        return if (isActive) {
            mapOf(
                "Referer" to referer,
                "User-Agent" to userAgent,
            )
        } else {
            emptyMap()
        }
    }
}
