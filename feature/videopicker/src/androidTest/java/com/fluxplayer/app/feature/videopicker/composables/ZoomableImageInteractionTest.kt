package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ZoomableImageInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun imageSingleTapReachesToolbarCallbackAndDoubleTapKeepsZoomAction() {
        var taps = 0
        var scale = 1f
        compose.setContent {
            ZoomableImage(
                imageUrl = "file:///missing-image-for-gesture-test.jpg",
                headers = emptyMap(),
                modifier = Modifier.size(240.dp).testTag("image"),
                onScaleChanged = { scale = it },
                onTap = { taps++ },
            )
        }
        compose.onNodeWithTag("image").performTouchInput { click() }
        compose.waitUntil(3000) { taps == 1 }
        compose.onNodeWithTag("image").performTouchInput { doubleClick() }
        compose.waitUntil(3000) { scale > 1f }
        compose.runOnIdle { assertEquals(1, taps) }
    }
}
