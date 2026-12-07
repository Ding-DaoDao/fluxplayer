package com.fluxplayer.app.core.data.pan123

import org.json.JSONObject

/**
 * 解析 123 登录回包（与 123Pan-Android 的 AuthRepository 口径对齐）：
 * - code==200 且 VerifyUser==true/1，或 code==11000 → NeedVerify
 * - code==200 且返回有效 token → Ok
 * - 其余返回友好错误提示
 */
internal fun parsePan123LoginOutcome(status: Int, text: String, passport: String): Pan123LoginOutcome {
    if (status in 300..399) return Pan123LoginOutcome.Failure("123 登录接口发生变化，请稍后重试")
    if (status == 429) return Pan123LoginOutcome.Failure("123 登录请求过于频繁，请稍后重试")
    if (status >= 500) return Pan123LoginOutcome.Failure("123 登录服务暂时不可用，请稍后重试")
    val json = runCatching { JSONObject(text) }.getOrNull()
        ?: return Pan123LoginOutcome.Failure("123 登录响应无效，请稍后重试")
    val code = json.optInt("code", -1)
    val data = json.optJSONObject("data")
    val verifyRaw = data?.opt("VerifyUser")
    val verifyUser = verifyRaw == true || verifyRaw?.toString() == "true" || verifyRaw?.toString() == "1"
    if ((code == 200 && verifyUser) || code == Pan123ApiException.CODE_NEED_VERIFY) {
        return Pan123LoginOutcome.NeedVerify(passport)
    }
    if (status !in 200..299 || code != 200) {
        val message = json.optString("message").trim()
        val friendly = when {
            code == 429 || Regex("频繁|频率|次数|稍后").containsMatchIn(message) -> "123 登录请求过于频繁，请稍后重试"
            Regex("冻结|封禁|封停|注销|禁用").containsMatchIn(message) -> "123 账号暂时不可登录，请先在官方客户端检查账号状态"
            message.isNotEmpty() -> message
            else -> "登录失败（$code）"
        }
        return Pan123LoginOutcome.Failure(friendly)
    }
    val token = data?.optString("token").orEmpty()
    if (token.isEmpty() || token == "null" || token.length > 16384 || token.any { it <= ' ' || it == '\u007f' }) {
        return Pan123LoginOutcome.Failure("登录未返回有效凭证")
    }
    val expire = data?.optLong("refresh_token_expire_time", 0L)
        ?.takeIf { it > 0L }
        ?: (System.currentTimeMillis() / 1000 + Pan123Config.TOKEN_TTL_SECONDS)
    return Pan123LoginOutcome.Ok(LoginResult(token = token, refreshTokenExpireTime = expire))
}

internal fun parsePan123LoginResponse(status: Int, text: String): LoginResult =
    when (val outcome = parsePan123LoginOutcome(status, text, "")) {
        is Pan123LoginOutcome.Ok -> outcome.result
        is Pan123LoginOutcome.NeedVerify -> error("需要安全验证，请使用短信验证码完成验证")
        is Pan123LoginOutcome.Failure -> error(outcome.message)
    }
