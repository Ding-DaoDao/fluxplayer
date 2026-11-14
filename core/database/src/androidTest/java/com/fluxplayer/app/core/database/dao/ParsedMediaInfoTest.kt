package com.fluxplayer.app.core.database.dao

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.database.MediaDatabase
import com.fluxplayer.app.core.database.entities.MediumEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ParsedMediaInfoTest {
    private lateinit var database: MediaDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            MediaDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun parseCompletingAfterDeletionDoesNotReinsertMedium() = runBlocking {
        val dao = database.mediumDao()
        dao.upsert(medium())
        val parsed = dao.getWithInfo("video")!!
        dao.delete(listOf("video"))
        assertFalse(dao.saveParsedInfo(parsed.mediumEntity.uriString, "mp4", null, emptyList(), emptyList()))
        assertNull(dao.get("video"))
    }

    @Test
    fun parseDoesNotOverwriteNewerScanFields() = runBlocking {
        val dao = database.mediumDao()
        dao.upsert(medium())
        val parsed = dao.getWithInfo("video")!!
        dao.upsert(medium().copy(name = "new.mp4", size = 42, thumbnailPath = "new-cover"))
        assertTrue(dao.saveParsedInfo(parsed.mediumEntity.uriString, "mp4", null, emptyList(), emptyList()))
        val saved = dao.get("video")!!
        assertEquals("new.mp4", saved.name)
        assertEquals(42L, saved.size)
        assertEquals("new-cover", saved.thumbnailPath)
        assertEquals("mp4", saved.format)
    }

    private fun medium() = MediumEntity(
        uriString = "video",
        path = "/video.mp4",
        name = "video.mp4",
        parentPath = "/",
        modified = 0,
        size = 1,
        width = 1,
        height = 1,
        duration = 1000,
        mediaStoreId = 1,
    )
}
