package com.fluxplayer.app.settings.screens.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageVisualizationTest {
    @Test
    fun positiveTinyCategoryRetainsMinimumVisibleFraction() {
        val fractions = storageSegmentFractions(listOf(1_000_000_000L, 100L, 0L))
        assertEquals(3, fractions.size)
        assertTrue(fractions[1] >= 0.015f)
        assertEquals(0f, fractions[2], 0.0001f)
        assertEquals(1f, fractions.sum(), 0.0001f)
    }

    @Test
    fun displayFractionsKeepZeroCategoriesVisibleAndSumToOne() {
        val raw = storageSegmentFractions(listOf(500L, 0L, 500L))
        val display = storageDisplayFractions(raw, zeroFraction = 0.008f)
        assertEquals(0.008f, display[1], 0.0001f)
        assertEquals(1f, display.sum(), 0.0001f)
    }

    @Test
    fun formatStorageSizeUsesReadableUnits() {
        assertEquals("512 B", formatStorageSize(512L))
        assertEquals("2 KB", formatStorageSize(2048L))
    }
}
