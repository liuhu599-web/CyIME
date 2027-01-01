package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.kingzcheung.xime.service.spokenCharName
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 读屏打字模式（视障用户）：天坦读屏 / TalkBack 触摸探索开启时，
 * 手指在键盘上滑动摸键由读屏朗读，抬手即生效，不用双击确认。
 *
 * 原理（第37版全键盘统一照天坦）：触摸探索下手指滑动给应用发 hover 事件
 * （Enter/Move/Exit）。摸进新键立即朗读，零停稳；抬手 Exit 坐标在当前键内才立即
 * 触发，滑到相邻键/跨区（字母↔工具栏↔候选↔面板）Exit 坐标在旧键外不触发，
 * 新键 Enter 成为唯一当前键并取消旧键长按计时，手指不抬跨区最后抬手只触发最后键。
 * 不再走 Exit 后 120ms 取消窗，也不再要求停稳。
 */
val LocalScreenReaderTyping = staticCompositionLocalOf { false }

/** 候选栏现在有没有字（含联想词）：长按空格语音的拦截条件（第十二版用户定）。 */
val LocalSrCandidateBarHasContent = staticCompositionLocalOf<() -> Boolean> { { false } }

/** 拼音/英文词还没上屏：长按删除两段逻辑的第一段判定（第十二版用户定）。 */
val LocalSrComposingActive = staticCompositionLocalOf<() -> Boolean> { { false } }

/**
 * 读屏模式按键朗读名：字母/数字键只念字母/数字本身，不念角标符号；
 * 标点符号键念中文名，功能键念中文功能名。
 */
fun keySpokenLabel(text: String): String = when (text) {
    "123" -> "数字键盘"
    "!@#" -> "符号键盘"
    "abc", "ABC" -> "字母键盘"
    "," , "，" -> "逗号"
    ".", "。" -> "句号"
    "?", "？" -> "问号"
    "!", "！" -> "感叹号"
    "'", "’", "‘" -> "撇号"
    "\"", "“", "”" -> "引号"
    ":", "：" -> "冒号"
    ";", "；" -> "分号"
    "-", "—" -> "减号"
    "+", "＋" -> "加号"
    "=", "＝" -> "等号"
    "/", "／" -> "斜杠"
    "\\" -> "反斜杠"
    "(", "（" -> "左括号"
    ")", "）" -> "右括号"
    "[", "【" -> "左方括号"
    "]", "】" -> "右方括号"
    // 中英切换键的朗读名由 LanguageKeyButton 按真实状态给（切到英文/切到中文），
    // 这里不能按键面猜状态：第四版恒映射「切到英文」，英文状态也念错。
    "语言切换" -> "中英切换"
    "@" -> "艾特"
    "#" -> "井号"
    "$" -> "美元符号"
    "^" -> "脱字符"
    "%" -> "百分号"
    "&" -> "和号"
    "*" -> "星号"
    "_" -> "下划线"
    "~" -> "波浪号"
    "、" -> "顿号"
    "…" -> "省略号"
    "·" -> "间隔号"
    else -> text
}

/** 读屏模式是否生效：设置开关打开且系统触摸探索开启。 */
@Composable
fun rememberScreenReaderTyping(enabledInSettings: Boolean): Boolean {
    val context = LocalContext.current
    val am = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    var touchExploration by remember(am) {
        mutableStateOf(am?.isTouchExplorationEnabled == true)
    }
    // 开着键盘开关读屏触摸探索也要实时生效，不等重开键盘（审核测试版）。
    DisposableEffect(am) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled ->
            touchExploration = enabled
        }
        am?.addTouchExplorationStateChangeListener(listener)
        touchExploration = am?.isTouchExplorationEnabled == true
        onDispose { am?.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabledInSettings && touchExploration
}

/** 读屏长按首发阈值：默认摸住 600ms 走第一步。编辑上下键传 1000、大小写锁定传 1000（第34版）。 */
internal const val SR_LONG_PRESS_INITIAL_MS = 600L

/** 编辑上下键长按首发（第34版）：整行朗读要留听的时间，按住 1 秒才走第一行。 */
internal const val SR_VERTICAL_LONG_PRESS_INITIAL_MS = 1000L

/** 大小写锁定长按阈值（第34版）：按住至少 1 秒才锁定，600 太灵敏；不到 1 秒抬手是单次大写。 */
internal const val SR_CAPS_LOCK_LONG_PRESS_MS = 1000L

/**
 * 编辑方向键到文首/文末停连发（第33版，32版日志 repeat changed=false 连触发9次）：
 * 服务层确认到边后置位，UI 连发循环下一步先查、停住不再触发不再震；抬手/新摸键清除。
 */
object SrRepeatEdgeGate {
    @Volatile private var stoppedKey: String? = null
    fun stop(key: String) { stoppedKey = key }
    fun clear(key: String? = null) { if (key == null || stoppedKey == key) stoppedKey = null }
    fun isStopped(key: String?): Boolean = key != null && stoppedKey == key
}

/**
 * 第36版字母区照天坦真机确认好得多，第37版扩到全键盘：零停稳、抬手立即触发，
 * 不走 Exit 后 120ms 取消窗。区分滑出与抬手靠 hover Exit 坐标：抬手 Exit 坐标在
 * 当前键内，滑到相邻键/跨区/滑出键盘 Exit 坐标在旧键外。
 * 兜底：若读屏把滑动 Exit 坐标报成键内最后位置，Exit 必贴近正在滑向的那条边且
 * 紧跟 Move（50ms 内），这类按滑过处理；从底边滑入工具栏后在底边附近快速抬手，
 * 移动方向是离开底边，不误杀。快点按无 Move、停稳后抬手不受影响。
 */
internal fun srImmediateExitCommits(
    exitX: Float, exitY: Float, width: Int, height: Int,
    msSinceLastMove: Long = Long.MAX_VALUE,
    moveDx: Float = 0f, moveDy: Float = 0f,
    /** 最右边展开按钮专用：右边已是屏幕边缘、右边没有下一个键，从左摸到它右边缘
     *  顺手抬起不按向右滑出吞掉（审核测试版展开断触）；中间键仍防滑过误触发。 */
    allowRightEdgeCommit: Boolean = false,
): Boolean {
    // 展开按钮右边缘容差（最小修复）：它已在栏最右、右边没有下一个键，滑到头抬手
    // 坐标擦出右界一点（或左界 4px 内、原 8dp 死区刚并入热区）仍算落在展开上；
    // 中间键不放宽，滑过误触发照旧拦。上下界不放宽，滑出候选栏不触发。
    if (allowRightEdgeCommit) {
        if (exitX < -4f || exitX > width + 16f || exitY < 0f || exitY > height) return false
    } else if (exitX < 0f || exitX > width || exitY < 0f || exitY > height) return false
    if (msSinceLastMove in 0..50L) {
        val slidingOut = (exitX < width * 0.08f && moveDx < 0f) ||
            (exitX > width * 0.92f && moveDx > 0f && !allowRightEdgeCommit) ||
            (exitY < height * 0.08f && moveDy < 0f) ||
            (exitY > height * 0.92f && moveDy > 0f)
            // 审核测试版删无方向贴边兜底：候选条矮，摸到字边顺手抬起极易贴边，
            // 无移动方向时按正常抬手触发；真正滑出靠坐标越界或明确朝外移动判定。
        if (slidingOut) return false
    }
    return true
}

/** 候选上屏去重（审核测试版）：Exit 与无障碍 onClick 两条路同一次手势只触发一次。 */
internal fun srCommitDedupeAllowed(nowMs: Long, lastCommitAtMs: Long, windowMs: Long): Boolean =
    windowMs <= 0L || lastCommitAtMs == 0L || nowMs - lastCommitAtMs >= windowMs

/**
 * 第37版跨区统一协调：全键盘（字母/工具栏/候选/符号/编辑/密码/空格）共用一个
 * 「当前键」。手指不抬从一个区滑到另一个区时，新键 Enter 立即使旧键失效并取消
 * 旧键长按计时；旧键 Exit 无论先到（坐标键外不触发）还是后到（已非当前键）都
 * 不误触发。抬手只认最后进入的键，且 Exit 坐标须在该键内。嵌套节点重复 Enter
 * 也只剩最后一个当前键，不会抬手双触发。
 */
