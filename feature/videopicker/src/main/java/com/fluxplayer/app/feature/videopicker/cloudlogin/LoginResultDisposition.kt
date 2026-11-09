package com.fluxplayer.app.feature.videopicker.cloudlogin

internal enum class LoginResultDisposition { Accept, Cancel, Ignore }

/** 成功结果必须完整匹配启动请求；取消允许无数据，但不能取消另一个账号的页面。 */
internal fun loginResultDisposition(
    result: CloudLoginResult,
    provider: String,
    currentAccount: String,
    pendingAccount: String?,
    pendingRequest: String?,
): LoginResultDisposition {
    if (pendingRequest == null || pendingAccount != currentAccount) return LoginResultDisposition.Ignore
    if (result.provider != null && result.provider != provider || result.account != null && result.account != pendingAccount ||
        result.request != null && result.request != pendingRequest
    ) return LoginResultDisposition.Ignore
    if (!result.successful) return LoginResultDisposition.Cancel
    return if (result.provider == provider && result.account == pendingAccount && result.request == pendingRequest && !result.credentials.isNullOrBlank()) {
        LoginResultDisposition.Accept
    } else LoginResultDisposition.Ignore
}
