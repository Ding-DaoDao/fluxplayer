package com.fluxplayer.app.core.tingshu

import com.github.eprendre.tingshu.sources.AudioUrlExtractor
import com.github.eprendre.tingshu.sources.OAuthLoginSource
import com.github.eprendre.tingshu.sources.TingShu
import com.github.eprendre.tingshu.sources.WebLoginTokenSource
import com.github.eprendre.tingshu.utils.Book
import com.github.eprendre.tingshu.utils.BookDetail
import com.github.eprendre.tingshu.utils.Category
import com.github.eprendre.tingshu.utils.CategoryMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceLoginResultTest {
    private class DualSource : TingShu(), WebLoginTokenSource, OAuthLoginSource {
        var web = ""
        var oauth = ""
        override fun onWebLoginToken(tokenJson: String) {
            web = tokenJson
        }
        override fun onOAuthRedirect(redirectUrl: String) {
            oauth = redirectUrl
        }
        override fun isWebLoggedIn(): Boolean = false
        override fun getLoginUrl(): String = ""
        override fun isLoginDesktop(): Boolean = false
        override fun getSourceId(): String = "fixture"
        override fun getUrl(): String = "https://www.alipan.com"
        override fun getName(): String = "测试书源"
        override fun search(keywords: String, page: Int): Pair<List<Book>, Int> = emptyList<Book>() to 0
        override fun getCategoryMenus(): List<CategoryMenu> = emptyList()
        override fun getCategoryList(url: String): Category = error("不应读取目录")
        override fun getBookDetailInfo(bookUrl: String, loadEpisodes: Boolean, loadFullPages: Boolean): BookDetail = error("不应读取章节")
        override fun getAudioUrlExtractor(): AudioUrlExtractor = error("不应播放")
    }

    @Test
    fun dualSourceAcceptsEitherLoginUrlButSingleModeKeepsItsRestriction() {
        val web = "https://www.alipan.com/sign/in"
        val oauth = "https://openapi.alipan.com/oauth/authorize?client_id=fixture"
        assertTrue(supportsJarLogin(true, true, web))
        assertTrue(supportsJarLogin(true, true, oauth))
        assertFalse(supportsJarLogin(true, false, oauth))
        assertFalse(supportsJarLogin(false, true, web))
        assertFalse(supportsJarLogin(true, true, "https://evil.example/login"))
    }

    @Test
    fun webResultDoesNotEnterOAuthHandler() {
        val source = DualSource()
        val token = """{"access_token":"fixture","refresh_token":"fixture"}"""
        deliverSourceLoginResult(source, token)
        assertEquals(token, source.web)
        assertTrue(source.oauth.isEmpty())
    }

    @Test
    fun oauthResultDoesNotEnterWebHandler() {
        val source = DualSource()
        val callback = "https://www.alipan.com/o/oauth/callback?code=fixture&state=fixture"
        deliverSourceLoginResult(source, callback)
        assertEquals(callback, source.oauth)
        assertTrue(source.web.isEmpty())
    }

    @Test
    fun spoofedAndUnknownResultsAreRejected() {
        val source = DualSource()
        assertTrue(runCatching { deliverSourceLoginResult(source, "https://evil.example/o/oauth/callback?code=fixture") }.isFailure)
        assertTrue(runCatching { deliverSourceLoginResult(source, "unexpected") }.isFailure)
        assertTrue(source.web.isEmpty() && source.oauth.isEmpty())
    }
}
