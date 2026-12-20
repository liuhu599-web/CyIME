package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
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
 * 原理：触摸探索下手指滑动给应用发的是 hover 事件（Enter/Exit），
 * 抬手是最后一个键的 Exit 且之后不再有 Enter；滑到相邻键则是 Exit 后紧跟 Enter。
 * 因此 Exit 后延迟一小段时间再执行动作，期间有新 Enter 就取消，
 * 这样滑动摸键不会误触，抬手才生效。
 */
val LocalScreenReaderTyping = staticCompositionLocalOf { false }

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
    return remember(enabledInSettings) {
        if (!enabledInSettings) false
        else {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            am?.isTouchExplorationEnabled == true
        }
    }
}

/**
 * 防误触停稳阈值（px）：手指在控件内移动超过此距离，停留计时从头算。
 * 此前只在滑入时计时，从字母区往上摸到工具栏、手指还在移动，停留时间照样累计，
 * 稍一抬手剪贴板就弹出来（第四版实测）。要求停稳不动满停留时长才算。
 */
private const val SR_STABLE_PX = 24f

private object SrLift {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pending: Job? = null

    fun entered() {
        pending?.cancel()
        pending = null
    }

    fun exited(action: () -> Unit) {
        pending?.cancel()
        pending = scope.launch {
            delay(120)
            action()
        }
    }
}

/**
 * 读屏模式下给控件加「摸到朗读、抬手生效」：
 * 语义标签为 [label]、角色为按钮（不再按单选按钮朗读），
 * hover 抬手时执行 [action]；双击确认（无障碍点击动作）同样执行。
 * 非读屏模式原样返回，不影响明眼人触摸。
 */
@Composable
fun Modifier.screenReaderLift(
    label: String,
    action: () -> Unit,
    longPressAction: (() -> Unit)? = null,
    /** 防误触：手指须在本控件上停留满此时长，抬手才生效；快速滑过不触发，滑到别的控件重新计时。 */
    minDwellMs: Long = 0L,
    /** 长按连发间隔（删除键连删三档 100/200/300，默认中速 200）。 */
    longPressRepeatMs: Long = 200L,
): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val currentAction = androidx.compose.runtime.rememberUpdatedState(action)
    val currentLong = androidx.compose.runtime.rememberUpdatedState(longPressAction)
    return this
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick { currentAction.value(); true }
        }
        .pointerInput(label, minDwellMs, longPressRepeatMs) {
            awaitPointerEventScope {
                var hoverJob: Job? = null
                var longFired = false
                var enteredAt = 0L
                var anchor: androidx.compose.ui.geometry.Offset? = null
                while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                        PointerEventType.Enter -> {
                            SrLift.entered()
                            longFired = false
                            enteredAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                            anchor = event.changes.firstOrNull()?.position
                            val long = currentLong.value
                            if (long != null) {
                                hoverJob?.cancel()
                                hoverJob = SrLift.scope.launch {
                                    delay(600)
                                    longFired = true
                                    while (true) {
                                        long()
                                        delay(longPressRepeatMs)
                                    }
                                }
                            }
                        }
                        PointerEventType.Move -> {
                            // 还在移动就不算停稳：移动超过阈值，停留计时重置，滑动路过不触发。
                            val change = event.changes.firstOrNull()
                            val a = anchor
                            if (change != null && a != null &&
                                (change.position - a).getDistance() > SR_STABLE_PX) {
                                anchor = change.position
                                enteredAt = change.uptimeMillis
                            }
                        }
                        PointerEventType.Exit -> {
                            hoverJob?.cancel()
                            hoverJob = null
                            val exitedAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                            // 停稳不够久就抬手/滑走：当作误触滑过，不生效。
                            if (!longFired && exitedAt - enteredAt >= minDwellMs) {
                                SrLift.exited { currentAction.value() }
                            }
                            longFired = false
                            anchor = null
                        }
                        else -> Unit
                    }
                }
            }
        }
}

/** 汉字组词解释表（assets/sr_char_explain.tsv）：如 李→木子李、王→王子的王。 */
object CharExplain {
    @Volatile private var table: Map<String, String>? = null