internal class SrHoverCoordinator {
    private var activeId: Long? = null
    private var cancelActive: (() -> Unit)? = null

    /** 进入新键返回 true；同一键重复 Enter 返回 false（不重念、不重启长按计时）。 */
    fun entered(id: Long): Boolean {
        val cancel: (() -> Unit)?
        synchronized(this) {
            if (activeId == id) return false
            cancel = cancelActive
            activeId = id
            cancelActive = null
        }
        // 换键清上一键长按计时：滑入新键的长按从进入新键起算。
        cancel?.invoke()
        return true
    }

    /** 登记当前键长按任务的取消回调；已不是当前键则立即取消，防迟到任务在新键上触发。 */
    fun setCancel(id: Long, cancel: () -> Unit) {
        val stale = synchronized(this) {
            if (activeId == id) { cancelActive = cancel; false } else true
        }
        if (stale) cancel()
    }

    fun isActive(id: Long): Boolean = synchronized(this) { activeId == id }

    /** Exit 结算：只有当前键返回 true 并清当前键；迟到的旧键 Exit 返回 false。 */
    fun exited(id: Long): Boolean = synchronized(this) {
        if (activeId != id) false else { activeId = null; cancelActive = null; true }
    }
}

internal object SrHoverIds {
    private val next = java.util.concurrent.atomic.AtomicLong(1L)
    fun next(): Long = next.getAndIncrement()
}

/** 全键盘共用的当前键协调器（同一输入法窗口内所有读屏按键表面共用）。 */
internal val SrHover = SrHoverCoordinator()

internal enum class SrHoverExitOutcome { NONE, TAP, LONG_RELEASE, LONG_END }

/**
 * Exit 统一结算（第37版）：先过协调器（非当前键一律不触发），再看 Exit 是否在键内
 * （滑出/跨区/滑出键盘不触发），最后分点按与长按武装/连发松手：
 * 长按武装（密码数字）原地抬手才执行、滑开取消；连发松手只在键内抬手报落点；
 * 长按单次动作已在阈值触发的抬手不补点按。
 */
internal fun resolveSrHoverExit(
    coordinator: SrHoverCoordinator, id: Long, exitInside: Boolean,
    longFired: Boolean, longPressOnce: Boolean,
    hasLongRelease: Boolean, hasLongEnd: Boolean,
): SrHoverExitOutcome {
    if (!coordinator.exited(id)) return SrHoverExitOutcome.NONE
    if (!exitInside) return SrHoverExitOutcome.NONE
    return when {
        longFired && longPressOnce && hasLongRelease -> SrHoverExitOutcome.LONG_RELEASE
        longFired && !longPressOnce && hasLongEnd -> SrHoverExitOutcome.LONG_END
        !longFired -> SrHoverExitOutcome.TAP
        else -> SrHoverExitOutcome.NONE
    }
}

internal object SrLift {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pending: Job? = null

    // 按住空格上滑取消（第33版，开关默认关）：手指从空格上半部滑出后进入候选态，
    // 之后摸到的键只报全局 y 坐标、不触发自己的动作；y 高过空格顶边一个键高才武装取消，
    // 抬手（Exit 后 120ms 无新 Enter）武装则取消、未武装则正常结束上屏。
    // 滑回空格由 screenReaderSpace 调 [clearVoiceCancel] 解除，恢复正常。
    private var voiceCancelThresholdY = Float.NaN
    private var voiceCancelSpaceTopY = Float.NaN
    private var voiceCancelArmed = false
    private var voiceCancelAction: (() -> Unit)? = null
    private var voiceEndAction: (() -> Unit)? = null
    private var onVoiceCancelArm: ((Boolean) -> Unit)? = null
    val voiceCancelActive: Boolean get() = voiceCancelAction != null

    fun beginVoiceCancel(thresholdY: Float, spaceTopY: Float, onArm: (Boolean) -> Unit,
                         onCancel: () -> Unit, onEnd: () -> Unit) {
        voiceCancelThresholdY = thresholdY
        voiceCancelSpaceTopY = spaceTopY
        voiceCancelArmed = false
        onVoiceCancelArm = onArm
        voiceCancelAction = onCancel
        voiceEndAction = onEnd
        scheduleVoiceLiftCheck()
    }

    fun clearVoiceCancel() {
        val wasArmed = voiceCancelArmed; val arm = onVoiceCancelArm
        voiceCancelAction = null; voiceEndAction = null; onVoiceCancelArm = null
        voiceCancelArmed = false; voiceCancelThresholdY = Float.NaN; voiceCancelSpaceTopY = Float.NaN
        pending?.cancel(); pending = null
        if (wasArmed) arm?.invoke(false)
    }

    /** 候选态中手指在某个键上的全局 y：过线武装（强震）、退回空格顶边以下解除武装（轻震），不朗读。 */
    fun voiceCancelFingerY(globalY: Float) {
        if (!voiceCancelActive) return
        val armed = globalY < voiceCancelThresholdY
        if (armed && !voiceCancelArmed) {
            voiceCancelArmed = true
            FileLogger.diagnostic("VoiceCancel",
                "event=arm globalY=${globalY.toInt()} thresholdY=${voiceCancelThresholdY.toInt()}")
            onVoiceCancelArm?.invoke(true)
        }
        // 滑回空格顶边以下（真实空格顶边，beginVoiceCancel 存入）即解除武装，
        // 不必精准滑回空格键本身（审核测试版修 Float.MAX_VALUE 写死）。
        else if (!armed && voiceCancelArmed && globalY >= voiceCancelSpaceTopY) {
            voiceCancelArmed = false
            FileLogger.diagnostic("VoiceCancel",
                "event=disarm globalY=${globalY.toInt()} spaceTopY=${voiceCancelSpaceTopY.toInt()}")
            onVoiceCancelArm?.invoke(false)
        }
    }

    private fun scheduleVoiceLiftCheck() {
        pending?.cancel()
        pending = scope.launch {
            delay(120)
            val cancel = voiceCancelAction; val end = voiceEndAction; val armed = voiceCancelArmed
            voiceCancelAction = null; voiceEndAction = null; onVoiceCancelArm = null
            voiceCancelArmed = false; voiceCancelThresholdY = Float.NaN; voiceCancelSpaceTopY = Float.NaN
            FileLogger.diagnostic("VoiceCancel", "event=settle armed=$armed")
            if (armed) cancel?.invoke() else end?.invoke()
        }
    }

    fun entered() {
        // 候选态滑入别的键：暂停抬手判定，手指还在屏上；该键动作由 exited 吞掉。
        pending?.cancel()
        pending = null
    }

    fun exited(action: () -> Unit) {
        if (voiceCancelActive) { scheduleVoiceLiftCheck(); return }
        pending?.cancel()
        pending = scope.launch {
            delay(120)
            action()
        }
    }
}


/**
 * 读屏摸键震动（用户 12-21：按键效果里震动开着、触摸打字没震动）。
 * 根因：普通触摸的震动在按下/抬起回调里（onKeyPressDown/onKeyRelease），
 * 读屏抬手直接执行动作、绕过那条路，从没调用震动。
 * 第十版加强（第九版 10ms/128 太微弱，摸字母和候选感觉不到）：摸键 20ms 振幅 210、
 * 抬手生效 40ms 振幅 255；滑过每个键、摸到候选都轻震，抬手生效再震一下；尊重「按键效果」的触觉模式：
 * 关闭不震，跟随系统时系统触觉关着也不震，启用时直接驱动马达（不被系统触觉开关吞掉）。
 */

/**
 * 震动/音效热路径缓存（审核测试版）：摸键每滑过一键都要震+响，旧版每次查
 * 系统触觉开关（跨进程 IPC）、读多项偏好、取 Vibrator、查线性马达原语支持。
 * 现全部缓存在内存，偏好变更（SharedPreferences 监听）与系统触觉开关变更
 * （ContentObserver）时失效重读；热路径零 IPC、零偏好读取。
 */
