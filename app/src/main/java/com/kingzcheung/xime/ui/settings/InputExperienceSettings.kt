package com.kingzcheung.xime.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import com.kingzcheung.xime.ui.keyboard.normalizeHandwritingPause
import com.kingzcheung.xime.ui.keyboard.normalizeSymbolLongPressSeconds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ui.keyboard.FormulaDelimiter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.settings.SettingsPreferences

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
            Row(Modifier.settingsSearchAnchor("读屏打字模式", bleed = 16.dp, bleedVertical = 6.dp)
                .fillMaxWidth()
                .toggleable(value = settings.screenReaderTyping, role = Role.Switch) {
                    settings = settings.copy(screenReaderTyping = it)
                    settings.save(context)
                }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("读屏打字模式", style = MaterialTheme.typography.titleSmall)
                    Text("天坦读屏或 TalkBack 触摸探索时，摸键朗读、抬手生效，候选字念组词解释", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.screenReaderTyping, onCheckedChange = null)
            }
            // 子项始终显示：藏在开关后面用户找不到双指手势（12-21 实测搜不到）。
            run {
                // 第二十七版：三档都改大按钮单选，不用滑杆（滑杆读屏摸不准）。空格长按语音时长
                // 快速 500 / 中速 1000（默认）/ 慢速 1500 毫秒；旧滑杆值读取时就近落档（见偏好读取处）。
                SrTierButtons("空格长按语音时长",
                    "候选栏没字时按住空格多久开始说话，震动加提示音后松手上屏",
                    listOf(Triple(500, "快速", "0.5 秒"), Triple(1000, "中速", "1 秒"), Triple(1500, "慢速", "1.5 秒")),
                    settings.spaceVoiceHoldMs) {
                    settings = settings.copy(spaceVoiceHoldMs = it); settings.save(context)
                }
                // 工具栏防误触停留三档：快速 200 / 中速 300 / 慢速 400 毫秒，默认中速。
                SrTierButtons("工具栏停留时间",
                    "手指在工具栏按钮上停稳多久抬手才生效，防误触；候选字保持 200 毫秒，清除全部文字保持 500 毫秒",
                    listOf(Triple(200, "快速", "200 毫秒"), Triple(300, "中速", "300 毫秒"), Triple(400, "慢速", "400 毫秒")),
                    settings.srToolbarDwellMs) {
                    settings = settings.copy(srToolbarDwellMs = it); settings.save(context)
                }
                // 删除键连删速率三档：快速 100 / 中速 200 / 慢速 300 毫秒，默认中速。
                SrTierButtons("删除键连删速度",
                    "摸住删除键连续删字的间隔，太快容易删完整框",
                    listOf(Triple(100, "快速", "100 毫秒"), Triple(200, "中速", "200 毫秒"), Triple(300, "慢速", "300 毫秒")),
                    settings.srDeleteRepeatMs) {
                    settings = settings.copy(srDeleteRepeatMs = it); settings.save(context)
                }
                // 选词记忆（自学习）默认开：选过的字词下次同拼音排前面（Rime 用户词典调频）。
                // 它就是「智能联想 › 无痕 › 锁定词序」的反面，同一个开关两处显示；无痕开着时仍不学习。
                var selfLearning by remember { mutableStateOf(!SettingsPreferences.isLockWordOrder(context)) }
                Row(Modifier.settingsSearchAnchor("选词记忆", bleed = 16.dp, bleedVertical = 6.dp)
                    .fillMaxWidth()
                    .toggleable(value = selfLearning, role = Role.Switch) {
                        selfLearning = it
                        SettingsPreferences.setLockWordOrder(context, !it)
                    }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("选词记忆（自学习）", style = MaterialTheme.typography.titleSmall)
                        Text("选过的字词下次同拼音排前面；无痕模式开着时不学习", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = selfLearning, onCheckedChange = null)
                }

                // 自学习词库导出/导入：一行一个词的文本文件，用久了可以给别人用，别人导入同样生效。
                var lexiconStatus by remember { mutableStateOf("") }
                // 第二十一版：导入替换可选（默认替换，干净词库导入不再被旧污染合并回来）、
                // 删除自学习词库、新建空词库重新学习。没词库时不显示删除（没可删对象）。
                var lexiconReplace by remember { mutableStateOf(true) }
                var lexiconConfirmDelete by remember { mutableStateOf(false) }
                // 第三十版四字门槛：存量不足四字的对与词隔离（不应用、不作热词、不导出），
                // 数量单独记，置顶提示并可一键删除；总条数含隔离项，免得只剩隔离项时没删除入口。
                var lexiconIsolated by remember { mutableStateOf(
                    com.kingzcheung.xime.service.VoiceSelfLearn.isolatedCount(context)) }
                var lexiconCount by remember { mutableStateOf(
                    com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context).size +
                    com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context).size +
                    com.kingzcheung.xime.service.VoiceSelfLearn.isolatedCount(context) +
                    com.kingzcheung.xime.service.CandidateLearning.counts(context).size) }
                val lexiconView = LocalView.current
                var lexiconEditText by remember { mutableStateOf<String?>(null) }
                fun announceLexicon(msg: String) { lexiconStatus = msg; lexiconView.announceForAccessibility(msg) }
                fun refreshLexiconCount() {
                    lexiconIsolated = com.kingzcheung.xime.service.VoiceSelfLearn.isolatedCount(context)
                    lexiconCount = com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context).size +
                        com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context).size +
                        lexiconIsolated +
                        com.kingzcheung.xime.service.CandidateLearning.counts(context).size
                }
                val lexiconExport = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/plain")) { uri ->
                    if (uri != null) {
                        val words = com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context)
                        val pairs = com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context)
                        runCatching {
                            context.contentResolver.openOutputStream(uri)?.use {
                                val cand = com.kingzcheung.xime.service.CandidateLearning.exportLines(context)
                                it.write((com.kingzcheung.xime.service.VoiceSelfLearn.exportText(words, pairs) +
                                    cand.joinToString("\n", postfix = if (cand.isEmpty()) "" else "\n"))
                                    .toByteArray(Charsets.UTF_8))
                            }
                        }.onSuccess { lexiconStatus = "自学习词库已导出，共 ${words.size} 个词、${pairs.size} 对错词正词" }
                            .onFailure { lexiconStatus = "导出失败：${it.message}" }
                    }
                }
                val lexiconImport = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        runCatching {
                            val text = context.contentResolver.openInputStream(uri)?.use {
                                it.readBytes().toString(Charsets.UTF_8)
                            }.orEmpty()
                            val words = com.kingzcheung.xime.service.VoiceSelfLearn.parseImport(text)
                            val pairs = com.kingzcheung.xime.service.VoiceSelfLearn.parseImportPairs(text)
                            val cand = com.kingzcheung.xime.service.CandidateLearning.parseImport(text)
                            val importable = words.isNotEmpty() || pairs.isNotEmpty() || cand.isNotEmpty()
                            if (lexiconReplace && importable) {
                                com.kingzcheung.xime.service.VoiceSelfLearn.replaceAll(context, words, pairs)
                                com.kingzcheung.xime.service.CandidateLearning.replaceCounts(context, cand)
                            } else if (importable) {
                                pairs.forEach { com.kingzcheung.xime.service.VoiceSelfLearn.importPair(context, it) }
                                com.kingzcheung.xime.service.CandidateLearning.importCounts(context, cand)
                                com.kingzcheung.xime.service.VoiceSelfLearn.importWords(context, words)
                            }
                            // 文件里只有不足四个字等不符合规则的项时什么都没导入、旧词库没动，
                            // 提示不能说已替换/已合并。
                            words.size to importable
                        }.onSuccess { (count, importable) ->
                            lexiconStatus = if (!importable)
                                "导入文件里没有符合四字以上规则的词条，旧词库未改动"
                            else "自学习词库已导入 $count 个词" +
                                if (lexiconReplace) "，已替换旧词库" else "，已合并到旧词库"
                            refreshLexiconCount()
                        }
                            .onFailure { lexiconStatus = "导入失败：${it.message}" }
                    }
                }
                Column(Modifier.settingsSearchAnchor("自学习词库导出导入", bleed = 16.dp, bleedVertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("自学习词库", style = MaterialTheme.typography.titleSmall)
                    Text("语音改错学到的词都在这里，一行一个词的文本文件，可以导出给别人，别人导入同样能用。$lexiconStatus",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (lexiconIsolated > 0) {
                        Text("有 $lexiconIsolated 条旧记录不符合四字以上自学习规则，已隔离：不再用于语音纠错和热词，也不会导出。可以一键删除。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = {
                            val removed = com.kingzcheung.xime.service.VoiceSelfLearn.deleteIsolated(context)
                            refreshLexiconCount()
                            announceLexicon("已删除 $removed 条隔离的旧记录")
                        }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                            Text("删除隔离的旧记录（$lexiconIsolated 条）") }
                    }
                    Row(Modifier.fillMaxWidth().toggleable(value = lexiconReplace, role = Role.Switch) {
                        lexiconReplace = it
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("导入时替换旧词库", style = MaterialTheme.typography.titleSmall)
                            Text("开着导入干净词库会清掉旧的污染词；关掉是合并", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = lexiconReplace, onCheckedChange = null)
                    }
                    Button(onClick = { lexiconExport.launch("离线输入法-自学习词库.txt") },
                        modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("导出自学习词库") }
                    Button(onClick = { lexiconImport.launch(arrayOf("text/plain", "*/*")) },
                        modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("导入自学习词库") }
                    if (lexiconCount > 0) {
                        Button(onClick = {
                            if (!lexiconConfirmDelete) {
                                lexiconConfirmDelete = true
                                announceLexicon("再点一次确认删除全部自学习词库")
                            } else {
                                com.kingzcheung.xime.service.VoiceSelfLearn.clearAll(context)
                                com.kingzcheung.xime.service.CandidateLearning.clear(context)
                                lexiconConfirmDelete = false
                                announceLexicon("自学习词库已删除")
                                refreshLexiconCount()
                            }
                        }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                            Text(if (lexiconConfirmDelete) "确认删除自学习词库" else "删除自学习词库")
                        }
                    }
                    // 第二十三版编辑现有词库：打开就是全部词条，一行一个，光标挪到错行删掉改掉，保存生效。
                    Button(onClick = {
                        val words = com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context)
                        val pairs = com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context)
                        val cand = com.kingzcheung.xime.service.CandidateLearning.exportLines(context)
                        lexiconEditText = com.kingzcheung.xime.service.VoiceSelfLearn.exportText(words, pairs) +
                            cand.joinToString("\n", postfix = if (cand.isEmpty()) "" else "\n")
                        announceLexicon("已打开自学习词库编辑，语音纠错和候选记录分开列，每行有删除按钮，删完点保存词库")
                    }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("编辑现有词库") }
                    Button(onClick = {
                        // 第二十三版：新建必须有反应——先确认再清、清完朗读；本来就是空的也朗读说明。
                        if (lexiconCount == 0) {
                            announceLexicon("词库已经是空的，之后改错和选词会自动学习")
                        } else if (!lexiconConfirmDelete) {
                            lexiconConfirmDelete = true
                            announceLexicon("新建学习词库会清空现有 $lexiconCount 条，再点一次确认新建")
                        } else {
                            com.kingzcheung.xime.service.VoiceSelfLearn.clearAll(context)
                            com.kingzcheung.xime.service.CandidateLearning.clear(context)
                            lexiconConfirmDelete = false
                            refreshLexiconCount()
                            announceLexicon("已新建空学习词库，之后改错和选词重新学习")
                        }
                    }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("新建学习词库") }
                    lexiconEditText?.let { initial ->
                        // 第二十四版词库编辑分开列：语音纠错（错词→正词、学到的词）与候选记录分两组，
                        // 每行一个删除按钮，读屏逐行滑到就能删，不用在文本框里挪光标找行。
                        var editWords by remember(initial) { mutableStateOf(
                            com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context)) }
                        var editPairs by remember(initial) { mutableStateOf(
                            com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context)) }
                        var editCand by remember(initial) { mutableStateOf(
                            com.kingzcheung.xime.service.CandidateLearning.counts(context).entries
                                .sortedByDescending { it.value }
                                .map { Triple(it.key.first, it.key.second, it.value) }) }
                        AlertDialog(onDismissRequest = { lexiconEditText = null },
                            title = { Text("编辑自学习词库") },
                            text = {
                                LazyColumn(Modifier.fillMaxWidth().height(420.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (lexiconIsolated > 0) item {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("有 $lexiconIsolated 条旧记录不符合四字以上自学习规则，已隔离不再使用，也不会导出。",
                                                style = MaterialTheme.typography.bodySmall)
                                            Button(onClick = {
                                                val removed = com.kingzcheung.xime.service.VoiceSelfLearn
                                                    .deleteIsolated(context)
                                                // 不从文件重读编辑列表：删隔离只删隔离项本身、
                                                // 不联动删四字以上热词，列表里的词不受影响；
                                                // 重读会把用户还没保存的删除改动复活回来。
                                                refreshLexiconCount()
                                                announceLexicon("已删除 $removed 条隔离的旧记录")
                                            }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                                                Text("删除隔离的旧记录（$lexiconIsolated 条）") }
                                        }
                                    }
                                    item { Text("语音纠错：错词→正词（${editPairs.size} 对）",
                                        style = MaterialTheme.typography.titleSmall) }
                                    if (editPairs.isEmpty()) item { Text("没有错词正词对",
                                        style = MaterialTheme.typography.bodySmall) }
                                    items(editPairs) { pair ->
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text("${pair.first}→${pair.second}", Modifier.weight(1f))
                                            Button(onClick = {
                                                editPairs = editPairs - pair
                                                announceLexicon("已删除错词正词对 ${pair.first}到${pair.second}，保存后生效")
                                            }, modifier = Modifier.semantics {
                                                contentDescription = "删除错词正词对 ${pair.first}到${pair.second}" }) {
                                                Text("删除") }
                                        }
                                    }
                                    item { Text("学到的词（${editWords.size} 个）",
                                        style = MaterialTheme.typography.titleSmall) }
                                    if (editWords.isEmpty()) item { Text("没有学到的词",
                                        style = MaterialTheme.typography.bodySmall) }
                                    items(editWords) { word ->
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(word, Modifier.weight(1f))
                                            Button(onClick = {
                                                editWords = editWords - word
                                                announceLexicon("已删除词 $word，保存后生效")
                                            }, modifier = Modifier.semantics {
                                                contentDescription = "删除词 $word" }) { Text("删除") }
                                        }
                                    }
                                    item { Text("候选记录：拼音 词 次数（${editCand.size} 条，只管打字排位）",
                                        style = MaterialTheme.typography.titleSmall) }
                                    if (editCand.isEmpty()) item { Text("没有候选记录",
                                        style = MaterialTheme.typography.bodySmall) }
                                    items(editCand) { cand ->
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text("${cand.first} ${cand.second} ${cand.third}次", Modifier.weight(1f))
                                            Button(onClick = {
                                                editCand = editCand - cand
                                                announceLexicon("已删除候选记录 ${cand.second}，保存后生效")
                                            }, modifier = Modifier.semantics {
                                                contentDescription = "删除候选记录 ${cand.first} ${cand.second}" }) {
                                                Text("删除") }
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                Button(onClick = {
                                    // 删对联动：被删对的正词热词无其他对支撑时一并删；
                                    // 隔离项不在编辑列表里，保存时保留等一键删除，不悄悄清。
                                    val removedPairs = com.kingzcheung.xime.service.VoiceSelfLearn
                                        .pairs(context).filter { it !in editPairs }
                                    val keptWords = com.kingzcheung.xime.service.VoiceSelfLearn
                                        .pruneUnsupportedHotwords(editWords, editPairs, removedPairs)
                                    com.kingzcheung.xime.service.VoiceSelfLearn.replaceAll(
                                        context, keptWords, editPairs, preserveIsolated = true)
                                    com.kingzcheung.xime.service.CandidateLearning.replaceCounts(context, editCand)
                                    lexiconEditText = null
                                    refreshLexiconCount()
                                    announceLexicon("词库已保存，共 ${keptWords.size} 个词、${editPairs.size} 对错词正词、${editCand.size} 条候选记录")
                                }) { Text("保存词库") }
                            },
                            dismissButton = {
                                TextButton(onClick = { lexiconEditText = null }) { Text("取消") }
                            })
                    }
                }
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
        Text(summary, style = MaterialTheme.typography.bodySmall,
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



