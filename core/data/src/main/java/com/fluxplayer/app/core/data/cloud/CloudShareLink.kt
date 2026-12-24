package com.fluxplayer.app.core.data.cloud

import java.net.URI

/** 手动粘贴和剪贴板共用的本地解析器，不保留分享文案中的其他内容。 */
class CloudShareLink private constructor(val provider: String, val url: String, val id: String, val password: String) {
    companion object {
        private val hosts = mapOf(
            "alipan" to Regex("""(?:www\.)?(?:alipan|aliyundrive)\.com"""),
            "quark" to Regex("""pan\.quark\.cn"""),
            "uc" to Regex("""drive\.uc\.cn"""),
            "cloud189" to Regex("""cloud\.189\.cn"""),
            "pan123" to Regex("""(?:[a-z0-9-]+\.)*123(?:pan|\d+)\.(?:com|cn)"""),
            "yun139" to Regex("""(?:yun|caiyun)\.139\.com"""),
        )
        private val urls = Regex("""https?://[a-z0-9._~:/?#@!$&*+;=%-]+""", RegexOption.IGNORE_CASE)
        private val code = Regex("""(?:提取码|访问码|密码|取件码)[:：\s=-]*([a-zA-Z0-9]+)""")
        private val urlCode = Regex("""[?&#](?:accessCode|pwd|password|passcode|pass|p)=([a-z0-9]+)""", RegexOption.IGNORE_CASE)
        private val standard = Regex("""^/(?:s|t)/([a-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        private val pan123 = Regex("""^/(?:s|ps|123pan)/([a-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        private val tianyi = Regex("""^/t/([a-z0-9]+)""", RegexOption.IGNORE_CASE)
        private val mobile = listOf(
            """/w/i/([a-z0-9_-]+)""", """/m/i\?([a-z0-9]+)(?:&|$)""", """[?&]linkID=([a-z0-9_-]+)""",
            """/(?:s|t|w(?!/i(?:[/?#]|$)))/([a-z0-9_-]+)""",
        ).map { Regex(it, RegexOption.IGNORE_CASE) }

        fun supports(provider: String): Boolean = provider in hosts

        fun find(provider: String, text: String, automatic: Boolean = false): CloudShareLink? {
            val host = hosts[provider] ?: return null
            val links = urls.findAll(text).toList()
            for ((index, match) in links.withIndex()) {
                val url = match.value.trimEnd('.', ';', '!')
                val uri = runCatching { URI(url) }.getOrNull() ?: continue
                if (uri.rawUserInfo != null || uri.port != -1 || !host.matches(uri.host?.lowercase() ?: continue)) continue
                val path = uri.rawPath.orEmpty()
                val query = uri.rawQuery.orEmpty()
                val id = when (provider) {
                    "cloud189" -> tianyi.id(path) ?: Regex("(?:^|&)code=([A-Za-z0-9]+)").id(query)
                    "pan123" -> pan123.id(path) ?: Regex("(?:^|&)sk=([A-Za-z0-9_-]+)").id(query)
                    "yun139" -> mobile.firstNotNullOfOrNull { it.id(url) }
                        // 手动粘贴兼容旧短链，自动识别不把普通站内路径当分享。
                        ?: if (!automatic) Regex("/([A-Za-z0-9]{8,})(?:[?#]|$)").id(url) else null
                    else -> standard.id(path)
                } ?: continue
                // 多条分享只读取本链接之后、下一条链接之前的提取码。
                val tail = text.substring(match.range.last + 1, links.getOrNull(index + 1)?.range?.first ?: text.length)
                val password = urlCode.id(url) ?: code.id(tail)
                    ?: if (links.size == 1) code.id(text.substring(0, match.range.first)) else null
                return CloudShareLink(provider, url, id, password.orEmpty())
            }
            return null
        }

        private fun Regex.id(text: String): String? = find(text)?.groupValues?.get(1)
    }
}
