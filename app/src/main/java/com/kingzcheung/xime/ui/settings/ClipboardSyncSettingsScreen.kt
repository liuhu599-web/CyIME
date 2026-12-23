package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「剪贴板同步」第二十七版已删（用户定）：入口和子项（扫码连接、跨网络网盘同步、同步服务选择、
 * WebDAV 同步入口、拉取间隔）都不再出现，读取处 SettingsPreferences.isClipboardSyncEnabled 强制关，
 * 同步引擎不再启动。这一页只剩停用说明，防旧搜索词条/路由跳进来时无处可去；
 * 路由与搜索索引在共用文件里，由父级统一清理。
 * WebDAV 账号与云端备份是另一条线（备份与恢复 › WebDAV 同步与备份），不受影响、没有动。
 * 导出/导入剪贴板保留在本文件下方，入口在剪贴板设置页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardSyncSettingsContent(
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onNavigateToPlugins: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenWebDav: () -> Unit = {},
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("剪贴板同步") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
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
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                .settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsSection(title = "剪贴板同步", content = {
                Text(
                    "剪贴板同步已停用，剪贴板只保存在本机。导出、导入在剪贴板设置里；" +
                        "云备份已停用，备份只留本地，在「备份与恢复」里导出、导入。",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            })
        }
    }
}

/**
 * 实际在用的同步插件（旧逻辑，同步已强制关、引擎不再启动）：偏好的插件不可用（或没选）时用第一个已启用的。
 * 保留给现有测试与底层代码，界面上不再出现。
 */
internal fun <T> effectiveClipboardSyncPlugin(available: List<Pair<String, T>>, preferredId: String): Pair<String, T>? =
    available.firstOrNull { it.first == preferredId } ?: available.firstOrNull()

/**
 * 把剪贴板文字记录导出成用户自己保存的文件（TXT / JSON；第二十七版删 Markdown 导出，旧 Markdown 文件仍可导入），经系统的保存窗口；
 * 图片不导出。固定内容默认包含，可关掉。只在用户点「导出」时读一次数据库。
 */
@Composable
internal fun ClipboardExportSetting() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf(com.kingzcheung.xime.clipboard.ClipboardExportFormat.TXT) }
    var includePinned by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun export(uri: android.net.Uri?) {
        if (uri == null) return
        busy = true; message = null
        scope.launch {
            val chosen = format
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val items = com.kingzcheung.xime.clipboard.ClipboardExport.order(
                        com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).exportItems(), includePinned)
                    val groups = com.kingzcheung.xime.clipboard.ClipboardGroupStore.getInstance(context).state.value
                    context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use {
                        com.kingzcheung.xime.clipboard.ClipboardExport.write(items, chosen, it, now) { item ->
                            groups.groupOf("text:${item.id}")?.name
                        }
                    }
                    items.size
                }
            }
            busy = false
            message = result.fold({ "已导出 $it 条" }, { "导出失败：${it.message ?: "未知错误"}" })
        }
    }
    val formats = com.kingzcheung.xime.clipboard.ClipboardExportFormat.entries
        .filter { it != com.kingzcheung.xime.clipboard.ClipboardExportFormat.MD }
    val launchers = formats.associateWith { f ->
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument(f.mimeType)) { uri -> export(uri) }
    }
    // 12-07：原来是一整组（三个格式单选 + 一个开关 + 一个按钮）。改成一行，点了再在对话框里选格式。
    var choosing by remember { mutableStateOf(false) }
    SettingsItem(
        icon = Icons.TwoTone.Upload,
        title = "导出剪贴板",
        subtitle = message ?: if (busy) "正在导出…" else "存成 TXT 或 JSON 文件，不含图片",
        onClick = { if (!busy) choosing = true },
    )
    if (choosing) androidx.compose.material3.AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("导出剪贴板") },
        text = {
            Column {
                Text("格式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp))
                SettingsSegmented(formats, format,
                    { it.label }, "clipboard-export-format", key = { it.extension }) { format = it }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp)
                    .selectable(includePinned, role = androidx.compose.ui.semantics.Role.Checkbox) { includePinned = !includePinned }
                    .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = includePinned, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Text("包含固定内容", style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                choosing = false
                launchers.getValue(format).launch(com.kingzcheung.xime.clipboard.ClipboardExport.fileName(format, System.currentTimeMillis()))
            }, modifier = Modifier.testTag("clipboard-export")) { Text("导出") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { choosing = false }) { Text("取消") }
        },
    )
}

/**
 * 把导出的剪贴板文件（TXT / JSON，旧版导出的 Markdown 也认）导回来，经系统的打开窗口；只在用户点按钮时读一次文件。
 * 已有的记录不重复加；JSON 和 Markdown 保留固定、编码和原分组标记，TXT 只有文字，导成历史记录。
 */
@Composable
internal fun ClipboardImportSetting() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            check(out.size() <= com.kingzcheung.xime.clipboard.ClipboardImport.MAX_FILE_BYTES) { "文件太大" }
                        }
                        out.toByteArray()
                    }
                    val clips = com.kingzcheung.xime.clipboard.ClipboardImport.parse(bytes.decodeToString())
                    com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).importItems(clips)
                }
            }
            busy = false
            message = result.fold({ it.message }, { "导入失败：${it.message ?: "未知错误"}" })
        }
    }
    // 12-07：原来是一整组带说明和大按钮；改成一行，点了直接选文件。
    SettingsItem(
        icon = Icons.TwoTone.Download,
        title = "导入剪贴板",
        subtitle = message ?: if (busy) "正在导入…" else "选导出过的文件，已有的不会重复",
        onClick = { if (!busy) launcher.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
    )
}
