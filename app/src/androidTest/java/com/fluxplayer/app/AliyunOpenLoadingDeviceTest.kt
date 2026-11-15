package com.fluxplayer.app

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.SourceHost
import com.fluxplayer.app.core.tingshu.TingshuRepository
import com.github.eprendre.tingshu.sources.TingShu
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 显式启用时，在同一账号上比较目录请求与一组封面请求的耗时，不记录书名和凭证。 */
@RunWith(AndroidJUnit4::class)
class AliyunOpenLoadingDeviceTest {
    @Test
    fun profileDirectoryWhileCoversLoad(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveAliyunOpenLoading") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = TingshuRepository.get(context)
        val input = File(context.getExternalFilesDir(null), "aliyun-open-test/sources_by_aliyun_open.jar")
        repository.importJar(Uri.fromFile(input))
        val saved = listOf("rootDir", "driveType", "refreshCover").associateWith { SourceHost.getString("aliyun_open.$it", null) }
        val pool = Executors.newFixedThreadPool(4)
        try {
            SourceHost.putString("aliyun_open.rootDir", "")
            SourceHost.putString("aliyun_open.driveType", "备份盘")
            SourceHost.putString("aliyun_open.refreshCover", "true")
            val source = repository.javaClass.getDeclaredMethod("source", String::class.java).apply { isAccessible = true }
                .invoke(repository, "aliyun_open") as TingShu
            source.getCategoryMenus()
            val apiClass = source.javaClass.classLoader!!.loadClass("com.github.eprendre.sources_by_aliyun_open.aliyun.AliyunApi")
            val api = apiClass.getField("INSTANCE").get(null)
            val directory = apiClass.getMethod("findDirByPath", String::class.java).invoke(api, "小说") as String
            var page = source.getCategoryList("https://www.alipan.com/aliyunopencat?dir=${Uri.encode(directory)}&page=1&sub=0")
            // 书库可能先按题材分组，找到直接包含音频的书籍层再比较封面查询。
            for (depth in 0 until 3) {
                val firstFolder = page.list.firstOrNull { Uri.parse(it.bookUrl).getQueryParameter("dir") != null } ?: break
                val childId = Uri.parse(firstFolder.bookUrl).getQueryParameter("dir")!!
                val child = source.getCategoryList("https://www.alipan.com/aliyunopencat?dir=${Uri.encode(childId)}&page=1&sub=0")
                if (child.list.any { Uri.parse(it.bookUrl).getQueryParameter("file") != null }) break
                if (child.list.none { Uri.parse(it.bookUrl).getQueryParameter("dir") != null }) break
                page = child
            }
            val books = page.list.filter { Uri.parse(it.bookUrl).getQueryParameter("dir") != null }.take(4)
            assertTrue("待测目录缺少文件夹", books.isNotEmpty())
            val listMethod = apiClass.methods.first { it.name == "listFiles" }
            fun list(parent: String, category: String = ""): Pair<*, *> {
                val params = mutableListOf<Any?>(parent, null, "updated_at", "DESC")
                if (listMethod.parameterCount == 5) params.add(category)
                return listMethod.invoke(api, *params.toTypedArray()) as Pair<*, *>
            }
            if (listMethod.parameterCount == 5) {
                val fileId = Uri.parse(books.first().bookUrl).getQueryParameter("dir")!!
                val images = list(fileId, "image").first as List<*>
                assertTrue("图片筛选返回了非图片", images.all { it!!.javaClass.getMethod("isImage").invoke(it) == true })
                Log.i("AliyunLoading", "图片筛选成功，返回图片数=${images.size}")
            }
            val started = SystemClock.elapsedRealtime()
            val covers = books.map { book -> pool.submit<String> { source.getBookDetailInfo(book.bookUrl, false, false).coverUrl.orEmpty() } }
            Thread.sleep(100)
            val directoryStart = SystemClock.elapsedRealtime()
            val root = list("root").first as List<*>
            val directoryMs = SystemClock.elapsedRealtime() - directoryStart
            assertTrue(root.isNotEmpty())
            val loaded = covers.map { it.get(90, TimeUnit.SECONDS) }
            val totalMs = SystemClock.elapsedRealtime() - started
            assertTrue(loaded.all { it.isEmpty() || it.startsWith("file://") || it.startsWith("https://") })
            Log.i("AliyunLoading", "variant=${args.getString("variant")} covers=${books.size} nonempty=${loaded.count { it.isNotBlank() }} directory_ms=$directoryMs batch_ms=$totalMs")
            if (page.nextUrl.isNotBlank()) {
                val second = source.getCategoryList(page.nextUrl)
                assertTrue("下一页重复出现首屏书籍", second.list.none { item -> page.list.any { it.bookUrl == item.bookUrl } })
            }
        } finally {
            pool.shutdownNow()
            saved.forEach { (key, value) -> SourceHost.putString("aliyun_open.$key", value) }
        }
    }
}
