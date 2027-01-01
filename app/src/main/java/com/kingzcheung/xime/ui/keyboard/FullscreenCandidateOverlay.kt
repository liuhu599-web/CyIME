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
 * 进全屏播报与手势层 contentDescription 的简短状态：只报全屏和有没有候选，
 * 不再每次念 90 多字手势说明（完整说明放关于/帮助页）。有候选含联想，
 * 与全屏候选列表口径一致（候选优先、没有候选选联想）。
 */
internal fun fullscreenStatusLabel(hasCandidates: Boolean): String =
    if (hasCandidates) "全屏，有候选" else "全屏，无候选"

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

/** 单指下滑回半屏距离：上半屏（手势层）高度的一半，用户定按距离触发、快速下滑距离够照样触发。 */
internal fun fullscreenSwipeDownThresholdPx(overlayHeightPx: Int): Float = overlayHeightPx / 2f

/** 单指下滑判定：下滑满上半屏一半且纵向为主回半屏；左右快速滑选字、按住拖动移光标。 */
internal fun fullscreenSingleSwipeDown(dxPx: Float, dyPx: Float, thresholdPx: Float): Boolean =
    dyPx >= thresholdPx && abs(dyPx) > abs(dxPx) * 1.5f

/** 单指上滑上屏距离（审核测试版 80→60dp）：单手快拨常只有 55–70dp，80 太严静默失效。 */
internal const val FULLSCREEN_SWIPE_UP_THRESHOLD_DP = 60f

/** 单指上滑所选字上屏判定：上移满阈值且纵向为主（斜度放宽 1.5→1.2，拇指自然斜推也算），
 *  抬手才激活（滑过滑回不触发）。 */
internal fun fullscreenSingleSwipeUpCommit(dxPx: Float, dyPx: Float, thresholdPx: Float): Boolean =
    dyPx <= -thresholdPx && abs(dyPx) > abs(dxPx) * 1.2f

/** 横移锁定选候选判定（审核测试版抬高门槛）：旧 stepPx*0.5+1.5 倍，斜上滑起步带横移
 *  先锁死横滑误切一个字再上滑上屏第二个；现 >0.8 步且横移 > 纵移 1.8 倍才锁。 */
internal fun fullscreenHorizontalLock(dxPx: Float, dyPx: Float, stepPx: Float): Boolean =
    abs(dxPx) > stepPx * 0.8f && abs(dxPx) > abs(dyPx) * 1.8f

enum class SingleHorizontalAction { SELECT_CANDIDATE, DRAG_CURSOR, NONE }

/**
 * 单指横移锁定后干什么（纯逻辑单测）：有候选锁定选字（快滑选字照旧）；
 * 无候选（候选与联想都空、只有编辑框文字）横滑直接进移光标，不等按住 300ms，
 * 也不被横锁抢去空选字（旧版按下 300ms 内横滑只震动、光标不动还不朗读）。
 * 横移没明显为主返回 NONE，继续等上滑/下滑/按住拖光标判定。
 */
internal fun fullscreenSingleHorizontalAction(hasCandidates: Boolean, dxPx: Float, dyPx: Float,
    stepPx: Float): SingleHorizontalAction = when {
    !fullscreenHorizontalLock(dxPx, dyPx, stepPx) -> SingleHorizontalAction.NONE
    hasCandidates -> SingleHorizontalAction.SELECT_CANDIDATE
    else -> SingleHorizontalAction.DRAG_CURSOR
}

/**
 * 下滑回半屏防读屏合成坐标跳变：按下 60ms 内不判定（合成点击），
 * 单次纵跳超过阈值 2.5 倍视为坐标跳变不判定（锚点重置后真下滑重新累计）。
 * 照左右滑防跳变口径（rawSlideStepAllowed）。
 */
internal fun fullscreenSwipeDownAllowed(elapsedMs: Long, jumpYPx: Float, thresholdPx: Float): Boolean =
    elapsedMs >= RAW_SLIDE_MIN_MS && jumpYPx <= thresholdPx * 2.5f

/** 双指快速滑判定窗：300ms 内抬起且横移满 80dp 横向为主算快速滑；按住超过 300ms 算放屏拖动。 */
internal const val TWO_FINGER_QUICK_MS = 300L

/** 单指分工判定窗：300ms 内抬起横移满一步算快速滑选候选；按住超过 300ms 算放屏拖动移光标。 */
internal const val SINGLE_FINGER_QUICK_MS = 300L

enum class SingleFingerGesture { QUICK_SELECT, DRAG_CURSOR, NONE }

/** 单指手势分类（纯逻辑单测）：快速左右滑选字；按住拖动移光标；短按小移不算。 */
internal fun classifySingleFinger(durationMs: Long, dxPx: Float, dyPx: Float,
    stepPx: Float): SingleFingerGesture = when {
    durationMs > SINGLE_FINGER_QUICK_MS -> SingleFingerGesture.DRAG_CURSOR
    abs(dxPx) >= stepPx && abs(dxPx) > abs(dyPx) * 1.5f -> SingleFingerGesture.QUICK_SELECT
    else -> SingleFingerGesture.NONE
}

enum class TwoFingerGesture { TAP, QUICK_RIGHT_HIDE, QUICK_LEFT_DELETE, SWIPE_UP_TOOLBAR, DRAG }

/**
 * 双指手势分类（纯逻辑单测）：轻点念统计；快速右滑收键盘、快速左滑删一字；
 * 上滑满 80dp 纵向为主开/关工具栏（抬手才激活，滑动中不触发、滑过滑回不触发）；
 * 按住超过快速窗走拖动：左移移动删（移多少删多少）、右移移光标。
 */
