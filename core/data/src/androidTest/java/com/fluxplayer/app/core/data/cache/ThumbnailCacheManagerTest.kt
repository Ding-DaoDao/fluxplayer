package com.fluxplayer.app.core.data.cache

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.data.extractor.ThumbnailExtractor
import com.fluxplayer.app.core.database.MediaDatabase
import com.fluxplayer.app.core.database.entities.PlaybackHistoryEntity
import com.fluxplayer.app.core.media.sync.MediaInfoSynchronizer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailCacheManagerTest {
    @Test
    fun clearRemovesGeneratedScreenshotAndReferenceButPreservesBookCover() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(base.cacheDir, "thumbnail-test-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = directory
        }
        val database = Room.inMemoryDatabaseBuilder(context, MediaDatabase::class.java).build()
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            val access = ThumbnailCacheAccess()
            val extractor = ThumbnailExtractor(context, access)
            val screenshot = checkNotNull(extractor.saveDirect("video", bitmap))
            val original = File(directory, "books/cover.jpg").apply {
                parentFile!!.mkdirs()
                writeText("original")
            }
            val history = database.playbackHistoryDao()
            history.upsert(PlaybackHistoryEntity("video", "Video", "LOCAL", 100, 500, 1000, thumbnailPath = screenshot))
            history.upsert(PlaybackHistoryEntity("book", "Book", "LOCAL", 100, 200, 1000, thumbnailPath = original.absolutePath))
            var imageCacheCleared = false
            val clearStarted = CompletableDeferred<Unit>()
            val finishClear = CompletableDeferred<Unit>()
            val synchronizer = object : MediaInfoSynchronizer {
                override fun sync(uri: Uri) = Unit
                override suspend fun clearThumbnailsCache() {
                    clearStarted.complete(Unit)
                    finishClear.await()
                    imageCacheCleared = true
                }
            }
            val clear = launch { ThumbnailCacheManager(extractor, synchronizer, database, access).clear() }
            clearStarted.await()
            clear.cancel()
            finishClear.complete(Unit)
            clear.join()
            assertFalse(File(screenshot).exists())
            assertNull(history.getByUri("video")!!.thumbnailPath)
            assertEquals(500L, history.getByUri("video")!!.playbackPosition)
            assertTrue(original.exists())
            assertEquals(original.absolutePath, history.getByUri("book")!!.thumbnailPath)
            assertTrue(imageCacheCleared)
            assertEquals(2, history.getAll().size)
        } finally {
            bitmap.recycle()
            database.close()
            directory.deleteRecursively()
        }
    }
}
