package com.fluxplayer.app.feature.tingshu

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.TingshuRepository
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListeningResolvingControlsTest {
    @Test
    fun slowChapterResolutionKeepsPauseAndRapidChapterSelection(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = TingshuRepository.get(context)
        val fixture = File(context.cacheDir, "resolving-controls.jdr")
        val blockResolution = AtomicBoolean(false)
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        val audio = silentWav()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path?.startsWith("/resolve/") == true) {
                        if (blockResolution.get()) {
                            arrived.countDown()
                            if (!release.await(15, TimeUnit.SECONDS)) return MockResponse().setResponseCode(503)
                        }
                        return MockResponse().setBody("ok")
                    }
                    return MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(audio))
                }
            }
            start()
        }
        var controller: MediaController? = null
        var bookKey: String? = null
        try {
            writeSource(fixture, server.url("/").toString())
            repository.importSource(Uri.fromFile(fixture))
            val source = repository.sources.value.single { it.id == "jdr:resolving-controls" }
            val listed = repository.browseJdr(source.id, null).books.single()
            val book = repository.detail(source.id, listed)
            bookKey = book.key
            lateinit var future: ListenableFuture<MediaController>
            instrumentation.runOnMainSync {
                future = MediaController.Builder(context, SessionToken(context, ComponentName(context, TingshuPlaybackService::class.java))).buildAsync()
            }
            val connected = future.get(10, TimeUnit.SECONDS)
            controller = connected
            instrumentation.runOnMainSync {
                connected.sendCustomCommand(
                    SessionCommand(ListeningPlayback.SELECT, Bundle.EMPTY),
                    Bundle().apply {
                        putString("book", book.key)
                        putInt("index", 0)
                        putLong("position", 7_000)
                    },
                )
            }
            awaitState { it.playing && it.position >= 7_000 }
            blockResolution.set(true)
            instrumentation.runOnMainSync { connected.sendCustomCommand(SessionCommand(ListeningPlayback.NEXT, Bundle.EMPTY), Bundle.EMPTY) }
            assertTrue("第二章解析应已进入等待", arrived.await(5, TimeUnit.SECONDS))
            awaitState { it.resolving && it.index == 1 }
            instrumentation.runOnMainSync {
                connected.play()
                assertEquals(Player.STATE_BUFFERING, connected.playbackState)
                assertTrue("解析期间不得恢复第一章音频", !connected.isPlaying)
                connected.pause()
            }
            awaitState { it.resolving && !it.playWhenReady }
            // 通过会话命令模拟通知栏连续切章，每次均以用户最新选择为基准。
            instrumentation.runOnMainSync {
                connected.sendCustomCommand(SessionCommand(ListeningPlayback.NEXT, Bundle.EMPTY), Bundle.EMPTY)
                connected.sendCustomCommand(SessionCommand(ListeningPlayback.PREVIOUS, Bundle.EMPTY), Bundle.EMPTY)
                connected.sendCustomCommand(SessionCommand(ListeningPlayback.NEXT, Bundle.EMPTY), Bundle.EMPTY)
            }
            awaitState { it.resolving && it.index == 2 }
            instrumentation.runOnMainSync { connected.pause() }
            awaitState { it.resolving && !it.playWhenReady }
            instrumentation.runOnMainSync {
                connected.sendCustomCommand(
                    SessionCommand(ListeningPlayback.SKIP, Bundle.EMPTY),
                    Bundle().apply {
                        putInt("intro", 2)
                        putInt("outro", 3)
                    },
                )
                connected.sendCustomCommand(SessionCommand(ListeningPlayback.SLEEP, Bundle.EMPTY), Bundle().apply { putInt("seconds", 30) })
            }
            awaitState { it.resolving && it.introSkipSeconds == 2 && it.outroSkipSeconds == 3 && it.sleepSeconds == 30L }
            release.countDown()
            awaitState { !it.resolving && it.index == 2 && it.duration > 0 && !it.playing && !it.playWhenReady }
            assertEquals(2, ListeningPlayback.state.value.introSkipSeconds)
            assertEquals(3, ListeningPlayback.state.value.outroSkipSeconds)
            assertEquals(30L, ListeningPlayback.state.value.sleepSeconds)
            delay(300)
            assertTrue("地址解析完成后须保留暂停意图", !ListeningPlayback.state.value.playWhenReady)
            instrumentation.runOnMainSync { connected.play() }
            awaitState { it.playing && it.index == 2 }
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { controller?.release() }
            context.stopService(Intent(context, TingshuPlaybackService::class.java))
            repository.remove("jdr:resolving-controls-fixture")
            bookKey?.let { key -> context.getSharedPreferences("tingshu_playback", 0).edit().remove("$key.intro").remove("$key.outro").commit() }
            fixture.delete()
            server.shutdown()
        }
    }

    private suspend fun awaitState(predicate: (ListeningPlaybackState) -> Boolean) {
        try {
            withTimeout(20_000) { while (!predicate(ListeningPlayback.state.value)) delay(50) }
        } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("解析控制状态等待超时：${ListeningPlayback.state.value}", error)
        }
    }

    private fun writeSource(file: File, endpoint: String) {
        val manifest = """{"id":"resolving-controls-fixture","name":"解析控制测试","version":"1","sources":[{"id":"resolving-controls","name":"解析控制测试","script":"source.js"}]}"""
        val script = """
            registerSource({id:'resolving-controls',
              browse(){return {items:[{id:'book',name:'解析控制测试',type:'book'}]};},
              chapters(){return [0,1,2].map(i=>({chapter_id:String(i),title:'第'+i+'章'}));},
              async audio(p){
                const result=await http.get('${endpoint}resolve/'+p.chapterId);
                if(result.status!==200) throw Error('解析失败');
                return {url:'${endpoint}audio/'+p.chapterId+'.wav'};
              }
            });
        """.trimIndent()
        ZipOutputStream(file.outputStream()).use { output ->
            mapOf("manifest.json" to manifest, "source.js" to script).forEach { (path, content) ->
                output.putNextEntry(ZipEntry(path))
                output.write(content.toByteArray())
                output.closeEntry()
            }
        }
    }

    private fun silentWav(): ByteArray {
        val size = 8_000 * 2 * 120
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(8_000)
            putInt(16_000)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(size)
            put(ByteArray(size))
        }.array()
    }
}
