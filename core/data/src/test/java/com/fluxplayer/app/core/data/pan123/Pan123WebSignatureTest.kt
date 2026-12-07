package com.fluxplayer.app.core.data.pan123

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Pan123WebSignatureTest {
    @Test
    fun parsesCommonShareDomainsAndRejectsLookalikeHosts() {
        val api = Pan123ApiClient()
        assertEquals("abc-123" to "pass", api.parseShareUrl("https://www.123pan.com/s/abc-123 提取码：pass"))
        assertEquals("abc" to "code", api.parseShareUrl("https://123865.com/s/abc?pwd=code"))
        assertNull(api.parseShareUrl("https://evil123865.com/s/abc"))
        assertNull(api.parseShareUrl("https://123865.com.evil.test/s/abc"))
    }

    @Test
    fun androidProfileIntegerSecondVectorMatches123PanAndroid() {
        val signed = Pan123ApiSigner.signed(
            now = 1796295703000L,
            random = 123456L,
            path = "/api/file/list/new",
            platform = "android",
            signVersion = "3200",
            fractionalTimestamp = true,
        )
        assertEquals("1248449862", signed.key)
        assertEquals("1796295703-123456-3152723238", signed.value)
    }

    @Test
    fun fractionalTimestampTrimsTrailingZerosAndMatches123PanAndroid() {
        val signed = Pan123ApiSigner.signed(
            now = 1796295703123L,
            random = 7654321L,
            path = "/api/user/sign_in",
            platform = "android",
            signVersion = "3200",
            fractionalTimestamp = true,
        )
        assertEquals("1248449862", signed.key)
        assertEquals("1796295703.123-7654321-299126532", signed.value)
    }

    @Test
    fun fastlinkBase62RoundTripAndV2Parsing() {
        val hex = "0123456789abcdef0123456789abcdef"
        val b62 = Pan123FastlinkHelper.hexToBase62(hex)
        assertEquals(hex, Pan123FastlinkHelper.normalizeEtag(b62, preferBase62 = true))
        val parsed = Pan123FastlinkHelper.parseFastlinkText("123FLCPV2\$movies/%$b62#4096#demo.mp4")
        assertEquals(1, parsed.size)
        assertEquals("movies/demo.mp4", parsed.first().path)
        assertEquals("demo.mp4", parsed.first().fileName)
        assertEquals(hex, parsed.first().etag)
        assertEquals(4096L, parsed.first().size)
    }
}
