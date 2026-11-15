package com.fluxplayer.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.TingshuRepository
import com.github.eprendre.tingshu.sources.OAuthLoginSource
import com.github.eprendre.tingshu.sources.TingShu
import com.github.eprendre.tingshu.sources.WebLoginTokenSource
import dalvik.system.DexClassLoader
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 显式启用时迁移合并包，先验证新包，再替换原有包；账号设置始终保留。 */
@RunWith(AndroidJUnit4::class)
class AliyunCombinedSourceDeviceTest {
    @Test
    fun mergePackagesPreservingBothAccounts(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveAliyunCombined") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = TingshuRepository.get(context)
        val input = File(context.getExternalFilesDir(null), "aliyun-open-test/sources_by_aliyun.jar")
        assertTrue(input.isFile)
        val candidate = File(context.codeCacheDir, "aliyun-combined-validation-${System.nanoTime()}.jar")
        input.copyTo(candidate)
        assertTrue(candidate.setReadOnly())
        try {
            val loader = DexClassLoader(candidate.absolutePath, context.codeCacheDir.absolutePath, null, context.classLoader)
            val sources = loader.loadClass("com.github.eprendre.sources_by_aliyun.SourceEntry").getMethod("getSources").invoke(null) as List<*>
            assertEquals(listOf("aliyun"), sources.map { (it as TingShu).getSourceId() })
            assertTrue(sources.filterIsInstance<TingShu>().first { it.getSourceId() == "aliyun" } is WebLoginTokenSource)
            assertTrue(sources.filterIsInstance<TingShu>().first { it.getSourceId() == "aliyun" } is OAuthLoginSource)
        } finally {
            candidate.delete()
        }

        val keys = context.getSharedPreferences("tingshu_source_config", 0).all.keys.filter {
            it.startsWith("aliyun.") || it.startsWith("aliyun_open.")
        }
        val preferences = context.getSharedPreferences("tingshu_source_config", 0)
        val before = keys.associateWith { preferences.getString(it, null) }
        val separate = repository.packages.value.firstOrNull { it.entry == "sources_by_aliyun_open" }
        try {
            if (separate?.enabled == true) repository.setEnabled(separate.entry, false)
            repository.importJar(Uri.fromFile(input))
        } catch (error: Throwable) {
            if (separate?.enabled == true) repository.setEnabled(separate.entry, true)
            throw error
        }
        assertTrue("合并前后的账号配置应保持一致", before == keys.associateWith { preferences.getString(it, null) })
        if (separate != null) repository.remove(separate.entry)
        val merged = repository.sources.value.filter { it.packageEntry == "sources_by_aliyun" }
        assertEquals(listOf("aliyun"), merged.map { it.id })
        assertEquals(1, repository.sources.value.count { it.id == "aliyun" })
        assertEquals(0, repository.sources.value.count { it.id == "aliyun_open" })
        // 包迁移只比较加密配置原文，不解密或改写任何账号凭证。
    }
}