internal fun classifyTwoFinger(durationMs: Long, dxPx: Float, dyPx: Float,
    stepPx: Float, quickThresholdPx: Float, stepsEmitted: Int = 0): TwoFingerGesture = when {
    fullscreenTwoFingerTap(durationMs, maxOf(abs(dxPx), abs(dyPx)), stepPx, stepsEmitted) -> TwoFingerGesture.TAP
    dyPx <= -quickThresholdPx && abs(dyPx) > abs(dxPx) * 1.5f ->
        TwoFingerGesture.SWIPE_UP_TOOLBAR
    durationMs <= TWO_FINGER_QUICK_MS && abs(dxPx) >= quickThresholdPx &&
        abs(dxPx) > abs(dyPx) * 1.5f ->
        if (dxPx > 0) TwoFingerGesture.QUICK_RIGHT_HIDE else TwoFingerGesture.QUICK_LEFT_DELETE
    else -> TwoFingerGesture.DRAG
}

/** 双指上滑开工具栏判定（拖动中途用）：上移满阈值且纵向为主。 */
internal fun fullscreenTwoFingerSwipeUp(dxPx: Float, dyPx: Float, thresholdPx: Float): Boolean =
    dyPx <= -thresholdPx && abs(dyPx) > abs(dxPx) * 1.5f

/**
 * 选字步进最小间隔（审核测试版 280→120）：280 会吞掉正常快滑（实测间隔约 250ms
 * 划两下丢一下）；120 允许新词打断上一句播报，手势不丢优先。
 */
internal const val FULLSCREEN_STEP_MIN_INTERVAL_MS = 120L

internal fun fullscreenStepAllowed(nowMs: Long, lastStepAtMs: Long): Boolean =
    nowMs - lastStepAtMs >= FULLSCREEN_STEP_MIN_INTERVAL_MS

/** 全屏单指拖光标轻节流间隔：快滑实测步进间隔最短 24ms，连续播报会被读屏打断吞字。 */
internal const val FULLSCREEN_CURSOR_STEP_MIN_INTERVAL_MS = 50L

/** 待发出的拖光标一步：方向加日志来源（只记来源不记文字）。 */
internal data class FullscreenCursorStep(val dir: Int, val source: String)

/**
 * 拖光标步进节流器（纯逻辑单测）：第一步立即发出，后续步至少隔 50ms 依次发出。
 * 与选字节流不同，这里不丢步——每步对应光标走一字，丢步会让光标少走、抬手也补不回；
 * 快滑多出的步先排队，手指停下或抬起后继续按间隔走完，每字都有机会朗读。
 */
internal class FullscreenCursorStepPacer(
    private val minIntervalMs: Long = FULLSCREEN_CURSOR_STEP_MIN_INTERVAL_MS,
) {
    private val pending = ArrayDeque<FullscreenCursorStep>()
    private var lastEmittedAtMs: Long? = null

    val pendingCount: Int get() = pending.size

    /** 新步入队并尝试发出一步；返回本次实际发出的步（0 或 1 步）。 */
    fun offer(steps: List<FullscreenCursorStep>, nowMs: Long): List<FullscreenCursorStep> {
        pending.addAll(steps)
        return drain(nowMs)
    }

    /** 到间隔才发出队首一步；没到间隔或队列为空返回空。 */
    fun drain(nowMs: Long): List<FullscreenCursorStep> {
        if (pending.isEmpty()) return emptyList()
        val last = lastEmittedAtMs
        if (last != null && nowMs - last < minIntervalMs) return emptyList()
        lastEmittedAtMs = nowMs
        return listOf(pending.removeFirst())
    }

    /** 下一步还要等多久；队列为空返回 null（不用再排定时器）。 */
    fun nextDelayMs(nowMs: Long): Long? {
        if (pending.isEmpty()) return null
        val last = lastEmittedAtMs ?: return 0L
        return (minIntervalMs - (nowMs - last)).coerceAtLeast(0L)
    }

    /**
     * 清掉还没发出的步（新一轮手势/双指/上屏/回半屏/窗口摘除时防旧步串扰）。
     * 上次发出时刻保留：紧接着的新步仍与上一句播报隔开，不被打断。
     */
    fun clear() {
        pending.clear()
    }
}

internal fun fullscreenClickAllowed(nowMs: Long, lastSlideAtMs: Long, lastCommitAtMs: Long): Boolean =
    nowMs - lastSlideAtMs > FULLSCREEN_SLIDE_CLICK_GUARD_MS &&
        nowMs - lastCommitAtMs > FULLSCREEN_COMMIT_DEDUPE_MS

/**
 * 全屏当前选中索引（纯逻辑单测）：新音节/新联想列表刚到、归零还没落状态时
 * （resetPending）按第 1 个算；否则用状态里的索引，夹到列表范围内。
 * 调用方必须无条件读索引状态再传进来：旧写法只在归零判定不成立时才读状态，
 * 新联想列表首帧没读到状态，滑动写索引不触发重组，onMove 闭包一直拿着
 * 第 1 个算下一步，滑来滑去永远只到第 2 个（2027-01-01 真机实锤）。
 */
internal fun fullscreenEffectiveIndex(currentIndex: Int, size: Int, resetPending: Boolean): Int =
    (if (resetPending) 0 else currentIndex).coerceIn(0, (size - 1).coerceAtLeast(0))

/** 全屏滑动下一步索引：从实时索引出发（不靠闭包捕获的旧索引），到头停住不绕回。 */
internal fun fullscreenNextIndex(currentIndex: Int, delta: Int, size: Int, resetPending: Boolean): Int =
    (fullscreenEffectiveIndex(currentIndex, size, resetPending) + delta)
        .coerceIn(0, (size - 1).coerceAtLeast(0))

