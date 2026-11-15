package com.fluxplayer.app.feature.tingshu

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fluxplayer.app.core.tingshu.SourceHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceWebLoginDraftTest {
    @Test
    fun loginRoundTripKeepsEditedDirectory() = runBlocking {
        WebLoginTestSupport.importQuark()
        val context = WebLoginTestSupport.context()
        val repository = WebLoginTestSupport.repository()
        val source = repository.sources.value.single { it.packageEntry == WebLoginTestSupport.QUARK_ENTRY }
        val original = SourceHost.getString("${source.id}.rootDir", null)
        val model = TingshuViewModel(context.applicationContext as Application)
        val instrumentation = WebLoginTestSupport.instrumentation()
        try {
            instrumentation.runOnMainSync { model.configure(source) }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            instrumentation.runOnMainSync { model.startWebLogin(source, mapOf("rootDir" to "草稿/测试目录")) }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            assertNotNull(model.state.value.pendingLogin)
            instrumentation.runOnMainSync {
                model.consumePendingLogin()
                model.reloadConfigAfterLogin()
            }
            withTimeout(10_000) { while (model.state.value.loading) delay(20) }
            assertEquals("草稿/测试目录", SourceHost.getString("${source.id}.rootDir", null))
        } finally {
            repository.saveConfig(source.id, mapOf("rootDir" to original.orEmpty()))
            WebLoginTestSupport.removeQuark()
        }
    }
}
