package com.kingzcheung.xime.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import com.kingzcheung.xime.ui.keyboard.normalizeCursorHoldSeconds
import com.kingzcheung.xime.ui.keyboard.normalizeLanguageMenuHoldSeconds
import com.kingzcheung.xime.ui.keyboard.normalizeSymbolKeyHoldSeconds
import com.kingzcheung.xime.ui.keyboard.normalizeSymbolLongPressSeconds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ui.keyboard.SpaceHoldAction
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
import com.kingzcheung.xime.ui.keyboard.CursorGestureMode
import com.kingzcheung.xime.ui.keyboard.cursorDistanceMillimeters
import com.kingzcheung.xime.ui.keyboard.normalizeCursorSwipeLines
import com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.InputGestureLock
import com.kingzcheung.xime.ui.keyboard.InputGestureLocks
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.keyboardHandwritingActive
import com.kingzcheung.xime.settings.SettingsPreferences

// Groups of [InputExperienceSettings]; the 布局与显示 sub-pages each show some of them.
/**
 * [SYMBOLS]：角标怎么输入（上下滑输入符号、三选一、长按时长、反转方向）；[CORNER_HINTS]：键上画不画上下角标。
 * 12-04 两样都放进「自定义按键」页（用户：自定义按键相关的设置都放到一起），分成「怎么输入」「键上显示」两组。
 * 12-14 用户：只想换触发方式、不改键的人在「自定义按键」里找不到 → 原来的「按键与手势 › 角标与长按」放回 [SYMBOLS]，
 * 「主题与外观 › 角标与气泡」放回显示和不透明度。两处是同一个组件、读写同一份 KeyboardInputPreferences，不另存。
 */
internal enum class InputExperiencePart { SYMBOLS, CORNER_HINTS, DELETE, FLICK_DISC, KANA, CURSOR, EDGE, TIMING, HANDWRITING, KEY_TEXT, SCREEN_READER }

/** 「时长与距离」里的几项（设置搜索点中其中一项时自动展开，见 [InputExperienceSettings] 的 collapsedSummary）。 */
internal val TIMING_SEARCH_KEYS = setOf("长按空格多久开始", "从中间滑到边缘走几行", "光标每移动一字所需距离",
    "长按语言键", "符号键变 Ctrl 的时长", "时长与距离")

