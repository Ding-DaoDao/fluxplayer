package com.fluxplayer.app.feature.player.ui.controls

import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.fluxplayer.app.core.model.VideoContentScale
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.MediaDropdownMenu as DropdownMenu
import com.fluxplayer.app.core.ui.extensions.copy
import com.fluxplayer.app.feature.player.LocalUseMaterialYouControls
import com.fluxplayer.app.feature.player.R as PlayerR
import com.fluxplayer.app.feature.player.buttons.LoopButton
import com.fluxplayer.app.feature.player.buttons.PlayerButton
import com.fluxplayer.app.feature.player.buttons.ShuffleButton
import com.fluxplayer.app.feature.player.extensions.drawableRes
import com.fluxplayer.app.feature.player.extensions.noRippleClickable
import com.fluxplayer.app.feature.player.state.MediaPresentationState
import com.fluxplayer.app.feature.player.state.bufferedFraction
import com.fluxplayer.app.feature.player.state.durationFormatted
import com.fluxplayer.app.feature.player.state.pendingPositionFormatted
import com.fluxplayer.app.feature.player.state.positionFormatted
import com.fluxplayer.app.feature.player.ui.QualityOption

@OptIn(UnstableApi::class)
@Composable
fun ControlsBottomView(
    modifier: Modifier = Modifier,
    player: Player,
    mediaPresentationState: MediaPresentationState,
    controlsAlignment: Alignment.Horizontal,
    videoContentScale: VideoContentScale,
    isPipSupported: Boolean,
    onVideoContentScaleClick: () -> Unit,
    onVideoContentScaleLongClick: () -> Unit,
    onLockControlsClick: () -> Unit = {},
    onPictureInPictureClick: () -> Unit,
    onRotateClick: () -> Unit = {},
    onPlaylistClick: () -> Unit = {},
    onSeek: (Long) -> Unit,
    onSeekEnd: () -> Unit,
    qualityOptions: List<QualityOption> = emptyList(),
    currentQualityLabel: String = "",
    onQualitySelected: (QualityOption) -> Unit = {},
    introLabel: String = "",
    onIntroClick: (() -> Unit)? = null,
    onIntroLongClick: (() -> Unit)? = null,
    outroLabel: String = "",
    onOutroClick: (() -> Unit)? = null,
    onOutroLongClick: (() -> Unit)? = null,
    currentSpeed: Float = 1.0f,
    onSpeedBarToggle: () -> Unit = {},
    speedMarkFraction: Float? = null,
) {
    val systemBarsPadding = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    Column(
        modifier = modifier
            .padding(systemBarsPadding.copy(top = 0.dp))
            .padding(horizontal = 8.dp)
            .padding(top = 16.dp)
            .padding(bottom = 16.dp.takeIf { systemBarsPadding.calculateBottomPadding() == 0.dp } ?: 0.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            var showPendingPosition by rememberSaveable { mutableStateOf(false) }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.noRippleClickable {
                    showPendingPosition = !showPendingPosition
                },
            ) {
                Text(
                    text = when (showPendingPosition) {
                        true -> "-${mediaPresentationState.pendingPositionFormatted}"
                        false -> mediaPresentationState.positionFormatted
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
                Text(
                    text = " / ",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
                Text(
                    text = mediaPresentationState.durationFormatted,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
            }
        }
        PlayerSeekbar(
            position = mediaPresentationState.position.toFloat(),
            duration = mediaPresentationState.duration.toFloat(),
            bufferedFraction = mediaPresentationState.bufferedFraction,
            speedMarkFraction = speedMarkFraction,
            onSeek = { onSeek(it.toLong()) },
            onSeekFinished = { onSeekEnd() },
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .widthIn(min = maxWidth),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlayerButton(
                        onClick = onVideoContentScaleClick,
                        onLongClick = onVideoContentScaleLongClick,
                    ) {
                        Icon(
                            painter = painterResource(videoContentScale.drawableRes()),
                            contentDescription = stringResource(PlayerR.string.video_content_scale),
                        )
                    }
                    if (isPipSupported) {
                        PlayerButton(onClick = onPictureInPictureClick) {
                            Icon(
                                painter = painterResource(R.drawable.ic_pip),
                                contentDescription = stringResource(PlayerR.string.picture_in_picture),
                            )
                        }
                    }
                    LoopButton(player = player)
                    if (introLabel.isNotEmpty()) {
                        IntroOutroButton(
                            label = introLabel,
                            onClick = onIntroClick,
                            onLongClick = onIntroLongClick,
                        )
                    }
                    if (outroLabel.isNotEmpty()) {
                        IntroOutroButton(
                            label = outroLabel,
                            onClick = onOutroClick,
                            onLongClick = onOutroLongClick,
                        )
                    }
                    // 播放速度按钮 — 测速表图标 + 角标倍速数字，点击打开倍速横条
                    PlayerButton(
                        onClick = { onSpeedBarToggle() },
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_speed),
                                contentDescription = stringResource(PlayerR.string.playback_speed),
                                tint = Color.White,
                                modifier = if (currentSpeed != 1.0f) Modifier.size(20.dp) else Modifier,
                            )
                            if (currentSpeed != 1.0f) {
                                Text(
                                    text = formatSpeed(currentSpeed),
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    lineHeight = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.size(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // 清晰度按钮：只有多个可选清晰度时才显示可点击的 DropdownMenu
                    if (currentQualityLabel.isNotEmpty()) {
                        if (qualityOptions.size > 1) {
                            var showQualityMenu by remember { mutableStateOf(false) }
                            Box {
                                // 使用自适应宽度的 Box 替代 PlayerButton，避免文本被方形按钮截断
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .noRippleClickable { showQualityMenu = true }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = currentQualityLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showQualityMenu,
                                    onDismissRequest = { showQualityMenu = false },
                                ) {
                                    qualityOptions.forEach { option ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = option.label,
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                            },
                                            onClick = {
                                                showQualityMenu = false
                                                onQualitySelected(option)
                                            },
                                        )
                                    }
                                }
                            }
                        } else {
                            // 只有一个清晰度，只显示标签不可点击
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = currentQualityLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                    PlayerButton(onClick = onPlaylistClick) {
                        Icon(
                            painter = painterResource(R.drawable.ic_playlist),
                            contentDescription = stringResource(PlayerR.string.playlist),
                        )
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerSeekbar(
    modifier: Modifier = Modifier,
    position: Float,
    duration: Float,
    bufferedFraction: Float = 0f,
    speedMarkFraction: Float? = null,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
) {
    var isDragging by remember { mutableStateOf(false) }
    val currentOnSeekFinished by rememberUpdatedState(onSeekFinished)

    DisposableEffect(Unit) {
        onDispose {
            if (isDragging) {
                isDragging = false
                currentOnSeekFinished()
            }
        }
    }

    val handleValueChange: (Float) -> Unit = {
        isDragging = true
        onSeek(it)
    }
    val handleValueChangeFinished: () -> Unit = {
        isDragging = false
        onSeekFinished()
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        if (LocalUseMaterialYouControls.current) {
            MaterialYouSlider(
                modifier = modifier.fillMaxWidth(),
                value = position,
                valueRange = 0f..duration,
                bufferedFraction = bufferedFraction,
                speedMarkFraction = speedMarkFraction,
                onValueChange = handleValueChange,
                onValueChangeFinished = handleValueChangeFinished,
            )
        } else {
            SimpleSlider(
                modifier = modifier.fillMaxWidth(),
                value = position,
                valueRange = 0f..duration,
                bufferedFraction = bufferedFraction,
                speedMarkFraction = speedMarkFraction,
                onValueChange = handleValueChange,
                onValueChangeFinished = handleValueChangeFinished,
            )
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaterialYouSlider(
    modifier: Modifier = Modifier,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    bufferedFraction: Float = 0f,
    speedMarkFraction: Float? = null,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val interactionSource = remember { MutableInteractionSource() }
    val trackHeight = 16.dp
    val thumbWidth = 5.dp
    val trackThumbGapWidth = 12.dp

    Slider(
        value = value,
        valueRange = valueRange,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactionSource,
        modifier = modifier.size(36.dp),
        track = { sliderState ->
            val disabledAlpha = 0.4f
            val bufferedAlpha = 0.25f

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight),
            ) {
                val min = sliderState.valueRange.start
                val max = sliderState.valueRange.endInclusive
                val range = (max - min).takeIf { it > 0f } ?: 1f
                val playedFraction = ((sliderState.value - min) / range).coerceIn(0f, 1f)
                val playedPixels = size.width * playedFraction
                val bufferedPixels = (size.width * bufferedFraction).coerceIn(0f, size.width)

                val endCornerRadius = size.height / 2f
                val insideCornerRadius = 2.dp.toPx()
                val gapHalf = trackThumbGapWidth.toPx() / 2f
                val leftEnd = (playedPixels - gapHalf).coerceIn(0f, size.width)
                val rightStart = (playedPixels + gapHalf).coerceIn(0f, size.width)

                // Layer 1: Full-width inactive background
                drawRoundedRect(
                    offset = Offset(0f, 0f),
                    size = Size(size.width, size.height),
                    color = primaryColor.copy(alpha = disabledAlpha),
                    startCornerRadius = endCornerRadius,
                    endCornerRadius = endCornerRadius,
                )

                // Layer 2: Buffered track (from 0 to bufferedPixels, but not past thumb gap)
                val bufferedEnd = bufferedPixels.coerceAtMost(rightStart)
                if (bufferedEnd > 0f) {
                    drawRoundedRect(
                        offset = Offset(0f, 0f),
                        size = Size(bufferedEnd, size.height),
                        color = primaryColor.copy(alpha = disabledAlpha + bufferedAlpha),
                        startCornerRadius = endCornerRadius,
                        endCornerRadius = if (bufferedEnd >= rightStart) insideCornerRadius else endCornerRadius,
                    )
                }
                // Buffered track on right side of thumb gap
                if (bufferedPixels > rightStart) {
                    val bufferedRightEnd = bufferedPixels.coerceAtMost(size.width)
                    drawRoundedRect(
                        offset = Offset(rightStart, 0f),
                        size = Size(bufferedRightEnd - rightStart, size.height),
                        color = primaryColor.copy(alpha = disabledAlpha + bufferedAlpha),
                        startCornerRadius = insideCornerRadius,
                        endCornerRadius = if (bufferedRightEnd >= size.width) endCornerRadius else insideCornerRadius,
                    )
                }

                // Layer 3: Active played track
                if (leftEnd > 0f) {
                    drawRoundedRect(
                        offset = Offset(0f, 0f),
                        size = Size(leftEnd, size.height),
                        color = primaryColor,
                        startCornerRadius = endCornerRadius,
                        endCornerRadius = insideCornerRadius,
                    )
                }

                // 倍速标记点：在进度条对应位置画一个白色圆点
                if (speedMarkFraction != null) {
                    drawCircle(
                        color = Color.White,
                        radius = 4.dp.toPx(),
                        center = Offset(size.width * speedMarkFraction, size.height / 2f),
                    )
                }
            }
        },
        thumb = {
            Box(
                modifier = Modifier
                    .width(thumbWidth)
                    .height(28.dp)
                    .background(primaryColor, CircleShape),
            )
        },
    )
}

private fun DrawScope.drawRoundedRect(
    offset: Offset,
    size: Size,
    color: Color,
    startCornerRadius: Float,
    endCornerRadius: Float,
) {
    val startCorner = CornerRadius(startCornerRadius, startCornerRadius)
    val endCorner = CornerRadius(endCornerRadius, endCornerRadius)
    val track = RoundRect(
        rect = Rect(Offset(offset.x, 0f), size = Size(size.width, size.height)),
        topLeft = startCorner,
        topRight = endCorner,
        bottomRight = endCorner,
        bottomLeft = startCorner,
    )
    drawPath(
        path = Path().apply {
            addRoundRect(track)
        },
        color = color,
    )
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleSlider(
    modifier: Modifier = Modifier,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    bufferedFraction: Float = 0f,
    speedMarkFraction: Float? = null,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Slider(
        value = value,
        valueRange = valueRange,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.height(44.dp),
        thumb = {
            Box(
                modifier = Modifier.size(22.dp)
                    .shadow(4.dp, CircleShape)
                    .background(Color.White)
            )
        },
        track = {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(0.5f))
            ) {
                if (valueRange.endInclusive > 0f) {
                    val fraction = (value / valueRange.endInclusive).coerceIn(0f, 1f)
                    // Buffered layer
                    if (bufferedFraction > fraction) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(bufferedFraction)
                                .height(12.dp)
                                .background(Color.White.copy(0.25f))
                        )
                    }
                    // Played layer
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
                // 倍速标记点
                if (speedMarkFraction != null) {
                    Box(
                        modifier = Modifier
                            .offset(x = (maxWidth * speedMarkFraction) - 4.dp)
                            .align(Alignment.CenterStart)
                            .size(8.dp)
                            .background(Color.White, CircleShape)
                    )
                }
            }
        }
    )
}

@Composable
private fun IntroOutroButton(
    label: String,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .pointerInput(onClick, onLongClick) {
                detectTapGestures(
                    onTap = { onClick?.invoke() },
                    onLongPress = { onLongClick?.invoke() },
                )
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

