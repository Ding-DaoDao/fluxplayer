package com.fluxplayer.app.core.database.dao

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.database.MediaDatabase
import com.fluxplayer.app.core.database.entities.MediumEntity
import com.fluxplayer.app.core.database.entities.PlaybackHistoryEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThumbnailPathsTest {
    @Test
    fun clearOnlyGeneratedReferencesAndKeepHistoryAndOriginalCovers() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, MediaDatabase::class.java).build()
        try {
            val prefix = "/data/app/files/thumbnails/"
            val paths = listOf(prefix + "generated.jpg", "/storage/books/cover.jpg", "/data/app/files/thumbnails-other/cover.jpg")
            paths.forEachIndexed { index, path ->
                val uri = index.toString()
                database.playbackHistoryDao().upsert(
                    PlaybackHistoryEntity(uri, "Video", "LOCAL", 100, 500, 1000, thumbnailPath = path),
                )
                database.mediumDao().upsert(
                    MediumEntity(
                        uriString = uri,
                        path = "/video$index.mp4",
                        name = "Video",
                        parentPath = "/",
                        modified = 0,
                        size = 1,
                        width = 1,
                        height = 1,
                        duration = 1000,
                        mediaStoreId = index.toLong(),
                        thumbnailPath = path,
                    ),
                )
            }
            database.playbackHistoryDao().clearGeneratedThumbnailPaths(prefix)
            database.mediumDao().clearGeneratedThumbnailPaths(prefix)
            assertNull(database.playbackHistoryDao().getByUri("0")!!.thumbnailPath)
            assertNull(database.mediumDao().get("0")!!.thumbnailPath)
            assertEquals(500L, database.playbackHistoryDao().getByUri("0")!!.playbackPosition)
            for (index in 1..2) {
                assertEquals(paths[index], database.playbackHistoryDao().getByUri(index.toString())!!.thumbnailPath)
                assertEquals(paths[index], database.mediumDao().get(index.toString())!!.thumbnailPath)
            }
        } finally {
            database.close()
        }
    }
}
