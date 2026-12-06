package com.fluxplayer.app.feature.player.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fluxplayer.app.core.model.DanmakuConfig
import com.fluxplayer.app.core.model.DanmakuFont
import com.fluxplayer.app.core.ui.components.FluxIcon
import com.fluxplayer.app.core.ui.components.FluxIconButton
import com.fluxplayer.app.core.ui.components.FluxSwitch
import com.fluxplayer.app.core.ui.components.FluxText
import com.fluxplayer.app.feature.player.R
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DanmakuSettingsPage {
    MAIN,
    FONT,
    REFRESH_RATE,
    BLOCK_KEYWORDS,
}

@Composable
fun BoxScope.DanmakuSettingsSheet(
    config: DanmakuConfig,
    onConfigChange: (DanmakuConfig) -> Unit,
    show: Boolean,
) {
    var currentPage by remember { mutableStateOf(DanmakuSettingsPage.MAIN) }

    LaunchedEffect(show) {
        if (!show) {
            currentPage = DanmakuSettingsPage.MAIN
        }
    }

    val title = when (currentPage) {
        DanmakuSettingsPage.MAIN -> stringResource(R.string.danmaku_settings_title)
        DanmakuSettingsPage.FONT -> stringResource(R.string.danmaku_setting_font)
        DanmakuSettingsPage.REFRESH_RATE -> stringResource(R.string.danmaku_setting_refresh_rate)
        DanmakuSettingsPage.BLOCK_KEYWORDS -> stringResource(R.string.danmaku_block_keywords)
    }

    OverlayView(
        show = show,
        title = title,
    ) {
        when (currentPage) {
            DanmakuSettingsPage.MAIN -> DanmakuMainSettingsContent(
                config = config,
                onConfigChange = onConfigChange,
                onNavigate = { currentPage = it },
            )
            DanmakuSettingsPage.FONT -> DanmakuFontPickerContent(
                config = config,
                onConfigChange = onConfigChange,
                onBack = { currentPage = DanmakuSettingsPage.MAIN },
            )
            DanmakuSettingsPage.REFRESH_RATE -> DanmakuRefreshRatePickerContent(
                config = config,
                onConfigChange = onConfigChange,
                onBack = { currentPage = DanmakuSettingsPage.MAIN },
            )
            DanmakuSettingsPage.BLOCK_KEYWORDS -> DanmakuBlockKeywordPageContent(
                keywords = config.blockKeywords,
                onKeywordsChange = { onConfigChange(config.copy(blockKeywords = it)) },
                onBack = { currentPage = DanmakuSettingsPage.MAIN },
            )
        }
    }
}

