package com.fluxplayer.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DanmakuFont {
    DEFAULT,
    NORMAL,
    SERIF,
    MONOSPACE,
    CUSTOM,
}

@Serializable
data class DanmakuConfig(
    val enabled: Boolean = false,
    /** 不透明度 0.1~1.0，默认 1.0（100%） */
    val opacity: Float = DEFAULT_OPACITY,
    /** 字体大小（dp 基准，默认 18） */
    val fontSize: Int = DEFAULT_FONT_SIZE,
    /** 描边大小（dp，0.0~5.0，默认 1.5） */
    val strokeWidth: Float = DEFAULT_STROKE_WIDTH,
    /** 间距比例（0.0~2.0，默认 1.0 即 100%，同时控制行距与同轨水平间距） */
    val spacingScale: Float = DEFAULT_SPACING_SCALE,
    /** 显示区域比例（0.05~1.0，默认 0.35 即 35.0%） */
    val displayArea: Float = DEFAULT_DISPLAY_AREA,
    /** 旧版显示模式（保留用于兼容已持久化的配置） */
    val displayMode: Int = 5,
    /** 速度倍率（0.5~2.0，默认 1.0 即 100%） */
    val speed: Float = DEFAULT_SPEED,
    /** 时间轴偏移毫秒（负=提前，正=延后），默认 0 */
    val timeOffsetMs: Int = DEFAULT_TIME_OFFSET_MS,
    /** 旧版轨道间距（dp），保留用于兼容 */
    val trackSpacingDp: Int = 5,
    /** 弹幕字体 */
    val fontFamily: DanmakuFont = DanmakuFont.DEFAULT,
    /** 自定义字体本地文件路径（当 fontFamily == CUSTOM 时生效） */
    val customFontPath: String? = null,
    /** 是否显示浮动（滚动）弹幕 */
    val showScrollDanmaku: Boolean = true,
    /** 是否显示顶部弹幕 */
    val showTopDanmaku: Boolean = true,
    /** 是否显示底部弹幕 */
    val showBottomDanmaku: Boolean = true,
    /** 底部安全区域高度（dp），控制栏区域弹幕不进入 */
    val bottomSafeAreaPx: Int = 100,
    /** 同屏最大活跃弹幕数，超出的自动丢弃 */
    val maxDanmakuCount: Int = 100,
    /** 弹幕密度 0.0~1.0，默认 1.0（100%） */
    val density: Float = 1.0f,
    /** 屏蔽关键词列表 */
    val blockKeywords: List<String> = emptyList(),
    /** 目标帧率（0=自动跟随屏幕） */
    val targetFps: Int = 0,
) {
    /** 显示区域比例 0.0~1.0 */
    val displayAreaRatio: Float
        get() = displayArea.coerceIn(0f, 1f)

    companion object {
        const val DEFAULT_TIME_OFFSET_MS = 0
        const val MIN_TIME_OFFSET_MS = -30_000
        const val MAX_TIME_OFFSET_MS = 30_000
        const val TIME_OFFSET_STEP_MS = 500

        const val DEFAULT_FONT_SIZE = 18
        const val MIN_FONT_SIZE = 10
        const val MAX_FONT_SIZE = 48
        const val FONT_SIZE_STEP = 1

        const val DEFAULT_STROKE_WIDTH = 1.5f
        const val MIN_STROKE_WIDTH = 0.0f
        const val MAX_STROKE_WIDTH = 5.0f
        const val STROKE_WIDTH_STEP = 0.5f

        const val DEFAULT_SPACING_SCALE = 1.0f
        const val MIN_SPACING_SCALE = 0.0f
        const val MAX_SPACING_SCALE = 2.0f
        const val SPACING_SCALE_STEP = 0.1f

        const val DEFAULT_SPEED = 1.0f
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2.0f
        const val SPEED_STEP = 0.1f

        const val DEFAULT_OPACITY = 1.0f
        const val MIN_OPACITY = 0.1f
        const val MAX_OPACITY = 1.0f
        const val OPACITY_STEP = 0.1f

        const val DEFAULT_DENSITY = 1.0f
        const val MIN_DENSITY = 0.1f
        const val MAX_DENSITY = 1.0f
        const val DENSITY_STEP = 0.1f

        const val DEFAULT_DISPLAY_AREA = 0.35f
        const val MIN_DISPLAY_AREA = 0.05f
        const val MAX_DISPLAY_AREA = 1.0f
        const val DISPLAY_AREA_STEP = 0.05f

        val FPS_OPTIONS = listOf(
            0 to "自动",
            60 to "60Hz",
            90 to "90Hz",
            120 to "120Hz",
            144 to "144Hz",
        )
        val DENSITY_OPTIONS = listOf(
            1.00f to "100%",
            0.75f to "75%",
            0.50f to "50%",
            0.25f to "25%",
        )
    }
}
