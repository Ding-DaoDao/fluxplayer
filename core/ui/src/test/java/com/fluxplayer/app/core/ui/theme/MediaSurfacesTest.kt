package com.fluxplayer.app.core.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.fluxplayer.app.core.model.ThemePaletteStyle
import com.materialkolor.hct.Hct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSurfacesTest {
    private val seeds = listOf(0xFF0057FF, 0xFFFFD600, 0xFF00A86B, 0xFFD02020, 0xFFAAAAAA, 0xFF000000, 0xFFFFFFFF)

    @Test
    fun lightCardsHaveNeutralSurfacesUnlessTintIsSelected() {
        val vivid = mediaCustomColorScheme(0xFFFFD600.toInt(), ThemePaletteStyle.VIBRANT)
        val tinted = mediaCustomColorScheme(0xFFFFD600.toInt(), ThemePaletteStyle.CONTENT)
        assertTrue(vivid.mediaCard.luminance() > vivid.mediaPage.luminance())
        assertEquals(vivid.mediaPage, vivid.mediaBlock)
        assertTrue(vivid.mediaInset.luminance() < vivid.mediaBlock.luminance())
        assertTrue(chroma(vivid.mediaPage) < 4.0)
        assertTrue(chroma(tinted.mediaPage) > chroma(vivid.mediaPage) + 3.0)
    }

    @Test
    fun darkAndPureBlackPreserveDistinctLevelsForEveryStyle() {
        ThemePaletteStyle.entries.forEach { style ->
            val dark = mediaCustomColorScheme(0xFFD02020.toInt(), style, dark = true)
            val black = mediaCustomColorScheme(0xFFD02020.toInt(), style, dark = true, pureBlack = true)
            assertEquals(Color.Black, black.mediaPage)
            assertEquals(dark.primary, black.primary)
            assertEquals(dark.mediaCard, black.mediaCard)
            for (scheme in listOf(dark, black)) {
                assertTrue(scheme.mediaPage.luminance() < scheme.mediaCard.luminance())
                assertTrue(scheme.mediaCard.luminance() < scheme.mediaBlock.luminance())
                assertTrue(scheme.mediaBlock.luminance() < scheme.mediaInset.luminance())
                assertEquals(scheme.mediaBlock, scheme.mediaFloating)
            }
        }
    }

    @Test
    fun sheetsUseAnElevatedPageAndKeepAccentRoles() {
        val light = mediaCustomColorScheme(0xFFD02020.toInt(), ThemePaletteStyle.TONAL_SPOT)
        val black = mediaCustomColorScheme(0xFFD02020.toInt(), ThemePaletteStyle.TONAL_SPOT, dark = true, pureBlack = true)
        val sheet = black.raisedMediaSheet(dark = true)
        assertEquals(light, light.raisedMediaSheet(dark = false))
        assertEquals(black.mediaCard, sheet.mediaPage)
        assertEquals(black.mediaBlock, sheet.mediaCard)
        assertEquals(black.primary, sheet.primary)
    }

    @Test
    fun seededButtonsAndTextStayReadableAcrossLightAndDark() {
        for (seed in seeds) {
            for (style in ThemePaletteStyle.entries) {
                for (dark in listOf(false, true)) {
                    val scheme = mediaCustomColorScheme(seed.toInt(), style, dark)
                    val name = "${seed.toString(16)} / $style / $dark"
                    assertTrue("$name 主按钮", contrast(scheme.primary, scheme.onPrimary) >= 4.5)
                    assertTrue("$name 选中项", contrast(scheme.primaryContainer, scheme.onPrimaryContainer) >= 4.5)
                    assertTrue("$name 卡片正文", contrast(scheme.mediaCard, scheme.onSurface) >= 4.5)
                    assertTrue("$name 浮层辅助文字", contrast(scheme.mediaFloating, scheme.onSurfaceVariant) >= 4.5)
                }
            }
        }
    }

    private fun chroma(color: Color): Double = Hct.fromInt(color.toArgb()).chroma

    private fun contrast(a: Color, b: Color): Double {
        val first = a.luminance().toDouble()
        val second = b.luminance().toDouble()
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }
}
