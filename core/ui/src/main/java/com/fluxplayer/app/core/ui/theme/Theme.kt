package com.fluxplayer.app.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.fluxplayer.app.core.model.AccentPreset
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.SurfaceStyle
import com.fluxplayer.app.core.model.ThemePaletteStyle

/** 主应用页面采用统一媒体外观，播放器独立窗口保留原有控件布局。 */
val LocalMediaShell = staticCompositionLocalOf { false }

/**
 * 应用主题入口。
 *
 * 主应用和独立播放器使用相同的配色体系，控件布局和玻璃能力仍由各窗口决定。
 */
@Composable
fun NextPlayerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    highContrastDarkTheme: Boolean = false,
    accentPreset: AccentPreset = AccentPreset.Default,
    surfaceStyle: SurfaceStyle = SurfaceStyle.Default,
    mediaShell: Boolean = false,
    preferences: ApplicationPreferences? = null,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (preferences != null || mediaShell) {
        rememberMediaColorScheme(preferences ?: ApplicationPreferences(), darkTheme)
    } else {
        resolveColorScheme(
            darkTheme = darkTheme,
            highContrastDarkTheme = highContrastDarkTheme,
            accentPreset = accentPreset,
        )
    }
    val styleFlags = remember(darkTheme, surfaceStyle) {
        FluxStyleFlags(isDark = darkTheme, surfaceStyle = surfaceStyle)
    }
    CompositionLocalProvider(
        LocalFluxStyle provides styleFlags,
        LocalMediaShell provides mediaShell,
        LocalMediaPreferences provides (preferences ?: ApplicationPreferences()),
    ) {
        MaterialThemeWrapper(
            colorScheme = colorScheme,
            typography = if (mediaShell) AVBoxTypography else FluxM3Typography,
            shapes = FluxShapes,
            content = content,
        )
    }
}

/** 未加载偏好或独立启动时，仍使用统一的背景层次。 */
@Composable
private fun resolveColorScheme(
    darkTheme: Boolean,
    highContrastDarkTheme: Boolean,
    accentPreset: AccentPreset,
): ColorScheme {
    val accent = accentPreset.colorFor(darkTheme)
    return remember(accent, darkTheme, highContrastDarkTheme) {
        neutralColorScheme(accent, darkTheme).withMediaSurfaces(
            seed = accent,
            style = ThemePaletteStyle.TONAL_SPOT,
            dark = darkTheme,
            pureBlack = highContrastDarkTheme,
        )
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialThemeWrapper(
    colorScheme: ColorScheme,
    typography: Typography,
    shapes: Shapes,
    content: @Composable () -> Unit,
) {
    val fluxColorScheme = remember(colorScheme) { colorScheme.toFluxColorScheme() }
    val fluxTypography = remember(typography) { typography.toFluxTypography() }
    val rippleConfiguration = remember {
        RippleConfiguration(
            rippleAlpha = RippleAlpha(
                hoveredAlpha = 2f * 0.08f,
                focusedAlpha = 2f * 0.10f,
                pressedAlpha = 2f * 0.10f,
                draggedAlpha = 2f * 0.16f,
            ),
        )
    }

    CompositionLocalProvider(
        LocalFluxColorScheme provides fluxColorScheme,
        LocalFluxTypography provides fluxTypography,
        LocalRippleConfiguration provides rippleConfiguration,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            motionScheme = MotionScheme.expressive(),
            content = content,
        )
    }
}
