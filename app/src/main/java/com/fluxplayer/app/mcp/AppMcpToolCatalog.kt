package com.fluxplayer.app.mcp

import org.json.JSONArray
import org.json.JSONObject

/** 界面工具覆盖现有全部页面，业务工具用于直接查询和批量操作。 */
object AppMcpToolCatalog {
    fun tools(): JSONArray = JSONArray().apply {
        add("open_app", "将 Flux Player 打开到前台；系统可能限制后台拉起。")
        add("get_app_ui", "读取 App 当前全部可访问界面节点。点击等操作前先获取快照。", readOnly = true)
        val node = mapOf("snapshot_id" to integer(), "node_id" to string())
        add("click_app_ui", "点击最新快照中的可点击节点，可操作 App 所有页面，包括删除和账号设置。", node, node.keys.toList())
        add("long_click_app_ui", "长按最新快照中的节点。", node, node.keys.toList())
        add("set_app_ui_text", "在输入框填写文本，可用于搜索、登录或配置。", node + ("text" to string()), node.keys.toList() + "text")
        add("scroll_app_ui", "滚动最新快照中的可滚动节点。", node + ("direction" to choice("forward", "backward")), node.keys.toList())
        add("app_back", "在 Flux Player 内返回上一页。")
        val coordinates = mapOf("x" to integer(0), "y" to integer(0))
        add("tap_app_ui", "点击 App 内的屏幕坐标，用于无法通过节点点击的控件；先读取界面确认坐标。", coordinates, coordinates.keys.toList())
        add("swipe_app_ui", "在 App 界面内滑动，可控制进度条或滚动。", coordinates + mapOf("end_x" to integer(0), "end_y" to integer(0), "duration_ms" to integer(100, 2000)), listOf("x", "y", "end_x", "end_y"))
        add("list_media", "列出本地媒体库，可按名称搜索和分页。", mapOf("query" to string(), "offset" to integer(0), "limit" to integer(1, 200)), readOnly = true)
        add("get_history", "读取本地媒体和网盘播放历史；书源听书记录通过界面工具访问。", mapOf("offset" to integer(0), "limit" to integer(1, 200)), readOnly = true)
        add("delete_history", "删除指定 uri 的播放历史；all=true 时清空全部历史。", mapOf("uri" to string(), "all" to boolean()))
        add("get_preferences", "读取应用设置和播放器设置的全部字段。", readOnly = true)
        add("update_preferences", "按字段修改应用或播放器设置；先读取字段和当前类型。", mapOf("section" to choice("application", "player"), "values" to JSONObject().put("type", "object")), listOf("section", "values"))
        add("reset_preferences", "将应用与播放器设置恢复默认值。")
        add("open_media", "打开本地文件、content URI 或网络媒体地址，可指定纯音频模式。", mapOf("uri" to string(), "audio_only" to boolean()), listOf("uri"))
        add("list_files", "列出 App 已有 Android 权限可访问的目录，支持内部文件目录和已授权的共享存储。", mapOf("path" to string(), "offset" to integer(0), "limit" to integer(1, 200)), listOf("path"), readOnly = true)
        add("read_file", "分段读取已授权文件或 content URI，返回 Base64；最大 32768 字节。", mapOf("path" to string(), "offset" to integer(0), "length" to integer(1, 32768)), listOf("path"), readOnly = true)
        add("write_file", "写入 Base64 文件内容。append=true 为追加，否则覆盖；受 Android 权限限制。", mapOf("path" to string(), "base64" to string(), "append" to boolean()), listOf("path", "base64"))
        add("delete_file", "删除已授权文件；普通路径只删除文件或空目录，content URI 的目录删除行为由提供方决定。", mapOf("path" to string()), listOf("path"))
        add("move_file", "移动或重命名文件或目录，目标已存在时返回失败。", mapOf("path" to string(), "destination" to string()), listOf("path", "destination"))
        add("create_directory", "创建已授权存储中的目录。", mapOf("path" to string()), listOf("path"))
        add("get_app_access", "查询 App 目录、MCP 状态和辅助功能连接状态。", readOnly = true)
    }

    private fun JSONArray.add(name: String, description: String, properties: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList(), readOnly: Boolean = false) {
        put(
            JSONObject().put("name", name).put("description", description)
                .put(
                    "inputSchema",
                    JSONObject().put("type", "object").put("properties", JSONObject(properties))
                        .put("required", JSONArray(required)).put("additionalProperties", false),
                )
                .put("annotations", JSONObject().put("readOnlyHint", readOnly).put("destructiveHint", !readOnly).put("openWorldHint", true)),
        )
    }

    private fun string() = JSONObject().put("type", "string")
    private fun boolean() = JSONObject().put("type", "boolean")
    private fun choice(vararg options: String) = string().put("enum", JSONArray(options.toList()))
    private fun integer(minimum: Long = 0, maximum: Long = Int.MAX_VALUE.toLong()) = JSONObject().put("type", "integer").put("minimum", minimum).put("maximum", maximum)
}
