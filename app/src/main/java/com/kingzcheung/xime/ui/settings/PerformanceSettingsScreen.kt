package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.BatterySaver
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.runtime.adaptation.CpuBenchmarkRunner
import com.kingzcheung.xime.runtime.adaptation.CpuMeasurement
import com.kingzcheung.xime.runtime.adaptation.PerformanceTier
import com.kingzcheung.xime.runtime.adaptation.PerformanceTiers
import com.kingzcheung.xime.settings.PerformanceProfile
import com.kingzcheung.xime.settings.SettingsPreferences

internal val tierNames = mapOf(PerformanceTier.HIGH to "高配", PerformanceTier.MEDIUM to "中配", PerformanceTier.LOW to "低配")

private fun idleLabel(minutes: Int) = if (minutes == 0) "永不" else "$minutes 分钟"

/** 「自动」那一行：选哪档，卡在内存或还没测时括号里写一句。（按设备推荐页还在用，保留。） */
internal fun autoLine(verdict: PerformanceTiers.Verdict, memoryBytes: Long?): String {
    val reason = when (verdict.limit) {
        PerformanceTiers.Limit.UNMEASURED -> "CPU 未测"
        PerformanceTiers.Limit.MEMORY -> memoryBytes?.let {
            if (it < PerformanceTiers.LOW_MEMORY_BYTES) "内存不到 4 GB" else "内存不到 8 GB"
        }
        PerformanceTiers.Limit.CPU, PerformanceTiers.Limit.UNKNOWN -> null
    }
    return "按本机配置选：" + tierNames.getValue(verdict.tier) + (reason?.let { " ($it)" } ?: "")
}

private fun msText(ns: Long) = "%.1f ms".format(ns / 1_000_000.0)

/**
 * 「CPU 实测」那一行的说明（按设备推荐页还在用，保留）：测出来的耗时，分档线定了时前面写算力够哪一档。
 * 没测成写原因；以前测过、这次重测没测成，保留上次的数，后面写这次为什么没测。
 */
internal fun cpuLine(measurement: CpuMeasurement?, skipped: CpuBenchmarkRunner.Skip?, running: Boolean,
    retested: Boolean = false): String {
    val why = when (skipped) {
        CpuBenchmarkRunner.Skip.KEYBOARD -> "键盘开着"
        CpuBenchmarkRunner.Skip.POWER_SAVE -> "省电模式开着"
        CpuBenchmarkRunner.Skip.THERMAL -> "设备发热"
        CpuBenchmarkRunner.Skip.UNSUPPORTED -> "本机不支持"
        null -> null
    }
    return when {
        running -> "测试中…"
        measurement != null -> listOfNotNull(PerformanceTiers.cpuTier(measurement)?.let { tierNames.getValue(it) },
            "单线程 ${msText(measurement.singleNs)}", "双线程 ${msText(measurement.dualNs)}",
            why?.let { "没重测：$it" } ?: "刚重测".takeIf { retested }).joinToString(" · ")
        else -> "未测" + (why?.let { "：$it" } ?: "")
    }
}

/** 点「重测」没测成时弹的一句（#268：以前没测成只是副标题不变，像点了没反应）。 */
internal fun cpuSkipToast(skipped: CpuBenchmarkRunner.Skip): String = when (skipped) {
    CpuBenchmarkRunner.Skip.KEYBOARD -> "键盘开着，收起键盘再点重测"
    CpuBenchmarkRunner.Skip.POWER_SAVE -> "省电模式开着，测出来会偏低，关掉后再点重测"
    CpuBenchmarkRunner.Skip.THERMAL -> "设备过热，系统在降频，凉下来再点重测"
    CpuBenchmarkRunner.Skip.UNSUPPORTED -> "本机测不了 CPU"
}

