package com.fluxplayer.app.core.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.theme.LocalMediaShell
import com.fluxplayer.app.core.ui.theme.elasticPress
import com.fluxplayer.app.core.ui.theme.mediaFloating
import com.fluxplayer.app.core.ui.theme.mediaGlass
import com.fluxplayer.app.core.ui.theme.mediaGlassEnabled

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NextTopAppBar(
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(
        containerColor = if (LocalMediaShell.current) Color.Transparent else MaterialTheme.colorScheme.background,
        scrolledContainerColor = if (LocalMediaShell.current) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
    ),
) {
    TopAppBar(
        title = title,
        navigationIcon = navigationIcon,
        actions = actions,
        colors = colors,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = if (LocalMediaShell.current) 12.dp else 8.dp),
        expandedHeight = TopAppBarDefaults.TopAppBarExpandedHeight,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NextTopAppBar(
    modifier: Modifier = Modifier,
    title: String,
    fontWeight: FontWeight? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(
        containerColor = if (LocalMediaShell.current) Color.Transparent else MaterialTheme.colorScheme.background,
        scrolledContainerColor = if (LocalMediaShell.current) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
    ),
) {
    NextTopAppBar(
        title = {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = fontWeight,
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        navigationIcon = navigationIcon,
        actions = actions,
        colors = colors,
        modifier = modifier,
    )
}

/** 顶栏浮动按钮：开启液态玻璃时采样页面背景，否则使用浮层填充色，并带弹性按压反馈。 */
@Composable
fun GlassTopBarIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glassOn = mediaGlassEnabled()
    val containerColor = MaterialTheme.colorScheme.mediaFloating.copy(
        alpha = if (glassOn) 0.56f else 1f,
    )
    Surface(
        onClick = onClick,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(38.dp)
            .elasticPress(maxGrowthDp = 2.5.dp, maxPullDp = 2.dp)
            .clip(CircleShape)
            .mediaGlass(CircleShape),
        shape = CircleShape,
        color = containerColor,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
