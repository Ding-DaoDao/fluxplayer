package com.fluxplayer.app.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.LocalMediaBackdrop
import com.fluxplayer.app.core.ui.theme.MediaControlsBackdrop
import com.fluxplayer.app.core.ui.theme.mediaGlassEnabled
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * AVBox 风格设置页骨架：统一的页面底色 + 透明顶栏与悬浮玻璃返回键，
 * 并向内部 provide [LocalMediaBackdrop]。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FluxSettingsScaffold(
    title: String,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.mediaPage,
    enableBlur: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
    val backdrop = rememberLayerBackdrop()

    CompositionLocalProvider(
        LocalMediaBackdrop provides if (enableBlur) backdrop else null,
    ) {
        Scaffold(
            modifier = modifier,
            topBar = {
                NextTopAppBar(
                    title = title,
                    navigationIcon = {
                        Box(modifier = Modifier.padding(end = 8.dp)) {
                            GlassTopBarIconButton(
                                icon = NextIcons.ArrowBack,
                                contentDescription = stringResource(id = R.string.navigate_up),
                                onClick = onNavigateUp,
                            )
                        }
                    },
                )
            },
            containerColor = containerColor,
            content = { padding ->
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                        // 正文使用独立底层采样，不回读包含自身的完整录入层。
                        MediaControlsBackdrop(containerColor) {
                            content(padding)
                        }
                    }
                    // 仅在未开启液态玻璃时使用顶部柔和遮罩，开启玻璃时让底层内容自然滚过顶栏供真实折射采样。
                    val topPadding = padding.calculateTopPadding()
                    if (topPadding > 0.dp && !mediaGlassEnabled()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(topPadding + 16.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        0f to containerColor,
                                        0.72f to containerColor.copy(alpha = 0.85f),
                                        1f to Color.Transparent,
                                    ),
                                ),
                        )
                    }
                }
            },
        )
    }
}
