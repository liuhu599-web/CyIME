package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 密码键盘大小写状态（第34版）：默认小写，点按单次大写，按住 1 秒锁定、锁定后按住 1 秒才取消（第36版点按不取消），返回自动清掉。 */
enum class PasswordShift { OFF, SINGLE, CAPS }

/**
 * 密码键盘纯逻辑（第34版，用户定稿）：五排，数字行高 0.8、其余四行各 1；
 * 底行 !@# 2、下划线 1.25、连字符 1.25、逗号 1.5、空格 3.5、点 1.5、回车 2、返回 2，总 15，
 * 逗号在空格左、点在空格右（与拼音键盘逗号句号同位，第36版 @ 换逗号，@ 走数字 2 按住 2 秒或符号面板）；
 * 其他符号进 !@# 符号面板。
 */
object PasswordKeyboardLogic {
    const val DIGIT_ROW_HEIGHT_WEIGHT = 0.8f
    val digits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    /** 长按数字出对应符号：1→! 2→@ … 0→)。 */
    val digitLongSymbols = mapOf(
        "1" to "!", "2" to "@", "3" to "#", "4" to "$", "5" to "%",
        "6" to "^", "7" to "&", "8" to "*", "9" to "(", "0" to ")",
    )
    val letterRows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("z", "x", "c", "v", "b", "n", "m"),
    )
    /** 底行键 id 与权重，顺序即从左到右。 */
    val bottomKeys = listOf(
        "symbol" to 2f, "_" to 1.25f, "-" to 1.25f, "," to 1.5f,
        "space" to 3.5f, "." to 1.5f, "enter" to 2f, "back" to 2f,
    )

    /** 点按大小写：小写→单次大写→小写；锁定中点按不取消（第36版，防摸键误触取消），保持锁定。 */
    fun tapShift(state: PasswordShift): PasswordShift = when (state) {
        PasswordShift.OFF -> PasswordShift.SINGLE
        PasswordShift.SINGLE -> PasswordShift.OFF
        PasswordShift.CAPS -> PasswordShift.CAPS
    }

    /** 按住满 1 秒：锁定大写；已锁定时按住满 1 秒才取消（第36版与锁定对称）。 */
    fun longShift(state: PasswordShift): PasswordShift =
        if (state == PasswordShift.CAPS) PasswordShift.OFF else PasswordShift.CAPS

    /** 字母上屏：单次/锁定大写，单次用完回小写。返回上屏文字与新状态。 */
    fun applyLetter(state: PasswordShift, letter: String): Pair<String, PasswordShift> =
        (if (state == PasswordShift.OFF) letter.lowercase() else letter.uppercase()) to
            if (state == PasswordShift.SINGLE) PasswordShift.OFF else state

    /** 数字符号不消耗单次大写（先点大写再打数字再打字母，字母仍大写）。 */
    fun applyNonLetter(state: PasswordShift): PasswordShift = state

    /** 返回打字键盘自动清锁定与单次大写，下次进密码键盘小写起步。 */
    fun resetOnReturn(): PasswordShift = PasswordShift.OFF

    /** 第35版数字长按符号门槛：按住满 2000ms 才武装符号（34版 600ms 摸键听朗读的停留就触发，2 变 @）。 */
    const val DIGIT_LONG_PRESS_MS = 2000L

    /** 数字键抬手结果：不满 2 秒上屏数字，满 2 秒原地抬手上屏符号，滑开取消不上屏。 */
    enum class DigitRelease { DIGIT, SYMBOL, CANCEL }

    fun digitRelease(heldMs: Long, slidOff: Boolean): DigitRelease = when {
        slidOff -> DigitRelease.CANCEL
        heldMs >= DIGIT_LONG_PRESS_MS -> DigitRelease.SYMBOL
        else -> DigitRelease.DIGIT
    }
}

/**
 * 第34版密码键盘：顶行数字 1–0（第35版按住满 2 秒武装符号、抬手上屏，滑开取消），三行字母默认小写直写上屏，
 * 第三行大小写 1.5 / z–m 各 1 / 删除 1.5（与拼音键盘同落点），底行逗号空格点（@ 走数字 2 长按），
 * 回车自动识别（发送/搜索/回车由服务层 enter 逻辑管），返回底右回打字键盘并清大小写状态。
 * 字母数字符号走 [onCommitText] 直写（不进 Rime、不联想、不学习），删除回车走 [onKeyPress]。
 */
