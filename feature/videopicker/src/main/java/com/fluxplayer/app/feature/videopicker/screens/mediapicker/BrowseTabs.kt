package com.fluxplayer.app.feature.videopicker.screens.mediapicker

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.fluxplayer.app.core.data.cloud.CloudShareLink
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.core.ui.R as UiR
import com.fluxplayer.app.core.ui.components.FluxIcon
import com.fluxplayer.app.core.ui.theme.LocalMediaScrollBottomPadding
import com.fluxplayer.app.feature.videopicker.composables.CloudShareClipboard
import com.fluxplayer.app.feature.videopicker.composables.LocalCloudShareLink
import com.fluxplayer.app.feature.videopicker.composables.LocalCloudNavigateBack
import com.fluxplayer.app.feature.videopicker.composables.LocalCloudSelectionChanged
import com.fluxplayer.app.feature.videopicker.persondrive.PersonalDriveBrowserTabContent
import com.fluxplayer.app.feature.videopicker.persondrive.Pan115BrowserViewModel
import com.fluxplayer.app.feature.videopicker.persondrive.XunleiBrowserViewModel
import com.fluxplayer.app.feature.videopicker.guangya.GuangyaBrowserTabContent
import com.fluxplayer.app.feature.videopicker.aliyun.AliyunBrowserTabContent
import com.fluxplayer.app.feature.videopicker.cloud189.C189BrowserTabContent
import com.fluxplayer.app.feature.videopicker.openlist.OpenListBrowserTabContent
import com.fluxplayer.app.feature.videopicker.pan123.Pan123BrowserTabContent
import com.fluxplayer.app.feature.videopicker.quark.QuarkBrowserTabContent
import com.fluxplayer.app.feature.videopicker.quark.QuarkBrowserViewModel
import com.fluxplayer.app.feature.videopicker.quark.UcBrowserViewModel
import com.fluxplayer.app.feature.videopicker.screens.webdav.WebDavBrowserTabContent
import com.fluxplayer.app.feature.videopicker.yun139.Yun139BrowserTabContent
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

data class BrowseProvider(
    val id: String,
    val name: String,
    val desc: String,
    val iconRes: Int,
)

private val defaultProviders = listOf(
    BrowseProvider("openlist", "OpenList", "浏览本地文件服务器", UiR.drawable.ic_provider_openlist),
    BrowseProvider("alipan", "阿里云盘", "阿里云盘文件浏览", UiR.drawable.ic_provider_alipan),
    BrowseProvider("yun139", "移动云盘", "移动云盘文件浏览", UiR.drawable.ic_provider_yun139),
    BrowseProvider("pan123", "123云盘", "123云盘文件浏览", UiR.drawable.ic_provider_pan123),
    BrowseProvider("quark", "夸克网盘", "夸克网盘文件浏览", UiR.drawable.ic_provider_quark),
    BrowseProvider("cloud189", "天翼云盘", "天翼云盘文件浏览", UiR.drawable.ic_provider_cloud189),
    BrowseProvider("pan115", "115 网盘", "115 网盘文件浏览", UiR.drawable.ic_provider_115),
    BrowseProvider("xunlei", "迅雷网盘", "迅雷网盘文件浏览", UiR.drawable.ic_provider_xunlei),
    BrowseProvider("guangya", "光鸭云盘", "光鸭云盘文件浏览", UiR.drawable.ic_provider_guangya),
    BrowseProvider("uc", "UC网盘", "UC网盘文件浏览", UiR.drawable.ic_provider_uc),
)

private fun orderedProviders(providerOrder: List<String>): List<BrowseProvider> {
    if (providerOrder.isEmpty()) return defaultProviders
    val map = defaultProviders.associateBy { it.id }
    val ordered = providerOrder.mapNotNull { map[it] }
    val missing = defaultProviders.filter { it.id !in providerOrder }
    return ordered + missing
}

/** 将 defaultProviders（不含 webdav）与动态 WebDAV 服务器列表合并 */
private fun buildProviderList(
    providerOrder: List<String>,
    webDavServers: List<WebDavServer>,
): List<BrowseProvider> {
    val webdavEntries = webDavServers.map { server ->
        BrowseProvider(
            id = "webdav:${server.id}",
            name = server.name,
            desc = server.url,
            iconRes = UiR.drawable.ic_provider_webdav,
        )
    }
    val allStatic = defaultProviders
    val allEntries = webdavEntries + allStatic
    val map = allEntries.associateBy { it.id }
    if (providerOrder.isEmpty()) return allEntries
    // 按 providerOrder 排序，不在 order 中的放尾部
    val ordered = providerOrder.mapNotNull { map[it] }
    val missing = allEntries.filter { it.id !in providerOrder.toSet() }
    return ordered + missing
}

/**
 * "浏览"页 — 可拖拽排序的垂直列表，每行一个平台（图标 + 名称 + 描述），点击进入对应内容
 */
