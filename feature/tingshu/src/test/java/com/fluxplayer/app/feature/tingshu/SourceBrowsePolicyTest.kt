package com.fluxplayer.app.feature.tingshu

import com.fluxplayer.app.core.tingshu.ListeningSource
import com.github.eprendre.tingshu.utils.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceBrowsePolicyTest {
    private fun source(vararg capabilities: String) = ListeningSource("jdr:test", "测试", "", "jdr:test", capabilities.toSet())

    @Test
    fun navigationSnapshotKeepsContentsButClearsRequestsAndDialogs() {
        val book = Book("", "book", "书籍", "", "")
        val original = SourceBrowseState(
            books = listOf(book), title = "目录", loading = true, loadingMore = true,
            refreshing = true, resolvingBook = true, pendingBook = book, pendingBookUrl = "book",
            error = "旧错误", pendingLogin = PendingLogin("source", "源", "https://example.com", ""),
        )
        val restored = original.forNavigation()
        assertEquals(original.books, restored.books)
        assertEquals("目录", restored.title)
        assertEquals(false, restored.loading || restored.loadingMore || restored.refreshing || restored.resolvingBook)
        assertNull(restored.pendingBook)
        assertNull(restored.pendingBookUrl)
        assertNull(restored.pendingLogin)
        assertNull(restored.error)
    }

    @Test
    fun ordinaryBrowsePreservesStrictDirectoryContract() {
        val source = source("browse")
        assertNull(source.sortedDirectory(BookSortMode.NAME_ASC, null))
        assertEquals("category:1", source.sortedDirectory(BookSortMode.NAME_ASC, "category:1"))
    }

    @Test
    fun explicitProtocolCarriesSortAcrossDirectoriesAndRemovesPreviousSort() {
        val source = source("browse", "browse-sort")
        assertEquals("sort:name:asc~child", source.sortedDirectory(BookSortMode.NAME_ASC, "child"))
        assertEquals("sort:size:desc~child", source.sortedDirectory(BookSortMode.LARGEST, "sort:name:asc~child"))
        assertEquals("child", source.sortedDirectory(BookSortMode.DEFAULT, "sort:size:desc~child"))
        assertNull(source.sortedDirectory(BookSortMode.DEFAULT, null))
    }

    @Test
    fun sortingPreservesSeparatorsInsideRealDirectoryIds() {
        val source = source("browse", "browse-sort")
        assertEquals("sort:name:asc~folder~child", source.sortedDirectory(BookSortMode.NAME_ASC, "folder~child"))
        assertEquals("folder~child", source.sortedDirectory(BookSortMode.DEFAULT, "sort:name:asc~folder~child"))
        assertEquals("sort:size:desc~folder~child", source.sortedDirectory(BookSortMode.LARGEST, "sort:name:asc~folder~child"))
        assertEquals("sort:custom~child", source.sortedDirectory(BookSortMode.DEFAULT, "sort:custom~child"))
    }

    @Test
    fun missingChapterDoesNotReuseOldChapterPosition() {
        assertEquals(0L, resumePosition(-1, 123_000))
        assertEquals(123_000L, resumePosition(0, 123_000))
        assertEquals(123_000L, resumePosition(4, 123_000))
    }

    @Test
    fun numericSortHandlesScientificNotationMissingValuesAndStableTies() {
        fun book(id: String, extras: String) = Book("", id, id, "", "").apply { jdrExtras = extras }
        val books = listOf(
            book("first", """{"sortTime":1700000000000,"sortSize":4}"""),
            book("second", """{"sortTime":1.7e12,"sortSize":2}"""),
            book("missing", "{}"),
            book("bad", "invalid"),
        )
        assertEquals(listOf("first", "second", "missing", "bad"), books.sortedForDisplay(BookSortMode.NEWEST).map { it.bookUrl })
        assertEquals(listOf("missing", "bad", "second", "first"), books.sortedForDisplay(BookSortMode.SMALLEST).map { it.bookUrl })
        assertEquals(books, books.sortedForDisplay(BookSortMode.DEFAULT))
    }
}
