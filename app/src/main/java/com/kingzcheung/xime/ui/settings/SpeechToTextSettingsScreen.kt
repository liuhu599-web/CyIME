package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.GraphicEq
import androidx.compose.material.icons.twotone.Tune
import androidx.compose.material.icons.twotone.RecordVoiceOver
import androidx.compose.material.icons.twotone.Computer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.twotone.VolumeOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.heightIn
import com.kingzcheung.xime.speech.VoiceOtherAudio
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.plugin.core.api.PluginIcon
import com.kingzcheung.xime.plugin.core.model.PluginCategory
import com.kingzcheung.xime.plugin.core.api.AsrPlugin
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.speech.AsrBackendFactory
import com.kingzcheung.xime.speech.BluetoothMicRoute
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext



/**
 * 词库评分测试（并存测试版）：三个明确单选项，读屏双击选中并播报；
 * 打开本节或切档即在后台重算记录，不等下一次说话。
 */
@Composable
internal fun HotwordScoreSection() {
    val context = LocalContext.current
    val view = LocalView.current
    val switchFile = java.io.File(context.filesDir,
        com.kingzcheung.xime.speech.VoiceWords.SHADOW_SWITCH_FILE)
    var mode by remember { mutableStateOf(
        if (switchFile.isFile) switchFile.readText(Charsets.UTF_8).trim() else "shadow") }
    var summary by remember { mutableStateOf("正在计算评分记录…") }
    LaunchedEffect(mode) {
        summary = withContext(Dispatchers.IO) {
            runCatching {
                com.kingzcheung.xime.speech.VoiceWords.refreshScoreReport(context.filesDir)
                val f = java.io.File(context.filesDir,
                    com.kingzcheung.xime.speech.VoiceWords.SHADOW_FILE)
                if (f.isFile) f.readText(Charsets.UTF_8).trim()
                else "还没有评分记录。候选池为空：测试版还没有用户词，也未启用下载词库。"
            }.getOrElse { "评分记录计算失败，请导出日志。" }
        }
    }
    val options = listOf(
        "enabled" to "启用新分档",
        "shadow" to "只影子记录",
        "legacy" to "旧两档",
    )
    SettingsSection(title = "词库评分测试") {
        Column(Modifier.selectableGroup()) {
            options.forEach { (value, label) ->
                val selected = mode == value
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .testTag("hotword-score:$value")
                        .semantics(mergeDescendants = true) {
                            contentDescription = label + if (selected) "，已选中" else "，未选中"
                        }
                        .selectable(selected = selected, role = Role.RadioButton) {
                            if (mode != value) {
                                mode = value
                                switchFile.parentFile?.mkdirs()
                                switchFile.writeText(value, Charsets.UTF_8)
                                com.kingzcheung.xime.util.FileLogger.diagnostic(
                                    "HotwordScore", "modeSwitch=$value")
                            }
                            val counts = summary.lineSequence()
                                .firstOrNull { it.startsWith("A档") }.orEmpty()
                            view.announceForAccessibility(
                                "已选中$label。" + if (counts.isEmpty()) "评分计数计算中。" else counts)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        Text(summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeechToTextSettingsContent(
    onBack: () -> Unit,
    onNavigateToPluginSettings: (String) -> Unit = {},
    onNavigateToSetupGuide: () -> Unit = {},
    onNavigateToLogViewer: () -> Unit = {},
) {
    val context = LocalContext.current


    var saveTuningAudio by remember {
        mutableStateOf(SettingsPreferences.isSttDebugRecord(context))
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("语音转文本", style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .settingsVerticalScroll()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // 读屏版语音设置精简（2026-12-20 定）：只保留语音转文本开关、中文识别模型、
            // 按住空格时长、录音提示音/震动、自动加标点、蓝牙耳机麦克风。
            // 英文语音、录音转文字、在线校正/API 密钥、在读语音、屏蔽外放音、隔空输入、
            // 按设备推荐配置都不再显示，默认值调好，用户不用逐项设置、也不会误改。
            var sttEnabled by remember { mutableStateOf(SettingsPreferences.isSttEnabled(context)) }
            SettingsSection(title = "语音输入") {
                SettingsToggleItem(icon = Icons.TwoTone.GraphicEq, title = "语音转文本",
                    subtitle = if (sttEnabled) "按住空格说话，抬手转成文字上屏"
                        else "关着时按住空格不能说话",
                    checked = sttEnabled, onCheckedChange = { sttEnabled = it; SettingsPreferences.setSttEnabled(context, it) })
                if (sttEnabled) {
                    // 蓝牙耳机麦克风保留（用户定）：默认关，用手机麦克风。开着但没连耳机时
                    // 自动回退手机麦，不用手动关。每次按住说话不播报用哪支麦（太吵），
                    // 只在这里拨开关时朗读一次：拨开先探测连没连带通话麦的耳机（A2DP 不算）。
                    var bluetoothMic by remember { mutableStateOf(SettingsPreferences.isSttBluetoothMic(context)) }
                    var bluetoothMicAnnouncement by remember { mutableStateOf<String?>(null) }
                    val settingsView = LocalView.current
                    SettingsToggleItem(icon = Icons.TwoTone.RecordVoiceOver, title = "用蓝牙耳机的麦克风",
                        subtitle = "连着蓝牙耳机时用耳机麦克风；没连时自动用手机麦克风",
                        checked = bluetoothMic, onCheckedChange = { checked ->
                            bluetoothMic = checked
                            SettingsPreferences.setSttBluetoothMic(context, checked)
                            val announcement = BluetoothMicRoute.toggleAnnouncement(
                                checked, checked && BluetoothMicRoute.hasHeadsetMic(context))
                            bluetoothMicAnnouncement = announcement
                            settingsView.announceForAccessibility(announcement)
                        })
                    // 刚朗读的那句也留一行可见文字，读屏摸回来、明眼人看的都是同一句。
                    bluetoothMicAnnouncement?.let { announcement ->
                        Text(announcement,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    // 按住空格时长：和读屏打字设置里同一项（spaceVoiceHoldMs）。
                    var holdMs by remember {
                        mutableStateOf(com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.read(context).spaceVoiceHoldMs)
                    }
                    SettingsItem(icon = Icons.TwoTone.Tune, title = "按住空格时长",
                        subtitle = "按住空格 ${holdMs / 1000f} 秒后震动并响提示音，开始录音；点这里换时长",
                        status = "${holdMs / 1000f} 秒",
                        onClick = {
                            val next = when (holdMs) { 500 -> 1000; 1000 -> 1500; 1500 -> 2000; else -> 500 }
                            holdMs = next
                            val prefs = com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.read(context)
                            prefs.copy(spaceVoiceHoldMs = next).save(context)
                        })
                    // 录音提示音/震动：跟键盘触摸音效同一设置，不另设开关。
                    var soundVibration by remember {
                        mutableStateOf(SettingsPreferences.isSoundEnabled(context) ||
                            SettingsPreferences.isVibrationEnabled(context))
                    }
                    SettingsToggleItem(icon = Icons.TwoTone.GraphicEq, title = "录音提示音和震动",
                        subtitle = "开始录音响一声并震动，结束再响一声短的；和键盘音效是同一个设置",
                        checked = soundVibration, onCheckedChange = {
                            soundVibration = it
                            SettingsPreferences.setSoundAndVibrationEnabled(context, it)
                        })
                }
            }

            SettingsSection(title = "语音标点") { SpeechPunctuationSettings(simple = true) }

            // 数字转阿拉伯数字：第三版精简时被隐藏，第四版恢复并默认开（说一千元出 1000 元）。
            SettingsSection(title = "数字") { SpeechNumberSettings() }

            // 评分节放数字之后独立成节，不插在标点与数字之间。
            HotwordScoreSection()

            // 第三十一版：联网开关搬到模型管理页顶部、模型管理入口只留设置首页系统组，
            // 本页不再放这两行；下面语音包下载时联网关着会弹框，文案指向系统 › 模型管理。

            if (OfflineAsrSettings.isSupported()) {
                OfflineAsrSettings.ModelSection()
            }

            // 第十九版排查日志：识别丢字判定都在日志里，可查看导出发给助手。
            SettingsSection(title = "排查日志") {
                // 日志开关（第十九版用户定）：测试排查时开，平时关着省电不写日志。
                var logEnabled by remember {
                    mutableStateOf(SettingsPreferences.isVerboseLoggingEnabled(context)) }
                SettingsToggleItem(icon = Icons.TwoTone.Tune, title = "记录日志",
                    subtitle = "测试排查识别丢字时打开，平时关着",
                    checked = logEnabled, onCheckedChange = {
                        logEnabled = it
                        SettingsPreferences.setVerboseLoggingEnabled(context, it)
                        com.kingzcheung.xime.util.FileLogger.setVerboseLoggingEnabled(it)
                        if (it) com.kingzcheung.xime.util.FileLogger.diagnostic(
                            "AsrDiag", "diagnostic logging on (settings)")
                    })
                SettingsItem(icon = Icons.TwoTone.Tune, title = "查看导出日志",
                    subtitle = "识别丢字的判定记录都在这里，可导出发给助手排查",
                    onClick = onNavigateToLogViewer)
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}



