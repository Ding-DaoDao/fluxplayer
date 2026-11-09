package com.fluxplayer.app.feature.videopicker.cloudlogin

import org.junit.Assert.*
import org.junit.Test

class CloudLoginPagesTest {
    @Test fun allLoginTargetsAreTrustedButExternalLookalikesAreNot() {
        for (provider in CloudLoginPages.providers) {
            assertTrue(provider, CloudLoginPages.trusted(provider, CloudLoginPages.login(provider, false)))
            assertFalse(provider, CloudLoginPages.trusted(provider, "https://evil.example/login"))
            assertFalse(provider, CloudLoginPages.trusted(provider, "javascript:alert(1)"))
        }
        assertFalse(CloudLoginPages.trusted("alipan", "https://www.alipan.com.evil.example/drive"))
        assertFalse(CloudLoginPages.trusted("guangya", "https://user@www.guangyapan.com/"))
    }
    @Test fun cookieProvidersOnlyReadTheirOwnDomainsButCanNavigateToAuthenticationPages() {
        for ((provider, host) in listOf("quark" to "pan.quark.cn", "uc" to "drive.uc.cn", "yun139" to "yun.139.com")) {
            assertFalse(CloudLoginPages.trusted(provider, "https://$host.evil.example/"))
            assertFalse(CloudLoginPages.trusted(provider, "https://user@$host/"))
            assertFalse(CloudLoginPages.trusted(provider, "http://$host/"))
            assertFalse(CloudLoginPages.trusted(provider, "https://$host:8443/"))
            assertTrue(CloudLoginPages.allowsNavigation(provider, "https://auth.example/"))
            assertFalse(CloudLoginPages.allowsNavigation(provider, "intent://login"))
        }
        assertFalse(CloudLoginPages.trusted("quark", CloudLoginPages.login("uc", false)))
        assertFalse(CloudLoginPages.trusted("uc", CloudLoginPages.login("quark", false)))
        assertEquals("https://yun.139.com/m/#/login", CloudLoginPages.login("yun139", false))
    }
    @Test fun bootstrapPagesAreNeverTreatedAsDisplayedLoginPages() {
        assertTrue(CloudLoginPages.isBootstrap(CloudLoginPages.PREPARE))
        assertTrue(CloudLoginPages.isBootstrap("https://www.guangyapan.com/fluxplayer-login-bootstrap"))
        for (provider in CloudLoginPages.providers) assertFalse(CloudLoginPages.isBootstrap(CloudLoginPages.login(provider, false)))
    }
    @Test fun aliyunRenewalRetainsItsExistingDriveSessionEntry() {
        assertEquals("https://www.alipan.com/drive", CloudLoginPages.login("alipan", true))
        assertEquals("https://www.alipan.com/sign/in", CloudLoginPages.login("alipan", false))
    }
}
