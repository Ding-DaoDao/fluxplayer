package com.fluxplayer.app.core.data

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalCookieJarTest {
    private val url = "https://cookie-filter.example.test/private/video".toHttpUrl()

    @After
    fun cleanup() {
        GlobalCookieJar.clearHost(url.host)
    }

    @Test
    fun pathAndSecureCookiesOnlyMatchApplicableRequests() {
        val cookie = Cookie.Builder().name("session").value("value")
            .hostOnlyDomain(url.host).path("/private").secure().build()
        GlobalCookieJar.saveFromResponse(url, listOf(cookie))
        assertEquals(listOf(cookie), GlobalCookieJar.loadForRequest(url))
        assertEquals(emptyList<Cookie>(), GlobalCookieJar.loadForRequest("https://${url.host}/public".toHttpUrl()))
        assertEquals(emptyList<Cookie>(), GlobalCookieJar.loadForRequest("http://${url.host}/private/video".toHttpUrl()))
    }

    @Test
    fun expiredCookiesAreDiscarded() {
        val cookie = Cookie.Builder().name("expired").value("value")
            .hostOnlyDomain(url.host).expiresAt(1).build()
        GlobalCookieJar.saveFromResponse(url, listOf(cookie))
        assertEquals(emptyList<Cookie>(), GlobalCookieJar.loadForRequest(url))
    }
}
