package com.fluxplayer.app.core.data.persondrive

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class XunleiDriveProtocolTest {
    @Test fun webCaptchaSignatureMatchesReferenceChain() {
        assertEquals("1.186e832f1b7dec4b2a41e7c436e33cb8", XunleiDriveProtocol.captchaSign("0123456789abcdef0123456789abcdef", "1794182400000"))
    }
    @Test fun parsesOpaqueIdsFoldersAndPaginationTokens() {
        val data = JSONObject().put("files", JSONArray().put(JSONObject().put("id", "folder_x").put("name", "剧集").put("kind", "drive#folder")))
            .put("next_page_token", "page-2")
        val page = XunleiDriveProtocol.page(data, "")
        assertEquals("page-2", page.next)
        assertTrue(page.entries.single().file.isDirectory)
        assertEquals("folder_x", page.entries.single().file.path)
    }
    @Test fun emptyAndRepeatingCursorsAreRejected() {
        val data = JSONObject().put("files", JSONArray()).put("next_page_token", "next")
        assertThrows(IllegalStateException::class.java) { XunleiDriveProtocol.page(data, "") }
        data.put("files", JSONArray().put(JSONObject().put("id", "x").put("name", "x.mp4")))
        assertThrows(IllegalStateException::class.java) { XunleiDriveProtocol.page(data, "next") }
    }
    @Test fun missingFilesArrayIsNotAnEmptyFolder() {
        assertThrows(IllegalArgumentException::class.java) { XunleiDriveProtocol.page(JSONObject(), "") }
        assertNull(XunleiDriveProtocol.page(JSONObject().put("files", JSONArray()), "").next)
    }
    @Test fun repeatedCaptchaFailureRequiresVisibleWebLogin() {
        assertThrows(DriveLoginRequired::class.java) { XunleiDriveProtocol.checked(403, JSONObject().put("error", "captcha_required")) }
    }
    @Test fun rejectsExpiredTokensAndApiErrors() {
        assertThrows(DriveLoginRequired::class.java) { XunleiDriveProtocol.checked(401, JSONObject()) }
        assertThrows(DriveLoginRequired::class.java) { XunleiDriveProtocol.checked(200, JSONObject().put("error", "unauthenticated")) }
        assertThrows(IllegalStateException::class.java) { XunleiDriveProtocol.checked(403, JSONObject().put("error", "captcha_required")) }
    }
    @Test fun signedOriginalPlaybackUsesAppUserAgentWithoutAccountHeaders() {
        val data = JSONObject().put("size", 100).put("links", JSONObject().put("application/octet-stream", JSONObject().put("url", "https://cdn.example.test/video")))
        val play = XunleiDriveProtocol.playback(data, 100)
        assertEquals("https://cdn.example.test/video", play.url)
        assertEquals(mapOf("User-Agent" to XunleiDriveProtocol.PLAYBACK_UA), play.headers)
        assertThrows(IllegalStateException::class.java) { XunleiDriveProtocol.playback(data, 99) }
    }
    @Test fun acceptsWebContentFallbackAndRejectsNonHttpUrls() {
        assertEquals("https://example.test/file", XunleiDriveProtocol.playback(JSONObject().put("web_content_link", "https://example.test/file"), -1).url)
        assertThrows(IllegalArgumentException::class.java) { XunleiDriveProtocol.playback(JSONObject().put("web_content_link", "file:///private/file"), -1) }
    }
}
