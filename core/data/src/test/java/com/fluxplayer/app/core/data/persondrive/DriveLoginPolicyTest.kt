package com.fluxplayer.app.core.data.persondrive

import org.junit.Assert.*
import org.junit.Test

class DriveLoginPolicyTest {
    @Test fun onlyOfficialHttpsOriginsCanSubmitCredentials() {
        assertTrue(DriveLoginPolicy.trusted("pan115", "https://passport.115.com/login"))
        assertTrue(DriveLoginPolicy.trusted("xunlei", XunleiDriveProtocol.LOGIN))
        for (url in listOf("http://i.xunlei.com/", "https://i.xunlei.com.evil.test/", "https://evil@pan.xunlei.com/", "https://i.xunlei.com:8443/")) {
            assertFalse(url, DriveLoginPolicy.trusted("xunlei", url))
        }
        assertFalse(DriveLoginPolicy.trusted("pan115", "https://pan.xunlei.com/"))
    }
    @Test fun accountCenterPathCookiesAreClearedAtEveryMatchingScope() {
        val tasks = DriveLoginPolicy.cookieCleanup("xunlei") { url -> if (url.startsWith("https://i.xunlei.com/center/")) "SID=old; deviceid=device" else "" }
        assertTrue(tasks.any { (_, value) -> value == "SID=; Max-Age=0; Path=/center" })
        assertTrue(tasks.any { (_, value) -> value == "SID=; Max-Age=0; Path=/center/; Domain=.xunlei.com" })
        assertTrue(tasks.any { (_, value) -> value == "SID=; Max-Age=0; Path=/center/account/personal/login/; Domain=.i.xunlei.com" })
        assertTrue(tasks.none { (_, value) -> value.contains("old") || value.contains("=device") })
    }
    @Test fun cookieCleanupDoesNotReachAnotherProvider() {
        val tasks = DriveLoginPolicy.cookieCleanup("pan115") { "UID=123;CID=cid;SEID=seid" }
        assertTrue(tasks.isNotEmpty())
        assertTrue(tasks.all { (url, value) -> url.contains("115.com") && !value.contains("xunlei") && !value.contains("quark") })
    }
    @Test fun absentCookiesNeedNoCleanupAndInvalidNamesAreIgnored() {
        assertTrue(DriveLoginPolicy.cookieCleanup("xunlei") { "" }.isEmpty())
        assertTrue(DriveLoginPolicy.cookieCleanup("pan115") { "bad name=value" }.isEmpty())
    }
}