/**
 * 全屏选字测试版：键盘上方盖一层手势窗口。单指快速左右滑选字、按住拖动移光标、
 * 上滑所选字上屏、双击上屏（无候选双击跳光标开头/结尾）、下滑回半屏；
 * 双指轻点念统计，快速右滑收键盘、快速左滑删一字，上滑开/关工具栏，
 * 放屏左移移动删（移多少删多少）、右移移光标。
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
    /** 双指左移移动删每步（40dp）回调一次：先清候选一次，再逐步删编辑框。 */
    onDeleteStep: () -> Unit = {},
    onDeleteDragEnd: () -> Unit = {},
    onCursorStep: (Int) -> Unit = {},
    /** 单指按住拖动移光标（挪到某字解释该字）；不传则同 onCursorStep。 */
    onSingleCursorStep: ((Int) -> Unit)? = null,
    /** 有候选（含联想）双击上屏；没有候选双击跳光标开头/结尾切换。 */
    hasCandidates: Boolean = true,
    onDoubleTapNoCandidate: () -> Unit = {},
    onTwoFingerSwipeUp: () -> Unit = {},
    windowShownCount: Long = 0,
    onSwipeDownExit: () -> Unit = {},
    /** 工具栏打开时手势层缩到顶部一条、穿透区同高，上半屏其余区域恢复触摸浏览摸选工具栏。 */
    toolbarShown: Boolean = false,
) {
    val context = LocalContext.current
    val root = LocalView.current
    val move by rememberUpdatedState(onMove)
    val commit by rememberUpdatedState(onCommit)
    val twoFingerTap by rememberUpdatedState(onTwoFingerTap)
    val hideKeyboard by rememberUpdatedState(onHideKeyboard)
    val deleteOnce by rememberUpdatedState(onDeleteOnce)
    val deleteStep by rememberUpdatedState(onDeleteStep)
    val deleteDragEnd by rememberUpdatedState(onDeleteDragEnd)
    val cursorStep by rememberUpdatedState(onCursorStep)
    val singleCursorStep by rememberUpdatedState(onSingleCursorStep)
    val doubleTapNoCandidate by rememberUpdatedState(onDoubleTapNoCandidate)
    val twoFingerSwipeUp by rememberUpdatedState(onTwoFingerSwipeUp)
    val swipeDownExit by rememberUpdatedState(onSwipeDownExit)
    val overlay = remember { FullscreenGestureView(context) }
    // hover 到达手势层 = 读屏还在触摸探索、穿透还没真生效：只记日志，
    // 绝不重设穿透（重设打断接管，日志 attempt1-11 才 effective 的教训）。
    // 穿透只设一次等生效，hover 单指路在此期间照旧可用。
    val passthroughRef = remember { arrayOfNulls<TatansPassthrough>(1) }
    var lastHoverHealAtMs = remember { 0L }
    // 工具栏开/关只改手势层高度并设一次新穿透区域，不销毁重建穿透实例
    // （旧版 DisposableEffect 带 toolbarShown 键，每次开关都清一次再设一次，
    // 清/设反复打断读屏接管，工具栏上半屏摸索不了）。
    val lastToolbarShown = remember { arrayOfNulls<Boolean>(1) }
    val toolbarShownState = rememberUpdatedState(toolbarShown)
    SideEffect {
        overlay.title = title
        overlay.subtitle = subtitle
        overlay.onMove = { move(it) }
        overlay.onCommit = { commit() }
        overlay.onTwoFingerTap = { twoFingerTap() }
        overlay.onHideKeyboard = { hideKeyboard() }
        overlay.onDeleteOnce = { deleteOnce() }
        overlay.onDeleteStep = { deleteStep() }
        overlay.onDeleteDragEnd = { deleteDragEnd() }
        overlay.onCursorStep = { cursorStep(it) }
        overlay.onSingleCursorStep = { (singleCursorStep ?: cursorStep)(it) }
        overlay.hasCandidates = hasCandidates
        // 手势层描述只报简短状态，随候选有无更新；完整手势说明在关于/帮助页。
        overlay.contentDescription = fullscreenStatusLabel(hasCandidates)
        overlay.onDoubleTapNoCandidate = { doubleTapNoCandidate() }
        overlay.onTwoFingerSwipeUp = { twoFingerSwipeUp() }
        overlay.onRawTouchWhileFullscreen = { passthroughRef[0]?.markEffective() }
        overlay.onHoverWhileFullscreen = {
            val now = System.currentTimeMillis()
            if (now - lastHoverHealAtMs > 1000) {
                lastHoverHealAtMs = now
                FileLogger.diagnostic("FullscreenSelect", "event=hover-passthrough-not-effective")
            }
        }
        overlay.onSwipeDownExit = { swipeDownExit() }
        if (enabled && overlay.parent != null && lastToolbarShown[0] != null &&
            lastToolbarShown[0] != toolbarShown) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getMetrics(metrics)
            val keyboardHeight = root.height.takeIf { it > 0 } ?: (metrics.heightPixels * 2 / 5)
            val fullHeight = (metrics.heightPixels - keyboardHeight).coerceAtLeast(200)
            val height = if (toolbarShown)
                minOf(fullHeight, (160 * overlay.resources.displayMetrics.density).toInt())
                else fullHeight
            val lp = overlay.layoutParams as? WindowManager.LayoutParams
            if (lp != null && lp.height != height) {
                lp.height = height
                runCatching { wm.updateViewLayout(overlay, lp) }
                FileLogger.diagnostic("FullscreenSelect",
                    "event=toolbar-resize toolbarShown=$toolbarShown height=$height")
                passthroughRef[0]?.start(metrics.widthPixels, height)
            }
        }
        if (enabled) lastToolbarShown[0] = toolbarShown
        overlay.invalidate()
    }
    // 手势层随键盘窗口每次显示重加：默认全屏时本层在窗口显示前就组合出来，
    // 旧版 effect 键只有 enabled/root，显示后不重跑，手势层绑在未显示窗口的
    // token 上触摸进不来（工具栏点全屏是显示后才加所以正常）。键里带
    // windowShownCount，窗口一显示就销毁重加并重设穿透；token/attach 未就绪
    // 时重试到就绪为止，不再一次失败整段失效。
    DisposableEffect(enabled, root, windowShownCount) {
        if (!enabled) return@DisposableEffect onDispose { }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getMetrics(metrics)
        var added = false
        var cancelled = false
        var attempts = 0
        val passthrough = TatansPassthrough(context.applicationContext)
        passthroughRef[0] = passthrough
        val handler = Handler(Looper.getMainLooper())
        fun attempt() {
            if (cancelled) return
            if (added) return // 已加上不再重设穿透（重设打断接管）；绑定自愈在穿透内部。
            attempts++
            val keyboardHeight = root.height.takeIf { it > 0 } ?: (metrics.heightPixels * 2 / 5)
            val fullHeight = (metrics.heightPixels - keyboardHeight).coerceAtLeast(200)
            // 工具栏打开：手势层与穿透区只占顶部 160dp 一条（双指上滑关闭在此条内做），
            // 上半屏其余区域触摸浏览恢复，手指从上半屏摸索能落到键盘区顶部工具栏行；
            // 旧版整层盖满上半屏+穿透同高，从上半屏摸索永远进不了工具栏。
            val height = if (toolbarShownState.value) minOf(fullHeight, (160 * overlay.resources.displayMetrics.density).toInt())
                else fullHeight
            val token = root.windowToken
            if (token == null || !root.isAttachedToWindow) {
                if (attempts <= 150) {
                    FileLogger.diagnostic("FullscreenSelect",
                        "event=window-add-wait attempt=$attempts token=${token != null} attached=${root.isAttachedToWindow}")
                    handler.postDelayed({ attempt() }, 100)
                } else {
                    FileLogger.diagnostic("FullscreenSelect", "event=window-add-giveup attempts=$attempts")
                }
                return
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                height,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP
                this.token = token
            }
            val ok = overlay.parent == null &&
                runCatching { wm.addView(overlay, params) }.isSuccess
            added = ok
            FileLogger.diagnostic("FullscreenSelect",
                "event=enable height=$height toolbarShown=${toolbarShownState.value} keyboardHeight=$keyboardHeight screenH=${metrics.heightPixels} shown=$windowShownCount")
            FileLogger.diagnostic("FullscreenSelect",
                "event=window-add ok=$ok attempt=$attempts token=true")
            if (ok && !cancelled) {
                passthrough.start(metrics.widthPixels, height)
                // 开机首次打开：键盘窗口高度可能后到，校验手势层高度；
                // 高度真变了才改布局并设一次新穿透区域，同尺寸绝不重设。
                var verifyCount = 0
                fun verify() {
                    if (cancelled || !added) return
                    verifyCount++
                    val kbH = root.height.takeIf { it > 0 }
                    val wantHeight = kbH?.let {
                        val full = (metrics.heightPixels - it).coerceAtLeast(200)
                        if (toolbarShownState.value) minOf(full, (160 * overlay.resources.displayMetrics.density).toInt()) else full
                    }
                    if (wantHeight != null && overlay.height > 0 &&
                        kotlin.math.abs(wantHeight - overlay.height) > 8) {
                        val lp = overlay.layoutParams as? WindowManager.LayoutParams
                        if (lp != null) {
                            lp.height = wantHeight
                            runCatching { wm.updateViewLayout(overlay, lp) }
                            FileLogger.diagnostic("FullscreenSelect",
                                "event=window-resize verify=$verifyCount height=$wantHeight keyboardHeight=$kbH")
                            // 尺寸真变才设一次新区域；窗口隐藏时不设（退出已清，
                            // 桌面/设置页触摸浏览不能再被抢，看 windowVisibility）。
                            if (root.isShown && root.windowVisibility == View.VISIBLE)
                                passthrough.start(metrics.widthPixels, wantHeight)
                        }
                    }
                    if (verifyCount < 20) handler.postDelayed({ verify() }, 1000)
                }
                handler.postDelayed({ verify() }, 600)
            } else if (!cancelled && attempts <= 150) {
                handler.postDelayed({ attempt() }, 100)
            }
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { attempt() }
            override fun onViewDetachedFromWindow(v: View) {}
        }
        root.addOnAttachStateChangeListener(attachListener)
        root.post { attempt() }
        onDispose {
            cancelled = true
            handler.removeCallbacksAndMessages(null)
            root.removeOnAttachStateChangeListener(attachListener)
            passthrough.release()
            if (passthroughRef[0] === passthrough) passthroughRef[0] = null
            if (added || overlay.parent != null) runCatching { wm.removeView(overlay) }
            FileLogger.diagnostic("FullscreenSelect", "event=disable added=$added shown=$windowShownCount")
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
    var onDeleteStep: () -> Unit = {}
    var onDeleteDragEnd: () -> Unit = {}
    var onCursorStep: (Int) -> Unit = {}
    var onSingleCursorStep: (Int) -> Unit = {}
    var hasCandidates: Boolean = true
    var onDoubleTapNoCandidate: () -> Unit = {}
    var onTwoFingerSwipeUp: () -> Unit = {}
    var onHoverWhileFullscreen: () -> Unit = {}
    var onRawTouchWhileFullscreen: () -> Unit = {}
    var onSwipeDownExit: () -> Unit = {}

    private val density = resources.displayMetrics.density
    private val stepPx = 40f * density
    private val hoverSlide = FullscreenSlideTracker(stepPx)
    private val touchSlide = FullscreenSlideTracker(stepPx)
    private var twoFingerActive = false
    private var twoFingerDragMode = false
    private var twoFingerStartY = 0f
    private var twoFingerLastX = 0f
    private var twoFingerLastY = 0f
    private var twoFingerSwipeUpFired = false
    // 双指拖动步进：左移每满 40dp 删一步、右移每满 40dp 光标右移一字，同一锚点
    // 余量保留；停下不删（无定时连删），右移不恢复已删文字。
    private val twoFingerSlide = FullscreenSlideTracker(stepPx)
    private val handler = Handler(Looper.getMainLooper())
    private val enterDragMode = Runnable {
        if (!twoFingerActive || twoFingerDragMode) return@Runnable
        twoFingerDragMode = true
        FileLogger.diagnostic("FullscreenSelect", "event=two-finger-drag-mode")
        applyTwoFingerDrag(twoFingerLastX, twoFingerLastY)
    }
    private var rawDownX = 0f
    private var rawDownY = 0f
    /** 按下原点（不随防跳变校准重置）：横移锁定按它算，免得头 60ms 锚点跟随吃掉横移量、锁定迟到。 */
    private var rawStartX = 0f
    private var rawStartY = 0f
    /** 上滑上屏独立起点（审核测试版）：只在 ACTION_DOWN 记，不被下滑防跳变的 60ms
     *  锚点覆盖吃掉快上滑前半段距离（旧版 rawDownY 被覆盖、上滑整次失效）。 */
    private var swipeUpStartX = 0f
    private var swipeUpStartY = 0f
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
    // 单指新分工：300ms 内快速左右滑选候选；按住超过 300ms 进拖动移光标（左右都移）。
    private var singleDragMode = false
    // 横移已明显为主：取消移光标定时器并锁定选候选，滑慢一点不误进移光标（审核测试版）。
    private var singleHorizontalLocked = false
    private val singleCursorSlide = FullscreenSlideTracker(stepPx)
    private var hoverDownAtMs = 0L
    private var hoverDownX = 0f
    private var hoverDownY = 0f
    private var hoverDragMode = false
    private var hoverHorizontalLocked = false
    private val hoverCursorSlide = FullscreenSlideTracker(stepPx)
    // 拖光标轻节流：raw 与 hover 两条路共用一个节流器，步不丢、按 50ms 间隔依次发出。
    private val singleCursorPacer = FullscreenCursorStepPacer()
    private var singleCursorDrainScheduled = false
    private val drainSingleCursorSteps = Runnable {
        singleCursorDrainScheduled = false
        emitSingleCursorSteps(singleCursorPacer.drain(System.currentTimeMillis()))
        scheduleSingleCursorDrain()
    }
    private val enterSingleDragMode = Runnable {
        if (singleDragMode || twoFingerActive) return@Runnable
        singleDragMode = true
        singleCursorSlide.enter(rawLastX)
        FileLogger.diagnostic("FullscreenSelect", "event=single-drag-cursor-mode")
    }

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
        // 简短状态，组合时 SideEffect 按 hasCandidates 更新（全屏，有候选/无候选）。
        contentDescription = fullscreenStatusLabel(hasCandidates)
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
        // 真上屏/跳开头结尾前清掉排队中的拖光标步，防上屏后旧步再挪光标。
        clearPendingSingleCursorSteps()
        // 没有候选（含联想）时双击不空上屏，改跳光标开头/结尾切换。
        if (hasCandidates) onCommit() else {
            FileLogger.diagnostic("FullscreenSelect", "event=double-tap-no-candidate source=$source")
            onDoubleTapNoCandidate()
        }
    }

    /** 单指上滑抬手上屏当前选中：有候选才上屏；与双击共用去重窗防重复上屏，
     *  但不受滑动后 click 防误触窗限制（上滑本身就是明确上屏动作）。 */
    private fun trySwipeUpCommit(source: String) {
        if (!hasCandidates) {
            FileLogger.diagnostic("FullscreenSelect", "event=single-swipe-up-no-candidate source=$source")
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastCommitAtMs <= FULLSCREEN_COMMIT_DEDUPE_MS) return
        lastCommitAtMs = now
        clearPendingSingleCursorSteps()
        FileLogger.diagnostic("FullscreenSelect", "event=single-swipe-up-commit source=$source")
        onCommit()
    }

    override fun performClick(): Boolean {
        // 部分读屏双击走 performClick 而非 ACTION_CLICK；与 delegate 共用去重窗防双上屏。
        tryCommit("perform-click")
        return true
    }

    /** 步进节流：120ms 内只走一个候选，多余步数丢弃。无候选不空选字、不震动。 */
    private fun slideStep(dir: Int, source: String): Boolean {
        if (!hasCandidates) {
            FileLogger.diagnostic("FullscreenSelect",
                "event=slide-no-candidate-skip source=$source dir=$dir")
            return false
        }
        val now = System.currentTimeMillis()
        if (!fullscreenStepAllowed(now, lastStepAtMs)) {
            FileLogger.diagnostic("FullscreenSelect", "event=slide-throttled source=$source dir=$dir")
            return false
        }
        lastStepAtMs = now
        lastSlideAtMs = now
        FileLogger.diagnostic("FullscreenSelect", "event=slide source=$source dir=$dir")
        // 全屏快滑选候选每选一个轻震（第43版重打用户定，与半屏摸选同一逻辑）。
        srFullscreenTick(this)
        onMove(dir)
        return true
    }

    /**
     * 拖光标步进轻节流入口：步先入队，第一步立即移光标朗读，后续步按 50ms 间隔
     * 依次发出（不丢步、光标不短走）；快滑排队的步在停下/抬手后继续走完。
     * [source] 是日志片段（如 event=single-cursor），发出时才记日志与轻震。
     */
    private fun enqueueSingleCursorSteps(dirs: List<Int>, source: String) {
        if (dirs.isEmpty()) return
        val steps = dirs.map { FullscreenCursorStep(it, source) }
        emitSingleCursorSteps(singleCursorPacer.offer(steps, System.currentTimeMillis()))
        if (singleCursorPacer.pendingCount > 0) {
            FileLogger.diagnostic("FullscreenSelect",
                "event=cursor-step-queued pending=${singleCursorPacer.pendingCount}")
        }
        scheduleSingleCursorDrain()
    }

    private fun emitSingleCursorSteps(steps: List<FullscreenCursorStep>) {
        for (step in steps) {
            FileLogger.diagnostic("FullscreenSelect", "${step.source} dir=${step.dir}")
            // 全屏单指拖光标每移一字轻震（第43版重打用户定），与发出时机同步。
            srFullscreenTick(this)
            onSingleCursorStep(step.dir)
        }
    }

    private fun scheduleSingleCursorDrain() {
        if (singleCursorDrainScheduled) return
        val delayMs = singleCursorPacer.nextDelayMs(System.currentTimeMillis()) ?: return
        singleCursorDrainScheduled = true
        handler.postDelayed(drainSingleCursorSteps, delayMs)
    }

    /** 清掉还没发出的拖光标步：新一轮手势/双指/上屏/回半屏/摘除时防旧步串扰。 */
    private fun clearPendingSingleCursorSteps() {
        if (singleCursorPacer.pendingCount > 0) {
            FileLogger.diagnostic("FullscreenSelect",
                "event=cursor-step-cleared pending=${singleCursorPacer.pendingCount}")
        }
        singleCursorPacer.clear()
        handler.removeCallbacks(drainSingleCursorSteps)
        singleCursorDrainScheduled = false
    }

    /**
     * 读屏触摸探索的主路：单指拖动产生 hover Enter/Move/Exit（与字母区零停稳同一机制）。
     * Enter 记锚点，Move 每满 40dp 选一个并朗读解释（onMove 里），Exit 清锚点。
     */
    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> {
                // 新一轮手势开始：上一轮排队没走完的拖光标步作废，不与新动作串扰。
                clearPendingSingleCursorSteps()
                hoverSlide.enter(event.x)
                hoverMoves = 0
                hoverSteps = 0
                hoverDownAtMs = event.eventTime
                hoverDownX = event.x
                hoverDownY = event.y
                hoverDragMode = false
                hoverHorizontalLocked = false
                FileLogger.diagnostic("FullscreenSelect", "event=hover-enter")
                onHoverWhileFullscreen()
            }
            MotionEvent.ACTION_HOVER_MOVE -> {
                hoverMoves++
                val elapsed = event.eventTime - hoverDownAtMs
                // 横移明显为主先锁定（审核测试版）：有候选锁定选字、不因超过 300ms
                // 误进移光标，滑动中实时步进；无候选直接进移光标（锚点记按下原点，
                // 已滑的距离不丢），不等按住 300ms、不空选字。
                if (!hoverDragMode && !hoverHorizontalLocked) {
                    when (fullscreenSingleHorizontalAction(hasCandidates,
                        event.x - hoverDownX, event.y - hoverDownY, stepPx)) {
                        SingleHorizontalAction.SELECT_CANDIDATE -> {
                            hoverHorizontalLocked = true
                            FileLogger.diagnostic("FullscreenSelect", "event=hover-horizontal-lock")
                        }
                        SingleHorizontalAction.DRAG_CURSOR -> {
                            hoverDragMode = true
                            hoverCursorSlide.enter(hoverDownX)
                            FileLogger.diagnostic("FullscreenSelect",
                                "event=hover-drag-cursor-mode src=no-candidate-horizontal")
                        }
                        SingleHorizontalAction.NONE -> Unit
                    }
                }
                if (!hoverDragMode && hoverHorizontalLocked) {
                    for (dir in hoverSlide.move(event.x)) {
                        if (slideStep(dir, "hover-slide")) hoverSteps++
                    }
                }
                if (!hoverDragMode && !hoverHorizontalLocked && elapsed > SINGLE_FINGER_QUICK_MS) {
                    hoverDragMode = true
                    hoverCursorSlide.enter(event.x)
                    FileLogger.diagnostic("FullscreenSelect", "event=hover-drag-cursor-mode")
                }
                if (hoverDragMode) {
                    enqueueSingleCursorSteps(hoverCursorSlide.move(event.x), "event=hover-cursor")
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                val duration = event.eventTime - hoverDownAtMs
                // 抬手激活：上滑满 60dp 纵向为主上屏所选字；下滑满上半屏一半回半屏；
                // 滑动中不触发、滑过滑回（抬起位移不够）不触发。
                if (fullscreenSingleSwipeUpCommit(event.x - hoverDownX,
                        event.y - hoverDownY, FULLSCREEN_SWIPE_UP_THRESHOLD_DP * density)) {
                    trySwipeUpCommit("hover-swipe-up")
                } else if (fullscreenSingleSwipeDown(event.x - hoverDownX, event.y - hoverDownY,
                        fullscreenSwipeDownThresholdPx(height))) {
                    FileLogger.diagnostic("FullscreenSelect", "event=single-swipe kind=down-exit source=hover")
                    clearPendingSingleCursorSteps()
                    onSwipeDownExit()
                } else if (hoverDragMode) {
                    // 抬手补没走完的移光标步数：无候选快滑 move 稀疏时也不丢步，
                    // 补的步同样进节流队列按间隔走完。
                    enqueueSingleCursorSteps(hoverCursorSlide.finish(event.x),
                        "event=hover-cursor src=exit-finish")
                } else if (hoverSteps == 0 &&
                    (classifySingleFinger(duration, event.x - hoverDownX, event.y - hoverDownY, stepPx) ==
                    SingleFingerGesture.QUICK_SELECT ||
                    (hoverHorizontalLocked && abs(event.x - hoverDownX) >= stepPx &&
                        abs(event.x - hoverDownX) > abs(event.y - hoverDownY) * 1.5f))) {
                    val dir = if (event.x > hoverDownX) 1 else -1
                    if (slideStep(dir, "hover-quick")) hoverSteps++
                }
                hoverSlide.exit()
                hoverDragMode = false
                hoverHorizontalLocked = false
                FileLogger.diagnostic("FullscreenSelect",
                    "event=hover-exit moves=$hoverMoves steps=$hoverSteps durationMs=$duration")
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
        canvas.drawText("单指快滑选字·上滑上屏·双指上滑工具栏·下滑半屏", cx, height - 28f * density, hintPaint)
    }

    /**
     * 双指放屏拖动（已过快速窗）：左移每满 40dp 删一步像退格键光标跟着走，
     * 停下不删、右移不恢复；右移每满 40dp 光标右移一字。
     * 步距 40dp 与选字/移光标同档；不设定时节流，删除量只由移动距离决定。
     */
    private fun applyTwoFingerDrag(centroidX: Float, centroidY: Float) {
        // 双指上滑开工具栏抬手才激活（见抬起判定），拖动中途不触发、滑过滑回不触发。
        for (dir in twoFingerSlide.move(centroidX)) {
            if (dir < 0) {
                FileLogger.diagnostic("FullscreenSelect", "event=two-finger-delete-step")
                onDeleteStep()
            } else {
                FileLogger.diagnostic("FullscreenSelect", "event=two-finger-cursor-right")
                onCursorStep(1)
            }
        }
    }

    override fun onDetachedFromWindow() {
        onDeleteDragEnd()
        clearPendingSingleCursorSteps()
        handler.removeCallbacks(enterDragMode)
        handler.removeCallbacks(enterSingleDragMode)
        super.onDetachedFromWindow()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onRawTouchWhileFullscreen()
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=down pointers=${event.pointerCount}")
                if (event.pointerCount == 1) {
                    // 新一轮手势开始：上一轮排队没走完的拖光标步作废。
                    clearPendingSingleCursorSteps()
                    touchSlide.enter(event.x)
                    rawDownAtMs = event.eventTime
                    rawLastX = event.x
                    rawLastY = event.y
                    rawDownX = event.x
                    rawDownY = event.y
                    rawStartX = event.x
                    rawStartY = event.y
                    swipeUpStartX = event.x
                    swipeUpStartY = event.y
                    rawStepsEmitted = 0
                    singleSwipeFired = false
                    singleDragMode = false
                    singleHorizontalLocked = false
                    handler.removeCallbacks(enterSingleDragMode)
                    handler.postDelayed(enterSingleDragMode, SINGLE_FINGER_QUICK_MS)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                FileLogger.diagnostic("FullscreenSelect",
                    "event=raw-touch action=pointer-down pointers=${event.pointerCount}")
                if (event.pointerCount == 2) {
                    handler.removeCallbacks(enterSingleDragMode)
                    // 双指接管：单指排队中的拖光标步作废，防与删字/移光标串扰。
                    clearPendingSingleCursorSteps()
                    singleDragMode = false
                    twoFingerActive = true
                    twoFingerDragMode = false
                    twoFingerDownAtMs = event.eventTime
                    twoFingerStartX = centroidX(event)
                    twoFingerStartY = centroidY(event)
                    twoFingerLastX = twoFingerStartX
                    twoFingerLastY = twoFingerStartY
                    twoFingerSwipeUpFired = false
                    twoFingerStepsEmitted = 0
                    twoFingerSlide.enter(twoFingerStartX)
                    touchSlide.exit()
                    // 快速窗内抬起算快速滑/轻点；按住超过快速窗才进拖动（连删/移光标），
                    // 免得快速右滑收键盘前先把光标拖走。
                    handler.removeCallbacks(enterDragMode)
                    handler.postDelayed(enterDragMode, TWO_FINGER_QUICK_MS)
                } else if (event.pointerCount > 2) {
                    twoFingerActive = false
                    onDeleteDragEnd()
                    handler.removeCallbacks(enterDragMode)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFingerActive && event.pointerCount == 2) {
                    twoFingerLastX = centroidX(event)
                    twoFingerLastY = centroidY(event)
                    if (twoFingerDragMode) applyTwoFingerDrag(twoFingerLastX, twoFingerLastY)
                    return true
                }
                if (event.pointerCount == 1 && touchSlide.active && !singleSwipeFired) {
                    val thresholdPx = fullscreenSwipeDownThresholdPx(height)
                    // 下滑回半屏防合成坐标跳变：按下 60ms 内只校准锚点不判定，
                    // 单次纵跳超阈值 2.5 倍重置锚点，真下滑重新累计仍生效。
                    val jumpY = abs(event.y - rawLastY)
                    rawLastY = event.y
                    val jumpX = abs(event.x - rawLastX)
                    rawLastX = event.x
                    if (!fullscreenSwipeDownAllowed(event.eventTime - rawDownAtMs, jumpY, thresholdPx)) {
                        rawDownX = event.x
                        rawDownY = event.y
                        if (jumpY > thresholdPx * 2.5f) FileLogger.diagnostic("FullscreenSelect",
                            "event=swipe-down-jump-ignored jumpPx=${jumpY.toInt()}")
                    }
                    // 横移锁定分工：有候选锁选字（快滑选字照旧）；无候选（只有编辑框
                    // 文字）直接进移光标，不等按住 300ms、不被横锁抢去空选字。
                    // 移光标锚点记按下原点，已滑的距离不丢，满一步立刻移一字念解释，
                    // 拖到开头/结尾念开头/结尾（播报在 onSingleCursorStep 下游）。
                    if (!singleDragMode && !singleHorizontalLocked) {
                        when (fullscreenSingleHorizontalAction(hasCandidates,
                            event.x - rawStartX, event.y - rawStartY, stepPx)) {
                            SingleHorizontalAction.SELECT_CANDIDATE -> {
                                singleHorizontalLocked = true
                                handler.removeCallbacks(enterSingleDragMode)
                                FileLogger.diagnostic("FullscreenSelect",
                                    "event=single-horizontal-lock")
                            }
                            SingleHorizontalAction.DRAG_CURSOR -> {
                                singleDragMode = true
                                handler.removeCallbacks(enterSingleDragMode)
                                singleCursorSlide.enter(rawStartX)
                                FileLogger.diagnostic("FullscreenSelect",
                                    "event=single-drag-cursor-mode src=no-candidate-horizontal")
                            }
                            SingleHorizontalAction.NONE -> Unit
                        }
                    }
                    // 原始触摸滑动中实时步进（审核测试版真机反馈右往左滑迟钝）：旧版 raw 路
                    // 只在抬手走一步，步进时机被手势时长拖住；日志左右手势时长同为约 85ms、
                    // 左滑步进间隔却更长。横移锁定后每满一步立刻选字（同 hover 路），
                    // 抬手不再重复步进。防合成跳变：按下 60ms 内不步进、单次横跳过大重置锚点。
                    if (!singleDragMode && singleHorizontalLocked) {
                        if (jumpX > stepPx * 2.5f) {
                            touchSlide.enter(event.x)
                        } else if (rawSlideStepAllowed(event.eventTime - rawDownAtMs, jumpX, stepPx)) {
                            for (dir in touchSlide.move(event.x)) {
                                if (slideStep(dir, "raw-single-slide")) rawStepsEmitted++
                            }
                        }
                    }
                    // 下滑回半屏抬手才激活（见抬起判定），滑动中不触发、滑过滑回不触发。
                    // 按住超过 300ms 的单指拖动移光标（左右都移、念左边字）；
                    // 快速滑选字滑动中已步进，抬起只补没走完的一步。防合成坐标跳变同左右滑口径。
                    if (singleDragMode && jumpX > stepPx * 2.5f) {
                        // 单次横跳过大是合成坐标跳变，重置锚点不移光标。
                        singleCursorSlide.enter(event.x)
                    } else if (singleDragMode &&
                        rawSlideStepAllowed(event.eventTime - rawDownAtMs, jumpX, stepPx)) {
                        enqueueSingleCursorSteps(singleCursorSlide.move(event.x),
                            "event=single-cursor")
                    }
                    // 按下 60ms 内进的无候选移光标先不步进也不重置锚点：
                    // 防合成跳变只延迟判定，已滑距离保留，满 60ms 后累计步进不丢。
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
                        // 双指上滑开工具栏抬手激活：快速滑与按住上拖都算，
                        // 以抬起时总位移判定，滑过滑回不触发；拖动删字/移光标后上滑纵向为主也算。
                        if (!twoFingerSwipeUpFired &&
                            fullscreenTwoFingerSwipeUp(dx, dy, 80f * density)) {
                            twoFingerSwipeUpFired = true
                            FileLogger.diagnostic("FullscreenSelect",
                                "event=two-finger-swipe-up-toolbar durationMs=$duration drag=$twoFingerDragMode")
                            onTwoFingerSwipeUp()
                        } else if (!twoFingerDragMode) {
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
                                TwoFingerGesture.SWIPE_UP_TOOLBAR -> {
                                    if (!twoFingerSwipeUpFired) {
                                        twoFingerSwipeUpFired = true
                                        FileLogger.diagnostic("FullscreenSelect",
                                            "event=two-finger-swipe-up-toolbar durationMs=$duration")
                                        onTwoFingerSwipeUp()
                                    }
                                }
                                TwoFingerGesture.DRAG -> {
                                    // 横移在一步与快速阈值之间抬起：按拖动语义补一步，
                                    // 右移光标一字、左删一字，不落空。
                                    if (dx >= stepPx) onCursorStep(1)
                                    else if (dx <= -stepPx) onDeleteOnce()
                                }
                            }
                        }
                    }
                    onDeleteDragEnd()
                    handler.removeCallbacks(enterDragMode)
                    lastTwoFingerEndAt = System.currentTimeMillis()
                    if (event.actionMasked != MotionEvent.ACTION_POINTER_UP) {
                        twoFingerActive = false
                        twoFingerDragMode = false
                    }
                    return true
                }
                // 单指快速左右滑抬起选一个候选（300ms 内、横移满一步、横向为主）；
                // 按住拖动已移光标不再选字；下滑回半屏优先（满上半屏一半）。
                handler.removeCallbacks(enterSingleDragMode)
                // 系统取消手势：排队中的拖光标步作废，不在取消后继续挪光标。
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    clearPendingSingleCursorSteps()
                }
                if (event.actionMasked == MotionEvent.ACTION_UP && !singleSwipeFired) {
                    val thresholdPx = fullscreenSwipeDownThresholdPx(height)
                    val duration = event.eventTime - rawDownAtMs
                    when {
                        fullscreenSwipeDownAllowed(duration,
                            abs(event.y - rawLastY), thresholdPx) &&
                            fullscreenSingleSwipeDown(event.x - rawDownX, event.y - rawDownY, thresholdPx) -> {
                            FileLogger.diagnostic("FullscreenSelect",
                                "event=single-swipe kind=down-exit source=raw-up")
                            clearPendingSingleCursorSteps()
                            onSwipeDownExit()
                        }
                        fullscreenSingleSwipeUpCommit(event.x - swipeUpStartX, event.y - swipeUpStartY,
                            FULLSCREEN_SWIPE_UP_THRESHOLD_DP * density) -> trySwipeUpCommit("raw-swipe-up")
                        singleDragMode -> {
                            // 抬手补没走完的移光标步数：无候选快滑按下 60ms 内抬手、
                            // 或 move 稀疏时也不丢步，补的步进节流队列按间隔走完念解释。
                            enqueueSingleCursorSteps(singleCursorSlide.finish(event.x),
                                "event=single-cursor src=up-finish")
                        }
                        rawStepsEmitted == 0 &&
                            (classifySingleFinger(duration, event.x - rawDownX, event.y - rawDownY, stepPx) ==
                            SingleFingerGesture.QUICK_SELECT ||
                            (singleHorizontalLocked && abs(event.x - rawDownX) >= stepPx &&
                                abs(event.x - rawDownX) > abs(event.y - rawDownY) * 1.5f)) -> {
                            val dir = if (event.x > rawDownX) 1 else -1
                            if (slideStep(dir, "raw-single-quick")) rawStepsEmitted++
                        }
                    }
                }
                singleDragMode = false
                singleHorizontalLocked = false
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
