package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.util.FileLogger
import kotlin.math.abs

/**
 * 全屏会话状态：键盘打开按设置常驻值初始化，工具栏切换只改本次会话，
 * 收起重开（新会话）恢复设置值，常驻值本身不被工具栏改动。
 */
internal class FullscreenSession(private val settingDefault: Boolean) {
    var current: Boolean = settingDefault
        private set
    fun toggle(): Boolean { current = !current; return current }
    fun reopen(): Boolean { current = settingDefault; return current }
}

/**
 * 横滑步进判定：锚点起每横移满一步选一个候选，右滑下一个（+1）、左滑上一个（-1），
 * 步进后锚点只推进一个步长、余量保留，连滑连续选不丢距离。纯逻辑，单测覆盖。
 * 日志 dir=+1 即右滑选下一个，dir=-1 即左滑选上一个。
 */
internal class FullscreenSlideTracker(private val stepPx: Float) {
    private var anchorX: Float? = null

    fun enter(x: Float) { anchorX = x }
    fun exit() { anchorX = null }
    val active: Boolean get() = anchorX != null

    /** 返回本次移动跨过的步数方向列表（每项 +1/-1）；未满一步返回空。 */
    fun move(x: Float): List<Int> {
        var anchor = anchorX ?: run { anchorX = x; return emptyList() }
        val steps = mutableListOf<Int>()
        while (abs(x - anchor) >= stepPx) {
            val dir = if (x > anchor) 1 else -1
            steps += dir
            anchor += dir * stepPx
        }
        anchorX = anchor
        return steps
    }

    /** 抬起补判定：快速滑动 move 稀疏/合并时，用抬起坐标把没走完的步数补上。 */
    fun finish(x: Float): List<Int> = move(x)
}

/** 滑动选字后多久内的 click 不上屏：防滑完抬手/手指先后抬起凑出的误 click。 */
internal const val FULLSCREEN_SLIDE_CLICK_GUARD_MS = 400L

/** 原始单指滑动按下后多久内的移动不步进：防读屏合成点击坐标跳变误选。 */
internal const val RAW_SLIDE_MIN_MS = 60L

/** 原始单指 move 是否可步进：按下太早（合成点击）或单次横跳过大（坐标跳变）都不可。 */
internal fun rawSlideStepAllowed(elapsedMs: Long, jumpPx: Float, stepPx: Float): Boolean =
    elapsedMs >= RAW_SLIDE_MIN_MS && jumpPx <= stepPx * 2.5f

/** 同一次双击可能经无障碍 ACTION_CLICK 与 performClick 两条路重复到达，去重窗。 */
internal const val FULLSCREEN_COMMIT_DEDUPE_MS = 350L

/** 双指点击判定：时长短、横移未满一步、没滑出步进，才算点击念统计。 */
internal fun fullscreenTwoFingerTap(durationMs: Long, displacementPx: Float, stepPx: Float, stepsEmitted: Int): Boolean =
    durationMs in 0..400 && displacementPx < stepPx && stepsEmitted == 0

/** 单指大滑判定：左滑满 80dp 且横向为主收起键盘（-2），下滑满 80dp 且纵向为主回半屏（-3）。 */
internal fun fullscreenSingleSwipe(dxPx: Float, dyPx: Float, thresholdPx: Float): Int = when {
    dxPx <= -thresholdPx && abs(dxPx) > abs(dyPx) * 1.5f -> -2
    dyPx >= thresholdPx && abs(dyPx) > abs(dxPx) * 1.5f -> -3
    else -> 0
}

internal fun fullscreenClickAllowed(nowMs: Long, lastSlideAtMs: Long, lastCommitAtMs: Long): Boolean =
    nowMs - lastSlideAtMs > FULLSCREEN_SLIDE_CLICK_GUARD_MS &&
        nowMs - lastCommitAtMs > FULLSCREEN_COMMIT_DEDUPE_MS

/**
 * 全屏选字测试版：键盘上方盖一层手势窗口，双指右滑选下一个、左滑选上一个候选、单指双击上屏。
 *
 * 双指原始触摸会被天坦读屏触摸探索截走；借天坦读屏通道（TatansPassthrough，
 * 用户拍板）把上半屏设为触摸穿透区，原始触摸直达本层。绑定失败降级：
 * hover 单指滑与无障碍 click 路保留（其他读屏/无天坦时用）。
 * 只盖键盘上方区域，字母区零停稳完全不受影响。高度 = 整屏高 - 键盘窗口高。
 */
