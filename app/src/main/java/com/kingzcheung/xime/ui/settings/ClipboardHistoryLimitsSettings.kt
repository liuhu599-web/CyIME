package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.clipboard.ClipboardHistoryLimits
import com.kingzcheung.xime.clipboard.ClipboardImages
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.clipboard.ClipboardRetention
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 剪贴板历史的「数量上限」和「保留时间」：第二十七版用户明确保留数量上限，已有历史条数不清理不减少，
 * 这里只在用户自己改小并确认后才删。固定的和原分组里的不计入、不删除。
 * 「图片占用上限」入口已删，固定值见 clipboardImageCacheMb（不低于旧值，不因此清理已有图片）；
 * 「按类型清空」四按钮已删；第40版面板三点菜单与清空未收藏已删，删记录走长按菜单或顶栏多选批量删除。
 */
@Composable
internal fun ClipboardHistoryLimitsSetting() {
    val context = LocalContext.current
    val manager = remember(context) { ClipboardManager.getInstance(context) }
    val scope = rememberCoroutineScope()
    var limits by remember { mutableStateOf<ClipboardHistoryLimits?>(null) }
    var pending by remember { mutableStateOf<Pair<ClipboardHistoryLimits, Int>?>(null) }
    LaunchedEffect(manager) { limits = manager.historyLimits() }
    fun save(next: ClipboardHistoryLimits) {
        limits = next
        manager.setHistoryLimits(next)
    }
    fun choose(next: ClipboardHistoryLimits) {
        scope.launch {
            val removed = manager.removedBy(next)
            if (removed > 0) pending = next to removed else save(next)
        }
    }
    val shown = limits ?: ClipboardHistoryLimits(ClipboardRetention.DEFAULT_COUNT, ClipboardRetention.DEFAULT_DAYS)
    val images = remember(context) { ClipboardImages.getInstance(context) }
    val textCount by manager.unpinnedCount.collectAsState()
    var imageBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(images) { imageBytes = withContext(Dispatchers.IO) { runCatching { images.cacheUsedBytes() }.getOrNull() } }
    SettingsSection(title = "保存", searchKey = "历史记录", content = {
        Text(clipboardUsageLine(textCount, imageBytes), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp).testTag("clipboard-usage"))
        SettingsChoiceRow("数量上限", "超出时删最早的，固定和收藏的不算") {
            SettingsSegmented(ClipboardRetention.COUNT_OPTIONS, shown.maxCount, ::shortCountLabel, "clipboard-max-count",
                enabled = limits != null) { choose(shown.copy(maxCount = it)) }
        }
        SettingsChoiceRow("保留时间", "到期自动删，固定和收藏的保留") {
            SettingsSegmented(ClipboardRetention.DAY_OPTIONS, shown.keepDays, ClipboardRetention::daysLabel, "clipboard-keep-days",
                enabled = limits != null) { choose(shown.copy(keepDays = it)) }
        }
    })
    pending?.let { (next, removed) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("删掉 $removed 条记录？") },
            text = { Text("按新设置，较早的 $removed 条历史记录会被删掉，固定和收藏的保留。") },
            confirmButton = { Button(onClick = { pending = null; save(next) }) { Text("删除") } },
            dismissButton = { OutlinedButton(onClick = { pending = null }) { Text("取消") } },
        )
    }
}

/** 「保存」顶上那句：现在存了几条文字、图片占多大（还没读到就只说文字）。 */
internal fun clipboardUsageLine(textCount: Int, imageBytes: Long?): String {
    val text = "现在存着 ${textCount.coerceAtLeast(0)} 条未固定的文字"
    val mb = imageBytes ?: return text
    val size = if (mb >= 1024L * 1024 * 1024) "%.1f GB".format(mb / (1024.0 * 1024 * 1024))
        else "${(mb + 512 * 1024) / (1024 * 1024)} MB"
    return "$text，图片占 $size"
}

/** 分段按钮一格放得下的叫法：「1000」不带「条」，「不限」照旧。 */
private fun shortCountLabel(count: Int): String =
    if (count == ClipboardRetention.UNLIMITED) "不限" else count.toString()
