package com.fluxplayer.app.feature.videopicker.composables

import android.view.KeyEvent
import android.webkit.WebView
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CloudLoginNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun visibleBackButtonReturnsToBrowse() {
        var calls = 0
        compose.setContent { CloudLoginNavigation("光鸭云盘登录") { calls++ } }
        compose.onNodeWithText("返回浏览").performClick()
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun systemBackIsConsumedByLoginPage() {
        var calls = 0
        var dispatcher: OnBackPressedDispatcher? = null
        compose.setContent {
            val owner = LocalOnBackPressedDispatcherOwner.current
            SideEffect { dispatcher = owner?.onBackPressedDispatcher }
            CloudLoginNavigation("阿里云盘登录") { calls++ }
        }
        compose.runOnIdle { checkNotNull(dispatcher).onBackPressed() }
        compose.runOnIdle { assertEquals(1, calls) }
        compose.onNodeWithText("阿里云盘登录").assertExists()
    }

    @Test fun webViewHardwareBackExitsExactlyOnce() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val web = WebView(InstrumentationRegistry.getInstrumentation().targetContext)
            var calls = 0
            try {
                web.routeLoginBackToBrowse { calls++ }
                assertTrue(web.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
                assertEquals(0, calls)
                assertTrue(web.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)))
                assertEquals(1, calls)
            } finally {
                web.setOnKeyListener(null)
                web.destroy()
            }
        }
    }

    @Test fun canceledHardwareBackDoesNotLeaveLogin() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val web = WebView(InstrumentationRegistry.getInstrumentation().targetContext)
            var calls = 0
            try {
                web.routeLoginBackToBrowse { calls++ }
                val canceled = KeyEvent.changeFlags(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK), KeyEvent.FLAG_CANCELED)
                assertTrue(web.dispatchKeyEvent(canceled))
                assertEquals(0, calls)
            } finally {
                web.setOnKeyListener(null)
                web.destroy()
            }
        }
    }
}