@Composable
internal fun InputExperienceSettings(
    parts: Set<InputExperiencePart> = InputExperiencePart.entries.toSet(),
    title: String = "共通输入",
    /** 默认收起，点标题行展开（用户 10-31：「按键与手势」的时长、距离滑条收起来）；设置搜索点中里面的项时自动展开。 */
    collapsedSummary: String? = null,
    /** 角标三选一卡片里画哪个键和它的两个角标；自定义按键页传这一套里 A 键的真实符号，和上面的键盘图对得上。 */
    cornerSample: Triple<String, String, String>? = null,
    /** 组尾附加的一行（在内容的 16dp 边距外，整行可点），比如指去别的页。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val saved = rememberKeyboardInputPreferences()
    var settings by remember(saved) { mutableStateOf(saved) }
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(collapsedSummary == null) }
    val searchRequest = SettingsSearchFocus.request
    LaunchedEffect(searchRequest) {
        if (searchRequest != null && searchRequest.keys.any { it in TIMING_SEARCH_KEYS } &&
            InputExperiencePart.TIMING in parts) expanded = true
    }
    SettingsSection(title = title, content = {
        if (collapsedSummary != null) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(16.dp)
                .testTag("settings-fold:$title"), verticalAlignment = Alignment.CenterVertically) {
                Text(if (expanded) "收起" else collapsedSummary, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(if (expanded) androidx.compose.material.icons.Icons.Default.ExpandLess
                    else androidx.compose.material.icons.Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "收起$title" else "展开$title")
            }
        }
        if (expanded) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            if (InputExperiencePart.DELETE in parts) {
            // 删除键的几种行为放一组（11-01，B站评论找「删除跳过候选」找不到）：原来分在「角标与长按」和「智能联想」两页。
            val clearSwipe = if (settings.deleteSwipeReversed) "上滑" else "下滑"
            val undoSwipe = if (settings.deleteSwipeReversed) "下滑" else "上滑"
            divider()
            Row(Modifier.settingsSearchAnchor("左右滑动删除", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("左右滑动删除", style = MaterialTheme.typography.titleSmall)
                    Text("按住删除键左右滑动，连续删除光标前后的字",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.swipeDistanceDelete, colors = settingsSwitchColors(),
                    modifier = Modifier.testTag("swipe-distance-delete"), onCheckedChange = {
                        settings = settings.copy(swipeDistanceDelete = it); settings.save(context)
                    })
            }
            divider()
            // 长按删除速度（11-03 别人提的需求）：连删间隔和振动间隔一起换档，默认标准即原来的手感。
            Column(Modifier.settingsSearchAnchor("长按删除速度", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("长按删除速度：${settings.deleteRepeatSpeed.label}")
                Slider(value = settings.deleteRepeatSpeed.ordinal.toFloat(), modifier = Modifier.testTag("delete-repeat-speed"),
                    onValueChange = { settings = settings.copy(deleteRepeatSpeed =
                        com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.fromIndex(kotlin.math.round(it).toInt())) },
                    onValueChangeFinished = { settings.save(context) },
                    valueRange = 0f..com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.entries.lastIndex.toFloat(),
                    steps = com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.entries.size - 2)
                Text("按住删除键时连续删除的快慢", style = MaterialTheme.typography.bodySmall)
            }
            divider()
            // 删除键单独反向（11-05 别人的评论）：12-18 起删除键的方向只看它，不跟角标滑动方向走；默认关是下滑清空、上滑撤回。
            Row(Modifier.settingsSearchAnchor("删除键单独反向", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("删除键单独反向", style = MaterialTheme.typography.titleSmall)
                    Text("开：上滑清空、下滑撤回；关：下滑清空、上滑撤回。和角标方向无关", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.reverseDeleteSwipe, colors = settingsSwitchColors(),
                    modifier = Modifier.testTag("reverse-delete-swipe"), onCheckedChange = {
                        settings = settings.copy(reverseDeleteSwipe = it); settings.save(context)
                    })
            }
            divider()
            // 清空滑动距离（11-05 别人的评论：键盘矮时滑到屏幕边也不够 80dp）：只给 70%–120% 微调，默认 100% 不变。
            Column(Modifier.settingsSearchAnchor("清空滑动距离", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val percent = com.kingzcheung.xime.ui.keyboard.normalizeClearSwipePercent(settings.clearSwipePercent).toInt()
                Text("清空滑动距离：${if (percent == 100) "标准" else "$percent%"}")
                Slider(value = percent.toFloat(), modifier = Modifier.testTag("clear-swipe-percent"),
                    onValueChange = { settings = settings.copy(clearSwipePercent =
                        com.kingzcheung.xime.ui.keyboard.normalizeClearSwipePercent(it)) },
                    onValueChangeFinished = { settings.save(context) }, valueRange = 70f..120f, steps = 4)
                Text("删除键滑动清空要滑多远", style = MaterialTheme.typography.bodySmall)
            }
            divider()
            Column(Modifier.settingsSearchAnchor("打字中清空整个输入框", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("打字中清空整个输入框", style = MaterialTheme.typography.titleSmall)
                        Text("打字时滑动清空，输入框里的字也清掉",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = settings.clearAllWhileComposing, colors = settingsSwitchColors(),
                        modifier = Modifier.testTag("clear-all-while-composing"), onCheckedChange = {
                            settings = settings.copy(clearAllWhileComposing = it); settings.save(context)
                        })
                }
                ClearWhileComposingLegend(settings.clearAllWhileComposing, settings.deleteSwipeReversed)
            }
            divider()
            Column(Modifier.settingsSearchAnchor("只清空光标前的内容", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("只清空光标前的内容", style = MaterialTheme.typography.titleSmall)
                        Text("清空时保留光标后面的字", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = settings.clearBeforeCursorOnly, colors = settingsSwitchColors(),
                        modifier = Modifier.testTag("clear-before-cursor-only"), onCheckedChange = {
                            settings = settings.copy(clearBeforeCursorOnly = it); settings.save(context)
                        })
                }
                ClearBeforeCursorLegend(settings.clearBeforeCursorOnly, settings.deleteSwipeReversed)
            }
            // 下面两项存在 SettingsPreferences（原在「智能联想 › 联想行为」），值不变，只是换了地方。
            // 原「滑动清空时跳过联想」（11-08 用户删掉）并进「退格直接删字」：一个开关同时管退格和滑动清空，旧值由 SettingsPreferences 迁过来。
            var deleteSkipsAssociation by remember { mutableStateOf(SettingsPreferences.isDeleteSkipsAssociation(context)) }
            var deleteRecovery by remember { mutableStateOf(SettingsPreferences.isDeleteRecovery(context)) }
            val predictionOn = remember { SettingsPreferences.isSmartPredictionEnabled(context) }
            divider()
            Column(Modifier.settingsSearchAnchor("退格直接删字", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("退格直接删字", style = MaterialTheme.typography.titleSmall)
                        Text("有联想词时，退格直接删字",
                            style = MaterialTheme.typography.bodySmall)
                        if (!predictionOn) Text("「智能联想」关着，这项不起作用。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = deleteSkipsAssociation, colors = settingsSwitchColors(),
                        modifier = Modifier.testTag("delete-skips-association"), onCheckedChange = {
                            deleteSkipsAssociation = it; SettingsPreferences.setDeleteSkipsAssociation(context, it)
                        })
                }
                DeleteSkipsAssociationLegend(deleteSkipsAssociation)
            }
            divider()
            Column(Modifier.settingsSearchAnchor("删字后给同音字", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("删字后给同音字", style = MaterialTheme.typography.titleSmall)
                        Text("单删汉字时短暂显示其他同音字，连删不显示",
                            style = MaterialTheme.typography.bodySmall)
                        PerformanceCostNote(com.kingzcheung.xime.settings.PerformanceCosts.Item.DELETE_RECOVERY)
                    }
                    Switch(checked = deleteRecovery, colors = settingsSwitchColors(),
                        modifier = Modifier.testTag("delete-recovery"), onCheckedChange = {
                            deleteRecovery = it; SettingsPreferences.setDeleteRecovery(context, it)
                        })
                }
                DeleteRecoveryLegend(deleteRecovery)
            }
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
            if (InputExperiencePart.CURSOR in parts) {
            divider()
            // 原「滑动移动光标」（长按空格／键盘滑动／关闭）和「长按空格」两处都能选“长按空格移动光标”（11-01 合并）：
            // 长按空格三选一 + 「键盘面板滑动光标」开关，存的值不变，见 CursorChoices。
            Column(Modifier.settingsSearchAnchor("长按空格", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("长按空格", style = MaterialTheme.typography.titleSmall)
                val spaceHold = com.kingzcheung.xime.ui.keyboard.CursorChoices.spaceHold(settings)
                Row(Modifier.fillMaxWidth().choiceCardRowHeight(132.dp).testTag("space-hold-options"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.kingzcheung.xime.ui.keyboard.CursorChoices.spaceHoldChoices.forEach { action ->
                        IllustratedChoiceCard(action.label, spaceHold == action,
                            onClick = { settings = com.kingzcheung.xime.ui.keyboard.CursorChoices.withSpaceHold(settings, action); settings.save(context) },
                            modifier = Modifier.weight(1f), tag = "space-hold:${action.name}") {
                            SpaceHoldChoiceIllustration(action)
                        }
                    }
                }
                // 语音总开关关着时，这里选了语音也不会开麦（键盘上只提示去打开），写明，免得以为没生效。
                if (spaceHold == SpaceHoldAction.VOICE_TOGGLE && !SettingsPreferences.isSttEnabled(context)) {
                    SettingsLockNote("打开「语音转文本」后可用")
                }
                // 上滑取消只在按住说话时起作用，选了语音开关才显示（别人提的需求，默认关，11-02）。
                if (spaceHold == SpaceHoldAction.VOICE_TOGGLE) {
                    // 和「九键与 14 键 › 空格上滑输入 0」互锁（他 11-22）：被锁时置灰、写明被谁锁，点名字跳过去。
                    val swipeCancelLock = com.kingzcheung.xime.ui.keyboard.InputGestureLocks.lockFor(settings,
                        com.kingzcheung.xime.ui.keyboard.InputGestureLock.Option.VOICE_SWIPE_CANCEL, true)
                        ?.takeIf { !settings.voiceSwipeCancel }
                    Row(Modifier.settingsSearchAnchor("上滑取消").fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("上滑取消", style = MaterialTheme.typography.titleSmall)
                            Text("说话时上滑松手，不上屏", style = MaterialTheme.typography.bodySmall)
                            if (swipeCancelLock != null) SettingsLockNote(swipeCancelLock.message)
                        }
                        Switch(checked = settings.voiceSwipeCancel, enabled = swipeCancelLock == null,
                            colors = settingsSwitchColors(), modifier = Modifier.testTag("voice-swipe-cancel"),
                            onCheckedChange = { settings = settings.copy(voiceSwipeCancel = it); settings.save(context) })
                    }
                }
            }
            HorizontalDivider()
            run {
                val on = com.kingzcheung.xime.ui.keyboard.CursorChoices.keyboardSwipe(settings)
                val lock = com.kingzcheung.xime.ui.keyboard.CursorChoices.keyboardSwipeLock(settings)
                Column(Modifier.settingsSearchAnchor("左右滑移动光标", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("左右滑移动光标", style = MaterialTheme.typography.titleSmall)
                            Text("所有键盘一起开：在键盘上左右横扫移光标，按住 Shift 滑是选中，上下滑角标照旧；和它冲突的滑行输入、左右滑选字母、拂动选字母、键上手写会关掉，关这个开关不会自动开回来。只想某个键盘移光标，在「按键与手势 › 键上手势」单独开", style = MaterialTheme.typography.bodySmall)
                            if (lock != null) SettingsLockNote(lock)
                        }
                        Switch(checked = on, enabled = lock == null, colors = settingsSwitchColors(),
                            modifier = Modifier.testTag("keyboard-swipe-cursor"), onCheckedChange = {
                                settings = com.kingzcheung.xime.ui.keyboard.CursorChoices.withKeyboardSwipe(settings, it); settings.save(context)
                            })
                    }
                    KeyboardSwipeCursorLegend(on)
                }
            }
            // 底部留白滑动和上面两项互不影响，单独一行开关（用户 10-31 要求新增，默认关）。
            Row(Modifier.settingsSearchAnchor("底部留白滑动移动光标", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("底部留白滑动移动光标", style = MaterialTheme.typography.titleSmall)
                    SettingsJumpText("在「键盘尺寸与位置」里拖出底部留白后，在留白处左右滑动移动光标，按住 Shift 滑动是选中文字",
                        jumps = listOf("键盘尺寸与位置"), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.bottomLiftCursor, modifier = Modifier.testTag("bottom-lift-cursor-switch"),
                    onCheckedChange = { settings = settings.copy(bottomLiftCursor = it); settings.save(context) })
            }
            if (settings.cursorGesture != CursorGestureMode.NONE || settings.bottomLiftCursor) {
                // 只在总开关打开时显示：「按键效果」里关了振动或按键音，这里的开关不起作用。
                @Composable fun cursorStepSwitch(title: String, description: String, checked: Boolean, tag: String,
                    update: (Boolean) -> KeyboardInputPreferences) {
                    Row(Modifier.settingsSearchAnchor(title, bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleSmall)
                            Text(description, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = checked, modifier = Modifier.testTag(tag), onCheckedChange = {
                            settings = update(it); settings.save(context)
                        })
                    }
                }
                if (SettingsPreferences.getHapticMode(context) != "disabled") cursorStepSwitch("移动光标时振动",
                    "光标每移一字振动一下", settings.cursorStepHaptic, "cursor-step-haptic") { settings.copy(cursorStepHaptic = it) }
                if (SettingsPreferences.isSoundEnabled(context)) cursorStepSwitch("移动光标时播放按键音",
                    "光标每移一字响一下", settings.cursorStepSound, "cursor-step-sound") { settings.copy(cursorStepSound = it) }
            }
            }
            if (InputExperiencePart.TIMING in parts) {
            divider()
            // 触发时长跟着空格当前的长按功能放，标题写明它控制的是哪个功能。
            @Composable fun spaceHoldSlider() {
                val actionText = when (settings.effectiveSpaceHold) {
                    SpaceHoldAction.CURSOR -> "移动光标"; SpaceHoldAction.REPEAT -> "连续输入空格"; SpaceHoldAction.VOICE_TOGGLE -> "说话"
                }
                Column(Modifier.settingsSearchAnchor("长按空格多久开始", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("长按空格多久开始$actionText：${"%.1f".format(settings.cursorHoldSeconds)} 秒")
                    Slider(value = settings.cursorHoldSeconds, modifier = Modifier.testTag("cursor-hold-slider"),
                        onValueChange = { settings = settings.copy(cursorHoldSeconds = normalizeCursorHoldSeconds(it)) },
                        onValueChangeFinished = { settings.save(context) }, valueRange = 0.1f..1f, steps = 8)
                }
            }
            spaceHoldSlider()
            // 只显示当前生效的项：滑动移动光标关闭且底部留白滑动也关着时不显示光标距离。
            if (settings.cursorGesture != CursorGestureMode.NONE || settings.bottomLiftCursor) {
                Column(Modifier.settingsSearchAnchor("从中间滑到边缘走几行", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("从中间滑到屏幕边缘走：${"%.2f".format(settings.cursorSwipeLines).trimEnd('0').trimEnd('.')} 行")
                    Text("按输入框宽度算", style = MaterialTheme.typography.bodySmall)
                    Slider(value = settings.cursorSwipeLines, onValueChange = { settings = settings.copy(cursorSwipeLines = normalizeCursorSwipeLines(it)) },
                        onValueChangeFinished = { settings.save(context) }, valueRange = 0.5f..3f, steps = 9)
                }
                Column(Modifier.settingsSearchAnchor("光标每移动一字所需距离", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("光标移动一字的距离：${settings.cursorStepDp.toInt()} 档(约 ${"%.1f".format(cursorDistanceMillimeters(settings.cursorStepDp))} 毫米)")
                    Text("越小越灵敏", style = MaterialTheme.typography.bodySmall)
                    Slider(value = settings.cursorStepDp, onValueChange = { settings = settings.copy(cursorStepDp = it) },
                        onValueChangeFinished = { settings.save(context) }, valueRange = 6f..24f, steps = 17)
                }
            }
            // 长按语言键（12-07 合并）：原来是「长按语言键切换输入法」开关 + 「长按语言键弹出列表」时长滑条两行，
            // 管的是同一个动作（长按语言键弹出什么、按多久弹），合成一行：上面选弹什么，下面调按多久。
            // 弹系统输入法列表（GitHub #60 #68，默认关）时，语言靠点按语言键轮换。
            Column(Modifier.settingsSearchAnchor("长按语言键", bleed = 16.dp, bleedVertical = 6.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("长按语言键", style = MaterialTheme.typography.titleSmall)
                Text(if (settings.languageKeyImePicker) "弹出系统的输入法列表，换到别的输入法；语言靠点按语言键轮换"
                    else "弹出语言列表，选要打的语言", style = MaterialTheme.typography.bodySmall)
                SettingsSegmented(listOf(false, true), settings.languageKeyImePicker,
                    { if (it) "输入法列表" else "语言列表" }, "language-key-ime-picker", key = { if (it) "on" else "off" }) {
                    settings = settings.copy(languageKeyImePicker = it); settings.save(context)
                }
                if (settings.languageKeyImePicker) PerformanceCostNote(com.kingzcheung.xime.settings.PerformanceCosts.Item.LANGUAGE_KEY_IME_PICKER)
                Text("按住 ${"%.2f".format(settings.languageMenuHoldSeconds)} 秒弹出", style = MaterialTheme.typography.bodySmall)
                Slider(value = settings.languageMenuHoldSeconds, modifier = Modifier.testTag("language-menu-hold-slider"),
                    onValueChange = { settings = settings.copy(languageMenuHoldSeconds = normalizeLanguageMenuHoldSeconds(it)) },
                    onValueChangeFinished = { settings.save(context) }, valueRange = 0.05f..1f, steps = 18)
            }
            Column(Modifier.settingsSearchAnchor("符号键变 Ctrl 的时长", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("符号键变 Ctrl 的时长：${"%.1f".format(settings.symbolKeyHoldSeconds)} 秒")
                Text("长按 !@# 达到设定时间后切换为 Ctrl", style = MaterialTheme.typography.bodySmall)
                Slider(value = settings.symbolKeyHoldSeconds, modifier = Modifier.testTag("symbol-key-hold-slider"),
                    onValueChange = { settings = settings.copy(symbolKeyHoldSeconds = normalizeSymbolKeyHoldSeconds(it)) },
                    onValueChangeFinished = { settings.save(context) }, valueRange = 0.1f..2f, steps = 18)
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
                Column(Modifier.settingsSearchAnchor("空格长按语音时长", bleed = 16.dp, bleedVertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("空格长按语音时长：${settings.spaceVoiceHoldMs / 1000f} 秒")
                    Slider(value = settings.spaceVoiceHoldMs / 1000f,
                        onValueChange = { settings = settings.copy(spaceVoiceHoldMs = (it * 1000).toInt()) },
                        onValueChangeFinished = { settings.save(context) }, valueRange = 0.3f..3f, steps = 26)
                }
                // 工具栏防误触停留三档：快速 200 / 中速 300 / 慢速 400 毫秒，默认中速。
                Column(Modifier.settingsSearchAnchor("工具栏停留时间", bleed = 16.dp, bleedVertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("工具栏停留时间", style = MaterialTheme.typography.titleSmall)
                    Text("手指在工具栏按钮上停稳多久抬手才生效，防误触；候选字保持 200 毫秒，清除全部文字保持 500 毫秒",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(200 to "快速", 300 to "中速", 400 to "慢速").forEach { (ms, label) ->
                            Row(Modifier.selectable(selected = settings.srToolbarDwellMs == ms, role = Role.RadioButton) {
                                settings = settings.copy(srToolbarDwellMs = ms); settings.save(context)
                            }, verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = settings.srToolbarDwellMs == ms, onClick = null)
                                Text("$label $ms 毫秒")
                            }
                        }
                    }
                }
                // 删除键连删速率三档：快速 100 / 中速 200 / 慢速 300 毫秒，默认中速。
                Column(Modifier.settingsSearchAnchor("删除键连删速度", bleed = 16.dp, bleedVertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("删除键连删速度", style = MaterialTheme.typography.titleSmall)
                    Text("摸住删除键连续删字的间隔，太快容易删完整框",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(100 to "快速", 200 to "中速", 300 to "慢速").forEach { (ms, label) ->
                            Row(Modifier.selectable(selected = settings.srDeleteRepeatMs == ms, role = Role.RadioButton) {
                                settings = settings.copy(srDeleteRepeatMs = ms); settings.save(context)
                            }, verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = settings.srDeleteRepeatMs == ms, onClick = null)
                                Text("$label $ms 毫秒")
                            }
                        }
                    }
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
                var lexiconCount by remember { mutableStateOf(
                    com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context).size +
                    com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context).size +
                    com.kingzcheung.xime.service.CandidateLearning.counts(context).size) }
                val lexiconView = LocalView.current
                var lexiconEditText by remember { mutableStateOf<String?>(null) }
                fun announceLexicon(msg: String) { lexiconStatus = msg; lexiconView.announceForAccessibility(msg) }
                fun refreshLexiconCount() {
                    lexiconCount = com.kingzcheung.xime.service.VoiceSelfLearn.corrections(context).size +
                        com.kingzcheung.xime.service.VoiceSelfLearn.pairs(context).size +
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
                            if (lexiconReplace && (words.isNotEmpty() || pairs.isNotEmpty() || cand.isNotEmpty())) {
                                com.kingzcheung.xime.service.VoiceSelfLearn.replaceAll(context, words, pairs)
                                com.kingzcheung.xime.service.CandidateLearning.replaceCounts(context, cand)
                            } else {
                                pairs.forEach { com.kingzcheung.xime.service.VoiceSelfLearn.importPair(context, it) }
                                com.kingzcheung.xime.service.CandidateLearning.importCounts(context, cand)
                                com.kingzcheung.xime.service.VoiceSelfLearn.importWords(context, words)
                            }
                            words.size
                        }.onSuccess {
                            lexiconStatus = "自学习词库已导入 $it 个词" +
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
                    Button(onClick = { lexiconExport.launch("CyIME读屏版-自学习词库.txt") },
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
                                    com.kingzcheung.xime.service.VoiceSelfLearn.replaceAll(context, editWords, editPairs)
                                    com.kingzcheung.xime.service.CandidateLearning.replaceCounts(context, editCand)
                                    lexiconEditText = null
                                    refreshLexiconCount()
                                    announceLexicon("词库已保存，共 ${editWords.size} 个词、${editPairs.size} 对错词正词、${editCand.size} 条候选记录")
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
        // 组尾附一行（如「按键与手势 › 角标与长按」末尾指去「自定义按键」改每个键）；收起时不画。
        if (expanded && trailing != null) {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            trailing()
        }
    })
}


/**
 * 说话人专注（声纹识别）设置组（第十二版挪到「语音转文本」菜单里，用户定）：
 * 开关、模型状态、按住录声纹、删除声纹。录制完成主动朗读「录制已完成」，
 * 只靠状态行实时区域读屏不一定念（12-21 实测只有震动没提示）。
 */
@Composable
internal fun SpeakerFocusSettings() {
    val context = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    // 说话人专注（声纹识别）：开关默认关；下载声纹模型（约 27MB）并录本人声纹后，
    // 语音输入把明显是旁人的整段滤掉。阈值保守，宁可漏进旁人一句不滤掉本人。
    var speakerFocus by remember { mutableStateOf(SettingsPreferences.isSpeakerFocusEnabled(context)) }
    var speakerStatus by remember { mutableStateOf(speakerFocusStatus(context)) }
    // 第十八版：没录声纹时不显示删除按钮（没可删对象就不该有删除入口）。
    var hasPrint by remember { mutableStateOf(
        java.io.File(java.io.File(context.filesDir, "speaker"), "self.f32").isFile) }
    // 第十九版分段采样进度（像录指纹）：百分比、是否采样完成，状态行刷新时同步。
    var samplePercent by remember { mutableStateOf(voiceprintSamplePercent(context)) }
    var sampleDone by remember { mutableStateOf(voiceprintSampleDone(context)) }
    fun updateStatus(msg: String) {
        speakerStatus = msg
        hasPrint = java.io.File(java.io.File(context.filesDir, "speaker"), "self.f32").isFile
        samplePercent = voiceprintSamplePercent(context)
        sampleDone = voiceprintSampleDone(context)
        // 第十七版：提示、失败、完成都主动朗读，只靠状态行实时区域读屏不一定念。
        view.announceForAccessibility(msg)
    }
    Row(Modifier.settingsSearchAnchor("说话人专注声纹识别", bleed = 16.dp, bleedVertical = 6.dp)
        .fillMaxWidth()
        .toggleable(value = speakerFocus, role = Role.Switch) {
            speakerFocus = it
            SettingsPreferences.setSpeakerFocusEnabled(context, it)
            updateStatus(speakerFocusStatus(context))
        }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("说话人专注（声纹识别）", style = MaterialTheme.typography.titleSmall)
            Text("只认本人的声音，旁人说话不进文字；默认关，录好声纹后生效。$speakerStatus",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = speakerFocus, onCheckedChange = null)
    }
    // 第九版全程提示：状态行是实时区域，下载/录制每一步读屏自动朗读；
    // 已下载按钮变「声纹模型已下载」置灰，点了不再没反应。
    Text(speakerStatus, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    var speakerDownloading by remember { mutableStateOf(false) }
    val speakerModelReady = com.kingzcheung.xime.speech.BundledSpeakerModel.isBundled(context) ||
        speakerFocusStatus(context).contains("已下载") ||
        speakerFocusStatus(context).contains("已内置")
    // 第十七版：三个按钮原来挤一行，录声纹和删除都点不中。改竖排全宽，
    // 录声纹大按钮放底部（删除在它下面一行全宽带文字标签）。
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Button(modifier = Modifier.fillMaxWidth().height(52.dp),
            enabled = !speakerModelReady && !speakerDownloading, onClick = {
            val model = com.kingzcheung.xime.model.ModelManager.getModel(
                com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL)
            if (model == null) {
                updateStatus("声纹模型目录里找不到，下载不了，请告诉助手")
            } else {
                speakerDownloading = true
                updateStatus("开始下载声纹模型，约 27MB，请稍等")
                com.kingzcheung.xime.model.ModelManager.downloadModelInBackground(context, model,
                    onProgress = { state ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            when (state) {
                                is com.kingzcheung.xime.model.ModelDownloadState.Downloading ->
                                    updateStatus("声纹模型下载中 ${(state.progress * 100).toInt()}%")
                                is com.kingzcheung.xime.model.ModelDownloadState.Complete -> {
                                    speakerDownloading = false
                                    updateStatus("声纹模型下载完成。现在点录本人声纹，照提示读一段话")
                                }
                                is com.kingzcheung.xime.model.ModelDownloadState.Error -> {
                                    speakerDownloading = false
                                    updateStatus("声纹模型下载失败：${state.message}。检查网络后重试")
                                }
                                else -> Unit
                            }
                        }
                    })
            }
        }) { Text(when {
            speakerModelReady -> "声纹模型已内置"
            speakerDownloading -> "声纹模型下载中"
            else -> "下载声纹模型"
        }) }
        // 第十版按住录声纹（像微信）：按住震动一下开始录，松手震动一下并语音提示完成。
        // 点一下开始录会把读屏朗读录进去（12-21 实测），按住录时朗读已结束；
        // 录音再丢掉开头 0.8 秒，只取有声帧算声纹。
        val holdRecorder = remember {
            VoiceprintHoldRecorder(context) { msg -> updateStatus(msg) }
        }
        Box(
            Modifier.fillMaxWidth().height(84.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                .semantics {
                    contentDescription = "双击按住采样。震动后读这一句：" + voiceprintSentence(context) + "。已采集百分之" + samplePercent
                    role = Role.Button
                    // 第十七版：读屏双击长按走无障碍长按动作。第十六版只有触摸
                    // pointerInput，天坦双击长按被读屏手势吃掉、按住没反应。
                    // 长按动作没有松手事件，录满 12 秒自动停并保存；录制中双击提前结束。
                    onClick("录声纹提示") {
                        if (holdRecorder.isRecording()) holdRecorder.stop()
                        else updateStatus("双击按住采样，震动后读：" + voiceprintSentence(context) + "。已采集百分之" + samplePercent)
                        true
                    }
                    onLongClick("开始采样") { holdRecorder.start(autoStopSeconds = 6); true }
                }
                .pointerInput(holdRecorder) {
                    // 第十八版：按住直接震动开始录，松手结束，不再先点一下再按住两步。
                    // 手指滑出按钮不停录（滑出就停会录太短没保存）。
                    var recordingHold = false
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Press -> {
                                    recordingHold = true; holdRecorder.start()
                                }
                                PointerEventType.Release -> {
                                    if (recordingHold) { recordingHold = false; holdRecorder.stop() }
                                }
                                else -> Unit
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) { Text(when {
                sampleDone -> "采样完成"
                samplePercent > 0 -> "继续采样，已采集 $samplePercent%"
                else -> "双击按住开始采样"
            }, color = MaterialTheme.colorScheme.onPrimary,
            style = MaterialTheme.typography.titleMedium) }
        if (hasPrint) OutlinedButton(modifier = Modifier.fillMaxWidth().height(56.dp)
            .semantics { contentDescription = "删除本人声纹按钮" }, onClick = {
            java.io.File(java.io.File(context.filesDir, "speaker"), "self.f32").delete()
            clearVoiceprintSample(context)
            updateStatus("本人声纹已删除。" + speakerFocusStatus(context))
        }) { Text("删除本人声纹") }
    }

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



/** 说话人专注现状一句话：模型下没下、声纹录没录，读屏直接念。 */
internal fun speakerFocusStatus(context: android.content.Context): String {
    val model = java.io.File(
        com.kingzcheung.xime.model.ModelStorage.getModelDir(context, com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL),
        com.kingzcheung.xime.model.BuiltinModelCatalog.SPEAKER_MODEL_FILE)
    val print = java.io.File(java.io.File(context.filesDir, "speaker"), "self.f32")
    val bundled = com.kingzcheung.xime.speech.BundledSpeakerModel.isBundled(context)
    return when {
        !model.isFile && !bundled -> "声纹模型还没下载，先点下载声纹模型。"
        !print.isFile -> "还没录本人声纹。双击按住分段采样，每段读一句话，采满百分之百自动保存。"
        else -> "声纹模型已内置、本人声纹已录好，开关打开后生效。"
    }
}


/**
 * 第十九版声纹分段采样（用户定，像录指纹）：每段读一句话约 5 秒，合格有声秒数
 * 累计百分比，按钮没采完念「继续采样」、采满自动保存后念「采样完成」。
 * 采满前不覆盖旧声纹；中途退出进度保留（文件在 speaker 目录）。
 * 有声判定改自适应门槛：第十八版固定 0.008 太严，录 15 秒只有声 0~2 秒。
 */
internal val VOICEPRINT_SENTENCES = listOf(
    "我平时用这个声音说话，数字一二三四五",
    "今天去店里给客人推拿，英文 hello",
    "六七八九零，成都天气不错，A B C",
    "明天上午十点开门，电话尾号三三",
    "候选字排在前面，打字不用全拼音",
    "声纹采样快完成了，再读最后一句",
)
internal const val VOICEPRINT_TARGET_SAMPLES = 16000 * 15

internal fun voiceprintSampleDir(context: android.content.Context) =
    java.io.File(context.filesDir, "speaker").apply { mkdirs() }
internal fun voiceprintMeta(context: android.content.Context): Triple<Int, Int, Boolean> {
    val f = java.io.File(voiceprintSampleDir(context), "sample_meta.txt")
    val p = runCatching { f.readText().trim().split(" ") }.getOrDefault(emptyList())
    return Triple(p.getOrNull(0)?.toIntOrNull() ?: 0, p.getOrNull(1)?.toIntOrNull() ?: 0,
        p.getOrNull(2) == "1")
}
internal fun writeVoiceprintMeta(context: android.content.Context, voiced: Int, segments: Int, done: Boolean) {
    java.io.File(voiceprintSampleDir(context), "sample_meta.txt")
        .writeText("$voiced $segments ${if (done) 1 else 0}")
}
internal fun voiceprintSamplePercent(context: android.content.Context): Int {
    val (voiced, _, done) = voiceprintMeta(context)
    return if (done) 100 else (voiced * 100 / VOICEPRINT_TARGET_SAMPLES).coerceIn(0, 99)
}
internal fun voiceprintSampleDone(context: android.content.Context): Boolean = voiceprintMeta(context).third
internal fun voiceprintSentence(context: android.content.Context): String =
    VOICEPRINT_SENTENCES[voiceprintMeta(context).second % VOICEPRINT_SENTENCES.size]
internal fun clearVoiceprintSample(context: android.content.Context) {
    java.io.File(voiceprintSampleDir(context), "sample_audio.f32").delete()
    writeVoiceprintMeta(context, 0, 0, false)
}

/** 按住分段采样：震动开始读一句话，松手或满 6 秒停，合格才计入百分比。 */
internal class VoiceprintHoldRecorder(
    private val context: android.content.Context,
    private val onStatus: (String) -> Unit,
) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var recording = false
    private var thread: Thread? = null
    private fun report(msg: String) = main.post { onStatus(msg) }
    private fun vibrate(ms: Long) {
        runCatching {
            val vibrator = if (com.kingzcheung.xime.platform.AndroidPlatform.vibratorManager) {
                (context.getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE)
                    as? android.os.VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            }
            vibrator?.vibrate(android.os.VibrationEffect.createOneShot(ms, 255))
        }
    }
    fun isRecording(): Boolean = recording
    fun start(autoStopSeconds: Int = 6) {
        if (recording) return
        recording = true
        thread = Thread { run() }.apply { isDaemon = true; start() }
    }
    fun stop() { if (recording) recording = false }

    private fun run() {
        try {
            val model = com.kingzcheung.xime.speech.BundledSpeakerModel.ensure(context)
            if (model == null || !model.isFile) {
                recording = false; report("声纹模型准备失败，采样失败，请重试。"); return
            }
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                recording = false; report("还没有麦克风权限，先用一次语音输入授权后再采样。"); return
            }
            // 已完成又开始采：新一轮，旧声纹保留到新采样采满才覆盖。
            if (voiceprintSampleDone(context)) clearVoiceprintSample(context)
            val rate = 16000
            val minBuf = android.media.AudioRecord.getMinBufferSize(rate,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
            val recorder = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, rate * 2))
            if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED) {
                recorder.release(); recording = false; report("麦克风打不开，采样失败。"); return
            }
            val maxSamples = rate * 6
            val samples = FloatArray(maxSamples)
            var filled = 0
            recorder.startRecording()
            vibrate(60)
            val buf = ShortArray(1600)
            while (recording && filled < maxSamples) {
                val n = recorder.read(buf, 0, minOf(buf.size, maxSamples - filled))
                if (n <= 0) break
                for (i in 0 until n) samples[filled + i] = buf[i] / 32768f
                filled += n
            }
            recorder.stop(); recorder.release()
            recording = false
            vibrate(60)
            // 自适应有声门槛：底噪分位数估算，门槛不高于旧固定值 0.008、不低于 0.0025。
            val skip = minOf(rate / 2, filled)
            val frameRms = ArrayList<Double>()
            var fs = skip
            while (fs + 1600 <= filled) {
                var e = 0.0
                for (i in fs until fs + 1600) e += samples[i] * samples[i]
                frameRms.add(kotlin.math.sqrt(e / 1600)); fs += 1600
            }
            val sorted = frameRms.sorted()
            val floor = if (sorted.isEmpty()) 0.0 else sorted[sorted.size / 5]
            val threshold = maxOf(0.0025, minOf(0.008, floor * 2.5))
            val voiced = ArrayList<Float>()
            var energy = 0.0
            fs = skip
            var fi = 0
            while (fs + 1600 <= filled) {
                if (frameRms[fi] >= threshold) {
                    for (i in fs until fs + 1600) { voiced.add(samples[i]); energy += samples[i] * samples[i] }
                }
                fs += 1600; fi++
            }
            val voicedSec = voiced.size.toFloat() / rate
            val rms = if (voiced.isEmpty()) 0.0 else kotlin.math.sqrt(energy / voiced.size)
            val (prevVoiced, segments, _) = voiceprintMeta(context)
            val percentBefore = prevVoiced * 100 / VOICEPRINT_TARGET_SAMPLES
            if (voicedSec < 1.5f || rms < 0.0035) {
                val reason = if (voicedSec < 1.5f) "这一段说话太短" else "这一段声音太小，靠近手机"
                report("$reason，没计入。已采集百分之$percentBefore。双击按住继续采样，读：" +
                    VOICEPRINT_SENTENCES[segments % VOICEPRINT_SENTENCES.size])
                return
            }
            // 合格段追加保存（进度保留，中途退出下次接着采）。
            val dir = voiceprintSampleDir(context)
            val audioFile = java.io.File(dir, "sample_audio.f32")
            val take = minOf(voiced.size, VOICEPRINT_TARGET_SAMPLES - prevVoiced)
            val buffer = java.nio.ByteBuffer.allocate(take * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until take) buffer.putFloat(voiced[i])
            audioFile.appendBytes(buffer.array())
            val totalVoiced = prevVoiced + take
            val percent = totalVoiced * 100 / VOICEPRINT_TARGET_SAMPLES
            com.kingzcheung.xime.util.FileLogger.i("VoiceprintSample",
                "segment voicedSec=$voicedSec rms=$rms threshold=$threshold percent=$percent")
            if (totalVoiced < VOICEPRINT_TARGET_SAMPLES) {
                writeVoiceprintMeta(context, totalVoiced, segments + 1, false)
                report("这一段采好了，已采集百分之$percent。双击按住继续采样，下一句读：" +
                    VOICEPRINT_SENTENCES[(segments + 1) % VOICEPRINT_SENTENCES.size])
                return
            }
            // 采满：用全部合格有声算声纹，保存后才覆盖旧声纹。
            val bytes = audioFile.readBytes()
            val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val audio = FloatArray(bytes.size / 4) { bb.float }
            val extractor = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor(
                config = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(model = model.absolutePath, numThreads = 1))
            try {
                fun embed(part: FloatArray): FloatArray? {
                    val stream = extractor.createStream()
                    return try {
                        stream.acceptWaveform(part, rate); stream.inputFinished()
                        if (extractor.isReady(stream)) extractor.compute(stream) else null
                    } finally { stream.release() }
                }
                val win = minOf(audio.size, rate * 4)
                val parts = listOf(
                    audio.copyOfRange(0, win),
                    audio.copyOfRange((audio.size - win) / 2, (audio.size - win) / 2 + win),
                    audio.copyOfRange(audio.size - win, audio.size))
                val embeddings = parts.mapNotNull { embed(it) }
                if (embeddings.isEmpty()) {
                    writeVoiceprintMeta(context, totalVoiced, segments + 1, false)
                    report("采样已满，但声纹计算失败，旧声纹保留。再采一段重试。"); return
                }
                val avg = FloatArray(embeddings[0].size)
                embeddings.forEach { e -> for (i in avg.indices) avg[i] += e[i] / embeddings.size }
                val out = java.nio.ByteBuffer.allocate(avg.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                avg.forEach(out::putFloat)
                val temp = java.io.File(dir, "self.f32.tmp")
                temp.writeBytes(out.array())
                temp.renameTo(java.io.File(dir, "self.f32"))
                audioFile.delete()
                writeVoiceprintMeta(context, 0, segments + 1, true)
                vibrate(120)
                report("采样完成，已采集百分之百，本人声纹已保存。打开说话人专注开关后，语音输入只认本人的声音。")
            } finally { extractor.release() }
        } catch (e: Exception) {
            recording = false
            report("采样失败：${e.message}")
        }
    }
}
