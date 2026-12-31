package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.selection.selectableGroup
import com.kingzcheung.xime.settings.KeyFaceLight
import com.kingzcheung.xime.settings.PerformanceCosts
import com.kingzcheung.xime.viewmodel.KeyEffectUiState
import com.kingzcheung.xime.settings.KeysConfigHelper
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import com.kingzcheung.xime.ui.keyboard.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.viewmodel.KeyEffectSettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyEffectSettingsContent(
    onBack: () -> Unit
) {
    val viewModel: KeyEffectSettingsViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    KeyboardSettingsScaffold("按键效果", onBack, preview = true) { modifier ->
        val listState = rememberSettingsSearchListState()
        LazyColumn(
            state = listState,
            modifier = modifier.settingsGutterScroll(listState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = keyboardPreviewContentPadding()
        ) {
            item {
                SettingsSection(title = "按键音效", content = {
                    Row(
                        modifier = Modifier.settingsSearchAnchor("启用按键音")
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "启用按键音",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "按键时播放音效",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = uiState.soundEnabled,
                            onCheckedChange = { viewModel.setSoundEnabled(it) }
                        )
                    }

                    if (uiState.soundEnabled) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                        Column(
                            modifier = Modifier.settingsSearchAnchor("音量大小").padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "音量大小",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${uiState.soundVolume}%",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            // 第十八版：进度栏读屏难调、看起来像两个。改减小/增大按钮，每下 5%。
                            Row(modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                                        .semantics { contentDescription = "减小音量，当前百分之${uiState.soundVolume}" },
                                    enabled = uiState.soundVolume > 0,
                                    onClick = { viewModel.setSoundVolume((uiState.soundVolume - 5).coerceAtLeast(0)) }
                                ) { Text("减小音量") }
                                OutlinedButton(
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                                        .semantics { contentDescription = "增大音量，当前百分之${uiState.soundVolume}" },
                                    enabled = uiState.soundVolume < 100,
                                    onClick = { viewModel.setSoundVolume((uiState.soundVolume + 5).coerceAtMost(100)) }
                                ) { Text("增大音量") }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                        // 提示音套装（第十版挪到按键效果页）：原版默认 + 音效一二三，选中试听。
                        SrSoundSchemeSetting()
                    }
                })
            }

            item {
                SettingsSection(title = "振动反馈", content = {
                    Column(modifier = Modifier.settingsSearchAnchor("触觉反馈模式").padding(16.dp)) {
                        Text(
                            text = "触觉反馈模式",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            // 有人调了半天不知道强弱在哪调（用户转述 10-31）：直接说强弱归谁管。
                            text = "跟随系统：强弱在系统设置里调",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        // 卡片高度按字号算：图示两行文字 + 间距 + 卡片内外边距 + 下方标题，大字体下也不裁字。
                        val hapticRowHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
                            HAPTIC_CARD_TEXT_HEIGHT.toDp() + MaterialTheme.typography.bodyMedium.lineHeight.toDp()
                        } + 4.dp + 32.dp + 6.dp + 4.dp
                        Row(
                            modifier = Modifier.fillMaxWidth().height(maxOf(104.dp, hapticRowHeight)),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "following_system" to "跟随系统",
                                "enabled" to "启用",
                                "disabled" to "关闭"
                            ).forEach { (value, label) ->
                                IllustratedChoiceCard(label, uiState.hapticMode == value,
                                    onClick = { viewModel.setHapticMode(value) },
                                    modifier = Modifier.weight(1f), tag = "haptic-mode:$value") {
                                    HapticModeIllustration(value)
                                }
                            }
                        }
                    }

                    if (uiState.hapticMode != "disabled") {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                        // 第十一版：振动强弱改强中弱三档单选，选中立刻试震；
                        // 读屏摸键/抬手震动读这一档（第十版进度栏只管普通触摸、读屏写死，调了没变化）。
                        SrVibrationLevelSetting()
                    }
                })
            }
            // 第十版按键效果页整理：键面光效、键帽回弹等动效入口删掉，页面只留音效与震动。
        }
    }
}

