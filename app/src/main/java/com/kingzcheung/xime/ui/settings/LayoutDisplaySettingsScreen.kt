package com.kingzcheung.xime.ui.settings

import androidx.compose.material.icons.twotone.Gesture
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.twotone.Dialpad
import androidx.compose.material.icons.twotone.FormatListNumbered
import androidx.compose.material.icons.twotone.FormatBold
import androidx.compose.material.icons.twotone.FormatColorFill
import androidx.compose.material.icons.twotone.AspectRatio
import androidx.compose.material.icons.twotone.DataObject
import androidx.compose.material.icons.twotone.RecordVoiceOver
import androidx.compose.material.icons.twotone.Spellcheck
import androidx.compose.material.icons.twotone.EmojiSymbols
import androidx.compose.material.icons.twotone.EmojiEmotions
import androidx.compose.material.icons.twotone.DashboardCustomize
import androidx.compose.material.icons.twotone.ScreenRotation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.twotone.Send
import androidx.compose.material.icons.twotone.Straighten
import androidx.compose.material.icons.twotone.ViewWeek
import androidx.compose.material.icons.twotone.Reorder
import androidx.compose.material.icons.twotone.VerticalAlignBottom
import androidx.compose.material.icons.twotone.Keyboard
import androidx.compose.material.icons.twotone.Lightbulb
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.SettingsPreferences

