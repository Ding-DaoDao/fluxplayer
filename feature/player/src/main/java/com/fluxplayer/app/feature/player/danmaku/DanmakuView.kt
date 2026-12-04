package com.fluxplayer.app.feature.player.danmaku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.max

private const val TAG = "DanmakuView"

/**
 * 自定义弹幕渲染 SurfaceView。
 *
 * 参考 B站 DanmakuFlameMaster 设计：
 * - **deltaMs 逐帧移动**：保证 60fps 平滑动画
 * - **时间戳校正** ([resetPosition])：在 [setPlayerTime] 时修正累积误差
 * - **跨轨偏移** ([initialX])：同轨道连续弹幕保持 [textWidth] 间距
 */
class DanmakuView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
) : SurfaceView(context, attrs, defStyle),
    SurfaceHolder.Callback,
    Choreographer.FrameCallback {

    // ── 配置 ──────────────────────────────────────────────
    /** 滚动速度（px/s） */
    var scrollSpeedPxPerSec: Float = 200f
        private set

    /** 滚动弹幕横穿屏幕的期望秒数 */
    var crossDurationSec: Float = 8f

    /** 速度倍率（来自用户设置） */
    var speedMultiplier: Float = 1f

    /** 底部安全区（px） */
    var bottomMargin: Int = 0

    /** 同屏最大活跃弹幕数 */
    var maxActiveDanmaku: Int = 100

    /** 弹幕不透明度 0..1 */
    var danmakuOpacity: Float = 0.8f

    /** 显示密度，用于缩放字号 */
    var displayDensity: Float = 1f

    /** 弹幕密度 0.0~1.0，用于控制弹幕显示比例 */
    var danmakuDensity: Float = 1.0f

    /** 屏蔽关键词列表 */
    var blockKeywords: List<String> = emptyList()

    /** 显示模式：0=不显示, 1-8=轨道数, 9=满屏（兼容旧配置） */
    var displayMode: Int = 5

    /** 显示区域比例（0.0~1.0），非空时优先于 displayMode */
    var displayAreaRatio: Float? = null

    /** 描边宽度（dp），0 表示不描边 */
    var strokeWidthDp: Float = 1.5f

    /** 间距比例（0.0~2.0，默认 1.0） */
    var spacingScale: Float = 1.0f

    /** 弹幕类型筛选开关 */
    var showScrollDanmaku: Boolean = true
    var showTopDanmaku: Boolean = true
    var showBottomDanmaku: Boolean = true

    /** 弹幕字体 */
    var danmakuTypeface: Typeface = Typeface.DEFAULT_BOLD
        set(value) {
            if (field == value) return
            field = value
            measurePaint.typeface = value
            paintCache.clear()
            strokePaintCache.clear()
            for (active in activeDanmaku) {
                active.textWidth = measureTextWidth(active.danmaku.text, active.danmaku.fontSize)
            }
            requestRender()
        }

    /** 时间轴偏移（ms），负=提前，正=延后 */
    var timeOffsetMs: Long = 0L
        set(value) {
            if (field == value) return
            field = value
            seekTo(currentTimeMs)
        }

    /** 目标帧率（0=自动跟随屏幕） */
    var targetFps: Int = 0
    private var nextFrameTimeNs: Long = 0L

    /** 轨道间距（px，已乘 density） */
    var trackSpacingPx: Int = 0

    /** 基准字号（px），用于轨道高度 */
    var baseFontSizePx: Float = 36f

    /** 是否暂停 */
    @Volatile
    var isPaused: Boolean = false
        private set

    // ── 数据 ──────────────────────────────────────────────
    private var allDanmaku: List<Danmaku> = emptyList()
    private var nextEmitIndex: Int = 0
    private val activeDanmaku = mutableListOf<ActiveDanmaku>()
    private var currentTimeMs: Long = 0L
    private var lastFrameTimeNs: Long = 0L

    @Volatile
    private var isRunning: Boolean = false
    private var isSurfaceValid: Boolean = false

    private val trackAllocator = DanmakuTrackAllocator()
    private val paintCache = HashMap<Float, Paint>()
    private val strokePaintCache = HashMap<Float, Paint>()
    private val reusableMetrics = Paint.FontMetrics()
    private val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isAntiAlias = true
        typeface = Typeface.DEFAULT_BOLD
    }

    private data class LayoutConfig(
        val width: Int,
        val height: Int,
        val fontSize: Float,
        val spacing: Int,
        val spacingScale: Float,
        val strokeWidthDp: Float,
        val bottom: Int,
        val mode: Int,
        val areaRatio: Float?,
        val density: Float,
        val typeface: Typeface,
    )

    private var lastLayoutConfig: LayoutConfig? = null

    private var frameCount = 0
    private var fpsTimer = 0L
    private var scrollEmittedThisFrame = 0

    /** Surface 是否已执行过首次清屏（用于空转跳过时的脏帧保护） */
    private var surfaceCleared = false

    // ── 初始化 ─────────────────────────────────────────────
    init {
        holder.addCallback(this)
        setZOrderMediaOverlay(true)
        holder.setFormat(android.graphics.PixelFormat.TRANSPARENT)
    }

    // ── 公开 API ──────────────────────────────────────────

    fun setDanmakuList(list: List<Danmaku>) {
        var isSorted = true
        for (i in 1 until list.size) {
            if (list[i].timeMs < list[i - 1].timeMs) {
                isSorted = false
                break
            }
        }
        allDanmaku = if (isSorted) list else list.sortedBy { it.timeMs }
        nextEmitIndex = 0
        activeDanmaku.clear()
        trackAllocator.clear()
        requestRender()
        Log.d(TAG, "setDanmakuList: ${list.size} items, first=${list.firstOrNull()?.let { "${it.timeMs}ms '${it.text.take(20)}'" }}")
    }

    /** 设置当前播放时间。位置由 move() 逐帧维护，不在此校正。 */
    fun setPlayerTime(timeMs: Long) {
        currentTimeMs = timeMs
    }

    fun seekTo(timeMs: Long) {
        currentTimeMs = timeMs
        activeDanmaku.clear()
        trackAllocator.clear()
        // allDanmaku 已按 timeMs 升序，二分查找首个 >= timeMs 的位置，避免拖动进度条时 O(n) 全量扫描
        var lo = 0
        var hi = allDanmaku.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (allDanmaku[mid].timeMs < timelineTimeMs(timeMs)) lo = mid + 1 else hi = mid
        }
        nextEmitIndex = lo
        requestRender()
        Log.d(TAG, "seekTo: $timeMs ms, nextEmit=$nextEmitIndex/${allDanmaku.size}")
    }

    fun pausePlayback() {
        isPaused = true
        stopRenderLoop()
        if (isSurfaceValid) drawFrame()
    }

    fun resumePlayback() {
        isPaused = false
        startRenderLoop()
    }

    fun sendDanmakuNow(danmaku: Danmaku) {
        if (activeDanmaku.size >= maxActiveDanmaku) return
        val textWidth = measureTextWidth(danmaku.text, danmaku.fontSize)
        val viewW = width.toFloat()

        if (!isDisplayEnabled() || !isModeEnabled(danmaku.mode)) return
        if (danmaku.mode != Danmaku.MODE_SCROLL) {
            addFixedDanmaku(danmaku.copy(timeMs = timelineTimeMs(currentTimeMs)), timelineTimeMs(currentTimeMs))
            requestRender()
            return
        }

        val track = trackAllocator.allocateScrollTrack(
            textWidth,
            viewW,
            scrollSpeedPxPerSec,
            timelineTimeMs(currentTimeMs),
            pendingDanmaku = danmaku,
        )
        if (track < 0) return
        val active = ActiveDanmaku(
            danmaku = danmaku,
            y = trackY(track),
            trackIndex = track,
            startTimeMs = currentTimeMs,
            textWidth = textWidth,
            mode = Danmaku.MODE_SCROLL,
        ).also { it.x = viewW }
        activeDanmaku.add(active)
        requestRender()
    }

    // ── SurfaceHolder.Callback ────────────────────────────

    override fun surfaceCreated(holder: SurfaceHolder) {
        isSurfaceValid = true
        // 新 Surface 首次必须清屏，防止空转优化跳过导致残留脏帧
        surfaceCleared = false
        reconfigure()
        startRenderLoop()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        reconfigure()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        isSurfaceValid = false
        stopRenderLoop()
    }

    // ── Choreographer.FrameCallback ───────────────────────

    override fun doFrame(frameTimeNanos: Long) {
        if (!isRunning || !isSurfaceValid) return

        // 帧率限制：跳过过早的帧，达到目标帧率
        if (targetFps > 0 && frameTimeNanos < nextFrameTimeNs) {
            if (isRunning) {
                Choreographer.getInstance().postFrameCallback(this)
            }
            return
        }
        if (targetFps > 0) {
            val intervalNs = 1_000_000_000L / targetFps
            nextFrameTimeNs = frameTimeNanos + intervalNs
        }

        try {
            val deltaMs = if (lastFrameTimeNs == 0L) {
                DEFAULT_FRAME_DELTA_MS
            } else {
                ((frameTimeNanos - lastFrameTimeNs) / 1_000_000).toFloat()
            }.coerceIn(MIN_FRAME_DELTA_MS, MAX_FRAME_DELTA_MS)
            lastFrameTimeNs = frameTimeNanos

            // 暂停时不移动弹幕，但仍绘制（弹幕停在当前位置）
            if (!isPaused) {
                update(deltaMs)
            }
            drawFrame()
        } catch (e: Exception) {
            Log.e(TAG, "doFrame error", e)
        }

        if (isPaused) {
            stopRenderLoop()
        } else if (isRunning) {
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // ── 核心循环 ──────────────────────────────────────────

    private fun update(deltaMs: Float) {
        val viewW = width.toFloat().coerceAtLeast(1f)

        // 暂停时不移动弹幕
        if (isPaused) return

        // 1) 逐帧移动活跃弹幕 + 回收出屏弹幕
        val iter = activeDanmaku.listIterator()
        while (iter.hasNext()) {
            val ad = iter.next()
            if (ad.mode == Danmaku.MODE_SCROLL) {
                ad.move(deltaMs, scrollSpeedPxPerSec, viewW)
            } else {
                ad.checkExpiry(timelineTimeMs(currentTimeMs), ActiveDanmaku.FIXED_DURATION_MS)
            }
            if (ad.isOffScreen || ad.isExpired) {
                iter.remove()
            }
        }

        // 2) 同步移动 trackAllocator（基于时间差的像素跟踪）
        trackAllocator.moveTrackItems(scrollSpeedPxPerSec, deltaMs, timelineTimeMs(currentTimeMs))

        // 3) 发放新弹幕
        emitNewDanmaku()

        // 4) 从 pending 队列补充（最多 3 条/帧）
        drainPendingDanmaku(viewW)

        // 5) FPS 统计
        frameCount++
        logRenderStats()
        if (fpsTimer == 0L) {
            fpsTimer = System.currentTimeMillis()
        } else if (System.currentTimeMillis() - fpsTimer > FPS_LOG_INTERVAL_MS) {
            Log.d(TAG, "FPS: ${frameCount / (FPS_LOG_INTERVAL_MS / 1000)}  active=${activeDanmaku.size}")
            frameCount = 0
            fpsTimer = System.currentTimeMillis()
        }
    }

    private companion object {
        const val MAX_SCROLL_EMIT_PER_FRAME = 5
        const val MAX_SCAN_PER_FRAME = 128
        const val MAX_DRAIN_PER_FRAME = 3
        const val DEFAULT_FRAME_DELTA_MS = 16f
        const val MIN_FRAME_DELTA_MS = 1f
        const val MAX_FRAME_DELTA_MS = 100f
        const val MAX_EMIT_AGE_MS = 30_000L
        const val DENSITY_HASH_MASK = 0xFFFF
        const val DENSITY_HASH_NORMALIZER = 65535f
        const val TRACK_TEXT_VERTICAL_OFFSET = 0.2f
        const val DEFAULT_RAW_FONT_SIZE = 25f
        const val STROKE_WIDTH_MULTIPLIER = 1.5f
        const val DARK_COLOR_LUMINANCE_THRESHOLD = 64
        const val FPS_LOG_INTERVAL_MS = 5000L
        const val EXHAUST_LOG_FRAME_MOD = 60
        const val STATS_LOG_FRAME_MOD = 300
    }

    /** 描边单侧外扩像素（Canvas STROKE 居中绘制，外扩一半） */
    private fun strokeHalfPx(): Float =
        if (strokeWidthDp > 0f) strokeWidthDp * displayDensity * STROKE_WIDTH_MULTIPLIER * 0.5f else 0f

    /** 计算某轨道的文字基线 y 坐标（紧靠顶部，同时完整包住字形 top 与描边外扩，杜绝顶部裁切） */
    private fun trackY(track: Int): Float {
        getOrCreatePaint(DEFAULT_RAW_FONT_SIZE, Color.WHITE, 1f).getFontMetrics(reusableMetrics)
        return trackAllocator.topPadding + strokeHalfPx() - reusableMetrics.top + track * trackAllocator.trackHeight
    }

    /** 偏移量表示弹幕实际显示时间的增量：正数延后，负数提前。 */
    private fun timelineTimeMs(playerTimeMs: Long): Long = when {
        timeOffsetMs < 0 && playerTimeMs > Long.MAX_VALUE + timeOffsetMs -> Long.MAX_VALUE
        timeOffsetMs > 0 && playerTimeMs < Long.MIN_VALUE + timeOffsetMs -> Long.MIN_VALUE
        else -> playerTimeMs - timeOffsetMs
    }

    private fun isDisplayEnabled(): Boolean =
        displayAreaRatio?.let { it > 0f } ?: (displayMode > 0)

    private fun isModeEnabled(mode: Int): Boolean = when (mode) {
        Danmaku.MODE_SCROLL -> showScrollDanmaku
        Danmaku.MODE_TOP -> showTopDanmaku
        Danmaku.MODE_BOTTOM -> showBottomDanmaku
        else -> showScrollDanmaku
    }

    /** 固定弹幕水平居中，顶部向下分配，底部在安全区上方向上分配（与滚动弹幕独立分层，互不阻塞）。 */
    private fun addFixedDanmaku(danmaku: Danmaku, nowMs: Long): Boolean {
        if (!isDisplayEnabled() ||
            nowMs - danmaku.timeMs >= ActiveDanmaku.FIXED_DURATION_MS
        ) return false
        getOrCreatePaint(danmaku.fontSize, danmaku.color, danmakuOpacity).getFontMetrics(reusableMetrics)
        val strokePad = strokeHalfPx()
        val topExtent = reusableMetrics.top - strokePad
        val bottomExtent = reusableMetrics.bottom + strokePad
        val laneHeight = max(trackAllocator.trackHeight, bottomExtent - topExtent)
        val top = trackAllocator.topPadding.toFloat()
        val bottom = height.toFloat() - bottomMargin
        val maxSlots = max(trackAllocator.trackCount, 1)
        for (slot in 0 until maxSlots) {
            val y = if (danmaku.mode == Danmaku.MODE_BOTTOM) {
                bottom - bottomExtent - slot * laneHeight
            } else {
                top - topExtent + slot * laneHeight
            }
            if (y + topExtent < top || y + bottomExtent > bottom) continue
            val occupied = activeDanmaku.any { active ->
                if (active.mode == Danmaku.MODE_SCROLL) return@any false
                getOrCreatePaint(active.danmaku.fontSize, Color.WHITE, 1f).getFontMetrics(reusableMetrics)
                y + bottomExtent > active.y + reusableMetrics.top - strokePad &&
                    y + topExtent < active.y + reusableMetrics.bottom + strokePad
            }
            if (occupied) continue
            val textWidth = measureTextWidth(danmaku.text, danmaku.fontSize)
            activeDanmaku.add(
                ActiveDanmaku(
                    danmaku = danmaku,
                    startTimeMs = danmaku.timeMs,
                    textWidth = textWidth,
                    y = y,
                    mode = danmaku.mode,
                ).also { it.x = ((width - textWidth) / 2f).coerceAtLeast(strokePad) },
            )
            return true
        }
        return false
    }

    /** 发放当前时间点应该显示的弹幕 */
    private fun emitNewDanmaku() {
        if (nextEmitIndex >= allDanmaku.size) {
            if (allDanmaku.isNotEmpty() && frameCount % EXHAUST_LOG_FRAME_MOD == 0) {
                Log.w(
                    TAG,
                    "emitNewDanmaku: exhausted nextEmit=$nextEmitIndex " +
                        "total=${allDanmaku.size} time=${currentTimeMs}ms",
                )
            }
            return
        }

        val viewW = width.toFloat().coerceAtLeast(1f)
        // 应用时间轴偏移后的播放时间
        val adjustedTimeMs = timelineTimeMs(currentTimeMs)

        scrollEmittedThisFrame = 0
        var scanned = 0

        // 达到预算时保留当前位置，下一帧继续，避免密集弹幕独占主线程。
        while (nextEmitIndex < allDanmaku.size && scanned < MAX_SCAN_PER_FRAME &&
            scrollEmittedThisFrame < MAX_SCROLL_EMIT_PER_FRAME && activeDanmaku.size < maxActiveDanmaku
        ) {
            val danmaku = allDanmaku[nextEmitIndex]
            if (danmaku.timeMs > adjustedTimeMs) break
            nextEmitIndex++
            scanned++

            // 超过 30s 的弹幕跳过
            if (adjustedTimeMs - danmaku.timeMs > MAX_EMIT_AGE_MS) continue

            // 密度过滤：根据 danmakuDensity 使用 hash 方式随机丢弃部分弹幕
            if (danmakuDensity < 1.0f) {
                val hash = (danmaku.text.hashCode() and DENSITY_HASH_MASK) / DENSITY_HASH_NORMALIZER
                if (hash > danmakuDensity) continue
            }

            // 屏蔽词过滤
            if (blockKeywords.isNotEmpty()) {
                val blocked = blockKeywords.any { keyword ->
                    danmaku.text.contains(keyword, ignoreCase = true)
                }
                if (blocked) continue
            }

            try {
                if (!isDisplayEnabled() || !isModeEnabled(danmaku.mode)) continue
                if (danmaku.mode != Danmaku.MODE_SCROLL) {
                    if (addFixedDanmaku(danmaku, adjustedTimeMs)) scrollEmittedThisFrame++
                    continue
                }
                val textWidth = measureTextWidth(danmaku.text, danmaku.fontSize)

                val scrollTrack = trackAllocator.allocateScrollTrack(
                    textWidth,
                    viewW,
                    scrollSpeedPxPerSec,
                    adjustedTimeMs,
                    pendingDanmaku = danmaku,
                    canOccupy = { track ->
                        activeDanmaku.none {
                            it.mode == Danmaku.MODE_SCROLL && it.trackIndex == track &&
                                kotlin.math.abs(it.startTimeMs - danmaku.timeMs) < 100L
                        }
                    },
                )
                if (scrollTrack < 0) continue

                scrollEmittedThisFrame++

                val active = ActiveDanmaku(
                    danmaku = danmaku,
                    y = trackY(scrollTrack),
                    trackIndex = scrollTrack,
                    startTimeMs = danmaku.timeMs,
                    textWidth = textWidth,
                    mode = Danmaku.MODE_SCROLL,
                ).also { it.x = viewW }
                activeDanmaku.add(active)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to emit danmaku #$nextEmitIndex", e)
            }
        }
    }

    /**
     * 从 trackAllocator 的 pending 队列中取出弹幕补充到屏幕。
     * 每帧最多 3 条，防止帧率下降。
     */
    private fun drainPendingDanmaku(viewW: Float) {
        if (!showScrollDanmaku || !trackAllocator.hasPending() || activeDanmaku.size >= maxActiveDanmaku) return

        val adjustedTimeMs = timelineTimeMs(currentTimeMs)
        var drained = 0

        while (drained < MAX_DRAIN_PER_FRAME && activeDanmaku.size < maxActiveDanmaku) {
            val result = trackAllocator.tryAllocatePending(
                scrollSpeedPxPerSec,
                adjustedTimeMs,
                viewW,
            ) ?: break

            val (track, pending) = result
            val active = ActiveDanmaku(
                danmaku = pending.danmaku,
                trackIndex = track,
                startTimeMs = adjustedTimeMs,
                textWidth = pending.textWidth,
                mode = Danmaku.MODE_SCROLL,
                y = trackY(track),
            ).also { it.x = viewW }
            activeDanmaku.add(active)
            drained++
        }
    }

    // ── 绘制 ──────────────────────────────────────────────

    private fun drawFrame() {
        val holder = holder ?: return
        // 空转优化：无活跃弹幕且已清过屏时跳过 lockCanvas，避免每帧空转绘制
        if (activeDanmaku.isEmpty() && surfaceCleared) return
        var canvas: Canvas? = null
        try {
            canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    holder.lockHardwareCanvas()
                } catch (_: Exception) {
                    holder.lockCanvas()
                }
            } else {
                holder.lockCanvas()
            }
            if (canvas == null) return
            renderCanvas(canvas)
        } catch (e: Exception) {
            Log.e(TAG, "drawFrame error", e)
        } finally {
            if (canvas != null) {
                try {
                    holder.unlockCanvasAndPost(canvas)
                } catch (_: Exception) { }
            }
        }
    }

    /** 绘制完整一帧；空白状态必须反映最终画面，而非仅表示清过背景。 */
    internal fun renderCanvas(canvas: Canvas) {
        surfaceCleared = false
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        for (ad in activeDanmaku) {
            drawDanmaku(canvas, ad)
        }
        surfaceCleared = activeDanmaku.isEmpty()
    }

    private fun drawDanmaku(canvas: Canvas, ad: ActiveDanmaku) {
        val text = normalizeSingleLine(ad.danmaku.text)
        val fillPaint = getOrCreatePaint(ad.danmaku.fontSize, ad.danmaku.color, danmakuOpacity)
        if (strokeWidthDp <= 0f) {
            canvas.drawText(text, ad.x, ad.y, fillPaint)
            return
        }
        val strokeColor = adaptiveStrokeColor(ad.danmaku.color)
        val strokePaint = getOrCreateStrokePaint(ad.danmaku.fontSize, strokeColor, danmakuOpacity)
        if (!containsEmoji(text)) {
            canvas.drawText(text, ad.x, ad.y, strokePaint)
            canvas.drawText(text, ad.x, ad.y, fillPaint)
            return
        }
        // 含彩色 Emoji 时分段绘制：普通文字加描边，Emoji 跳过描边避免出现黑块/黑边重影
        var cursorX = ad.x
        var index = 0
        val length = text.length
        while (index < length) {
            val isEmojiRun = isEmojiClusterStart(text, index)
            var end = if (isEmojiRun) nextEmojiClusterEnd(text, index) else index + Character.charCount(text.codePointAt(index))
            while (end < length) {
                val nextIsEmoji = isEmojiClusterStart(text, end)
                if (nextIsEmoji != isEmojiRun) break
                end = if (nextIsEmoji) nextEmojiClusterEnd(text, end) else end + Character.charCount(text.codePointAt(end))
            }
            if (!isEmojiRun) {
                canvas.drawText(text, index, end, cursorX, ad.y, strokePaint)
            }
            canvas.drawText(text, index, end, cursorX, ad.y, fillPaint)
            cursorX += fillPaint.measureText(text, index, end)
            index = end
        }
    }

    private fun normalizeSingleLine(text: String): String =
        if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            text.replace('\r', ' ').replace('\n', ' ')
        } else {
            text
        }

    /** 深色弹幕改用白色描边，亮色弹幕使用黑色描边，保证任意颜色在视频画面上清晰可读。 */
    private fun adaptiveStrokeColor(color: Int): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val luminance = (r * 299 + g * 587 + b * 114) / 1000
        return if (luminance < DARK_COLOR_LUMINANCE_THRESHOLD) Color.WHITE else Color.BLACK
    }

    private fun containsEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmojiCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    private fun isEmojiClusterStart(text: String, index: Int): Boolean {
        val cp = text.codePointAt(index)
        if (isEmojiCodePoint(cp)) return true
        // 兼容 0-9 / # / * + FE0F + 20E3 键帽 Emoji
        val next = index + Character.charCount(cp)
        if (next < text.length && (text[next] == '\uFE0F' || text[next] == '\u20E3')) {
            return true
        }
        return false
    }

    private fun nextEmojiClusterEnd(text: String, start: Int): Int {
        var end = start + Character.charCount(text.codePointAt(start))
        while (end < text.length) {
            val cp = text.codePointAt(end)
            when {
                cp == 0xFE0F || cp == 0xFE0E || cp == 0x20E3 || cp in 0x1F3FB..0x1F3FF -> {
                    end += Character.charCount(cp)
                }
                cp == 0x200D -> {
                    // ZWJ 连接符，继续合并后续 Emoji
                    end += 1
                    if (end < text.length) {
                        end += Character.charCount(text.codePointAt(end))
                    }
                }
                else -> break
            }
        }
        return end
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp == 0x00A9 ||
            cp == 0x00AE ||
            cp == 0x203C ||
            cp == 0x2049 ||
            cp == 0x3030 ||
            cp == 0x303D ||
            cp == 0x3297 ||
            cp == 0x3299

    /** 以用户设置的 baseFontSizePx 为基准，按弹幕原始字号相对 25f 等比缩放 */
    private fun scaleFontSize(rawSize: Float): Float {
        val ratio = (rawSize / DEFAULT_RAW_FONT_SIZE).coerceIn(0.6f, 1.6f)
        return (baseFontSizePx * ratio).coerceAtLeast(12f)
    }

    private fun getOrCreatePaint(rawFontSize: Float, color: Int, opacity: Float): Paint {
        val scaledSize = scaleFontSize(rawFontSize)
        var paint = paintCache[scaledSize]
        if (paint == null) {
            paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isAntiAlias = true
                isDither = true
                style = Paint.Style.FILL
                textSize = scaledSize
                typeface = danmakuTypeface
            }
            paintCache[scaledSize] = paint
        }
        paint.color = color
        paint.alpha = (opacity * 255).toInt().coerceIn(0, 255)
        return paint
    }

    private fun getOrCreateStrokePaint(rawFontSize: Float, strokeColor: Int, opacity: Float): Paint {
        val scaledSize = scaleFontSize(rawFontSize)
        var paint = strokePaintCache[scaledSize]
        if (paint == null) {
            paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isAntiAlias = true
                isDither = true
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                textSize = scaledSize
                typeface = danmakuTypeface
            }
            strokePaintCache[scaledSize] = paint
        }
        paint.strokeWidth = strokeWidthDp * displayDensity * STROKE_WIDTH_MULTIPLIER
        paint.color = strokeColor
        paint.alpha = (opacity * 255).toInt().coerceIn(0, 255)
        return paint
    }

    private fun measureTextWidth(text: String, rawFontSize: Float): Float {
        measurePaint.textSize = scaleFontSize(rawFontSize)
        return measurePaint.measureText(normalizeSingleLine(text)) + strokeHalfPx() * 2f
    }

    // ── 生命周期 ──────────────────────────────────────────

    private fun startRenderLoop() {
        if (isRunning || !isSurfaceValid) return
        isRunning = true
        lastFrameTimeNs = 0L
        nextFrameTimeNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
        Log.d(TAG, "Render loop started (allDanmaku=${allDanmaku.size} items)")
    }

    private fun logRenderStats() {
        if (frameCount % STATS_LOG_FRAME_MOD == 0) { // ~每5秒
            Log.d(
                TAG,
                "Render stats: frame=$frameCount active=${activeDanmaku.size} " +
                    "nextEmit=$nextEmitIndex/${allDanmaku.size} currentTime=${currentTimeMs}ms",
            )
        }
    }

    private fun stopRenderLoop() {
        isRunning = false
        Choreographer.getInstance().removeFrameCallback(this)
        lastFrameTimeNs = 0L
        nextFrameTimeNs = 0L
        Log.d(TAG, "Render loop stopped")
    }

    /** 静止画面变化时仅补画一帧，播放中沿用已有循环。 */
    private fun requestRender() {
        surfaceCleared = false
        startRenderLoop()
    }

    fun reconfigure() {
        val viewW = max(width, 1).toFloat()
        val viewH = max(height, 1).toFloat()
        scrollSpeedPxPerSec = (viewW / crossDurationSec) * speedMultiplier
        val fontChanged = lastLayoutConfig?.fontSize != baseFontSizePx ||
            lastLayoutConfig?.density != displayDensity
        if (fontChanged) {
            paintCache.clear()
            strokePaintCache.clear()
        }
        // 实测当前字号+字体+描边的完整视觉高度，避免任何设置组合下上下行互相裁切
        getOrCreatePaint(DEFAULT_RAW_FONT_SIZE, Color.WHITE, 1f).getFontMetrics(reusableMetrics)
        val minLineHeightPx = (reusableMetrics.bottom - reusableMetrics.top) + strokeHalfPx() * 2f
        val compactTopPaddingPx = (4f * displayDensity).toInt().coerceAtLeast(4)

        trackAllocator.bottomMargin = bottomMargin
        trackAllocator.trackSpacingPx = trackSpacingPx
        trackAllocator.reconfigure(
            viewWidth = viewW,
            viewHeight = viewH,
            fontSize = baseFontSizePx,
            displayMode = displayMode,
            displayAreaRatio = displayAreaRatio,
            minLineHeightPx = minLineHeightPx,
            topPaddingPx = compactTopPaddingPx,
        )
        val layout = LayoutConfig(
            width = width,
            height = height,
            fontSize = baseFontSizePx,
            spacing = trackSpacingPx,
            spacingScale = spacingScale,
            strokeWidthDp = strokeWidthDp,
            bottom = bottomMargin,
            mode = displayMode,
            areaRatio = displayAreaRatio,
            density = displayDensity,
            typeface = danmakuTypeface,
        )
        val metricsChanged = fontChanged || lastLayoutConfig?.strokeWidthDp != strokeWidthDp
        activeDanmaku.removeAll { active ->
            !isModeEnabled(active.mode) ||
                (blockKeywords.isNotEmpty() && blockKeywords.any { active.danmaku.text.contains(it, ignoreCase = true) }) ||
                (active.mode == Danmaku.MODE_SCROLL && active.trackIndex >= trackAllocator.trackCount)
        }
        if (!showScrollDanmaku) {
            trackAllocator.clear()
        }
        if (!isDisplayEnabled()) {
            activeDanmaku.clear()
            trackAllocator.clear()
        } else if (lastLayoutConfig != layout) {
            // 同步更新在屏滚动弹幕的轨道基线与宽度，避免调整字号/描边/间距时错位或显示不全
            for (active in activeDanmaku) {
                if (active.mode == Danmaku.MODE_SCROLL && active.trackIndex >= 0) {
                    active.y = trackY(active.trackIndex)
                    if (metricsChanged) {
                        active.textWidth = measureTextWidth(active.danmaku.text, active.danmaku.fontSize)
                    }
                }
            }
            // 尺寸和安全区改变时重排固定弹幕，同时保留原显示起点，不延长寿命。
            val fixed = activeDanmaku.filter { it.mode != Danmaku.MODE_SCROLL }
            activeDanmaku.removeAll(fixed.toSet())
            for (active in fixed) {
                addFixedDanmaku(active.danmaku.copy(timeMs = active.startTimeMs), timelineTimeMs(currentTimeMs))
            }
        }
        lastLayoutConfig = layout
        requestRender()
    }
}
