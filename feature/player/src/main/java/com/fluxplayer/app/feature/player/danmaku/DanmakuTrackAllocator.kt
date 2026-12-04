package com.fluxplayer.app.feature.player.danmaku

import android.util.Log

private const val TAG = "DanmakuTrackAllocator"

/**
 * 弹幕轨道分配器 —— 像素位置跟踪版。
 *
 * 每条轨道维护当前弹幕的像素位置和最后移动时间，
 * 当弹幕 x 坐标移出屏幕后轨道释放；否则新的弹幕进入统一 Pending 队列，
 * 等轨道释放后通过 [tryAllocatePending] 自动补充。
 */
class DanmakuTrackAllocator {

    /** 当前轨道数 */
    var trackCount: Int = 0
        private set

    /** 每个轨道的高度（px） */
    var trackHeight: Float = 0f
        private set

    /** 线条高度比例 = 字号 × 此值 */
    var lineHeightRatio: Float = 1.4f

    /** 额外轨道间距（px），用于用户设置的「间距大小」（控制两行之间的垂直行距） */
    var trackSpacingPx: Int = 0

    /** 安全区（底部避让高度，px） */
    var bottomMargin: Int = 0

    /** 顶部内边距（px） */
    var topPadding: Int = 0

    /** 最近一次配置的基准字号（px），用于计算同行水平最小间距 */
    private var currentFontSizePx: Float = 36f

    /** 最近一次配置的视图宽度（px），用于计算同行水平最小间距 */
    private var currentViewWidthPx: Float = 1080f

    // ── 像素跟踪数组（固定 64 槽位）──────────────────

    /** 每条轨道上当前弹幕的宽度（-1f 表示空闲） */
    private val trackItemWidth = FloatArray(64) { -1f }

    /** 每条轨道上当前弹幕的 x 坐标 */
    private val trackItemX = FloatArray(64)

    /** 每条轨道上当前弹幕的最后移动时间（ms） */
    private val trackItemLastMoveTime = LongArray(64)

    /** 统一 Pending 队列（最多 50 条） */
    private val pendingQueue = ArrayDeque<PendingDanmaku>()

    /** 上次分配轨道的偏移（round-robin） */
    private var nextTrackOffset: Int = 0

    /**
     * 当视图尺寸或配置改变时调用。
     *
     * @param displayMode 旧版显示模式：0=不显示, 1-8=直接对应轨道数, 9=满屏
     * @param displayAreaRatio 显示区域比例（0.0~1.0），非空时优先按画面高度百分比动态计算轨道数
     * @param minLineHeightPx 实测最小行高（含字体上下界与描边，避免切换字体/描边/字号时裁剪或重叠）
     * @param topPaddingPx 顶部留白（px），传 null 时使用紧凑默认留白
     */
    fun reconfigure(
        viewWidth: Float,
        viewHeight: Float,
        fontSize: Float,
        displayMode: Int = 5,
        displayAreaRatio: Float? = null,
        minLineHeightPx: Float = 0f,
        topPaddingPx: Int? = null,
    ) {
        currentFontSizePx = fontSize.coerceAtLeast(1f)
        currentViewWidthPx = viewWidth.coerceAtLeast(1f)
        val rawTrackHeight = maxOf(fontSize * lineHeightRatio, minLineHeightPx)
        trackHeight = (rawTrackHeight + trackSpacingPx).coerceAtLeast(1f)
        topPadding = topPaddingPx?.coerceAtLeast(0)
            ?: (viewHeight * 0.01f).toInt().coerceIn(4, 16)

        trackCount = if (displayAreaRatio != null) {
            if (displayAreaRatio <= 0f) {
                0
            } else {
                val availableHeight = (viewHeight - topPadding - bottomMargin).coerceAtLeast(trackHeight)
                val areaHeight = availableHeight * displayAreaRatio.coerceIn(0f, 1f)
                (areaHeight / trackHeight).toInt().coerceIn(1, trackItemWidth.size)
            }
        } else {
            when {
                displayMode <= 0 -> 0
                displayMode >= 9 -> {
                    val availableHeight = viewHeight - topPadding - bottomMargin
                    (availableHeight / trackHeight).toInt().coerceIn(1, trackItemWidth.size)
                }
                else -> displayMode
            }
        }

        Log.d(
            TAG,
            "reconfigure: $trackCount tracks x ${trackHeight.toInt()}px " +
                "(raw=${rawTrackHeight.toInt()}+spacing=$trackSpacingPx, top=$topPadding), " +
                "view=${viewWidth.toInt()}x${viewHeight.toInt()} " +
                "displayMode=$displayMode areaRatio=$displayAreaRatio",
        )
    }

