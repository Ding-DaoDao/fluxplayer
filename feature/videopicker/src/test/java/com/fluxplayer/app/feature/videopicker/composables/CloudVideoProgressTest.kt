package com.fluxplayer.app.feature.videopicker.composables

import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.VideoSource
import com.fluxplayer.app.core.model.WebDavServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudVideoProgressTest {
    @Test
    fun exactWholePercentagesDoNotLoseOnePercentToFloatingPointRounding() {
        for (percent in 0..100) {
            val progress = cloudVideoProgress(
                listOf(history("cloud://quark/video", position = percent * 10L, duration = 1000)),
                "quark",
                "legacy",
            )
            assertEquals(percent, progress["video"]?.percent)
        }
    }

    @Test
    fun percentageHandlesVeryLargeDurationsWithoutOverflow() {
        val progress = cloudVideoProgress(
            listOf(history("cloud://quark/video", position = Long.MAX_VALUE / 2, duration = Long.MAX_VALUE)),
            "quark",
            "legacy",
        )
        assertEquals(49, progress["video"]?.percent)
    }

    @Test
    fun legacyOpenListPathsWithSpacesAndBracketsKeepTheirProgress() {
        val progress = cloudVideoProgress(
            listOf(
                history("http://127.0.0.1:5244/d/电影 [高清]/第 1 集 100%.mkv", source = VideoSource.OPENLIST),
                history("http://127.0.0.1:5244/d/Movies/video%201[高清].mkv", source = VideoSource.OPENLIST),
                history("http://[::1]:5244/d/Movies/video 2.mkv", source = VideoSource.OPENLIST),
            ),
            "openlist",
            "legacy",
        )
        assertEquals(42, progress["/电影 [高清]/第 1 集 100%.mkv"]?.percent)
        assertEquals(42, progress["/Movies/video 1[高清].mkv"]?.percent)
        assertEquals(42, progress["/Movies/video 2.mkv"]?.percent)
    }

    @Test
    fun webDavDecodesUsernameWithoutTreatingEncodedColonAsPasswordSeparator() {
        val server = WebDavServer(name = "测试", url = "https://example.com/dav", username = "user:name+tag", password = "")
        val progress = cloudVideoProgress(
            listOf(history("https://user%3Aname%2Btag:secret@example.com/dav/video.mp4", source = VideoSource.WEBDAV)),
            "webdav:test",
            "legacy",
            server,
        )
        assertEquals(42, progress["/video.mp4"]?.percent)
    }

    private fun history(uri: String, position: Long = 420, duration: Long = 1000, time: Long = 1, source: VideoSource = VideoSource.QUARK) = PlaybackHistory(
        uriString = uri,
        title = "视频.mp4",
        source = source,
        lastPlayedTime = time,
        playbackPosition = position,
        duration = duration,
        parentPath = "同一个目录",
    )

    @Test
    fun keepsEveryVideoAndUsesNewestPositionRatherThanHighestPosition() {
        val progress = cloudVideoProgress(
            listOf(
                history("cloud://quark/first?account=user&folder=old", position = 900),
                history("cloud://quark/second?account=user", position = 700),
                history("cloud://quark/first?account=user&folder=new", position = 120, time = 2),
            ),
            "quark",
            "user",
        )
        assertEquals(2, progress.size)
        assertEquals("已播放 12%", progress["first"]?.label)
        assertEquals(70, progress["second"]?.percent)
    }

    @Test
    fun separatesProvidersAccountsAndDecodesResourceIds() {
        val progress = cloudVideoProgress(
            listOf(
                history("cloud://quark/first?account=other"),
                history("cloud://uc/second?account=user"),
                history("cloud://quark/third"),
                history("cloud://quark/%E8%A7%86%E9%A2%91?account=user"),
                history("invalid uri"),
            ),
            "quark",
            "user",
        )
        assertEquals(setOf("视频"), progress.keys)
        assertEquals(42, progress["视频"]?.percent)
    }

    @Test
    fun clampsRecordedProgressAndDoesNotInventUnknownDuration() {
        val progress = cloudVideoProgress(
            listOf(
                history("cloud://quark/negative", position = -100),
                history("cloud://quark/completed", position = 2000),
                history("cloud://quark/unknown", duration = 0),
            ),
            "quark",
            "legacy",
        )
        assertEquals(0, progress["negative"]?.percent)
        assertEquals(100, progress["completed"]?.percent)
        assertNull(progress["unknown"]?.percent)
        assertEquals("已播放（进度未知）", progress["unknown"]?.label)
    }

    @Test
    fun webDavRequiresMatchingServerRootAndUsername() {
        val server = WebDavServer(name = "测试", url = "https://example.com/dav", username = "alice", password = "")
        val progress = cloudVideoProgress(
            listOf(
                history("https://alice:secret@example.com/dav/folder/video.mp4", source = VideoSource.WEBDAV),
                history("https://alice:secret@other.example.com/dav/other.mp4", source = VideoSource.WEBDAV),
                history("https://bob:secret@example.com/dav/bob.mp4", source = VideoSource.WEBDAV),
                history("https://alice:secret@example.com/dav2/other.mp4", source = VideoSource.WEBDAV),
                history("https://alice:secret@example.com:8443/dav/other.mp4", source = VideoSource.WEBDAV),
            ),
            "webdav:test",
            "legacy",
            server,
        )
        assertEquals(setOf("/folder/video.mp4"), progress.keys)
        assertEquals(42, progress["/folder/video.mp4"]?.percent)
    }

    @Test
    fun openListMatchesDecodedPathsWithoutBorrowingWebDavHistory() {
        val progress = cloudVideoProgress(
            listOf(
                history("http://127.0.0.1:5244/d/Movies/video%201.mp4", source = VideoSource.OPENLIST),
                history("http://127.0.0.1:5244/d/Movies/other.mp4", source = VideoSource.WEBDAV),
            ),
            "openlist",
            "legacy",
        )
        assertTrue("/Movies/video 1.mp4" in progress)
        assertFalse("/Movies/other.mp4" in progress)
    }
}
