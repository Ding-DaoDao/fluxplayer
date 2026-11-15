package com.github.eprendre.tingshu.sources

/** 授权页面完成跳转后，由宿主把完整回调交还给发起登录的书源。 */
interface OAuthLoginSource : ILogin {
    fun onOAuthRedirect(redirectUrl: String)
}
