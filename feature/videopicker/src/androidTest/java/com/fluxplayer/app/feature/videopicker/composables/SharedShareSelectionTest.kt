package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.ui.theme.NextPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SharedShareSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun changingSourceDirectoryDoesNotSelectFileAtSameIndex() {
        val items = mutableStateOf(listOf(file("parent-file", "父目录文件.mp4")))
        val directory = mutableStateOf("share:parent")
        showDialog(items, directory)

        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[0].performClick().assertIsOn()
        compose.onNodeWithText("转存 (1)").assertIsEnabled()

        compose.runOnIdle {
            directory.value = "share:child"
            items.value = listOf(file("child-file", "子目录文件.mp4"))
        }

        compose.onNodeWithText("子目录文件.mp4", useUnmergedTree = true).assertExists()
        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[0].assertIsOff()
        compose.onNodeWithText("转存 (0)").assertIsNotEnabled()
    }

    @Test
    fun reorderingSameDirectoryPreservesSelectedFileAndSavesItsNewIndex() {
        val first = file("file-a", "文件甲.mp4")
        val second = file("file-b", "文件乙.mp4")
        val items = mutableStateOf(listOf(first, second))
        val directory = mutableStateOf("share:parent")
        var saved = emptySet<Int>()
        showDialog(items, directory) { saved = it }

        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[0].performClick().assertIsOn()
        compose.runOnIdle { items.value = listOf(second, first) }

        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[0].assertIsOff()
        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[1].assertIsOn()
        compose.onNodeWithText("转存 (1)").performClick()
        compose.runOnIdle { assertEquals(setOf(1), saved) }
    }

    private fun showDialog(
        items: State<List<WebDavResource>>,
        directory: State<String>,
        onSave: (Set<Int>) -> Unit = {},
    ) {
        compose.setContent {
            NextPlayerTheme(preferences = ApplicationPreferences()) {
                SharedShareBrowseDialog(
                    title = "分享选择回归测试",
                    items = items.value,
                    sourceDirectoryKey = directory.value,
                    targetBreadcrumbs = listOf("根目录"),
                    breadcrumbLabel = { it },
                    isLoading = false,
                    canNavigateUp = false,
                    subtitleProvider = { "" },
                    onItemClick = {},
                    onSaveSelected = onSave,
                    onBack = {},
                    onChangeTarget = {},
                    onDismiss = {},
                )
            }
        }
    }

    private fun file(path: String, name: String) = WebDavResource(name, path, false)
}
