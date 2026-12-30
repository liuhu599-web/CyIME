package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import com.kingzcheung.xime.ui.keyboard.normalizeHandwritingPause
import com.kingzcheung.xime.ui.keyboard.normalizeSymbolLongPressSeconds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ui.keyboard.FormulaDelimiter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences

// Groups of [InputExperienceSettings]; the 布局与显示 sub-pages each show some of them.
/**
 * [SYMBOLS]：角标怎么输入（上下滑输入符号、三选一、长按时长、反转方向）；[CORNER_HINTS]：键上画不画上下角标。
 * 12-04 两样都放进「自定义按键」页（用户：自定义按键相关的设置都放到一起），分成「怎么输入」「键上显示」两组。
 * 12-14 用户：只想换触发方式、不改键的人在「自定义按键」里找不到 → 原来的「按键与手势 › 角标与长按」放回 [SYMBOLS]，
 * 「主题与外观 › 角标与气泡」放回显示和不透明度。两处是同一个组件、读写同一份 KeyboardInputPreferences，不另存。
 */
// 第二十七版：「按键与手势」页只剩 SCREEN_READER 一组（删除键、光标与空格、时长与距离整组删，旧值在偏好读取处强制）。
internal enum class InputExperiencePart { SYMBOLS, CORNER_HINTS, FLICK_DISC, KANA, EDGE, HANDWRITING, KEY_TEXT, SCREEN_READER }

