package com.fluxplayer.app.core.data.persondrive

import java.net.URI

/** 登录页只允许官网；清理 Cookie 时同时覆盖官网实际使用的登录路径。 */
object DriveLoginPolicy {
    private fun domain(provider: String): String = when (provider) {
        "pan115" -> "115.com"
        "xunlei" -> "xunlei.com"
        else -> error("不支持的网盘登录来源")
    }
    fun trusted(provider: String, value: String): Boolean = runCatching {
        val uri = URI(value)
        val root = domain(provider)
        uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
            (uri.host == root || uri.host?.endsWith(".$root") == true)
    }.getOrDefault(false)

    fun cookieCleanup(provider: String, readCookie: (String) -> String): List<Pair<String, String>> {
        val root = domain(provider)
        val urls = if (provider == "pan115") listOf(Pan115Protocol.LOGIN, "https://passport.115.com/", "https://passportapi.115.com/",
            "https://qrcodeapi.115.com/", "https://my.115.com/", "https://webapi.115.com/")
        else listOf("https://xunlei.com/", "https://pan.xunlei.com/", XunleiDriveProtocol.LOGIN, "https://xluser-ssl.xunlei.com/")
        return urls.flatMap { url ->
            val uri = URI(url)
            val parts = uri.path.orEmpty().split('/').filter(String::isNotEmpty)
            val paths = (listOf("/") + parts.indices.flatMap { index ->
                val path = "/" + parts.take(index + 1).joinToString("/")
                listOf(path, "$path/")
            }).distinct()
            val hosts = generateSequence(uri.host) { host ->
                if (host == root) null else host.substringAfter('.').takeIf { it == root || it.endsWith(".$root") }
            }.toList()
            val names = readCookie(url).split(';').map { it.substringBefore('=').trim() }
                .filter { it.matches(Regex("[A-Za-z0-9_!#$%&'*+.^`|~-]+")) }.distinct()
            names.flatMap { name -> paths.flatMap { path ->
                listOf(url to "$name=; Max-Age=0; Path=$path") + hosts.map { host -> url to "$name=; Max-Age=0; Path=$path; Domain=.$host" }
            } }
        }.distinct()
    }
}