@Composable
fun FullscreenCandidateOverlay(
    enabled: Boolean,
    title: String,
    subtitle: String,
    onMove: (Int) -> Unit,
    onCommit: () -> Unit,
    onTwoFingerTap: () -> Unit = {},
    onSwipeLeftHide: () -> Unit = {},
    onSwipeDownExit: () -> Unit = {},
) {
    val context = LocalContext.current
    val root = LocalView.current
    val move by rememberUpdatedState(onMove)
    val commit by rememberUpdatedState(onCommit)
    val twoFingerTap by rememberUpdatedState(onTwoFingerTap)
    val swipeLeftHide by rememberUpdatedState(onSwipeLeftHide)
    val swipeDownExit by rememberUpdatedState(onSwipeDownExit)
    val overlay = remember { FullscreenGestureView(context) }
    SideEffect {
        overlay.title = title
        overlay.subtitle = subtitle
        overlay.onMove = { move(it) }
        overlay.onCommit = { commit() }
        overlay.onTwoFingerTap = { twoFingerTap() }
        overlay.onSwipeLeftHide = { swipeLeftHide() }
        overlay.onSwipeDownExit = { swipeDownExit() }
        overlay.invalidate()
    }
    DisposableEffect(enabled, root) {
        if (!enabled) return@DisposableEffect onDispose { }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getMetrics(metrics)
        val keyboardHeight = root.height.takeIf { it > 0 } ?: (metrics.heightPixels * 2 / 5)
        val height = (metrics.heightPixels - keyboardHeight).coerceAtLeast(200)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            token = root.windowToken
        }
        var added = false
        var cancelled = false
        val passthrough = TatansPassthrough(context.applicationContext)
        FileLogger.diagnostic("FullscreenSelect",
            "event=enable height=$height keyboardHeight=$keyboardHeight screenH=${metrics.heightPixels}")
        root.post {
            if (cancelled) return@post
            val ok = root.windowToken != null && overlay.parent == null &&
                runCatching { wm.addView(overlay, params) }.isSuccess
            added = ok
            FileLogger.diagnostic("FullscreenSelect",
                "event=window-add ok=$ok token=${root.windowToken != null}")
            if (ok && !cancelled) passthrough.start(metrics.widthPixels, height)
        }
        onDispose {
            cancelled = true
            passthrough.release()
            if (added || overlay.parent != null) runCatching { wm.removeView(overlay) }
            FileLogger.diagnostic("FullscreenSelect", "event=disable added=$added")
        }
    }
}

private class FullscreenGestureView(context: Context) : View(context) {
    var title: String = ""
    var subtitle: String = ""
    var onMove: (Int) -> Unit = {}
    var onCommit: () -> Unit = {}
    var onTwoFingerTap: () -> Unit = {}
    var onSwipeLeftHide: () -> Unit = {}
    var onSwipeDownExit: () -> Unit = {}

