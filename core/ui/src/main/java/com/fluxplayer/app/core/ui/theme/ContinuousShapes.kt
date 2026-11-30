package com.fluxplayer.app.core.ui.theme

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.capsule.ContinuousRoundedRectangle

val ContinuousSheetTop: Shape = ContinuousRoundedRectangle(
    topStart = CornerSize(36.dp),
    topEnd = CornerSize(36.dp),
    bottomEnd = CornerSize(0.dp),
    bottomStart = CornerSize(0.dp),
)

val ContinuousSheetStart: Shape = ContinuousRoundedRectangle(
    topStart = CornerSize(36.dp),
    topEnd = CornerSize(0.dp),
    bottomEnd = CornerSize(0.dp),
    bottomStart = CornerSize(36.dp),
)

val ContinuousFloatingSheet: Shape = ContinuousRoundedRectangle(36.dp)

val ContinuousDialog: Shape = ContinuousRoundedRectangle(34.dp)

val ContinuousMenuContainer: Shape = ContinuousRoundedRectangle(22.dp)

val ContinuousMenuItem: Shape = ContinuousRoundedRectangle(18.dp)

val ContinuousPlayerPanel: Shape = ContinuousRoundedRectangle(32.dp)

val ContinuousCard: Shape = ContinuousRoundedRectangle(24.dp)

val ContinuousTile: Shape = ContinuousRoundedRectangle(16.dp)

fun continuousSegmentedShape(
    isFirst: Boolean,
    isLast: Boolean,
    outerRadius: Dp = 32.dp,
    innerRadius: Dp = 4.dp,
): Shape = ContinuousRoundedRectangle(
    topStart = CornerSize(if (isFirst) outerRadius else innerRadius),
    topEnd = CornerSize(if (isFirst) outerRadius else innerRadius),
    bottomEnd = CornerSize(if (isLast) outerRadius else innerRadius),
    bottomStart = CornerSize(if (isLast) outerRadius else innerRadius),
)
