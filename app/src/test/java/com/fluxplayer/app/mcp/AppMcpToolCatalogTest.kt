package com.fluxplayer.app.mcp

import com.fluxplayer.app.core.mcp.McpProtocol
import com.fluxplayer.app.core.mcp.McpToolExecutor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMcpToolCatalogTest {
    private var calls = 0
    private val protocol = McpProtocol(object : McpToolExecutor {
        override fun tools(): JSONArray = AppMcpToolCatalog.tools()
        override fun execute(name: String, arguments: JSONObject): JSONObject {
            calls++
            return JSONObject().put("tool", name)
        }
    })

    @Test
    fun advertisesAllAppToolsWithValidRequiredProperties() {
        val response = protocol.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!
        val tools = response.getJSONObject("result").getJSONArray("tools")
        assertEquals(28, tools.length())
        val names = mutableSetOf<String>()
        for (index in 0 until tools.length()) {
            val tool = tools.getJSONObject(index)
            assertTrue(names.add(tool.getString("name")))
            val schema = tool.getJSONObject("inputSchema")
            assertFalse(schema.getBoolean("additionalProperties"))
            val required = schema.optJSONArray("required") ?: JSONArray()
            for (field in 0 until required.length()) assertTrue(schema.getJSONObject("properties").has(required.getString(field)))
        }
        assertTrue(names.containsAll(listOf("get_app_ui", "write_file", "delete_file", "update_preferences", "open_media")))
    }

    @Test
    fun dispatchesAppToolsAndRejectsUnknownArguments() {
        assertFalse(call("list_media", JSONObject().put("limit", 20)).getBoolean("isError"))
        assertEquals(1, calls)
        assertTrue(call("list_media", JSONObject().put("unexpected", true)).getBoolean("isError"))
        assertEquals(1, calls)
    }

    @Test
    fun rejectsMissingParametersAndInvalidTypesBeforeExecution() {
        assertTrue(call("click_app_ui", JSONObject().put("node_id", "0.1")).getBoolean("isError"))
        assertTrue(call("write_file", JSONObject().put("path", "/tmp/a").put("base64", "").put("append", "false")).getBoolean("isError"))
        assertTrue(call("update_preferences", JSONObject().put("section", "unknown").put("values", JSONObject())).getBoolean("isError"))
        assertEquals(0, calls)
    }

    @Test
    fun rejectsUnsafeBufferSizesAndGestureDuration() {
        assertTrue(call("read_file", JSONObject().put("path", "/tmp/a").put("length", 32769)).getBoolean("isError"))
        assertTrue(call("list_files", JSONObject().put("path", "/tmp").put("offset", -1)).getBoolean("isError"))
        assertTrue(call("swipe_app_ui", JSONObject().put("x", 0).put("y", 0).put("end_x", 10).put("end_y", 10).put("duration_ms", 0)).getBoolean("isError"))
        assertEquals(0, calls)
    }

    private fun call(name: String, args: JSONObject): JSONObject {
        val request = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
            .put("params", JSONObject().put("name", name).put("arguments", args))
        return protocol.handle(request.toString())!!.getJSONObject("result")
    }
}
