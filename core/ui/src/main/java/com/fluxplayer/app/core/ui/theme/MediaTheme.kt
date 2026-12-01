package com.fluxplayer.app.core.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.ThemeColorSource
import com.fluxplayer.app.core.model.ThemeConfig
import com.fluxplayer.app.core.model.ThemePaletteStyle
import com.kyant.backdrop.Backdrop
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme

val LocalMediaPreferences = staticCompositionLocalOf { ApplicationPreferences() }

// 滚动内容保留底部留白，视口仍延伸到底栏下方供玻璃采样。
val LocalMediaScrollBottomPadding = staticCompositionLocalOf { 0.dp }

val LocalMediaBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** 壁纸动态色与自定义色共用同一套界面层次。 */
@Composable
fun rememberMediaColorScheme(preferences: ApplicationPreferences, dark: Boolean): ColorScheme {
    val context = LocalContext.current
    // 仅追踪夜间模式位，避免软键盘弹出/收起导致 LocalConfiguration.screenHeightDp 变化时
    // 重建整个 ColorScheme 引发全应用重组与输入框光标闪烁。
    val nightModeMask = LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK
    val source = preferences.themeColorSource
    val seed = preferences.themeSeedArgb
    val style = preferences.themePaletteStyle
    val pureBlack = dark && preferences.useHighContrastDarkTheme
    return remember(context, nightModeMask, source, seed, style, dark, pureBlack) {
        resolveMediaColorScheme(context, preferences, dark)
    }
}

fun resolveMediaColorScheme(
    context: Context,
    preferences: ApplicationPreferences,
    dark: Boolean = when (preferences.themeConfig) {
        ThemeConfig.ON -> true
        ThemeConfig.OFF -> false
        ThemeConfig.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    },
): ColorScheme {
    val pureBlack = dark && preferences.useHighContrastDarkTheme
    if (preferences.themeColorSource == ThemeColorSource.SYSTEM && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val systemScheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        return systemScheme.withMediaSurfaces(systemScheme.primary, ThemePaletteStyle.TONAL_SPOT, dark, pureBlack, useSeedAccent = false)
    }
    return mediaCustomColorScheme(preferences.themeSeedArgb, preferences.themePaletteStyle, dark, pureBlack)
}

fun mediaCustomColorScheme(seed: Int, style: ThemePaletteStyle, dark: Boolean = false, pureBlack: Boolean = false): ColorScheme {
    val seedColor = Color(seed or 0xFF000000.toInt())
    return dynamicColorScheme(
        seedColor = seedColor,
        isDark = dark,
        style = PaletteStyle.valueOf(style.algorithm),
    ).withMediaSurfaces(seedColor, style, dark, pureBlack)
}
