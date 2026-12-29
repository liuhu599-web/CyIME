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
 * 单指横滑步进判定：锚点起每横移满一步选一个候选，左滑下一个（+1）、右滑上一个（-1），
 * 步进后锚点只推进一个步长、余量保留，连滑连续选不丢距离。纯逻辑，单测覆盖。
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
            val dir = if (x < anchor) 1 else -1
            steps += dir
            anchor -= dir * stepPx
        }
        anchorX = anchor
        return steps
    }
}

/** 滑动选字后多久内的 click 不上屏：防滑完抬手/手指先后抬起凑出的误 click。 */
internal const val FULLSCREEN_SLIDE_CLICK_GUARD_MS = 400L

/** 同一次双击可能经无障碍 ACTION_CLICK 与 performClick 两条路重复到达，去重窗。 */
internal const val FULLSCREEN_COMMIT_DEDUPE_MS = 350L

internal fun fullscreenClickAllowed(nowMs: Long, lastSlideAtMs: Long, lastCommitAtMs: Long): Boolean =
    nowMs - lastSlideAtMs > FULLSCREEN_SLIDE_CLICK_GUARD_MS &&
        nowMs - lastCommitAtMs > FULLSCREEN_COMMIT_DEDUPE_MS

/**
 * 全屏选字测试版：键盘上方盖一层手势窗口，单指左右滑选上/下一个候选、双击上屏。
 *
 * 第一版双指原始触摸真机无用：天坦读屏触摸探索把触摸截走，天坦输入法靠私有通道
 * 通知读屏关触摸探索我们没有。改照字母区零停稳的路子：触摸探索下单指拖动给应用发
 * hover 事件（Enter/Move/Exit），手势层 onHoverEvent 收横移步进选字；双击是读屏对
 * 聚焦节点的 click，手势层做成可点击无障碍节点承接。读屏关时原始单指拖动与
 * GestureDetector 双击照常；双指原始触摸保留作兜底。
 * 只盖键盘上方区域，字母区零停稳完全不受影响。高度 = 整屏高 - 键盘窗口高。
 */
@Composable
fun FullscreenCandidateOverlay(
    enabled: Boolean,
    title: String,
    subtitle: String,
    onMove: (Int) -> Unit,
    onCommit: () -> Unit,
) {
    val context = LocalContext.current
    val root = LocalView.current
    val move by rememberUpdatedState(onMove)
    val commit by rememberUpdatedState(onCommit)
    val overlay = remember { FullscreenGestureView(context) }
    SideEffect {
        overlay.title = title
        overlay.subtitle = subtitle
        overlay.onMove = { move(it) }
        overlay.onCommit = { commit() }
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
        FileLogger.diagnostic("FullscreenSelect",
            "event=enable height=$height keyboardHeight=$keyboardHeight screenH=${metrics.heightPixels}")
        root.post {
            if (cancelled) return@post
            val ok = root.windowToken != null && overlay.parent == null &&
                runCatching { wm.addView(overlay, params) }.isSuccess
            added = ok
            FileLogger.diagnostic("FullscreenSelect",
                "event=window-add ok=$ok token=${root.windowToken != null}")
        }
        onDispose {
            cancelled = true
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

    private val density = resources.displayMetrics.density
    private val stepPx = 40f * density
    private val hoverSlide = FullscreenSlideTracker(stepPx)
    private val touchSlide = FullscreenSlideTracker(stepPx)
    private var twoFingerAnchorX: Float? = null
    private var lastTwoFingerEndAt = 0L
    private var lastSlideAtMs = 0L
    private var lastCommitAtMs = 0L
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
        contentDescription = "全屏选字，单指左右滑选字，双击上屏"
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
                    hoverSteps++
                    slideStep(dir, "hover")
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
        canvas.drawText("单指左右滑选字，双击上屏", cx, height - 28f * density, hintPaint)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=down pointers=${event.pointerCount}")
                if (event.pointerCount == 1) touchSlide.enter(event.x)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=pointer-down pointers=${event.pointerCount}")
                if (event.pointerCount == 2) {
                    twoFingerAnchorX = centroidX(event)
                    touchSlide.exit()
                } else if (event.pointerCount > 2) {
                    twoFingerAnchorX = null
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val anchor = twoFingerAnchorX
                if (anchor != null && event.pointerCount == 2) {
                    // 双指原始触摸兜底保留：质心横移满一步选一个。
                    val cx = centroidX(event)
                    val dx = cx - anchor
                    if (abs(dx) >= stepPx) {
                        slideStep(if (dx < 0) 1 else -1, "two-finger")
                        twoFingerAnchorX = cx
                    }
                    return true
                }
                if (event.pointerCount == 1 && touchSlide.active) {
                    // 读屏关时原始单指拖动同样步进选字。
                    for (dir in touchSlide.move(event.x)) slideStep(dir, "raw-single")
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=up pointers=${event.pointerCount}")
                if (twoFingerAnchorX != null || event.pointerCount >= 2) {
                    lastTwoFingerEndAt = System.currentTimeMillis()
                    if (event.actionMasked != MotionEvent.ACTION_POINTER_UP) twoFingerAnchorX = null
                    return true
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
