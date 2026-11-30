package com.fluxplayer.app.core.ui.avbox

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.theme.ContinuousDialog
import com.fluxplayer.app.core.ui.theme.mediaBlock
import com.fluxplayer.app.core.ui.theme.mediaCard
import com.fluxplayer.app.core.ui.theme.mediaFloating
import com.fluxplayer.app.core.ui.theme.mediaFloatingContent
import com.fluxplayer.app.core.ui.theme.mediaPage

private const val MockupHeightBudgetRatio = 0.5f

internal const val MockupWideMinWidthDp = 600

private val MockupFramePortrait = DpSize(168.dp, 308.dp)

private val MockupFrameLandscape = DpSize(308.dp, 190.dp)

internal fun phoneMockupLandscape(screenWidthDp: Int, screenHeightDp: Int): Boolean =
    screenWidthDp >= MockupWideMinWidthDp && screenWidthDp > screenHeightDp

internal fun phoneMockupFrame(landscape: Boolean): DpSize =
    if (landscape) MockupFrameLandscape else MockupFramePortrait

private val MockupPadding = 10.dp
private val SourcePillWidth = 70.dp
private val SourcePillHeight = 16.dp
private val SourcePillLogoSize = 10.dp
private val SourcePillTextWidth = 28.dp
private val SourcePillTextHeight = 5.dp
private val TopIconSize = 16.dp
private val TopGap = 8.dp
private val TabRowHeight = 17.dp
private val TabWidth = 20.dp
private val TabBarHeight = 7.dp
private val TabGap = 8.dp
private val TabIndicatorHeight = 2.dp
private val PosterShape = RoundedCornerShape(7.dp)
private val PosterRowGap = 10.dp
private val PosterColumnGap = 5.dp
private const val PosterRowCount = 3
private const val PosterColumnCount = 3
private const val LandscapePosterRowCount = 1
private const val LandscapePosterColumnCount = 5
private val NavHeight = 26.dp
private val DockedNavHeight = 28.dp
private val NavSlotHeight = 22.dp
private val NavInnerPadding = 2.dp
private val NavSlotGap = 2.dp
private val NavIconSize = 9.dp
private val NavLabelWidth = 13.dp
private val NavLabelHeight = 4.dp
private val NavShadow = 4.dp
private const val NavDestinationCount = 4

@Composable
fun PhoneMockupPreview(
    scheme: ColorScheme,
    modifier: Modifier = Modifier,
    floatingBar: Boolean = true,
    liquidGlass: Boolean = false,
    animateTabs: Boolean = true,
    slideTabs: Boolean = true,
) {
    val configuration = LocalConfiguration.current
    val landscape = phoneMockupLandscape(configuration.screenWidthDp, configuration.screenHeightDp)
    val frame = phoneMockupFrame(landscape)
    var selectedTab by remember { mutableIntStateOf(0) }
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val heightBudget = (configuration.screenHeightDp * MockupHeightBudgetRatio).dp
        val scale = minOf(maxWidth / frame.width, heightBudget / frame.height, 0.8f)
        Box(
            modifier = Modifier.size(frame.width * scale, frame.height * scale),
            contentAlignment = Alignment.Center,
        ) {
            PhoneMockupBody(
                landscape = landscape,
                scheme = scheme,
                floatingBar = floatingBar,
                liquidGlass = liquidGlass,
                animateTabs = animateTabs,
                slideTabs = slideTabs,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                modifier = Modifier
                    .requiredSize(frame.width, frame.height)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
            )
        }
    }
}

@Composable
private fun PhoneMockupBody(
    landscape: Boolean,
    scheme: ColorScheme,
    floatingBar: Boolean,
    liquidGlass: Boolean,
    animateTabs: Boolean,
    slideTabs: Boolean,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardColor = scheme.mediaCard
    val ghostColor = scheme.onSurfaceVariant.copy(alpha = 0.45f)
    val isDark = scheme.surface.luminance() < 0.5f
    val glassOn = floatingBar && liquidGlass
    val navBottomClearance = if (floatingBar) 0.dp else DockedNavHeight

    Surface(
        modifier = modifier,
        shape = ContinuousDialog,
        color = scheme.mediaPage,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(MockupPadding)
                    .padding(bottom = navBottomClearance),
            ) {
                MockupHeader(scheme = scheme, cardColor = cardColor, ghostColor = ghostColor)
                Spacer(Modifier.height(TopGap))
                AnimatedContent(
                    targetState = selectedTab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    transitionSpec = {
                        if (!animateTabs) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else if (!slideTabs) {
                            fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                        } else {
                            val dir = if (targetState > initialState) 1 else -1
                            val spec = spring<IntOffset>(dampingRatio = 1f, stiffness = 420f)
                            slideInHorizontally(animationSpec = spec) { dir * it } togetherWith
                                slideOutHorizontally(animationSpec = spec) { -dir * it }
                        }
                    },
                    label = "mockup-tab-page",
                ) { page ->
                    when (page) {
                        0 -> MockupVideoGridPage(landscape, scheme, cardColor, ghostColor)
                        1 -> MockupBrowseListPage(scheme, cardColor, ghostColor)
                        2 -> MockupHistoryPage(scheme, cardColor, ghostColor)
                        else -> MockupSettingsPage(scheme, cardColor, ghostColor)
                    }
                }
            }

            MockupNavBar(
                scheme = scheme,
                floatingBar = floatingBar,
                glassOn = glassOn,
                isDark = isDark,
                ghostColor = ghostColor,
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun MockupHeader(scheme: ColorScheme, cardColor: Color, ghostColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(SourcePillWidth)
                .height(SourcePillHeight)
                .background(cardColor, CircleShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .size(SourcePillLogoSize)
                        .background(scheme.primary, CircleShape),
                )
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .width(SourcePillTextWidth)
                        .height(SourcePillTextHeight)
                        .background(ghostColor, CircleShape),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        repeat(2) { index ->
            if (index > 0) Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(TopIconSize)
                    .background(cardColor, CircleShape),
            )
        }
    }
}