@Composable
fun PasswordKeyboardLayout(
    onCommitText: (String) -> Unit,
    onKeyPress: (String) -> Unit,
    onSymbol: () -> Unit,
    onBack: () -> Unit,
    enterKeyText: String,
    keyBackgroundColor: Color,
    keyTextColor: Color,
    specialKeyBackgroundColor: Color,
    specialKeyTextColor: Color,
    keyboardBackgroundColor: Color,
    modifier: Modifier = Modifier,
) {
    var shift by remember { mutableStateOf(PasswordShift.OFF) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val deleteRepeatMs = LocalKeyboardInputPreferences.current.srDeleteRepeatMs.toLong()

    fun commitLetter(letter: String) {
        val (text, next) = PasswordKeyboardLogic.applyLetter(shift, letter)
        shift = next
        onCommitText(text)
    }
    fun commitNonLetter(text: String) {
        shift = PasswordKeyboardLogic.applyNonLetter(shift)
        onCommitText(text)
    }
    fun tapShift() {
        // 第36版锁定中点按不取消、无动作（朗读名「已锁定大写」已说明状态，不另播报）。
        shift = PasswordKeyboardLogic.tapShift(shift)
    }
    fun longShift() {
        shift = PasswordKeyboardLogic.longShift(shift)
        view.announceForAccessibility(
            if (shift == PasswordShift.CAPS) "已锁定大写" else "已取消大写锁定")
    }

    @Composable
    fun key(
        face: String,
        label: String,
        keyModifier: Modifier,
        special: Boolean = false,
        fontSize: Int = 18,
        onTap: () -> Unit,
        onLongPress: (() -> Unit)? = null,
        longPressInitialMs: Long = SR_LONG_PRESS_INITIAL_MS,
        repeatTap: Boolean = false,
        /** 第35版长按武装抬手执行（数字行）：到阈值只震动朗读符号名，原地抬手才上屏，滑开取消。 */
        longPressOnRelease: Boolean = false,
        onLongPressArm: (() -> Unit)? = null,
        /** 第36版第八条字母键天坦式零停稳抬手立即上屏；数字/删除/大小写/底行不传。 */
        immediateLift: Boolean = false,
    ) {
        Box(
            keyModifier.fillMaxHeight().padding(2.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (special) specialKeyBackgroundColor else keyBackgroundColor)
                .screenReaderLift(
                    label = label,
                    action = onTap,
                    longPressAction = when {
                        repeatTap -> onTap
                        longPressOnRelease -> onLongPressArm
                        else -> onLongPress
                    },
                    longPressOnce = !repeatTap,
                    longPressRepeatMs = deleteRepeatMs,
                    longPressInitialMs = longPressInitialMs,
                    minDwellMs = if (immediateLift) 0L else 80L,
                    immediateLift = immediateLift,
                    longPressReleaseAction = if (longPressOnRelease) onLongPress else null,
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    role = Role.Button
                    onClick { onTap(); true }
                }
                // 第35版同 screenReaderLift：label 不作 key，锁定后改名不重启手势、抬手不补点按。
                .pointerInput(repeatTap, longPressInitialMs, longPressOnRelease) {
                    // 非读屏触摸：点按生效；长按到阈值触发长按动作（大小写 1000ms）；
                    // 数字行满 2000ms 只武装（震动朗读符号名）、原地抬手上屏符号、滑出键外抬手取消；
                    // 删除按住连删。读屏模式 hover 不走这里，与主键盘同一口径。
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown()
                            down.consume()
                            var longFired = false
                            var repeated = false
                            var job: Job? = null
                            if (repeatTap) {
                                job = scope.launch {
                                    delay(400L)
                                    while (true) {
                                        repeated = true
                                        onTap()
                                        delay(deleteRepeatMs)
                                    }
                                }
                            } else if (onLongPress != null) {
                                job = scope.launch {
                                    delay(longPressInitialMs)
                                    longFired = true
                                    if (longPressOnRelease) {
                                        view.performHapticFeedback(
                                            android.view.HapticFeedbackConstants.LONG_PRESS)
                                        onLongPressArm?.invoke()
                                    } else {
                                        onLongPress()
                                    }
                                }
                            }
                            val up = waitForUpOrCancellation()
                            job?.cancel()
                            if (up != null && longFired && longPressOnRelease) {
                                // 满 2 秒原地抬手上屏符号；滑出键外抬手取消不上屏。
                                val inside = up.position.x in 0f..size.width.toFloat() &&
                                    up.position.y in 0f..size.height.toFloat()
                                if (inside) onLongPress?.invoke()
                            } else if (up != null && !longFired && !repeated) {
                                // 短按抬手生效一次；长按/连删已触发过的不补。
                                onTap()
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (face == "⌫") {
                Icon(
                    Icons.AutoMirrored.Filled.Backspace, contentDescription = null,
                    tint = if (special) specialKeyTextColor else keyTextColor,
                )
            } else {
                Text(
                    face,
                    color = if (special) specialKeyTextColor else keyTextColor,
                    fontSize = fontSize.sp, maxLines = 1,
                )
            }
        }
    }

    Column(
        modifier.fillMaxSize().background(keyboardBackgroundColor)
            .padding(horizontal = 2.dp).testTag("password-keyboard"),
    ) {
        // 数字行：每键 1.5 份共 15 份（各 10% 宽），行高 0.8。
        Row(Modifier.weight(PasswordKeyboardLogic.DIGIT_ROW_HEIGHT_WEIGHT).fillMaxWidth()) {
            PasswordKeyboardLogic.digits.forEach { digit ->
                key(
                    face = digit, label = digit, keyModifier = Modifier.weight(1.5f),
                    onTap = { commitNonLetter(digit) },
                    // 第35版：按住满 2 秒震动朗读符号名武装，原地抬手符号上屏，滑开取消；
                    // 不满 2 秒抬手上屏数字，摸键听朗读停留不触发。
                    onLongPress = {
                        PasswordKeyboardLogic.digitLongSymbols[digit]?.let { commitNonLetter(it) }
                    },
                    longPressInitialMs = PasswordKeyboardLogic.DIGIT_LONG_PRESS_MS,
                    longPressOnRelease = true,
                    onLongPressArm = {
                        PasswordKeyboardLogic.digitLongSymbols[digit]?.let {
                            view.announceForAccessibility(keySpokenLabel(it))
                        }
                    },
                )
            }
        }
        // 字母行一 q–p 各 1.5 份。
        Row(Modifier.weight(1f).fillMaxWidth()) {
            PasswordKeyboardLogic.letterRows[0].forEach { letter ->
                key(
                    face = if (shift == PasswordShift.OFF) letter else letter.uppercase(),
                    label = letter, keyModifier = Modifier.weight(1.5f),
                    onTap = { commitLetter(letter) }, immediateLift = true,
                )
            }
        }
        // 字母行二 a–l 各 1.5 份，左右各半键留空错位。
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Spacer(Modifier.weight(0.75f))
            PasswordKeyboardLogic.letterRows[1].forEach { letter ->
                key(
                    face = if (shift == PasswordShift.OFF) letter else letter.uppercase(),
                    label = letter, keyModifier = Modifier.weight(1.5f),
                    onTap = { commitLetter(letter) }, immediateLift = true,
                )
            }
            Spacer(Modifier.weight(0.75f))
        }
        // 字母行三：大小写 1.5 / z–m 各 1 / 删除 1.5，与拼音键盘同落点。
        Row(Modifier.weight(1f).fillMaxWidth()) {
            key(
                face = when (shift) {
                    PasswordShift.OFF -> "大小写"
                    PasswordShift.SINGLE -> "大写"
                    PasswordShift.CAPS -> "大写锁定"
                },
                label = when (shift) {
                    PasswordShift.OFF -> "切到大写"
                    PasswordShift.SINGLE -> "切到小写"
                    PasswordShift.CAPS -> "已锁定大写"
                },
                keyModifier = Modifier.weight(1.5f), special = true, fontSize = 14,
                onTap = { tapShift() },
                onLongPress = { longShift() },
                longPressInitialMs = SR_CAPS_LOCK_LONG_PRESS_MS,
            )
            PasswordKeyboardLogic.letterRows[2].forEach { letter ->
                key(
                    face = if (shift == PasswordShift.OFF) letter else letter.uppercase(),
                    label = letter, keyModifier = Modifier.weight(1f),
                    onTap = { commitLetter(letter) }, immediateLift = true,
                )
            }
            key(
                face = "⌫", label = "删除", keyModifier = Modifier.weight(1.5f), special = true,
                onTap = { onKeyPress("delete") }, repeatTap = true,
            )
        }
        // 底行：!@# / 下划线 / 连字符 / 逗号 / 空格 / 点 / 回车 / 返回（权重见 PasswordKeyboardLogic）。
        Row(Modifier.weight(1f).fillMaxWidth()) {
            PasswordKeyboardLogic.bottomKeys.forEach { (id, weight) ->
                when (id) {
                    "symbol" -> key(
                        face = "!@#", label = "符号", keyModifier = Modifier.weight(weight),
                        special = true, fontSize = 15, onTap = onSymbol,
                    )
                    "_" -> key(
                        face = "_", label = "下划线", keyModifier = Modifier.weight(weight),
                        onTap = { commitNonLetter("_") },
                    )
                    "-" -> key(
                        face = "-", label = "连字符", keyModifier = Modifier.weight(weight),
                        onTap = { commitNonLetter("-") },
                    )
                    "," -> key(
                        face = ",", label = "逗号", keyModifier = Modifier.weight(weight),
                        onTap = { commitNonLetter(",") },
                    )
                    "space" -> key(
                        face = "空格", label = "空格", keyModifier = Modifier.weight(weight),
                        fontSize = 14,
                        // 第36版空格走服务层空格逻辑：@ 后有邮箱后缀候选时上屏第一后缀，
                        // 无候选照常插空格（直写空格会绕过后缀选择）。
                        onTap = { onKeyPress("space") },
                    )
                    "." -> key(
                        face = ".", label = "点", keyModifier = Modifier.weight(weight),
                        onTap = { commitNonLetter(".") },
                    )
                    "enter" -> key(
                        face = enterKeyText, label = enterKeyText,
                        keyModifier = Modifier.weight(weight), special = true, fontSize = 15,
                        onTap = { onKeyPress("enter") },
                    )
                    "back" -> key(
                        face = "返回", label = "返回", keyModifier = Modifier.weight(weight),
                        special = true, fontSize = 15,
                        onTap = {
                            // 返回自动清大写锁定与单次大写，不用先取消。
                            shift = PasswordKeyboardLogic.resetOnReturn()
                            onBack()
                        },
                    )
                }
            }
        }
    }
}
