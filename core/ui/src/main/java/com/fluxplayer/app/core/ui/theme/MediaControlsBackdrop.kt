package com.fluxplayer.app.core.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/** 正文控件只采样先绘制的页面底层，顶栏和底栏仍采样完整正文，避免录入自身。 */
@Composable
fun MediaControlsBackdrop(color: Color, glow: Boolean = false, content: @Composable () -> Unit) {
    val enabled = canUseMediaGlass(Build.VERSION.SDK_INT, LocalMediaShell.current, LocalMediaPreferences.current.glassControlsEnabled, true)
    val backdrop = if (enabled) rememberLayerBackdrop() else null
    // 开关变化时保持正文的组合位置，避免重置表单和滚动状态。
    Box(if (glow && backdrop == null) Modifier.fluxTopGlow() else Modifier) {
        if (backdrop != null) {
            Box(
                Modifier.matchParentSize().layerBackdrop(backdrop).background(color)
                    .then(if (glow) Modifier.fluxTopGlow() else Modifier),
            )
        }
        CompositionLocalProvider(LocalMediaBackdrop provides backdrop, content = content)
    }
}