@Composable
private fun MockupVideoGridPage(
    landscape: Boolean,
    scheme: ColorScheme,
    cardColor: Color,
    ghostColor: Color,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TabRowHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TabGap),
        ) {
            Box(
                modifier = Modifier
                    .width(TabWidth)
                    .height(TabBarHeight)
                    .background(scheme.primary, CircleShape),
            )
            repeat(2) {
                Box(
                    modifier = Modifier
                        .width(TabWidth)
                        .height(TabBarHeight)
                        .background(ghostColor, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(1.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(TabWidth)
                    .height(TabIndicatorHeight)
                    .background(scheme.primary, CircleShape),
            )
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(TopGap))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(PosterRowGap),
        ) {
            repeat(if (landscape) LandscapePosterRowCount else PosterRowCount) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PosterColumnGap),
                ) {
                    repeat(if (landscape) LandscapePosterColumnCount else PosterColumnCount) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(3f / 4f)
                                .background(cardColor, PosterShape),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MockupBrowseListPage(scheme: ColorScheme, cardColor: Color, ghostColor: Color) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(5) { idx ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(cardColor)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(
                            if (idx == 0) scheme.primary.copy(alpha = 0.22f) else scheme.mediaBlock,
                            RoundedCornerShape(6.dp),
                        ),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.width(if (idx % 2 == 0) 64.dp else 48.dp).height(5.dp).background(ghostColor, CircleShape))
                    Box(Modifier.width(34.dp).height(4.dp).background(ghostColor.copy(alpha = 0.5f), CircleShape))
                }
            }
        }
    }
}

@Composable
private fun MockupHistoryPage(scheme: ColorScheme, cardColor: Color, ghostColor: Color) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(3) { idx ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(cardColor)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .height(38.dp)
                        .background(scheme.mediaBlock, RoundedCornerShape(8.dp)),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.fillMaxWidth(0.85f).height(5.dp).background(ghostColor, CircleShape))
                    Box(Modifier.fillMaxWidth(0.55f).height(4.dp).background(ghostColor.copy(alpha = 0.5f), CircleShape))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.7f - idx * 0.15f)
                            .height(3.dp)
                            .background(scheme.primary, CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun MockupSettingsPage(scheme: ColorScheme, cardColor: Color, ghostColor: Color) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(2) { group ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(cardColor)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(if (group == 0) 3 else 2) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(if (row == 0) 56.dp else 44.dp).height(5.dp).background(ghostColor, CircleShape))
                        Spacer(Modifier.weight(1f))
                        if (group == 0 && row == 0) {
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(10.dp)
                                    .background(scheme.primary, CircleShape),
                            )
                        } else {
                            Box(Modifier.size(8.dp).background(scheme.mediaBlock, CircleShape))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MockupNavBar(
    scheme: ColorScheme,
    floatingBar: Boolean,
    glassOn: Boolean,
    isDark: Boolean,
    ghostColor: Color,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val barColor = if (glassOn) {
        scheme.mediaFloating.copy(alpha = if (isDark) 0.62f else 0.72f)
    } else {
        scheme.mediaFloating
    }
    val indicatorColor = if (glassOn) {
        scheme.onSurface.copy(alpha = if (isDark) 0.14f else 0.08f)
    } else {
        scheme.mediaFloatingContent
    }
    val rimBorder = if (glassOn) {
        BorderStroke(
            width = 0.75.dp,
            brush = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = if (isDark) 0.24f else 0.55f),
                    Color.White.copy(alpha = 0.06f),
                    Color.White.copy(alpha = if (isDark) 0.14f else 0.30f),
                ),
            ),
        )
    } else {
        null
    }

    val containerModifier = if (floatingBar) {
        modifier
            .padding(MockupPadding)
            .fillMaxWidth()
            .height(NavHeight)
            .shadow(NavShadow, CircleShape)
    } else {
        modifier
            .fillMaxWidth()
            .height(DockedNavHeight)
    }

    Surface(
        modifier = containerModifier,
        shape = if (floatingBar) CircleShape else RoundedCornerShape(0.dp),
        color = barColor,
        border = rimBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = NavInnerPadding),
            horizontalArrangement = Arrangement.spacedBy(NavSlotGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(NavDestinationCount) { index ->
                val isSelected = index == selectedTab
                val inkColor = if (isSelected) scheme.primary else ghostColor
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(NavSlotHeight)
                        .clip(CircleShape)
                        .background(if (isSelected) indicatorColor else Color.Transparent, CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(index) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(NavIconSize)
                                .background(inkColor, CircleShape),
                        )
                        Box(
                            modifier = Modifier
                                .width(NavLabelWidth)
                                .height(NavLabelHeight - 1.dp)
                                .background(inkColor.copy(alpha = if (isSelected) 0.9f else 0.55f), CircleShape),
                        )
                    }
                }
            }
        }
    }
}
