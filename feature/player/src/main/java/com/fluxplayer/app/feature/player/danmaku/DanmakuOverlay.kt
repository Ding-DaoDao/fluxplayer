package com.fluxplayer.app.feature.player.danmaku

import android.graphics.Typeface
import android.util.Log
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.fluxplayer.app.core.model.DanmakuConfig
import com.fluxplayer.app.core.model.DanmakuFont
import java.io.File

private const val TAG = "DanmakuOverlay"
private const val BASE_TRACK_SPACING_DP = 8f

private fun resolveDanmakuTypeface(font: DanmakuFont, customFontPath: String?): Typeface = when (font) {
    DanmakuFont.DEFAULT -> Typeface.DEFAULT_BOLD
    DanmakuFont.NORMAL -> Typeface.DEFAULT
    DanmakuFont.SERIF -> Typeface.SERIF
    DanmakuFont.MONOSPACE -> Typeface.MONOSPACE
    DanmakuFont.CUSTOM -> {
        val file = customFontPath?.let(::File)
        if (file != null && file.isFile) {
            runCatching { Typeface.createFromFile(file) }.getOrDefault(Typeface.DEFAULT_BOLD)
        } else {
            Typeface.DEFAULT_BOLD
        }
    }
}

private fun applyDanmakuConfig(
    view: DanmakuView,
    config: DanmakuConfig,
    density: Float,
    updateTypeface: Boolean,
) {
    view.danmakuOpacity = config.opacity
    view.speedMultiplier = config.speed
    view.timeOffsetMs = config.timeOffsetMs.toLong()
    view.strokeWidthDp = config.strokeWidth
    view.spacingScale = config.spacingScale
    view.trackSpacingPx = (BASE_TRACK_SPACING_DP * config.spacingScale * density).toInt()
    view.targetFps = config.targetFps
    view.bottomMargin = (config.bottomSafeAreaPx * density).toInt()
    view.maxActiveDanmaku = config.maxDanmakuCount
    view.displayDensity = density
    view.danmakuDensity = config.density
    view.blockKeywords = config.blockKeywords
    view.displayMode = config.displayMode
    view.displayAreaRatio = config.displayAreaRatio
    view.baseFontSizePx = config.fontSize * density
    view.showScrollDanmaku = config.showScrollDanmaku
    view.showTopDanmaku = config.showTopDanmaku
    view.showBottomDanmaku = config.showBottomDanmaku
    if (updateTypeface) {
        view.danmakuTypeface = resolveDanmakuTypeface(config.fontFamily, config.customFontPath)
    }
}

/**
 * 弹幕叠加层 Composable。
 *
 * 使用自定义 [DanmakuView]（SurfaceView）渲染弹幕，取代 DFM DanmakuTextureView。
 */
@Composable
fun DanmakuOverlay(
    player: Player?,
    danmakuList: List<Danmaku>?,
    config: DanmakuConfig,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onController: ((DanmakuController) -> Unit)? = null,
    onMediaItemTransitioned: ((Int) -> Unit)? = null,
) {
    var danmakuView by remember { mutableStateOf<DanmakuView?>(null) }
    var controller by remember { mutableStateOf<DanmakuController?>(null) }
    var lastAppliedConfig by remember { mutableStateOf<DanmakuConfig?>(null) }

    // 获取 density（remember 内初始化，避免每次重组都写入 state）
    val context = LocalContext.current
    val density = remember(context) { context.resources.displayMetrics.density }
    val latestPlayer by rememberUpdatedState(player)
    val latestDanmakuList by rememberUpdatedState(danmakuList)
    val latestEnabled by rememberUpdatedState(enabled)

    // disabled 时也保持 View 实例（用 visibility 控制），避免反复重建
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val d = ctx.resources.displayMetrics.density
            val view = DanmakuView(ctx).apply {
                applyDanmakuConfig(this, config, d, updateTypeface = true)
                setZOrderMediaOverlay(true)
            }

            val ctrl = DanmakuController(view, onMediaItemTransitioned = onMediaItemTransitioned)
            controller = ctrl
            view.setTag(ctrl)
            onController?.invoke(ctrl)

            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    view.post {
                        if (!latestEnabled) return@post
                        val currentPlayer = latestPlayer ?: return@post
                        val currentList = latestDanmakuList ?: return@post
                        Log.d(TAG, "View attached, loading ${currentList.size} danmaku items")
                        // 从 tag 取最新数据
                        val latestCtl = view.getTag() as? DanmakuController ?: ctrl
                        latestCtl.loadDanmaku(
                            player = currentPlayer,
                            list = currentList,
                        )
                    }
                }
                override fun onViewDetachedFromWindow(v: View) {
                    ctrl.release()
                }
            })

            danmakuView = view
            lastAppliedConfig = config
            view
        },
        update = { view ->
            if (lastAppliedConfig != config) {
                val typefaceChanged = lastAppliedConfig == null ||
                    lastAppliedConfig?.fontFamily != config.fontFamily ||
                    lastAppliedConfig?.customFontPath != config.customFontPath
                applyDanmakuConfig(view, config, density, updateTypeface = typefaceChanged)
                lastAppliedConfig = config
                // 配置变化后重新计算轨道
                view.post { view.reconfigure() }
            }

            // 根据 enabled 控制 visibility
            view.visibility = if (enabled && danmakuList != null) View.VISIBLE else View.GONE

            // 从 View tag 取 Controller（避免 Compose state 时序问题）
            val latestCtl = view.getTag() as? DanmakuController ?: controller
            if (latestCtl != null && player != null && enabled && danmakuList != null) {
                Log.d(TAG, "update: calling loadDanmaku (list=${danmakuList.size}, player=$player)")
                latestCtl.loadDanmaku(player, danmakuList)
            }
        },
    )

    DisposableEffect(Unit) {
        onDispose {
            Log.d(TAG, "Disposing DanmakuOverlay permanently")
            controller?.suppressTransitions = true  // 先抑制回调，防止退出时 ExoPlayer 触发切集
            controller?.release()
            controller = null
            danmakuView = null
        }
    }
}
