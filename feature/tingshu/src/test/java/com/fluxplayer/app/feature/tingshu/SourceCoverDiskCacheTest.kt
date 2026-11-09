package com.fluxplayer.app.feature.tingshu

import coil3.disk.DiskCache
import coil3.disk.directory
import java.io.File
import okio.buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SourceCoverDiskCacheTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private val caches = mutableListOf<DiskCache>()

    private fun cache(directory: File = temporary.newFolder()): DiskCache = DiskCache.Builder()
        .directory(directory).maxSizeBytes(1024 * 1024).build().also { caches.add(it) }

    @After
    fun close() {
        caches.forEach { it.shutdown() }
    }

    @Test
    fun savedBookKeyRemainsReadableAfterOriginalSourceFileDisappears() {
        val cache = cache()
        val bytes = byteArrayOf(1, 2, 3, 4)
        val file = temporary.newFile().apply { writeBytes(bytes) }
        SourceCoverDiskCache.cacheFile(cache, "account-a:book-1", file, true)?.close()
        file.delete()
        val snapshot = cache.openSnapshot("account-a:book-1")
        assertNotNull(snapshot)
        snapshot!!.use { assertArrayEquals(bytes, cache.fileSystem.source(it.data).buffer().use { source -> source.readByteArray() }) }
    }

    @Test
    fun persistsAcrossCacheRecreation() {
        val directory = temporary.newFolder()
        val first = cache(directory)
        val bytes = byteArrayOf(5, 6, 7)
        val file = temporary.newFile().apply { writeBytes(bytes) }
        SourceCoverDiskCache.cacheFile(first, "book", file, true)?.close()
        first.shutdown()
        caches.remove(first)
        val second = cache(directory)
        second.openSnapshot("book")!!.use {
            assertArrayEquals(bytes, second.fileSystem.source(it.data).buffer().use { source -> source.readByteArray() })
        }
    }

    @Test
    fun readOnlyPolicyDoesNotCreateCacheEntry() {
        val cache = cache()
        val file = temporary.newFile().apply { writeBytes(byteArrayOf(1)) }
        assertNull(SourceCoverDiskCache.cacheFile(cache, "book", file, false))
        assertNull(cache.openSnapshot("book"))
    }

    @Test
    fun refreshedLocalFileReplacesOldBytesUnderSameBookKey() {
        val cache = cache()
        val file = temporary.newFile().apply { writeBytes(byteArrayOf(1)) }
        SourceCoverDiskCache.cacheFile(cache, "book", file, true)?.close()
        val updated = byteArrayOf(9, 8, 7)
        file.writeBytes(updated)
        SourceCoverDiskCache.cacheFile(cache, "book", file, true)!!.use {
            assertArrayEquals(updated, cache.fileSystem.source(it.data).buffer().use { source -> source.readByteArray() })
        }
    }

    @Test
    fun differentAccountsDoNotShareBookBytes() {
        val cache = cache()
        val file = temporary.newFile().apply { writeBytes(byteArrayOf(1)) }
        SourceCoverDiskCache.cacheFile(cache, "account-a:book", file, true)?.close()
        assertNull(cache.openSnapshot("account-b:book"))
    }

    @Test
    fun missingOrEmptyFilesDoNotCreateBrokenEntries() {
        val cache = cache()
        assertNull(SourceCoverDiskCache.cacheFile(cache, "missing", File(temporary.root, "missing"), true))
        assertNull(SourceCoverDiskCache.cacheFile(cache, "empty", temporary.newFile(), true))
        assertNull(cache.openSnapshot("missing"))
        assertNull(cache.openSnapshot("empty"))
    }

    @Test
    fun cacheClearRemovesSavedLocalCover() {
        val cache = cache()
        val file = temporary.newFile().apply { writeBytes(byteArrayOf(1)) }
        SourceCoverDiskCache.cacheFile(cache, "book", file, true)?.close()
        cache.clear()
        assertNull(cache.openSnapshot("book"))
    }
}