    /**
     * 为一条新的滚动弹幕分配轨道。
     * 如果所有轨道都被占用，将弹幕放入统一 pending 队列（最多 50 条）。
     *
     * @param danmakuWidth 弹幕文本宽度
     * @param viewWidth 视图宽度
     * @param speedPxPerSec 滚动速度
     * @param currentTimeMs 当前时间
     * @param pendingDanmaku 弹幕数据引用（用于 Pending 队列恢复）
     * @return 分配的轨道索引，-1 表示已入 pending 队列
     */
    fun allocateScrollTrack(
        danmakuWidth: Float,
        viewWidth: Float,
        speedPxPerSec: Float,
        currentTimeMs: Long,
        pendingDanmaku: Danmaku? = null,
        canOccupy: (Int) -> Boolean = { true },
    ): Int {
        if (trackCount == 0) return -1

        val minGap = computeMinGap(danmakuWidth)

        // 尝试找一个空闲轨道，或已有弹幕右边缘已完全入屏且留出 minGap 的轨道
        for (i in 0 until trackCount) {
            val track = (i + nextTrackOffset) % trackCount
            // 确认弹幕能够显示后才修改轨道，避免去重丢弃后留下空占位。
            if (!canOccupy(track)) continue

            if (trackItemWidth[track] < 0f) {
                // 轨道空闲
                occupyTrack(track, danmakuWidth, viewWidth, currentTimeMs)
                nextTrackOffset = (nextTrackOffset + 1) % trackCount
                return track
            }

            // 同速滚动下，只要前一条弹幕右边缘 + minGap <= viewWidth，新弹幕从 viewWidth 出发就不会追尾
            val prevRightEdge = trackItemX[track] + trackItemWidth[track]
            if (prevRightEdge + minGap <= viewWidth) {
                occupyTrack(track, danmakuWidth, viewWidth, currentTimeMs)
                nextTrackOffset = (nextTrackOffset + 1) % trackCount
                return track
            }
        }

        // 所有轨道都忙，放入统一 pending 队列
        if (pendingQueue.size < 50 && pendingDanmaku != null) {
            pendingQueue.addLast(PendingDanmaku(pendingDanmaku, danmakuWidth, currentTimeMs))
        }

        return -1
    }

    /**
     * 移动轨道上的弹幕项，基于实际时间差（而非帧 delta），并在完全移出屏幕后释放轨道。
     */
    fun moveTrackItems(speedPxPerSec: Float, deltaMs: Float, currentTimeMs: Long) {
        for (track in 0 until trackCount) {
            if (trackItemWidth[track] >= 0f) {
                val elapsedMs = if (trackItemLastMoveTime[track] > 0) {
                    (currentTimeMs - trackItemLastMoveTime[track]).toFloat().coerceIn(0f, 100f)
                } else {
                    deltaMs
                }
                trackItemX[track] -= speedPxPerSec * elapsedMs / 1000f
                trackItemLastMoveTime[track] = currentTimeMs
                if (trackItemX[track] + trackItemWidth[track] < 0f) {
                    trackItemWidth[track] = -1f
                    trackItemX[track] = 0f
                    trackItemLastMoveTime[track] = 0L
                }
            }
        }
    }

    /** 是否有 pending 弹幕等待分配 */
    fun hasPending(): Boolean = pendingQueue.isNotEmpty()

    /**
     * 尝试从 pending 队列分配一条弹幕到空闲轨道。
     *
     * @return Pair(轨道索引, PendingDanmaku)，如果没有可分配的返回 null
     */
    fun tryAllocatePending(
        speedPxPerSec: Float,
        currentTimeMs: Long,
        viewWidth: Float,
        canOccupy: (Int, PendingDanmaku) -> Boolean = { _, _ -> true },
    ): Pair<Int, PendingDanmaku>? {
        if (pendingQueue.isEmpty() || trackCount == 0) return null

        val pending = pendingQueue.first()
        val minGap = computeMinGap(pending.textWidth)

        for (i in 0 until trackCount) {
            val track = (i + nextTrackOffset) % trackCount

            if (!canOccupy(track, pending)) continue

            if (trackItemWidth[track] < 0f) {
                // 轨道空闲
                trackItemWidth[track] = pending.textWidth
                trackItemX[track] = viewWidth
                trackItemLastMoveTime[track] = currentTimeMs
                nextTrackOffset = (nextTrackOffset + 1) % trackCount
                pendingQueue.removeFirst()
                return Pair(track, pending)
            }

            // 轨道有弹幕，检查右边缘是否留出足够水平间距
            val prevRightEdge = trackItemX[track] + trackItemWidth[track]
            if (prevRightEdge + minGap <= viewWidth) {
                trackItemWidth[track] = pending.textWidth
                trackItemX[track] = viewWidth
                trackItemLastMoveTime[track] = currentTimeMs
                nextTrackOffset = (nextTrackOffset + 1) % trackCount
                pendingQueue.removeFirst()
                return Pair(track, pending)
            }
        }
        return null
    }

    /** 同行（同轨）相邻滚动弹幕之间的最小水平间距：独立于垂直行距，始终保留舒适间隔。 */
    private fun computeMinGap(danmakuWidth: Float): Float {
        val byFont = currentFontSizePx * SAME_TRACK_MIN_GAP_FONT_MULTIPLIER
        val byWidth = currentViewWidthPx * SAME_TRACK_MIN_GAP_VIEW_RATIO
        return maxOf(byFont, byWidth, danmakuWidth * 0.15f)
    }

    private companion object {
        const val SAME_TRACK_MIN_GAP_FONT_MULTIPLIER = 4.0f
        const val SAME_TRACK_MIN_GAP_VIEW_RATIO = 0.12f
    }

    /** 清除所有轨道状态 */
    fun clear() {
        trackItemWidth.fill(-1f)
        trackItemX.fill(0f)
        trackItemLastMoveTime.fill(0L)
        pendingQueue.clear()
        nextTrackOffset = 0
    }

    // ── 内部方法 ──────────────────────────────────────

    private fun occupyTrack(track: Int, width: Float, viewWidth: Float, timeMs: Long) {
        trackItemWidth[track] = width
        trackItemX[track] = viewWidth
        trackItemLastMoveTime[track] = timeMs
    }

    /** Pending 弹幕条目（包含弹幕数据引用，用于恢复 ActiveDanmaku） */
    data class PendingDanmaku(
        val danmaku: Danmaku,
        val textWidth: Float,
        val timeMs: Long,
    )
}
