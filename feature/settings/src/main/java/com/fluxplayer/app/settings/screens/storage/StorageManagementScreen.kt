package com.fluxplayer.app.settings.screens.storage

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.CancelButton
import com.fluxplayer.app.core.ui.components.FluxSettingsScaffold
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.ContinuousDialog
import com.fluxplayer.app.core.ui.theme.LocalFluxStyle
import kotlin.math.roundToLong

private const val StorageCylinderFillFraction = 0.72f
private val StorageCategoryRowHeight = 52.dp
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")
private val DecelerateEasing = CubicBezierEasing(0.0f, 0.0f, 0.2f, 1.0f)
private val SmoothEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
private val StandardEasing = CubicBezierEasing(0.4f, 0.0f, 0.2f, 1.0f)

private enum class StorageConfirmAction {
    CLEAR_PLAYBACK_CACHE,
    CLEAR_COVERS_THUMBNAILS,
    CLEAR_LISTENING_CACHE,
    CLEAR_ALL_CACHES,
    CLEAR_OFFLINE_AUDIO,
}

@Composable
fun StorageManagementScreen(
    onNavigateUp: () -> Unit,
    viewModel: StorageManagementViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var pendingConfirm by remember { mutableStateOf<StorageConfirmAction?>(null) }

    LaunchedEffect(uiState.lastCleanedBytes) {
        val cleaned = uiState.lastCleanedBytes ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            context.getString(R.string.storage_cleaned_toast, formatStorageSize(cleaned)),
        )
        viewModel.consumeLastCleanedMessage()
    }

    val categoryLabels = listOf(
        stringResource(R.string.storage_category_app),
        stringResource(R.string.storage_category_playback_cache),
        stringResource(R.string.storage_category_listening_cache),
        stringResource(R.string.storage_category_offline_audio),
        stringResource(R.string.storage_category_covers_thumbnails),
        stringResource(R.string.storage_category_danmaku_cache),
        stringResource(R.string.storage_category_other),
    )
    val categoryBytes = listOf(
        uiState.appSizeBytes,
        uiState.playbackCacheBytes,
        uiState.listeningCacheBytes,
        uiState.offlineAudioBytes,
        uiState.coversThumbnailsBytes,
        uiState.danmakuCacheBytes,
        uiState.otherDataBytes,
    )
    val displayColors = listOf(
        MaterialTheme.colorScheme.primary,
        Color(0xFF3B91E8),
        Color(0xFF31C58B),
        Color(0xFF9B76C8),
        Color(0xFFFFB23F),
        Color(0xFF5FB8C6),
        Color(0xFF8A909E),
    )

    FluxSettingsScaffold(
        title = stringResource(R.string.storage_management),
        onNavigateUp = onNavigateUp,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 32.dp),
            ) {
                StorageOverview(
                    calculating = uiState.isCalculating,
                    categoryLabels = categoryLabels,
                    categoryBytes = categoryBytes,
                    colors = displayColors,
                )

                // ── 分组：清理空间 ──
                StorageGroupTitle(stringResource(R.string.storage_group_cleanup))
                StorageCard {
                    Column(Modifier.fillMaxWidth()) {
                        StorageActionRow(
                            icon = null,
                            label = stringResource(
                                R.string.storage_clear_danmaku_temp,
                                formatStorageSize(uiState.danmakuAndTempCacheBytes),
                            ),
                            enabled = !uiState.isCleaning,
                            onClick = viewModel::clearDanmakuAndTempCache,
                        )
                        StorageSectionDivider()

                        // 视频播放缓存
                        StorageCacheUsageHeader(
                            title = stringResource(R.string.storage_playback_cache_title),
                            usageText = if (uiState.playbackCacheLimitBytes == Long.MAX_VALUE) {
                                stringResource(
                                    R.string.storage_cache_usage_with_limit,
                                    formatStorageSize(uiState.playbackCacheBytes),
                                    stringResource(R.string.storage_limit_unlimited),
                                )
                            } else {
                                stringResource(
                                    R.string.storage_cache_usage_with_limit,
                                    formatStorageSize(uiState.playbackCacheBytes),
                                    formatStorageSize(uiState.playbackCacheLimitBytes),
                                )
                            },
                        )
                        if (uiState.playbackCacheLimitBytes != Long.MAX_VALUE && uiState.playbackCacheLimitBytes > 0L) {
                            StorageUsageBar(
                                fraction = (uiState.playbackCacheBytes.toFloat() / uiState.playbackCacheLimitBytes.toFloat())
                                    .coerceIn(0f, 1f),
                                barColor = Color(0xFF3B91E8),
                            )
                        }
                        StorageActionRow(
                            icon = NextIcons.Delete,
                            label = stringResource(R.string.storage_clear_playback_cache),
                            destructive = true,
                            enabled = !uiState.isCleaning,
                            onClick = { pendingConfirm = StorageConfirmAction.CLEAR_PLAYBACK_CACHE },
                        )
                        StorageSectionDivider()

                        // 封面与缩略图缓存
                        StorageCacheUsageHeader(
                            title = stringResource(R.string.storage_covers_thumbnails_title),
                            usageText = stringResource(
                                R.string.storage_cache_usage_only,
                                formatStorageSize(uiState.coversThumbnailsBytes),
                            ),
                        )
                        StorageActionRow(
                            icon = NextIcons.Delete,
                            label = stringResource(R.string.storage_clear_covers_thumbnails),
                            destructive = true,
                            enabled = !uiState.isCleaning,
                            onClick = { pendingConfirm = StorageConfirmAction.CLEAR_COVERS_THUMBNAILS },
                        )
                        StorageSectionDivider()

                        // 听书在线缓存
                        StorageCacheUsageHeader(
                            title = stringResource(R.string.storage_listening_cache_title),
                            usageText = if (uiState.listeningCacheLimitBytes == Long.MAX_VALUE) {
                                stringResource(
                                    R.string.storage_cache_usage_with_limit,
                                    formatStorageSize(uiState.listeningCacheBytes),
                                    stringResource(R.string.storage_limit_unlimited),
                                )
                            } else {
                                stringResource(
                                    R.string.storage_cache_usage_with_limit,
                                    formatStorageSize(uiState.listeningCacheBytes),
                                    formatStorageSize(uiState.listeningCacheLimitBytes),
                                )
                            },
                        )
                        if (uiState.listeningCacheLimitBytes != Long.MAX_VALUE && uiState.listeningCacheLimitBytes > 0L) {
                            StorageUsageBar(
                                fraction = (uiState.listeningCacheBytes.toFloat() / uiState.listeningCacheLimitBytes.toFloat())
                                    .coerceIn(0f, 1f),
                                barColor = Color(0xFF31C58B),
                            )
                        }
                        StorageActionRow(
                            icon = NextIcons.Delete,
                            label = stringResource(R.string.storage_clear_listening_cache),
                            destructive = true,
                            enabled = !uiState.isCleaning,
                            onClick = { pendingConfirm = StorageConfirmAction.CLEAR_LISTENING_CACHE },
                        )
                    }
                }

                // ── 分组：批量清理 ──
                StorageGroupTitle(stringResource(R.string.storage_group_advanced))
                StorageCard {
                    Column(Modifier.fillMaxWidth()) {
                        StorageActionRow(
                            icon = NextIcons.DeleteSweep,
                            label = stringResource(
                                R.string.storage_clear_all_caches,
                                formatStorageSize(uiState.cleanableAllCachesBytes),
                            ),
                            destructive = true,
                            enabled = !uiState.isCleaning,
                            onClick = { pendingConfirm = StorageConfirmAction.CLEAR_ALL_CACHES },
                        )
                        StorageSectionDivider()
                        StorageActionRow(
                            icon = NextIcons.Delete,
                            label = stringResource(
                                R.string.storage_clear_offline_audio,
                                formatStorageSize(uiState.offlineAudioBytes),
                            ),
                            destructive = true,
                            enabled = !uiState.isCleaning,
                            onClick = { pendingConfirm = StorageConfirmAction.CLEAR_OFFLINE_AUDIO },
                        )
                    }
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    pendingConfirm?.let { action ->
        val (titleRes, messageRes, onConfirm) = when (action) {
            StorageConfirmAction.CLEAR_PLAYBACK_CACHE -> Triple(
                R.string.storage_clear_playback_cache,
                R.string.storage_clear_playback_cache_confirm,
                viewModel::clearPlaybackCache,
            )
            StorageConfirmAction.CLEAR_COVERS_THUMBNAILS -> Triple(
                R.string.storage_clear_covers_thumbnails,
                R.string.storage_clear_covers_thumbnails_confirm,
                viewModel::clearCoversAndThumbnails,
            )
            StorageConfirmAction.CLEAR_LISTENING_CACHE -> Triple(
                R.string.storage_clear_listening_cache,
                R.string.storage_clear_listening_cache_confirm,
                viewModel::clearListeningCache,
            )
            StorageConfirmAction.CLEAR_ALL_CACHES -> Triple(
                R.string.storage_group_advanced,
                R.string.storage_clear_all_caches_confirm,
                viewModel::clearAllCaches,
            )
            StorageConfirmAction.CLEAR_OFFLINE_AUDIO -> Triple(
                R.string.storage_category_offline_audio,
                R.string.storage_clear_offline_audio_confirm,
                viewModel::clearOfflineAudio,
            )
        }
        NextDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text(stringResource(titleRes)) },
            content = { Text(stringResource(messageRes)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingConfirm = null
                        onConfirm()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.storage_clear_action))
                }
            },
            dismissButton = { CancelButton(onClick = { pendingConfirm = null }) },
        )
    }
}