private object SrFeedbackCache {
    class Snapshot(
        val hapticMode: String,
        val systemHapticOn: Boolean,
        val vibrationLevel: Int,
        val vibrationStyle: Int,
        val soundEnabled: Boolean,
        val soundVolume: Int,
        val soundScheme: Int,
        val vibrator: android.os.Vibrator?,
        val tickSupported: Boolean,
        val clickSupported: Boolean,
    )
    @Volatile private var snapshot: Snapshot? = null
    @Volatile private var registered = false
    // 监听器须强引用持有，否则会被回收失效。
    private val prefsListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> snapshot = null }
    private val systemObserver = object : android.database.ContentObserver(
        android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { snapshot = null }
    }
    fun get(context: Context): Snapshot {
        // 未解锁时偏好是空替身，不能缓存住假值；解锁后才建缓存与监听。
        if (!com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(context) &&
            !context.isDeviceProtectedStorage) return load(context.applicationContext, register = false)
        snapshot?.let { return it }
        return synchronized(this) {
            snapshot ?: load(context.applicationContext).also { snapshot = it }
        }
    }
    private fun load(context: Context, register: Boolean = true): Snapshot {
        if (register && !registered) {
            registered = true
            runCatching {
                com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context)
                    .registerOnSharedPreferenceChangeListener(prefsListener)
                context.contentResolver.registerContentObserver(
                    android.provider.Settings.System.getUriFor(
                        android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED),
                    false, systemObserver)
            }
        }
        val prefs = com.kingzcheung.xime.settings.SettingsPreferences
        val vibrator = runCatching {
            if (com.kingzcheung.xime.platform.AndroidPlatform.vibratorManager) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                    as? android.os.VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            }
        }.getOrNull()?.takeIf { runCatching { it.hasVibrator() }.getOrDefault(false) }
        fun primitiveSupported(primitive: Int): Boolean =
            vibrator != null && com.kingzcheung.xime.platform.AndroidPlatform.hapticQuery &&
                runCatching { vibrator.areAllPrimitivesSupported(primitive) }.getOrDefault(false)
        return Snapshot(
            hapticMode = prefs.getHapticMode(context),
            systemHapticOn = runCatching {
                android.provider.Settings.System.getInt(context.contentResolver,
                    android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 1
            }.getOrDefault(true),
            vibrationLevel = prefs.getSrVibrationLevel(context),
            vibrationStyle = prefs.getSrVibrationStyle(context),
            soundEnabled = prefs.isSoundEnabled(context),
            soundVolume = prefs.getSoundVolume(context),
            soundScheme = prefs.getSrSoundScheme(context),
            vibrator = vibrator,
            tickSupported = primitiveSupported(
                android.os.VibrationEffect.Composition.PRIMITIVE_TICK),
            clickSupported = primitiveSupported(
                android.os.VibrationEffect.Composition.PRIMITIVE_CLICK),
        )
    }
}

internal fun srVibrate(view: android.view.View, light: Boolean) {
    val cache = SrFeedbackCache.get(view.context)
    if (cache.hapticMode == "disabled") return
    if (cache.hapticMode != "enabled" && !cache.systemHapticOn) return
    srVibrateLevel(view.context, cache.vibrationLevel, light, view)
}

/** 全屏选字轻震（第43版重打用户定）：快滑选候选、拖光标每步一震，与半屏摸键同一逻辑、
 *  同一振动方案单选（线性马达/普通）与强中弱档。 */
internal fun srFullscreenTick(view: android.view.View) = srVibrate(view, light = true)


/**
 * 按强中弱档位震一下（第十一版）：线性马达原语优先（摸键 TICK、抬手 CLICK，
 * scale 分档），不支持原语自动退回普通震动时长/振幅分档。
 * [preview] 为设置页选中档位试震：不看触觉模式，选了就震给用户感受。
 */
fun srVibrationPreview(context: Context, level: Int) = srVibrateLevel(context, level, light = false, view = null)

private fun srVibrateLevel(context: Context, level: Int, light: Boolean, view: android.view.View?) {
    runCatching {
        val cache = SrFeedbackCache.get(context)
        val vibrator = cache.vibrator
        if (vibrator == null) {
            view?.performHapticFeedback(
                if (light) android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE
                else android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            return
        }
        // 弱/中/强：摸键 scale 0.4/0.65/0.9，抬手 0.55/0.8/1.0（中档约第十版手感）。
        val scale = when (level.coerceIn(0, 2)) {
            0 -> if (light) 0.4f else 0.55f
            2 -> if (light) 0.9f else 1.0f
            else -> if (light) 0.65f else 0.8f
        }
        val primitive = if (light) android.os.VibrationEffect.Composition.PRIMITIVE_TICK
            else android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
        // 方案单选：线性马达（默认）走原语、不支持自动退回下面普通震动；选普通震动直接走普通。
        if (cache.vibrationStyle == 0 &&
            (if (light) cache.tickSupported else cache.clickSupported)) {
            vibrator.vibrate(android.os.VibrationEffect.startComposition()
                .addPrimitive(primitive, scale).compose())
            return
        }
        // 不支持线性马达原语：普通震动，弱 12/25ms、中 18/35ms、强 25/45ms（摸键/抬手）。
        val duration = when (level.coerceIn(0, 2)) {
            0 -> if (light) 12L else 25L
            2 -> if (light) 25L else 45L
            else -> if (light) 18L else 35L
        }
        val amplitude = (scale * 255).toInt().coerceIn(1, 255)
        vibrator.vibrate(android.os.VibrationEffect.createOneShot(duration, amplitude))
    }
}


/**
 * 读屏提示音（第八版照天坦）：音效文件取自天坦输入法 8.2.8「天坦」音色方案，
 * 用户自用。摸到键 view_entered、抬手生效 key_pressed、长按/手势 gesture、
 * 语音结束 complete。开关与音量跟键盘触摸音效同一设置，不另设开关。
 */
enum class SrSound {
    VIEW_ENTERED, KEY_PRESSED, GESTURE, COMPLETE, DOUBLE_TAP, SCROLL;

    /** 套装：0 原版默认音效，1/2/3 天坦三套（文件取自天坦 8.2.8，用户自用）。 */
    fun resId(scheme: Int): Int {
        return when (scheme) {
            0 -> when (this) {
                VIEW_ENTERED, SCROLL -> com.kingzcheung.xime.R.raw.kb_key_standard
                KEY_PRESSED, DOUBLE_TAP -> com.kingzcheung.xime.R.raw.kb_key_space
                GESTURE -> com.kingzcheung.xime.R.raw.kb_key_enter
                COMPLETE -> com.kingzcheung.xime.R.raw.kb_voice_end
            }
            2 -> when (this) {
                VIEW_ENTERED -> com.kingzcheung.xime.R.raw.sr2_view_entered
                KEY_PRESSED -> com.kingzcheung.xime.R.raw.sr2_key_pressed
                GESTURE -> com.kingzcheung.xime.R.raw.sr2_gesture
                COMPLETE -> com.kingzcheung.xime.R.raw.sr2_complete
                DOUBLE_TAP -> com.kingzcheung.xime.R.raw.sr2_double_tap
                SCROLL -> com.kingzcheung.xime.R.raw.sr2_scroll_tone
            }
            3 -> when (this) {
                VIEW_ENTERED -> com.kingzcheung.xime.R.raw.sr3_view_entered
                KEY_PRESSED -> com.kingzcheung.xime.R.raw.sr3_key_pressed
                GESTURE -> com.kingzcheung.xime.R.raw.sr3_gesture
                COMPLETE -> com.kingzcheung.xime.R.raw.sr3_complete
                DOUBLE_TAP -> com.kingzcheung.xime.R.raw.sr3_double_tap
                SCROLL -> com.kingzcheung.xime.R.raw.sr3_scroll_tone
            }
            else -> when (this) {
                VIEW_ENTERED -> com.kingzcheung.xime.R.raw.sr_view_entered
                KEY_PRESSED -> com.kingzcheung.xime.R.raw.sr_key_pressed
                GESTURE -> com.kingzcheung.xime.R.raw.sr_gesture
                COMPLETE -> com.kingzcheung.xime.R.raw.sr_complete
                DOUBLE_TAP -> com.kingzcheung.xime.R.raw.sr_double_tap
                SCROLL -> com.kingzcheung.xime.R.raw.sr_scroll_tone
            }
        }
    }
}

private object SrSounds {
    @Volatile private var pool: android.media.SoundPool? = null
    private val ids = mutableMapOf<Pair<Int, SrSound>, Int>()
    fun play(context: Context, sound: SrSound) {
        val cache = SrFeedbackCache.get(context)
        if (!cache.soundEnabled) return
        runCatching {
            val p = pool ?: synchronized(this) {
                pool ?: android.media.SoundPool.Builder().setMaxStreams(4)
                    .setAudioAttributes(android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .build().also { pool = it }
            }
            val volume = cache.soundVolume.coerceIn(0, 100) / 100f
            val scheme = cache.soundScheme
            val key = scheme to sound
            val id = ids[key] ?: p.load(context, sound.resId(scheme), 1).also { ids[key] = it }
            // 首次 load 异步未就绪时 play 返回 0，下次就绪后正常；不阻塞打字。
            p.play(id, volume, volume, 1, 0, 1f)
        }
    }
}

fun playSrSound(context: Context, sound: SrSound) = SrSounds.play(context, sound)

/** 设置页试听某套音效：先存为当前套装再连播摸键、抬手、完成三个音。 */
fun previewSrSoundScheme(context: Context, scheme: Int) {
    com.kingzcheung.xime.settings.SettingsPreferences.setSrSoundScheme(context, scheme)
    playSrSound(context, SrSound.VIEW_ENTERED)
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
        { playSrSound(context, SrSound.KEY_PRESSED) }, 350)
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
        { playSrSound(context, SrSound.COMPLETE) }, 700)
}

