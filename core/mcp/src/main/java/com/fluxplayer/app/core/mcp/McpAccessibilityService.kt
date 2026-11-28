package com.fluxplayer.app.core.mcp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 仅按 MCP 请求访问本应用界面，不记录事件或读取其他应用。 */
class McpAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        private var connected: McpAccessibilityService? = null
        private val mutableAvailable = MutableStateFlow(false)
        val available = mutableAvailable.asStateFlow()

        fun execute(name: String, args: JSONObject): JSONObject {
            val service = connected ?: throw McpToolException("请先开启 Flux Player 辅助功能服务")
            return service.perform(name, args)
        }
    }

    private val stateLock = Any()
    private var snapshot = 0L
    private val fingerprints = mutableMapOf<String, String>()

    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply { packageNames = arrayOf(packageName) }
        connected = this
        mutableAvailable.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (connected === this) {
            connected = null
            mutableAvailable.value = false
        }
        synchronized(stateLock) {
            fingerprints.clear()
        }
        super.onDestroy()
    }

    private fun perform(name: String, args: JSONObject): JSONObject = synchronized(stateLock) {
        val root = rootInActiveWindow ?: throw McpToolException("没有可访问的前台界面，请先打开 App")
        try {
            if (root.packageName?.toString() != packageName) throw McpToolException("请先将 Flux Player 切到前台；不操作其他应用或系统授权页面")
            if (name == "get_app_ui") {
                snapshot++
                fingerprints.clear()
                val nodes = JSONArray()
                collect(root, "0", nodes, 0)
                return@synchronized JSONObject().put("snapshot_id", snapshot).put("nodes", nodes)
                    .put("truncated", nodes.length() >= 800)
            }
            if (name == "app_back") {
                fingerprints.clear()
                return@synchronized JSONObject().put("accepted", performGlobalAction(GLOBAL_ACTION_BACK))
            }
            if (name == "tap_app_ui" || name == "swipe_app_ui") {
                val bounds = Rect().also(root::getBoundsInScreen)
                val x = args.getInt("x")
                val y = args.getInt("y")
                val endX = if (name == "swipe_app_ui") args.getInt("end_x") else x
                val endY = if (name == "swipe_app_ui") args.getInt("end_y") else y
                requireTool(bounds.contains(x, y) && bounds.contains(endX, endY), "坐标必须位于 App 界面内")
                val path = Path().apply {
                    moveTo(x.toFloat(), y.toFloat())
                    if (name == "swipe_app_ui") lineTo(endX.toFloat(), endY.toFloat())
                }
                val duration = (if (name == "swipe_app_ui") args.optLong("duration_ms", 400) else 50L).coerceIn(1L, 60_000L)
                fingerprints.clear()
                val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
                return@synchronized JSONObject().put("accepted", dispatchGesture(gesture, null, null))
                    .put("note", "手势已提交，请重新读取界面确认结果")
            }
            requireTool(args.getLong("snapshot_id") == snapshot, "界面快照已过期，请重新读取")
            val id = args.getString("node_id")
            val node = find(root, id) ?: throw McpToolException("界面节点已变化，请重新读取")
            try {
                requireTool(fingerprints[id] == fingerprint(node), "界面节点已变化，请重新读取")
                val action = when (name) {
                    "click_app_ui" -> AccessibilityNodeInfo.ACTION_CLICK
                    "long_click_app_ui" -> AccessibilityNodeInfo.ACTION_LONG_CLICK
                    "set_app_ui_text" -> AccessibilityNodeInfo.ACTION_SET_TEXT
                    "scroll_app_ui" -> if (args.optString("direction", "forward") == "forward") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else -> throw McpToolException("未知界面操作")
                }
                val bundle = if (name == "set_app_ui_text") {
                    Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, args.getString("text"))
                    }
                } else {
                    null
                }
                val accepted = node.performAction(action, bundle)
                fingerprints.clear()
                return@synchronized JSONObject().put("accepted", accepted).put("note", "请重新读取界面确认操作结果")
            } finally {
                node.recycle()
            }
        } finally {
            root.recycle()
        }
    }

    private fun collect(node: AccessibilityNodeInfo, id: String, nodes: JSONArray, depth: Int) {
        if (nodes.length() >= 800 || depth > 40) return
        val bounds = Rect().also(node::getBoundsInScreen)
        fingerprints[id] = fingerprint(node)
        nodes.put(
            JSONObject().put("node_id", id).put("text", node.text?.toString().orEmpty())
                .put("description", node.contentDescription?.toString().orEmpty())
                .put("view_id", node.viewIdResourceName.orEmpty()).put("class", node.className?.toString().orEmpty())
                .put("clickable", node.isClickable).put("long_clickable", node.isLongClickable)
                .put("editable", node.isEditable).put("scrollable", node.isScrollable)
                .put("enabled", node.isEnabled).put("visible", node.isVisibleToUser)
                .put("bounds", JSONArray(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom))),
        )
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                collect(child, "$id.$index", nodes, depth + 1)
            } finally {
                child.recycle()
            }
        }
    }

    private fun find(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? {
        val parts = id.split('.')
        if (parts.firstOrNull() != "0" || parts.size > 41) return null
        var current = AccessibilityNodeInfo.obtain(root)
        for (part in parts.drop(1)) {
            val index = part.toIntOrNull()
            val next = if (index != null && index in 0 until current.childCount) current.getChild(index) else null
            current.recycle()
            current = next ?: return null
        }
        return current
    }

    private fun fingerprint(node: AccessibilityNodeInfo): String {
        val bounds = Rect().also(node::getBoundsInScreen)
        return listOf(node.windowId, node.viewIdResourceName, node.className, node.text, node.contentDescription, bounds).joinToString("\u0000")
    }

    private fun requireTool(condition: Boolean, message: String) {
        if (!condition) throw McpToolException(message)
    }
}