@Composable
private fun StorageGroupTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun StorageCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = ContinuousDialog,
        color = MaterialTheme.colorScheme.surfaceBright,
        content = content,
    )
}

@Composable
private fun StorageSectionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
private fun StorageCacheUsageHeader(
    title: String,
    usageText: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = usageText,
            style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StorageOverview(
    calculating: Boolean,
    categoryLabels: List<String>,
    categoryBytes: List<Long>,
    colors: List<Color>,
) {
    var entrancePlayed by rememberSaveable { mutableStateOf(false) }
    var selectedIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    val settleProgress = remember { Animatable(if (entrancePlayed) 1f else 0f) }
    val fillProgress = remember { Animatable(if (entrancePlayed) 1f else 0f) }

    LaunchedEffect(calculating) {
        if (!calculating && !entrancePlayed) {
            settleProgress.snapTo(0f)
            fillProgress.snapTo(0f)
            settleProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(620, easing = DecelerateEasing),
            )
            fillProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(900, easing = SmoothEasing),
            )
            entrancePlayed = true
        }
    }

    val refreshDuration = if (entrancePlayed) 420 else 0
    val targetFractions = storageSegmentFractions(categoryBytes)
    val animatedFractions = targetFractions.mapIndexed { index, fraction ->
        animateFloatAsState(
            targetValue = fraction,
            animationSpec = tween(refreshDuration, easing = StandardEasing),
            label = "storageFraction$index",
        ).value
    }
    val visualFractions = storageDisplayFractions(animatedFractions)
    val animatedBytes = categoryBytes.mapIndexed { index, bytes ->
        animateFloatAsState(
            targetValue = bytes.toFloat(),
            animationSpec = tween(refreshDuration, easing = StandardEasing),
            label = "storageBytes$index",
        ).value
    }
    val visibleBytes = animatedBytes.map { bytes ->
        (bytes * fillProgress.value).coerceAtLeast(0f).roundToLong()
    }
    val visibleTotal = visibleBytes.sum()
    val animationRunning = !calculating && !entrancePlayed

    Text(
        text = if (calculating && !entrancePlayed) {
            stringResource(R.string.storage_calculating)
        } else {
            stringResource(R.string.storage_total_footprint, formatStorageSize(visibleTotal))
        },
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(460.dp)
            .padding(horizontal = 20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StorageCylinder(
                fractions = visualFractions,
                colors = colors,
                settleProgress = settleProgress.value,
                fillProgress = fillProgress.value,
                selectedIndex = selectedIndex,
                onSegmentPressed = { selectedIndex = it },
                onSegmentReleased = { selectedIndex = null },
                modifier = Modifier
                    .weight(0.44f)
                    .height(440.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(0.56f)
                    .height(440.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                categoryLabels.indices.forEach { index ->
                    StorageCategoryRow(
                        color = colors.getOrElse(index) { Color.Gray },
                        label = categoryLabels[index],
                        size = formatStorageSize(visibleBytes.getOrElse(index) { 0L }),
                        showProgress = calculating || animationRunning,
                        dimmed = selectedIndex != null && selectedIndex != index,
                        highlighted = selectedIndex == index,
                        onClick = {
                            selectedIndex = if (selectedIndex == index) null else index
                        },
                    )
                }
            }
        }

        if (selectedIndex != null && selectedIndex in colors.indices) {
            val selected = selectedIndex ?: return@Box
            Canvas(Modifier.matchParentSize()) {
                val count = categoryLabels.size.coerceAtLeast(1)
                val cylinderHeight = (size.height - 20.dp.toPx()).coerceAtLeast(1f)
                val cylinderOffsetY = (size.height - cylinderHeight) / 2f
                val ellipseHeight = 22.dp.toPx().coerceAtMost(cylinderHeight * 0.09f)
                val topY = ellipseHeight * 0.45f
                val baseY = cylinderHeight - ellipseHeight * 1.35f
                val stackHeight = (baseY - topY - ellipseHeight * 0.5f).coerceAtLeast(0f)
                val filledHeight = stackHeight * StorageCylinderFillFraction
                var accumulatedHeight = 0f
                var accumulatedSeedHeight = 0f
                var segmentCenterY = cylinderOffsetY + topY
                colors.indices.reversed().forEachIndexed { drawIndex, sourceIndex ->
                    val targetHeight = visualFractions.getOrElse(sourceIndex) { 0f } * filledHeight
                    val seedHeight = targetHeight.coerceAtMost(ellipseHeight * 0.34f)
                    val layerSettle = storageStaggeredProgress(
                        settleProgress.value,
                        drawIndex,
                        colors.size,
                    )
                    val layerFill = storageStaggeredProgress(
                        fillProgress.value,
                        drawIndex,
                        colors.size,
                    )
                    val loadingY = topY + (drawIndex + 1) * (stackHeight / (colors.size.coerceAtLeast(1) + 1f))
                    val collapsedY = baseY - accumulatedSeedHeight - seedHeight
                    val finalY = baseY - accumulatedHeight - targetHeight
                    val layerY = storageLerp(
                        loadingY,
                        storageLerp(collapsedY, finalY, layerFill),
                        layerSettle,
                    )
                    if (sourceIndex == selected) {
                        val visibleHeight = storageLayerVisibleHeight(
                            targetHeight = targetHeight,
                            seedHeight = seedHeight,
                            settleProgress = layerSettle,
                            fillProgress = layerFill,
                        )
                        segmentCenterY = cylinderOffsetY + layerY + visibleHeight * 0.5f
                    }
                    accumulatedHeight += targetHeight
                    accumulatedSeedHeight += seedHeight
                }
                val itemHeight = StorageCategoryRowHeight.toPx()
                val gap = ((cylinderHeight - itemHeight * count) / (count + 1)).coerceAtLeast(0f)
                val rowCenterY = cylinderOffsetY + gap + itemHeight / 2f + selected * (itemHeight + gap)
                val gapWidth = 12.dp.toPx()
                val cylinderSlotWidth = (size.width - gapWidth) * 0.44f
                val cylinderRight = cylinderSlotWidth * 0.89f
                val moduleDotLeft = cylinderSlotWidth + gapWidth
                val elbowX = cylinderRight + (moduleDotLeft - cylinderRight) * 0.45f
                val connectorColor = colors[selected].copy(alpha = 0.52f)
                drawLine(connectorColor, Offset(cylinderRight, segmentCenterY), Offset(elbowX, rowCenterY), 1.25.dp.toPx())
                drawLine(connectorColor, Offset(elbowX, rowCenterY), Offset(moduleDotLeft, rowCenterY), 1.25.dp.toPx())
            }
        }
    }
}

@Composable
private fun StorageCylinder(
    fractions: List<Float>,
    colors: List<Color>,
    settleProgress: Float,
    fillProgress: Float,
    selectedIndex: Int?,
    onSegmentPressed: (Int) -> Unit,
    onSegmentReleased: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalFluxStyle.current.isDark
    val shellCenter = if (isDark) {
        Color.White.copy(alpha = 0.035f)
    } else {
        Color.White.copy(alpha = 0.48f)
    }
    val shellEdge = if (isDark) {
        Color.White.copy(alpha = 0.09f)
    } else {
        Color(0xFFDCE1E8).copy(alpha = 0.46f)
    }
    val shellOutline = if (isDark) {
        Color.White.copy(alpha = 0.16f)
    } else {
        Color(0xFFBFC7D2).copy(alpha = 0.35f)
    }

    val density = LocalDensity.current
    val interactiveModifier = modifier.pointerInput(fractions, settleProgress, fillProgress) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val cylinderHeight = with(density) { 440.dp.toPx() }
            val ellipseHeight = with(density) { 22.dp.toPx() }
                .coerceAtMost(cylinderHeight * 0.09f)
            val topY = ellipseHeight * 0.45f
            val baseY = cylinderHeight - ellipseHeight * 1.35f
            val stackHeight = (baseY - topY - ellipseHeight * 0.5f).coerceAtLeast(0f)
            val filledHeight = stackHeight * StorageCylinderFillFraction

            fun segmentAt(y: Float): Int? {
                var accumulatedHeight = 0f
                var accumulatedSeedHeight = 0f
                var result: Int? = null
                colors.indices.reversed().forEachIndexed { drawIndex, sourceIndex ->
                    if (result != null) return@forEachIndexed
                    val targetHeight = fractions.getOrElse(sourceIndex) { 0f } * filledHeight
                    val seedHeight = targetHeight.coerceAtMost(ellipseHeight * 0.34f)
                    val layerSettle = storageStaggeredProgress(settleProgress, drawIndex, colors.size)
                    val layerFill = storageStaggeredProgress(fillProgress, drawIndex, colors.size)
                    val loadingY = topY + (drawIndex + 1) *
                        (stackHeight / (colors.size.coerceAtLeast(1) + 1f))
                    val collapsedY = baseY - accumulatedSeedHeight - seedHeight
                    val finalY = baseY - accumulatedHeight - targetHeight
                    val layerY = storageLerp(
                        loadingY,
                        storageLerp(collapsedY, finalY, layerFill),
                        layerSettle,
                    )
                    val visibleHeight = storageLayerVisibleHeight(
                        targetHeight = targetHeight,
                        seedHeight = seedHeight,
                        settleProgress = layerSettle,
                        fillProgress = layerFill,
                    )
                    if (visibleHeight > 0.5f && y in layerY..(layerY + visibleHeight)) {
                        result = sourceIndex
                    }
                    accumulatedHeight += targetHeight
                    accumulatedSeedHeight += seedHeight
                }
                return result
            }

            var activeIndex = segmentAt(down.position.y) ?: return@awaitEachGesture
            onSegmentPressed(activeIndex)
            var longPressActivated = false
            val downAt = SystemClock.uptimeMillis()
            try {
                while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) break

                    if (!longPressActivated &&
                        SystemClock.uptimeMillis() - downAt >= viewConfiguration.longPressTimeoutMillis
                    ) {
                        longPressActivated = true
                        change.consume()
                    }
                    if (longPressActivated) {
                        change.consume()
                        val nextIndex = segmentAt(change.position.y)
                        if (nextIndex != null && nextIndex != activeIndex) {
                            activeIndex = nextIndex
                            onSegmentPressed(nextIndex)
                        }
                    }
                }
            } finally {
                onSegmentReleased()
            }
        }
    }

    Canvas(interactiveModifier) {
        val cylinderWidth = size.width * 0.78f
        val left = (size.width - cylinderWidth) / 2f
        val ellipseHeight = 22.dp.toPx().coerceAtMost(size.height * 0.09f)
        val topY = ellipseHeight * 0.45f
        val baseY = size.height - ellipseHeight * 1.35f
        val stackHeight = (baseY - topY - ellipseHeight * 0.5f).coerceAtLeast(0f)
        val outerHeight = (baseY - topY).coerceAtLeast(0f)
        val cornerRadius = ellipseHeight * 0.72f

        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(shellEdge, shellCenter, shellEdge)),
            topLeft = Offset(left, topY),
            size = Size(cylinderWidth, outerHeight),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
        )

        val shellClipPath = Path().apply {
            addRoundRect(
                RoundRect(
                    left = left,
                    top = topY,
                    right = left + cylinderWidth,
                    bottom = topY + outerHeight,
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                ),
            )
        }

        clipPath(shellClipPath) {
            var accumulatedHeight = 0f
            var accumulatedSeedHeight = 0f
            val count = colors.size.coerceAtLeast(1)
            val filledHeight = stackHeight * StorageCylinderFillFraction
            colors.indices.reversed().forEachIndexed { drawIndex, sourceIndex ->
                val color = colors[sourceIndex]
                val targetHeight = fractions.getOrElse(sourceIndex) { 0f } * filledHeight
                val seedHeight = targetHeight.coerceAtMost(ellipseHeight * 0.34f)
                val layerAlpha = if (selectedIndex == null || selectedIndex == sourceIndex) 1f else 0.16f
                val loadingY = topY + (drawIndex + 1) * (stackHeight / (count + 1f))
                val collapsedY = baseY - accumulatedSeedHeight - seedHeight
                val finalY = baseY - accumulatedHeight - targetHeight
                val layerSettle = storageStaggeredProgress(settleProgress, drawIndex, count)
                val layerFill = storageStaggeredProgress(fillProgress, drawIndex, count)
                val entranceAlpha = storageLerp(0.18f, 1f, layerSettle)
                val layerY = storageLerp(
                    loadingY,
                    storageLerp(collapsedY, finalY, layerFill),
                    layerSettle,
                )
                val visibleHeight = storageLayerVisibleHeight(
                    targetHeight = targetHeight,
                    seedHeight = seedHeight,
                    settleProgress = layerSettle,
                    fillProgress = layerFill,
                )
                if (targetHeight > 0.5f && visibleHeight > 0.5f) {
                    val segmentBrush = Brush.horizontalGradient(
                        listOf(
                            color.copy(alpha = color.alpha * 0.82f * layerAlpha * entranceAlpha),
                            color.copy(alpha = color.alpha * layerAlpha * entranceAlpha),
                            color.copy(alpha = color.alpha * 0.72f * layerAlpha * entranceAlpha),
                        ),
                    )
                    drawRect(
                        brush = segmentBrush,
                        topLeft = Offset(left, layerY),
                        size = Size(cylinderWidth, visibleHeight),
                    )
                }
                accumulatedHeight += targetHeight
                accumulatedSeedHeight += seedHeight
            }
        }

        drawRoundRect(
            color = shellOutline,
            topLeft = Offset(left, topY),
            size = Size(cylinderWidth, outerHeight),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

@Composable
private fun StorageCategoryRow(
    color: Color,
    label: String,
    size: String,
    showProgress: Boolean,
    dimmed: Boolean = false,
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val rowModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer { alpha = if (dimmed) 0.18f else 1f }
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
            } else {
                Modifier
            },
        )
    Row(
        modifier = rowModifier.height(StorageCategoryRowHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(if (highlighted) 10.dp else 9.dp)
                .clip(CircleShape)
                .background(if (dimmed) color.copy(alpha = 0.4f) else color),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = size,
                style = MaterialTheme.typography.bodyMedium.merge(TabularFigures),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
        if (showProgress) {
            CircularProgressIndicator(
                modifier = Modifier.size(17.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                strokeWidth = 1.5.dp,
            )
        }
    }
}

/** 动作行：按下即时高亮、无涟漪、无箭头（与 Lumi_Books 一致）。 */
@Composable
private fun StorageActionRow(
    icon: ImageVector?,
    label: String,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val highlight by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 800f),
        label = "storageActionHighlight",
    )
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = highlight))
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (destructive) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = contentColor,
        )
    }
}

/** 已用/上限细进度条（与 Lumi_Books 一致）。 */
@Composable
private fun StorageUsageBar(
    fraction: Float,
    barColor: Color = MaterialTheme.colorScheme.primary,
) {
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = spring(dampingRatio = 1f, stiffness = 250f),
        label = "storageUsageFraction",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp)
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animatedFraction)
                .fillMaxSize()
                .background(barColor),
        )
    }
}
