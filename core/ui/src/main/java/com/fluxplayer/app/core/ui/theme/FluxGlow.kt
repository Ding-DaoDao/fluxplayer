package com.fluxplayer.app.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * 页面顶部的主色光晕：极淡的径向渐变，让纯色底有一点纵深，又不抢内容。
 * 夜间略强（深底上才看得出），日间更淡。
 */
@Composable
fun Modifier.fluxTopGlow(): Modifier {
    val primary = MaterialTheme.colorScheme.primary
    val alpha = if (isDarkTheme()) 0.13f else 0.07f
    return drawBehind {
        drawRect(
            Brush.radialGradient(
                colors = listOf(primary.copy(alpha = alpha), Color.Transparent),
                center = Offset(size.width * 0.5f, 0f),
                radius = size.width * 1.15f,
            ),
        )
    }
}
