package com.fluxplayer.app.feature.player.service

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.common.CloudPlayHeaders
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.pan123.Pan123AuthProvider
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class Pan123PlaybackHttpTest {
    @Test
    fun actualPlayerSendsWenxiHeadersWithoutLegacyAndroidHeaders() {
        ServerSocket(0).use { server ->
            server.soTimeout = 10000
            val received = CompletableFuture<Map<String, String>>()
            val worker = Thread {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 10000
                        val reader = socket.getInputStream().bufferedReader()
                        reader.readLine()
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                        }
                        received.complete(headers)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: 4\r\nConnection: close\r\n\r\ntest".toByteArray())
                            flush()
                        }
                    }
                } catch (error: Throwable) {
                    received.completeExceptionally(error)
                }
            }.apply {
                isDaemon = true
                start()
            }
            val url = "http://127.0.0.1:${server.localPort}/video?ref=obsolete#pan123Play=true#"
            val expected = Pan123ApiClient(OkHttpClient()).buildDownloadHeaders(url)
            CloudPlayHeaders.clear()
            Pan123AuthProvider.referer = expected.getValue("Referer")
            Pan123AuthProvider.userAgent = expected.getValue("User-Agent")
            Pan123AuthProvider.isActive = true
            CloudPlayHeaders.activeProvider = "pan123"
            val source = AuthAwareDataSourceFactory(InstrumentationRegistry.getInstrumentation().context).createDataSource()
            try {
                source.open(DataSpec(Uri.parse(url)))
                assertEquals(4, source.read(ByteArray(4), 0, 4))
                val headers = received.get(10, TimeUnit.SECONDS)
                assertEquals(expected["Referer"], headers["referer"])
                assertEquals(expected["User-Agent"], headers["user-agent"])
                assertFalse(headers.containsKey("x-mf-pan-range"))
                assertFalse(headers.containsKey("authorization"))
            } finally {
                source.close()
                Pan123AuthProvider.clear()
                CloudPlayHeaders.clear()
                worker.join(10000)
            }
        }
    }
}