/** 「键盘布局」里各布局一行的图标：26 键用键盘，九键与 14 键用拨号盘，滑行输入用手势。 */
private val LayoutInputCategory.icon: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        LayoutInputCategory.Qwerty -> Icons.TwoTone.Keyboard
        LayoutInputCategory.Nine -> Icons.TwoTone.Dialpad
        LayoutInputCategory.Glide -> Icons.TwoTone.Gesture
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayoutDisplaySettingsContent(
    onBack: () -> Unit,
    onOpenLayout: (String) -> Unit = {},
    /** 首页或设置搜索直接打开某个子页；返回回到进来的地方。 */
    initialPage: String? = null,
) {
    // One index page; each group opens as its own sub-page. Settings themselves are unchanged.
    var openPage by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(initialPage?.takeIf { p -> LayoutDisplayPages.any { it.first == p } })
    }
    // 首页直接进入的子页（候选词、按键与手势）返回首页，不经过「键盘布局」。
    val direct = initialPage != null
    SettingsSubPages(openPage, onBack = { if (direct) onBack() else openPage = null }, handleBack = !direct) { page ->
        LayoutDisplayPage(page, onBack, onOpenLayout, openPage = { openPage = it },
            closePage = { if (direct) onBack() else openPage = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LayoutDisplayPage(
    page: String?,
    onBack: () -> Unit,
    onOpenLayout: (String) -> Unit,
    openPage: (String) -> Unit,
    closePage: () -> Unit,
) {
    val context = LocalContext.current
    val pageTitle = LayoutDisplayPages.firstOrNull { it.first == page }?.second
    // 读屏版：候选左右滑与右键用法已删，右键固定默认（见 SettingsPreferences.candidateRightKey）。

    KeyboardSettingsScaffold(pageTitle ?: "键盘布局", { if (page != null) closePage() else onBack() },
        preview = true, example = if (page == "candidates") com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Example.Candidates
            else com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Example.Keyboard) { modifier ->
        val listState = rememberSettingsSearchListState()
        LazyColumn(
            state = listState,
            modifier = modifier.settingsGutterScroll(listState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = keyboardPreviewContentPadding()
        ) {
            if (page == null) item {
                SettingsSection(title = "各布局", content = {
                    val japanese = com.kingzcheung.xime.settings.LanguagePreferences.japaneseOn(context)
                    // 读屏版只留 26 键，九键与滑行入口删（路由保留）
                    listOf(LayoutInputCategory.Qwerty).forEachIndexed { index, category ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingsItem(category.icon, category.title, category.description(japanese),
                            onClick = { onOpenLayout(category.route) }, showArrow = true)
                    }
                })
            }
            if (page == "bottom_gap") item {
                FixedBottomCalibrationSettings()
            }
            if (page == null) item {
                SettingsSection(title = "布局与符号", content = {
                    var punctuationCandidate by remember {
                        mutableStateOf(SettingsPreferences.isPunctuationCommitsCandidateEnabled(context))
                    }
                    SettingsToggleItem(Icons.TwoTone.Spellcheck, "标点上屏首选",
                        "打字时点标点，先上屏首选再接标点",
                        checked = punctuationCandidate, onCheckedChange = {
                            punctuationCandidate = it; SettingsPreferences.setPunctuationCommitsCandidateEnabled(context, it)
                        })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var pairedSymbols by remember { mutableStateOf(SettingsPreferences.isPairedSymbolsEnabled(context)) }
                    SettingsToggleItem(Icons.TwoTone.DataObject, "输入成对符号",
                        "输入左括号、左引号时自动补上右半边",
                        checked = pairedSymbols, onCheckedChange = {
                            pairedSymbols = it; SettingsPreferences.setPairedSymbolsEnabled(context, it)
                        })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var digitSmartPunctuation by remember { mutableStateOf(SettingsPreferences.isDigitSmartPunctuationEnabled(context)) }
                    SettingsToggleItem(Icons.TwoTone.Dialpad, "数字后标点自动半角",
                        "数字后输入「。」「，」「：」（日语「、」）先上半角，后续非数字再转全角；关闭则原样上屏，退格一次可转半角",
                        checked = digitSmartPunctuation, onCheckedChange = {
                            digitSmartPunctuation = it; SettingsPreferences.setDigitSmartPunctuationEnabled(context, it)
                        })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var enterSends by remember { mutableStateOf(SettingsPreferences.isEnterSendsEnabled(context)) }
                    SettingsToggleItem(Icons.AutoMirrored.TwoTone.Send, "回车发送",
                        if (enterSends) "应用支持时点按发送，长按换行" else "回车换行，!@# + 回车发送",
                        checked = enterSends, onCheckedChange = {
                            enterSends = it; SettingsPreferences.setEnterSendsEnabled(context, it)
                        })
                })
            }
            if (page == null) item {
                // 读屏版：分体、右半 G 键、填满留空、合并键均匀、注音排列全删（视觉/已封死布局）；
                // 只留加宽按键（键更宽、摸键更稳）。分体旧值在读取处强制关。
                SettingsSection(title = "键宽", content = {
                    val wideKeys = com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences().wideKeys
                    SettingsToggleItem(Icons.TwoTone.Straighten, "加宽按键",
                        "缩小边距和键缝，按键更宽",
                        checked = wideKeys, onCheckedChange = { SettingsPreferences.setWideKeysEnabled(context, it) })
                })
            }
            if (page == null) item {
                SettingsSection(title = "尺寸与位置", content = {
                    SettingsItem(Icons.TwoTone.AspectRatio, keyboardPanelTitle(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.RESIZE),
                        "高度、宽度、悬浮、透明度",
                        onClick = { onOpenLayout(SettingsRoutes.KeyboardResize) }, showArrow = true)
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsItem(Icons.TwoTone.VerticalAlignBottom, "底部留白校准", "调整键盘底排的高度",
                        onClick = { openPage("bottom_gap") }, showArrow = true)
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsItem(Icons.TwoTone.Reorder, keyboardPanelTitle(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.ARRANGE),
                        "工具栏放哪些按钮、怎么排，最多 6 个",
                        onClick = { onOpenLayout(SettingsRoutes.ToolbarArrange) }, showArrow = true)
                })
            }
            if (page == null) item {
                SettingsSection(title = "数字键盘", content = {
                    var autoNumberKeyboard by remember {
                        mutableStateOf(SettingsPreferences.isAutoNumberKeyboardEnabled(context))
                    }
                    Row(
                        modifier = Modifier.settingsSearchAnchor("数字框自动数字键盘")
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "数字框自动数字键盘",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "在号码、验证码等输入框里自动打开数字键盘",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoNumberKeyboard,
                            onCheckedChange = { newValue ->
                                autoNumberKeyboard = newValue
                                SettingsPreferences.setAutoNumberKeyboardEnabled(context, newValue)
                            }
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    // 群友 12-13：关键盘时在数字键，下次打开也在数字键。默认关（#334 要的是收起就回字母页）。
                    // 按应用记；数字框、密码框、网址邮箱框照输入框（KeyboardPageMemory）。所有布局都开（LayoutFeature.KEYBOARD_PAGE_MEMORY）。
                    var keyboardPageMemory by remember {
                        mutableStateOf(SettingsPreferences.isKeyboardPageMemoryEnabled(context))
                    }
                    Row(
                        modifier = Modifier.settingsSearchAnchor("记住上次停在的数字/符号页")
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "记住上次停在的数字/符号页",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "收起键盘时停在数字键盘或符号页，下次在同一个应用里打开还在这页；数字框、密码框照输入框的要求",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = keyboardPageMemory,
                            onCheckedChange = { newValue ->
                                keyboardPageMemory = newValue
                                SettingsPreferences.setKeyboardPageMemoryEnabled(context, newValue)
                            }
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    // 数字位置（11-22 群里有人要，默认 1 2 3 在上不变）：两张小键盘图点选，见 NumberPadOrderChoice.kt。
                    NumberPadOrderChoice()
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    // 打数字出短语（别人请求；11-24 起默认开）：见 service/DigitPhrases.kt。
                    var digitPhrases by remember { mutableStateOf(com.kingzcheung.xime.service.DigitPhrases.isEnabled(context)) }
                    SettingsToggleItem(Icons.TwoTone.Dialpad, "数字出短语",
                        "打数字时，候选里给出编码相符的「我的短语」",
                        checked = digitPhrases, onCheckedChange = {
                            digitPhrases = it
                            com.kingzcheung.xime.service.DigitPhrases.setEnabled(context, it)
                        },
                        costItem = com.kingzcheung.xime.settings.PerformanceCosts.Item.DIGIT_PHRASES)
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    // 英文出短语（别人请求 #269，11-29 起默认开）：见 service/EnglishPhrases.kt。
                    var englishPhrases by remember { mutableStateOf(com.kingzcheung.xime.service.EnglishPhrases.isEnabled(context)) }
                    SettingsToggleItem(Icons.TwoTone.Dialpad, "英文出短语",
                        "英文打出短语编码时，候选里给出「我的短语」",
                        checked = englishPhrases, onCheckedChange = {
                            englishPhrases = it
                            com.kingzcheung.xime.service.EnglishPhrases.setEnabled(context, it)
                        })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    // 联想常用数字（用户 11-04 要求，默认开）：见 service/NumberHistory.kt。关掉即清空记下的数字。
                    var numberHistory by remember { mutableStateOf(com.kingzcheung.xime.service.NumberHistory.isEnabled(context)) }
                    SettingsToggleItem(Icons.TwoTone.Dialpad, "联想常用数字",
                        "打过的常用长数字，打开头时直接给出",
                        checked = numberHistory, onCheckedChange = {
                            numberHistory = it
                            com.kingzcheung.xime.service.NumberHistory.setEnabled(context, it)
                        })
                })
            }
            // 读屏版：拼音显示整组删（编码位置/气泡/声调/纠错标记都是视觉显示，候选组词解释不受影响）。
            if (page == "candidates") item {
                // 读屏版：候选字大小、突出显示、间距加宽删（视觉）；只留每页候选词数（展开翻屏用）。
                SettingsSection(title = "候选", content = {
                    // 读屏版：滑杆改四档单选，展开候选每页放多少个，翻屏次数跟着变。
                    var pageSize by remember {
                        mutableIntStateOf(SettingsPreferences.getPageSize(context).takeIf { it in listOf(20, 30, 40, 50) } ?: 20)
                    }
                    Column(Modifier.settingsSearchAnchor("每页候选词数").padding(16.dp)) {
                        Text("每页候选词数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text("展开候选时每页放多少个，下次打字时生效",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(8.dp))
                        listOf(20, 30, 40, 50).forEach { count ->
                            Row(Modifier.fillMaxWidth()
                                .toggleable(value = pageSize == count, role = Role.RadioButton) {
                                    pageSize = count
                                    SettingsPreferences.setPageSize(context, count)
                                }
                                .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = pageSize == count, onClick = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("每页 $count 个")
                            }
                        }
                    }
                })
            }
            // 读屏版：候选栏用法三选一、左右滑展开及距离、拖选长句全删（滑动/拖动手势，左右滑早已强制关）；
            // 只留左边取消键与关联想叉号两个开关。右键固定展开/收起，旧值在读取处强制默认。
            if (page == "candidates") item {
                SettingsSection(title = "候选栏按钮", content = {
                    var showCandidateCancel by remember {
                        mutableStateOf(SettingsPreferences.shouldShowCandidateCancelButton(context))
                    }
                    var associationCancelCross by remember {
                        mutableStateOf(SettingsPreferences.isAssociationCancelCross(context))
                    }
                    CandidateSwitchRow("显示 ‹ 取消键", "", showCandidateCancel, {
                        showCandidateCancel = it
                        SettingsPreferences.setShowCandidateCancelButton(context, it)
                    }, tag = "candidate-cancel-setting")
                    CandidateSwitchRow("关联想用 ⊗", "联想时在候选栏左侧显示 ⊗，点击可关闭联想。隐藏取消键时仍显示此按钮。", associationCancelCross, {
                        associationCancelCross = it
                        SettingsPreferences.setAssociationCancelCross(context, it)
                    }, tag = "association-cancel-cross-setting")
                    Spacer(Modifier.height(4.dp))
                })
            }
            // 读屏版：候选注释整组删（拼音/释义/辅助码注释与手写五笔编码都是视觉标注）；旧值强制隐藏，不再触发释义词典下载。
            // 第二十七版：「按键与手势」只剩读屏打字一组。删除键、光标与空格（长按空格三选一、上滑取消、
            // 左右滑/底部留白移光标）、时长与距离（光标灵敏度等滑杆）、按键技巧教程整组删；
            // 长按空格固定按住说话、滑动手势强制关，旧值在偏好读取处强制（KeyboardInputPreferences.read）。
            if (page == "gestures") item { InputExperienceSettings(setOf(InputExperiencePart.SCREEN_READER), "读屏打字") }
        }
    }
}

/** 普通 Activity 中的校准入口，底边手势被系统拦走时仍可点按。 */
@Composable
private fun FixedBottomCalibrationSettings() {
    val context = LocalContext.current
    var bottomPosition by remember(context) { mutableStateOf(SettingsPreferences.keyboardBottomPosition(context)) }
    var adjustment by remember(context) { mutableIntStateOf(SettingsPreferences.getKeyboardBottomAdjustmentDp(context)) }
    var diagnostic by remember(context) { mutableStateOf(SettingsPreferences.getKeyboardBottomDiagnostic(context)) }
    DisposableEffect(context) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SettingsPreferences.KEY_KEYBOARD_BOTTOM_POSITION || key == SettingsPreferences.KEY_KEYBOARD_BOTTOM_DIAGNOSTIC ||
                SettingsPreferences.isBottomCalibrationKey(key)) {
                bottomPosition = SettingsPreferences.keyboardBottomPosition(context)
                adjustment = SettingsPreferences.getKeyboardBottomAdjustmentDp(context)
                diagnostic = SettingsPreferences.getKeyboardBottomDiagnostic(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // 三档都从所选位置往下调（键盘那边到 0 为止）、往上抬，只存一套（11-19：原来跟着隐藏的贴底开关换存储，切档时数值会变）。
    val lowest = -80
    val value = adjustment.coerceAtLeast(lowest)
    val reference = "「${bottomPosition.label}」的位置"
    val position = when {
        value == 0 -> "底部留白 0 dp"
        value > 0 -> "从${reference}抬高 ${value} dp"
        else -> "从${reference}调低 ${-value} dp"
    }
    SettingsSection("固定键盘") {
        // 「底部位置」三选一（11-08）：原「手势导航时键盘贴底」开关并进来，下面的留白在所选位置上微调。
        Column(Modifier.fillMaxWidth().settingsSearchAnchor("底部位置", bleed = 16.dp, bleedVertical = 6.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("底部位置", style = MaterialTheme.typography.titleSmall)
            SettingsPreferences.KeyboardBottomPosition.entries.forEach { option ->
                Row(Modifier.fillMaxWidth().clickable { SettingsPreferences.setKeyboardBottomPosition(context, option) }
                    .testTag("bottom-position:${option.name}").padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = bottomPosition == option, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                        Text(option.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(position, style = MaterialTheme.typography.titleSmall)
            Text("只调整键盘留白，系统导航按钮由手机设置控制",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { SettingsPreferences.setKeyboardBottomAdjustmentDp(context, (value - 2).coerceAtLeast(lowest)) },
                    enabled = value > lowest) { Text("调低") }
                OutlinedButton(onClick = { SettingsPreferences.setKeyboardBottomAdjustmentDp(context, (value + 2).coerceAtMost(80)) },
                    enabled = value < 80) { Text("抬高") }
            }
            TextButton(onClick = { SettingsPreferences.resetKeyboardBottomCalibration(context) },
                modifier = Modifier.testTag("bottom-calibration-reset"),
                enabled = bottomPosition != SettingsPreferences.KeyboardBottomPosition.AUTO || adjustment != 0) { Text("恢复默认") }
        }
        // 底部诊断（11-19）：反馈「被挡住」「底下有缝」时把这一行一起发来，就知道是哪种手机、系统报了什么、按哪一步判断的。
        diagnostic?.let { line ->
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            Column(Modifier.fillMaxWidth().settingsSearchAnchor("底部诊断").padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("底部诊断", style = MaterialTheme.typography.titleSmall)
                Text("底部被挡住或有缝时，复制这一行发给作者",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("bottom-diagnostic"))
                }
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                OutlinedButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(line)) }) { Text("复制") }
            }
        }
    }
}

/** 「键盘布局」之外直接从首页进入的两页：route, title, one-line description. */
internal val LayoutDisplayPages = listOf(
    Triple("bottom_gap", "底部留白校准", "调整键盘底排的高度"),
    Triple("candidates", "候选词", "每页候选词数、候选栏按钮"),
    Triple("gestures", "按键与手势", "读屏打字、按住空格说话时长、停留与连删速度"),
)

/** 按键显示：字号、键帽大小写、角标与双拼键位提示、点按气泡、顶部样式和底部圆角；放在「主题与外观」。 */
@Composable
internal fun KeyboardAppearanceSettings() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        InputExperienceSettings(setOf(InputExperiencePart.KEY_TEXT), "键盘上显示的字")
                SettingsSection(title = "角标与气泡", content = {
                    // 11-01：去掉和「双拼键位提示」的互锁和「和角标一起显示」开关；都开着时键面自动分层（KeyButton 的 dpWithCorners）。
                    val keyPrefs = com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences()
                    // 上下角标的显示、不透明度 12-04 放进了「自定义按键 › 键上显示」；12-14 放回这里（不改键的人也找得到）。
                    // 和「自定义按键 › 键上显示」是同一个组件、同一份设置。
                    CornerHintVisibilitySettings(Modifier.padding(16.dp))
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                    CornerHintOpacitySetting(Modifier.padding(16.dp))
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                    // 双拼键位提示（11-01 从「双拼方案」页搬来，存的值不变）：和角标同在键面上，放一起。
                    Row(
                        modifier = Modifier.settingsSearchAnchor("双拼键位提示")
                            .fillMaxWidth()
                            .testTag("double-pinyin-key-hints")
                            .toggleable(value = keyPrefs.doublePinyinKeyHints, role = Role.Switch) {
                                keyPrefs.copy(doublePinyinKeyHints = it).save(context)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "双拼键位提示",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "用双拼时，按键上显示声母和韵母",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            PerformanceCostNote(com.kingzcheung.xime.settings.PerformanceCosts.Item.DOUBLE_PINYIN_KEY_HINTS)
                        }
                        Switch(checked = keyPrefs.doublePinyinKeyHints, onCheckedChange = null)
                    }
                    // 图例：上面的角标显示、不透明度和双拼键位提示开关一起实时变化。
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                        KeyFaceHintsLegend(keyPrefs.swipeUpHints, keyPrefs.swipeDownHints, keyPrefs.doublePinyinKeyHints,
                            keyPrefs.cornerHintOpacity)
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                    // 功能键不显示提示字（GitHub #11 #60，别人的需求，默认关）：空格的方案名、删除键的「清空」、重输键的「重输」。
                    Row(
                        modifier = Modifier.settingsSearchAnchor("功能键不显示提示字")
                            .fillMaxWidth()
                            .testTag("hide-function-key-hints")
                            .toggleable(value = keyPrefs.hideFunctionKeyHints, role = Role.Switch) {
                                keyPrefs.copy(hideFunctionKeyHints = it).save(context)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "功能键不显示提示字",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "删除、重输键和按住空格移光标时不写提示字",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            PerformanceCostNote(com.kingzcheung.xime.settings.PerformanceCosts.Item.HIDE_FUNCTION_KEY_HINTS)
                        }
                        Switch(checked = keyPrefs.hideFunctionKeyHints, onCheckedChange = null)
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                    // 空格上的布局名换布局后淡出（他 12-13，群友嫌「中文26键」几个字多余，默认开）：
                    // 换布局时还看得到是哪个布局，1 秒多后淡成空格图标。所有布局的空格都是同一个键（LayoutFeature.SPACE_NAME_FADE）。
                    Row(
                        modifier = Modifier.settingsSearchAnchor("空格上的布局名换布局后淡出")
                            .fillMaxWidth()
                            .testTag("space-name-fade")
                            .toggleable(value = keyPrefs.spaceNameFade, role = Role.Switch) {
                                keyPrefs.copy(spaceNameFade = it).save(context)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "空格上的布局名换布局后淡出",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "换布局时空格写出「中文26键」等，1 秒多后淡成空格图标；关掉一直显示",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = keyPrefs.spaceNameFade, onCheckedChange = null)
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                    val showPressBubble = keyPrefs.showPressBubble
                    Row(
                        modifier = Modifier.settingsSearchAnchor("点按弹出气泡")
                            .fillMaxWidth()
                            .toggleable(value = showPressBubble, role = Role.Switch) {
                                SettingsPreferences.setShowPressBubble(context, it)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "点按弹出气泡",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "按下时在键上方显示放大的字",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            PerformanceCostNote(com.kingzcheung.xime.settings.PerformanceCosts.Item.PRESS_BUBBLE)
                        }
                        Switch(checked = showPressBubble, onCheckedChange = null)
                    }
                })
                SettingsSection(title = "键盘顶部样式", content = {
                    // 11-01：主题页「柔化顶部边缘」并进来成三选一；存的还是「顶部圆角」「柔化顶部边缘」两个值，见 KeyboardTopStyle。
                    val roundedTop = com.kingzcheung.xime.ui.keyboard.rememberRoundedKeyboardTop()
                    val softTopEdge = com.kingzcheung.xime.ui.keyboard.rememberGlassSoftTopEdge()
                    val glassOn = com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences().frostedGlass.enabled
                    val topStyle = com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.of(roundedTop, softTopEdge, glassOn)
                    Column(Modifier.settingsSearchAnchor("键盘顶部样式").fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().choiceCardRowHeight(110.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.entries.forEach { style ->
                                val enabled = style != com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.SOFT || glassOn
                                IllustratedChoiceCard(style.label, topStyle == style, enabled = enabled,
                                    onClick = {
                                        SettingsPreferences.setRoundedKeyboardTop(context, style.roundedTop)
                                        SettingsPreferences.setGlassSoftTopEdge(context, style.softTopEdge)
                                    },
                                    modifier = Modifier.weight(1f), tag = "keyboard-top-style:${style.name}") {
                                    KeyboardTopStyleIllustration(style)
                                }
                            }
                        }
                        Text(when (topStyle) {
                            com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.ROUNDED -> "固定键盘顶部两角是圆角。"
                            com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.SQUARE -> "固定键盘顶部是直角。"
                            com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.SOFT -> "固定键盘上沿渐变过渡。"
                        } + "悬浮键盘不受影响。", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!glassOn) SettingsNote("「柔化」要先打开「材质效果 › 玻璃效果」", jumps = listOf("材质效果 › 玻璃效果"))
                    }
                })
                SettingsSection(title = "键盘底部样式", content = {
                    var rounded by remember { mutableStateOf(SettingsPreferences.roundedKeyboardBottom(context)) }
                    Row(
                        Modifier.settingsSearchAnchor("键盘底部圆角").fillMaxWidth().testTag("rounded-keyboard-bottom-setting")
                            .toggleable(value = rounded, role = Role.Switch, onValueChange = {
                                rounded = it
                                SettingsPreferences.setRoundedKeyboardBottom(context, it)
                            }).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("键盘底部圆角", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (rounded) "底部圆角，系统按钮下保留底色"
                                else "底部直角，导航栏跟键盘同色",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = rounded, onCheckedChange = null)
                    }
                })
    }
}

/** 手写：停顿识别、公式标记；放在「语音与手写」。 */
@Composable
internal fun HandwritingSettings() {
    InputExperienceSettings(setOf(InputExperiencePart.HANDWRITING), "手写")
}

/**
 * 「候选栏按钮」下面三个开关的一行，照效果图：没有图标，名字和说明里的 ‹ ⊗ 画成候选栏上的图标。
 * 被锁住（[lockMessage]）时开关拨不动，说明下面写原因，「」里点一下跳过去。
 */
@Composable
private fun CandidateSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String? = null,
    lockMessage: String? = null,
) {
    val locked = lockMessage != null
    Row(
        Modifier.settingsSearchAnchor(title).fillMaxWidth()
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .then(if (locked) Modifier else Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            GlyphText(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium)
            if (subtitle.isNotEmpty()) GlyphText(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            if (lockMessage != null) SettingsLockNote(lockMessage)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = !locked, colors = settingsSwitchColors())
    }
}

/** 候选栏三种用法的卡片名（11-24 他定默认、经典；11-25 他嫌「收键盘」蠢，改「右侧收起」）。 */
internal fun candidateRightKeyName(mode: com.kingzcheung.xime.settings.CandidateRightKey): String = when (mode) {
    com.kingzcheung.xime.settings.CandidateRightKey.EXPAND -> "默认"
    com.kingzcheung.xime.settings.CandidateRightKey.HIDE -> "右侧收起"
    com.kingzcheung.xime.settings.CandidateRightKey.CLOSE -> "经典"
}

@Composable
internal fun CandidateWeightSetting() {
    val context = LocalContext.current
    SettingsToggleItem(Icons.TwoTone.FormatBold, "突出显示选中词",
        "关闭后只用底色标出选中词",
        checked = com.kingzcheung.xime.ui.theme.LocalSelectedCandidateWeight.current == FontWeight.Medium,
        onCheckedChange = { SettingsPreferences.setEmphasizeSelectedCandidate(context, it) })
}
