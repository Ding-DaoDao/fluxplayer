package com.fluxplayer.app.core.data.aliyun

object AliyunAuthProvider {
    /**
     * 播放/下载地址把 Referer 纳入 OSS 签名，签发时固定使用 aliyundrive.com，
     * 必须完全一致，否则返回 403 SignatureDoesNotMatch。
     */
    const val PLAY_REFERER = "https://www.aliyundrive.com/"

    /** 旧版签名使用的 Referer，仅作为 403 时的兼容重试。 */
    const val LEGACY_PLAY_REFERER = "https://www.alipan.com/"

    private class State {
        @Volatile var authorization: String = ""

        @Volatile var isActive: Boolean = false

        @Volatile var userAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
    private val accounts = com.fluxplayer.app.core.data.cloud.CloudAccountState("alipan") { State() }
    fun clearAll() = accounts.clearAll()

    var authorization: String
        get() = accounts.current.authorization
        set(value) {
            accounts.current.authorization = value
        }
    var isActive: Boolean
        get() = accounts.current.isActive
        set(value) {
            accounts.current.isActive = value
        }
    var userAgent: String
        get() = accounts.current.userAgent
        set(value) {
            accounts.current.userAgent = value
        }

    fun clear() {
        authorization = ""
        isActive = false
    }

    fun getPlayHeaders(): Map<String, String> {
        return if (isActive) {
            mapOf(
                "Authorization" to authorization,
                "User-Agent" to userAgent,
                "Referer" to PLAY_REFERER,
            )
        } else {
            emptyMap()
        }
    }
}
