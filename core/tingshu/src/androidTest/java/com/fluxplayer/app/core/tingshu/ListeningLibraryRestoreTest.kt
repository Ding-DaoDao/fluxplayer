package com.fluxplayer.app.core.tingshu

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.common.ListeningHistoryReset
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningLibraryRestoreTest {
    private val key = "a".repeat(64)

    @Test
    fun malformedFieldsAreRejectedBeforeExistingBooksAreOverwritten() = runBlocking {
        val context = isolatedContext()
        val repository = repository(context)
        repository.restoreLibrary(backup().toString())
        val before = repository.exportLibrary()
        val invalid = listOf<(JSONObject) -> Unit>(
            { it.getJSONObject("books").getJSONObject(key).remove("coverUrl") },
            { it.getJSONObject("books").getJSONObject(key).getJSONArray("episodes").getJSONObject(0).remove("url") },
            { it.getJSONObject("library").put("playedAt.$key", "broken") },
            { it.getJSONObject("library").put("recentBooks", "not-an-array") },
            { it.getJSONObject("playback").put("speed", "broken") },
            { it.getJSONObject("playback").put("$key.intro", JSONObject()) },
        )
        invalid.forEach { corrupt ->
            val data = backup().also(corrupt)
            assertRejected { repository.restoreLibrary(data.toString()) }
            assertEquals(before, repository.exportLibrary())
        }
    }

    @Test
    fun restoredHistoryIsVisibleWhileOldSessionsStillCannotOverwriteItsProgress() = runBlocking {
        val context = isolatedContext()
        val repository = repository(context)
        repository.clearHistory(now = 100)
        val revision = ListeningHistoryReset.revision.value
        repository.restoreLibrary(backup().toString())
        val history = context.getSharedPreferences("listening_home", Context.MODE_PRIVATE)
        val visibility = ListeningHistoryVisibility(
            clearedAt = history.getLong("historyClearedAt", -1),
            restoredAt = mapOf(key to history.getLong("restored.$key", -1)),
        )
        assertTrue(visibility.contains(key, repository.lastPlayedAt(key)))
        assertTrue(ListeningHistoryReset.revision.value > revision)
        repository.saveProgress(key, ListeningProgress("chapter", 999, 1000), playedAt = 50)
        assertEquals(20L, repository.progress(key).position)
        assertFalse(ListeningHistoryReset.accepts(50, ListeningHistoryReset.cutoff(context, key)))
        assertFalse(visibility.remove(key, System.currentTimeMillis()).contains(key, 10))
    }

    @Test
    fun preferenceCommitFailureRollsBackBookLibraryAndPlayback() = runBlocking {
        val fail = AtomicBoolean(false)
        val context = isolatedContext(fail)
        val repository = repository(context)
        repository.restoreLibrary(backup().toString())
        val before = repository.exportLibrary()
        val updated = backup().apply {
            getJSONObject("books").getJSONObject(key).put("title", "不应留下的新书名")
            getJSONObject("library").put("playedAt.$key", 30)
            getJSONObject("playback").put("speed", 2.0)
        }
        fail.set(true)
        assertRejected { repository.restoreLibrary(updated.toString()) }
        assertEquals(before, repository.exportLibrary())
        assertEquals("原书名", repository.recentBooks.value.single().title)
    }

    private fun backup(): JSONObject {
        val book = JSONObject().put("sourceId", "test").put("url", "book").put("title", "原书名").put("coverUrl", "").put("intro", "")
            .put("episodes", JSONArray().put(JSONObject().put("title", "一").put("url", "chapter")))
        val library = JSONObject().put("recentBooks", JSONArray(listOf(key)).toString()).put("playedAt.$key", 10)
            .put("progress.$key", JSONObject().put("url", "chapter").put("position", 20).put("duration", 1000).toString())
        return JSONObject().put("version", 1).put("books", JSONObject().put(key, book)).put("library", library).put("playback", JSONObject().put("speed", 1.25))
    }

    private fun isolatedContext(failPlaybackCommit: AtomicBoolean = AtomicBoolean(false)): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val directory = File(base.cacheDir, "library-restore-$id").apply { mkdirs() }
        return object : ContextWrapper(base) {
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
                val preferences = base.getSharedPreferences("$id-$name", mode)
                if (name != "tingshu_playback") return preferences
                return object : SharedPreferences by preferences {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = preferences.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun commit(): Boolean {
                                val committed = editor.commit()
                                return if (failPlaybackCommit.compareAndSet(true, false)) false else committed
                            }
                        }
                    }
                }
            }
        }
    }

    private fun repository(context: Context): TingshuRepository = TingshuRepository::class.java.getDeclaredConstructor(Context::class.java)
        .apply { isAccessible = true }.newInstance(context)

    private suspend fun assertRejected(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            return
        }
        throw AssertionError("损坏备份或提交失败必须阻止恢复")
    }
}
