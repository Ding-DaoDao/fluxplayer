@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.fluxplayer.app.core.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.theme.ContinuousDialog
import com.fluxplayer.app.core.ui.theme.ContinuousMenuContainer
import com.fluxplayer.app.core.ui.theme.LocalMediaPreferences
import com.fluxplayer.app.core.ui.theme.LocalMediaShell
import com.fluxplayer.app.core.ui.theme.elasticPress
import com.fluxplayer.app.core.ui.theme.mediaBlock
import com.fluxplayer.app.core.ui.theme.mediaCard
import com.fluxplayer.app.core.ui.theme.mediaFloating
import com.kyant.capsule.ContinuousRoundedRectangle

/** 所有内容页面共用形状变换加载动画，小尺寸按钮使用无底版本。 */
@Composable
fun MediaLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 4.dp,
    trackColor: Color = Color.Transparent,
    strokeCap: StrokeCap = StrokeCap.Round,
) {
    LoadingIndicator(modifier = modifier.size(48.dp), color = color)
}

/** 原横向等待提示改用居中的形状动画，确定进度仍保留原进度条。 */
@Composable
fun MediaLoadingRow(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.Transparent,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        MediaLoadingIndicator(color = color)
    }
}

/** 已知进度仍显示真实进度，采用同一套形状语言。 */
@Composable
fun MediaLoadingIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 4.dp,
    trackColor: Color = Color.Transparent,
    strokeCap: StrokeCap = StrokeCap.Round,
    gapSize: Dp = 0.dp,
) {
    LoadingIndicator(progress = progress, modifier = modifier.size(48.dp), color = color)
}

@Composable
fun MediaPageLoading(message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ContainedLoadingIndicator(modifier = Modifier.size(64.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 下拉刷新沿用相同的形状变换动画，拖动距离和刷新回调保持原行为。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MediaPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberPullToRefreshState(),
    contentAlignment: Alignment = Alignment.TopStart,
    indicator: @Composable BoxScope.() -> Unit = {
        PullToRefreshDefaults.LoadingIndicator(state = state, isRefreshing = isRefreshing, modifier = Modifier.align(Alignment.TopCenter))
    },
    content: @Composable BoxScope.() -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        contentAlignment = contentAlignment,
        indicator = indicator,
        content = content,
    )
}

/** 圆角图标底座与设置、来源入口共用，保持大小和内边距一致。 */
@Composable
fun MediaIconBadge(icon: ImageVector, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val badgeShape = ContinuousRoundedRectangle(14.dp)
    Box(
        modifier = modifier.size(40.dp).clip(badgeShape)
            .background(MaterialTheme.colorScheme.mediaBlock.applyAlpha(enabled)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.applyAlpha(enabled))
    }
}

/** 设置组内用窄间距分隔卡片，播放器窗口继续使用原分隔线。 */
@Composable
fun MediaGroupSpacer(modifier: Modifier = Modifier, thickness: Dp = 1.dp, color: Color = MaterialTheme.colorScheme.outlineVariant) {
    if (LocalMediaShell.current) Spacer(modifier.fillMaxWidth().height(2.dp)) else HorizontalDivider(modifier, thickness, color)
}

/** 输入框统一使用圆角填充底，保留密码、键盘和校验行为。 */
@Composable
fun MediaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = ContinuousRoundedRectangle(22.dp),
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.mediaBlock,
        unfocusedContainerColor = MaterialTheme.colorScheme.mediaBlock,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = Color.Transparent,
    ),
) {
    // 同步本地 TextFieldValue 缓冲：输入瞬间先更新本地状态，仅在外部 value 主动变化且与本地文本不同时才同步，
    // 避免 ViewModel StateFlow 异步回写打断 IME 组合态或导致光标闪烁回跳。
    var textFieldValueState by remember {
        mutableStateOf(
            androidx.compose.ui.text.input.TextFieldValue(
                text = value,
                selection = androidx.compose.ui.text.TextRange(value.length),
            ),
        )
    }
    LaunchedEffect(value) {
        if (textFieldValueState.text != value) {
            textFieldValueState = androidx.compose.ui.text.input.TextFieldValue(
                text = value,
                selection = androidx.compose.ui.text.TextRange(value.length),
            )
        }
    }

    OutlinedTextField(
        value = textFieldValueState,
        onValueChange = { newValue ->
            val stringChanged = textFieldValueState.text != newValue.text
            textFieldValueState = newValue
            if (stringChanged) {
                onValueChange(newValue.text)
            }
        },
        modifier = modifier, enabled = enabled, readOnly = readOnly,
        textStyle = textStyle, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
        trailingIcon = trailingIcon, prefix = prefix, suffix = suffix, supportingText = supportingText,
        isError = isError, visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, maxLines = maxLines, minLines = minLines,
        interactionSource = interactionSource, shape = shape, colors = colors,
    )
}

