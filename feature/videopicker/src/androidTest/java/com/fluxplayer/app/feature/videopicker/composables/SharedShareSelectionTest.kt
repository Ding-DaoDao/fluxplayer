package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.material3.Button
import androidx.compose.material3.Text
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
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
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
        val first = file("file-a", "A.mp4")
        val second = file("file-b", "B.mp4")
        val items = mutableStateOf(listOf(first, second))
        val directory = mutableStateOf("share:parent")
        var saved = emptySet<Int>()
        showDialog(items, directory) { saved = it }

        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[0].performClick().assertIsOn()
        compose.runOnIdle { items.value = listOf(second, first) }

        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[0].assertIsOn()
        compose.onAllNodes(isToggleable(), useUnmergedTree = true)[1].assertIsOff()
        compose.onNodeWithText("转存 (1)").performClick()
        compose.runOnIdle { assertEquals(setOf(1), saved) }
    }

    private fun showDialog(
        items: State<List<CloudRemoteFile>>,
        directory: State<String>,
        onSave: (Set<Int>) -> Unit = {},
    ) {
        compose.setContent {
            NextPlayerTheme(preferences = ApplicationPreferences()) {
                CloudDirectoryDialog(
                    title = "分享选择回归测试",
                    resources = items.value.browserResources(),
                    path = listOf(directory.value to "根目录"),
                    busy = false,
                    message = "",
                    selectable = true,
                    onNavigate = {},
                    onClose = {},
                    onStop = {},
                    bottomBar = { selection ->
                        Button(enabled = selection.active, onClick = {
                            onSave(items.value.indices.filter { selection.containsPath(items.value[it].id) }.toSet())
                        }) { Text("转存 (${selection.count})") }
                    },
                )
            }
        }
    }

    private fun file(path: String, name: String) = CloudRemoteFile(path, name, false)
}
