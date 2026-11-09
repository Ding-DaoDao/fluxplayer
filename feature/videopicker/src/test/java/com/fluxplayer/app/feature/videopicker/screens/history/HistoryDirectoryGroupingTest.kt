package com.fluxplayer.app.feature.videopicker.screens.history

import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.VideoSource
import org.junit.Assert.*
import org.junit.Test

class HistoryDirectoryGroupingTest {
    private fun row(provider: String, account: String, file: String, time: Long, parent: String = "root|根目录") = PlaybackHistory(
        "cloud://$provider/$file?account=$account", file,
        if (provider == "pan115") VideoSource.PAN115 else VideoSource.XUNLEI,
        time, 10, 100, parentPath = parent,
    )
    @Test fun sameRootNameOnDifferentCloudProvidersDoesNotCollapse() {
        assertEquals(2, latestHistoryPerDirectory(listOf(row("pan115", "legacy", "1", 1), row("xunlei", "legacy", "2", 2))).size)
    }
    @Test fun sameFolderIdInDifferentAccountsDoesNotCollapse() {
        assertEquals(2, latestHistoryPerDirectory(listOf(row("xunlei", "a", "1", 1), row("xunlei", "b", "2", 2))).size)
    }
    @Test fun sameAccountFolderKeepsLatestEntry() {
        val old = row("xunlei", "a", "1", 1)
        val latest = row("xunlei", "a", "2", 2)
        assertEquals(listOf(latest), latestHistoryPerDirectory(listOf(old, latest)))
    }
    @Test fun renamedFolderStillHasSameIdentityAndEntriesSortByRecency() {
        val old = row("xunlei", "a", "1", 1, "folder|旧名称")
        val latest = row("xunlei", "a", "2", 3, "folder|新名称")
        val other = row("xunlei", "a", "3", 2, "other|其他目录")
        assertEquals(listOf(latest, other), latestHistoryPerDirectory(listOf(old, other, latest)))
    }
    @Test fun legacyAccountMatchesExplicitLegacyAndMissingParentIsIgnored() {
        val old = row("xunlei", "legacy", "1", 1).copy(uriString = "cloud://xunlei/1")
        val latest = row("xunlei", "legacy", "2", 2)
        assertEquals(listOf(latest), latestHistoryPerDirectory(listOf(old, latest, latest.copy(parentPath = null))))
    }
}