/** 输入框统一使用圆角填充底，保留密码、键盘和校验行为。 */
@Composable
fun MediaTextField(
    value: androidx.compose.ui.text.input.TextFieldValue,
    onValueChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = ContinuousRoundedRectangle(22.dp),
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.mediaBlock,
        unfocusedContainerColor = MaterialTheme.colorScheme.mediaBlock,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = Color.Transparent,
    ),
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled, readOnly = readOnly,
        textStyle = textStyle, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
        trailingIcon = trailingIcon, prefix = prefix, suffix = suffix, supportingText = supportingText,
        isError = isError, visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, maxLines = maxLines, minLines = minLines,
        interactionSource = interactionSource, shape = shape, colors = colors,
    )
}

@Composable
fun MediaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = ContinuousMenuContainer,
    containerColor: Color = MaterialTheme.colorScheme.mediaFloating,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 4.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val offsetX = with(density) { offset.x.roundToPx() }
    val offsetY = with(density) { offset.y.roundToPx() }
    val edgeMargin = with(density) { 8.dp.roundToPx() }
    val positionProvider = remember(offsetX, offsetY, edgeMargin) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
            val preferredX = if (layoutDirection == LayoutDirection.Ltr) {
                anchorBounds.right - popupContentSize.width + offsetX
            } else {
                anchorBounds.left - offsetX
            }
            val minX = edgeMargin
            val maxX = (windowSize.width - popupContentSize.width - edgeMargin).coerceAtLeast(minX)
            val x = preferredX.coerceIn(minX, maxX)
            val below = anchorBounds.bottom + offsetY
            val above = anchorBounds.top - popupContentSize.height - offsetY
            val y = if (below + popupContentSize.height <= windowSize.height - edgeMargin || above < edgeMargin) {
                below.coerceAtMost(windowSize.height - popupContentSize.height - edgeMargin)
            } else {
                above
            }
                return IntOffset(x, y.coerceAtLeast(edgeMargin))
            }
        }
    }
    val progress = remember { Animatable(0f) }
    var mounted by remember { mutableStateOf(expanded) }
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled

    LaunchedEffect(expanded, animationsEnabled) {
        if (expanded) mounted = true
        if (!animationsEnabled) {
            progress.snapTo(if (expanded) 1f else 0f)
        } else {
            // 参考 FlClash / iOS 菜单弹簧：展开 k=400 ζ=0.754，收起略微收紧。
            val spec = if (expanded) {
                spring<Float>(dampingRatio = 0.754f, stiffness = 400f)
            } else {
                spring<Float>(dampingRatio = 0.85f, stiffness = 480f)
            }
            progress.animateTo(targetValue = if (expanded) 1f else 0f, animationSpec = spec)
        }
        if (!expanded) mounted = false
    }

    if (mounted) {
        // Popup 运行在独立 Window 中，不能跨窗口采样主页面 Backdrop，保持不透明浮层色。
        Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = onDismissRequest,
            properties = properties,
        ) {
            val originX = if (layoutDirection == LayoutDirection.Ltr) 1f else 0f
            Surface(
                modifier = modifier
                    .graphicsLayer {
                        val p = progress.value
                        transformOrigin = TransformOrigin(originX, 0f)
                        alpha = p.coerceIn(0f, 1f)
                        scaleX = 0.55f + 0.45f * p
                        scaleY = 0.55f + 0.45f * p
                        translationY = (1f - p) * with(density) { 8.dp.toPx() }
                    }
                    .elasticPress(maxGrowthDp = 3.dp, maxPullDp = 3.dp),
                shape = shape,
                color = containerColor,
                tonalElevation = tonalElevation,
                shadowElevation = if (shadowElevation == 4.dp) 12.dp else shadowElevation,
            ) {
                Column(
                    Modifier
                        .widthIn(min = 112.dp, max = 280.dp)
                        .heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.7f)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
fun MediaEmptyState(
    icon: ImageVector,
    title: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    var entered by remember { mutableStateOf(false) }
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled
    LaunchedEffect(Unit) { entered = true }
    val progress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = if (animationsEnabled) spring(dampingRatio = 0.78f, stiffness = 360f) else tween(0),
        label = "media-empty-enter",
    )
    val badgeShape = ContinuousRoundedRectangle(22.dp)
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.graphicsLayer {
                alpha = progress.coerceIn(0f, 1f)
                val s = 0.94f + 0.06f * progress
                scaleX = s
                scaleY = s
            },
            shape = ContinuousDialog,
            color = MaterialTheme.colorScheme.mediaCard,
        ) {
            Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(badgeShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                description?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (actionLabel != null && onAction != null) FilledTonalButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

/** 弹窗统一容器、圆角和颜色，内容与确认操作仍由调用页面提供。 */
@Composable
fun MediaAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = ContinuousDialog,
    containerColor: Color = MaterialTheme.colorScheme.mediaFloating,
    iconContentColor: Color = MaterialTheme.colorScheme.primary,
    titleContentColor: Color = MaterialTheme.colorScheme.onSurface,
    textContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    tonalElevation: Dp = 0.dp,
    properties: DialogProperties = DialogProperties(),
) {
    var entered by remember { mutableStateOf(false) }
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled
    LaunchedEffect(Unit) { entered = true }
    // 参考 FlClash / iOS UIAlertController：临界阻尼弹簧 k=522，scale 1.16 -> 1.0，无位移。
    val transition by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = if (animationsEnabled) spring(dampingRatio = 1f, stiffness = 522f) else tween(0),
        label = "media-dialog-enter",
    )
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.85f
    // Dialog 运行在独立 Window 中，不跨窗口调用 mediaGlass，使用不透明浮层色与柔和大阴影。
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        // 对齐 FlClash / iOS UIAlertController 遮罩透明度：浅色 0.20 / 深色 0.48。
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(dialogWindow, isDark) {
            dialogWindow?.setDimAmount(if (isDark) 0.48f else 0.20f)
        }
        Surface(
            modifier = modifier
                .heightIn(max = maxHeight)
                .graphicsLayer {
                    alpha = transition.coerceIn(0f, 1f)
                    val scale = 1.16f - transition * 0.16f
                    scaleX = scale
                    scaleY = scale
                },
            shape = shape,
            color = containerColor,
            tonalElevation = tonalElevation,
            shadowElevation = 14.dp,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                icon?.let { content ->
                    CompositionLocalProvider(LocalContentColor provides iconContentColor) {
                        Box(Modifier.align(Alignment.CenterHorizontally)) { content() }
                    }
                }
                title?.let { content ->
                    CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) { content() }
                    }
                }
                text?.let { content ->
                    Box(Modifier.weight(1f, fill = false)) {
                        CompositionLocalProvider(LocalContentColor provides textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) { content() }
                        }
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
private fun SkeletonBlock(modifier: Modifier, phaseProvider: () -> Float) {
    val base = MaterialTheme.colorScheme.mediaBlock
    val highlight = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.8f)
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(base).drawWithCache {
            val shimmerColors = listOf(Color.Transparent, highlight, Color.Transparent)
            onDrawWithContent {
                drawContent()
                val center = size.width * (phaseProvider() * 3f - 1f)
                drawRect(Brush.linearGradient(shimmerColors, Offset(center - size.width, 0f), Offset(center + size.width, size.height)))
            }
        },
    )
}

/** 等待列表时先保留内容占位，避免整页只剩转圈。 */
@Composable
fun MediaListSkeleton(modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(20.dp)) {
    val animation = rememberInfiniteTransition(label = "media-skeleton")
    val phase = animation.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "media-skeleton-phase")
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        userScrollEnabled = false,
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ContainedLoadingIndicator(Modifier.size(48.dp))
                Text(stringResource(R.string.media_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(5) {
            Surface(shape = ContinuousRoundedRectangle(28.dp), color = MaterialTheme.colorScheme.mediaCard) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    SkeletonBlock(Modifier.width(88.dp).height(64.dp), phaseProvider = phase::value)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SkeletonBlock(Modifier.fillMaxWidth(0.8f).height(18.dp), phaseProvider = phase::value)
                        SkeletonBlock(Modifier.fillMaxWidth(0.55f).height(12.dp), phaseProvider = phase::value)
                        SkeletonBlock(Modifier.fillMaxWidth().height(6.dp), phaseProvider = phase::value)
                    }
                }
            }
        }
    }
}