@Composable
private fun DanmakuMainSettingsContent(
    config: DanmakuConfig,
    onConfigChange: (DanmakuConfig) -> Unit,
    onNavigate: (DanmakuSettingsPage) -> Unit,
) {
    val fpsLabel = DanmakuConfig.FPS_OPTIONS.firstOrNull { it.first == config.targetFps }?.second
        ?: "${config.targetFps}Hz"
    val keywordsSummary = if (config.blockKeywords.isEmpty()) {
        stringResource(R.string.danmaku_block_keywords_empty)
    } else {
        stringResource(R.string.danmaku_block_keywords_count, config.blockKeywords.size)
    }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. 延迟显示
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_setting_delay),
            valueText = formatDelaySeconds(config.timeOffsetMs),
            canDecrease = config.timeOffsetMs > DanmakuConfig.MIN_TIME_OFFSET_MS,
            canIncrease = config.timeOffsetMs < DanmakuConfig.MAX_TIME_OFFSET_MS,
            isDefault = config.timeOffsetMs == DanmakuConfig.DEFAULT_TIME_OFFSET_MS,
            onDecrease = {
                val next = (config.timeOffsetMs - DanmakuConfig.TIME_OFFSET_STEP_MS)
                    .coerceAtLeast(DanmakuConfig.MIN_TIME_OFFSET_MS)
                onConfigChange(config.copy(timeOffsetMs = next))
            },
            onIncrease = {
                val next = (config.timeOffsetMs + DanmakuConfig.TIME_OFFSET_STEP_MS)
                    .coerceAtMost(DanmakuConfig.MAX_TIME_OFFSET_MS)
                onConfigChange(config.copy(timeOffsetMs = next))
            },
            onReset = {
                onConfigChange(config.copy(timeOffsetMs = DanmakuConfig.DEFAULT_TIME_OFFSET_MS))
            },
        )

        // 2. 字体大小
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_setting_font_size),
            valueText = config.fontSize.toString(),
            canDecrease = config.fontSize > DanmakuConfig.MIN_FONT_SIZE,
            canIncrease = config.fontSize < DanmakuConfig.MAX_FONT_SIZE,
            isDefault = config.fontSize == DanmakuConfig.DEFAULT_FONT_SIZE,
            onDecrease = {
                val next = (config.fontSize - DanmakuConfig.FONT_SIZE_STEP)
                    .coerceAtLeast(DanmakuConfig.MIN_FONT_SIZE)
                onConfigChange(config.copy(fontSize = next))
            },
            onIncrease = {
                val next = (config.fontSize + DanmakuConfig.FONT_SIZE_STEP)
                    .coerceAtMost(DanmakuConfig.MAX_FONT_SIZE)
                onConfigChange(config.copy(fontSize = next))
            },
            onReset = {
                onConfigChange(config.copy(fontSize = DanmakuConfig.DEFAULT_FONT_SIZE))
            },
        )

        // 3. 描边大小
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_setting_stroke_width),
            valueText = formatStrokeWidth(config.strokeWidth),
            canDecrease = config.strokeWidth > DanmakuConfig.MIN_STROKE_WIDTH + 0.001f,
            canIncrease = config.strokeWidth < DanmakuConfig.MAX_STROKE_WIDTH - 0.001f,
            isDefault = abs(config.strokeWidth - DanmakuConfig.DEFAULT_STROKE_WIDTH) < 0.001f,
            onDecrease = {
                val next = roundToTenth(
                    (config.strokeWidth - DanmakuConfig.STROKE_WIDTH_STEP)
                        .coerceAtLeast(DanmakuConfig.MIN_STROKE_WIDTH),
                )
                onConfigChange(config.copy(strokeWidth = next))
            },
            onIncrease = {
                val next = roundToTenth(
                    (config.strokeWidth + DanmakuConfig.STROKE_WIDTH_STEP)
                        .coerceAtMost(DanmakuConfig.MAX_STROKE_WIDTH),
                )
                onConfigChange(config.copy(strokeWidth = next))
            },
            onReset = {
                onConfigChange(config.copy(strokeWidth = DanmakuConfig.DEFAULT_STROKE_WIDTH))
            },
        )

        // 4. 间距大小（行间距）
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_setting_spacing),
            valueText = "${(config.spacingScale * 100f).roundToInt()}%",
            canDecrease = config.spacingScale > DanmakuConfig.MIN_SPACING_SCALE + 0.001f,
            canIncrease = config.spacingScale < DanmakuConfig.MAX_SPACING_SCALE - 0.001f,
            isDefault = abs(config.spacingScale - DanmakuConfig.DEFAULT_SPACING_SCALE) < 0.001f,
            onDecrease = {
                val next = roundToTenth(
                    (config.spacingScale - DanmakuConfig.SPACING_SCALE_STEP)
                        .coerceAtLeast(DanmakuConfig.MIN_SPACING_SCALE),
                )
                onConfigChange(config.copy(spacingScale = next))
            },
            onIncrease = {
                val next = roundToTenth(
                    (config.spacingScale + DanmakuConfig.SPACING_SCALE_STEP)
                        .coerceAtMost(DanmakuConfig.MAX_SPACING_SCALE),
                )
                onConfigChange(config.copy(spacingScale = next))
            },
            onReset = {
                onConfigChange(config.copy(spacingScale = DanmakuConfig.DEFAULT_SPACING_SCALE))
            },
        )

        // 5. 弹幕速度
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_speed),
            valueText = "${(config.speed * 100f).roundToInt()}%",
            canDecrease = config.speed > DanmakuConfig.MIN_SPEED + 0.001f,
            canIncrease = config.speed < DanmakuConfig.MAX_SPEED - 0.001f,
            isDefault = abs(config.speed - DanmakuConfig.DEFAULT_SPEED) < 0.001f,
            onDecrease = {
                val next = roundToTenth(
                    (config.speed - DanmakuConfig.SPEED_STEP)
                        .coerceAtLeast(DanmakuConfig.MIN_SPEED),
                )
                onConfigChange(config.copy(speed = next))
            },
            onIncrease = {
                val next = roundToTenth(
                    (config.speed + DanmakuConfig.SPEED_STEP)
                        .coerceAtMost(DanmakuConfig.MAX_SPEED),
                )
                onConfigChange(config.copy(speed = next))
            },
            onReset = {
                onConfigChange(config.copy(speed = DanmakuConfig.DEFAULT_SPEED))
            },
        )

        // 6. 不透明度
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_setting_opacity),
            valueText = "${(config.opacity * 100f).roundToInt()}%",
            canDecrease = config.opacity > DanmakuConfig.MIN_OPACITY + 0.001f,
            canIncrease = config.opacity < DanmakuConfig.MAX_OPACITY - 0.001f,
            isDefault = abs(config.opacity - DanmakuConfig.DEFAULT_OPACITY) < 0.001f,
            onDecrease = {
                val next = roundToTenth(
                    (config.opacity - DanmakuConfig.OPACITY_STEP)
                        .coerceAtLeast(DanmakuConfig.MIN_OPACITY),
                )
                onConfigChange(config.copy(opacity = next))
            },
            onIncrease = {
                val next = roundToTenth(
                    (config.opacity + DanmakuConfig.OPACITY_STEP)
                        .coerceAtMost(DanmakuConfig.MAX_OPACITY),
                )
                onConfigChange(config.copy(opacity = next))
            },
            onReset = {
                onConfigChange(config.copy(opacity = DanmakuConfig.DEFAULT_OPACITY))
            },
        )

        // 7. 弹幕密度
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_setting_density),
            valueText = "${(config.density * 100f).roundToInt()}%",
            canDecrease = config.density > DanmakuConfig.MIN_DENSITY + 0.001f,
            canIncrease = config.density < DanmakuConfig.MAX_DENSITY - 0.001f,
            isDefault = abs(config.density - DanmakuConfig.DEFAULT_DENSITY) < 0.001f,
            onDecrease = {
                val next = roundToTenth(
                    (config.density - DanmakuConfig.DENSITY_STEP)
                        .coerceAtLeast(DanmakuConfig.MIN_DENSITY),
                )
                onConfigChange(config.copy(density = next))
            },
            onIncrease = {
                val next = roundToTenth(
                    (config.density + DanmakuConfig.DENSITY_STEP)
                        .coerceAtMost(DanmakuConfig.MAX_DENSITY),
                )
                onConfigChange(config.copy(density = next))
            },
            onReset = {
                onConfigChange(config.copy(density = DanmakuConfig.DEFAULT_DENSITY))
            },
        )

        // 8. 显示区域
        DanmakuStepperRow(
            label = stringResource(R.string.danmaku_display_area),
            valueText = String.format(Locale.US, "%.1f%%", config.displayAreaRatio * 100f),
            canDecrease = config.displayAreaRatio > DanmakuConfig.MIN_DISPLAY_AREA + 0.001f,
            canIncrease = config.displayAreaRatio < DanmakuConfig.MAX_DISPLAY_AREA - 0.001f,
            isDefault = abs(config.displayAreaRatio - DanmakuConfig.DEFAULT_DISPLAY_AREA) < 0.001f,
            onDecrease = {
                val next = roundToHundredth(
                    (config.displayAreaRatio - DanmakuConfig.DISPLAY_AREA_STEP)
                        .coerceAtLeast(DanmakuConfig.MIN_DISPLAY_AREA),
                )
                onConfigChange(config.copy(displayArea = next))
            },
            onIncrease = {
                val next = roundToHundredth(
                    (config.displayAreaRatio + DanmakuConfig.DISPLAY_AREA_STEP)
                        .coerceAtMost(DanmakuConfig.MAX_DISPLAY_AREA),
                )
                onConfigChange(config.copy(displayArea = next))
            },
            onReset = {
                onConfigChange(config.copy(displayArea = DanmakuConfig.DEFAULT_DISPLAY_AREA))
            },
        )

        // 9. 弹幕字体 / 刷新率 / 屏蔽关键词（统一跳转行样式）
        DanmakuNavigationRow(
            label = stringResource(R.string.danmaku_setting_font),
            valueText = fontDisplayName(config),
            onClick = { onNavigate(DanmakuSettingsPage.FONT) },
        )
        DanmakuNavigationRow(
            label = stringResource(R.string.danmaku_setting_refresh_rate),
            valueText = fpsLabel,
            onClick = { onNavigate(DanmakuSettingsPage.REFRESH_RATE) },
        )
        DanmakuNavigationRow(
            label = stringResource(R.string.danmaku_block_keywords),
            valueText = keywordsSummary,
            onClick = { onNavigate(DanmakuSettingsPage.BLOCK_KEYWORDS) },
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )

        // 10. 弹幕筛选
        FluxText(
            text = stringResource(R.string.danmaku_filter_section),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )

        DanmakuFilterSwitchRow(
            label = stringResource(R.string.danmaku_filter_scroll),
            checked = config.showScrollDanmaku,
            onCheckedChange = { onConfigChange(config.copy(showScrollDanmaku = it)) },
        )
        DanmakuFilterSwitchRow(
            label = stringResource(R.string.danmaku_filter_top),
            checked = config.showTopDanmaku,
            onCheckedChange = { onConfigChange(config.copy(showTopDanmaku = it)) },
        )
        DanmakuFilterSwitchRow(
            label = stringResource(R.string.danmaku_filter_bottom),
            checked = config.showBottomDanmaku,
            onCheckedChange = { onConfigChange(config.copy(showBottomDanmaku = it)) },
        )
    }
}

