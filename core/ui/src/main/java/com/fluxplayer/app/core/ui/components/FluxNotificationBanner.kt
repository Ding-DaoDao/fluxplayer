package com.fluxplayer.app.core.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.model.FluxMessageEvent
import com.fluxplayer.app.core.ui.theme.ContinuousCard
import com.fluxplayer.app.core.ui.theme.LocalMediaPreferences
import com.fluxplayer.app.core.ui.theme.elasticPress
import com.fluxplayer.app.core.ui.theme.mediaFloating
import com.fluxplayer.app.core.ui.theme.mediaGlass
import com.fluxplayer.app.core.ui.theme.mediaGlassEnabled
import kotlinx.coroutines.delay

class FluxNotificationState {
    var currentEvent by mutableStateOf<FluxMessageEvent?>(null)
        private set

    private var lastShowTimestamp = 0L

    /** 展示一条通知 */
    fun show(event: FluxMessageEvent) {
        currentEvent = event
        lastShowTimestamp = System.currentTimeMillis()
    }

    /** 手动消除当前通知 */
    fun dismiss() {
        currentEvent = null
    }

    /** 时间戳，用于 LaunchedEffect 的 key 以触发重新收集 */
    internal val showTimestamp: Long get() = lastShowTimestamp
}

@Composable
fun FluxNotificationHost(
    state: FluxNotificationState,
    onRetry: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var lastEvent by remember { mutableStateOf(state.currentEvent) }
    if (state.currentEvent != null) lastEvent = state.currentEvent
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled
    Box(modifier = Modifier.fillMaxSize()) {
        content()

        AnimatedVisibility(
            visible = state.currentEvent != null,
            enter = if (animationsEnabled) {
                fadeIn(tween(180)) +
                    scaleIn(spring(dampingRatio = 0.74f, stiffness = 380f), initialScale = 0.92f) +
                    slideInVertically(spring<IntOffset>(dampingRatio = 0.72f, stiffness = 360f)) { it / 2 }
            } else {
                fadeIn(tween(0))
            },
            exit = if (animationsEnabled) {
                fadeOut(tween(150)) + slideOutVertically(tween(160)) { it / 2 }
            } else {
                fadeOut(tween(0))
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 96.dp),
        ) {
            lastEvent?.let { event ->
                FluxNotificationBannerContent(
                    event = event,
                    onDismiss = { state.dismiss() },
                    onRetry = {
                        state.dismiss()
                        onRetry?.invoke()
                    },
                )
            }
        }
    }
}

@Composable
fun FluxNotificationBanner(
    event: FluxMessageEvent?,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var lastEvent by remember { mutableStateOf(event) }
    if (event != null) lastEvent = event
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled
    AnimatedVisibility(
        visible = event != null,
        enter = if (animationsEnabled) {
            fadeIn(tween(180)) +
                scaleIn(spring(dampingRatio = 0.74f, stiffness = 380f), initialScale = 0.92f) +
                slideInVertically(spring<IntOffset>(dampingRatio = 0.72f, stiffness = 360f)) { it / 2 }
        } else {
            fadeIn(tween(0))
        },
        exit = if (animationsEnabled) {
            fadeOut(tween(150)) + slideOutVertically(tween(160)) { it / 2 }
        } else {
            fadeOut(tween(0))
        },
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 96.dp),
    ) {
        lastEvent?.let {
            FluxNotificationBannerContent(
                event = it,
                onDismiss = onDismiss,
                onRetry = onRetry?.let { retry ->
                    {
                        onDismiss()
                        retry()
                    }
                },
            )
        }
    }
}

@Composable
private fun FluxNotificationBannerContent(
    event: FluxMessageEvent,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)?,
) {
    val isPersistent = event is FluxMessageEvent.Error
    if (!isPersistent) {
        LaunchedEffect(event) {
            delay(3000)
            onDismiss()
        }
    }

    val colorScheme = MaterialTheme.colorScheme
    val glassOn = mediaGlassEnabled()
    val isError = event is FluxMessageEvent.Error
    val baseFill = if (isError) colorScheme.errorContainer else colorScheme.mediaFloating
    val containerColor = if (glassOn) baseFill.copy(alpha = if (isError) 0.80f else 0.68f) else baseFill
    val contentColor = if (isError) colorScheme.onErrorContainer else colorScheme.onSurface
    val iconColor = when (event) {
        is FluxMessageEvent.Error -> colorScheme.onErrorContainer
        is FluxMessageEvent.Success -> colorScheme.primary
        is FluxMessageEvent.Info -> colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = containerColor,
            contentColor = contentColor,
            shape = ContinuousCard,
            shadowElevation = 10.dp,
            tonalElevation = 0.dp,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .elasticPress(maxGrowthDp = 2.5.dp, maxPullDp = 2.dp)
                .clip(ContinuousCard)
                .mediaGlass(ContinuousCard),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = when (event) {
                        is FluxMessageEvent.Success -> Icons.Rounded.Check
                        is FluxMessageEvent.Error -> Icons.Rounded.PriorityHigh
                        is FluxMessageEvent.Info -> Icons.Rounded.Info
                    },
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = event.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor,
                    maxLines = 2,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isPersistent && onRetry != null) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onRetry) {
                        Text("重试", color = contentColor)
                    }
                }
                if (isPersistent) {
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = contentColor,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
