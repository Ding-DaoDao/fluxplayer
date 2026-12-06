package com.fluxplayer.app.feature.player.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.fluxplayer.app.feature.player.extensions.detectCustomHorizontalDragGestures
import com.fluxplayer.app.feature.player.extensions.detectCustomTransformGestures
import com.fluxplayer.app.feature.player.extensions.detectCustomVerticalDragGestures
import com.fluxplayer.app.feature.player.state.ControlsVisibilityState
import com.fluxplayer.app.feature.player.state.PictureInPictureState
import com.fluxplayer.app.feature.player.state.SeekGestureState
import com.fluxplayer.app.feature.player.state.TapGestureState
import com.fluxplayer.app.feature.player.state.VideoZoomAndContentScaleState
import com.fluxplayer.app.feature.player.state.VolumeAndBrightnessGestureState

@Composable
fun PlayerGestures(
    modifier: Modifier = Modifier,
    controlsVisibilityState: ControlsVisibilityState,
    tapGestureState: TapGestureState,
    pictureInPictureState: PictureInPictureState,
    seekGestureState: SeekGestureState,
    videoZoomAndContentScaleState: VideoZoomAndContentScaleState,
    volumeAndBrightnessGestureState: VolumeAndBrightnessGestureState,
) {
    BoxWithConstraints {
        Box(
            modifier = modifier
                .fillMaxSize()
                .pointerInput(tapGestureState, controlsVisibilityState, pictureInPictureState, pictureInPictureState.isInPictureInPictureMode) {
                    if (pictureInPictureState.isInPictureInPictureMode) return@pointerInput

                    detectTapGestures(
                        onTap = {
                            if (tapGestureState.seekMillis != 0L) return@detectTapGestures
                            controlsVisibilityState.toggleControlsVisibility()
                        },
                        onDoubleTap = {
                            if (controlsVisibilityState.controlsLocked) return@detectTapGestures
                            tapGestureState.handleDoubleTap(offset = it, size = size)
                        },
                        onPress = {
                            try {
                                tryAwaitRelease()
                            } finally {
                                tapGestureState.handleOnLongPressRelease()
                            }
                        },
                        onLongPress = {
                            if (controlsVisibilityState.controlsLocked) return@detectTapGestures
                            tapGestureState.handleLongPress(offset = it)
                        },
                    )
                }
                .pointerInput(
                    seekGestureState,
                    tapGestureState,
                    controlsVisibilityState.controlsLocked,
                    pictureInPictureState,
                    pictureInPictureState.isInPictureInPictureMode,
                ) {
                    if (controlsVisibilityState.controlsLocked) return@pointerInput
                    if (pictureInPictureState.isInPictureInPictureMode) return@pointerInput

                    detectCustomHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (tapGestureState.isLongPressGestureInAction) return@detectCustomHorizontalDragGestures
                            seekGestureState.onDragStart(offset)
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            if (tapGestureState.isLongPressGestureInAction) {
                                if (seekGestureState.isSeeking) seekGestureState.onDragEnd()
                                return@detectCustomHorizontalDragGestures
                            }
                            seekGestureState.onDrag(change, dragAmount)
                        },
                        onDragCancel = seekGestureState::onDragEnd,
                        onDragEnd = seekGestureState::onDragEnd,
                    )
                }
                .pointerInput(
                    volumeAndBrightnessGestureState,
                    tapGestureState,
                    controlsVisibilityState.controlsLocked,
                    pictureInPictureState,
                    pictureInPictureState.isInPictureInPictureMode,
                ) {
                    if (controlsVisibilityState.controlsLocked) return@pointerInput
                    if (pictureInPictureState.isInPictureInPictureMode) return@pointerInput

                    detectCustomVerticalDragGestures(
                        onDragStart = { offset ->
                            if (tapGestureState.isLongPressGestureInAction) return@detectCustomVerticalDragGestures
                            volumeAndBrightnessGestureState.onDragStart(offset, size)
                        },
                        onVerticalDrag = { change, dragAmount ->
                            if (tapGestureState.isLongPressGestureInAction) {
                                if (volumeAndBrightnessGestureState.activeGesture != null) {
                                    volumeAndBrightnessGestureState.onDragEnd()
                                }
                                return@detectCustomVerticalDragGestures
                            }
                            volumeAndBrightnessGestureState.onDrag(change, dragAmount)
                        },
                        onDragCancel = volumeAndBrightnessGestureState::onDragEnd,
                        onDragEnd = volumeAndBrightnessGestureState::onDragEnd,
                    )
                }
                .pointerInput(
                    videoZoomAndContentScaleState,
                    tapGestureState,
                    controlsVisibilityState.controlsLocked,
                    pictureInPictureState,
                    pictureInPictureState.isInPictureInPictureMode,
                ) {
                    if (controlsVisibilityState.controlsLocked) return@pointerInput
                    if (pictureInPictureState.isInPictureInPictureMode) return@pointerInput

                    detectCustomTransformGestures(
                        onGesture = { _, panChange, zoomChange, _ ->
                            if (tapGestureState.isLongPressGestureInAction) return@detectCustomTransformGestures
                            videoZoomAndContentScaleState.onZoomPanGesture(
                                constraints = this@BoxWithConstraints.constraints,
                                panChange = panChange,
                                zoomChange = zoomChange,
                            )
                        },
                        onGestureEnd = {
                            videoZoomAndContentScaleState.onZoomPanGestureEnd()
                        },
                    )
                },
        )
    }
}
