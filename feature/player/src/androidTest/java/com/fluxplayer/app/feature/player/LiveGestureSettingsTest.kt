package com.fluxplayer.app.feature.player

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.fluxplayer.app.core.model.DoubleTapGesture
import com.fluxplayer.app.feature.player.state.ControlsVisibilityState
import com.fluxplayer.app.feature.player.state.TapGestureState
import com.fluxplayer.app.feature.player.state.rememberControlsVisibilityState
import com.fluxplayer.app.feature.player.state.rememberTapGestureState
import java.lang.reflect.Proxy
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@UnstableApi
class LiveGestureSettingsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun changedDoubleTapAndLongPressPreferencesApplyWithoutReopeningPlayer() {
        val fake = FakePlayer()
        val gesture = mutableStateOf(DoubleTapGesture.FAST_FORWARD_AND_REWIND)
        val increment = mutableStateOf(1000L)
        val speed = mutableStateOf(2f)
        lateinit var current: TapGestureState
        compose.setContent {
            val state = rememberTapGestureState(fake.player, gesture.value, increment.value, speed.value)
            SideEffect { current = state }
        }
        compose.runOnIdle {
            current.handleDoubleTap(Offset(90f, 10f), IntSize(100, 100))
            assertEquals(11000L, fake.seekPosition)
            increment.value = 5000L
            speed.value = 3f
        }
        compose.runOnIdle {
            current.handleDoubleTap(Offset(90f, 10f), IntSize(100, 100))
            assertEquals(15000L, fake.seekPosition)
            current.handleLongPress(Offset.Zero)
            assertEquals(3f, fake.speed, 0.001f)
            gesture.value = DoubleTapGesture.PLAY_PAUSE
        }
        compose.runOnIdle {
            assertEquals(1.25f, fake.speed, 0.001f)
            current.handleDoubleTap(Offset(90f, 10f), IntSize(100, 100))
            assertEquals(1, fake.pauses)
        }
    }

    @Test
    fun timeoutChangesKeepLockAndApplyToNextVisibleControls() {
        val fake = FakePlayer()
        val timeout = mutableStateOf(10.seconds)
        lateinit var current: ControlsVisibilityState
        compose.setContent {
            val state = rememberControlsVisibilityState(fake.player, timeout.value)
            SideEffect { current = state }
        }
        compose.runOnIdle {
            current.lockControls()
            timeout.value = 50.milliseconds
        }
        compose.runOnIdle {
            assertTrue(current.controlsLocked)
            current.unlockControls()
        }
        compose.waitUntil(5000) { !current.controlsVisible }
    }

    @Test
    fun reconnectedControllerDoesNotKeepPreviousPlaybackSettingsState() {
        val first = FakePlayer()
        val second = FakePlayer().apply { speed = 2f }
        val active = mutableStateOf(first.player)
        lateinit var current: com.fluxplayer.app.feature.player.state.PlaybackParametersState
        compose.setContent {
            val state = com.fluxplayer.app.feature.player.state.rememberPlaybackParametersState(active.value)
            SideEffect { current = state }
        }
        compose.runOnIdle {
            assertEquals(1.25f, current.speed, 0.001f)
            active.value = second.player
        }
        compose.runOnIdle { assertEquals(2f, current.speed, 0.001f) }
    }

    private class FakePlayer {
        var speed = 1.25f
        var seekPosition = 0L
        var pauses = 0
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { proxy, method, arguments ->
            when (method.name) {
                "getPlaybackParameters" -> PlaybackParameters(speed)
                "isPlaying", "isCurrentMediaItemSeekable" -> true
                "getCurrentPosition" -> 10000L
                "setPlaybackSpeed" -> {
                    speed = arguments!![0] as Float
                    null
                }
                "seekTo" -> {
                    seekPosition = arguments!!.last() as Long
                    null
                }
                "pause" -> {
                    pauses++
                    null
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === arguments?.get(0)
                "toString" -> "FakePlayer"
                else -> null
            }
        } as Player
    }
}