/**
 * 性能与省电（第二十七版精简，用户定）：
 * - 档位预设（自动/高/中/低/自定义，一点改多项）删入口，固定均衡：没设过时语音二次校正空闲 5 分钟、
 *   语音模型空闲 10 分钟释放（中配值，读取处 SettingsPreferences.getSttRefinerIdleMinutes /
 *   getSttEngineIdleMinutes 落默认）；按键动效/炫光等有各自设置页，不在这里被一键改掉。
 * - CPU 实测、开销明细、本机配置行、配置高低刻度删（纯展示/跑分，读屏用不上，进页面也不再自动测 CPU）。
 * - 「按设备推荐配置」入口本页早已没有（第二十三版），不恢复。
 * - 保留两组空闲释放单选：真影响下次说话要不要重新加载模型（识别起步速度）和模型占内存多久
 *   （常驻约几百 MB、进程被系统清理的概率），是真取舍；二次校正只在两遍识别模型时出现。
 * - 保留「防止被系统清理」：小米/vivo/OPPO/华为/荣耀会杀后台输入法，带去系统白名单真有用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerformanceSettingsContent(onBack: () -> Unit, @Suppress("UNUSED_PARAMETER") onOpenSetupGuide: (() -> Unit)? = null) {
    val context = LocalContext.current
    // 只在小米、vivo、OPPO、华为、荣耀上有（其余为 null）；读系统属性，进页面算一次。
    val backgroundSteps = remember {
        com.kingzcheung.xime.platform.OemBackgroundGuide.steps(
            com.kingzcheung.xime.platform.AndroidPlatform.vendor, com.kingzcheung.xime.platform.AndroidPlatform.rom)
    }
    // 语音关着时不开麦，模型不加载：两个语音单选不显示（存的值不变）。
    val speech = remember { SettingsPreferences.isSttEnabled(context) }
    // 二次校正只有「两遍识别」的语音模型才有；所有语言都只用一个模型时这一项不起作用，就不显示，存的值不变。
    // remember 不放在 && 短路后面（1.16.11 手写闪退同类），先无条件算，再和 speech 相与。
    val anyTwoPassModel = remember {
        runCatching {
            val models = com.kingzcheung.xime.speech.AsrModelManager(context)
            com.kingzcheung.xime.settings.InputLanguage.speech.any { language ->
                models.getSelectedModelId(language) in setOf(com.kingzcheung.xime.speech.SpeechModelCatalog.TWO_PASS,
                    com.kingzcheung.xime.speech.SpeechModelCatalog.ZIPFORMER_TWO_PASS)
            }
        }.getOrDefault(true)
    }
    val hasSecondPass = speech && anyTwoPassModel
    var refinerMinutes by remember { mutableIntStateOf(SettingsPreferences.getSttRefinerIdleMinutes(context)) }
    var engineMinutes by remember { mutableIntStateOf(SettingsPreferences.getSttEngineIdleMinutes(context)) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("性能与省电") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface),
            )
        },
    ) { padding ->
        val listState = rememberSettingsSearchListState()
        LazyColumn(modifier = Modifier.settingsGutterScroll(listState).fillMaxSize().padding(padding).padding(horizontal = 16.dp), state = listState,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // 小米、vivo、OPPO、华为、荣耀会把后台的输入法也杀掉（OPPO 划掉卡片就停），带用户去系统白名单页，见 OemBackgroundGuide。
            backgroundSteps?.let { steps ->
                item {
                    SettingsSection(title = "后台") {
                        SettingsItem(icon = Icons.TwoTone.BatterySaver, title = "防止被系统清理", subtitle = steps,
                            onClick = { com.kingzcheung.xime.platform.OemBackgroundGuide.open(context) }, showArrow = true)
                    }
                }
            }
            if (speech) item {
                SettingsSection(title = "明细") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (hasSecondPass) {
                            IdleLevelSlider("语音二次校正空闲后释放", refinerMinutes,
                                "释放后再用时稍慢",
                                "speech-refiner-idle-slider") {
                                refinerMinutes = it
                                SettingsPreferences.setSttIdleLadder(context, it, engineMinutes)
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        }
                        IdleLevelSlider("语音模型空闲后全部释放", engineMinutes,
                            "“永不”最快，但最占内存",
                            "speech-engine-idle-slider",
                            neverWarning = "语音模型会一直占着内存。内存紧张时系统会自动卸掉，下次按麦克风要先重新加载，打字不受影响。") {
                            engineMinutes = it
                            SettingsPreferences.setSttIdleLadder(context, refinerMinutes, it)
                        }
                    }
                }
            }
            item {
                Text(if (speech) "下次说话时生效。"
                    else "语音转文本关着，语音模型空闲释放不用设置。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 24.dp))
            }
        }
    }
}

@Composable
internal fun RowDivider() = HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 0.5.dp,
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

@Composable
internal fun TierRow(title: String, subtitle: String, selected: Boolean, enabled: Boolean = true, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
        .padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
            RadioButton(selected = selected, onClick = null, enabled = enabled || selected)
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val idleLevels = PerformanceProfile.idleLevels

@Composable
private fun IdleLevelSlider(
    title: String, minutes: Int, description: String, tag: String,
    /** 选到“永不”时在单选下面用醒目色写的提醒；null 不写。 */
    neverWarning: String? = null,
    onChoose: (Int) -> Unit,
) {
    // 读屏版：滑杆改档位单选，一档一行（1/5/10/30/60 分钟、永不）。旧值不在档上时按最接近档显示，点选才改。
    val shown = idleLevels[PerformanceProfile.idleLevelIndex(minutes)]
    Column(Modifier.settingsSearchAnchor(title, bleed = 16.dp, bleedVertical = 4.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        idleLevels.forEach { level ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected = level == shown, role = Role.RadioButton) {
                    if (level != minutes) onChoose(level)
                }
                .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = level == shown, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text(idleLabel(level))
            }
        }
        if (shown == 0 && neverWarning != null) {
            Text(neverWarning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp).testTag("$tag-never-warning"))
        }
    }
}

/**
 * 一行文字挤在一起时的排法，返回每个文字放第几行（0 或 1），必要时改 [lefts]。
 * 原来给档位刻度条用，刻度条已删；函数保留给现有测试与别处复用。
 */
internal fun staggerLabels(lefts: IntArray, widths: IntArray, width: Int, gap: Int): IntArray {
    val rows = IntArray(lefts.size)
    val rowEnds = mutableListOf<Int>()
    for (index in lefts.indices.sortedBy { lefts[it] }) {
        var row = rowEnds.indexOfFirst { lefts[index] >= it + gap }
        if (row < 0 && rowEnds.size < 2) {
            row = rowEnds.size
            rowEnds += 0
        } else if (row < 0) {
            row = rowEnds.indices.minBy { rowEnds[it] }
            lefts[index] = minOf(rowEnds[row] + gap, width - widths[index]).coerceAtLeast(0)
        }
        rows[index] = row
        rowEnds[row] = lefts[index] + widths[index]
    }
    return rows
}
