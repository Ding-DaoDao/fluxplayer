package com.fluxplayer.app.core.tingshu

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AliyunOAuthLoginTest {
    private val login = "https://openapi.alipan.com/oauth/authorize?client_id=test&redirect_uri=oob&state=session"

    @Test
    fun recognizesOnlyOfficialAuthorizationEntry() {
        assertTrue(AliyunOAuthLogin.isLoginUrl(login))
        assertTrue(AliyunOAuthLogin.isLoginUrl("https://www.alipan.com/o/oauth/authorize?client_id=test"))
        assertFalse(AliyunOAuthLogin.isLoginUrl("https://www.alipan.com/sign/in"))
        assertFalse(AliyunOAuthLogin.isLoginUrl("https://openapi.alipan.com/oauth/authorize"))
        assertFalse(AliyunOAuthLogin.isLoginUrl(login.replace("openapi.alipan.com", "openapi.alipan.com.evil.example")))
    }

    @Test
    fun acceptsCodeAndDeniedAuthorizationOnlyDuringOAuthLogin() {
        val callback = "https://www.alipan.com/o/oauth/callback?code=sample&state=session"
        assertTrue(AliyunOAuthLogin.isCallback(login, callback))
        assertTrue(AliyunOAuthLogin.isCallback(login, callback.replace("code=sample", "error=access_denied")))
        assertFalse(AliyunOAuthLogin.isCallback("https://www.alipan.com/sign/in", callback))
        assertFalse(AliyunOAuthLogin.isCallback(login, "https://www.alipan.com/o/oauth/callback"))
    }

    @Test
    fun rejectsSpoofedOriginsAndUnrelatedPages() {
        for (target in listOf(
            "https://www.alipan.com.evil.example/o/oauth/callback?code=sample",
            "https://www.alipan.com@evil.example/o/oauth/callback?code=sample",
            "https://evil@www.alipan.com/o/oauth/callback?code=sample",
            "http://www.alipan.com/o/oauth/callback?code=sample",
            "https://www.alipan.com:8443/o/oauth/callback?code=sample",
            "https://www.alipan.com/drive?code=sample",
            "https://www.alipan.com/o/oauth/callback/fake?code=sample",
        )) assertFalse(target, AliyunOAuthLogin.isCallback(login, target))
    }
}
