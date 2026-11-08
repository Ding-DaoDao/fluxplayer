package com.fluxplayer.app.core.mcp

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.lang.reflect.Proxy
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class McpServerTest {
    private var calls = 0
    private val executor = McpToolExecutor { name, args ->
        calls++
        JSONObject().put("name", name).put("arguments", args)
    }
    private lateinit var server: McpHttpServer
    private val client = OkHttpClient()

    @Test
    fun liveLanSwitchRejectsRemoteRequestsAndPreservesUsbRequests() {
        val access = McpNetworkAccess()
        val subject = McpHttpServer("127.0.0.1", 0, executor, access)
        val body = request("ping").toByteArray()
        fun session(address: String): NanoHTTPD.IHTTPSession = Proxy.newProxyInstance(
            NanoHTTPD.IHTTPSession::class.java.classLoader,
            arrayOf(NanoHTTPD.IHTTPSession::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getUri" -> "/mcp"
                "getRemoteIpAddress" -> address
                "getMethod" -> NanoHTTPD.Method.POST
                "getHeaders" -> mapOf(
                    "content-type" to "application/json",
                    "accept" to "application/json, text/event-stream",
                    "content-length" to body.size.toString(),
                    "x-forwarded-for" to "127.0.0.1",
                )
                "getInputStream" -> ByteArrayInputStream(body)
                else -> throw AssertionError(method.name)
            }
        } as NanoHTTPD.IHTTPSession
        try {
            assertEquals(403, subject.serve(session("192.168.1.20")).status.requestStatus)
            access.lanEnabled = true
            assertEquals(200, subject.serve(session("192.168.1.20")).status.requestStatus)
            access.lanEnabled = false
            assertEquals(403, subject.serve(session("192.168.1.20")).status.requestStatus)
            assertEquals(200, subject.serve(session("127.0.0.1")).status.requestStatus)
        } finally {
            subject.stop()
        }
    }

    @Before
    fun start() {
        server = McpHttpServer("127.0.0.1", 0, executor)
        server.start(2_000, true)
    }

    @After
    fun stop() {
        server.stop()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdownNow()
    }

    @Test
    fun initializeAndListToolsOverHttp() {
        post(request("initialize", JSONObject().put("protocolVersion", "2025-06-18"))).use {
            assertEquals(200, it.code)
            val result = JSONObject(it.body!!.string()).getJSONObject("result")
            assertEquals("2025-06-18", result.getString("protocolVersion"))
            assertTrue(result.getJSONObject("capabilities").has("tools"))
        }
        post(request("tools/list")).use {
            val tools = JSONObject(it.body!!.string()).getJSONObject("result").getJSONArray("tools")
            assertEquals(5, tools.length())
            val names = (0 until tools.length()).map { index -> tools.getJSONObject(index).getString("name") }.toSet()
            assertEquals(McpProtocol.toolNames, names)
        }
        assertEquals(0, calls)
    }

    @Test
    fun acceptsRequestsWithoutCredentials() {
        post(request("tools/list"), auth = "").use { assertEquals(200, it.code) }
        post(request("tools/list"), auth = "Bearer wrong").use { assertEquals(200, it.code) }
        assertEquals(0, calls)
    }

    @Test
    fun rejectsBrowserOriginsAndUnsupportedVersions() {
        post(request("tools/list"), headers = mapOf("Origin" to "http://evil.example")).use { assertEquals(403, it.code) }
        post(request("tools/list"), headers = mapOf("MCP-Protocol-Version" to "2099-01-01")).use { assertEquals(400, it.code) }
        assertEquals(0, calls)
    }

    @Test
    fun notificationsHaveEmptyAcceptedResponseAndNeverExecuteTools() {
        post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").use {
            assertEquals(202, it.code)
            assertEquals("", it.body!!.string())
        }
        post("""{"jsonrpc":"2.0","method":"tools/call","params":{"name":"pause"}}""").use {
            assertEquals(202, it.code)
        }
        assertEquals(0, calls)
    }

    @Test
    fun toolCallWithoutAuthenticationReturnsStructuredResult() {
        val params = JSONObject().put("name", "seek").put("arguments", JSONObject().put("target", "video").put("position_ms", 1200))
        post(request("tools/call", params)).use {
            val result = JSONObject(it.body!!.string()).getJSONObject("result")
            assertFalse(result.getBoolean("isError"))
            assertEquals(1200, result.getJSONObject("structuredContent").getJSONObject("arguments").getLong("position_ms"))
        }
        assertEquals(1, calls)
    }

    @Test
    fun invalidToolArgumentsNeverReachPlayer() {
        val cases = listOf(
            "seek" to "{}",
            "seek" to """{"position_ms":-1}""",
            "seek" to """{"position_ms":1.5}""",
            "seek" to """{"position_ms":"100"}""",
            "set_speed" to """{"speed":0}""",
            "set_speed" to """{"speed":4}""",
            "pause" to """{"target":"unknown"}""",
            "pause" to """{"url":"file:///private"}""",
        )
        cases.forEach { (name, args) ->
            post(request("tools/call", JSONObject().put("name", name).put("arguments", JSONObject(args)))).use {
                assertTrue(JSONObject(it.body!!.string()).getJSONObject("result").getBoolean("isError"))
            }
        }
        assertEquals(0, calls)
    }

    @Test
    fun protocolErrorsPreserveIdsAndDoNotLeakExceptions() {
        val protocol = McpProtocol { _, _ -> throw IllegalArgumentException("secret playback URL") }
        assertEquals(-32700, protocol.handle("{")!!.getJSONObject("error").getInt("code"))
        assertEquals(-32600, protocol.handle("""{"method":"ping","id":1}""")!!.getJSONObject("error").getInt("code"))
        val unknown = protocol.handle(request("unknown"))!!
        assertEquals(1, unknown.getInt("id"))
        assertEquals(-32601, unknown.getJSONObject("error").getInt("code"))
        assertEquals(-32602, protocol.handle(request("tools/call", JSONObject().put("name", "delete")))!!.getJSONObject("error").getInt("code"))
        val failed = protocol.handle(request("tools/call", JSONObject().put("name", "pause")))!!
        assertTrue(failed.getJSONObject("result").getBoolean("isError"))
        assertFalse(failed.toString().contains("secret"))
        assertNull(protocol.handle("""{"jsonrpc":"2.0","method":"notifications/cancelled"}"""))
    }

    @Test
    fun rejectsGetWrongPathsWrongContentTypeAndOversizedBodies() {
        client.newCall(base().get().build()).execute().use { assertEquals(405, it.code) }
        client.newCall(base().url("http://127.0.0.1:${server.listeningPort}/other").get().build()).execute().use { assertEquals(404, it.code) }
        client.newCall(base().post("{}".toRequestBody("text/plain".toMediaType())).build()).execute().use { assertEquals(415, it.code) }
        post("x".repeat(65_537)).use { assertEquals(400, it.code) }
        assertEquals(0, calls)
    }

    private fun request(method: String, params: JSONObject = JSONObject()): String = JSONObject()
        .put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", params).toString()

    private fun base() = Request.Builder().url("http://127.0.0.1:${server.listeningPort}/mcp")
        .header("Accept", "application/json, text/event-stream")

    private fun post(body: String, auth: String = "", headers: Map<String, String> = emptyMap()): okhttp3.Response {
        val request = base().post(body.toRequestBody("application/json".toMediaType()))
        if (auth.isNotEmpty()) request.header("Authorization", auth)
        headers.forEach { (name, value) -> request.header(name, value) }
        return client.newCall(request.build()).execute()
    }
}
