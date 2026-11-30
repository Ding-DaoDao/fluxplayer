package com.fluxplayer.app.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.fluxplayer.app.core.model.ThemePaletteStyle
import com.materialkolor.hct.Hct

val ColorScheme.mediaPage: Color get() = surfaceContainer
val ColorScheme.mediaCard: Color get() = surfaceBright
val ColorScheme.mediaBlock: Color get() = surfaceContainerHigh
val ColorScheme.mediaInset: Color get() = surfaceContainerHighest
val ColorScheme.mediaFloating: Color get() = if (surface.luminance() < 0.5f) mediaBlock else mediaCard
val ColorScheme.mediaFloatingContent: Color
    get() = if (surface.luminance() < 0.5f) mediaInset else mediaBlock

/** 页面、卡片和控件主要用明度区分；仅「底色染色」主动让背景带上种子色。 */
internal fun ColorScheme.withMediaSurfaces(
    seed: Color,
    style: ThemePaletteStyle,
    dark: Boolean,
    pureBlack: Boolean,
    useSeedAccent: Boolean = true,
): ColorScheme {
    val source = Hct.fromInt(seed.toArgb())
    val tintChroma = when (style) {
        ThemePaletteStyle.CONTENT -> (source.chroma / 6.0).coerceAtMost(10.0)
        ThemePaletteStyle.MONOCHROME -> 0.0
        else -> source.chroma.coerceAtMost(2.0)
    }
    fun tone(value: Double): Color = Color(Hct.from(source.hue, tintChroma, value).toInt())

    val page = when {
        !dark -> tone(94.0)
        pureBlack -> Color.Black
        else -> tone(6.0)
    }
    val card = tone(if (dark) 15.0 else 98.0)
    val block = tone(if (dark) 21.0 else 94.0)
    val inset = tone(if (dark) 27.0 else 88.0)
    val accent = if (useSeedAccent && (style == ThemePaletteStyle.VIBRANT || style == ThemePaletteStyle.CONTENT)) {
        val accentTone = if (dark) (source.tone + 3).coerceIn(65.0, 76.0) else source.tone.coerceIn(36.0, 47.0)
        Color(source.withTone(accentTone).toInt())
    } else {
        primary
    }
    val accentSpec = Hct.fromInt(accent.toArgb())
    fun accentTone(value: Double): Color = Color(Hct.from(accentSpec.hue, accentSpec.chroma.coerceAtMost(42.0), value).toInt())

    return copy(
        primary = accent,
        onPrimary = if (accent == primary) onPrimary else if (dark) Color.Black else Color.White,
        primaryContainer = accentTone(if (dark) 31.0 else 90.0),
        onPrimaryContainer = accentTone(if (dark) 94.0 else 24.0),
        background = page,
        onBackground = tone(if (dark) 97.0 else 10.0),
        surface = page,
        onSurface = tone(if (dark) 97.0 else 10.0),
        surfaceDim = if (dark) page else tone(88.0),
        surfaceBright = card,
        surfaceContainerLowest = if (dark) page else Color.White,
        surfaceContainerLow = if (dark) card else tone(96.0),
        surfaceContainer = page,
        surfaceContainerHigh = block,
        surfaceContainerHighest = inset,
        surfaceVariant = inset,
        onSurfaceVariant = tone(if (dark) 78.0 else 30.0),
        outline = tone(if (dark) 58.0 else 47.0),
        outlineVariant = tone(if (dark) 34.0 else 81.0),
        surfaceTint = tone(if (dark) 48.0 else 64.0),
    )
}

/** 深色抽屉抬高一档，纯黑页面上的浮层也不依赖描边来分界。 */
internal fun ColorScheme.raisedMediaSheet(dark: Boolean): ColorScheme {
    if (!dark) return this
    return copy(
        background = mediaCard,
        surface = mediaCard,
        surfaceDim = mediaCard,
        surfaceContainerLowest = mediaCard,
        surfaceContainerLow = mediaBlock,
        surfaceContainer = mediaCard,
        surfaceBright = mediaBlock,
        surfaceContainerHigh = mediaInset,
    )
}
