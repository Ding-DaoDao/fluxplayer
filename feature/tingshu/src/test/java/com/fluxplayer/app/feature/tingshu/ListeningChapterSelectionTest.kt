package com.fluxplayer.app.feature.tingshu

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningChapterSelectionTest {
    @Test
    fun insertedChapterDoesNotChangeRequestedIdentity() {
        assertEquals(2, listeningChapterIndex(listOf("x", "a", "b", "c"), 1, "b"))
    }

    @Test
    fun deletedEarlierChapterDoesNotReuseOldIndex() {
        assertEquals(0, listeningChapterIndex(listOf("b", "c"), 1, "b"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun removedTargetDoesNotFallBackToAnotherChapter() {
        listeningChapterIndex(listOf("a", "c"), 1, "b")
    }

    @Test
    fun olderCallersWithoutIdentityStillUseValidatedIndex() {
        assertEquals(1, listeningChapterIndex(listOf("a", "b"), 1, null))
    }

    @Test(expected = IllegalArgumentException::class)
    fun olderCallersCannotSelectOutOfRange() {
        listeningChapterIndex(listOf("a"), 4, null)
    }
}
