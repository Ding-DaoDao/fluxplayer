package com.fluxplayer.app.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import com.fluxplayer.app.core.data.repository.MediaRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.mcp.McpAccessibilityService
import com.fluxplayer.app.core.mcp.McpPlaybackRegistry
import com.fluxplayer.app.core.mcp.McpProtocol
import com.fluxplayer.app.core.mcp.McpServerManager
import com.fluxplayer.app.core.mcp.McpToolExecutor
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.PlayerPreferences
import com.fluxplayer.app.feature.player.PlayerActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class AppMcpExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val media: MediaRepository,
    private val history: PlaybackHistoryRepository,
    private val preferences: PreferencesRepository,
) : McpToolExecutor {
    private val json = Json { encodeDefaults = true }
    private val uiTools = setOf("get_app_ui", "click_app_ui", "long_click_app_ui", "set_app_ui_text", "scroll_app_ui", "app_back", "tap_app_ui", "swipe_app_ui")

    override fun tools(): JSONArray = AppMcpToolCatalog.tools()

    override fun execute(name: String, arguments: JSONObject): JSONObject {
        if (name in McpProtocol.toolNames) return McpPlaybackRegistry.execute(name, arguments)
        return runBlocking {
            withTimeout(30_000) {
                withContext(Dispatchers.IO) { perform(name, arguments) }
            }
        }
    }

    private suspend fun perform(name: String, args: JSONObject): JSONObject {
        if (name in uiTools) return withContext(Dispatchers.Main.immediate) { McpAccessibilityService.execute(name, args) }
        when (name) {
            "open_app" -> {
                val intent = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
                withContext(Dispatchers.Main.immediate) { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                return JSONObject().put("requested", true).put("note", "系统可能限制后台拉起，请读取界面确认，必要时手动打开 App")
            }
            "open_media" -> {
                val input = args.getString("uri")
                val uri = if (input.startsWith('/')) Uri.fromFile(File(input)) else Uri.parse(input)
                require(uri.scheme in setOf("file", "content", "http", "https", "rtsp", "flux")) { "不支持的媒体地址" }
                val intent = Intent(context, PlayerActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri)
                    .putExtra("audio_only", args.optBoolean("audio_only", false)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                withContext(Dispatchers.Main.immediate) { context.startActivity(intent) }
                return JSONObject().put("requested", true).put("note", "播放请求已提交，请查询播放状态确认")
            }
            "get_app_access" -> return JSONObject().put("files_dir", context.filesDir.absolutePath)
                .put("cache_dir", context.cacheDir.absolutePath).put("external_files_dir", context.getExternalFilesDir(null)?.absolutePath)
                .put("accessibility_connected", McpAccessibilityService.available.value)
                .put("mcp_running", McpServerManager.state.value.running).put("authentication_required", false)
                .put("scope", "App 全部界面与已获 Android 权限的数据；不绕过系统权限")
            "list_media" -> {
                val query = args.optString("query")
                val all = media.getVideosFlow().first().filter { query.isEmpty() || it.nameWithExtension.contains(query, true) }
                return page(args, all) { video ->
                    JSONObject().put("name", video.nameWithExtension).put("uri", video.uriString).put("path", video.path)
                        .put("duration_ms", video.duration).put("position_ms", video.playbackPosition).put("size", video.size)
                }
            }
            "get_history" -> return page(args, history.getAllHistoryFlow().first()) { item ->
                JSONObject().put("uri", item.uriString).put("title", item.title).put("source", item.source.name)
                    .put("position_ms", item.playbackPosition).put("duration_ms", item.duration).put("last_played", item.lastPlayedTime)
            }
            "delete_history" -> {
                if (args.optBoolean("all")) history.clearAll() else history.deleteItem(args.getString("uri"))
            }
            "get_preferences" -> return JSONObject()
                .put("application", JSONObject(json.encodeToString(preferences.persistedApplicationPreferences.first())))
                .put("player", JSONObject(json.encodeToString(preferences.persistedPlayerPreferences.first())))
            "update_preferences" -> {
                val values = args.getJSONObject("values")
                if (args.getString("section") == "application") {
                    preferences.updateApplicationPreferences { current ->
                        json.decodeFromString<ApplicationPreferences>(merge(JSONObject(json.encodeToString(current)), values).toString())
                    }
                } else {
                    preferences.updatePlayerPreferences { current ->
                        json.decodeFromString<PlayerPreferences>(merge(JSONObject(json.encodeToString(current)), values).toString())
                    }
                }
            }
            "reset_preferences" -> preferences.resetPreferences()
            "list_files" -> {
                val directory = localFile(args.getString("path"))
                val files = requireNotNull(directory.listFiles()) { "目录不存在或未获得访问权限" }.sortedBy { it.name }
                return page(args, files) { file ->
                    JSONObject().put("name", file.name).put("path", file.absolutePath).put("directory", file.isDirectory)
                        .put("size", file.length()).put("modified", file.lastModified())
                }
            }
            "read_file" -> {
                val path = args.getString("path")
                val input = if (path.startsWith("content://")) context.contentResolver.openInputStream(Uri.parse(path)) else FileInputStream(localFile(path))
                requireNotNull(input).use { stream ->
                    skip(stream, args.optLong("offset", 0))
                    val bytes = ByteArray(args.optInt("length", 32768))
                    var count = 0
                    while (count < bytes.size) {
                        val read = stream.read(bytes, count, bytes.size - count)
                        if (read < 0) break
                        if (read == 0) continue
                        count += read
                    }
                    return JSONObject().put("base64", Base64.encodeToString(bytes.copyOf(count), Base64.NO_WRAP))
                        .put("bytes", count).put("next_offset", args.optLong("offset", 0) + count).put("eof", count < bytes.size)
                }
            }
            "write_file" -> {
                val bytes = Base64.decode(args.getString("base64"), Base64.DEFAULT)
                require(bytes.size <= 32768) { "单次写入最大 32768 字节" }
                val path = args.getString("path")
                val append = args.optBoolean("append")
                val output = if (path.startsWith("content://")) context.contentResolver.openOutputStream(Uri.parse(path), if (append) "wa" else "wt") else FileOutputStream(localFile(path), append)
                requireNotNull(output).use { it.write(bytes) }
                return JSONObject().put("bytes_written", bytes.size)
            }
            "delete_file" -> {
                val path = args.getString("path")
                val deleted = if (path.startsWith("content://")) DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(path)) else localFile(path).delete()
                return JSONObject().put("deleted", deleted)
            }
            "move_file" -> {
                val destination = localFile(args.getString("destination"))
                require(!destination.exists()) { "目标已存在" }
                return JSONObject().put("moved", localFile(args.getString("path")).renameTo(destination))
            }
            "create_directory" -> {
                val directory = localFile(args.getString("path"))
                return JSONObject().put("created", directory.mkdirs() || directory.isDirectory)
            }
            else -> throw IllegalArgumentException("未知工具")
        }
        return JSONObject().put("completed", true)
    }

    private fun merge(current: JSONObject, patch: JSONObject): JSONObject {
        patch.keys().forEach { key ->
            require(current.has(key)) { "未知设置字段：$key" }
            current.put(key, patch.get(key))
        }
        return current
    }

    private fun localFile(path: String): File {
        val file = if (path.startsWith("file://")) File(requireNotNull(Uri.parse(path).path)) else File(path)
        require(file.isAbsolute) { "需要绝对路径或 file URI" }
        return file
    }

    private fun skip(stream: InputStream, offset: Long) {
        var remaining = offset
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) remaining -= skipped else if (stream.read() < 0) break else remaining--
        }
    }

    private fun <T> page(args: JSONObject, items: List<T>, encode: (T) -> JSONObject): JSONObject {
        val offset = args.optInt("offset", 0)
        val values = items.drop(offset).take(args.optInt("limit", 50))
        return JSONObject().put("total", items.size).put("offset", offset).put("items", JSONArray(values.map(encode)))
            .put("has_more", offset + values.size < items.size)
    }
}
