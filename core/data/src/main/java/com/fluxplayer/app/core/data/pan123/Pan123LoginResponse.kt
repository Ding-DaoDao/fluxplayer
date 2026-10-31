package com.fluxplayer.app.core.data.pan123

import org.json.JSONObject

/** 登录响应可能回显凭据，只向界面返回固定错误文案，不暴露原始正文。 */
internal fun parsePan123LoginResponse(status: Int, text: String): LoginResult {
    check(status !in 300..399) { "123 登录接口发生变化，请稍后重试" }
    check(status != 429) { "123 登录请求过于频繁，请稍后重试" }
    check(status < 500) { "123 登录服务暂时不可用，请稍后重试" }
    val json = runCatching { JSONObject(text) }.getOrElse { error("123 登录响应无效，请稍后重试") }
    if (status !in 200..299 || json.optInt("code", -1) != 200) {
        val message = json.optString("message")
        error(
            when {
                json.optInt("code", -1) == 429 || Regex("频繁|频率|次数|稍后").containsMatchIn(message) -> "123 登录请求过于频繁，请稍后重试"
                Regex("验证码|滑块|安全验证|验证失败|captcha|verify", RegexOption.IGNORE_CASE).containsMatchIn(message) -> "123 要求额外安全验证，请在官方网页完成验证后导入令牌登录"
                Regex("冻结|封禁|封停|注销|禁用").containsMatchIn(message) -> "123 账号暂时不可登录，请先在官方客户端检查账号状态"
                else -> "123 登录失败，请检查账号和密码后重试"
            },
        )
    }
    val data = json.optJSONObject("data") ?: error("123 登录未返回有效令牌")
    val token = data.optString("token")
    check(token.isNotEmpty() && token != "null" && token.length <= 16384 && token.none { it <= ' ' || it == '\u007f' }) { "123 登录未返回有效令牌" }
    return LoginResult(token, data.optLong("refresh_token_expire_time", 0))
}
