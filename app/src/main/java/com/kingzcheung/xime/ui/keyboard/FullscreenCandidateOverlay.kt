package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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

/** 单指下滑回半屏距离（dp）：用户真机日志下滑约885ms拖动触发、80dp太灵敏，调到140dp要滑更长才触发。 */
internal const val FULLSCREEN_SWIPE_DOWN_DP = 140f

/** 单指下滑判定：下滑满 [FULLSCREEN_SWIPE_DOWN_DP] 且纵向为主回半屏；左右滑一律选字，不再收键盘。 */
internal fun fullscreenSingleSwipeDown(dxPx: Float, dyPx: Float, thresholdPx: Float): Boolean =
    dyPx >= thresholdPx && abs(dyPx) > abs(dxPx) * 1.5f

/**
 * 下滑回半屏防读屏合成坐标跳变：按下 60ms 内不判定（合成点击），
 * 单次纵跳超过阈值 2.5 倍视为坐标跳变不判定（锚点重置后真下滑重新累计）。
 * 照左右滑防跳变口径（rawSlideStepAllowed）。
 */
internal fun fullscreenSwipeDownAllowed(elapsedMs: Long, jumpYPx: Float, thresholdPx: Float): Boolean =
    elapsedMs >= RAW_SLIDE_MIN_MS && jumpYPx <= thresholdPx * 2.5f

/** 双指快速滑判定窗：300ms 内抬起且横移满 80dp 横向为主算快速滑；按住超过 300ms 算放屏拖动。 */
internal const val TWO_FINGER_QUICK_MS = 300L

enum class TwoFingerGesture { TAP, QUICK_RIGHT_HIDE, QUICK_LEFT_DELETE, DRAG }

/**
 * 双指手势分类（纯逻辑单测）：轻点念统计；快速右滑收键盘、快速左滑删一字；
 * 按住超过快速窗（或横移未满快速阈值但持续接触）走拖动：左拖按住连删、右拖移光标。
 */
internal fun classifyTwoFinger(durationMs: Long, dxPx: Float, dyPx: Float,
    stepPx: Float, quickThresholdPx: Float, stepsEmitted: Int = 0): TwoFingerGesture = when {
    fullscreenTwoFingerTap(durationMs, abs(dxPx), stepPx, stepsEmitted) -> TwoFingerGesture.TAP
    durationMs <= TWO_FINGER_QUICK_MS && abs(dxPx) >= quickThresholdPx &&
        abs(dxPx) > abs(dyPx) * 1.5f ->
        if (dxPx > 0) TwoFingerGesture.QUICK_RIGHT_HIDE else TwoFingerGesture.QUICK_LEFT_DELETE
    else -> TwoFingerGesture.DRAG
}

/** 选字步进最小间隔：快速滑多步合并会逐个打断朗读听着像跳字，节流到朗读跟得上。 */
internal const val FULLSCREEN_STEP_MIN_INTERVAL_MS = 280L

internal fun fullscreenStepAllowed(nowMs: Long, lastStepAtMs: Long): Boolean =
    nowMs - lastStepAtMs >= FULLSCREEN_STEP_MIN_INTERVAL_MS

internal fun fullscreenClickAllowed(nowMs: Long, lastSlideAtMs: Long, lastCommitAtMs: Long): Boolean =
    nowMs - lastSlideAtMs > FULLSCREEN_SLIDE_CLICK_GUARD_MS &&
        nowMs - lastCommitAtMs > FULLSCREEN_COMMIT_DEDUPE_MS

