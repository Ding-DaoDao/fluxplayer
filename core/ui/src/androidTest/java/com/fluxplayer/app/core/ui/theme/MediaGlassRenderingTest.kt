package com.fluxplayer.app.core.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.ui.components.FullWidthNavBar
import com.fluxplayer.app.core.ui.components.NextSwitch
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class MediaGlassRenderingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun controlsUseSeparateSourceAndReleaseItWhenDisabled() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val enabled = mutableStateOf(true)
        var outer: Backdrop? = null
        var inner: Backdrop? = null
        var contentState: Any? = null
        var previousContentState: Any? = null
        compose.setContent {
            val fullPage = rememberLayerBackdrop()
            CompositionLocalProvider(
                LocalMediaShell provides true,
                LocalMediaPreferences provides ApplicationPreferences(glassControlsEnabled = enabled.value),
                LocalMediaBackdrop provides fullPage,
            ) {
                MediaControlsBackdrop(Color.White) {
                    val remembered = remember { Any() }
                    NextSwitch(checked = true, onCheckedChange = null)
                    val controls = LocalMediaBackdrop.current
                    SideEffect {
                        outer = fullPage
                        inner = controls
                        contentState = remembered
                    }
                }
            }
        }
        compose.runOnIdle {
            assertNotNull(inner)
            assertNotSame(outer, inner)
            previousContentState = contentState
            enabled.value = false
        }
        compose.runOnIdle {
            assertNull(inner)
            assertSame(previousContentState, contentState)
        }
    }

    @Test
    fun fullWidthNavigationPaintsItsRequestedBackground() {
        val background = Color(0xFF23699A)
        compose.setContent {
            MaterialTheme {
                FullWidthNavBar(emptyList(), 0, {}, Modifier.testTag("navigation"), containerColor = background)
            }
        }
        val pixel = compose.onNodeWithTag("navigation").captureToImage().toPixelMap()[10, 10]
        assertEquals(background.red, pixel.red, 0.01f)
        assertEquals(background.green, pixel.green, 0.01f)
        assertEquals(background.blue, pixel.blue, 0.01f)
    }
}
