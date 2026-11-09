package com.fluxplayer.app.core.data.persondrive

/** 令牌换新后，操作验证也应允许更新一次；总尝试次数由调用方限制。 */
internal class XunleiRetryPolicy {
    enum class Action { RenewToken, RenewCaptcha, Finish }
    private var tokenRenewed = false
    private var captchaRenewed = false
    fun next(status: Int, error: String): Action = when {
        (status == 401 || error == "unauthenticated") && !tokenRenewed -> {
            tokenRenewed = true
            captchaRenewed = false
            Action.RenewToken
        }
        error in setOf("captcha_invalid", "captcha_required") && !captchaRenewed -> {
            captchaRenewed = true
            Action.RenewCaptcha
        }
        else -> Action.Finish
    }
}