/**
 * 读屏模式下给控件加「摸到朗读、抬手生效」（第37版全键盘统一天坦式）：
 * 语义标签为 [label]、角色为按钮（不再按单选按钮朗读）。摸进新键立即朗读、
 * 零停稳，快速滑动换键/跨区，抬手所在键立即执行，滑过键与滑出键盘不执行；
 * 双击确认（无障碍点击动作）同样执行。非读屏模式原样返回，不影响明眼人触摸。
 * 长按类阈值与动作不变：换键清上一键长按计时，滑入新键从进入起算。
 */
@Composable
fun Modifier.screenReaderLift(
    label: String,
    action: () -> Unit,
    longPressAction: (() -> Unit)? = null,
    /** 长按连发间隔（删除键连删三档 100/200/300，编辑方向键按上下/左右档，默认 200）。 */
    longPressRepeatMs: Long = 200L,
    /**
     * 带序号的长按连发回调：0 是首发、1 起是首发后第几次连发。给了就用它代替
     * [longPressAction] 走连发（编辑面板上下键靠它把来源写进动作串进日志）；
     * [longPressOnce] 时只以 0 调用一次。首发摸住 [longPressInitialMs]（默认 600ms），
     * 不影响空格语音（[screenReaderSpace] 自己的 holdMs）。
     */
    longPressActionIndexed: ((Int) -> Unit)? = null,
    /**
     * 长按连发震动反馈（第三十二版，编辑面板四方向键用）：首发强震、之后每步轻震，都不加音效；
     * 删除键连删不带（默认关），免得连删时震个不停。抬手点按的强震加音效只走抬手那一次。
     */
    longPressRepeatFeedback: Boolean = false,
    /**
     * 长按连发松手回调，参数是最后一步的序号（0 首发、1 起连发次数）：编辑面板上下键
     * 靠它在松手时念最终落点整行。滑到相邻键/跨区即取消，不报落点；
     * [longPressOnce] 的单次长按不走这里。
     */
    onLongPressEnd: ((Int) -> Unit)? = null,
    /** 长按只触发一次不连发（回车长按换行、大小写锁定）；删除键连删走默认连发。 */
    longPressOnce: Boolean = false,
    /** 长按删除两段（第十二版）：开始长按时拼音没上屏，只删拼音，删空停下朗读「已清空」，
     * 不继续删编辑框文字；松开再按才删编辑框。开始时没拼音则照旧连删编辑框。 */
    twoStageDelete: Boolean = false,
    /** 到边停连发的键名（编辑上/下键用 "up"/"down"）；服务层置位后连发循环停住不震。 */
    repeatGateKey: String? = null,
    /** 长按首发阈值：默认 600ms；编辑上下键与大小写锁定 1000ms、密码数字 2000ms。 */
    longPressInitialMs: Long = SR_LONG_PRESS_INITIAL_MS,
    /**
     * 长按武装、抬手执行（第35版，密码键盘数字长按符号）：到阈值只震动音效并调
     * [longPressAction] 作武装回调（朗读符号名），原地抬手才执行本回调上屏；
     * 滑到相邻键/跨区即滑开取消，不上屏。须与 [longPressOnce] 同用。
     */
    longPressReleaseAction: (() -> Unit)? = null,
    /** 打字键测试版：字母键标 isTextEntryKey 交读屏原生抬手判定，只留语义点击、不接悬停自判防重复。 */
    textEntryKey: Boolean = false,
    /** 上屏去重窗（审核测试版，候选传 150）：Exit 与无障碍 onClick 同一次手势只触发一次；0 不去重。 */
    commitDedupeMs: Long = 0L,
    /** 最右边展开按钮专用，见 [srImmediateExitCommits]。 */
    allowRightEdgeCommit: Boolean = false,
): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val view = LocalView.current
    if (textEntryKey) {
        val current = androidx.compose.runtime.rememberUpdatedState(action)
        val hoverId = androidx.compose.runtime.remember { SrHoverIds.next() }
        val origin = androidx.compose.runtime.remember { floatArrayOf(0f, 0f) }
        // 第43版打字键抬手判定交读屏原生，悬停只恢复摸进轻震（小米线性马达三档照旧）：
        // 按住左右滑每过一字母震一次；Exit 不触发动作、不与语义点击重复上屏。
        // 音效不补：读屏焦点音已在，补了会双响。进入登记当前键，防滑过候选后抬手误触发候选。
        // 空格上滑取消语音漏接修复（审核测试版）：空格正上方就是字母区，旧版打字键分支
        // 没报手指全局 y，滑进字母区过线不武装取消、抬手走正常结束上屏。Enter/Move 照
        // 普通键报 voiceCancelFingerY，Exit 推进抬手结算；取消候选态中语义点击不打字。
        return this.textEntryKeyMarker()
            .onGloballyPositioned {
                val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y
            }
            .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick {
                if (SrLift.voiceCancelActive) {
                    SrLift.exited { }
                } else {
                    srVibrate(view, light = false); playSrSound(view.context, SrSound.KEY_PRESSED); current.value()
                }
                true
            }
        }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                        PointerEventType.Enter -> if (SrHover.entered(hoverId)) {
                            SrLift.entered()
                            event.changes.firstOrNull()?.let {
                                SrLift.voiceCancelFingerY(origin[1] + it.position.y)
                            }
                            srVibrate(view, light = true)
                        }
                        PointerEventType.Move -> {
                            event.changes.firstOrNull()?.let {
                                SrLift.voiceCancelFingerY(origin[1] + it.position.y)
                            }
                        }
                        PointerEventType.Exit -> {
                            SrHover.exited(hoverId)
                            if (SrLift.voiceCancelActive) SrLift.exited { }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
    val currentAction = androidx.compose.runtime.rememberUpdatedState(action)
    val currentLong = androidx.compose.runtime.rememberUpdatedState(longPressAction)
    val currentLongIndexed = androidx.compose.runtime.rememberUpdatedState(longPressActionIndexed)
    val currentRepeatFeedback = androidx.compose.runtime.rememberUpdatedState(longPressRepeatFeedback)
    val currentLongEnd = androidx.compose.runtime.rememberUpdatedState(onLongPressEnd)
    val currentLongRelease = androidx.compose.runtime.rememberUpdatedState(longPressReleaseAction)
    val composingActive = LocalSrComposingActive.current
    val currentComposing = androidx.compose.runtime.rememberUpdatedState(composingActive)
    // pointerInput 的 key 不含此参数，槽位复用时读最新值（最小修复，同 LiftOnly）。
    val currentAllowRightEdge = androidx.compose.runtime.rememberUpdatedState(allowRightEdgeCommit)
    val origin = androidx.compose.runtime.remember { floatArrayOf(0f, 0f) }
    // 跨区协调身份：同一控件槽位固定一个 id，协调器只认最后进入的键。
    val hoverId = androidx.compose.runtime.remember { SrHoverIds.next() }
    val lastCommitAtMs = androidx.compose.runtime.remember { longArrayOf(0L) }
    fun tryCommitAction(): Boolean {
        val now = System.currentTimeMillis()
        if (!srCommitDedupeAllowed(now, lastCommitAtMs[0], commitDedupeMs)) return false
        lastCommitAtMs[0] = now
        return true
    }
    return this
        .onGloballyPositioned {
            val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y
        }
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick {
                if (tryCommitAction()) {
                    srVibrate(view, light = false); currentAction.value()
                }
                true
            }
        }
        // 第35版修大小写锁定原地抬手被取消：pointerInput 不能以 label 为 key——锁定后朗读名
        // 变化会重启协程清零 longFired，抬手被当点按。label 只进语义、动作走
        // rememberUpdatedState，手指按住期间改名不重启手势，长按已触发的抬手不补点按。
        .pointerInput(longPressRepeatMs, longPressOnce, twoStageDelete, longPressInitialMs) {
            awaitPointerEventScope {
                var hoverJob: Job? = null
                var longFired = false
                var lastRepeatIndex = 0
                var lastMoveAt = 0L
                var lastMovePos: androidx.compose.ui.geometry.Offset? = null
                var moveDx = 0f
                var moveDy = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                        PointerEventType.Enter -> {
                            // 新键成为唯一当前键并取消旧键长按计时（跨区衔接）；
                            // 同一键重复 Enter 不重念、不重启长按计时。
                            if (SrHover.entered(hoverId)) {
                                SrLift.entered()
                                event.changes.firstOrNull()?.let {
                                    SrLift.voiceCancelFingerY(origin[1] + it.position.y)
                                }
                                srVibrate(view, light = true)
                                playSrSound(view.context, SrSound.VIEW_ENTERED)
                                longFired = false
                                lastRepeatIndex = 0
                                lastMoveAt = 0L
                                lastMovePos = event.changes.firstOrNull()?.position
                                moveDx = 0f; moveDy = 0f
                                val long = currentLong.value
                                val longIndexed = currentLongIndexed.value
                                // 零停稳只管点按抬手；长按阈值照旧，从进入本键起算。
                                // 无长按回调的键（字母/候选/工具栏等）摸住只朗读、抬手触发。
                                if ((long != null || longIndexed != null) && !SrLift.voiceCancelActive) {
                                    hoverJob?.cancel()
                                    hoverJob = SrLift.scope.launch {
                                        delay(longPressInitialMs)
                                        // 首发前先置位：之后抬手 Exit 见 longFired 就不补发抬手动作。
                                        longFired = true
                                        if (longPressOnce) {
                                            srVibrate(view, light = false)
                                            playSrSound(view.context, SrSound.GESTURE)
                                            if (longIndexed != null) longIndexed(0) else long?.invoke()
                                        } else {
                                            // 两段删除：长按开始时有拼音没上屏，第一段只删拼音；
                                            // 拼音删空立刻停并朗读，编辑框文字不动，松开再按才删编辑框。
                                            var composingStage: Boolean? = null
                                            var repeatIndex = 0
                                            while (true) {
                                                if (repeatIndex > 0 && SrRepeatEdgeGate.isStopped(repeatGateKey)) break
                                                if (twoStageDelete) {
                                                    if (composingStage == null) composingStage = currentComposing.value()
                                                    if (composingStage == true && !currentComposing.value()) {
                                                        view.announceForAccessibility("已清空")
                                                        break
                                                    }
                                                }
                                                // 四方向长按：首发强震、连发每步轻震，都不加音效；
                                                // 删除键没开这个反馈，连删照旧不震。
                                                if (currentRepeatFeedback.value) {
                                                    srVibrate(view, light = repeatIndex > 0)
                                                }
                                                lastRepeatIndex = repeatIndex
                                                if (longIndexed != null) longIndexed(repeatIndex++) else long?.invoke()
                                                delay(longPressRepeatMs)
                                            }
                                        }
                                    }
                                    // 换键/跨区时协调器调这里清长按计时；已非当前键则立即取消。
                                    SrHover.setCancel(hoverId) { hoverJob?.cancel() }
                                }
                            }
                        }
                        PointerEventType.Move -> {
                            event.changes.firstOrNull()?.let { change ->
                                SrLift.voiceCancelFingerY(origin[1] + change.position.y)
                                // 零停稳：移动不重置任何计时，只记方向给 Exit 贴边兜底
                                // （滑向哪条边 vs 从哪条边滑入后抬手）。
                                lastMovePos?.let { prev ->
                                    moveDx = change.position.x - prev.x
                                    moveDy = change.position.y - prev.y
                                }
                                lastMovePos = change.position
                                lastMoveAt = change.uptimeMillis
                            }
                        }
                        PointerEventType.Exit -> {
                            hoverJob?.cancel()
                            hoverJob = null
                            SrRepeatEdgeGate.clear(repeatGateKey)
                            val exitedAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                            val pos = event.changes.firstOrNull()?.position
                            val sinceMove = if (lastMoveAt == 0L) Long.MAX_VALUE
                                else exitedAt - lastMoveAt
                            val exitInside = pos != null && srImmediateExitCommits(
                                pos.x, pos.y, size.width, size.height, sinceMove, moveDx, moveDy,
                                allowRightEdgeCommit = currentAllowRightEdge.value)
                            if (SrLift.voiceCancelActive) {
                                // 语音上滑取消候选态中摸到的键不动作，只推进抬手判定；
                                // 协调器照常结算，避免旧键残留成当前键。
                                SrHover.exited(hoverId)
                                SrLift.exited { }
                            } else {
                                // 统一结算：非当前键（已被新键跨区取代）或 Exit 在键外
                                // （滑过/跨区/滑出键盘）都不触发；键内抬手立即触发，不延迟。
                                when (resolveSrHoverExit(
                                    SrHover, hoverId, exitInside, longFired, longPressOnce,
                                    hasLongRelease = currentLongRelease.value != null,
                                    hasLongEnd = currentLongEnd.value != null,
                                )) {
                                    SrHoverExitOutcome.TAP -> {
                                        if (tryCommitAction()) {
                                            srVibrate(view, light = false)
                                            playSrSound(view.context, SrSound.KEY_PRESSED)
                                            currentAction.value()
                                        }
                                    }
                                    SrHoverExitOutcome.LONG_RELEASE -> {
                                        // 长按已武装（密码数字满 2 秒）：原地抬手才上屏符号。
                                        srVibrate(view, light = false)
                                        playSrSound(view.context, SrSound.KEY_PRESSED)
                                        currentLongRelease.value?.invoke()
                                    }
                                    SrHoverExitOutcome.LONG_END ->
                                        // 连发松手：不补抬手动作、不加震动音效，只报最后一步序号。
                                        currentLongEnd.value?.invoke(lastRepeatIndex)
                                    SrHoverExitOutcome.NONE -> Unit
                                }
                            }
                            longFired = false
                            lastRepeatIndex = 0
                            lastMovePos = null
                            moveDx = 0f; moveDy = 0f
                        }
                        else -> Unit
                    }
                }
            }
        }
}

