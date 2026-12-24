package com.fluxplayer.app.core.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudShareLinkTest {
    @Test
    fun onlyMatchingProviderAcceptsTheLink() {
        val examples = mapOf(
            "alipan" to "https://www.aliyundrive.com/s/Test-1?pwd=aB12",
            "quark" to "https://pan.quark.cn/s/Test-1 提取码：aB12",
            "uc" to "https://drive.uc.cn/s/Test-1?passcode=aB12",
            "pan123" to "https://www.123865.com/ps/Test-1.html?p=aB12",
            "cloud189" to "https://cloud.189.cn/web/share?code=Test1&accessCode=aB12",
            "yun139" to "https://yun.139.com/shareweb/#/w/i/Test-1?pwd=aB12",
        )
        for ((source, text) in examples) {
            for (target in examples.keys) {
                val link = CloudShareLink.find(target, "分享给你：$text。", automatic = true)
                if (source == target) {
                    assertEquals(if (source == "cloud189") "Test1" else "Test-1", link?.id)
                    assertEquals("aB12", link?.password)
                } else {
                    assertNull(link)
                }
            }
        }
    }

    @Test
    fun skipsOrdinaryPagesAndLookalikeDomains() {
        for (text in listOf(
            "不是分享", "https://pan.quark.cn/", "https://pan.quark.cn/s/",
            "https://pan.quark.cn.evil.test/s/abc", "https://other.test/?url=https://pan.quark.cn/s/abc",
            "https://pan.quark.cn@other.test/s/abc", "https://other.test@pan.quark.cn/s/abc",
        )) assertNull(CloudShareLink.find("quark", text, automatic = true))
        assertNull(CloudShareLink.find("yun139", "https://yun.139.com/shareweb/", automatic = true))
        assertNull(CloudShareLink.find("yun139", "https://yun.139.com/shareweb/#/w/i/", automatic = true))
        assertNull(CloudShareLink.find("pan115", "https://115.com/s/abc", automatic = true))
    }

    @Test
    fun extractsOnlyMatchingUrlAndItsOwnPassword() {
        val text = "https://pan.quark.cn/s/one\nhttps://drive.uc.cn/s/two 访问码：c123\n其他内容"
        assertEquals("", CloudShareLink.find("quark", text)?.password)
        val link = CloudShareLink.find("uc", text)
        assertEquals("https://drive.uc.cn/s/two", link?.url)
        assertEquals("c123", link?.password)
        assertEquals("abc", CloudShareLink.find("pan123", "https://123pan.cn/?sk=abc")?.id)
        assertEquals("p123", CloudShareLink.find("cloud189", "访问码 p123 https://cloud.189.cn/t/abc")?.password)
        assertEquals("abc", CloudShareLink.find("yun139", "https://caiyun.139.com/m/i?abc&pass=1234")?.id)
    }
}
