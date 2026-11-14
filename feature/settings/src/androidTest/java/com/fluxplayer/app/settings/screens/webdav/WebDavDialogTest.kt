package com.fluxplayer.app.settings.screens.webdav

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.core.ui.theme.LocalMediaShell
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WebDavDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun passwordRemainsReachableInShortDialog() {
        var enteredPassword = ""
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply { screenHeightDp = 300 }
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalMediaShell provides true) {
                MaterialTheme {
                    ServerEditDialog(
                        title = "WebDAV",
                        server = WebDavServer("a", "A", "https://example.test", "user", ""),
                        onNameChange = {},
                        onUrlChange = {},
                        onUsernameChange = {},
                        onPasswordChange = { enteredPassword = it },
                        onSave = {},
                        onDismiss = {},
                        onTest = {},
                        isTesting = false,
                        testResult = null,
                    )
                }
            }
        }
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val passwordLabel = context.getString(com.fluxplayer.app.core.ui.R.string.webdav_field_password)
        compose.onNodeWithText(passwordLabel).performScrollTo().assertIsDisplayed().performTextInput("secret")
        compose.runOnIdle { assertEquals("secret", enteredPassword) }
    }
}
