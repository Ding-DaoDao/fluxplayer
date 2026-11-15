package com.fluxplayer.app.core.tingshu

import java.net.URI
import java.net.URLDecoder

/** 只接收阿里云盘官方授权流程的回调，授权码不进入日志。 */
object AliyunOAuthLogin {
    private val callbackHosts = setOf("www.alipan.com", "www.aliyundrive.com", "openapi.alipan.com")

    fun isLoginUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        trusted(uri) && (
            uri.host == "openapi.alipan.com" && uri.path == "/oauth/authorize" ||
                uri.host in setOf("www.alipan.com", "www.aliyundrive.com") && uri.path == "/o/oauth/authorize"
            ) && parameters(uri)["client_id"].orEmpty().isNotBlank()
    }.getOrDefault(false)

    fun isCallback(loginUrl: String, target: String): Boolean = runCatching {
        if (!isLoginUrl(loginUrl)) return false
        isRedirect(target)
    }.getOrDefault(false)

    fun isRedirect(target: String): Boolean = runCatching {
        val uri = URI(target)
        trusted(uri) && uri.path in setOf("/o/oauth/callback", "/oauth/callback", "/oauth/authorize/callback") &&
            parameters(uri).let { "code" in it || "error" in it }
    }.getOrDefault(false)

    private fun trusted(uri: URI): Boolean =
        uri.scheme == "https" && uri.host in callbackHosts && uri.userInfo == null && uri.port in setOf(-1, 443)

    private fun parameters(uri: URI): Map<String, String> = uri.rawQuery.orEmpty().split('&').filter { it.isNotBlank() }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }
}
