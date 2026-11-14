package com.fluxplayer.app.feature.player.state

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.common.listen
import com.fluxplayer.app.feature.player.extensions.toggleSystemBars
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun rememberControlsVisibilityState(player: Player, hideAfter: Duration): ControlsVisibilityState {
    val activity = LocalActivity.current
    val coroutineScope = rememberCoroutineScope()
    val controlsVisibilityState = remember(player) { ControlsVisibilityState(player, hideAfter, coroutineScope) }
    LaunchedEffect(controlsVisibilityState) { controlsVisibilityState.observe() }
    LaunchedEffect(controlsVisibilityState, hideAfter) { controlsVisibilityState.updateTimeout(hideAfter) }
    androidx.compose.runtime.DisposableEffect(controlsVisibilityState) {
        onDispose { controlsVisibilityState.dispose() }
    }
    LaunchedEffect(controlsVisibilityState.controlsVisible, controlsVisibilityState.controlsLocked) {
        if (controlsVisibilityState.controlsLocked) {
            activity?.toggleSystemBars(showBars = false)
            return@LaunchedEffect
        }
        if (controlsVisibilityState.controlsVisible) {
            activity?.toggleSystemBars(showBars = true)
        } else {
            activity?.toggleSystemBars(showBars = false)
        }
    }
    return controlsVisibilityState
}

@Stable
class ControlsVisibilityState(
    private val player: Player,
    private var hideAfter: Duration,
    private val scope: CoroutineScope,
) {
    private var autoHideControlsJob: Job? = null

    var controlsVisible: Boolean by mutableStateOf(true)
        private set

    var controlsLocked: Boolean by mutableStateOf(false)
        private set

    /** 当为 true 时，抑制自动隐藏（如速度菜单打开时不自动隐藏控制器） */
    var suppressAutoHide: Boolean = false

    fun showControls(duration: Duration = hideAfter) {
        controlsVisible = true
        autoHideControls(duration)
    }

    fun hideControls() {
        autoHideControlsJob?.cancel()
        controlsVisible = false
    }

    fun toggleControlsVisibility() {
        if (controlsVisible) {
            hideControls()
        } else {
            showControls()
        }
    }

    fun lockControls() {
        controlsLocked = true
    }

    fun unlockControls() {
        controlsLocked = false
        showControls()
    }

    suspend fun observe() {
        player.listen { events ->
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
                if (player.isPlaying) {
                    autoHideControls()
                }
            }
        }
    }

    private fun autoHideControls(duration: Duration = hideAfter) {
        autoHideControlsJob?.cancel()
        autoHideControlsJob = scope.launch {
            delay(duration)
            if (player.isPlaying && !suppressAutoHide) {
                controlsVisible = false
            }
        }
    }

    fun updateTimeout(duration: Duration) {
        hideAfter = duration
        if (controlsVisible && !controlsLocked) autoHideControls()
    }

    fun dispose() {
        autoHideControlsJob?.cancel()
    }
}
