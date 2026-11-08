package com.fluxplayer.app.core.mcp

import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** 注册、注销和播放器操作都在主线程执行，不启动新的播放服务。 */
object McpPlaybackRegistry : McpToolExecutor {
    private val players = linkedMapOf<String, Player>()

    fun register(target: String, player: Player) {
        players[target] = player
    }

    fun unregister(target: String) {
        players.remove(target)
    }

    override fun execute(name: String, arguments: JSONObject): JSONObject = runBlocking {
        withTimeout(5_000) {
            withContext(Dispatchers.Main.immediate) {
                val target = arguments.optString("target")
                if (name == "get_playback_state") {
                    val selected = if (target.isEmpty()) players else players.filterKeys { it == target }
                    return@withContext JSONObject().put(
                        "players",
                        JSONArray().apply {
                            selected.forEach { (key, player) -> put(state(key, player)) }
                        },
                    )
                }
                val key = target.ifEmpty {
                    requireTool(players.size == 1) { "没有唯一的播放器，请先查询状态并指定 target" }
                    players.keys.first()
                }
                val player = players[key] ?: throw McpToolException("指定播放器未运行，请先在 App 中打开内容")
                requireTool(player.currentMediaItem != null) { "播放器未加载内容" }
                val command = when (name) {
                    "pause", "resume" -> Player.COMMAND_PLAY_PAUSE
                    "seek" -> Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
                    "set_speed" -> Player.COMMAND_SET_SPEED_AND_PITCH
                    else -> throw McpToolException("未知工具")
                }
                requireTool(player.isCommandAvailable(command)) { "当前播放器不支持此操作" }
                when (name) {
                    "pause" -> player.pause()
                    "resume" -> player.play()
                    "seek" -> {
                        val position = arguments.getLong("position_ms")
                        requireTool(player.duration == C.TIME_UNSET || position <= player.duration) { "跳转位置超过内容时长" }
                        player.seekTo(position)
                    }
                    "set_speed" -> player.setPlaybackSpeed(arguments.getDouble("speed").toFloat())
                }
                state(key, player)
            }
        }
    }

    private inline fun requireTool(condition: Boolean, message: () -> String) {
        if (!condition) throw McpToolException(message())
    }

    private fun state(target: String, player: Player): JSONObject = JSONObject()
        .put("target", target)
        .put("title", player.mediaMetadata.title?.toString().orEmpty())
        .put("has_media", player.currentMediaItem != null)
        .put("is_playing", player.isPlaying)
        .put("play_when_ready", player.playWhenReady)
        .put("position_ms", player.currentPosition.coerceAtLeast(0))
        .put("duration_ms", player.duration.takeIf { it != C.TIME_UNSET && it >= 0 } ?: JSONObject.NULL)
        .put("speed", player.playbackParameters.speed.toDouble())
        .put("playback_state", player.playbackState)
}
