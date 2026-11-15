package com.fluxplayer.app.core.tingshu

import com.github.eprendre.tingshu.sources.OAuthLoginSource
import com.github.eprendre.tingshu.sources.TingShu
import com.github.eprendre.tingshu.sources.WebLoginTokenSource

/** 同时支持两种登录的书源按结果类型分发，不能只按接口实现顺序选择。 */
internal fun deliverSourceLoginResult(source: TingShu, result: String) {
    when {
        source is OAuthLoginSource && AliyunOAuthLogin.isRedirect(result) -> source.onOAuthRedirect(result)
        source is WebLoginTokenSource && result.trimStart().startsWith("{") -> source.onWebLoginToken(result)
        else -> error("该书源不支持这次登录返回的结果")
    }
}

internal fun supportsJarLogin(webToken: Boolean, oauth: Boolean, url: String): Boolean =
    (!webToken && !oauth) || webToken && AliyunWebLogin.isLoginUrl(url) || oauth && AliyunOAuthLogin.isLoginUrl(url)
