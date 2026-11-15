package com.fluxplayer.app.feature.tingshu

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningRequestHeadersTest {
    @Test
    fun jarReopensUseFreshAuthenticationAndKeepRequestHeaderPrecedence() {
        var token = "first"
        val resource = mapOf("Authorization" to "old", "Referer" to "source", "X-Resource" to "keep")
        val request = mapOf("Referer" to "request", "Range" to "bytes=100-")
        fun headers() = listeningRequestHeaders("jar-source", true, resource, request) { mapOf("Authorization" to token) }
        assertEquals("first", headers()["Authorization"])
        token = "refreshed"
        val reopened = headers()
        assertEquals("refreshed", reopened["Authorization"])
        assertEquals("request", reopened["Referer"])
        assertEquals("keep", reopened["X-Resource"])
        assertEquals("bytes=100-", reopened["Range"])
    }

    @Test
    fun jdrSegmentsUseResourceHeadersWithoutEnteringSourceQueue() {
        val headers = listeningRequestHeaders("jdr:test", true, mapOf("Authorization" to "resource"), mapOf("Range" to "bytes=0-")) {
            throw AssertionError("JDR 分片不应访问同步书源队列")
        }
        assertEquals(mapOf("Authorization" to "resource", "Range" to "bytes=0-"), headers)
    }

    @Test
    fun offlineFilesDoNotRequestNetworkAuthentication() {
        val headers = listeningRequestHeaders("jar-source", false, emptyMap(), emptyMap()) {
            throw AssertionError("离线文件不应查询网络鉴权")
        }
        assertEquals(emptyMap<String, String>(), headers)
    }
}
