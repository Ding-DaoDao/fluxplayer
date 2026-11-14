package com.fluxplayer.app.core.data.extractor

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThumbnailCommitTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun failedCommitPreservesPreviousThumbnail() {
        val target = temporaryFolder.newFile("cover.jpg").apply { writeText("previous") }
        assertFalse(commitThumbnail(File(temporaryFolder.root, "missing.tmp"), target))
        assertEquals("previous", target.readText())
    }

    @Test
    fun successfulCommitProducesReadableTarget() {
        val temporary = temporaryFolder.newFile("cover.tmp").apply { writeText("new") }
        val target = File(temporaryFolder.root, "cover.jpg")
        assertTrue(commitThumbnail(temporary, target))
        assertEquals("new", target.readText())
        assertFalse(temporary.exists())
    }

    @Test
    fun failedCommitCleansTemporaryFile() {
        val temporary = temporaryFolder.newFile("cover.tmp").apply { writeText("new") }
        val target = temporaryFolder.newFolder("cover.jpg")
        File(target, "blocked").writeText("keep")
        assertFalse(commitThumbnail(temporary, target))
        assertFalse(temporary.exists())
    }
}
