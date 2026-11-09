package com.fluxplayer.app.core.data.guangya

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GuangyaProtocolTest {
    private fun file(id: String) = JSONObject().put("fileId", id).put("fileName", "$id.mp4").put("resType", 1)

    @Test fun shortPagesContinueUntilActualFileCountReachesTotal() {
        val first = GuangyaProtocol.appendPage(emptyList(), GuangyaProtocol.Page(listOf(GuangyaProtocol.file(file("one"))), false, 3))
        assertTrue(first.hasMore)
        val second = GuangyaProtocol.appendPage(first.files, GuangyaProtocol.Page(listOf(GuangyaProtocol.file(file("two"))), false, 3))
        assertTrue(second.hasMore)
        val last = GuangyaProtocol.appendPage(second.files, GuangyaProtocol.Page(listOf(GuangyaProtocol.file(file("three"))), false, 3))
        assertFalse(last.hasMore)
        assertEquals(3, last.files.size)
    }

    @Test fun emptyPageCannotHideMissingFiles() {
        val previous = listOf(GuangyaProtocol.file(file("one")))
        assertThrows(IllegalStateException::class.java) {
            GuangyaProtocol.appendPage(previous, GuangyaProtocol.Page(emptyList(), false, 3))
        }
    }

    @Test fun repeatedTerminalPageIsRejected() {
        val previous = listOf(GuangyaProtocol.file(file("one")))
        assertThrows(IllegalStateException::class.java) {
            GuangyaProtocol.appendPage(previous, GuangyaProtocol.Page(previous, false, 3))
        }
    }

    @Test fun terminalEmptyPageIsValidWithoutKnownTotal() {
        val previous = listOf(GuangyaProtocol.file(file("one")))
        val result = GuangyaProtocol.appendPage(previous, GuangyaProtocol.Page(emptyList(), false))
        assertEquals(previous, result.files)
        assertFalse(result.hasMore)
    }

    @Test fun overlappingPagesKeepEveryUniqueFile() {
        val previous = listOf(GuangyaProtocol.file(file("one")))
        val incoming = listOf(GuangyaProtocol.file(file("one")), GuangyaProtocol.file(file("two")))
        val result = GuangyaProtocol.appendPage(previous, GuangyaProtocol.Page(incoming, false, 2))
        assertEquals(listOf("one", "two"), result.files.map { it.path })
        assertFalse(result.hasMore)
    }

    @Test fun dateParsingComparesEquivalentEpochAndIsoTimes() {
        val expected = 1791072489123L
        assertEquals(expected, GuangyaProtocol.modifiedTime("1791072489.123"))
        assertEquals(expected, GuangyaProtocol.modifiedTime("1791072489123"))
        assertEquals(expected, GuangyaProtocol.modifiedTime("1791072489123456"))
        assertEquals(GuangyaProtocol.modifiedTime("2026-10-04T07:08:09.123Z"), GuangyaProtocol.modifiedTime("2026-10-04T15:08:09.123456+08:00"))
    }

    @Test fun compactDatesRemainCalendarDatesRatherThanEpochNumbers() {
        assertEquals(GuangyaProtocol.modifiedTime("2026-10-04"), GuangyaProtocol.modifiedTime("20261004"))
        assertEquals(GuangyaProtocol.modifiedTime("2026-10-04T07:08:09"), GuangyaProtocol.modifiedTime("20261004070809"))
    }

    @Test fun invalidDatesAndOverflowAreIgnored() {
        for (value in listOf("", "unknown", "-1", "1e100", "2026-13-40T00:00:00")) assertNull(GuangyaProtocol.modifiedTime(value))
    }

    @Test fun historyParentUsesExistingHistoryScreenContract() {
        val value = GuangyaProtocol.historyParent("folder-123", "根目录/剧集|收藏")
        val parts = value.split("|", limit = 2)
        assertEquals("folder-123", parts[0])
        assertEquals("根目录/剧集|收藏", parts[1])
    }

    @Test fun supportsEncodedCredentialsAndNullableResponseFields() {
        val credentials = JSONObject().put("access_token", "access").put("refresh_token", "refresh")
        assertEquals("access", GuangyaProtocol.credentials(JSONObject.quote(credentials.toString())).getString("access_token"))
        val outer = JSONObject().put("device_id", "device").put("credentials", credentials.put("device_id", JSONObject.NULL))
        assertEquals("device", GuangyaProtocol.credentials(outer.toString()).getString("device_id"))
        assertEquals("ok", GuangyaProtocol.checked(200, JSONObject().put("error", JSONObject.NULL).put("code", JSONObject.NULL)
            .put("data", JSONObject().put("value", "ok"))).getString("value"))
    }

    @Test fun acceptsOnlyOfficialHttpsLoginOrigins() {
        assertTrue(GuangyaProtocol.trustedLoginUrl("https://www.guangyapan.com/#/oauth/login"))
        assertTrue(GuangyaProtocol.trustedLoginUrl("https://account.guangyapan.com/path"))
        for (url in listOf("http://www.guangyapan.com", "https://www.guangyapan.com.evil.test", "https://evil@www.guangyapan.com", "https://www.guangyapan.com:8443", "javascript:alert(1)")) {
            assertFalse(url, GuangyaProtocol.trustedLoginUrl(url))
        }
    }

    @Test fun unwrapsSdkCredentialsAndKeepsDeviceSignature() {
        val raw = JSONObject().put("device_id", "device").put("device_sign", "signature")
            .put("credentials", JSONObject().put("access_token", "access").put("refresh_token", "refresh"))
        val data = GuangyaProtocol.credentials(raw.toString())
        assertEquals("access", data.getString("access_token"))
        assertEquals("signature", data.getString("device_sign"))
        assertEquals("device", data.getString("device_id"))
    }

    @Test fun readsFileMetadataAndGivesResTypePriority() {
        val data = file("video").put("dirType", 1).put("type", 0).put("fileSize", "1234").put("thumbnailUrl", "https://example.test/thumb")
        val item = GuangyaProtocol.file(data)
        assertFalse(item.isDirectory)
        assertTrue(item.isVideo)
        assertEquals(1234L, item.size)
        assertEquals("https://example.test/thumb", item.thumbnailUrl)
    }

    @Test fun readsFoldersWithDotsAndAliasFields() {
        assertTrue(GuangyaProtocol.file(JSONObject().put("id", "folder").put("name", "剧集.2026").put("resType", 2)).isDirectory)
        assertTrue(GuangyaProtocol.file(JSONObject().put("id", "folder").put("dirName", "目录")).isDirectory)
    }

    @Test fun pagesStartAtZeroAndStopAtTotal() {
        val first = JSONObject().put("total", 101).put("list", JSONArray((0 until 100).map { file("$it") }))
        assertTrue(GuangyaProtocol.page(first, 0).hasMore)
        val last = JSONObject().put("total", 101).put("list", JSONArray().put(file("100")))
        assertFalse(GuangyaProtocol.page(last, 1).hasMore)
        assertEquals(1, GuangyaProtocol.page(last, 1).files.size)
    }

    @Test fun zeroTotalDoesNotTruncateAFullPage() {
        val data = JSONObject().put("total", 0).put("list", JSONArray((0 until 100).map { file("$it") }))
        assertTrue(GuangyaProtocol.page(data, 0).hasMore)
        assertEquals(-1L, GuangyaProtocol.page(data, 0).total)
    }

    @Test fun emptyFirstDirectoryIsAccepted() {
        assertFalse(GuangyaProtocol.page(JSONObject(), 0).hasMore)
        assertTrue(GuangyaProtocol.page(JSONObject(), 0).files.isEmpty())
    }

    @Test(expected = IllegalStateException::class) fun rejectsEmptyPageWhenMoreFilesExist() {
        GuangyaProtocol.page(JSONObject().put("total", 200).put("list", JSONArray()), 0)
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsMissingFileIdentity() {
        GuangyaProtocol.file(JSONObject().put("name", "video.mp4"))
    }

    @Test fun handlesSuccessEnvelopesAndDetectsExpiredLogin() {
        assertEquals("ok", GuangyaProtocol.checked(200, JSONObject().put("code", 0).put("data", JSONObject().put("value", "ok"))).getString("value"))
        for (response in listOf(JSONObject().put("code", 401), JSONObject().put("error", "invalid_grant"), JSONObject().put("message", "access token expired"))) {
            assertThrows(GuangyaLoginRequired::class.java) { GuangyaProtocol.checked(200, response) }
        }
        assertThrows(GuangyaLoginRequired::class.java) { GuangyaProtocol.checked(401, JSONObject()) }
    }

    @Test fun rejectsApiErrorsAndHttpFailures() {
        assertThrows(IllegalStateException::class.java) { GuangyaProtocol.checked(200, JSONObject().put("success", false)) }
        assertThrows(IllegalStateException::class.java) { GuangyaProtocol.checked(500, JSONObject()) }
    }

    @Test fun acceptsDownloadAliasesButRejectsInvalidUrls() {
        for (key in listOf("signedURL", "signedUrl", "downloadUrl", "download_url", "url", "cdnUrl")) {
            assertEquals("https://cdn.example.test/video?sign=fixture", GuangyaProtocol.downloadUrl(JSONObject().put(key, "https://cdn.example.test/video?sign=fixture")))
        }
        for (url in listOf("", "file:///private/file", "javascript:alert(1)", "https://user:secret@example.test/file")) {
            assertThrows(IllegalArgumentException::class.java) { GuangyaProtocol.downloadUrl(JSONObject().put("url", url)) }
        }
    }

    @Test fun playbackHeadersNeverContainAccountToken() {
        assertEquals(setOf("User-Agent", "Referer"), GuangyaProtocol.playbackHeaders.keys)
    }
}
