package com.fluxplayer.app.core.data.persondrive

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class Pan115ProtocolTest {
    private val cookie = "UID=123_A1_fixture; CID=fixture-cid; SEID=fixture-seid"
    private fun row(id: String) = JSONObject().put("fid", id).put("n", "剧集$id.mp4").put("s", 100).put("pc", "pick$id")
    @Test fun requiresAllThreeAccountCookieFields() {
        assertTrue(Pan115Protocol.validCookie(cookie))
        for (value in listOf("UID=123", "UID=123;CID=x", "UID=123;CID=x;SEID=", "")) assertFalse(Pan115Protocol.validCookie(value))
    }
    @Test fun validatesCookieOwnerAgainstServer() {
        Pan115Protocol.verifyUser(cookie, JSONObject().put("user_id", "123"))
        assertThrows(IllegalArgumentException::class.java) { Pan115Protocol.verifyUser(cookie, JSONObject().put("user_id", "999")) }
    }
    @Test fun preservesLargeIdsAndPickCodesWithoutRounding() {
        val entry = Pan115Protocol.entry(row("987654321098765432"))
        assertEquals("987654321098765432", entry.file.path)
        assertEquals("pick987654321098765432", entry.pickCode)
        assertTrue(entry.file.isVideo)
    }
    @Test fun directoriesAndFilesWithSameNumberHaveDistinctUiKeys() {
        val folder = Pan115Protocol.entry(JSONObject().put("cid", "77").put("n", "目录.2026"))
        val file = Pan115Protocol.entry(row("77"))
        assertTrue(folder.file.isDirectory)
        assertNotEquals(folder.file.path, file.file.path)
    }
    @Test fun advancesByActualRowCountAndChecksDirectory() {
        val response = JSONObject().put("cid", "0").put("count", 2).put("data", JSONArray().put(row("1")))
        assertEquals("1", Pan115Protocol.page(response, "0", 0).next)
        assertNull(Pan115Protocol.page(response.put("data", JSONArray().put(row("2"))), "0", 1).next)
        assertThrows(IllegalArgumentException::class.java) { Pan115Protocol.page(response, "77", 0) }
    }
    @Test fun rejectsMissingAndRepeatedPages() {
        assertThrows(IllegalStateException::class.java) { Pan115Protocol.page(JSONObject().put("count", 3).put("data", JSONArray()), "0", 0) }
        assertThrows(IllegalStateException::class.java) { Pan115Protocol.page(JSONObject().put("count", 3).put("data", JSONArray().put(row("1")).put(row("1"))), "0", 0) }
    }
    @Test fun loginAndApiErrorsAreNotMistakenForEmptyFolders() {
        assertThrows(DriveLoginRequired::class.java) { Pan115Protocol.checked(200, JSONObject().put("state", false).put("errno", 99)) }
        assertThrows(DriveLoginRequired::class.java) { Pan115Protocol.checked(401, JSONObject()) }
        assertThrows(IllegalStateException::class.java) { Pan115Protocol.checked(200, JSONObject().put("state", false).put("error", "请完成安全验证")) }
    }
    @Test fun repeatedDownloadCookieUsesLatestValue() {
        assertEquals("acw_tc=new", Pan115Protocol.downloadCookies(listOf("acw_tc=old; Path=/", "acw_tc=new; HttpOnly")))
        assertEquals("", Pan115Protocol.downloadCookies(listOf("acw_tc=old; Path=/", "acw_tc=; Max-Age=0")))
    }
    @Test fun malformedDownloadCookieCannotInjectHeaders() {
        assertEquals("", Pan115Protocol.downloadCookies(listOf("acw_tc=bad\r\nUID=secret", "acw_tc bad=value")))
    }
    @Test fun cdnReceivesOnlyDownloadCookies() {
        val result = Pan115Protocol.downloadCookies(listOf("UID=secret;Path=/", "CID=secret;Path=/", "SEID=secret;Path=/", "acw_tc=download;Path=/;HttpOnly"))
        assertEquals("acw_tc=download", result)
    }
    @Test fun downloadTicketMustMatchFilePickCodeAndSize() {
        val info = JSONObject().put("pick_code", "pick1").put("file_size", 100).put("url", JSONObject().put("url", "https://cdn.example.test/video?c=2"))
        val decoded = JSONObject().put("1", info)
        assertEquals("https://cdn.example.test/video?c=2", Pan115Protocol.downloadInfo(decoded, "1", "pick1", 100))
        assertThrows(IllegalStateException::class.java) { Pan115Protocol.downloadInfo(decoded, "1", "other", 100) }
        assertThrows(IllegalStateException::class.java) { Pan115Protocol.downloadInfo(decoded, "1", "pick1", 99) }
        assertThrows(IllegalArgumentException::class.java) { Pan115Protocol.downloadInfo(decoded, "2", "pick1", 100) }
    }
}
