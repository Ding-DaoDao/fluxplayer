package com.fluxplayer.app.feature.videopicker.cloudlogin

import org.junit.Assert.*
import org.junit.Test

class CloudLoginCookiesTest {
    @Test fun quarkRequiresAnExactNonEmptyUserCookie() {
        assertNull(CloudLoginCookies.quarkCredentials(listOf("fake__uid=42; token=test")))
        assertNull(CloudLoginCookies.quarkCredentials(listOf("__uid=; token=test")))
        assertEquals("__uid=42; token=a=b==", CloudLoginCookies.quarkCredentials(listOf("__uid=42", "token=a=b==")))
    }

    @Test fun duplicateCookieKeysAreMergedWithoutLosingCredentialPadding() {
        assertEquals("__uid=42; token=new==", CloudLoginCookies.quarkCredentials(listOf("__uid=42; token=old", "token=new==")))
    }

    @Test fun mobileDriveRequiresBothFieldsAndPreservesRawAuthorization() {
        assertNull(CloudLoginCookies.yun139Credentials("authorization=Basic test=="))
        assertNull(CloudLoginCookies.yun139Credentials("authorization=; ud_id=42"))
        assertNull(CloudLoginCookies.yun139Credentials("fakeauthorization=test; ud_id=42"))
        assertEquals("Basic test==" to "42", CloudLoginCookies.yun139Credentials("authorization=Basic test==; ud_id=42; ignored=yes"))
    }

    @Test fun cleanupDomainsDoNotCrossProviders() {
        assertTrue(CloudLoginCookies.domains("quark").all { it == "quark.cn" || it.endsWith(".quark.cn") })
        assertTrue(CloudLoginCookies.domains("uc").all { it == "uc.cn" || it.endsWith(".uc.cn") })
        assertTrue(CloudLoginCookies.domains("yun139").all { it == "139.com" || it.endsWith(".139.com") })
    }
}
