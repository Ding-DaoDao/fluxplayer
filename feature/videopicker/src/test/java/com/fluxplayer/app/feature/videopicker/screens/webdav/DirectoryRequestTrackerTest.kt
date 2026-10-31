package com.fluxplayer.app.feature.videopicker.screens.webdav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryRequestTrackerTest {
    @Test
    fun previousServerCannotReplaceSamePathOnNewServer() {
        val tracker = DirectoryRequestTracker()
        val old = tracker.begin("server-a", "/")
        val current = tracker.begin("server-b", "/")
        assertFalse(tracker.isCurrent(old, "server-b", "/"))
        assertTrue(tracker.isCurrent(current, "server-b", "/"))
    }

    @Test
    fun onlyLatestRefreshCanUpdateSameDirectory() {
        val tracker = DirectoryRequestTracker()
        val old = tracker.begin("server", "/movies")
        val current = tracker.begin("server", "/movies")
        assertFalse(tracker.isCurrent(old, "server", "/movies"))
        assertTrue(tracker.isCurrent(current, "server", "/movies"))
    }

    @Test
    fun navigatingAwayAndBackDoesNotReviveOldRequest() {
        val tracker = DirectoryRequestTracker()
        val old = tracker.begin("server", "/")
        tracker.invalidate()
        assertFalse(tracker.isCurrent(old, "server", "/"))
        val current = tracker.begin("server", "/")
        assertFalse(tracker.isCurrent(old, "server", "/"))
        assertFalse(tracker.isCurrent(current, null, "/"))
        assertFalse(tracker.isCurrent(current, "server", "/movies"))
    }
}
