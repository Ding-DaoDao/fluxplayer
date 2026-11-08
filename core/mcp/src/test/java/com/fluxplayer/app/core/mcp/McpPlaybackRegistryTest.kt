package com.fluxplayer.app.core.mcp

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class McpPlaybackRegistryTest {
    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun cleanup() {
        McpPlaybackRegistry.unregister("video")
        McpPlaybackRegistry.unregister("tingshu")
        Dispatchers.resetMain()
    }

    @Test
    fun routesCommandsAndReportsObservedState() {
        val video = FakePlayer()
        McpPlaybackRegistry.register("video", video.player)
        McpPlaybackRegistry.execute("resume", JSONObject())
        assertTrue(video.playing)
        McpPlaybackRegistry.execute("seek", JSONObject().put("position_ms", 500))
        assertEquals(500L, video.position)
        McpPlaybackRegistry.execute("set_speed", JSONObject().put("speed", 1.25))
        assertEquals(1.25f, video.speed)
        McpPlaybackRegistry.execute("pause", JSONObject())
        assertFalse(video.playing)
        val state = McpPlaybackRegistry.execute("get_playback_state", JSONObject()).getJSONArray("players").getJSONObject(0)
        assertEquals("video", state.getString("target"))
        assertEquals(500L, state.getLong("position_ms"))
        assertEquals(1.25, state.getDouble("speed"), 0.001)
        assertFalse(state.has("url"))
    }

    @Test
    fun ambiguousTargetDoesNotControlEitherPlayer() {
        val video = FakePlayer()
        val book = FakePlayer()
        McpPlaybackRegistry.register("video", video.player)
        McpPlaybackRegistry.register("tingshu", book.player)
        expectFailure { McpPlaybackRegistry.execute("resume", JSONObject()) }
        assertFalse(video.playing)
        assertFalse(book.playing)
        McpPlaybackRegistry.execute("resume", JSONObject().put("target", "tingshu"))
        assertFalse(video.playing)
        assertTrue(book.playing)
    }

    @Test
    fun noPlayerAndUnavailableCommandsFailWithoutSideEffects() {
        assertEquals(0, McpPlaybackRegistry.execute("get_playback_state", JSONObject()).getJSONArray("players").length())
        expectFailure { McpPlaybackRegistry.execute("resume", JSONObject()) }
        val video = FakePlayer(available = false)
        McpPlaybackRegistry.register("video", video.player)
        expectFailure { McpPlaybackRegistry.execute("resume", JSONObject()) }
        assertFalse(video.playing)
        McpPlaybackRegistry.unregister("video")
        assertEquals(0, McpPlaybackRegistry.execute("get_playback_state", JSONObject()).getJSONArray("players").length())
    }

    @Test
    fun rejectsSeekPastDuration() {
        val video = FakePlayer()
        McpPlaybackRegistry.register("video", video.player)
        expectFailure { McpPlaybackRegistry.execute("seek", JSONObject().put("position_ms", 2000)) }
        assertEquals(0L, video.position)
    }

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
            throw AssertionError("应拒绝此操作")
        } catch (_: IllegalArgumentException) {
            // 参数或播放器条件不满足时预期拒绝。
        }
    }

    private class FakePlayer(private val available: Boolean = true) {
        var playing = false
        var position = 0L
        var speed = 1f
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            when (method.name) {
                "isCommandAvailable" -> available
                "getCurrentMediaItem" -> MediaItem.EMPTY
                "getMediaMetadata" -> MediaMetadata.EMPTY
                "isPlaying", "getPlayWhenReady" -> playing
                "getCurrentPosition" -> position
                "getDuration" -> 1000L
                "getPlaybackState" -> Player.STATE_READY
                "getPlaybackParameters" -> PlaybackParameters(speed)
                "play" -> {
                    playing = true
                    null
                }
                "pause" -> {
                    playing = false
                    null
                }
                "seekTo" -> {
                    position = args!![0] as Long
                    null
                }
                "setPlaybackSpeed" -> {
                    speed = args!![0] as Float
                    null
                }
                "getContentDuration" -> C.TIME_UNSET
                else -> throw AssertionError("未实现的播放器方法：${method.name}")
            }
        } as Player
    }
}
