package com.fluxplayer.app

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.ListeningBook
import com.fluxplayer.app.core.tingshu.SourceHost
import com.fluxplayer.app.core.tingshu.TingshuRepository
import com.fluxplayer.app.feature.tingshu.TingshuViewModel
import com.github.eprendre.tingshu.sources.TingShu
import com.github.eprendre.tingshu.utils.ConfigItem
import com.github.eprendre.tingshu.utils.Episode
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 显式启用时验证单入口、动态切换配置、旧记录兼容和已有 OAuth 凭证的音频访问。 */
@RunWith(AndroidJUnit4::class)
class AliyunUnifiedSourceDeviceTest {
    @Test
    fun singleEntrySwitchesLoginModeWithoutLosingCredentials(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveAliyunUnified") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = TingshuRepository.get(context)
        val input = File(context.getExternalFilesDir(null), "aliyun-open-test/sources_by_aliyun.jar")
        val preferences = context.getSharedPreferences("tingshu_source_config", 0)
        val credentialKeys = listOf("aliyun.token", "aliyun.session", "aliyun_open.session")
        val credentials = credentialKeys.associateWith { preferences.getString(it, null) }
        repository.importJar(Uri.fromFile(input))
        val entries = repository.sources.value.filter { it.packageEntry == "sources_by_aliyun" }
        assertEquals(listOf("aliyun"), entries.map { it.id })
        assertEquals("阿里云盘", entries.single().name)
        val savedKeys = listOf("aliyun.loginMode", "aliyun.rootDir", "aliyun.oauth.rootDir", "aliyun.oauth.driveType", "aliyun.sortMode", "aliyun_open.rootDir", "aliyun_open.driveType", "aliyun_open.sortMode")
        val saved = savedKeys.associateWith { SourceHost.getString(it, null) }
        val model = TingshuViewModel(context.applicationContext as Application)
        suspend fun idle() = withTimeout(20_000) {
            while (model.state.value.loading) delay(25)
            assertTrue(model.state.value.error.orEmpty(), model.state.value.error == null)
        }
        try {
            instrumentation.runOnMainSync { model.configure(entries.single()) }
            idle()
            assertEquals(setOf("loginMode"), model.state.value.configReloadKeys)
            instrumentation.runOnMainSync {
                model.reloadDynamicConfig(mapOf("loginMode" to "网页登录", "oauth.rootDir" to "授权目录草稿"))
            }
            idle()
            assertEquals("打开网页登录", model.state.value.loginButtonLabel)
            assertTrue(model.state.value.configItems!!.any { it.key == "token" })
            assertTrue(repository.loginInfo("aliyun")!!.url.endsWith("/sign/in"))
            instrumentation.runOnMainSync {
                model.reloadDynamicConfig(mapOf("loginMode" to "OAuth 自动授权登录", "rootDir" to "网页目录草稿"))
            }
            idle()
            assertEquals("打开 OAuth 授权登录", model.state.value.loginButtonLabel)
            assertTrue(model.state.value.configItems!!.any { it.key == "oauth.rootDir" })
            assertFalse(model.state.value.configItems!!.any { it.key == "token" })
            assertEquals("网页目录草稿", SourceHost.getString("aliyun.rootDir", null))
            assertEquals("授权目录草稿", SourceHost.getString("aliyun.oauth.rootDir", null))
            assertTrue(repository.loginInfo("aliyun")!!.url.startsWith("https://openapi.alipan.com/oauth/authorize"))
            assertTrue("切换模式不能重写两边的登录凭证", credentials == credentialKeys.associateWith { preferences.getString(it, null) })

            val lookup = repository.javaClass.getDeclaredMethod("source", String::class.java).apply { isAccessible = true }
            val selected = lookup.invoke(repository, "aliyun") as TingShu
            assertTrue(selected === lookup.invoke(repository, "aliyun_open"))
            SourceHost.putString("aliyun.oauth.rootDir", "")
            SourceHost.putString("aliyun.oauth.driveType", "备份盘")
            val menu = repository.menus("aliyun").first().tabs.first()
            val root = repository.category("aliyun", menu.url)
            assertTrue(root.list.isNotEmpty())
            assertTrue(root.list.all { it.sourceId == "aliyun" })
            withContext(Dispatchers.IO) {
                val apiClass = selected.javaClass.classLoader!!.loadClass("com.github.eprendre.sources_by_aliyun_open.aliyun.AliyunApi")
                val api = apiClass.getField("INSTANCE").get(null)
                var directory = apiClass.getMethod("findDirByPath", String::class.java).invoke(api, "小说") as String
                var audio: Any? = null
                for (depth in 0 until 4) {
                    val files = (apiClass.methods.first { it.name == "listFiles" }.invoke(api, directory, null, "name", "ASC", "") as Pair<*, *>).first as List<*>
                    audio = files.firstOrNull { it!!.javaClass.getMethod("isAudio").invoke(it) == true }
                    if (audio != null) break
                    val folder = files.first { it!!.javaClass.getMethod("isDir").invoke(it) == true }!!
                    directory = folder.javaClass.getMethod("getFileId").invoke(folder) as String
                }
                val file = requireNotNull(audio)
                val id = file.javaClass.getMethod("getFileId").invoke(file) as String
                val name = file.javaClass.getMethod("getName").invoke(file) as String
                // 当前切到网页方式，旧授权版章节仍应按照链接所属方式解析。
                SourceHost.putString("aliyun.loginMode", "网页登录")
                val old = ListeningBook(
                    "0".repeat(64), "aliyun_open", "https://www.alipan.com/aliyunopenbook?file=${Uri.encode(id)}", "兼容性测试", "", "",
                    listOf(Episode("测试章节", "https://www.alipan.com/aliyunopenplay?fileId=${Uri.encode(id)}&name=${Uri.encode(name)}")),
                )
                val resource = repository.resolve(old, 0)
                assertNotNull(resource.url)
                val connection = URL(resource.url).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 10_000
                    resource.headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                    connection.setRequestProperty("Range", "bytes=0-1023")
                    assertTrue(connection.inputStream.use { it.read(ByteArray(1024)) } > 0)
                } finally {
                    connection.disconnect()
                }
            }
        } finally {
            saved.forEach { (key, value) -> SourceHost.putString(key, value) }
        }
    }
}