/**
 * 汉字组词解释（第二十九版天坦解释库整条念，用户定）：
 *
 * 单字候选整条念 assets/sr_char_explain_tiantan.tsv（天坦解释库，自用，来源见文件头），
 * 多音字逗号并列的几个读音段都念、不按拼音截段：打 hang 或 xing 摸到「行」都念
 * 「航列的杭,形维的陉」，「卡」念「佧车的佧,卡壳的卡」，「的」念「目弟的弟,助词的的」。
 * 候选栏、展开区、第一候选自动朗读都走这里，口径一致；同音字朗读稿原样保留。
 * 用户定版覆盖已写进天坦表：它→动物的它、李→木子李（他/她/天/刘/张/王与源表一致）。
 *
 * 两到三个字的词组仍先念词组、再逐字念对应一段，不把每个字的整条都念出来：
 * 有分读音行的字用 assets/sr_char_explain.tsv 的 342 条带拼音行按读音选段
 * （银行 yin hang→银行的银、银行的行），无分读音行的字取天坦表第一段
 * （英文逗号前，如银→银行的银）。四个字以上只念词组本身（用户 2026-12-20 定）。
 * 词组读音来源是候选注释 [reading]（Rime 给的完整拼音，逐字对位）；
 * 拿不到读音（联想、简拼）时，有分读音行的字念最常用读音段（分读音第一行），
 * 不猜读音、也不整条并列。注释带声调（xíng、hang2）时再按声调细选，
 * 不带声调只按音节选、同音节多声调取最常用。
 * [input] 单字时不再参与选段（整条念）；保留参数是为调用方不用改，
 * 天坦表缺字时才退回旧表按读音选段兜底。联想序号前缀（如「1 张」）先剥掉再查。
 */