@Composable
internal fun InputExperienceSettings(
    parts: Set<InputExperiencePart> = InputExperiencePart.entries.toSet(),
    title: String = "共通输入",
    /** 角标三选一卡片里画哪个键和它的两个角标；自定义按键页传这一套里 A 键的真实符号，和上面的键盘图对得上。 */
    cornerSample: Triple<String, String, String>? = null,
    /** 组尾附加的一行（在内容的 16dp 边距外，整行可点），比如指去别的页。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val saved = rememberKeyboardInputPreferences()
    var settings by remember(saved) { mutableStateOf(saved) }
    SettingsSection(title = title, content = {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            var first = true
            @Composable fun divider() { if (!first) HorizontalDivider(); first = false }
            if (InputExperiencePart.SYMBOLS in parts) {
            divider()
            // 12-18：「自定义按键 › 怎么输入」只放所有键盘共用的角标滑动方向；每个键盘怎么出角标在「按键与手势」里选。
            SharedGestureSettings(settings, onChange = { settings = it }, onCommit = { settings.save(context) },
                cornerSample = cornerSample, withSliders = false)
            Text("每个键盘的角标输入方式（滑动、长按……）在「$KEY_SLIDE_JUMP」那一页选。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (InputExperiencePart.CORNER_HINTS in parts) {
            divider()
            // 显示开关和上面的手势各管各的（用户 11-14）；12-04 在「自定义按键」里单成「键上显示」一组。
            CornerHintVisibilitySettings()
            }
            if (InputExperiencePart.FLICK_DISC in parts) {
            divider()
            Row(Modifier.settingsSearchAnchor("拂动时显示方向圆盘", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("拂动时显示方向圆盘", style = MaterialTheme.typography.titleSmall)
                    Text("拂动时在键上方显示方向圆盘",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.flickDirectionDisc,
                    modifier = Modifier.testTag("flick-direction-disc"), onCheckedChange = {
                        settings = settings.copy(flickDirectionDisc = it); settings.save(context)
                    })
            }
            }
            // 假名方向提示只对日语假名九键有用：没开日语不显示（用户 11-22）。
            if (InputExperiencePart.KANA in parts && com.kingzcheung.xime.settings.LanguagePreferences.japaneseOn(context)) {
            divider()
            Row(Modifier.settingsSearchAnchor("假名方向提示", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("假名方向提示", style = MaterialTheme.typography.titleSmall)
                    Text("日语九键按键四周显示各方向的假名",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.kanaDirectionHints,
                    modifier = Modifier.testTag("kana-direction-hints"), onCheckedChange = {
                        settings = settings.copy(kanaDirectionHints = it); settings.save(context)
                    })
            }
            }
            if (InputExperiencePart.EDGE in parts) {
            divider()
            // 11-20 荣耀用户：系统边缘手势吞掉贴边按键。默认关，打开后键盘两边不再能侧滑返回。
            Row(Modifier.settingsSearchAnchor("贴边按键不触发返回手势", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("贴边按键不触发返回手势", style = MaterialTheme.typography.titleSmall)
                    Text(if (com.kingzcheung.xime.platform.AndroidPlatform.gestureExclusion)
                        "打开后在键盘两边不能侧滑返回"
                        else "需要 Android 10 及以上",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.edgeGestureExclusion, enabled = com.kingzcheung.xime.platform.AndroidPlatform.gestureExclusion,
                    colors = settingsSwitchColors(), modifier = Modifier.testTag("edge-gesture-exclusion-switch"),
                    onCheckedChange = { settings = settings.copy(edgeGestureExclusion = it); settings.save(context) })
            }
            }
            if (InputExperiencePart.HANDWRITING in parts) {
            divider()
            Column(Modifier.settingsSearchAnchor("手写停顿识别", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("手写停顿识别：${"%.1f".format(settings.handwritingPauseSeconds)} 秒")
                Text("停笔这么久后开始识别", style = MaterialTheme.typography.bodySmall)
                Slider(value = settings.handwritingPauseSeconds, modifier = Modifier.testTag("handwriting-pause-slider"),
                    onValueChange = { settings = settings.copy(handwritingPauseSeconds = normalizeHandwritingPause(it)) },
                    onValueChangeFinished = { settings.save(context) }, valueRange = 0.1f..2.5f, steps = 23)
            }
            Row(Modifier.settingsSearchAnchor("手写边写边识别", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("手写边写边识别", style = MaterialTheme.typography.titleSmall)
                    Text("每写一笔就识别，不用等停顿",
                        style = MaterialTheme.typography.bodySmall)
                    PerformanceCostNote(com.kingzcheung.xime.settings.PerformanceCosts.Item.HANDWRITING_LIVE)
                }
                Switch(checked = settings.handwritingRecognizeWhileWriting, colors = settingsSwitchColors(),
                    modifier = Modifier.testTag("handwriting-recognize-while-writing"), onCheckedChange = {
                        settings = settings.copy(handwritingRecognizeWhileWriting = it); settings.save(context)
                    })
            }
            // 用笔（12-13 他：「S Pen 拔出来没有自动切换手写，也没有能直接在输入框写字」）：三项默认都开，关掉就是以前的样子。
            PenSwitchRow("拔出笔自动手写",
                "拔出 S Pen、或用笔点输入框时打开手写板；插回笔、或用手指点输入框时回到原来的键盘（小鹤、九键、14 键、自建布局照原样）。" +
                    "号码、密码框不切",
                settings.penAutoHandwriting, "pen-auto-handwriting") {
                settings = settings.copy(penAutoHandwriting = it); settings.save(context)
            }
            PenSwitchRow("输入框上直接用笔写",
                "不弹键盘，用笔在输入框上写字，停笔后直接上屏；支持横划或涂抹删字、竖线分词合词、∨ 插入空格或补字、⌒ 合词、圈选。" + stylusFieldStatus(context),
                settings.stylusFieldHandwriting, "stylus-field-handwriting") {
                settings = settings.copy(stylusFieldHandwriting = it); settings.save(context)
            }
            PenSwitchRow("键盘上用笔写字",
                "任何中文键盘上，笔划过就是写字，笔点键照常打字；手指照常打字和滑动，笔不会滑行。笔在屏幕上时手掌碰到键不算",
                settings.penKeyboardInk, "pen-keyboard-ink") {
                settings = settings.copy(penKeyboardInk = it); settings.save(context)
            }
            Column(Modifier.settingsSearchAnchor("手写公式两边的标记", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("手写公式两边的标记", style = MaterialTheme.typography.titleSmall)
                Text("公式上屏时两边加的标记", style = MaterialTheme.typography.bodySmall)
                // 没装公式手写模型时手写板没有公式模式，这一项暂时不起作用：照常显示并写明。
                val formulaReady = remember { com.kingzcheung.xime.handwriting.FormulaRecognizer.isAvailable(context) }
                if (!formulaReady) SettingsJumpText("下载公式手写模型后可用，见「手写 › 已安装的手写模型」。",
                    jumps = listOf("手写 › 已安装的手写模型"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FormulaDelimiter.entries.forEach { option ->
                    Row(Modifier.fillMaxWidth().clickable { settings = settings.copy(formulaDelimiter = option); settings.save(context) }
                        .padding(vertical = 4.dp).testTag("formula-delimiter:${option.name}"),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = settings.formulaDelimiter == option,
                            onClick = { settings = settings.copy(formulaDelimiter = option); settings.save(context) })
                        Text(option.label)
                    }
                }
            }
            }
            if (InputExperiencePart.KEY_TEXT in parts) {
            divider()
            Column(Modifier.settingsSearchAnchor("按键字号", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 用户 11-28：能调到 104% 却没有 105%。浮点 1.05 存成 1.0499…，截断显示成 104；
                // 按四舍五入显示，滑块值也落到 5% 一档上再存。
                Text("按键字号：${kotlin.math.round(settings.keyTextScale * 100).toInt()}%")
                Text("a b c  A B C  拼音", fontSize = (16f * settings.keyTextScale).sp)
                Slider(value = settings.keyTextScale, onValueChange = { settings = settings.copy(keyTextScale = kotlin.math.round(it * 20) / 20f) },
                    onValueChangeFinished = { settings.save(context) }, valueRange = 0.8f..1.6f, steps = 15)
            }
            divider()
            Row(Modifier.settingsSearchAnchor("盲打模式", bleed = 16.dp, bleedVertical = 6.dp)
                .fillMaxWidth()
                .toggleable(value = settings.blindTyping, role = Role.Switch) {
                    settings = settings.copy(blindTyping = it)
                    settings.save(context)
                }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("盲打模式", style = MaterialTheme.typography.titleSmall)
                    Text("隐藏字母、数字和角标，保留功能键", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.blindTyping, onCheckedChange = null)
            }
            divider()
            // 原「字母键显示大写」「中文键盘字母显示大写」两个互锁开关合成三选一（11-01），存的值不变，见 KeyLabelCaseChoice。
            Column(Modifier.settingsSearchAnchor("键帽字母大小写", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("键帽字母大小写", style = MaterialTheme.typography.titleSmall)
                val case = com.kingzcheung.xime.ui.keyboard.KeyLabelCaseChoice.of(settings)
                Row(Modifier.fillMaxWidth().choiceCardRowHeight(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.kingzcheung.xime.ui.keyboard.KeyLabelCaseChoice.entries.forEach { choice ->
                        IllustratedChoiceCard(choice.label, case == choice,
                            onClick = { settings = choice.applyTo(settings); settings.save(context) },
                            modifier = Modifier.weight(1f), tag = "key-label-case:${choice.name}") {
                            KeyLabelCaseIllustration(choice)
                        }
                    }
                }
                if (case != com.kingzcheung.xime.ui.keyboard.KeyLabelCaseChoice.LOWER)
                    Text("只改键上显示，不改输入", style = MaterialTheme.typography.bodySmall)
            }
            }
            if (InputExperiencePart.SCREEN_READER in parts) {
            divider()
            // 顶部一组依次：上下连发、左右连发、上滑取消（用户定，不埋深处；
            // 设置只留名称+当前值，不写解释长句）。上下整行朗读留听的时间，首发 1000 连发默认 1600；
            // 左右逐字首发 600 连发默认 400。第37版全键零停稳，工具栏停留设置已移除。
            SrTierButtons("编辑上下连发速度", "",
                listOf(Triple(1300, "快速", "1300 毫秒"), Triple(1600, "中速", "1600 毫秒"), Triple(2000, "慢速", "2000 毫秒")),
                settings.srArrowVerticalRepeatMs) {
                settings = settings.copy(srArrowVerticalRepeatMs = it); settings.save(context)
            }
            SrTierButtons("编辑左右连发速度", "",
                listOf(Triple(300, "快速", "300 毫秒"), Triple(400, "中速", "400 毫秒"), Triple(500, "慢速", "500 毫秒")),
                settings.srArrowRepeatMs) {
                settings = settings.copy(srArrowRepeatMs = it); settings.save(context)
            }
            Row(Modifier.settingsSearchAnchor("按住空格上滑取消", bleed = 16.dp, bleedVertical = 6.dp)
                .fillMaxWidth()
                .toggleable(value = settings.voiceSwipeCancel, role = Role.Switch) {
                    settings = settings.copy(voiceSwipeCancel = it)
                    settings.save(context)
                }, verticalAlignment = Alignment.CenterVertically) {
                Text("按住空格上滑取消", style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f))
                Switch(checked = settings.voiceSwipeCancel, onCheckedChange = null)
            }
            Row(Modifier.settingsSearchAnchor("读屏打字模式", bleed = 16.dp, bleedVertical = 6.dp)
                .fillMaxWidth()
                .toggleable(value = settings.screenReaderTyping, role = Role.Switch) {
                    settings = settings.copy(screenReaderTyping = it)
                    settings.save(context)
                }, verticalAlignment = Alignment.CenterVertically) {
                Text("读屏打字模式", style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f))
                Switch(checked = settings.screenReaderTyping, onCheckedChange = null)
            }
            Row(Modifier.settingsSearchAnchor("默认全屏选字", bleed = 16.dp, bleedVertical = 6.dp)
                .fillMaxWidth()
                .toggleable(value = settings.fullscreenDefault, role = Role.Switch) {
                    settings = settings.copy(fullscreenDefault = it)
                    settings.save(context)
                }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("默认全屏选字", style = MaterialTheme.typography.titleSmall)
                    Text("单指左右滑选字双击上屏，单指上滑全屏下滑半屏，双指点击念统计", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.fullscreenDefault, onCheckedChange = null)
            }
            SrTierButtons("空格长按语音时长", "",
                listOf(Triple(500, "快速", "0.5 秒"), Triple(1000, "中速", "1 秒"), Triple(1500, "慢速", "1.5 秒")),
                settings.spaceVoiceHoldMs) {
                settings = settings.copy(spaceVoiceHoldMs = it); settings.save(context)
            }
            SrTierButtons("删除键连删速度", "",
                listOf(Triple(100, "快速", "100 毫秒"), Triple(200, "中速", "200 毫秒"), Triple(300, "慢速", "300 毫秒")),
                settings.srDeleteRepeatMs) {
                settings = settings.copy(srDeleteRepeatMs = it); settings.save(context)
            }
            }
        }
        // 组尾附一行（如「按键与手势 › 角标与长按」末尾指去「自定义按键」改每个键）。
        if (trailing != null) {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            trailing()
        }
    })
}


/**
 * 「长按时长」下面那行：现在各种长按实际按多久（所有键盘共用）。角标不是「长按输入」时不写角标；
 * 删除键连删、空格、候选和工具栏的长按不归这根滑条管，写明免得以为坏了。
 */
internal fun longPressDurationNote(settings: com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences, cornerLongPress: Boolean): String {
    val letters = millisLabel(settings.scaledLongPressMs(com.kingzcheung.xime.ui.keyboard.LETTER_BUBBLE_LONG_PRESS_MS))
    val digits = millisLabel(settings.scaledLongPressMs(com.kingzcheung.xime.ui.keyboard.T9_DIGIT_LONG_PRESS_MS))
    // 每种情况一整句字面量：界面英文表按整句匹配（en.tsv）。
    return if (cornerLongPress) {
        val corners = symbolLongPressLabel(settings.symbolLongPressSeconds)
        "长按输入角标 $corners 秒，字母键长按列表 $letters 秒，九键长按数字 $digits 秒。所有键盘共用；删除键连删、空格、候选和工具栏的长按另算"
    } else "字母键长按列表 $letters 秒，九键长按数字 $digits 秒。所有键盘共用；删除键连删、空格、候选和工具栏的长按另算"
}

private fun millisLabel(ms: Long): String =
    String.format(java.util.Locale.ROOT, "%.2f", ms / 1000f).trimEnd('0').trimEnd('.')

/** 0.3、0.25、1：去掉多余的 0。 */
internal fun symbolLongPressLabel(seconds: Float): String =
    String.format(java.util.Locale.ROOT, "%.2f", normalizeSymbolLongPressSeconds(seconds)).trimEnd('0').trimEnd('.')

/**
 * 读屏三档大按钮单选（第二十七版）：一排三个 56dp 高按钮，选中的是实心并在文字里写「已选」，
 * 摸到就念清档位和数值，不用滑杆、不用单选小圆点。
 */
@Composable
private fun SrTierButtons(title: String, summary: String, options: List<Triple<Int, String, String>>,
                          selected: Int, onPick: (Int) -> Unit) {
    Column(Modifier.settingsSearchAnchor(title, bleed = 16.dp, bleedVertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label, detail) ->
                val text = if (value == selected) "已选 $label\n$detail" else "$label\n$detail"
                if (value == selected) Button(onClick = { onPick(value) },
                    modifier = Modifier.weight(1f).height(56.dp).testTag("sr-tier:$title:$value")) {
                    Text(text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                } else OutlinedButton(onClick = { onPick(value) },
                    modifier = Modifier.weight(1f).height(56.dp).testTag("sr-tier:$title:$value")) {
                    Text(text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}

/** 用笔的三个开关一行一个（同「手写边写边识别」的排法）。 */
@Composable
private fun PenSwitchRow(title: String, summary: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.settingsSearchAnchor(title, bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(summary, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, colors = settingsSwitchColors(), modifier = Modifier.testTag(tag), onCheckedChange = onChange)
    }
}

/**
 * 「输入框上直接用笔写」能不能用：系统要 Android 14 起，且系统设置里「在文本框中书写」开着（stylus_handwriting_enabled，
 * 系统设置项，输入法只能读）。读不到这项按开算（系统默认开）。
 */
private fun stylusFieldStatus(context: android.content.Context): String {
    if (!com.kingzcheung.xime.platform.AndroidPlatform.editorToolType) return "（需要 Android 14 及以上，这台手机用不了）"
    val on = runCatching {
        android.provider.Settings.Secure.getInt(context.contentResolver, "stylus_handwriting_enabled", 1)
    }.getOrDefault(1) != 0
    return if (on) "" else "（系统设置里「在文本框中书写」现在是关的，要在系统里打开）"
}