    private val density = resources.displayMetrics.density
    private val stepPx = 40f * density
    private val hoverSlide = FullscreenSlideTracker(stepPx)
    private val touchSlide = FullscreenSlideTracker(stepPx)
    private var twoFingerAnchorX: Float? = null
    private val twoFingerSlide = FullscreenSlideTracker(stepPx)
    private var rawDownX = 0f
    private var rawDownY = 0f
    private var singleSwipeFired = false
    private var rawStepsEmitted = 0
    private var twoFingerDownAtMs = 0L
    private var twoFingerStartX = 0f
    private var twoFingerStepsEmitted = 0
    private var lastTwoFingerEndAt = 0L
    private var lastSlideAtMs = 0L
    private var lastCommitAtMs = 0L
    private var rawDownAtMs = 0L
    private var rawLastX = 0f
    private var hoverMoves = 0
    private var hoverSteps = 0

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            // 双指刚结束时手指先后抬起可能凑成双击，300ms 内不算。
            if (System.currentTimeMillis() - lastTwoFingerEndAt > 300) tryCommit("raw-double-tap")
            return true
        }
    })

    init {
        // 触摸探索下手指摸进本层要能聚焦到这个节点，双击才有 click 落点；
        // 照剪贴板原生锚点的做法：真实 View + delegate 声明可点击与 ACTION_CLICK。
        isFocusable = true
        isFocusableInTouchMode = false
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "全屏选字，双指右滑下一个、左滑上一个，双指点击念统计，单指双击上屏，单指左滑收起键盘，单指下滑回半屏"
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
                info.isClickable = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    tryCommit("a11y-click")
                    return true
                }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }

    /** 双击上屏统一入口：滑动后 400ms 内的 click 视为误触不上屏，重复到达的 click 去重。 */
    private fun tryCommit(source: String) {
        val now = System.currentTimeMillis()
        val allowed = fullscreenClickAllowed(now, lastSlideAtMs, lastCommitAtMs)
        FileLogger.diagnostic("FullscreenSelect",
            "event=commit source=$source allowed=$allowed sinceSlideMs=${now - lastSlideAtMs}")
        if (!allowed) return
        lastCommitAtMs = now
        onCommit()
    }

    override fun performClick(): Boolean {
        // 部分读屏双击走 performClick 而非 ACTION_CLICK；与 delegate 共用去重窗防双上屏。
        tryCommit("perform-click")
        return true
    }

    private fun slideStep(dir: Int, source: String) {
        if (source.startsWith("two-finger")) twoFingerStepsEmitted++
        lastSlideAtMs = System.currentTimeMillis()
        FileLogger.diagnostic("FullscreenSelect", "event=slide source=$source dir=$dir")
        onMove(dir)
    }

    /**
     * 读屏触摸探索的主路：单指拖动产生 hover Enter/Move/Exit（与字母区零停稳同一机制）。
     * Enter 记锚点，Move 每满 40dp 选一个并朗读解释（onMove 里），Exit 清锚点。
     */
    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> {
                hoverSlide.enter(event.x)
                hoverMoves = 0
                hoverSteps = 0
                FileLogger.diagnostic("FullscreenSelect", "event=hover-enter")
            }
            MotionEvent.ACTION_HOVER_MOVE -> {
                hoverMoves++
                val steps = hoverSlide.move(event.x)
                for (dir in steps) {
                    // 全屏选字以双指为准；单指只保留右滑下一个，左滑留给收起键盘。
                    if (dir > 0) { hoverSteps++; slideStep(dir, "hover") }
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                hoverSlide.exit()
                FileLogger.diagnostic("FullscreenSelect",
                    "event=hover-exit moves=$hoverMoves steps=$hoverSteps")
            }
            else -> return super.onHoverEvent(event)
        }
        return true
    }

    private val bgPaint = Paint().apply { color = Color.argb(235, 24, 24, 28) }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 56f * density
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 200, 200, 205); textAlign = Paint.Align.CENTER; textSize = 20f * density
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 160, 160, 168); textAlign = Paint.Align.CENTER; textSize = 15f * density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val cx = width / 2f
        canvas.drawText(title.ifEmpty { "全屏选字" }, cx, height * 0.42f, titlePaint)
        if (subtitle.isNotEmpty()) canvas.drawText(subtitle, cx, height * 0.42f + 44f * density, subPaint)
        canvas.drawText("双指滑选字·双指点击统计·单指左滑收起·下滑半屏", cx, height - 28f * density, hintPaint)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=down pointers=${event.pointerCount}")
                if (event.pointerCount == 1) {
                    touchSlide.enter(event.x)
                    rawDownAtMs = event.eventTime
                    rawLastX = event.x
                    rawDownX = event.x
                    rawDownY = event.y
                    rawStepsEmitted = 0
                    singleSwipeFired = false
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=pointer-down pointers=${event.pointerCount}")
                if (event.pointerCount == 2) {
                    twoFingerAnchorX = centroidX(event)
                    twoFingerSlide.enter(centroidX(event))
                    twoFingerDownAtMs = event.eventTime
                    twoFingerStartX = centroidX(event)
                    twoFingerStepsEmitted = 0
                    touchSlide.exit()
                } else if (event.pointerCount > 2) {
                    twoFingerAnchorX = null
                    twoFingerSlide.exit()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFingerAnchorX != null && event.pointerCount == 2) {
                    // 双指质心横移满一步选一个；快速滑动 move 被合并时先走历史点，
                    // 不丢中间步数。右滑下一个（+1）、左滑上一个（-1）。
                    for (h in 0 until event.historySize) {
                        val hx = (event.getHistoricalX(0, h) + event.getHistoricalX(1, h)) / 2f
                        for (dir in twoFingerSlide.move(hx)) slideStep(dir, "two-finger")
                    }
                    for (dir in twoFingerSlide.move(centroidX(event))) slideStep(dir, "two-finger")
                    return true
                }
                if (event.pointerCount == 1 && touchSlide.active && !singleSwipeFired) {
                    val swipe = fullscreenSingleSwipe(event.x - rawDownX, event.y - rawDownY, 80f * density)
                    if (swipe != 0) {
                        singleSwipeFired = true
                        FileLogger.diagnostic("FullscreenSelect",
                            "event=single-swipe kind=${if (swipe == -2) "left-hide" else "down-exit"}")
                        if (swipe == -2) onSwipeLeftHide() else onSwipeDownExit()
                        return true
                    }
                    // 原始单指拖动步进选字。防读屏合成点击坐标跳变误选（上版日志
                    // down 后约 10ms 即触发 slide）：按下 60ms 内的移动只校准锚点不步进；
                    // 单次 move 横跳超过 2.5 步视为合成跳变，重置锚点不步进。
                    // 真实滑动是连续小步移动，不受影响。
                    val jump = kotlin.math.abs(event.x - rawLastX)
                    rawLastX = event.x
                    if (rawSlideStepAllowed(event.eventTime - rawDownAtMs, jump, stepPx)) {
                        for (dir in touchSlide.move(event.x)) if (dir > 0) {
                            rawStepsEmitted++; slideStep(dir, "raw-single")
                        }
                    } else {
                        touchSlide.enter(event.x)
                        if (jump > stepPx * 2.5f) FileLogger.diagnostic("FullscreenSelect",
                            "event=raw-slide-jump-ignored jumpPx=${jump.toInt()}")
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=up pointers=${event.pointerCount}")
                if (twoFingerAnchorX != null || event.pointerCount >= 2) {
                    // 快速双指滑抬起补判定：手指先后抬起、move 稀疏时，用抬起时
                    // 两指质心把没走完的步数补上（只在第一根手指抬起时补一次）。
                    if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.pointerCount == 2) {
                        val displacement = abs(centroidX(event) - twoFingerStartX)
                        if (fullscreenTwoFingerTap(event.eventTime - twoFingerDownAtMs,
                                displacement, stepPx, twoFingerStepsEmitted)) {
                            // 双指轻点不滑动：朗读编辑框统计（共X字共Y行光标位置）。
                            FileLogger.diagnostic("FullscreenSelect", "event=two-finger-tap")
                            lastSlideAtMs = System.currentTimeMillis()
                            onTwoFingerTap()
                        } else {
                            for (dir in twoFingerSlide.finish(centroidX(event))) slideStep(dir, "two-finger-up")
                        }
                    }
                    lastTwoFingerEndAt = System.currentTimeMillis()
                    if (event.actionMasked != MotionEvent.ACTION_POINTER_UP) {
                        twoFingerAnchorX = null
                        twoFingerSlide.exit()
                    }
                    return true
                }
                // 快速单指滑抬起补判定：全程没步进但起止横移满一步，补一步。
                // 合成点击起止同点、横移近零，不会误补；60ms 防跳变只挡 move 步进。
                if (event.actionMasked == MotionEvent.ACTION_UP && !singleSwipeFired) {
                    val swipe = fullscreenSingleSwipe(event.x - rawDownX, event.y - rawDownY, 80f * density)
                    when {
                        swipe == -2 -> onSwipeLeftHide()
                        swipe == -3 -> onSwipeDownExit()
                        rawStepsEmitted == 0 && event.x - rawDownX >= stepPx ->
                            slideStep(1, "raw-single-up")
                    }
                }
                touchSlide.exit()
            }
        }
        if (event.pointerCount == 1 && twoFingerAnchorX == null) {
            detector.onTouchEvent(event)
        }
        return true
    }

    private fun centroidX(event: MotionEvent): Float {
        var sum = 0f
        for (i in 0 until event.pointerCount) sum += event.getX(i)
        return sum / event.pointerCount
    }
}
