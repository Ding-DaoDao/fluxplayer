package com.fluxplayer.app.core.ui.navbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NavGlassConfigTest {
    private val defaults = NavGlassConfig(true, 20f, 30f, 0.5f, true)

    @Test
    fun disablingDistortionAlsoDisablesPressedIndicatorRefraction() {
        val disabled = defaults.copy(distortionDp = 0f, dispersion = false)
        assertEquals(0f, disabled.indicatorHeightDp(1f), 0.001f)
        assertEquals(0f, disabled.indicatorAmountDp(1f), 0.001f)
        assertFalse(disabled.dispersion)
    }

    @Test
    fun defaultAndPartialStrengthRespectInteractionProgress() {
        assertEquals(10f, defaults.indicatorHeightDp(1f), 0.001f)
        assertEquals(14f, defaults.indicatorAmountDp(1f), 0.001f)
        assertEquals(5f, defaults.copy(distortionDp = 15f).indicatorHeightDp(1f), 0.001f)
        assertEquals(7f, defaults.indicatorAmountDp(0.5f), 0.001f)
    }

    @Test
    fun releasedOrOutOfRangeInteractionRemainsBounded() {
        assertEquals(0f, defaults.indicatorHeightDp(-1f), 0.001f)
        assertEquals(14f, defaults.copy(distortionDp = 100f).indicatorAmountDp(2f), 0.001f)
    }
}
