package com.fluxplayer.app.core.tingshu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadProbePolicyTest {
    @Test
    fun unsupportedHeadAndUnknownSizeAllowRangeFallback() {
        assertNull(DownloadProbePolicy.headSize(405, "20"))
        assertNull(DownloadProbePolicy.headSize(501, null))
        assertNull(DownloadProbePolicy.headSize(200, null))
        assertEquals(4000L, DownloadProbePolicy.headSize(200, "4000"))
    }

    @Test
    fun rangeUsesTotalInsteadOfOneByteResponseLength() {
        assertEquals(9000L, DownloadProbePolicy.rangeSize(206, "bytes 0-0/9000", "1"))
    }

    @Test
    fun rejectsManifestPathsAndTypesIncludingRedirectTargets() {
        listOf("/audio.MPD", "/audio.m3u8", "/audio.m3u").forEach { path ->
            assertRejected { DownloadProbePolicy.validateResource(path, "application/octet-stream") }
        }
        listOf("application/dash+xml", "application/vnd.apple.mpegurl; charset=UTF-8", "text/html", "application/json").forEach { type ->
            assertRejected { DownloadProbePolicy.validateResource("/signed-resource", type) }
        }
        DownloadProbePolicy.validateResource("/signed-resource", "audio/mpeg")
    }

    @Test
    fun rejectsIgnoredRangesUnknownTotalsAndMalformedLengths() {
        assertRejected { DownloadProbePolicy.rangeSize(200, null, "9000") }
        assertRejected { DownloadProbePolicy.rangeSize(206, "bytes 0-0/*", "1") }
        assertRejected { DownloadProbePolicy.rangeSize(206, "bytes 0-9/9000", "10") }
        assertRejected { DownloadProbePolicy.rangeSize(206, "bytes 0-0/0", "1") }
        assertRejected { DownloadProbePolicy.rangeSize(206, "bytes 0-0/9000", "9000") }
        assertRejected { DownloadProbePolicy.headSize(403, "9000") }
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        } catch (_: IllegalStateException) {
            return
        }
        throw AssertionError("应拒绝不安全的下载探测结果")
    }
}
