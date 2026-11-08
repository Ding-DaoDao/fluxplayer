package com.fluxplayer.app.core.mcp

import org.json.JSONArray
import org.json.JSONObject

/** 工具执行与传输分开，便于在没有播放器的环境验证协议。 */
fun interface McpToolExecutor {
    fun execute(name: String, arguments: JSONObject): JSONObject

    fun tools(): JSONArray = JSONArray()
}

/** 只有明确面向用户的错误说明可以通过工具返回。 */
internal class McpToolException(message: String) : IllegalArgumentException(message)

class McpProtocol(private val executor: McpToolExecutor) {
    companion object {
        const val VERSION = "2025-11-25"
        val supportedVersions = setOf("2025-03-26", "2025-06-18", VERSION)
        val toolNames = setOf("get_playback_state", "pause", "resume", "seek", "set_speed")
    }

    fun handle(body: String): JSONObject? {
        val request = try {
            JSONObject(body)
        } catch (_: Exception) {
            return error(JSONObject.NULL, -32700, "JSON 解析失败")
        }
        val id = request.opt("id") ?: JSONObject.NULL
        if (request.optString("jsonrpc") != "2.0" || request.opt("method") !is String ||
            (request.has("id") && id !is String && id !is Number) ||
            (request.has("params") && request.opt("params") !is JSONObject)
        ) {
            return error(JSONObject.NULL, -32600, "无效的 JSON-RPC 请求")
        }
        // 通知不能触发播放操作，也不发送 JSON-RPC 响应。
        if (!request.has("id")) return null
        val params = request.optJSONObject("params") ?: JSONObject()
        val result = when (request.getString("method")) {
            "initialize" -> JSONObject()
                .put("protocolVersion", params.optString("protocolVersion").takeIf { it in supportedVersions } ?: VERSION)
                .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                .put("serverInfo", JSONObject().put("name", "fluxplayer").put("version", "1.0.0"))
                .put("instructions", "无需认证。可控制播放、读取媒体和历史、修改设置及操作 App 全部界面。界面工具需要系统辅助功能授权。存在多个播放器时请明确指定 target。")
            "ping" -> JSONObject()
            "tools/list" -> JSONObject().put("tools", tools())
            "tools/call" -> {
                val name = params.optString("name")
                val extra = executor.tools().let { definitions ->
                    (0 until definitions.length()).map { definitions.getJSONObject(it) }.firstOrNull { it.optString("name") == name }
                }
                if (name !in toolNames && extra == null) return error(id, -32602, "未知工具")
                if (params.has("arguments") && params.opt("arguments") !is JSONObject) {
                    return error(id, -32602, "arguments 必须是对象")
                }
                val arguments = params.optJSONObject("arguments") ?: JSONObject()
                try {
                    if (extra == null) validateArguments(name, arguments) else McpToolSchema.validate(extra.getJSONObject("inputSchema"), arguments)
                } catch (e: IllegalArgumentException) {
                    return toolResult(id, JSONObject().put("error", e.message ?: "参数错误"), true)
                }
                val data = try {
                    executor.execute(name, arguments)
                } catch (e: McpToolException) {
                    return toolResult(id, JSONObject().put("error", e.message ?: "操作失败"), true)
                } catch (_: Exception) {
                    return toolResult(id, JSONObject().put("error", "操作失败，请检查 App 状态和系统授权后重试"), true)
                }
                return toolResult(id, data, false)
            }
            else -> return error(id, -32601, "方法不存在")
        }
        return response(id, result)
    }

    private fun validateArguments(name: String, args: JSONObject) {
        val allowed = when (name) {
            "seek" -> setOf("target", "position_ms")
            "set_speed" -> setOf("target", "speed")
            else -> setOf("target")
        }
        require(args.keys().asSequence().all { it in allowed }) { "包含不支持的参数" }
        if (args.has("target")) {
            require(args.opt("target") in setOf("video", "tingshu")) { "target 必须是 video 或 tingshu" }
        }
        if (name == "seek") {
            val value = args.opt("position_ms")
            require(
                value is Number && value.toDouble().isFinite() && value.toDouble() >= 0 &&
                    value.toDouble() < Long.MAX_VALUE.toDouble() && value.toDouble() == value.toLong().toDouble(),
            ) { "position_ms 必须是非负整数" }
        }
        if (name == "set_speed") {
            val value = args.opt("speed")
            require(value is Number && value.toDouble().isFinite() && value.toDouble() in 0.25..3.0) {
                "speed 必须在 0.25 到 3.0 之间"
            }
        }
    }

    private fun tools(): JSONArray = JSONArray().apply {
        val descriptions = mapOf(
            "get_playback_state" to "查询已加载的播放器状态；省略 target 时返回全部播放器。",
            "pause" to "暂停播放。多个播放器存在时必须指定 target。",
            "resume" to "继续已加载内容的播放。多个播放器存在时必须指定 target。",
            "seek" to "跳转到指定毫秒位置。多个播放器存在时必须指定 target。",
            "set_speed" to "设置播放速度，范围 0.25 到 3.0。多个播放器存在时必须指定 target。",
        )
        descriptions.forEach { (name, description) ->
            val properties = JSONObject().put(
                "target",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("video", "tingshu")))
                    .put("description", "video 为视频或本地听书；tingshu 为书源听书"),
            )
            val required = JSONArray()
            if (name == "seek") {
                properties.put("position_ms", JSONObject().put("type", "integer").put("minimum", 0))
                required.put("position_ms")
            }
            if (name == "set_speed") {
                properties.put("speed", JSONObject().put("type", "number").put("minimum", 0.25).put("maximum", 3.0))
                required.put("speed")
            }
            put(
                JSONObject().put("name", name).put("description", description)
                    .put(
                        "inputSchema",
                        JSONObject().put("type", "object").put("properties", properties)
                            .put("required", required).put("additionalProperties", false),
                    )
                    .put(
                        "annotations",
                        JSONObject().put("readOnlyHint", name == "get_playback_state")
                            .put("destructiveHint", false).put("idempotentHint", true).put("openWorldHint", false),
                    ),
            )
        }
        val extra = executor.tools()
        for (index in 0 until extra.length()) put(extra.getJSONObject(index))
    }

    private fun toolResult(id: Any, data: JSONObject, failed: Boolean): JSONObject = response(
        id,
        JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", data.toString())))
            .put("structuredContent", data).put("isError", failed),
    )

    private fun response(id: Any, result: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)

    private fun error(id: Any, code: Int, message: String) = JSONObject().put("jsonrpc", "2.0").put("id", id)
        .put("error", JSONObject().put("code", code).put("message", message))
}
