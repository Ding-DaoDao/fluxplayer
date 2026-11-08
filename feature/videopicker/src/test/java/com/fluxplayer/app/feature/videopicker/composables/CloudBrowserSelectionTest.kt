package com.fluxplayer.app.feature.videopicker.composables

import com.fluxplayer.app.core.model.WebDavResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudBrowserSelectionTest {
    private val folder = WebDavResource("影视", "/影视", true)
    private val video = WebDavResource("第一集.mp4", "/影视/第一集.mp4", false)

    @Test
    fun lastUncheckedItemAutomaticallyExitsSelectionMode() {
        val state = CloudBrowserSelection(null)
        state.toggle(folder)
        assertTrue(state.active)
        assertEquals(1, state.count)
        state.toggle(folder)
        assertEquals(0, state.count)
        assertFalse(state.active)
    }

    @Test
    fun selectAllAndClearUseCurrentDirectoryItems() {
        val state = CloudBrowserSelection(null)
        val items = listOf(folder, video)
        state.toggle(folder)
        state.toggleAll(items)
        assertTrue(state.allSelected(items))
        assertTrue(state.contains(video))
        state.toggleAll(items)
        assertEquals(0, state.count)
        assertFalse(state.active)
        state.toggleAll(emptyList())
        assertFalse(state.allSelected(emptyList()))
        assertFalse(state.active)
        state.clear()
        assertFalse(state.active)
    }

    @Test
    fun uncheckingOneOfSeveralItemsKeepsSelectionMode() {
        val state = CloudBrowserSelection(null)
        state.toggle(folder)
        state.toggle(video)
        state.toggle(folder)
        assertEquals(1, state.count)
        assertTrue(state.active)
        assertTrue(state.contains(video))
        state.clear()
        assertFalse(state.active)
    }
}
