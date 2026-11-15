package com.fluxplayer.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.TingshuRepository
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 显式启用后用现有包验证重复下载命名，重新导入仍替换同一个包并保留配置。 */
@RunWith(AndroidJUnit4::class)
class JarDownloadFilenameDeviceTest {
    @Test
    fun importsNumberedDownloadAsTheSamePackage(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveJarFilename") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = TingshuRepository.get(context)
        val original = File(context.getExternalFilesDir(null), "aliyun-open-test/sources_by_aliyun.jar")
        assertTrue(original.isFile)
        val prefs = context.getSharedPreferences("tingshu_source_config", 0)
        val before = prefs.all.filterKeys { it.startsWith("aliyun.") || it.startsWith("aliyun_open.") }
        for (name in listOf("sources_by_aliyun(1).jar", "sources_by_aliyun (2).JAR", "sources_by_aliyun（3）.jar")) {
            val file = File(context.cacheDir, name)
            original.copyTo(file, overwrite = true)
            try {
                repository.importJar(Uri.fromFile(file))
                assertEquals(1, repository.packages.value.count { it.entry == "sources_by_aliyun" })
                assertEquals(listOf("aliyun"), repository.sources.value.filter { it.packageEntry == "sources_by_aliyun" }.map { it.id })
                assertTrue("配置应原样保留", before == prefs.all.filterKeys { it.startsWith("aliyun.") || it.startsWith("aliyun_open.") })
            } finally {
                file.delete()
            }
        }
        val bundle = File(context.cacheDir, "numbered-source-bundle.zip")
        try {
            ZipOutputStream(bundle.outputStream()).use { output ->
                output.putNextEntry(ZipEntry("书源/sources_by_aliyun (4).JAR"))
                original.inputStream().use { it.copyTo(output) }
                output.closeEntry()
            }
            repository.importSource(Uri.fromFile(bundle))
            assertEquals(1, repository.packages.value.count { it.entry == "sources_by_aliyun" })
            ZipOutputStream(bundle.outputStream()).use { output ->
                for (name in listOf("sources_by_aliyun.jar", "sources_by_aliyun(1).jar")) {
                    output.putNextEntry(ZipEntry(name))
                    original.inputStream().use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
            val duplicate = runCatching { repository.importSource(Uri.fromFile(bundle)) }.exceptionOrNull()
            assertTrue("相同包的两个下载副本应明确提示重复", duplicate?.message?.contains("重复") == true)
            assertEquals(1, repository.packages.value.count { it.entry == "sources_by_aliyun" })
            assertTrue("失败的集合包导入不能改变配置", before == prefs.all.filterKeys { it.startsWith("aliyun.") || it.startsWith("aliyun_open.") })
        } finally {
            bundle.delete()
        }
    }
}
