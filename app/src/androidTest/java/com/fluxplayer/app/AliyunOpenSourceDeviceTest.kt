package com.fluxplayer.app

import android.app.Activity
import android.net.Uri
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.SourceHost
import com.fluxplayer.app.core.tingshu.TingshuRepository
import com.fluxplayer.app.feature.tingshu.SourceLoginActivity
import com.github.eprendre.tingshu.utils.Book
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 仅显式启用时导入指定 JAR，用户完成真实授权后验证续期与静音播放。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class AliyunOpenSourceDeviceTest {
    @Test
    fun authorizeBrowseRefreshAndPlay(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveAliyunOpen") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = TingshuRepository.get(context)
        val input = File(context.getExternalFilesDir(null), "aliyun-open-test/sources_by_aliyun_open.jar")
        assertTrue("缺少待测 JAR", input.isFile)
        repository.importJar(Uri.fromFile(input))
        assertTrue(repository.sources.value.any { it.id == "aliyun_open" })
        if (args.getString("skipLogin") != "true") {
            val login = requireNotNull(repository.loginInfo("aliyun_open"))
            Log.i("AliyunOpenTest", "等待用户在手机上完成阿里云盘授权")
            ActivityScenario.launchActivityForResult<SourceLoginActivity>(
                SourceLoginActivity.intent(context, "阿里云盘·授权版", login.url, login.userAgent),
            ).use { scenario ->
                val deadline = System.currentTimeMillis() + 180_000
                while (scenario.state != Lifecycle.State.DESTROYED && System.currentTimeMillis() < deadline) delay(250)
                assertEquals("授权页面未自动返回", Lifecycle.State.DESTROYED, scenario.state)
                val result = scenario.result
                assertEquals(Activity.RESULT_OK, result.resultCode)
                repository.completeWebLogin("aliyun_open", SourceLoginActivity.tokenFromResult(result.resultData))
            }
        }
        val savedConfig = listOf("rootDir", "driveType").associateWith { SourceHost.getString("aliyun_open.$it", null) }
        try {
            SourceHost.putString("aliyun_open.rootDir", "")
            if (args.getString("testBackup") == "true") SourceHost.putString("aliyun_open.driveType", "备份盘")
            withContext(Dispatchers.IO) {
                // 主动让当前访问凭证过期，验证真实刷新后仍能列目录，并保留轮换后的凭证。
                val session = JSONObject(SourceHost.getString("aliyun_open.session", null).orEmpty())
                session.put("expireAt", 0L)
                SourceHost.putString("aliyun_open.session", session.toString())
            }
            val menus = repository.menus("aliyun_open")
            val first = menus.first().tabs.first()
            val root = repository.category("aliyun_open", first.url)
            assertTrue("目录读取为空", root.list.isNotEmpty())
            Log.i("AliyunOpenTest", "自动刷新及目录读取成功，首批项目=${root.list.size}")

            // 只读取少量目录寻找样本，不把整盘内容加入播放历史。
            val queue = java.util.ArrayDeque<Book>()
            val samplePath = args.getString("samplePath").orEmpty()
            if (samplePath.isBlank()) {
                queue.addAll(root.list)
            } else {
                val directory = withContext(Dispatchers.IO) {
                    val source = repository.javaClass.getDeclaredMethod("source", String::class.java).apply { isAccessible = true }
                        .invoke(repository, "aliyun_open")
                    val api = source.javaClass.classLoader!!.loadClass("com.github.eprendre.sources_by_aliyun_open.aliyun.AliyunApi")
                    api.getMethod("findDirByPath", String::class.java).invoke(api.getField("INSTANCE").get(null), samplePath) as String
                }
                queue.addAll(repository.category("aliyun_open", "https://www.alipan.com/aliyunopencat?dir=${Uri.encode(directory)}&page=1&sub=0").list)
            }
            var sample: com.fluxplayer.app.core.tingshu.ListeningBook? = null
            for (index in 0 until 15) {
                val candidate = queue.poll() ?: break
                val query = Uri.parse(candidate.bookUrl)
                if (query.getQueryParameter("file") != null) {
                    sample = repository.detail("aliyun_open", candidate)
                    break
                }
                val directory = query.getQueryParameter("dir") ?: continue
                val child = repository.category("aliyun_open", "https://www.alipan.com/aliyunopencat?dir=${Uri.encode(directory)}&page=1&sub=0")
                val audio = child.list.firstOrNull { Uri.parse(it.bookUrl).getQueryParameter("file") != null }
                if (audio != null) {
                    sample = repository.detail("aliyun_open", audio)
                    break
                }
                queue.addAll(child.list)
            }
            val book = requireNotNull(sample) { "样本目录中没有找到音频" }
            val resource = repository.resolve(book, 0)
            var player: ExoPlayer? = null
            var failure: PlaybackException? = null
            val ready = CountDownLatch(1)
            try {
                instrumentation.runOnMainSync {
                    val factory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(resource.headers)
                    player = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(factory)).build().apply {
                        volume = 0f
                        addListener(object : Player.Listener {
                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_READY) ready.countDown()
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                failure = error
                                ready.countDown()
                            }
                        })
                        setMediaItem(MediaItem.fromUri(resource.url))
                        prepare()
                        play()
                    }
                }
                assertTrue("音频准备超时", ready.await(40, TimeUnit.SECONDS))
                failure?.let { throw AssertionError("音频准备失败：${it.errorCodeName}") }
                delay(2500)
                instrumentation.runOnMainSync {
                    assertTrue("音频未实际推进", requireNotNull(player).currentPosition > 500L)
                }
                Log.i("AliyunOpenTest", "JAR 授权、自动刷新、目录、音频直链及静音播放全部成功")
            } finally {
                instrumentation.runOnMainSync { player?.release() }
            }
        } finally {
            // 只临时选择待测网盘和根目录，验证后恢复用户原来的书源设置。
            savedConfig.forEach { (key, value) -> SourceHost.putString("aliyun_open.$key", value) }
        }
    }
}
