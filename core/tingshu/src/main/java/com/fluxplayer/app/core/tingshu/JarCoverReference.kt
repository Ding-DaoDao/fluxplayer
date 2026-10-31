package com.fluxplayer.app.core.tingshu

import java.net.URLDecoder
import java.net.URLEncoder

/** 用完整书籍地址标识待补全的封面，避免后台预取超时后卡片永久保持空白。 */
internal object JarCoverReference {
    private const val PREFIX = "jar-cover:"
    private const val FALLBACK_PREFIX = "jar-cover-v2:"
    private const val SCOPED_PREFIX = "jar-cover-v3:"

    fun create(bookUrl: String, fallback: String = "", scope: String = ""): String = if (scope.isNotBlank()) {
        SCOPED_PREFIX + URLEncoder.encode(bookUrl, "UTF-8") + "&" + URLEncoder.encode(scope, "UTF-8") + "&" + URLEncoder.encode(fallback, "UTF-8")
    } else if (fallback.isBlank()) {
        PREFIX + bookUrl
    } else {
        FALLBACK_PREFIX + URLEncoder.encode(bookUrl, "UTF-8") + "&" + URLEncoder.encode(fallback, "UTF-8")
    }

    fun bookUrl(reference: String): String? = when {
        reference.startsWith(SCOPED_PREFIX) -> decode(reference.removePrefix(SCOPED_PREFIX).substringBefore('&'))
        reference.startsWith(FALLBACK_PREFIX) -> decode(reference.removePrefix(FALLBACK_PREFIX).substringBefore('&'))
        reference.startsWith(PREFIX) -> reference.removePrefix(PREFIX).takeIf { it.isNotBlank() }
        else -> null
    }

    fun scope(reference: String): String? = reference.takeIf { it.startsWith(SCOPED_PREFIX) }
        ?.substringAfter('&', "")?.substringBefore('&')?.let(::decode)

    fun fallback(reference: String): String? = when {
        reference.startsWith(SCOPED_PREFIX) -> decode(reference.substringAfter('&', "").substringAfter('&', ""))
        reference.startsWith(FALLBACK_PREFIX) -> decode(reference.substringAfter('&', ""))
        else -> null
    }

    private fun decode(value: String): String? = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()?.takeIf { it.isNotBlank() }
}
