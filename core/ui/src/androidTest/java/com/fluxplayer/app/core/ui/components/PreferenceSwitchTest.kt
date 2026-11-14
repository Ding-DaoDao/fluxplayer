package com.fluxplayer.app.core.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PreferenceSwitchTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun exposesOneNamedSwitchAndOneAction() {
        var clicks = 0
        compose.setContent {
            MaterialTheme { PreferenceSwitch(title = "History", isChecked = true, onClick = { clicks++ }) }
        }
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertCountEquals(1)
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNodeWithContentDescription("History").assertIsOn().performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun disabledSwitchKeepsNameAndStateWithoutAction() {
        compose.setContent {
            MaterialTheme { PreferenceSwitch(title = "History", isChecked = false, enabled = false) }
        }
        compose.onNodeWithContentDescription("History").assertIsOff().assertIsNotEnabled()
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
