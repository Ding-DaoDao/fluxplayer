package com.fluxplayer.app.feature.tingshu

import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingBookRecreationTest {
    @get:Rule
    val compose = createAndroidComposeRule<JdrDiscoveryPreviewActivity>()

    @Test
    fun confirmationRemainsVisibleAfterActivityRecreationAndDismissesCleanly() = runBlocking {
        val repository = compose.activity.model.repository
        val file = File(compose.activity.cacheDir, "pending-recreation.jdr")
        val manifest = """{"id":"pending-recreation","name":"测试","version":"1","sources":[
          {"id":"pending-recreation","name":"测试","script":"source.js","capabilities":["browse","chapters"]}]}"""
        val script = """
            registerSource({id:'pending-recreation',
              browse(p){return {items:[{id:'book'+p.page,name:'重建测试书',type:'book'}],nextPage:p.page===1?2:null};},
              chapters(){return [{chapter_id:'chapter',title:'第一章'}];}
            });
        """.trimIndent()
        try {
            ZipOutputStream(file.outputStream()).use { output ->
                mapOf("manifest.json" to manifest, "source.js" to script).forEach { (name, value) ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(value.toByteArray())
                    output.closeEntry()
                }
            }
            repository.importSource(Uri.fromFile(file))
            val source = repository.sources.value.single { it.id == "jdr:pending-recreation" }
            compose.runOnIdle { compose.activity.model.open(source) }
            compose.waitUntil(10_000) { compose.activity.model.state.value.books.isNotEmpty() }
            compose.runOnIdle {
                val model = compose.activity.model
                model.resolvePending(model.state.value.books.first())
            }
            compose.onNodeWithText("取消").assertExists()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("取消").assertExists().performClick()
            compose.runOnIdle {
                assertNull(compose.activity.model.state.value.pendingBook)
                assertNull(compose.activity.model.state.value.pendingBookUrl)
            }
        } finally {
            repository.remove("jdr:pending-recreation")
            file.delete()
        }
    }
}
