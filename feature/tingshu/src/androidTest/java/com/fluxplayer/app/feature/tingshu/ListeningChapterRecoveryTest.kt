package com.fluxplayer.app.feature.tingshu

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
class ListeningChapterRecoveryTest {
    @Test
    fun externalDirectoryRefreshKeepsChapterAndPreloadIdentity() = checkPlayback(terminalError = false)

    @Test
    fun ordinaryPlayAfterTerminalErrorResolvesNewAddressAndKeepsPosition() = checkPlayback(terminalError = true)

    private fun checkPlayback(terminalError: Boolean): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = TingshuRepository.get(context)
        val fixture = File(context.cacheDir, "chapter-recovery.jdr")
        val resolutions = AtomicInteger()
        val requestedChapters = ConcurrentLinkedQueue<String>()
        val rejectAudio = AtomicBoolean(false)
        val audio = silentWav()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/resolve/")) {
                    val chapter = path.substringAfterLast('/')
                    requestedChapters += chapter
                    return MockResponse().setBody(server.url("/audio/$chapter.wav?generation=${resolutions.incrementAndGet()}").toString())
                }
                if (rejectAudio.get()) return MockResponse().setResponseCode(403)
                return MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(audio))
            }
        }
        server.start()
        var controller: MediaController? = null
        try {
            writeSource(fixture, server.url("/").toString(), listOf("a", "b", "c"))
            repository.importSource(Uri.fromFile(fixture))
            val source = repository.sources.value.single { it.id == "jdr:chapter-recovery" }
            val listed = repository.browseJdr(source.id, null).books.single()
            val original = repository.detail(source.id, listed)
            lateinit var future: ListenableFuture<MediaController>
            instrumentation.runOnMainSync {
                future = MediaController.Builder(context, SessionToken(context, ComponentName(context, TingshuPlaybackService::class.java))).buildAsync()
            }
            val connected = future.get(10, TimeUnit.SECONDS)
            controller = connected
            fun select(index: Int, chapter: String, position: Long = 0) {
                connected.sendCustomCommand(
                    SessionCommand(ListeningPlayback.SELECT, Bundle.EMPTY),
                    Bundle().apply {
                        putString("book", original.key)
                        putInt("index", index)
                        putString("episode_url", chapter)
                        putLong("position", position)
                    },
                )
            }
            instrumentation.runOnMainSync { select(0, "a", 7_000) }
            awaitState { it.playing && it.position >= 7_000 }
            if (terminalError) {
                rejectAudio.set(true)
                instrumentation.runOnMainSync { select(1, "b", 7_000) }
                awaitState { it.error != null && !it.resolving && !it.playWhenReady }
                val failedResolutions = resolutions.get()
                assertTrue(failedResolutions >= 4)
                assertTrue(ListeningPlayback.state.value.position >= 7_000)
                rejectAudio.set(false)
                // 模拟首页及中央按钮的普通恢复动作，不调用错误条的专用重试。
                instrumentation.runOnMainSync {
                    connected.prepare()
                    connected.play()
                }
                awaitState { it.playing && it.index == 1 && it.position >= 7_000 && it.error == null }
                assertTrue("普通播放必须重新解析，不能复用已失效地址", resolutions.get() > failedResolutions)
                return@runBlocking
            }
            // 等待旧目录的第二章完成预解析，再从服务外部更新同一本书的目录快照。
            withTimeout(10_000) { while ("b" !in requestedChapters) delay(50) }
            instrumentation.runOnMainSync { connected.pause() }
            writeSource(fixture, server.url("/").toString(), listOf("x", "a", "b", "c"))
            repository.importSource(Uri.fromFile(fixture))
            repository.detail(source.id, listed)
            assertEquals("a", ListeningPlayback.state.value.book!!.episodes[ListeningPlayback.state.value.index].url)
            instrumentation.runOnMainSync { connected.sendCustomCommand(SessionCommand(ListeningPlayback.NEXT, Bundle.EMPTY), Bundle.EMPTY) }
            awaitState { it.playing && it.index == 2 }
            assertEquals("b", ListeningPlayback.state.value.book!!.episodes[2].url)
            instrumentation.runOnMainSync { assertEquals("章节b", connected.mediaMetadata.title.toString()) }
            // 旧界面仍可能携带旧序号；显式身份必须优先于这个序号。
            instrumentation.runOnMainSync { select(2, "c") }
            awaitState { it.playing && it.index == 3 }
            assertEquals("c", ListeningPlayback.state.value.book!!.episodes[3].url)
            writeSource(fixture, server.url("/").toString(), listOf("x", "a", "c"))
            repository.importSource(Uri.fromFile(fixture))
            repository.detail(source.id, listed)
            instrumentation.runOnMainSync { select(2, "b") }
            awaitState { it.error != null && !it.resolving && !it.playWhenReady }
            assertTrue(ListeningPlayback.state.value.error!!.contains("移除"))
        } finally {
            instrumentation.runOnMainSync { controller?.release() }
            context.stopService(Intent(context, TingshuPlaybackService::class.java))
            repository.remove("jdr:chapter-recovery-fixture")
            fixture.delete()
            server.shutdown()
        }
    }

    private suspend fun awaitState(predicate: (ListeningPlaybackState) -> Boolean) {
        try {
            withTimeout(20_000) { while (!predicate(ListeningPlayback.state.value)) delay(50) }
        } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("章节恢复状态等待超时：${ListeningPlayback.state.value}", error)
        }
    }

    private fun writeSource(file: File, endpoint: String, chapters: List<String>) {
        val manifest = """{"id":"chapter-recovery-fixture","name":"章节恢复测试","version":"1","sources":[{"id":"chapter-recovery","name":"章节恢复测试","script":"source.js"}]}"""
        val script = """
            registerSource({id:'chapter-recovery',
              browse(){return {items:[{id:'book',name:'章节恢复测试',type:'book'}]};},
              chapters(){return [${chapters.joinToString(",") { "'$it'" }}].map(id=>({chapter_id:id,title:'章节'+id}));},
              async audio(p){
                const result=await http.get('${endpoint}resolve/'+p.chapterId);
                if(result.status!==200) throw Error('解析失败');
                return {url:result.body};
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
        val size = 8_000 * 2 * 30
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
