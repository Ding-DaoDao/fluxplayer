package com.fluxplayer.app.core.tingshu

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoredCoverFilesTest {
    private fun name(letter: Char) = letter.toString().repeat(64) + ".img"

    @Test
    fun repeatedRestoresRespectCumulativeLimitAndKeepNewestImport() = withDirectory { directory ->
        RestoredCoverFiles.restore(directory, mapOf(name('a') to ByteArray(8)), 12)
        RestoredCoverFiles.restore(directory, mapOf(name('b') to ByteArray(8)), 12)
        assertFalse(directory.resolve(name('a')).exists())
        assertTrue(directory.resolve(name('b')).exists())
        assertEquals(8L, RestoredCoverFiles.size(directory))
    }

    @Test
    fun clearingRemovesRestoredImagesAndTheirReportedUsage() = withDirectory { directory ->
        RestoredCoverFiles.restore(directory, mapOf(name('a') to byteArrayOf(1, 2)), 12)
        val interrupted = directory.resolve("cover-interrupted.tmp").apply { writeBytes(ByteArray(4)) }
        RestoredCoverFiles.clear(directory)
        assertEquals(0L, RestoredCoverFiles.size(directory))
        assertFalse(directory.resolve(name('a')).exists())
        assertFalse(interrupted.exists())
    }

    @Test
    fun oversizedImportIsRejectedBeforeReplacingExistingImage() = withDirectory { directory ->
        val original = byteArrayOf(1, 2)
        RestoredCoverFiles.restore(directory, mapOf(name('a') to original), 12)
        try {
            RestoredCoverFiles.restore(directory, mapOf(name('a') to ByteArray(13)), 12)
            throw AssertionError("超限恢复应被拒绝")
        } catch (_: IllegalArgumentException) {
            assertArrayEquals(original, directory.resolve(name('a')).readBytes())
        }
    }

    private fun withDirectory(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("restored-cover-test").toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