    private fun load(context: Context): Map<String, String> {
        table?.let { return it }
        val map = HashMap<String, String>()
        runCatching {
            context.assets.open("sr_char_explain.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab > 0) map[line.substring(0, tab)] = line.substring(tab + 1)
                }
            }
        }
        table = map
        return map
    }

    /**
     * 单字返回组词解释；两到三个字的词组先念词组、再逐字念组词解释，
     * 如「刘备，姓刘的刘，准备的备」，表里没有的字只念字本身。
     * 四个字以上只念词组本身（用户 2026-12-20 定，逐字念太啰嗦）。
     * 联想候选与拼音候选共用：联想可能带序号前缀（如「1 张」），先剥掉再查，
     * 否则长度不为 1 会跳过解释、只念字本身。英文词、数字串不逐字解释。
     */
    fun explain(context: Context, text: String): String {
        val bare = text.trim().removePrefixNumberLabel()
        if (bare.isEmpty()) return bare
        val table = load(context)
        if (bare.length == 1) return table[bare] ?: bare
        if (bare.length > 3 || bare.none { it.isHan() }) return bare
        val perChar = bare.map { ch ->
            if (ch.isHan()) table[ch.toString()] ?: ch.toString() else ch.toString()
        }
        return bare + "，" + perChar.joinToString("，")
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
fun AnnounceFirstCandidate(inputText: String, firstCandidate: String?) {
    if (!LocalScreenReaderTyping.current) return
    val view = LocalView.current
    val context = LocalContext.current
    LaunchedEffect(inputText, firstCandidate) {
        if (inputText.isNotEmpty() && !firstCandidate.isNullOrEmpty()) {
            view.announceForAccessibility(CharExplain.explain(context, firstCandidate))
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
    if (!com.kingzcheung.xime.settings.SettingsPreferences.isSoundEnabled(context)) return
    runCatching {
        val volume = com.kingzcheung.xime.settings.SettingsPreferences.getSoundVolume(context)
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
    onTap: () -> Unit,
    onVoiceStart: () -> Unit,
    onVoiceEnd: () -> Unit,
): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val view = LocalView.current
    val tap = androidx.compose.runtime.rememberUpdatedState(onTap)
    val start = androidx.compose.runtime.rememberUpdatedState(onVoiceStart)
    val end = androidx.compose.runtime.rememberUpdatedState(onVoiceEnd)
    return this
        .clearAndSetSemantics {
            contentDescription = "空格"
            role = Role.Button
            onClick { tap.value(); true }
        }
        .pointerInput(holdMs) {
            awaitPointerEventScope {
                var job: Job? = null
                var recording = false
                while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                        PointerEventType.Enter -> {
                            SrLift.entered()
                            recording = false
                            job?.cancel()
                            job = SrLift.scope.launch {
                                delay(holdMs.toLong())
                                recording = true
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                playVoiceBeep(view.context, end = false)
                                start.value()
                            }
                        }
                        PointerEventType.Exit -> {
                            job?.cancel()
                            job = null
                            if (recording) {
                                recording = false
                                playVoiceBeep(view.context, end = true)
                                SrLift.exited { end.value() }
                            } else {
                                SrLift.exited { tap.value() }
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
}

/** 只加抬手生效、不动原有语义标签（工具栏图标按钮已有 contentDescription 时用）。 */
@Composable
fun Modifier.screenReaderLiftOnly(action: () -> Unit, minDwellMs: Long = 0L): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val currentAction = androidx.compose.runtime.rememberUpdatedState(action)
    return this.pointerInput(minDwellMs) {
        awaitPointerEventScope {
            var enteredAt = 0L
            var anchor: androidx.compose.ui.geometry.Offset? = null
            while (true) {
                val event = awaitPointerEvent()
                when (event.type) {
                    PointerEventType.Enter -> {
                        SrLift.entered()
                        enteredAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                        anchor = event.changes.firstOrNull()?.position
                    }
                    PointerEventType.Move -> {
                        // 工具栏防误触：从字母区往上摸、手指还在移动时不计时，
                        // 移动超过阈值就重置，停稳满停留时长抬手才生效，滑动路过不触发。
                        val change = event.changes.firstOrNull()
                        val a = anchor
                        if (change != null && a != null &&
                            (change.position - a).getDistance() > SR_STABLE_PX) {
                            anchor = change.position
                            enteredAt = change.uptimeMillis
                        }
                    }
                    PointerEventType.Exit -> {
                        val exitedAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                        if (exitedAt - enteredAt >= minDwellMs) SrLift.exited { currentAction.value() }
                        anchor = null
                    }
                    else -> Unit
                }
            }
        }
    }
}