object CharExplain {
    /** 一条分读音解释：[syllable] 无调拼音（ü 写 v），[tone] 1–5，0 为表里没标。 */
    internal data class Reading(val syllable: String, val tone: Int, val explain: String)

    internal class Table(
        private val legacy: Map<String, String>,
        private val readings: Map<String, List<Reading>>,
        private val whole: Map<String, String> = emptyMap(),
    ) {
        internal fun withWhole(whole: Map<String, String>): Table = Table(legacy, readings, whole)

        fun explain(text: String, reading: String? = null, input: String? = null): String {
            val bare = text.trim().removePrefixNumberLabel()
            if (bare.isEmpty()) return bare
            if (bare.length == 1) {
                // 单字整条念，不看 reading/input、不按拼音截段；天坦表没有才退回旧表选段。
                whole[bare]?.let { return it }
                val syllable = syllablesOf(reading, 1)?.firstOrNull()
                    ?: syllablesOf(input, 1)?.firstOrNull()
                val segment = explainCharSegment(bare, syllable)
                // 标点/符号解释表里没有、原样返回孤立字符时读屏有时不念（拖光标真机实测），
                // 在这里统一换中文名（逗号、艾特等），各调用点（候选栏、展开区、全屏快滑、
                // 逗号句号选候选、首选/联想自动朗读、拖光标）不用再各自兜底；
                // 汉字/字母/数字查不到时 spokenCharName 原样返回，不受影响。
                return if (segment == bare) spokenCharName(bare) else segment
            }
            // 四字以上只念词组；无汉字串（邮箱后缀、英文串等）原样返回，念法归各自通道。
            if (bare.length > 3 || bare.none { it.isHan() }) return bare
            val syllables = syllablesOf(reading, bare.length)
            val perChar = bare.mapIndexed { index, ch ->
                if (ch.isHan()) explainCharSegment(ch.toString(), syllables?.getOrNull(index))
                // 词组里夹的标点/符号逐字也给中文名，不留孤立标点混在解释里。
                else spokenCharName(ch.toString())
            }
            return bare + "，" + perChar.joinToString("，")
        }

        /** 词组逐字的一段：有分读音行按读音选（拿不到读音念最常用段），无分读音行取天坦第一段。 */
        private fun explainCharSegment(char: String, syllable: Reading?): String {
            val options = readings[char]
            if (!options.isNullOrEmpty()) {
                if (syllable != null) {
                    if (syllable.tone > 0) {
                        options.firstOrNull { it.syllable == syllable.syllable && it.tone == syllable.tone }
                            ?.let { return it.explain }
                    }
                    options.firstOrNull { it.syllable == syllable.syllable }?.let { return it.explain }
                }
                // 没读音、或读音对不上任何分读音条目（注释是形码/释义等）：念最常用读音段。
                return options.first().explain
            }
            whole[char]?.let { return firstSegment(it) }
            return legacy[char] ?: char
        }

        /** 天坦整条的第一段：英文逗号是多音字分段符；中文逗号多是释义内标点，不当分段符。 */
        private fun firstSegment(wholeExplain: String): String =
            wholeExplain.split(',').firstOrNull { it.isNotBlank() }?.trim() ?: wholeExplain
    }

    @Volatile private var table: Table? = null

    /**
     * 第三十版：服务起来后后台预载两张解释表（共约 3.4 万行），别等第一次摸候选时
     * 在主线程同步解析卡住朗读。预载没跑完就摸候选，[load] 照旧同步加载兜底。
     */
    fun preload(context: Context) {
        if (table != null) return
        val app = context.applicationContext
        Thread({ runCatching { load(app) } }, "char-explain-preload").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    private fun load(context: Context): Table {
        table?.let { return it }
        // 两张表分开加载：一张读失败另一张照常生效（天坦表失败退回旧表选段，反之单字整条、词组取第一段）。
        val base = runCatching {
            context.assets.open("sr_char_explain.tsv").bufferedReader().useLines { parse(it) }
        }.getOrDefault(Table(emptyMap(), emptyMap()))
        val whole = runCatching {
            context.assets.open("sr_char_explain_tiantan.tsv").bufferedReader().useLines { parseWhole(it) }
        }.getOrDefault(emptyMap())
        val loaded = base.withWhole(whole)
        table = loaded
        return loaded
    }

    /**
     * 解析解释表：两列（字、解释）是旧条目，三列（字、拼音、解释）是分读音条目，
     * 同一字多行按文件顺序排、第一行最常用。# 开头是注释行。
     */
    internal fun parse(lines: Sequence<String>): Table {
        val legacy = HashMap<String, String>()
        val readings = HashMap<String, MutableList<Reading>>()
        for (line in lines) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val fields = line.split('\t')
            when (fields.size) {
                2 -> if (fields[0].isNotEmpty() && fields[1].isNotEmpty()) legacy[fields[0]] = fields[1]
                3 -> {
                    val syllable = normalizeSyllable(fields[1]) ?: continue
                    if (fields[0].isEmpty() || fields[2].isEmpty()) continue
                    readings.getOrPut(fields[0]) { mutableListOf() }
                        .add(Reading(syllable.syllable, syllable.tone, fields[2]))
                }
            }
        }
        return Table(legacy, readings)
    }

    /** 解析天坦整条表：两列（字、整条解释），# 开头是注释行，空键/空解释不收。 */
    internal fun parseWhole(lines: Sequence<String>): Map<String, String> {
        val whole = HashMap<String, String>()
        for (line in lines) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val fields = line.split('\t')
            if (fields.size == 2 && fields[0].isNotEmpty() && fields[1].isNotEmpty()) {
                whole[fields[0]] = fields[1]
            }
        }
        return whole
    }

    fun explain(context: Context, text: String, reading: String? = null, input: String? = null): String =
        load(context).explain(text, reading, input)

    /**
     * 把候选注释/输入串拆成逐字音节，个数必须正好等于候选字数才算数，对不上返回 null 走兜底。
     * 注释形如「yin hang」「yin'hang」「yín háng」「hang2」；手写多音注释「xíng/háng」取第一个（最常用）。
     * 含汉字、数字串、形码之类拆不出纯拼音音节的整串作废，不拿半截去猜。
     */
    internal fun syllablesOf(reading: String?, charCount: Int): List<Reading>? {
        val raw = reading?.trim().orEmpty()
        if (raw.isEmpty() || charCount <= 0) return null
        val tokens = raw.split(' ', '\'', '’', '~', '·', '-').filter { it.isNotEmpty() }
        if (tokens.size != charCount) return null
        val syllables = tokens.map { normalizeSyllable(it.substringBefore('/')) ?: return null }
        return syllables
    }

    /** 一个音节归一成无调拼音 + 声调：去声调符号（á→a 二声）、尾数字作声调、ü/u: 写 v。不是纯拼音返回 null。 */
    internal fun normalizeSyllable(token: String): Reading? {
        var text = token.trim().lowercase().replace("u:", "v")
        if (text.isEmpty()) return null
        var tone = 0
        if (text.last() in '0'..'5') {
            tone = text.last() - '0'
            if (tone == 0) tone = 5
            text = text.dropLast(1)
        }
        val base = StringBuilder(text.length)
        for (ch in text) {
            val plain = TONE_MARKS[ch]
            when {
                plain != null -> {
                    base.append(plain.first)
                    if (tone == 0) tone = plain.second
                }
                ch == 'ü' -> base.append('v')
                ch in 'a'..'z' -> base.append(ch)
                else -> return null
            }
        }
        if (base.isEmpty()) return null
        return Reading(base.toString(), tone, "")
    }

    private val TONE_MARKS: Map<Char, Pair<Char, Int>> = buildMap {
        val groups = listOf(
            'a' to "āáǎà", 'e' to "ēéěè", 'i' to "īíǐì", 'o' to "ōóǒò",
            'u' to "ūúǔù", 'v' to "ǖǘǚǜ",
        )
        for ((plain, marked) in groups) marked.forEachIndexed { index, ch -> put(ch, plain to index + 1) }
        put('ê', 'e' to 0)
    }

    private fun Char.isHan(): Boolean =
        Character.UnicodeScript.of(code) == Character.UnicodeScript.HAN

    private fun String.removePrefixNumberLabel(): String =
        if (length >= 3 && this[0].isDigit() && this[1] == ' ') substring(2) else this
}

