package com.fluxplayer.app.core.data.pan123

/**
 * 123 云盘传输配置，与 123Pan-Android 完全对齐。
 * 主通道走官方 Android 客户端口径 https://api.123278.com/api，
 * 辅以 webApi（yun.123pan.com/b/api）和 webDetail（api.123278.com/b/api）两个 profile。
 */
object Pan123Config {
    const val API_BASE = "https://api.123278.com/api"
    const val API_PATH = "/api"
    const val LOGIN_BASE = "https://api.123278.com/api"
    const val PLATFORM = "android"
    const val SIGN_VERSION = "3200"
    const val APP_VERSION = "3.2.0"
    const val CHANNEL = "1007"
    const val ORIGIN = "https://api.123278.com"
    const val REFERER = "https://api.123278.com/"
    const val MEDIA_REFERER = "https://www.123pan.com/"

    const val PAGE_LIMIT = 100
    const val TOKEN_TTL_SECONDS = 30L * 24 * 3600

    data class Profile(
        val apiBase: String,
        val apiPath: String,
        val platform: String,
        val signVersion: String,
        val origin: String,
        val referer: String,
    )

    val APP_PROFILE = Profile(
        apiBase = API_BASE,
        apiPath = API_PATH,
        platform = PLATFORM,
        signVersion = SIGN_VERSION,
        origin = ORIGIN,
        referer = REFERER,
    )

    val WEB_API_PROFILE = Profile(
        apiBase = "https://yun.123pan.com/b/api",
        apiPath = "/b/api",
        platform = "web",
        signVersion = "3",
        origin = "https://yun.123pan.com",
        referer = "https://yun.123pan.com/",
    )

    val WEB_DETAIL_PROFILE = Profile(
        apiBase = "https://api.123278.com/b/api",
        apiPath = "/b/api",
        platform = "web",
        signVersion = "3",
        origin = "https://www.123pan.com",
        referer = "https://www.123pan.com/",
    )
}