/**
 * 全屏选字测试版：键盘上方盖一层手势窗口。单指左右拖动/快速滑选字、双击上屏、下滑回半屏；
 * 双指轻点念统计，快速右滑收键盘、快速左滑删一字，放屏左拖按住连删、右拖移光标。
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
    onHideKeyboard: () -> Unit = {},
    onDeleteOnce: () -> Unit = {},
    /** 双指左拖连删每步回调，返回 false 停连删（两段删除删空拼音停下）。 */
    onDeleteTick: () -> Boolean = { false },
    onDeleteHoldEnd: () -> Unit = {},
    onCursorRightStep: () -> Unit = {},
    deleteRepeatMs: Long = 100L,
    onSwipeDownExit: () -> Unit = {},
) {
    val context = LocalContext.current
    val root = LocalView.current
    val move by rememberUpdatedState(onMove)
    val commit by rememberUpdatedState(onCommit)
    val twoFingerTap by rememberUpdatedState(onTwoFingerTap)
    val hideKeyboard by rememberUpdatedState(onHideKeyboard)
    val deleteOnce by rememberUpdatedState(onDeleteOnce)
    val deleteTick by rememberUpdatedState(onDeleteTick)
    val deleteHoldEnd by rememberUpdatedState(onDeleteHoldEnd)
    val cursorRightStep by rememberUpdatedState(onCursorRightStep)
    val swipeDownExit by rememberUpdatedState(onSwipeDownExit)
    val overlay = remember { FullscreenGestureView(context) }
    SideEffect {
        overlay.title = title
        overlay.subtitle = subtitle
        overlay.onMove = { move(it) }
        overlay.onCommit = { commit() }
        overlay.onTwoFingerTap = { twoFingerTap() }
        overlay.onHideKeyboard = { hideKeyboard() }
        overlay.onDeleteOnce = { deleteOnce() }
        overlay.onDeleteTick = { deleteTick() }
        overlay.onDeleteHoldEnd = { deleteHoldEnd() }
        overlay.onCursorRightStep = { cursorRightStep() }
        overlay.deleteRepeatMs = deleteRepeatMs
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
    var onHideKeyboard: () -> Unit = {}
    var onDeleteOnce: () -> Unit = {}
    var onDeleteTick: () -> Boolean = { false }
    var onDeleteHoldEnd: () -> Unit = {}
    var onCursorRightStep: () -> Unit = {}
    var deleteRepeatMs: Long = 100L
    var onSwipeDownExit: () -> Unit = {}

    private val density = resources.displayMetrics.density
    private val stepPx = 40f * density
    private val hoverSlide = FullscreenSlideTracker(stepPx)
    private val touchSlide = FullscreenSlideTracker(stepPx)
    private var twoFingerActive = false
    private var twoFingerDragMode = false
    private var twoFingerStartY = 0f
    private var twoFingerLastX = 0f
    private val cursorSlide = FullscreenSlideTracker(stepPx)
    private var deleteHolding = false
    private val handler = Handler(Looper.getMainLooper())
    private val deleteRepeat = object : Runnable {
        override fun run() {
            if (!deleteHolding) return
            if (!onDeleteTick()) { stopDeleteHold(); return }
            handler.postDelayed(this, deleteRepeatMs.coerceAtLeast(30L))
        }
    }
    private val enterDragMode = Runnable {
        if (!twoFingerActive || twoFingerDragMode) return@Runnable
        twoFingerDragMode = true
        FileLogger.diagnostic("FullscreenSelect", "event=two-finger-drag-mode")
        applyTwoFingerDrag(twoFingerLastX)
    }
    private var rawDownX = 0f
    private var rawDownY = 0f
    private var singleSwipeFired = false
    private var rawStepsEmitted = 0
    private var twoFingerDownAtMs = 0L
    private var twoFingerStartX = 0f
    private var twoFingerStepsEmitted = 0
    private var lastTwoFingerEndAt = 0L
    private var lastSlideAtMs = 0L
    private var lastStepAtMs = 0L
    private var lastCommitAtMs = 0L
    private var rawDownAtMs = 0L
    private var rawLastX = 0f
    private var rawLastY = 0f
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
        contentDescription = "全屏选字，单指左右滑选字双击上屏下滑回半屏，双指点击念统计，快速右滑收键盘快速左滑删字，左拖连删右拖移光标"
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

    /** 步进节流：280ms 内只走一个候选，多余步数丢弃并由调用方重锚，逐个不跳、朗读不被打断。 */
    private fun slideStep(dir: Int, source: String): Boolean {
        val now = System.currentTimeMillis()
        if (!fullscreenStepAllowed(now, lastStepAtMs)) {
            FileLogger.diagnostic("FullscreenSelect", "event=slide-throttled source=$source dir=$dir")
            return false
        }
        lastStepAtMs = now
        lastSlideAtMs = now
        FileLogger.diagnostic("FullscreenSelect", "event=slide source=$source dir=$dir")
        onMove(dir)
        return true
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
                if (steps.isNotEmpty()) {
                    if (slideStep(steps.first(), "hover")) hoverSteps++
                    hoverSlide.enter(event.x)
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
        canvas.drawText("单指滑选字·双指点击统计·下滑半屏", cx, height - 28f * density, hintPaint)
    }

    private fun stopDeleteHold() {
        if (deleteHolding) onDeleteHoldEnd()
        deleteHolding = false
        handler.removeCallbacks(deleteRepeat)
    }

    private fun startDeleteHold() {
        if (deleteHolding) return
        deleteHolding = true
        FileLogger.diagnostic("FullscreenSelect", "event=two-finger-delete-hold-start")
        // 像按住删除键：先删一步，再按删除连删速率连发，抬手停。
        if (!onDeleteTick()) { stopDeleteHold(); return }
        handler.postDelayed(deleteRepeat, deleteRepeatMs.coerceAtLeast(30L))
    }

    /** 双指放屏拖动（已过快速窗）：左拖满一步起连删按住不放；右拖每满一步光标右移一字。 */
    private fun applyTwoFingerDrag(centroidX: Float) {
        val dx = centroidX - twoFingerStartX
        if (dx <= -stepPx) {
            startDeleteHold()
        } else if (dx > -stepPx / 2 && deleteHolding) {
            stopDeleteHold()
        }
        if (dx > 0) {
            for (dir in cursorSlide.move(centroidX)) if (dir > 0) {
                FileLogger.diagnostic("FullscreenSelect", "event=two-finger-cursor-right")
                onCursorRightStep()
            }
        }
    }

    override fun onDetachedFromWindow() {
        stopDeleteHold()
        handler.removeCallbacks(enterDragMode)
        super.onDetachedFromWindow()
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
                    rawLastY = event.y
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
                    twoFingerActive = true
                    twoFingerDragMode = false
                    twoFingerDownAtMs = event.eventTime
                    twoFingerStartX = centroidX(event)
                    twoFingerStartY = centroidY(event)
                    twoFingerLastX = twoFingerStartX
                    twoFingerStepsEmitted = 0
                    cursorSlide.enter(twoFingerStartX)
                    touchSlide.exit()
                    // 快速窗内抬起算快速滑/轻点；按住超过快速窗才进拖动（连删/移光标），
                    // 免得快速右滑收键盘前先把光标拖走。
                    handler.removeCallbacks(enterDragMode)
                    handler.postDelayed(enterDragMode, TWO_FINGER_QUICK_MS)
                } else if (event.pointerCount > 2) {
                    twoFingerActive = false
                    stopDeleteHold()
                    handler.removeCallbacks(enterDragMode)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFingerActive && event.pointerCount == 2) {
                    twoFingerLastX = centroidX(event)
                    if (twoFingerDragMode) applyTwoFingerDrag(twoFingerLastX)
                    return true
                }
                if (event.pointerCount == 1 && touchSlide.active && !singleSwipeFired) {
                    // 下滑回半屏防合成坐标跳变（轻轻一碰就变半屏）：按下 60ms 内只校准
                    // 锚点不判定，单次纵跳超阈值 2.5 倍重置锚点，真下滑重新累计仍生效。
                    val jumpY = abs(event.y - rawLastY)
                    rawLastY = event.y
                    if (!fullscreenSwipeDownAllowed(event.eventTime - rawDownAtMs, jumpY, FULLSCREEN_SWIPE_DOWN_DP * density)) {
                        rawDownX = event.x
                        rawDownY = event.y
                        if (jumpY > FULLSCREEN_SWIPE_DOWN_DP * density * 2.5f) FileLogger.diagnostic("FullscreenSelect",
                            "event=swipe-down-jump-ignored jumpPx=${jumpY.toInt()}")
                    } else if (fullscreenSingleSwipeDown(event.x - rawDownX, event.y - rawDownY, FULLSCREEN_SWIPE_DOWN_DP * density)) {
                        singleSwipeFired = true
                        FileLogger.diagnostic("FullscreenSelect", "event=single-swipe kind=down-exit")
                        onSwipeDownExit()
                        return true
                    }
                    // 单指左右拖动选字（右下一个左上一个）。防读屏合成点击坐标跳变：
                    // 按下 60ms 内只校准锚点，单次横跳超 2.5 步重置锚点不步进。
                    val jump = abs(event.x - rawLastX)
                    rawLastX = event.x
                    if (rawSlideStepAllowed(event.eventTime - rawDownAtMs, jump, stepPx)) {
                        val steps = touchSlide.move(event.x)
                        if (steps.isNotEmpty()) {
                            if (slideStep(steps.first(), "raw-single")) rawStepsEmitted++
                            touchSlide.enter(event.x)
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
                if (twoFingerActive || event.pointerCount >= 2) {
                    if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.pointerCount == 2 &&
                        event.actionMasked != MotionEvent.ACTION_CANCEL) {
                        val cx = centroidX(event)
                        val dx = cx - twoFingerStartX
                        val dy = centroidY(event) - twoFingerStartY
                        val duration = event.eventTime - twoFingerDownAtMs
                        handler.removeCallbacks(enterDragMode)
                        if (!twoFingerDragMode) {
                            when (classifyTwoFinger(duration, dx, dy, stepPx, 80f * density,
                                twoFingerStepsEmitted)) {
                                TwoFingerGesture.TAP -> {
                                    FileLogger.diagnostic("FullscreenSelect", "event=two-finger-tap")
                                    lastSlideAtMs = System.currentTimeMillis()
                                    onTwoFingerTap()
                                }
                                TwoFingerGesture.QUICK_RIGHT_HIDE -> {
                                    FileLogger.diagnostic("FullscreenSelect",
                                        "event=two-finger-quick-right-hide durationMs=$duration")
                                    onHideKeyboard()
                                }
                                TwoFingerGesture.QUICK_LEFT_DELETE -> {
                                    FileLogger.diagnostic("FullscreenSelect",
                                        "event=two-finger-quick-left-delete durationMs=$duration")
                                    onDeleteOnce()
                                }
                                TwoFingerGesture.DRAG -> {
                                    // 横移在一步与快速阈值之间抬起：按拖动语义补一步，
                                    // 右移光标一字、左删一字，不落空。
                                    if (dx >= stepPx) onCursorRightStep()
                                    else if (dx <= -stepPx) onDeleteOnce()
                                }
                            }
                        }
                    }
                    stopDeleteHold()
                    handler.removeCallbacks(enterDragMode)
                    lastTwoFingerEndAt = System.currentTimeMillis()
                    if (event.actionMasked != MotionEvent.ACTION_POINTER_UP) {
                        twoFingerActive = false
                        twoFingerDragMode = false
                    }
                    return true
                }
                // 快速单指滑抬起补判定：整个手势只补一步（已步进过不再补），防快速滑跳字；
                // 合成点击起止同点不会误补，下滑回半屏优先。
                if (event.actionMasked == MotionEvent.ACTION_UP && !singleSwipeFired) {
                    when {
                        fullscreenSwipeDownAllowed(event.eventTime - rawDownAtMs,
                            abs(event.y - rawLastY), FULLSCREEN_SWIPE_DOWN_DP * density) &&
                            fullscreenSingleSwipeDown(event.x - rawDownX, event.y - rawDownY, FULLSCREEN_SWIPE_DOWN_DP * density) ->
                            onSwipeDownExit()
                        event.eventTime - rawDownAtMs >= RAW_SLIDE_MIN_MS &&
                            rawStepsEmitted == 0 && abs(event.x - rawDownX) >= stepPx -> {
                            val dir = if (event.x > rawDownX) 1 else -1
                            if (slideStep(dir, "raw-single-up")) rawStepsEmitted++
                        }
                    }
                }
                touchSlide.exit()
            }
        }
        if (event.pointerCount == 1 && !twoFingerActive) {
            detector.onTouchEvent(event)
        }
        return true
    }

    private fun centroidX(event: MotionEvent): Float {
        var sum = 0f
        for (i in 0 until event.pointerCount) sum += event.getX(i)
        return sum / event.pointerCount
    }

    private fun centroidY(event: MotionEvent): Float {
        var sum = 0f
        for (i in 0 until event.pointerCount) sum += event.getY(i)
        return sum / event.pointerCount
    }
}
