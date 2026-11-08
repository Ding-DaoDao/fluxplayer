package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.VideoSource
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.theme.NextPlayerTheme
import org.junit.Rule
import org.junit.Test

class CloudCompactBrowserTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun everyPlayedVideoDisplaysItsOwnPercentage() {
        compose.setContent {
            NextPlayerTheme(preferences = ApplicationPreferences()) {
                CloudBrowserPanel(
                    items = listOf(WebDavResource("第一集.mp4", "/第一集.mp4", false), WebDavResource("第二集.mp4", "/第二集.mp4", false)),
                    breadcrumbs = listOf("根目录"), isLoading = false, isConfigured = true, error = null, isLoadingMore = false,
                    onItemClick = {}, onBreadcrumbClick = {}, onRefresh = {}, onLoadMore = {}, breadcrumbLabel = { it }, loginContent = {}, cloudProviderKey = "openlist",
                    playbackHistory = listOf(
                        PlaybackHistory("http://127.0.0.1:5244/d/第一集.mp4", "第一集.mp4", VideoSource.OPENLIST, 1, 420, 1000),
                        PlaybackHistory("http://127.0.0.1:5244/d/第二集.mp4", "第二集.mp4", VideoSource.OPENLIST, 2, 730, 1000),
                    ),
                )
            }
        }
        compose.onNodeWithText("已播放 42%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("已播放 73%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("已播放", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun sortingFieldAndDirectionChangeIndependently() {
        compose.setContent {
            var key by remember { mutableStateOf("name:desc") }
            NextPlayerTheme(preferences = ApplicationPreferences()) {
                CloudBrowserPanel(
                    items = emptyList(), breadcrumbs = listOf("根目录"), isLoading = false, isConfigured = true,
                    error = null, isLoadingMore = false, onItemClick = {}, onBreadcrumbClick = {}, onRefresh = {}, onLoadMore = {},
                    breadcrumbLabel = { it }, loginContent = {}, providerName = "WebDAV", sortKey = key, onSortChange = { key = it },
                )
            }
        }
        compose.onNodeWithText("名称").performClick()
        compose.onNodeWithText("修改时间").performClick()
        compose.onNodeWithText("修改时间").assertExists()
        compose.onNodeWithContentDescription("当前降序，切换为升序").performClick()
        compose.onNodeWithContentDescription("当前升序，切换为降序").assertExists()
        compose.onNodeWithText("修改时间").performClick()
        compose.onNodeWithText("大小").performClick()
        compose.onNodeWithContentDescription("当前升序，切换为降序").assertExists()
    }

    @Test
    fun localProviderSupportsCircularSelectionAndExplicitExit() {
        compose.setContent {
            NextPlayerTheme(preferences = ApplicationPreferences()) {
                CloudBrowserPanel(
                    items = listOf(WebDavResource("影视", "/影视", true), WebDavResource("电影.mp4", "/电影.mp4", false)),
                    breadcrumbs = listOf("根目录"), isLoading = false, isConfigured = true, error = null, isLoadingMore = false,
                    onItemClick = {}, onBreadcrumbClick = {}, onRefresh = {}, onLoadMore = {}, breadcrumbLabel = { it }, loginContent = {}, providerName = "OpenList",
                )
            }
        }
        compose.onNodeWithContentDescription("选择：影视").performClick()
        compose.onNodeWithText("已选择 1 项").assertExists()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithContentDescription("选择：电影.mp4").assertIsOn()
        compose.onNodeWithText("取消全选").performClick()
        compose.onNodeWithText("全选").assertDoesNotExist()
        compose.onNodeWithContentDescription("退出多选").assertDoesNotExist()
        compose.onNodeWithText("OpenList").assertExists()
        compose.onNodeWithContentDescription("选择：影视").assertIsOff()
        compose.onNodeWithContentDescription("选择：影视").performClick()
        compose.onNodeWithContentDescription("选择：影视").performClick()
        compose.onNodeWithText("全选").assertDoesNotExist()
        compose.onNodeWithText("OpenList").assertExists()
    }
}