@Composable
fun BrowseTabs(
    onPlayVideo: (Uri, String?) -> Unit,
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit,
    onSettingsClick: () -> Unit,
    selectedProvider: String?,
    onProviderSelected: (String?) -> Unit,
    onProviderLogoutChanged: ((() -> Unit)?) -> Unit,
    preferences: ApplicationPreferences = ApplicationPreferences(),
    onProviderReordered: (List<String>) -> Unit = {},
    navigateToDirParam: Pair<String, String>? = null,
    onNavigateToDirConsumed: () -> Unit = {},
    webDavServers: List<WebDavServer> = emptyList(),
    onCloudSelectionModeChanged: (String, Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = selectedProvider != null) {
        onProviderSelected(null)
    }

    val context = LocalContext.current
    val clipboard = remember { CloudShareClipboard() }
    var entryShare by remember { mutableStateOf<CloudShareLink?>(null) }

    val duration = if (preferences.navAnimationsEnabled) 280 else 0
    val animTween = tween<IntOffset>(duration, easing = EaseOutCubic)
    val alphaTween = tween<Float>(duration, easing = EaseOutCubic)

    AnimatedContent(
        targetState = selectedProvider,
        modifier = modifier,
        transitionSpec = {
            if (targetState != null) {
                slideInHorizontally(animTween) { it / 4 } + fadeIn(alphaTween) togetherWith
                    slideOutHorizontally(animTween) { -it / 4 } + fadeOut(alphaTween)
            } else {
                slideInHorizontally(animTween) { -it / 4 } + fadeIn(alphaTween) togetherWith
                    slideOutHorizontally(animTween) { it / 4 } + fadeOut(alphaTween)
            }.using(SizeTransform(clip = false))
        },
        label = "BrowseTransition",
    ) { provider ->
        if (provider == null) {
            var items by remember(webDavServers, preferences.providerOrder) {
                mutableStateOf(buildProviderList(preferences.providerOrder, webDavServers))
            }
            val hapticFeedback = LocalHapticFeedback.current
            val lazyListState = rememberLazyListState()
            val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
                val newList = items.toMutableList().apply { add(to.index, removeAt(from.index)) }
                items = newList
                onProviderReordered(newList.map { it.id })
                hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = lazyListState,
                contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 16.dp + LocalMediaScrollBottomPadding.current),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = items, key = { it.id }) { item ->
                    ReorderableItem(state = reorderableState, key = item.id) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .longPressDraggableHandle(),
                            shape = RoundedCornerShape(28.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        entryShare = clipboard.read(context, item.id)
                                        onProviderSelected(item.id)
                                    }
                                    .padding(horizontal = 20.dp, vertical = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // 统一的圆角底托：各家云盘图标形状不一，放进同一轮廓里才整齐。
                                Image(
                                    painter = painterResource(item.iconRes),
                                    contentDescription = item.name,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                                    contentScale = ContentScale.Fit,
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = item.desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FluxIcon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // 已选中平台的内容页
            LaunchedEffect(provider) {
                // 首次组合时网盘面板已接收分享，切换账号时不应再次打开。
                if (entryShare?.provider == provider) entryShare = null
                if (provider == "webdav" || provider.startsWith("webdav:") || provider == "openlist") {
                    onProviderLogoutChanged(null)
                }
            }

            CompositionLocalProvider(
                LocalCloudShareLink provides entryShare?.takeIf { it.provider == provider },
                LocalCloudSelectionChanged provides { active -> onCloudSelectionModeChanged(provider, active) },
                LocalCloudNavigateBack provides { onProviderSelected(null) },
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    when (provider) {
                        "pan115" -> PersonalDriveBrowserTabContent(
                            viewModel = hiltViewModel<Pan115BrowserViewModel>(key = "pan115_browser"),
                            onBackToBrowse = { onProviderSelected(null) },
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                            modifier = Modifier.fillMaxSize(),
                        )
                        "xunlei" -> PersonalDriveBrowserTabContent(
                            viewModel = hiltViewModel<XunleiBrowserViewModel>(key = "xunlei_browser"),
                            onBackToBrowse = { onProviderSelected(null) },
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                            modifier = Modifier.fillMaxSize(),
                        )
                        "guangya" -> GuangyaBrowserTabContent(
                            onBackToBrowse = { onProviderSelected(null) },
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        "alipan" -> AliyunBrowserTabContent(
                            onBackToBrowse = { onProviderSelected(null) },
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        // quark/uc 各自独立 ViewModel 类与实例：各自的客户端、偏好文件、播放鉴权，
                        // 不再靠一个 VM 内部切 driveType（那会把列表和凭据一起带过去）。
                        "quark" -> QuarkBrowserTabContent(
                            onBackToBrowse = { onProviderSelected(null) },
                            viewModel = hiltViewModel<QuarkBrowserViewModel>(key = "quark_browser"),
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        "uc" -> QuarkBrowserTabContent(
                            onBackToBrowse = { onProviderSelected(null) },
                            viewModel = hiltViewModel<UcBrowserViewModel>(key = "uc_browser"),
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        "cloud189" -> C189BrowserTabContent(
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        "pan123" -> Pan123BrowserTabContent(
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        "yun139" -> Yun139BrowserTabContent(
                            onBackToBrowse = { onProviderSelected(null) },
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onLogoutReady = onProviderLogoutChanged,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        "openlist" -> OpenListBrowserTabContent(
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        // 旧格式（历史跳转）—— 不带 serverId，由 ViewModel 内部自动选择第一个服务器
                        "webdav" -> WebDavBrowserTabContent(
                            modifier = Modifier.fillMaxSize(),
                            onPlayVideo = onPlayVideo,
                            onPlayVideos = onPlayVideos,
                            onSettingsClick = onSettingsClick,
                            navigateToDirParam = navigateToDirParam,
                            onNavigateToDirConsumed = onNavigateToDirConsumed,
                        )
                        else -> {
                            // 动态 WebDAV 实例（id 格式: webdav:{serverId}）
                            if (provider.startsWith("webdav:")) {
                                val serverId = provider.removePrefix("webdav:")
                                WebDavBrowserTabContent(
                                    modifier = Modifier.fillMaxSize(),
                                    serverId = serverId,
                                    onPlayVideo = onPlayVideo,
                                    onPlayVideos = onPlayVideos,
                                    onSettingsClick = onSettingsClick,
                                    navigateToDirParam = navigateToDirParam,
                                    onNavigateToDirConsumed = onNavigateToDirConsumed,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