/**
 * 拼音联动朗读：每输入或删除一个字母都自动朗读当前第一个候选的组词解释，
 * 如输 l 念「木子李」、再输 i 第一候选仍是李也照样念「木子李」、输 u 念「姓刘的刘」，
 * 不用摸候选就知道空格会上屏什么。触发键必须带拼音串：只看第一候选时，
 * 拼音变长但第一候选不变（如 l→li）就不会再念，用户会以为解释没了。
 */
@Composable
fun AnnounceFirstCandidate(inputText: String, firstCandidate: String?, firstComment: String? = null) {
    if (!LocalScreenReaderTyping.current) return
    val view = LocalView.current
    val context = LocalContext.current
    LaunchedEffect(inputText, firstCandidate, firstComment) {
        if (inputText.isNotEmpty() && !firstCandidate.isNullOrEmpty()) {
            // 与摸候选同一口径：单字整条念（打 hang 首选行念「航列的杭,形维的陉」），词组逐字按注释拼音选段。
            view.announceForAccessibility(
                CharExplain.explain(context, firstCandidate, reading = firstComment, input = inputText))
        }
    }
}

/**
 * 空格上屏第一个候选后，自动朗读新排第一的联想候选（第十四版补充）：
 * 不用摸候选栏就知道再按空格会上屏什么，连续联想空格上屏时每换一批念新的第一。
 * 中文联想词照旧念；第36版邮箱后缀念排第一的后缀（艾特qq点com），
 * 焦点停第一后缀、空格上屏它，@ 后打字母筛选换第一名也念新第一名。同一批不重复念。
 */
@Composable
fun AnnounceFirstAssociation(associationCandidates: List<String>, revision: Long = 0L,
    announceAfterMs: Long = 0L) {
    if (!LocalScreenReaderTyping.current) return
    val view = LocalView.current
    val context = LocalContext.current
    // 第33版：朗读与候选栏同一批 revision，换批即取消旧效应，不念旧第一名；
    // 同一批重组不重复念，新一批即使第一名相同也念（空格会上的就是它）。
    LaunchedEffect(revision, associationCandidates, announceAfterMs) {
        // 语音定稿全文朗读期间延后联想播报，防抢话；摸键/下一轮说话的朗读照常打断。
        val waitMs = announceAfterMs - System.currentTimeMillis()
        if (waitMs > 0) kotlinx.coroutines.delay(waitMs)
        val first = associationCandidates.firstOrNull()
        when {
            first.isNullOrEmpty() -> Unit
            // 邮箱后缀候选（整列都是域名）：念第一后缀，空格上屏的就是它。
            com.kingzcheung.xime.service.EmailSuffixes.isSuggestionList(associationCandidates) ->
                view.announceForAccessibility(
                    com.kingzcheung.xime.service.EmailSuffixes.spoken(first))
            first.any { it in '㐀'..'鿿' } ->
                view.announceForAccessibility(CharExplain.explain(context, first))
            // 联想第一名是单个标点/符号时也念中文名（CharExplain 内统一兜底），
            // 不然空格会上屏它、却一点提示都没有；英文串等无名可换的照旧不念。
            first.length == 1 && spokenCharName(first) != first ->
                view.announceForAccessibility(CharExplain.explain(context, first))
        }
    }
}

/**
 * 读屏模式空格键：摸到朗读「空格」，抬手点按上屏第一候选；
 * 按住达到 [holdMs]（默认约 1 秒）时震动 + 音效提示开始录音（不要语音提示），
 * 继续按住说话，抬手松开结束识别并上屏。
 */
/**
 * 录音提示音：开始一声、结束一声短的，不要语音提示。
 * 以前用系统点击音（playSoundEffect），受手机「触摸音效」开关影响，
 * 模型下载用上后只有震动没声音。改走无障碍音频通道，不被录音/触摸音效吞掉；
 * 开关和音量跟键盘触摸音效同一设置（isSoundEnabled/getSoundVolume），不另设开关。
 * 键盘音量默认 20 对提示音太小，下限抬到 60，保证听得见开始/结束。
 */
private fun playVoiceBeep(context: Context, end: Boolean) {
    val cache = SrFeedbackCache.get(context)
    if (!cache.soundEnabled) return
    runCatching {
        val volume = cache.soundVolume
            .coerceIn(60, 100)
        val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_ACCESSIBILITY, volume)
        tone.startTone(
            if (end) android.media.ToneGenerator.TONE_PROP_BEEP2
            else android.media.ToneGenerator.TONE_PROP_BEEP,
            if (end) 120 else 180,
        )
        SrLift.scope.launch {
            delay(400)
            runCatching { tone.release() }
        }
    }
}

