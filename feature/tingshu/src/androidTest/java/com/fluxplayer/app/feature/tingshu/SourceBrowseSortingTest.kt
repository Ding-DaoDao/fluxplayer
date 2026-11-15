package com.fluxplayer.app.feature.tingshu

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.tingshu.TingshuRepository
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceBrowseSortingTest {
    @Test
    fun sortingDuringPaginationFinishesLoadingAndKeepsChildDirectorySort() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = TingshuRepository.get(context)
        val entry = "jdr:browse-sort-test"
        val file = File(context.cacheDir, "browse-sort-test.jdr")
        val manifest = """{"id":"browse-sort-test","name":"测试","version":"1","sources":[
          {"id":"browse-sort-test","name":"测试","script":"source.js","capabilities":["browse","browse-sort","search","chapters"]}]}"""
        val script = """
            registerSource({id:'browse-sort-test',
            search: async function(p) {return {items:[{id:'search-book',bookTitle:'搜索书'}],totalPages:1};},
            chapters: async function() {return [{chapter_id:'chapter',title:'第一章'}];},
            browse: async function(p) {
              var directory = String(p.directoryId || 'root');
              return {items:[{id:directory+'-'+p.page,name:directory,type:'book'}],nextPage:p.page===1?2:null};
            }});
        """.trimIndent()
        val preferences = context.getSharedPreferences("tingshu_source_list", 0)
        val oldViewPreference = preferences.getString("view_mode", null)
        try {
            preferences.edit().remove("sort_mode.jdr:browse-sort-test").commit()
            ZipOutputStream(file.outputStream()).use { output ->
                mapOf("manifest.json" to manifest, "source.js" to script).forEach { (name, value) ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(value.toByteArray())
                    output.closeEntry()
                }
            }
            repository.importSource(Uri.fromFile(file))
            val model = TingshuViewModel(context.applicationContext as Application)
            val source = repository.sources.value.single { it.packageEntry == entry }
            instrumentation.runOnMainSync { model.open(source) }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            val root = model.state.value.directoryId.orEmpty()
            instrumentation.runOnMainSync {
                model.nextPage()
                model.setSortMode(BookSortMode.NAME_ASC)
            }
            withTimeout(10_000) { while (model.state.value.loading || model.state.value.refreshing) delay(20) }
            assertFalse(model.state.value.loadingMore)
            assertNull(model.state.value.error)
            assertEquals("sort:name:asc~$root", model.state.value.directoryId)
            instrumentation.runOnMainSync { model.browseDirectory("child", "子目录") }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            assertEquals("sort:name:asc~child", model.state.value.directoryId)
            instrumentation.runOnMainSync { model.nextPage() }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            assertEquals(2, model.state.value.books.size)
            assertEquals("sort:name:asc~child", model.state.value.directoryId)
            val oldView = model.state.value.viewMode
            instrumentation.runOnMainSync {
                model.refresh()
                model.search("测试")
            }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            instrumentation.runOnMainSync {
                model.toggleViewMode()
                model.back()
            }
            assertFalse(model.state.value.refreshing)
            assertFalse(model.state.value.loadingMore)
            assertEquals(if (oldView == BookViewMode.GRID) BookViewMode.LIST else BookViewMode.GRID, model.state.value.viewMode)
            instrumentation.runOnMainSync { model.resolvePending(model.state.value.books.first()) }
            withTimeout(10_000) { while (model.state.value.resolvingBook) delay(20) }
            assertEquals(model.state.value.books.first().bookUrl, model.state.value.pendingBook?.bookUrl)
            instrumentation.runOnMainSync { model.consumePendingDetail() }
            assertNull(model.state.value.pendingBook)
            assertNull(model.state.value.pendingBookUrl)
        } finally {
            repository.remove(entry)
            preferences.edit().remove("sort_mode.jdr:browse-sort-test").putString("view_mode", oldViewPreference).commit()
            file.delete()
        }
    }
}
