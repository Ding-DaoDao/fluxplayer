package com.fluxplayer.app.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.R as coreUiR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ListeningPlayerAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun sliderSupportsAccessibleProgressAndKeyboardAdjustment() {
        var saved = 1f
        compose.setContent {
            AudioPlayerTheme {
                val value = remember { mutableFloatStateOf(1f) }
                CompactSlider(
                    value = value.floatValue,
                    onValueChange = {
                        value.floatValue = it
                        saved = it
                    },
                    onValueChangeFinished = {},
                    valueRange = 0.5f..4f,
                    steps = 69,
                    label = stringResource(coreUiR.string.select_playback_speed),
                    modifier = Modifier.testTag("speed-slider"),
                )
            }
        }
        val slider = compose.onNodeWithTag("speed-slider")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        compose.runOnIdle { assertEquals(2f, saved, 0.01f) }
        slider.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        slider.performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertTrue(saved > 2f) }
    }

    @Test
    fun shortViewportKeepsBottomControlReachable() {
        checkScrollableLayout(fontScale = 1f)
    }

    @Test
    fun largeFontKeepsBottomControlReachable() {
        checkScrollableLayout(fontScale = 2f)
    }

    private fun checkScrollableLayout(fontScale: Float) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AudioPlayerTheme {
                    Box(Modifier.size(320.dp, 300.dp)) {
                        PlaybackPageLayout { compact ->
                            Text(if (compact) "紧凑布局" else "标准布局")
                            Spacer(Modifier.height(600.dp))
                            TextButton(onClick = {}) { Text("底部播放控制") }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("紧凑布局").assertIsDisplayed()
        compose.onNodeWithText("底部播放控制").performScrollTo().assertIsDisplayed()
    }
}
