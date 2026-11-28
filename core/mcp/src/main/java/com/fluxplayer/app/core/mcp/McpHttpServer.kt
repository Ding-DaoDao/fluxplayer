package com.fluxplayer.app.core.mcp

import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** 无状态 Streamable HTTP：请求返回 JSON，不提供服务端 SSE 推送。 */
class McpHttpServer(
    host: String,
    port: Int,
    executor: McpToolExecutor,
    private val networkAccess: McpNetworkAccess = McpNetworkAccess(),
) : NanoHTTPD(host, port) {
    private val protocol = McpProtocol(executor)

    init {
        setAsyncRunner(BoundedRunner())
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != "/mcp") return reply(Response.Status.NOT_FOUND, "接口不存在")
        if (!networkAccess.allows(session.remoteIpAddress)) return reply(Response.Status.FORBIDDEN, "局域网连接已关闭")
        // 首版仅接受原生客户端，拒绝携带 Origin 的浏览器请求。
        if (session.headers.containsKey("origin")) return reply(Response.Status.FORBIDDEN, "不允许浏览器跨域访问")
        if (session.method != Method.POST) {
            return reply(Response.Status.METHOD_NOT_ALLOWED, "仅支持 POST；不提供 SSE 推送")
                .apply { addHeader("Allow", "POST") }
        }
        val version = session.headers["mcp-protocol-version"]
        if (version != null && version !in McpProtocol.supportedVersions) {
            return reply(Response.Status.BAD_REQUEST, "不支持的 MCP 协议版本")
        }
        if (!session.headers["content-type"]?.substringBefore(';')?.trim().equals("application/json", ignoreCase = true)) {
            return reply(Response.Status.UNSUPPORTED_MEDIA_TYPE, "需要 application/json")
        }
        val accept = session.headers["accept"].orEmpty()
        if (!accept.contains("application/json", ignoreCase = true) || !accept.contains("text/event-stream", ignoreCase = true)) {
            return reply(Response.Status.NOT_ACCEPTABLE, "Accept 需要包含 application/json 和 text/event-stream")
        }
        // 限制请求体且不落盘，不接收上传、分块编码或任意文件访问。
        val length = session.headers["content-length"]?.toIntOrNull()
        if (session.headers.containsKey("transfer-encoding") || length == null || length !in 1..65_536) {
            return reply(Response.Status.BAD_REQUEST, "需要 1 到 65536 字节的 Content-Length，不支持分块编码")
        }
        return try {
            val bytes = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val read = session.inputStream.read(bytes, offset, length - offset)
                if (read <= 0) return reply(Response.Status.BAD_REQUEST, "请求体不完整")
                offset += read
            }
            val response = protocol.handle(bytes.toString(Charsets.UTF_8))
            if (response == null) {
                reply(Response.Status.ACCEPTED, "")
            } else {
                newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", response.toString())
                    .apply { addHeader("Cache-Control", "no-store") }
            }
        } catch (_: Exception) {
            reply(Response.Status.BAD_REQUEST, "无法读取请求")
        }.apply {
            // 每次请求关闭连接，使并发和取消语义保持简单且有界。
            closeConnection(true)
        }
    }

    private fun reply(status: Response.Status, text: String): Response =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", text).apply {
            addHeader("Cache-Control", "no-store")
            closeConnection(true)
        }

    private class BoundedRunner : AsyncRunner {
        private val slots = Semaphore(4)
        private val clients = ConcurrentHashMap.newKeySet<ClientHandler>()
        private val pool = Executors.newFixedThreadPool(4) { task ->
            Thread(task, "FluxMcp").apply { isDaemon = true }
        }

        override fun exec(code: ClientHandler) {
            if (!slots.tryAcquire()) {
                code.close()
                return
            }
            clients.add(code)
            try {
                pool.execute {
                    try {
                        code.run()
                    } finally {
                        slots.release()
                    }
                }
            } catch (_: Exception) {
                clients.remove(code)
                code.close()
                slots.release()
            }
        }

        override fun closed(clientHandler: ClientHandler) {
            clients.remove(clientHandler)
        }

        override fun closeAll() {
            clients.toList().forEach { it.close() }
            pool.shutdownNow()
        }
    }
}
