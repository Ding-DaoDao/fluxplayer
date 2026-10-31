package com.fluxplayer.app.core.data.quark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 夸克续期时「账号是否变了」的判定。
 *
 * 线上问题：并发续期时 `__puus` 被轮换，旧实现按整串比 Cookie，直接抛
 * 「网盘账号已变化，请重新操作」，重试一次又正常。
 */
class QuarkCookieIdentityTest {
    @Test
    fun rotatedPuusKeepsTheSameAccount() {
        val before = "__uid=1001; __pus=a; __puus=old"
        val after = "__uid=1001; __pus=a; __puus=new"
        assertEquals("1001", cookieIdentity(before))
        assertFalse(before == after)
        assertTrue(sameCookieAccount(before, after))
    }

    @Test
    fun anotherAccountIsAlwaysRejected() {
        assertFalse(sameCookieAccount("__uid=1001; __pus=a", "__uid=2002; __pus=a"))
    }

    @Test
    fun missingUidIsNotTreatedAsSameAccount() {
        assertFalse(sameCookieAccount("__pus=a", "__pus=a"))
        assertFalse(sameCookieAccount("", ""))
        assertFalse(sameCookieAccount("__uid=1001; __pus=a", "__pus=a"))
    }

    @Test
    fun unrelatedExtraCookiesDoNotMatter() {
        val expected = "__uid=1001; __pus=a; __puus=x"
        val current = "__uid=1001; __pus=a; __puus=x; __cf_bm=token"
        assertTrue(sameCookieAccount(expected, current))
    }

    @Test
    fun identityIgnoresSurroundingWhitespace() {
        assertEquals("1001", cookieIdentity("__pus=a;  __uid=1001 ;__puus=b"))
    }
}
