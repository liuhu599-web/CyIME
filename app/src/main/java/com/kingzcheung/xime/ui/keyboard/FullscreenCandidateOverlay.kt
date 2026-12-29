package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
 * 全屏选字测试版（照天坦结构）：键盘上方盖一层透明手势窗口收触摸，
 * 双指左右滑选上/下一个候选，单指双击上屏选中候选。
 * 天坦是整屏高窗口再把键盘区触摸转发回键盘；这里只盖键盘上方区域，
 * 字母区零停稳完全不受影响。高度 = 整屏高 - 键盘窗口高。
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
        root.post {
            if (root.windowToken != null && overlay.parent == null) {
                runCatching { wm.addView(overlay, params); added = true }
            }
        }
        onDispose {
            if (added || overlay.parent != null) runCatching { wm.removeView(overlay) }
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
    private var twoFingerAnchorX: Float? = null
    private var lastTwoFingerEndAt = 0L
    private var pointerDownAt = 0L

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            // 双指刚结束时手指先后抬起可能凑成双击，300ms 内不算（天坦同思路延迟防误判）。
            if (System.currentTimeMillis() - lastTwoFingerEndAt > 300) onCommit()
            return true
        }
    })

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
        canvas.drawText("双指左右滑选字，单指双击上屏", cx, height - 28f * density, hintPaint)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == 2) {
                    twoFingerAnchorX = centroidX(event)
                    pointerDownAt = System.currentTimeMillis()
                } else if (event.pointerCount > 2) {
                    twoFingerAnchorX = null
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val anchor = twoFingerAnchorX
                if (anchor != null && event.pointerCount == 2) {
                    val cx = centroidX(event)
                    val dx = cx - anchor
                    if (abs(dx) >= stepPx) {
                        // 左滑下一个，右滑上一个；每走一步重置锚点，连滑连续选。
                        onMove(if (dx < 0) 1 else -1)
                        twoFingerAnchorX = cx
                    }
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (twoFingerAnchorX != null || event.pointerCount >= 2) {
                    // 手指先后抬起：记结束时刻，100ms 内不重置判定（天坦 decreasePointerCountDelay 同思路）。
                    lastTwoFingerEndAt = System.currentTimeMillis()
                    if (event.actionMasked != MotionEvent.ACTION_POINTER_UP) twoFingerAnchorX = null
                    return true
                }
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