@Composable
fun Modifier.screenReaderSpace(
    holdMs: Int,
    swipeCancel: Boolean = false,
    onTap: () -> Unit,
    onVoiceStart: () -> Unit,
    onVoiceEnd: () -> Unit,
    onVoiceCancel: () -> Unit = {},
): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val view = LocalView.current
    val tap = androidx.compose.runtime.rememberUpdatedState(onTap)
    val start = androidx.compose.runtime.rememberUpdatedState(onVoiceStart)
    val end = androidx.compose.runtime.rememberUpdatedState(onVoiceEnd)
    val cancel = androidx.compose.runtime.rememberUpdatedState(onVoiceCancel)
    val spaceOrigin = androidx.compose.runtime.remember { floatArrayOf(0f, 0f) }
    val candidateHasContent = LocalSrCandidateBarHasContent.current
    val currentCandidate = androidx.compose.runtime.rememberUpdatedState(candidateHasContent)
    val hoverId = androidx.compose.runtime.remember { SrHoverIds.next() }
    return this
        .onGloballyPositioned {
            val p = it.positionInRoot(); spaceOrigin[0] = p.x; spaceOrigin[1] = p.y
        }
        .clearAndSetSemantics {
            contentDescription = "空格"
            role = Role.Button
            onClick { srVibrate(view, light = false); tap.value(); true }
        }
        .pointerInput(holdMs, swipeCancel) {
            awaitPointerEventScope {
                var job: Job? = null
                var recording = false
                var longBlocked = false
                var cancelCandidate = false
                var lastMoveAt = 0L
                var lastMovePos: androidx.compose.ui.geometry.Offset? = null
                var moveDx = 0f
                var moveDy = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                        PointerEventType.Enter -> {
                            if (cancelCandidate) {
                                // 滑回空格：解除取消候选，继续录音，抬手照旧上屏（轻震在 clear 里回调）。
                                cancelCandidate = false
                                recording = true
                                SrLift.clearVoiceCancel()
                                SrLift.entered()
                                SrHover.entered(hoverId)
                            }
                            // 第37版跨区：滑入空格成为当前键并取消旧键长按；重复 Enter 不重启语音计时。
                            if (!recording && SrHover.entered(hoverId)) {
                            SrLift.entered()
                            lastMoveAt = 0L
                            lastMovePos = event.changes.firstOrNull()?.position
                            moveDx = 0f; moveDy = 0f
                            longBlocked = false
                            job?.cancel()
                            job = SrLift.scope.launch {
                                delay(holdMs.toLong())
                                // 候选栏有字（含联想词）时长按空格不启动语音；
                                // 第十三版用户定：不管按多久，抬手上屏第一个候选。
                                if (currentCandidate.value()) {
                                    longBlocked = true
                                    return@launch
                                }
                                recording = true
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                playVoiceBeep(view.context, end = false)
                                // 第十六版：提示音播完再开麦，只留一声。以前提示音+手势音+原版音效
                                // 三声压句首被麦克风收进去，VAD/AGC 被拉偏、首字被掩盖，全模型一起差。
                                delay(250)
                                start.value()
                            }
                            // 滑到别的键/跨区：协调器立即清空格语音计时，不等空格 Exit 迟到。
                            SrHover.setCancel(hoverId) { job?.cancel() }
                            }
                        }
                        PointerEventType.Move -> {
                            event.changes.firstOrNull()?.let { change ->
                                lastMovePos?.let { prev ->
                                    moveDx = change.position.x - prev.x
                                    moveDy = change.position.y - prev.y
                                }
                                lastMovePos = change.position
                                lastMoveAt = change.uptimeMillis
                            }
                        }
                        PointerEventType.Exit -> {
                            job?.cancel()
                            job = null
                            // 协调器结算：已被新键取代时点按不触发；录音结束/上滑取消
                            // 不受此限，迟到 Exit 也必须停麦（既有保护不破坏）。
                            val wasActive = SrHover.exited(hoverId)
                            val exitPos = event.changes.firstOrNull()?.position
                            val exitY = exitPos?.y ?: Float.MAX_VALUE
                            val exitedAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                            val sinceMove = if (lastMoveAt == 0L) Long.MAX_VALUE
                                else exitedAt - lastMoveAt
                            val exitInside = exitPos != null && srImmediateExitCommits(
                                exitPos.x, exitPos.y, size.width, size.height, sinceMove, moveDx, moveDy)
                            if (recording && swipeCancel &&
                                (exitY < size.height * 0.85f || moveDy < 0f)) {
                                // 上滑取消放宽（最小修复，真机无强震实锤）：旧版要求从空格
                                // 上半部滑出且滑过整整一个空格键高才武装，起步偏下/快甩
                                // 直接漏进正常结束。现只要向上滑出空格就进取消候选，武装线
                                // 降到顶边上方 0.35 倍键高（滑进紧挨的字母行即武装强震），
                                // 滑回顶边以下解除、抬手正常结束照旧。只震动不朗读。
                                cancelCandidate = true
                                recording = false
                                val top = spaceOrigin[1]
                                FileLogger.diagnostic("VoiceCancel",
                                    "event=begin exitY=${exitY.toInt()} height=${size.height} " +
                                        "moveDy=${moveDy.toInt()} top=${top.toInt()} " +
                                        "thresholdY=${(top - size.height * 0.35f).toInt()}")
                                SrLift.beginVoiceCancel(
                                    thresholdY = top - size.height * 0.35f,
                                    spaceTopY = top,
                                    // 武装强震走自家 srVibrate（线性马达、尊重按键效果设置），
                                    // 不再用 performHapticFeedback——系统触摸震动关着时它不震，
                                    // 用户摸不到武装信号（最小修复）。
                                    onArm = { armed -> srVibrate(view, light = !armed) },
                                    onCancel = { cancelCandidate = false; cancel.value() },
                                    onEnd = {
                                        cancelCandidate = false
                                        end.value(); playVoiceBeep(view.context, end = true)
                                    },
                                )
                            } else if (recording) {
                                FileLogger.diagnostic("VoiceCancel",
                                    "event=exit-no-cancel exitY=${exitY.toInt()} height=${size.height} " +
                                        "moveDy=${moveDy.toInt()} swipeCancel=$swipeCancel")
                                recording = false
                                // 抬手/滑出空格任意位置立即结束：不能走 SrLift 延迟，
                                // 手指滑到别的键时新键 Enter 会把待执行的结束取消，
                                // 录音就一直不停、必须收起键盘（12-21 实测）。
                                // 第十六版：先停录再播结束音，声音不进录音尾巴。
                                end.value()
                                playVoiceBeep(view.context, end = true)
                            } else if (wasActive && exitInside) {
                                // 第37版零停稳：键内抬手立即点按上屏，不走 120ms 取消窗；
                                // 滑到别的键/跨区 Exit 在键外不触发，最后键抬手才触发。
                                // 候选有字长按后抬手同样上屏（longBlocked 只拦语音不拦上屏）。
                                srVibrate(view, light = false)
                                tap.value()
                            }
                            longBlocked = false
                            lastMovePos = null
                            moveDx = 0f; moveDy = 0f
                        }
                        else -> Unit
                    }
                }
            }
        }
}

/**
 * 只加抬手生效、不动原有语义标签（工具栏图标按钮已有 contentDescription 时用）。
 * 第37版与全键盘同一逻辑：零停稳、跨区滑动、抬手所在键立即触发，滑过不触发。
 */
@Composable
fun Modifier.screenReaderLiftOnly(
    action: () -> Unit,
    /** 最右边展开按钮专用，见 [srImmediateExitCommits]。 */
    allowRightEdgeCommit: Boolean = false,
): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val view = LocalView.current
    val currentAction = androidx.compose.runtime.rememberUpdatedState(action)
    // pointerInput(Unit) 不随参数重启，槽位复用（同一格先普通键后展开按钮）时
    // 必须读最新值，否则右边缘放行失效、从左摸到展开抬手被吞（最小修复）。
    val currentAllowRightEdge = androidx.compose.runtime.rememberUpdatedState(allowRightEdgeCommit)
    val origin = androidx.compose.runtime.remember { floatArrayOf(0f, 0f) }
    val hoverId = androidx.compose.runtime.remember { SrHoverIds.next() }
    return this.onGloballyPositioned {
            val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y
        }.pointerInput(Unit) {
        awaitPointerEventScope {
            var lastMoveAt = 0L
            var lastMovePos: androidx.compose.ui.geometry.Offset? = null
            var moveDx = 0f
            var moveDy = 0f
            while (true) {
                val event = awaitPointerEvent()
                when (event.type) {
                    PointerEventType.Enter -> {
                        if (SrHover.entered(hoverId)) {
                            SrLift.entered()
                            event.changes.firstOrNull()?.let {
                                SrLift.voiceCancelFingerY(origin[1] + it.position.y)
                                if (currentAllowRightEdge.value) FileLogger.diagnostic("CandidateExpand",
                                    "event=enter x=${it.position.x.toInt()} y=${it.position.y.toInt()} " +
                                        "w=${size.width} h=${size.height}")
                            }
                            srVibrate(view, light = true)
                            playSrSound(view.context, SrSound.VIEW_ENTERED)
                            lastMoveAt = 0L
                            lastMovePos = event.changes.firstOrNull()?.position
                            moveDx = 0f; moveDy = 0f
                        }
                    }
                    PointerEventType.Move -> {
                        event.changes.firstOrNull()?.let { change ->
                            SrLift.voiceCancelFingerY(origin[1] + change.position.y)
                            lastMovePos?.let { prev ->
                                moveDx = change.position.x - prev.x
                                moveDy = change.position.y - prev.y
                            }
                            lastMovePos = change.position
                            lastMoveAt = change.uptimeMillis
                        }
                    }
                    PointerEventType.Exit -> {
                        val exitedAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                        val pos = event.changes.firstOrNull()?.position
                        val sinceMove = if (lastMoveAt == 0L) Long.MAX_VALUE
                            else exitedAt - lastMoveAt
                        val exitInside = pos != null && srImmediateExitCommits(
                            pos.x, pos.y, size.width, size.height, sinceMove, moveDx, moveDy,
                            allowRightEdgeCommit = currentAllowRightEdge.value)
                        if (currentAllowRightEdge.value) FileLogger.diagnostic("CandidateExpand",
                            "event=exit x=${pos?.x?.toInt()} y=${pos?.y?.toInt()} " +
                                "w=${size.width} h=${size.height} inside=$exitInside " +
                                "sinceMove=$sinceMove moveDx=${moveDx.toInt()} moveDy=${moveDy.toInt()}")
                        if (SrLift.voiceCancelActive) {
                            SrHover.exited(hoverId)
                            SrLift.exited { }
                        } else if (resolveSrHoverExit(
                                SrHover, hoverId, exitInside,
                                longFired = false, longPressOnce = false,
                                hasLongRelease = false, hasLongEnd = false,
                            ) == SrHoverExitOutcome.TAP) {
                            srVibrate(view, light = false)
                            playSrSound(view.context, SrSound.KEY_PRESSED)
                            currentAction.value()
                        }
                        lastMovePos = null
                        moveDx = 0f; moveDy = 0f
                    }
                    else -> Unit
                }
            }
        }
    }
}