@Composable
private fun DanmakuNavigationRow(
    label: String,
    valueText: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        FluxText(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 140.dp),
            )
            FluxIcon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun DanmakuSubPageBackRow(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onBack)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FluxIcon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.back),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        FluxText(
            text = stringResource(R.string.back),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun DanmakuStepperRow(
    label: String,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    isDefault: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onReset: () -> Unit,
) {
    val resetDesc = stringResource(R.string.danmaku_reset_setting, label)
    val decDesc = stringResource(R.string.danmaku_decrease_setting, label)
    val incDesc = stringResource(R.string.danmaku_increase_setting, label)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        FluxText(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 48.dp),
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !isDefault, onClick = onReset)
                    .semantics { contentDescription = resetDesc },
            ) {
                FluxIcon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = if (isDefault) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(18.dp),
                )
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(40.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(44.dp)
                            .height(40.dp)
                            .clickable(enabled = canDecrease, onClick = onDecrease)
                            .semantics { contentDescription = decDesc },
                    ) {
                        Text(
                            text = "−",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (canDecrease) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                            },
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(44.dp)
                            .height(40.dp)
                            .clickable(enabled = canIncrease, onClick = onIncrease)
                            .semantics { contentDescription = incDesc },
                    ) {
                        Text(
                            text = "+",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (canIncrease) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DanmakuFilterSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        FluxText(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
        )
        FluxSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun DanmakuFontPickerContent(
    config: DanmakuConfig,
    onConfigChange: (DanmakuConfig) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val importFailedMsg = stringResource(R.string.danmaku_font_import_failed)
    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val importedPath = importCustomFont(context, uri)
        if (importedPath != null) {
            onConfigChange(
                config.copy(
                    fontFamily = DanmakuFont.CUSTOM,
                    customFontPath = importedPath,
                ),
            )
            onBack()
        } else {
            Toast.makeText(context, importFailedMsg, Toast.LENGTH_SHORT).show()
        }
    }

    val presetFonts = listOf(
        DanmakuFont.DEFAULT to stringResource(R.string.danmaku_font_default),
        DanmakuFont.NORMAL to stringResource(R.string.danmaku_font_normal),
        DanmakuFont.SERIF to stringResource(R.string.danmaku_font_serif),
        DanmakuFont.MONOSPACE to stringResource(R.string.danmaku_font_monospace),
    )

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DanmakuSubPageBackRow(onBack = onBack)

        presetFonts.forEach { (font, label) ->
            SelectableOptionRow(
                label = label,
                selected = config.fontFamily == font,
                onClick = {
                    onConfigChange(config.copy(fontFamily = font))
                    onBack()
                },
            )
        }

        val existingCustomFile = config.customFontPath?.let(::File)?.takeIf { it.isFile }
        if (existingCustomFile != null) {
            SelectableOptionRow(
                label = existingCustomFile.nameWithoutExtension,
                selected = config.fontFamily == DanmakuFont.CUSTOM,
                onClick = {
                    onConfigChange(config.copy(fontFamily = DanmakuFont.CUSTOM))
                    onBack()
                },
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*"))
                }
                .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FluxText(
                text = stringResource(R.string.danmaku_font_import),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            FluxIcon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun DanmakuRefreshRatePickerContent(
    config: DanmakuConfig,
    onConfigChange: (DanmakuConfig) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DanmakuSubPageBackRow(onBack = onBack)

        DanmakuConfig.FPS_OPTIONS.forEach { (fps, label) ->
            SelectableOptionRow(
                label = label,
                selected = config.targetFps == fps,
                onClick = {
                    onConfigChange(config.copy(targetFps = fps))
                    onBack()
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DanmakuBlockKeywordPageContent(
    keywords: List<String>,
    onKeywordsChange: (List<String>) -> Unit,
    onBack: () -> Unit,
) {
    var newKeyword by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DanmakuSubPageBackRow(onBack = onBack)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newKeyword,
                onValueChange = { newKeyword = it },
                placeholder = {
                    FluxText(
                        text = stringResource(R.string.danmaku_block_keyword_hint),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            FluxIconButton(
                onClick = {
                    val trimmed = newKeyword.trim()
                    if (trimmed.isNotEmpty() && trimmed !in keywords) {
                        onKeywordsChange(keywords + trimmed)
                        newKeyword = ""
                    }
                },
                enabled = newKeyword.trim().isNotEmpty(),
            ) {
                FluxIcon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.danmaku_add_keyword),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (keywords.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                keywords.forEach { keyword ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onKeywordsChange(keywords - keyword) },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            FluxText(
                                text = keyword,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            FluxIcon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.danmaku_remove_keyword, keyword),
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (selected) {
            FluxIcon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun fontDisplayName(config: DanmakuConfig): String = when (config.fontFamily) {
    DanmakuFont.DEFAULT -> stringResource(R.string.danmaku_font_default)
    DanmakuFont.NORMAL -> stringResource(R.string.danmaku_font_normal)
    DanmakuFont.SERIF -> stringResource(R.string.danmaku_font_serif)
    DanmakuFont.MONOSPACE -> stringResource(R.string.danmaku_font_monospace)
    DanmakuFont.CUSTOM -> config.customFontPath
        ?.let(::File)
        ?.takeIf { it.isFile }
        ?.nameWithoutExtension
        ?: stringResource(R.string.danmaku_font_custom)
}

private fun formatDelaySeconds(offsetMs: Int): String {
    if (offsetMs == 0) return "0 s"
    val seconds = offsetMs / 1000f
    val prefix = if (seconds > 0f) "+" else ""
    val formatted = if (offsetMs % 1000 == 0) {
        seconds.roundToInt().toString()
    } else {
        String.format(Locale.US, "%.1f", seconds)
    }
    return "$prefix$formatted s"
}

private fun formatStrokeWidth(width: Float): String {
    val rounded = roundToTenth(width)
    return if (abs(rounded - rounded.roundToInt()) < 0.001f) {
        rounded.roundToInt().toString()
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
}

private fun roundToTenth(value: Float): Float = (value * 10f).roundToInt() / 10f

private fun roundToHundredth(value: Float): Float = (value * 100f).roundToInt() / 100f

private fun importCustomFont(context: Context, uri: Uri): String? {
    val rawName = queryDisplayName(context, uri) ?: "custom_danmaku_font.ttf"
    val safeName = rawName.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
    val dir = File(context.filesDir, "danmaku_fonts").apply { mkdirs() }
    val target = File(dir, safeName)
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        // 校验字体文件是否可被 Android 解析
        Typeface.createFromFile(target)
        target.absolutePath
    } catch (_: Exception) {
        target.delete()
        null
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()
