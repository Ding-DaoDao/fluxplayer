package com.fluxplayer.app.feature.player.state

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.DisposableEffectResult
import androidx.compose.runtime.DisposableEffectScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.util.Consumer
import androidx.media3.common.Player
import androidx.media3.common.listen
import androidx.media3.common.util.UnstableApi
import com.fluxplayer.app.core.model.ScreenOrientation
import com.fluxplayer.app.feature.player.extensions.isPortrait

@UnstableApi
@Composable
fun rememberRotationState(
    player: Player,
    screenOrientation: ScreenOrientation,
): RotationState {
    val activity = LocalActivity.current as ComponentActivity
    val rotationState = remember(activity, player) {
        RotationState(
            activity = activity,
            player = player,
            screenOrientation = screenOrientation,
        )
    }
    DisposableEffect(rotationState) {
        rotationState.handleListeners(this)
    }
    LaunchedEffect(rotationState) { rotationState.observe() }
    LaunchedEffect(rotationState, screenOrientation) { rotationState.updatePreference(screenOrientation) }
    return rotationState
}

@Stable
class RotationState(
    private val activity: ComponentActivity,
    private val player: Player,
    private var screenOrientation: ScreenOrientation,
) {
    var currentRequestedOrientation: Int by mutableIntStateOf(activity.requestedOrientation)
        private set

    private var hasManualOrientationOverride = false

    fun rotate() {
        hasManualOrientationOverride = true
        activity.requestedOrientation = when (activity.resources.configuration.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    fun handleListeners(disposableEffectScope: DisposableEffectScope): DisposableEffectResult = with(disposableEffectScope) {
        val configurationChangedListener: Consumer<Configuration> = Consumer {
            currentRequestedOrientation = activity.requestedOrientation
        }

        activity.addOnConfigurationChangedListener(configurationChangedListener)

        onDispose {
            activity.removeOnConfigurationChangedListener(configurationChangedListener)
        }
    }

    suspend fun observe() {
        setOrientation()
        player.listen { events ->
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                hasManualOrientationOverride = false
            }
            // Delay rotation until player is ready (buffering complete),
            // avoiding jarring orientation changes during the loading spinner.
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                player.playbackState == Player.STATE_READY
            ) {
                if (!hasManualOrientationOverride &&
                    screenOrientation == ScreenOrientation.VIDEO_ORIENTATION &&
                    player.videoSize.width > 0 &&
                    player.videoSize.height > 0
                ) {
                    activity.requestedOrientation = getVideoBasedOrientation()
                }
            }
        }
    }

    fun updatePreference(preference: ScreenOrientation) {
        if (screenOrientation == preference) return
        screenOrientation = preference
        hasManualOrientationOverride = false
        setOrientation(force = true)
    }

    private fun setOrientation(force: Boolean = false) {
        if (force || activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            activity.requestedOrientation = when (screenOrientation) {
                ScreenOrientation.AUTOMATIC -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
                ScreenOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                ScreenOrientation.LANDSCAPE_REVERSE -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                ScreenOrientation.LANDSCAPE_AUTO -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                ScreenOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                ScreenOrientation.VIDEO_ORIENTATION -> getVideoBasedOrientation()
            }
        }
    }

    private fun getVideoBasedOrientation() = when {
        player.videoSize.width == 0 || player.videoSize.height == 0 -> activity.requestedOrientation
        player.videoSize.isPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
}
