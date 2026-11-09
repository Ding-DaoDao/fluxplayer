package com.fluxplayer.app.feature.videopicker.cloudlogin

import android.widget.ImageButton
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import org.hamcrest.Matchers.allOf
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** 验证真正的 Activity 结果返回，不能仅用登录页内的局部 BackHandler 代替。 */
class CloudWebLoginWindowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun nativeBackButtonReturnsToBrowseWithoutFinishingHost() {
        var cancelled by mutableStateOf(false)
        compose.setContent {
            if (cancelled) Text("浏览首页") else {
                val state = remember { CloudLoginLaunchState() }
                CloudWebLoginLauncher("guangya", state, onBackToBrowse = { cancelled = true }, onCredentials = { true })
            }
        }
        onView(allOf(withContentDescription("返回浏览"), isAssignableFrom(ImageButton::class.java))).perform(click())
        compose.waitUntil(10000) { cancelled }
        compose.onNodeWithText("浏览首页").assertExists()
        compose.runOnIdle { assertFalse(compose.activity.isFinishing) }
    }

    @Test fun systemBackClosesOnlyNativeLoginWindow() {
        var cancelled by mutableStateOf(false)
        compose.setContent {
            if (cancelled) Text("浏览首页") else {
                val state = remember { CloudLoginLaunchState() }
                CloudWebLoginLauncher("alipan", state, onBackToBrowse = { cancelled = true }, onCredentials = { true })
            }
        }
        onView(allOf(withContentDescription("返回浏览"), isAssignableFrom(ImageButton::class.java))).check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
        pressBack()
        compose.waitUntil(10000) { cancelled }
        compose.onNodeWithText("浏览首页").assertExists()
        compose.runOnIdle { assertFalse(compose.activity.isFinishing) }
    }
}
