package com.fluxplayer.app.core.data.persondrive

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

class DriveHttpTest {
    @Test fun redirectsAreReturnedWithoutFollowingOrForwardingCredentials() = runBlocking {
        ServerSocket(0).use { server ->
            val worker = thread(isDaemon = true) {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { }
                    val body = "{}"
                    socket.getOutputStream().write(("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:1/must-not-follow\r\nContent-Length: 2\r\nConnection: close\r\n\r\n" + body).toByteArray())
                }
            }
            val response = DriveHttp.execute(Request.Builder().url("http://127.0.0.1:${server.localPort}/login")
                .header("Authorization", "Bearer fixture").build())
            assertEquals(302, response.status)
            worker.join(2000)
            assertFalse(worker.isAlive)
        }
    }

    @Test fun responseCookiesAreNotAutomaticallySentByNextRequest() = runBlocking {
        ServerSocket(0).use { server ->
            val headers = Collections.synchronizedList(mutableListOf<String>())
            val worker = thread(isDaemon = true) {
                repeat(2) {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val lines = mutableListOf<String>()
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            lines.add(line)
                        }
                        headers.add(lines.joinToString("\n"))
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nSet-Cookie: UID=private; Path=/\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray())
                    }
                }
            }
            repeat(2) { DriveHttp.execute(Request.Builder().url("http://127.0.0.1:${server.localPort}/files").build()) }
            worker.join(2000)
            assertEquals(2, headers.size)
            assertTrue(headers.none { it.contains("Cookie:", ignoreCase = true) })
        }
    }
}
