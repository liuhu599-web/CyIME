package com.kingzcheung.xime.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.ContentPaste
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.Person
import androidx.compose.material.icons.twotone.Palette
import androidx.compose.material.icons.twotone.Keyboard
import androidx.compose.material.icons.twotone.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.BackupManager
import com.kingzcheung.xime.settings.KeySettingsBackup
import com.kingzcheung.xime.settings.PortableBackup
import com.kingzcheung.xime.settings.PortableBackupIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备份与恢复：把设置导出为本地 zip，或从 zip 恢复。
 *
 * 文件位置完全由系统文件选择器决定，备份包不上传、不发送到其他地方。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSettingsContent(onBack: () -> Unit, @Suppress("UNUSED_PARAMETER") onOpenWebDav: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 和其他开关一样记住选择（以前只存在页面状态里，退出再进来就变回关）。
    var includePersonal by remember { mutableStateOf(BackupChoices.includePersonal(context)) }
    var includeClipboardHistory by remember { mutableStateOf(BackupChoices.includeClipboardHistory(context)) }
    // 当前操作（"export"/"import"）：loading 只出现在触发它的按钮上，其余按钮仅禁用
    var busyOp by remember { mutableStateOf<String?>(null) }
    val busy = busyOp != null
    var message by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<Pair<ByteArray, BackupManager.BackupPreview>?>(null) }
    var pendingKeyImport by remember { mutableStateOf<KeySettingsBackup.Plan?>(null) }
    var keyMessage by remember { mutableStateOf<String?>(null) }
    var pendingPortable by remember { mutableStateOf<PortableBackup.Plan?>(null) }
    var portableMessage by remember { mutableStateOf<String?>(null) }

    val keyExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "exportKeys"
        keyMessage = null
        scope.launch {
            keyMessage = runCatching { withContext(Dispatchers.IO) { KeySettingsBackup.exportTo(context, uri) } }
                .fold(
                    onSuccess = { it },
                    onFailure = { "导出失败：${it.message ?: "请检查所选位置后重试"}" },
                )
            busyOp = null
        }
    }

    val keyImport = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "readKeys"
        keyMessage = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { KeySettingsBackup.readFrom(context, uri) } }
                .onSuccess { pendingKeyImport = it }
                .onFailure { keyMessage = "无法导入：${it.message ?: "请检查文件后重试"}" }
            busyOp = null
        }
    }

    pendingKeyImport?.let { plan ->
        AlertDialog(
            onDismissRequest = { pendingKeyImport = null },
            title = { Text("恢复自定义按键") },
            text = { Text("将覆盖当前的自定义按键符号、滑动动作、符号栏及符号预设。词库、主题和其他设置不会改变。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingKeyImport = null
                    busyOp = "importKeys"
                    keyMessage = null
                    scope.launch {
                        keyMessage = runCatching { withContext(Dispatchers.IO) { KeySettingsBackup.apply(context, plan) } }
                            .fold(
                                onSuccess = { "自定义按键已恢复" },
                                onFailure = { "恢复失败：${it.message ?: "未知错误"}" },
                            )
                        busyOp = null
                    }
                }) { Text("覆盖并恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingKeyImport = null }) { Text("取消") } },
        )
    }

    fun portableOperation(operation: String, work: suspend () -> String?) {
        busyOp = operation
        portableMessage = null
        scope.launch {
            try {
                portableMessage = work()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val reason = e.message ?: "请检查文件后重试"
                portableMessage = if (operation == "merge") "未全部合并，已导入的内容会保留。$reason" else reason
            } finally { busyOp = null }
        }
    }

    val portableExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) portableOperation("writeJson") {
            withContext(Dispatchers.IO) { PortableBackupIO.export(context, uri, includePersonal) }
        }
    }
    val portableImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) portableOperation("readJson") {
            pendingPortable = withContext(Dispatchers.IO) { PortableBackupIO.read(context, uri) }
            null
        }
    }

    pendingPortable?.let { plan ->
        PortableMergeDialog(plan, onDismiss = { pendingPortable = null }) { selected ->
            pendingPortable = null
            portableOperation("merge") { withContext(Dispatchers.IO) { PortableBackupIO.merge(context, selected) } }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "export"
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { BackupManager.exportTo(context, uri, includePersonal, includeClipboardHistory) }
            busyOp = null
            message = result.fold(
                onSuccess = { "备份已导出。" + it.summary() },
                onFailure = { "导出失败：${it.message ?: "未知错误"}" }
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "import"
        message = null
        scope.launch {
            // 先认是不是那两种 JSON 备份：循环读满，不限 64 KB（12-13 P0 排查：大一点的按键/跨端备份以前认不出）。
            val jsonKind = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input -> BackupManager.probeJsonBackupKind(input) }
                }.getOrNull()
            }
            if (jsonKind == KeySettingsBackup.FORMAT) {
                val keyResult = runCatching { withContext(Dispatchers.IO) { KeySettingsBackup.readFrom(context, uri) } }
                busyOp = null
                keyResult.fold(
                    onSuccess = {
                        pendingKeyImport = it
                        message = "已识别为「自定义按键备份」，确认后将仅恢复按键配置"
                    },
                    onFailure = {
                        message = "所选文件是「自定义按键备份」，但无法导入：${it.message ?: "请检查文件后重试"}"
                    }
                )
                return@launch
            }
            if (jsonKind == BackupManager.PORTABLE_JSON_KIND) {
                val portableResult = runCatching { withContext(Dispatchers.IO) { PortableBackupIO.read(context, uri) } }
                busyOp = null
                portableResult.fold(
                    onSuccess = {
                        pendingPortable = it
                        message = "已识别为「跨端备份（JSON）」，请选择要合并的项"
                    },
                    onFailure = {
                        message = "所选文件是「跨端备份（JSON）」，但无法导入：${it.message ?: "请检查文件后重试"}"
                    }
                )
                return@launch
            }
            val result = withContext(Dispatchers.IO) { BackupManager.readBackup(context, uri) }
            busyOp = null
            result.fold(
                onSuccess = { bytes ->
                    // 第38版恢复前预检：清单、条数、大小、校验先摆出来，校验不过不给确认。
                    pendingImport = bytes to BackupManager.inspectBackup(bytes)
                },
                onFailure = { message = "无法导入：${it.message ?: "未知错误"}" }
            )
        }
    }

    pendingImport?.let { (bytes, preview) ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("从备份恢复") },
            text = { Text("备份里的设置和词库会覆盖现在的，剪贴板记录和打字统计会合并。" + preview.summary()) },
            confirmButton = {
                TextButton(enabled = preview.problems.isEmpty(), onClick = {
                    pendingImport = null
                    busyOp = "import"
                    message = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { BackupManager.importBackup(context, bytes) }
                        busyOp = null
                        message = result.fold(
                            onSuccess = { "恢复完成，设置已生效。模型本体不在备份里，如还没下载请到模型页重新下载" },
                            onFailure = { "恢复失败：${it.message ?: "未知错误"}" }
                        )
                    }
                }) { Text("覆盖并恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("取消") } }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("备份与恢复") },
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
                .padding(horizontal = 16.dp)
                .settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsSection(
                title = "备份内容",
                content = {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Person,
                        title = "包含词库和学习记录",
                        subtitle = "自造词、词频、个人词库和语音自学习词库",
                        checked = includePersonal,
                        onCheckedChange = { includePersonal = it; BackupChoices.setIncludePersonal(context, it) }
                    )
                    SettingsToggleItem(
                        icon = Icons.TwoTone.ContentPaste,
                        title = "包含剪贴板历史",
                        subtitle = "没固定的剪贴板记录也备份",
                        checked = includeClipboardHistory,
                        onCheckedChange = { includeClipboardHistory = it; BackupChoices.setIncludeClipboardHistory(context, it) }
                    )
                    Text(
                        text = "完整备份包含设置、词库、学习记录（含语音自学习）和剪贴板历史，两个开关默认打开。不含插件、图片和密码；不含语音等模型本体，换机或重装后需到模型页重新下载。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    )
                }
            )

            SettingsSection(
                title = "手机备份（ZIP）",
                content = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = {
                                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                                    exportLauncher.launch("离线输入法-备份-$date.zip")
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                enabled = !busy
                            ) {
                                BusyIcon(busyOp == "export") {
                                    Icon(Icons.TwoTone.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Text("导出备份", modifier = Modifier.padding(start = 6.dp))
                            }
                            OutlinedButton(
                                // 不按类型过滤：别处传来的 zip 可能被标成 application/x-zip-compressed 等别的类型，
                                // 在选择器里会变灰选不了；是不是 CyIME 备份由 readBackup 看内容判断。
                                onClick = { importLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                enabled = !busy
                            ) {
                                BusyIcon(busyOp == "import") {
                                    Icon(Icons.TwoTone.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Text("从备份恢复", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        Text(
                            text = "备份只存到你选的位置，不上传。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        message?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )

            // 第二十七版用户定：备份只留本地导出/导入。「自定义按键备份」「跨端备份（JSON）」导出入口已删
            // （旧文件仍可从上面的「从备份恢复」选进来识别）；「云端 / WebDAV 云端备份」整组删，
            // 云端上传/恢复/删除入口不再出现，WebDavSettings 页也已改停用说明，底层 WebDavBackup 已封死。
        }
    }
}

@Composable
internal fun PortableMergeDialog(plan: PortableBackup.Plan, onDismiss: () -> Unit, onMerge: (PortableBackup.Plan) -> Unit) {
    var input by remember(plan) { mutableStateOf(plan.hasInput) }
    var display by remember(plan) { mutableStateOf(plan.hasDisplay) }
    var personal by remember(plan) { mutableStateOf(plan.hasPersonal) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("合并跨端备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("只更新选中的项目。本机布局、账号和剪贴板保持不变。")
                if (plan.hasInput) SettingsToggleItem(
                    icon = Icons.TwoTone.Keyboard, title = "输入偏好",
                    subtitle = "应用备份中兼容的输入设置", checked = input, onCheckedChange = { input = it })
                if (plan.hasDisplay) SettingsToggleItem(
                    icon = Icons.TwoTone.Palette, title = "外观与显示",
                    subtitle = "应用兼容的主题和候选样式", checked = display, onCheckedChange = { display = it })
                if (plan.hasPersonal) {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Person, title = "个人数据",
                        subtitle = "合并词库、短语和记忆", checked = personal, onCheckedChange = { personal = it })
                    Text("拼音词库 ${plan.cells.size} 个，短语 ${plan.phrases.size} 条，选词库 ${plan.databases.size} 个。")
                    if (plan.learning != null) Text("重复的联想记录取较高次数。")
                }
                if (plan.skipped > 0) Text("将跳过 ${plan.skipped} 项不兼容或已停用的内容。")
            }
        },
        confirmButton = {
            TextButton(enabled = input || display || personal, onClick = { onMerge(plan.select(input, display, personal)) }) {
                Text("合并")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun BusyIcon(busy: Boolean, icon: @Composable () -> Unit) {
    if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) else icon()
}

/** 备份页记住的选项。 */
internal object BackupChoices {
    const val KEY_INCLUDE_PERSONAL = "backup_include_personal"
    fun includePersonal(context: android.content.Context): Boolean =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_INCLUDE_PERSONAL, true)
    fun setIncludePersonal(context: android.content.Context, include: Boolean) {
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).edit()
            .putBoolean(KEY_INCLUDE_PERSONAL, include).apply()
    }

    /** 「包含剪贴板历史」第38版起默认开（完整备份口径）；固定和分组的记录不看它，总会备份，密码记录永不带。 */
    const val KEY_INCLUDE_CLIPBOARD_HISTORY = "backup_include_clipboard_history"
    fun includeClipboardHistory(context: android.content.Context): Boolean =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_INCLUDE_CLIPBOARD_HISTORY, true)
    fun setIncludeClipboardHistory(context: android.content.Context, include: Boolean) {
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).edit()
            .putBoolean(KEY_INCLUDE_CLIPBOARD_HISTORY, include).apply()
    }
}
