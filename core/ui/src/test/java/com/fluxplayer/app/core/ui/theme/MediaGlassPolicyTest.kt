package com.fluxplayer.app.core.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaGlassPolicyTest {
    @Test
    fun unsupportedSystemsNeverUseTransparentGlassAppearance() {
        for (sdk in 23..32) assertFalse(canUseMediaGlass(sdk, true, true, true))
    }

    @Test
    fun missingSourceDisabledSettingAndIndependentPlayerUseOpaqueAppearance() {
        assertFalse(canUseMediaGlass(33, true, true, false))
        assertFalse(canUseMediaGlass(36, true, false, true))
        assertFalse(canUseMediaGlass(36, false, true, true))
    }

    @Test
    fun supportedEnabledControlsWithIndependentSourceUseGlass() {
        assertTrue(canUseMediaGlass(33, true, true, true))
        assertTrue(canUseMediaGlass(36, true, true, true))
    }
}
