package com.fluxplayer.app.core.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.theme.LocalFluxColorScheme
import com.fluxplayer.app.core.ui.theme.LocalMediaPreferences
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.fluxplayer.app.core.ui.theme.raisedMediaSheet
import com.fluxplayer.app.core.ui.theme.toFluxColorScheme
import com.kyant.capsule.ContinuousRoundedRectangle

private val LocalRaisedMediaSheet = staticCompositionLocalOf { false }

/**
 * 统一底部抽屉：
 * - 深色模式下自动抬高一层 Surface，纯黑背景也无需描边分界；
 * - 中档停靠（PartiallyExpanded）呈现四周 8dp 内缩的悬浮圆角卡片，拉到全高（Expanded）平滑过渡为贴边全宽。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MediaBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val shapes = MaterialTheme.shapes
    val animationsEnabled = LocalMediaPreferences.current.navAnimationsEnabled
    val alreadyRaised = LocalRaisedMediaSheet.current
    val shouldRaise = !alreadyRaised && colors.surface.luminance() < 0.5f
    val sheetColors = remember(colors, shouldRaise) { colors.raisedMediaSheet(shouldRaise) }
    val fluxColors = remember(sheetColors) { sheetColors.toFluxColorScheme() }

    val isFloatingCard = sheetState.targetValue == SheetValue.PartiallyExpanded
    val floatInset by animateDpAsState(
        targetValue = if (isFloatingCard) 8.dp else 0.dp,
        animationSpec = if (animationsEnabled) spring(dampingRatio = 1f, stiffness = 333f) else spring(stiffness = 10000f),
        label = "media-sheet-float-inset",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isFloatingCard) 36.dp else 0.dp,
        animationSpec = if (animationsEnabled) spring(dampingRatio = 1f, stiffness = 333f) else spring(stiffness = 10000f),
        label = "media-sheet-bottom-corner",
    )
    val sheetShape = ContinuousRoundedRectangle(
        topStart = CornerSize(36.dp),
        topEnd = CornerSize(36.dp),
        bottomEnd = CornerSize(bottomCorner),
        bottomStart = CornerSize(bottomCorner),
    )

    CompositionLocalProvider(LocalRaisedMediaSheet provides true, LocalFluxColorScheme provides fluxColors) {
        MaterialExpressiveTheme(colorScheme = sheetColors, typography = typography, shapes = shapes) {
            ModalBottomSheet(
                onDismissRequest = onDismissRequest,
                sheetState = sheetState,
                modifier = Modifier.padding(horizontal = floatInset, vertical = floatInset),
                shape = sheetShape,
                containerColor = sheetColors.mediaPage,
                contentColor = sheetColors.onSurface,
                tonalElevation = 0.dp,
                dragHandle = { BottomSheetDefaults.DragHandle(color = sheetColors.outline) },
                content = content,
            )
        }
    }
}
