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

/** 工具栏停留宽容阈值：照天坦滑动最小偏移 15dp（约 48px），按钮内小幅移动不重置计时。 */
const val SR_TOOLBAR_STABLE_PX = 48f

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
 * 读屏摸键震动（用户 12-21：按键效果里震动开着、触摸打字没震动）。
 * 根因：普通触摸的震动在按下/抬起回调里（onKeyPressDown/onKeyRelease），
 * 读屏抬手直接执行动作、绕过那条路，从没调用震动。
 * 第十版加强（第九版 10ms/128 太微弱，摸字母和候选感觉不到）：摸键 20ms 振幅 210、
 * 抬手生效 40ms 振幅 255；滑过每个键、摸到候选都轻震，抬手生效再震一下；尊重「按键效果」的触觉模式：
 * 关闭不震，跟随系统时系统触觉关着也不震，启用时直接驱动马达（不被系统触觉开关吞掉）。
 */
private fun srVibrate(view: android.view.View, light: Boolean) {
    val context = view.context
    val mode = com.kingzcheung.xime.settings.SettingsPreferences.getHapticMode(context)
    if (mode == "disabled") return
    if (mode != "enabled") {
        val systemOn = runCatching {
            android.provider.Settings.System.getInt(
                context.contentResolver, android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 1
        }.getOrDefault(true)
        if (!systemOn) return
    }
    srVibrateLevel(context, com.kingzcheung.xime.settings.SettingsPreferences.getSrVibrationLevel(context), light, view)
}

/**
 * 按强中弱档位震一下（第十一版）：线性马达原语优先（摸键 TICK、抬手 CLICK，
 * scale 分档），不支持原语自动退回普通震动时长/振幅分档。
 * [preview] 为设置页选中档位试震：不看触觉模式，选了就震给用户感受。
 */
fun srVibrationPreview(context: Context, level: Int) = srVibrateLevel(context, level, light = false, view = null)

private fun srVibrateLevel(context: Context, level: Int, light: Boolean, view: android.view.View?) {
    runCatching {
        val vibrator = if (com.kingzcheung.xime.platform.AndroidPlatform.vibratorManager) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        }
        if (vibrator?.hasVibrator() != true) {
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
        if (com.kingzcheung.xime.platform.AndroidPlatform.hapticQuery &&
            vibrator.areAllPrimitivesSupported(primitive)) {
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
        if (!com.kingzcheung.xime.settings.SettingsPreferences.isSoundEnabled(context)) return
        runCatching {
            val p = pool ?: synchronized(this) {
                pool ?: android.media.SoundPool.Builder().setMaxStreams(4)
                    .setAudioAttributes(android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .build().also { pool = it }
            }
            val volume = com.kingzcheung.xime.settings.SettingsPreferences.getSoundVolume(context)
                .coerceIn(0, 100) / 100f
            val scheme = com.kingzcheung.xime.settings.SettingsPreferences.getSrSoundScheme(context)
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
    /** 停稳阈值：移动超过才重置停留计时；工具栏传宽容值，按钮内小幅移动不重置。 */
    stablePx: Float = SR_STABLE_PX,
    /** 长按只触发一次不连发（回车长按换行）；删除键连删走默认连发。 */
    longPressOnce: Boolean = false,
    /** 长按删除两段（第十二版）：开始长按时拼音没上屏，只删拼音，删空停下朗读「已清空」，
     * 不继续删编辑框文字；松开再按才删编辑框。开始时没拼音则照旧连删编辑框。 */
    twoStageDelete: Boolean = false,
): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val view = LocalView.current
    val currentAction = androidx.compose.runtime.rememberUpdatedState(action)
    val currentLong = androidx.compose.runtime.rememberUpdatedState(longPressAction)
    val composingActive = LocalSrComposingActive.current
    val currentComposing = androidx.compose.runtime.rememberUpdatedState(composingActive)
    return this
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick { srVibrate(view, light = false); currentAction.value(); true }
        }
        .pointerInput(label, minDwellMs, longPressRepeatMs, stablePx, longPressOnce, twoStageDelete) {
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
                            srVibrate(view, light = true)
                            playSrSound(view.context, SrSound.VIEW_ENTERED)
                            longFired = false
                            enteredAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                            anchor = event.changes.firstOrNull()?.position
                            val long = currentLong.value
                            if (long != null) {
                                hoverJob?.cancel()
                                hoverJob = SrLift.scope.launch {
                                    delay(600)
                                    longFired = true
                                    if (longPressOnce) {
                                        srVibrate(view, light = false)
                                        playSrSound(view.context, SrSound.GESTURE)
                                        long()
                                    } else {
                                        // 两段删除：长按开始时有拼音没上屏，第一段只删拼音；
                                        // 拼音删空立刻停并朗读，编辑框文字不动，松开再按才删编辑框。
                                        var composingStage: Boolean? = null
                                        while (true) {
                                            if (twoStageDelete) {
                                                if (composingStage == null) composingStage = currentComposing.value()
                                                if (composingStage == true && !currentComposing.value()) {
                                                    view.announceForAccessibility("已清空")
                                                    break
                                                }
                                            }
                                            long()
                                            delay(longPressRepeatMs)
                                        }
                                    }
                                }
                            }
                        }
                        PointerEventType.Move -> {
                            // 还在移动就不算停稳：移动超过阈值，停留计时重置，滑动路过不触发。
                            val change = event.changes.firstOrNull()
                            val a = anchor
                            if (change != null && a != null &&
                                (change.position - a).getDistance() > stablePx) {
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
                                SrLift.exited { srVibrate(view, light = false); playSrSound(view.context, SrSound.KEY_PRESSED); currentAction.value() }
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

/**
 * 汉字组词解释表（assets/sr_char_explain.tsv）：如 李→木子李、王→王子的王。
 *
 * 多音字按读音选解释（第二十八版）：旧表一字一条，行只念「行为的行」、的只念「目的」，
 * 打 hang、de 也照念错读音。表里补了三列分读音条目（字、带声调拼音、解释，同一字多行，
 * 第一行最常用），两列旧条目照常生效、只作兜底。读音来源依次是：
 * 1. 候选注释 [reading]：Rime 拼写提示给的是这个候选的完整拼音（全拼、简拼、双拼都一样，
 *    双拼注释本身就是还原后的全拼），词组逐字对位即按词定音（银行 yin hang→银行的行）；
 * 2. 输入串 [input]：注释拿不到时，单字候选且输入正好是一个完整音节才用（全拼 hang）；
 *    简拼/首字母（如 h、yh）和双拼按键对不上任何完整音节，不猜；
 * 3. 都拿不到就念该字最常用读音的解释（分读音第一行），不并列念多读音：
 *    摸读候选要短，逐字解释里再并列更啰嗦，最常用读音大概率就是要的那个。
 * 注释拼音一般不带声调，只按音节选、同音节多声调取最常用（冠 guan→冠军的冠）；
 * 注释带声调（手写读音 xíng、数字调 hang2）时再按声调细选。
 */
object CharExplain {
    /** 一条分读音解释：[syllable] 无调拼音（ü 写 v），[tone] 1–5，0 为表里没标。 */
    internal data class Reading(val syllable: String, val tone: Int, val explain: String)

    internal class Table(
        private val legacy: Map<String, String>,
        private val readings: Map<String, List<Reading>>,
    ) {
        /**
         * 单字返回组词解释；两到三个字的词组先念词组、再逐字念组词解释，
         * 如「刘备，姓刘的刘，准备的备」，表里没有的字只念字本身。
         * 四个字以上只念词组本身（用户 2026-12-20 定，逐字念太啰嗦）。
         * 联想候选与拼音候选共用：联想可能带序号前缀（如「1 张」），先剥掉再查，
         * 否则长度不为 1 会跳过解释、只念字本身。英文词、数字串不逐字解释。
         */
        fun explain(text: String, reading: String? = null, input: String? = null): String {
            val bare = text.trim().removePrefixNumberLabel()
            if (bare.isEmpty()) return bare
            val syllables = syllablesOf(reading, bare.length)
                ?: if (bare.length == 1) syllablesOf(input, 1) else null
            if (bare.length == 1) return explainChar(bare, syllables?.firstOrNull())
            if (bare.length > 3 || bare.none { it.isHan() }) return bare
            val perChar = bare.mapIndexed { index, ch ->
                if (ch.isHan()) explainChar(ch.toString(), syllables?.getOrNull(index)) else ch.toString()
            }
            return bare + "，" + perChar.joinToString("，")
        }

        private fun explainChar(char: String, syllable: Reading?): String {
            val options = readings[char]
            if (options.isNullOrEmpty()) return legacy[char] ?: char
            if (syllable != null) {
                if (syllable.tone > 0) {
                    options.firstOrNull { it.syllable == syllable.syllable && it.tone == syllable.tone }
                        ?.let { return it.explain }
                }
                options.firstOrNull { it.syllable == syllable.syllable }?.let { return it.explain }
            }
            // 没读音、或读音对不上这个字的任何分读音条目（注释是形码/释义等）：念最常用读音。
            return options.first().explain
        }
    }

    @Volatile private var table: Table? = null

    private fun load(context: Context): Table {
        table?.let { return it }
        val loaded = runCatching {
            context.assets.open("sr_char_explain.tsv").bufferedReader().useLines { parse(it) }
        }.getOrDefault(Table(emptyMap(), emptyMap()))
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
            // 多音字按首选的注释拼音选解释（打 hang 首选行念银行的行），注释没有再拿输入串兜底。
            view.announceForAccessibility(
                CharExplain.explain(context, firstCandidate, reading = firstComment, input = inputText))
        }
    }
}

/**
 * 空格上屏第一个候选后，自动朗读新排第一的联想候选（第十四版补充）：
 * 不用摸候选栏就知道再按空格会上屏什么，连续联想空格上屏时每换一批念新的第一。
 * 只念中文联想词，邮箱后缀等不念；同一批联想不重复念。
 */
@Composable
fun AnnounceFirstAssociation(associationCandidates: List<String>) {
    if (!LocalScreenReaderTyping.current) return
    val view = LocalView.current
    val context = LocalContext.current
    LaunchedEffect(associationCandidates) {
        val first = associationCandidates.firstOrNull()
        if (!first.isNullOrEmpty() && first.any { it in '㐀'..'鿿' }) {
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
    val candidateHasContent = LocalSrCandidateBarHasContent.current
    val currentCandidate = androidx.compose.runtime.rememberUpdatedState(candidateHasContent)
    return this
        .clearAndSetSemantics {
            contentDescription = "空格"
            role = Role.Button
            onClick { srVibrate(view, light = false); tap.value(); true }
        }
        .pointerInput(holdMs) {
            awaitPointerEventScope {
                var job: Job? = null
                var recording = false
                var longBlocked = false
                while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                        PointerEventType.Enter -> {
                            SrLift.entered()
                            recording = false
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
                        }
                        PointerEventType.Exit -> {
                            job?.cancel()
                            job = null
                            if (recording) {
                                recording = false
                                // 抬手/滑出空格任意位置立即结束：不能走 SrLift 延迟，
                                // 手指滑到别的键时新键 Enter 会把待执行的结束取消，
                                // 录音就一直不停、必须收起键盘（12-21 实测）。
                                // 第十六版：先停录再播结束音，声音不进录音尾巴。
                                end.value()
                                playVoiceBeep(view.context, end = true)
                            } else {
                                // 候选有字长按后抬手同样上屏（longBlocked 只拦语音不拦上屏）。
                                SrLift.exited { srVibrate(view, light = false); tap.value() }
                            }
                            longBlocked = false
                        }
                        else -> Unit
                    }
                }
            }
        }
}

/** 只加抬手生效、不动原有语义标签（工具栏图标按钮已有 contentDescription 时用）。 */
@Composable
fun Modifier.screenReaderLiftOnly(action: () -> Unit, minDwellMs: Long = 0L, stablePx: Float = SR_STABLE_PX): Modifier {
    if (!LocalScreenReaderTyping.current) return this
    val view = LocalView.current
    val currentAction = androidx.compose.runtime.rememberUpdatedState(action)
    return this.pointerInput(minDwellMs, stablePx) {
        awaitPointerEventScope {
            var enteredAt = 0L
            var anchor: androidx.compose.ui.geometry.Offset? = null
            while (true) {
                val event = awaitPointerEvent()
                when (event.type) {
                    PointerEventType.Enter -> {
                        SrLift.entered()
                        srVibrate(view, light = true)
                        playSrSound(view.context, SrSound.VIEW_ENTERED)
                        enteredAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                        anchor = event.changes.firstOrNull()?.position
                    }
                    PointerEventType.Move -> {
                        // 工具栏防误触：从字母区往上摸、手指还在移动时不计时，
                        // 移动超过阈值就重置，停稳满停留时长抬手才生效，滑动路过不触发。
                        val change = event.changes.firstOrNull()
                        val a = anchor
                        if (change != null && a != null &&
                            (change.position - a).getDistance() > stablePx) {
                            anchor = change.position
                            enteredAt = change.uptimeMillis
                        }
                    }
                    PointerEventType.Exit -> {
                        val exitedAt = event.changes.firstOrNull()?.uptimeMillis ?: 0L
                        if (exitedAt - enteredAt >= minDwellMs) SrLift.exited { srVibrate(view, light = false); playSrSound(view.context, SrSound.KEY_PRESSED); currentAction.value() }
                        anchor = null
                    }
                    else -> Unit
                }
            }
        }
    }
}
