package com.fluxplayer.app.core.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.launch

/**
 * 弹性按压反馈（参考 FlClash / iOS ElasticPress）：
 * 按下时微幅膨胀，拖动超出控件边缘时产生阻尼拉伸，松手后以物理弹簧回弹。
 * 监听 [PointerEventPass.Initial] 且不消费事件，不干扰内部点击或滚动。
 */
fun Modifier.elasticPress(
    enabled: Boolean = true,
    maxGrowthDp: Dp = 3.dp,
    maxPullDp: Dp = 3.dp,
    pullPastEdges: Boolean = true,
): Modifier = composed {
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled
    if (!enabled || !animationsEnabled) return@composed this

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxGrowthPx = with(density) { maxGrowthDp.toPx() }
    val maxPullPx = with(density) { maxPullDp.toPx() }

    val pressScale = remember { Animatable(0f) }
    val pullOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var layoutSize by remember { mutableStateOf(IntSize.Zero) }

    val pressSpring = remember { spring<Float>(dampingRatio = 0.72f, stiffness = 460f) }
    val releaseSpring = remember { spring<Float>(dampingRatio = 0.68f, stiffness = 360f) }
    val pullReturnSpring = remember { spring<Offset>(dampingRatio = 0.72f, stiffness = 380f) }

    this
        .onSizeChanged { layoutSize = it }
        .pointerInput(enabled, pullPastEdges, maxPullPx) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                scope.launch { pressScale.animateTo(1f, pressSpring) }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull() ?: break
                    if (!change.pressed) break
                    if (pullPastEdges && maxPullPx > 0f) {
                        val pos = change.position
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val overX = when {
                            pos.x < 0f -> pos.x
                            pos.x > w -> pos.x - w
                            else -> 0f
                        }
                        val overY = when {
                            pos.y < 0f -> pos.y
                            pos.y > h -> pos.y - h
                            else -> 0f
                        }
                        val target = Offset(
                            rubberBandOffset(overX, maxPullPx),
                            rubberBandOffset(overY, maxPullPx),
                        )
                        scope.launch { pullOffset.snapTo(target) }
                    }
                }
                scope.launch { pressScale.animateTo(0f, releaseSpring) }
                if (pullOffset.value != Offset.Zero) {
                    scope.launch { pullOffset.animateTo(Offset.Zero, pullReturnSpring) }
                }
            }
        }
        .graphicsLayer {
            val w = layoutSize.width.toFloat()
            val h = layoutSize.height.toFloat()
            val growth = pressScale.value * maxGrowthPx
            if (w > 0f && h > 0f && growth != 0f) {
                scaleX = (w + growth * 2f) / w
                scaleY = (h + growth * 2f) / h
            }
            translationX = pullOffset.value.x
            translationY = pullOffset.value.y
        }
}

private fun rubberBandOffset(overflow: Float, maxPull: Float): Float {
    if (overflow == 0f || maxPull <= 0f) return 0f
    val d = abs(overflow)
    val band = (1f - 1f / (0.55f * d / (maxPull * 4f) + 1f)) * maxPull
    return overflow.sign * band
}
