package com.fluxplayer.app.feature.videopicker.cloudlogin

/** 各网盘仅处理自己的登录 Cookie，不清除其他网盘和书源的会话。 */
internal object CloudLoginCookies {
    fun domains(provider: String): List<String> = when (provider) {
        "quark" -> listOf("quark.cn", "pan.quark.cn", "drive-pc.quark.cn")
        "uc" -> listOf("uc.cn", "drive.uc.cn", "pc-api.uc.cn")
        "yun139" -> listOf("139.com", "yun.139.com")
        "guangya" -> listOf("guangyapan.com", "www.guangyapan.com", "account.guangyapan.com")
        "alipan" -> listOf("alipan.com", "www.alipan.com", "auth.alipan.com", "aliyundrive.com", "passport.aliyundrive.com", "www.aliyundrive.com")
        else -> emptyList()
    }

    private fun pairs(raw: String): Map<String, String> = raw.split(';').mapNotNull { part ->
        val separator = part.indexOf('=')
        if (separator <= 0) return@mapNotNull null
        val key = part.substring(0, separator).trim()
        val value = part.substring(separator + 1).trim()
        if (key.isEmpty() || value.isEmpty()) null else key to value
    }.toMap()

    fun quarkCredentials(cookies: List<String>): String? {
        val merged = cookies.flatMap { pairs(it).entries }.associate { it.key to it.value }
        if (merged["__uid"].isNullOrBlank()) return null
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun yun139Credentials(cookie: String): Pair<String, String>? {
        val values = pairs(cookie)
        return (values["authorization"] ?: return null) to (values["ud_id"] ?: return null)
    }
}