@Composable
internal fun KeyVisualEffectSettings(
    state: KeyEffectUiState,
    onLightChange: (KeyFaceLight) -> Unit,
    onAnimationChange: (Boolean) -> Unit,
    onGapLightChange: (Boolean) -> Unit,
    onGapLightConfigChange: (com.kingzcheung.xime.settings.KeyGapLightConfig) -> Unit,
) {
    val light = KeyFaceLight.from(state.keyHighlightEnabled, state.keyGlowEnabled)
    val gapLight = state.gapLight
    SettingsSection(title = "键面光效") {
        Column(Modifier.selectableGroup()) {
            TierRow("关闭", "按下时键面颜色不变。", light == KeyFaceLight.OFF) { onLightChange(KeyFaceLight.OFF) }
            SettingsRowDivider()
            TierRow("仅亮灭", "按下变色，松手立即恢复。", light == KeyFaceLight.HIGHLIGHT) { onLightChange(KeyFaceLight.HIGHLIGHT) }
            SettingsRowDivider()
            TierRow("炫光", "按住发光，松手后逐渐淡出。", light == KeyFaceLight.GLOW) { onLightChange(KeyFaceLight.GLOW) }
            PerformanceCostNote(PerformanceCosts.Item.KEY_GLOW, Modifier.padding(start = 56.dp, end = 12.dp, bottom = 8.dp))
        }
    }
    Spacer(Modifier.height(16.dp))
    SettingsSection(title = "其他动效", content = {
        Column(Modifier.padding(16.dp)) {
            KeyVisualEffectToggle("键帽回弹", "点按时键帽缩放回弹。",
                state.keyAnimationEnabled, onAnimationChange, PerformanceCosts.Item.KEY_ANIMATION)
            Spacer(Modifier.height(12.dp))
            KeyVisualEffectToggle("键缝动效", "点按时光沿键缝扩散",
                gapLight.enabled, onGapLightChange, PerformanceCosts.Item.KEY_GAP_LIGHT)
            if (gapLight.enabled) KeyGapLightDetailSettings(gapLight, onGapLightConfigChange)
            Spacer(Modifier.height(12.dp))
            CandidateMotionToggle()
            Spacer(Modifier.height(12.dp))
            Text("点按下方按键预览。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            val preview = rememberKeyboardInputPreferences().copy(
                keyHighlightEnabled = state.keyHighlightEnabled, keyGlowEnabled = state.keyGlowEnabled,
                keyAnimationEnabled = state.keyAnimationEnabled, gapLight = gapLight)
            CompositionLocalProvider(LocalKeyboardInputPreferences provides preview,
                LocalKeyCornerRadius provides KeysConfigHelper.getKeyboardKeyConfig().cornerRadius.dp) {
                // 预览也带键缝光层：和键盘上一样画在键帽底下，从这四个键的键缝里露出来。
                val gapLightField = rememberKeyGapLight()
                CompositionLocalProvider(LocalKeyGapLight provides gapLightField) {
                    Box(Modifier.fillMaxWidth().height(56.dp)) {
                        KeyGapLightLayer(gapLightField, Modifier.matchParentSize())
                        Row(Modifier.fillMaxSize()) {
                            listOf("A", "あ", "123").forEach { label ->
                                KeyButton(label, {}, MaterialTheme.colorScheme.secondaryContainer,
                                    MaterialTheme.colorScheme.onSecondaryContainer, Modifier.weight(1f))
                            }
                            ActionKeyButton("删除", {}, MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.onPrimaryContainer, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    })
}

/** 候选出现动效（默认关）：开始打字、候选换一批时候选从下方滑上来淡入。所有布局和实体键盘候选条共用这一个开关。 */
@Composable
private fun CandidateMotionToggle() {
    val prefs = com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(androidx.compose.ui.platform.LocalContext.current)
    var enabled by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.kingzcheung.xime.settings.KeyEffectPreferences.candidateMotionEnabled(prefs)) }
    Row(Modifier.settingsSearchAnchor("候选出现动效", bleed = 16.dp).fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = enabled, role = Role.Switch, onValueChange = {
            enabled = it
            com.kingzcheung.xime.settings.KeyEffectPreferences.setCandidateMotionEnabled(prefs, it)
        }),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("候选出现动效", style = MaterialTheme.typography.bodyLarge)
            Text("开始打字、候选换一批时，候选从下方滑上来淡入。关着时直接出现，不晃。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
private fun KeyVisualEffectToggle(title: String, description: String, enabled: Boolean, onChange: (Boolean) -> Unit,
    costItem: PerformanceCosts.Item) {
    Row(Modifier.settingsSearchAnchor(title, bleed = 16.dp).fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PerformanceCostNote(costItem)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
}

/** 键缝动效的细调项：样式、六根滑条、七个分项开关。改了立即生效，下面的预览行可以直接点着看。 */
@Composable
private fun KeyGapLightDetailSettings(
    config: com.kingzcheung.xime.settings.KeyGapLightConfig,
    onChange: (com.kingzcheung.xime.settings.KeyGapLightConfig) -> Unit,
) {
    val ranges = com.kingzcheung.xime.settings.KeyGapLightPreferences
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("样式", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(8.dp))
        val rowHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
            HAPTIC_CARD_TEXT_HEIGHT.toDp() + MaterialTheme.typography.bodyMedium.lineHeight.toDp()
        } + 4.dp + 32.dp + 6.dp + 4.dp
        Row(Modifier.fillMaxWidth().height(maxOf(96.dp, rowHeight)), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                com.kingzcheung.xime.settings.KeyGapLightStyle.TRACE to ("┼" to "沿键缝走"),
                com.kingzcheung.xime.settings.KeyGapLightStyle.FRAME to ("□" to "方框扩开"),
                com.kingzcheung.xime.settings.KeyGapLightStyle.DIAMOND to ("◇" to "菱形扩开"),
            ).forEach { (style, art) ->
                IllustratedChoiceCard(style.title, config.style == style, onClick = { onChange(config.copy(style = style)) },
                    modifier = Modifier.weight(1f), tag = "key-gap-light-style:${style.id}") {
                    val primary = MaterialTheme.colorScheme.primary
                    Text(art.first, fontSize = 20.sp, lineHeight = 24.sp, color = primary)
                    Spacer(Modifier.height(4.dp))
                    Text(art.second, fontSize = 12.sp, lineHeight = 16.sp, color = primary, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        KeyGapLightSlider("速度", "%.2f 倍".format(config.speed), config.speed, ranges.SPEED_RANGE, 5) {
            onChange(config.copy(speed = it))
        }
        KeyGapLightSlider("范围", "%.1f 个键".format(config.reach), config.reach, ranges.REACH_RANGE, 5) {
            onChange(config.copy(reach = it))
        }
        KeyGapLightSlider("线宽", "%.1f".format(config.widthDp), config.widthDp, ranges.WIDTH_RANGE, 5) {
            onChange(config.copy(widthDp = it))
        }
        KeyGapLightSlider("亮度", "${Math.round(config.brightness * 100)}%", config.brightness, ranges.BRIGHTNESS_RANGE, 6) {
            onChange(config.copy(brightness = it))
        }
        KeyGapLightSlider("拖尾", "${Math.round(config.tail * 100)}%", config.tail, ranges.TAIL_RANGE, 9) {
            onChange(config.copy(tail = it))
        }
        KeyGapLightSlider("层数", "${config.layers} 道", config.layers.toFloat(),
            ranges.LAYERS_RANGE.first.toFloat()..ranges.LAYERS_RANGE.last.toFloat(), ranges.LAYERS_RANGE.last - ranges.LAYERS_RANGE.first - 1) {
            onChange(config.copy(layers = Math.round(it)))
        }
        // 画多少跟这三根滑条走：调大了每帧要画的线段更多。
        Text("调大更耗电。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
        // 每一种单独记性能开销（用户 11-11「性能一定要分的细一点」）：觉得卡可以只关最费的那种。
        // 每种动效的代价项见 PerformanceCosts.Item.KEY_GAP_LIGHT_*。
        KeyGapLightEventToggle("打字", "按键时光线往四周走。", config.typing, PerformanceCosts.Item.KEY_GAP_LIGHT_TYPING) { onChange(config.copy(typing = it)) }
        KeyGapLightEventToggle("删除", "删除时光线往回收。", config.delete, PerformanceCosts.Item.KEY_GAP_LIGHT_DELETE) { onChange(config.copy(delete = it)) }
        KeyGapLightEventToggle("上屏和发送", "点空格、回车时的光效", config.commit, PerformanceCosts.Item.KEY_GAP_LIGHT_COMMIT) { onChange(config.copy(commit = it)) }
        KeyGapLightEventToggle("切换大小写", "切换大小写、中英、语言和符号页时整块键盘的光效", config.switch, PerformanceCosts.Item.KEY_GAP_LIGHT_SWITCH) { onChange(config.copy(switch = it)) }
        KeyGapLightEventToggle("长按进度", "按住时沿键边显示进度", config.hold, PerformanceCosts.Item.KEY_GAP_LIGHT_HOLD) { onChange(config.copy(hold = it)) }
        KeyGapLightEventToggle("空格移光标", "滑动空格移动光标时的光效", config.space, PerformanceCosts.Item.KEY_GAP_LIGHT_SPACE) { onChange(config.copy(space = it)) }
        KeyGapLightEventToggle("语音音量", "说话时键缝显示音量", config.voice, PerformanceCosts.Item.KEY_GAP_LIGHT_VOICE) { onChange(config.copy(voice = it)) }
    }
}

@Composable
private fun KeyGapLightSlider(title: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>,
    steps: Int, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.width(8.dp))
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

/** 整行开关：标题、一行说明、这一种的性能开销、右侧 Switch。 */
@Composable
private fun KeyGapLightEventToggle(title: String, description: String, checked: Boolean,
    costItem: com.kingzcheung.xime.settings.PerformanceCosts.Item, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PerformanceCostNote(costItem)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** 振动强弱三档（第十一版）：弱/中/强单选，选中立刻按那档试震一下。 */
@Composable
private fun SrVibrationLevelSetting() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var level by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(
            com.kingzcheung.xime.settings.SettingsPreferences.getSrVibrationLevel(context))
    }
    var style by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(
            com.kingzcheung.xime.settings.SettingsPreferences.getSrVibrationStyle(context))
    }
    Column(modifier = Modifier.settingsSearchAnchor("振动方案线性马达普通震动振动强弱震动强度").padding(16.dp)) {
        Text(text = "振动方案", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(text = "线性马达更细腻，不支持的手机自动用普通震动；选中立刻试震",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        listOf(0 to "线性马达", 1 to "普通震动").forEach { (value, label) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = style == value, role = Role.RadioButton) {
                    style = value
                    com.kingzcheung.xime.settings.SettingsPreferences.setSrVibrationStyle(context, value)
                    com.kingzcheung.xime.ui.keyboard.srVibrationPreview(context, level)
                }, verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(selected = style == value, onClick = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(label)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = "振动强弱", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(text = "摸键轻震、抬手重震，选哪档震哪档，选中立刻试震",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        listOf(0 to "弱", 1 to "中", 2 to "强").forEach { (value, label) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = level == value, role = Role.RadioButton) {
                    level = value
                    com.kingzcheung.xime.settings.SettingsPreferences.setSrVibrationLevel(context, value)
                    com.kingzcheung.xime.ui.keyboard.srVibrationPreview(context, value)
                }, verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(selected = level == value, onClick = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(label)
            }
        }
    }
}

/** 提示音套装：原版默认 + 音效一二三，选中即试听三个音（第十版从按键与手势挪到按键效果页）。 */
@Composable
private fun SrSoundSchemeSetting() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var scheme by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(
            com.kingzcheung.xime.settings.SettingsPreferences.getSrSoundScheme(context))
    }
    Column(modifier = Modifier.settingsSearchAnchor("提示音套装音效").padding(16.dp)) {
        Text(text = "提示音套装", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(text = "摸键、抬手、语音结束的提示音选哪一套，选中会试听三个音",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        listOf(0 to "原版默认音效", 1 to "音效一", 2 to "音效二", 3 to "音效三")
            .forEach { (value, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = scheme == value, role = Role.RadioButton) {
                        scheme = value
                        com.kingzcheung.xime.ui.keyboard.previewSrSoundScheme(context, value)
                    }, verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = scheme == value, onClick = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(label)
                }
            }
    }
}
