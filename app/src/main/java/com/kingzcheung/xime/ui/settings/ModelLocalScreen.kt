package com.kingzcheung.xime.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.twotone.CloudDownload
import androidx.compose.material.icons.twotone.Tune
import androidx.compose.material.icons.twotone.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.model.DownloadRegion
import com.kingzcheung.xime.model.ModelDownloadPhase
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.modelDownloadPhaseButtonText
import com.kingzcheung.xime.model.modelDownloadProgressButtonDescription
import com.kingzcheung.xime.model.modelDownloadRowDescription
import com.kingzcheung.xime.model.modelDownloadSentenceBlockedReason
import com.kingzcheung.xime.model.modelDownloadStartButtonDescription
import com.kingzcheung.xime.model.modelDownloadStartButtonText
import com.kingzcheung.xime.model.modelDownloadStatusText
import com.kingzcheung.xime.model.modelDownloadTapProgressText
import com.kingzcheung.xime.model.modelDownloadFormatBytes
import com.kingzcheung.xime.model.ModelManagementPlan
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.SpeechPlanner
import com.kingzcheung.xime.viewmodel.ModelItemState
import com.kingzcheung.xime.viewmodel.PendingReplace
import com.kingzcheung.xime.viewmodel.ModelManagementViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 模型管理入口行（第三十一版起只在设置首页系统组一处，语音转文本页的同名入口已删）：
 * 副标题实时算已下载个数和总大小（含已停用旧模型），算不到就不写数字。
 */
@Composable
internal fun ModelManagementEntryRow(onClick: () -> Unit) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var tick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    LaunchedEffect(tick) {
        summary = withContext(Dispatchers.IO) {
            runCatching { com.kingzcheung.xime.model.ModelManager.installedModelSummary(context) }.getOrNull()
        }
    }
    SettingsItem(
        icon = Icons.TwoTone.CloudDownload,
        title = "模型管理",
        subtitle = ModelManagementPlan.entrySubtitle(summary?.first, summary?.second),
        onClick = onClick,
        showArrow = true,
        searchKey = "模型管理",
    )
}

/**
 * 模型管理全量页（第二十八版）：语音模型 Paraformer/SenseVoice/X-ASR、整句三档全列，
 * 每行名称用途、大小、状态（当前选用/已下载/未下载/下载中百分比）+ 文字大按钮下载/选用/删除；
 * 白名单外已装旧模型单独「已停用的旧模型」组只给删除。第三十二版：下载按钮原地变
 * 下载中百分之几/校验中/安装中不丢焦点，行语义合并名称大小状态，播报走
 * ModelManager 持久事件 + announceForAccessibility，不靠列表顶部 live region。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelLocalContent(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: ModelManagementViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var pendingDelete by remember { mutableStateOf<ModelItemState?>(null) }
    var pendingLegacyDelete by remember { mutableStateOf<ModelManagementPlan.LegacyModelItem?>(null) }
    var pendingUnknownDelete by remember { mutableStateOf<ModelItemState?>(null) }
    var pendingDownload by remember { mutableStateOf<ModelItemState?>(null) }
    // 自动更新开关显示偏好本身：联网关着时偏好照样开着，副标题写明现在不更新。
    var autoUpdate by remember {
        mutableStateOf(com.kingzcheung.xime.model.ModelAutoUpdater.isPreferenceEnabled(context))
    }
    // 联网总开关（第三十一版从语音转文本页搬到本页顶部）：同一偏好、同一门控，只搬 UI，默认关。
    var networkEnabled by remember { mutableStateOf(SettingsPreferences.isNetworkEnabled(context)) }
    val settingsView = LocalView.current
    var resumed by remember { mutableStateOf(false) }
    // 进页这一刻的播报序号水位：之前攒的不落盘播报（旧进度/校验）过期丢弃，
    // 落盘的完成/失败补播一次；进页之后的新播报照常念。
    val entryWatermark = rememberSaveable {
        com.kingzcheung.xime.model.ModelManager.downloadAnnouncements.value
            .maxOfOrNull { it.seq } ?: 0L
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumed = true
        networkEnabled = SettingsPreferences.isNetworkEnabled(context)
        autoUpdate = com.kingzcheung.xime.model.ModelAutoUpdater.isPreferenceEnabled(context)
        com.kingzcheung.xime.model.ModelManager
            .dropEphemeralDownloadAnnouncements(context, entryWatermark)
        viewModel.refreshDownloadedState()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        resumed = false
        // 离开/退后台：进度类播报过期丢弃，回来只补播完成/失败，不补念旧进度。
        com.kingzcheung.xime.model.ModelManager.dropEphemeralDownloadAnnouncements(context)
    }
    // 下载播报消费：只在页面前台逐条念，念完按序号清除，同一条不念两遍。
    // 多条排队时按字数留出念完的时间再念下一条，免得后一条把前一条冲掉。
    LaunchedEffect(resumed) {
        if (!resumed) return@LaunchedEffect
        com.kingzcheung.xime.model.ModelManager.downloadAnnouncements.collect { events ->
            val pending = events.sortedBy { it.seq }
                .filter { it.persistent || it.seq > entryWatermark }
            pending.forEachIndexed { index, event ->
                settingsView.announceForAccessibility(event.text)
                com.kingzcheung.xime.model.ModelManager
                    .ackDownloadAnnouncement(context, event.seq)
                if (index < pending.lastIndex) {
                    delay((event.text.length * 180L).coerceIn(900L, 6_000L))
                }
            }
        }
    }
    // 选用/删除/导入等操作结果同样走 announceForAccessibility，靠序号防重复念。
    var lastAnnouncedSeq by rememberSaveable { mutableStateOf(uiState.announcementSeq) }
    LaunchedEffect(resumed, uiState.announcementSeq) {
        val message = uiState.announcement
        if (resumed && message != null && uiState.announcementSeq > lastAnnouncedSeq) {
            lastAnnouncedSeq = uiState.announcementSeq
            settingsView.announceForAccessibility(message)
            viewModel.clearAnnouncement()
        }
    }

    // 下载联网门控前置：开关关着先提示并给「打开联网开关并下载」，不让用户点了没反应或只看到失败。
    fun requestDownload(item: ModelItemState) {
        if (networkEnabled) viewModel.downloadModel(item.model.id)
        else pendingDownload = item
    }

    pendingDownload?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDownload = null },
            title = { Text("联网开关关着") },
            text = { Text("下载「${item.model.name}」（${modelSizeText(item)}）要联网。打开本页上方的联网开关后开始下载，下完记得在本页上方把联网开关关掉。") },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("model-download-open-network"), onClick = {
                    pendingDownload = null
                    SettingsPreferences.setNetworkEnabled(context, true)
                    networkEnabled = true
                    settingsView.announceForAccessibility("联网开关已打开，开始下载，下完记得在本页上方关掉")
                    com.kingzcheung.xime.model.DefaultModelInstaller.start(context)
                    com.kingzcheung.xime.model.SentenceModelGuarantee.ensure(context)
                    viewModel.downloadModel(item.model.id)
                }) { Text("打开联网开关并下载") }
            },
            dismissButton = { TextButton(onClick = { pendingDownload = null }) { Text("取消") } },
        )
    }
    uiState.pendingReplace?.let { pending ->
        ModelReplaceUnknownDialog(pending, onConfirm = viewModel::confirmReplace, onDismiss = viewModel::dismissReplace)
    }
    pendingDelete?.let { item ->
        ModelDeleteDialog(
            item = item,
            extraNote = deleteExtraNote(item, uiState),
            onConfirm = {
                pendingDelete = null
                viewModel.deleteModel(item.model.id)
            },
            onDismiss = { pendingDelete = null },
        )
    }
    pendingLegacyDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingLegacyDelete = null },
            title = { Text("删除旧模型") },
            text = { Text("删除「${item.name}」？它已停用、现在用不上，删掉腾出 ${modelFormatSize(item.sizeBytes)}。只删模型文件，不影响词库和剪贴板，删除后不能恢复。") },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("model-legacy-delete-confirm"), onClick = {
                    pendingLegacyDelete = null
                    viewModel.deleteLegacyModel(item.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingLegacyDelete = null }) { Text("取消") } },
        )
    }
    pendingUnknownDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingUnknownDelete = null },
            title = { Text("删除文件") },
            text = { Text("删除 ${item.unknownFiles.joinToString("、")}？它不是离线输入法认得的版本，删除后不能恢复。") },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("model-unknown-delete-confirm"), onClick = {
                    pendingUnknownDelete = null
                    viewModel.deleteUnknownFiles(item.model.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingUnknownDelete = null }) { Text("取消") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("模型管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        val byId = uiState.models.associateBy { it.model.id }
        val speechItems = ModelManagementPlan.speechModelIds.mapNotNull { byId[it] }
        val sentenceItems = ModelManagementPlan.sentenceModelIds.mapNotNull { byId[it] }
        val downloadedIds = uiState.models.filter { it.isDownloaded }.map { it.model.id }.toSet()
        val unknownItems = uiState.models.filter { it.unknownFiles.isNotEmpty() }.distinctBy { it.unknownFiles }
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.settingsGutterScroll(listState)
                .fillMaxSize()
                .padding(padding)
                .testTag("model-local-list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 播报不占列表顶部：以前 live region 在这里，念不念得出来全看它在不在屏上，
            // 还把列表顶下去一截。状态在各行按钮和行文字里，播报走持久事件队列。
            item(key = "network-switch") {
                SettingsSection(title = "联网") {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Tune,
                        title = "联网开关",
                        subtitle = if (networkEnabled)
                            "开着：可以下载模型；下完请在本页关掉。关着时模型下载、更新、同步、在线翻译全不联网"
                        else
                            "关着：模型下载、更新、同步、在线翻译全不联网；要下载模型先打开本页这个开关，下完在本页关掉",
                        checked = networkEnabled,
                        onCheckedChange = { enabled ->
                            networkEnabled = enabled
                            SettingsPreferences.setNetworkEnabled(context, enabled)
                            settingsView.announceForAccessibility(
                                if (enabled) "联网开关已打开，可以下载模型，下完记得在本页关掉"
                                else "联网开关已关闭，不联网")
                            if (enabled) {
                                com.kingzcheung.xime.model.DefaultModelInstaller.start(context)
                                com.kingzcheung.xime.model.SentenceModelGuarantee.ensure(context)
                            }
                        },
                    )
                }
            }
            item(key = "speech-models") {
                SettingsSection(title = "语音模型") {
                    val manual = uiState.manualSpeechChoice
                    ModelSectionNote(
                        if (manual != null) "现在手动指定：${SpeechPlanner.label(manual)}。和语音转文本页的单选是同一设置。"
                        else "现在自动安排：按已下载的模型选最好的组合。点「选用」可以固定用某个模型。")
                    if (manual != null) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            OutlinedButton(onClick = viewModel::restoreAutoSpeech,
                                modifier = Modifier.heightIn(min = 52.dp).testTag("model-speech-auto")) {
                                Text("恢复自动")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (speechItems.isEmpty()) ModelSectionNote(
                        if (uiState.isLoading) "正在检查已下载的模型…" else "没有可管理的语音模型。")
                    speechItems.forEachIndexed { index, item ->
                        if (index > 0) ModelRowDivider()
                        SpeechModelRow(item, uiState, downloadedIds,
                            onDownload = { requestDownload(item) },
                            onChoose = { viewModel.chooseSpeechModel(item.model.id) },
                            onDelete = { pendingDelete = item })
                    }
                }
            }
            item(key = "sentence-models") {
                SettingsSection(title = "整句模型") {
                    ModelSectionNote("打字整句候选排序用，三档选一档生效。下载别的档，下好自动替换正在用的那一档。")
                    if (sentenceItems.isEmpty()) ModelSectionNote(
                        if (uiState.isLoading) "正在检查已下载的模型…" else "没有可管理的整句模型。")
                    sentenceItems.forEachIndexed { index, item ->
                        if (index > 0) ModelRowDivider()
                        SentenceModelRow(item, uiState, sentenceItems,
                            onDownload = { requestDownload(it) },
                            onChoose = { viewModel.chooseSentenceTier(item.model.id) },
                            onDelete = { pendingDelete = item })
                    }
                }
            }
            if (uiState.legacyModels.isNotEmpty()) item(key = "legacy-models") {
                SettingsSection(title = "已停用的旧模型") {
                    ModelSectionNote("旧版本下载的模型，现在用不上。删掉腾空间，只删模型文件，不影响词库和剪贴板。")
                    uiState.legacyModels.forEachIndexed { index, item ->
                        if (index > 0) ModelRowDivider()
                        LegacyModelRow(item, onDelete = { pendingLegacyDelete = item })
                    }
                }
            }
            if (unknownItems.isNotEmpty()) item(key = "unknown-files") {
                SettingsSection(title = "认不出版本的文件") {
                    unknownItems.forEachIndexed { index, item ->
                        if (index > 0) ModelRowDivider()
                        UnknownFileRow(item = item, onDelete = { pendingUnknownDelete = item })
                    }
                }
            }
            item(key = "model-auto-update") {
                SettingsSection(title = "自动更新") {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Update,
                        title = "自动更新模型",
                        subtitle = com.kingzcheung.xime.model.ModelAutoUpdater
                            .subtitle(autoUpdate, networkEnabled),
                        checked = autoUpdate,
                        onCheckedChange = { enabled ->
                            autoUpdate = enabled
                            com.kingzcheung.xime.model.ModelAutoUpdater.setEnabled(context, enabled)
                            settingsView.announceForAccessibility(
                                com.kingzcheung.xime.model.ModelAutoUpdater
                                    .toggleAnnouncement(enabled, networkEnabled))
                        },
                    )
                }
            }
            item(key = "model-source") {
                DownloadRegionSection(
                    region = uiState.downloadRegion,
                    detectedChina = uiState.detectedChina,
                    onRegion = viewModel::setDownloadRegion,
                )
            }
            item(key = "model-import") {
                ModelImportSection(
                    isImporting = uiState.isImporting,
                    onImportFiles = viewModel::importDocuments,
                    onImportFolder = viewModel::importTree,
                )
            }
            item(key = "model-note") {
                ModelSectionNote("模型在手机上运行，会耗电、发热。下载只走 HTTPS 并核对 SHA-256，校验不过不安装。")
            }
        }
    }
}

/** 删当前模型时确认框里的回退说明：语音回退自动/剩余模型，整句改用别的档或安装包自带。 */
private fun deleteExtraNote(
    item: ModelItemState,
    uiState: com.kingzcheung.xime.viewmodel.ModelManagementUiState,
): String? {
    val downloadedIds = uiState.models.filter { it.isDownloaded }.map { it.model.id }.toSet()
    ModelManagementPlan.deleteCurrentSpeechNote(item.model.id, uiState.currentSpeechIds, downloadedIds)
        ?.let { return it }
    if (item.model.id in ModelManagementPlan.sentenceModelIds &&
        uiState.activeSentenceTier == item.model.id) {
        val other = uiState.models.firstOrNull {
            it.model.id in ModelManagementPlan.sentenceModelIds &&
                it.model.id != item.model.id && it.isDownloaded
        }
        return if (other != null) "它正在用。删掉后整句模型改用「${other.model.name}」。"
        else "它正在用。删掉后改用安装包自带的整句模型。"
    }
    return null
}

/** 大小文字：已下载念实际占用，未下载念目录标的大小。 */
private fun modelSizeText(item: ModelItemState): String = when {
    item.isDownloaded && item.diskSize > 0 -> modelFormatSize(item.diskSize)
    item.model.resolvedVersion()?.size?.isNotBlank() == true -> item.model.resolvedVersion()!!.size
    else -> modelFormatSize(item.model.resolvedVersion()?.files?.sumOf { it.sizeBytes } ?: 0L)
}

/**
 * 状态文字：排队/下载中百分比/校验中/安装中/下载失败原因优先，
 * 其次当前选用 / 已下载 / 未下载（有断点写已下百分比，进程重启回来也看得见）。
 */
private fun modelStatusText(item: ModelItemState, current: Boolean): String {
    item.progress?.let { return modelDownloadStatusText(it) }
    (item.downloadState as? ModelDownloadState.Downloading)?.let {
        return "下载中 ${(it.progress.coerceIn(0f, 1f) * 100).toInt()}%"
    }
    return when {
        item.isDownloaded && current -> "当前选用"
        item.isDownloaded -> "已下载"
        item.resumePercent != null -> "未下载，已下${item.resumePercent}%，可继续下载"
        item.resumeBytes > 0 -> "未下载，已下 ${modelDownloadFormatBytes(item.resumeBytes)}，可继续下载"
        else -> "未下载"
    }
}

/** 下载失败过（细状态或旧状态任一说失败）：按钮写重试下载。 */
private fun modelDownloadFailed(item: ModelItemState): Boolean =
    item.progress?.phase == ModelDownloadPhase.FAILED ||
        item.downloadState is ModelDownloadState.Error

/**
 * 一行模型：名称、用途、大小·状态合并成一个读屏节点一次念完（按钮另算，不混进来），
 * 下载中下面一条视觉进度条（语义清掉，百分比已在合并描述和按钮描述里，不重复念），
 * 再下面一排文字大按钮。下载按钮原地变进度不换节点，读屏焦点不丢。
 */
@Composable
private fun ModelManageRow(
    item: ModelItemState,
    current: Boolean,
    extraDetail: String? = null,
    buttons: @Composable () -> Unit,
) {
    val progress = item.progress
    val error = progress?.takeIf { it.phase == ModelDownloadPhase.FAILED }?.message
        ?: (item.downloadState as? ModelDownloadState.Error)?.message
    val status = modelStatusText(item, current)
    val purpose = ModelManagementPlan.purposeOf(item.model.id, item.model.description)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("model-row:${item.model.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                contentDescription = modelDownloadRowDescription(
                    item.model.name, purpose, modelSizeText(item), status,
                    listOfNotNull(
                        item.installedVersion?.let { "版本 $it" },
                        error?.takeIf { !item.isDownloaded }?.let { "下载失败：$it" },
                        extraDetail,
                    ).joinToString("，").takeIf { it.isNotBlank() },
                )
            },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(item.model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(purpose, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${modelSizeText(item)} · $status" +
                (item.installedVersion?.let { " · 版本 $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium)
            if (error != null && !item.isDownloaded) {
                Text("下载失败：$error", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            extraDetail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (progress != null && progress.phase.isActive) {
            val percent = progress.percent
            if (percent != null) {
                LinearProgressIndicator(
                    progress = { percent.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                        .clearAndSetSemantics { }
                        .testTag("model-progress:${item.model.id}"),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                        .clearAndSetSemantics { }
                        .testTag("model-progress:${item.model.id}"),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}

/** 文字大按钮：可见文字短，读屏念全名。 */
@Composable
private fun ModelActionButton(
    text: String,
    description: String,
    tag: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val modifier = Modifier.heightIn(min = 52.dp).testTag(tag)
        .semantics { contentDescription = description }
    if (primary) {
        Button(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) {
            Text(text, color = if (danger && enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
        }
    }
}

@Composable
private fun SpeechModelRow(
    item: ModelItemState,
    uiState: com.kingzcheung.xime.viewmodel.ModelManagementUiState,
    downloadedIds: Set<String>,
    onDownload: () -> Unit,
    onChoose: () -> Unit,
    onDelete: () -> Unit,
) {
    val current = item.model.id in uiState.currentSpeechIds
    val choice = ModelManagementPlan.speechChoiceFor(item.model.id, downloadedIds)
    val view = LocalView.current
    val activeProgress = item.progress?.takeIf { it.phase.isActive }
    ModelManageRow(item, current,
        extraDetail = if (item.isDownloaded && choice == null)
            "选用它要先下载 Paraformer 和 SenseVoice，它跟在后面整句定稿。" else null) {
        when {
            // 下载和进行中是同一个按钮调用点，只换文字/描述/点击动作：
            // 节点不重建，读屏焦点留在原地，文字原地变下载中百分之几/校验中/安装中。
            activeProgress != null || !item.isDownloaded -> ModelActionButton(
                text = activeProgress?.let { modelDownloadPhaseButtonText(it) }
                    ?: modelDownloadStartButtonText(
                        modelDownloadFailed(item), item.resumePercent, item.resumeBytes),
                description = activeProgress?.let {
                    modelDownloadProgressButtonDescription(item.model.name, modelSizeText(item), it)
                } ?: modelDownloadStartButtonDescription(
                    item.model.name, modelSizeText(item), modelDownloadFailed(item),
                    item.resumePercent, item.resumeBytes),
                tag = "model-download:${item.model.id}", primary = true,
                onClick = {
                    // 进行中点按只朗读进度，不重复触发下载。
                    if (activeProgress != null) view.announceForAccessibility(
                        modelDownloadTapProgressText(item.model.name, activeProgress))
                    else onDownload()
                })
            else -> {
                if (choice != uiState.manualSpeechChoice) {
                    val label = when {
                        item.model.id == "sensevoice-multilingual-int8" &&
                            "paraformer-zh-en-int8" in downloadedIds -> "只用它"
                        current && uiState.manualSpeechChoice == null -> "固定选用"
                        else -> "选用"
                    }
                    ModelActionButton(text = label,
                        description = "$label「${item.model.name}」" +
                            (choice?.let { "，识别组合 ${SpeechPlanner.label(it)}" } ?: ""),
                        tag = "model-choose:${item.model.id}", enabled = choice != null,
                        primary = !current, onClick = onChoose)
                }
                ModelActionButton(text = "删除",
                    description = "删除「${item.model.name}」" + if (current) "，它正在用，删前会说明回退到哪" else "",
                    tag = "model-delete:${item.model.id}", danger = true, onClick = onDelete)
            }
        }
    }
}

@Composable
private fun SentenceModelRow(
    item: ModelItemState,
    uiState: com.kingzcheung.xime.viewmodel.ModelManagementUiState,
    sentenceItems: List<ModelItemState>,
    onDownload: (ModelItemState) -> Unit,
    onChoose: () -> Unit,
    onDelete: () -> Unit,
) {
    val active = uiState.activeSentenceTier == item.model.id
    val otherDownloaded = sentenceItems.any { it.model.id != item.model.id && it.isDownloaded }
    // 整句一次只能下一档：别的档在下时，这档下载入口置灰并写明原因。
    val blocking = sentenceItems.firstOrNull { it.model.id != item.model.id && it.isDownloading }
    val blockedReason = blocking?.let {
        modelDownloadSentenceBlockedReason(it.model.name, it.progress!!)
    }
    // 最后一档保留：轻量版只有这一档时不给删，写明原因，同行给下载别的档的入口（下好自动替换）。
    val lastTierKept = active && !otherDownloaded &&
        com.kingzcheung.xime.model.SentenceModelGuarantee.required()
    val view = LocalView.current
    val activeProgress = item.progress?.takeIf { it.phase.isActive }
    val extraDetail = listOfNotNull(
        if (lastTierKept)
            "这是手机上唯一的整句模型，删了长句打不准，所以保留。要换档就下载别的档，下好自动替换它。"
        else null,
        // 本档没下载又被别的档挡住时，原因写在行里，明眼人和读屏都看得见。
        if (!item.isDownloaded && !item.isDownloading) blockedReason else null,
    ).joinToString("").takeIf { it.isNotBlank() }
    ModelManageRow(item, active, extraDetail = extraDetail) {
        when {
            // 同语音行：下载/进行中同一个按钮调用点原地变文字，焦点不丢；
            // 别的档在下时置灰，原因在描述和行文字里都写明。
            activeProgress != null || !item.isDownloaded -> ModelActionButton(
                text = activeProgress?.let { modelDownloadPhaseButtonText(it) }
                    ?: modelDownloadStartButtonText(
                        modelDownloadFailed(item), item.resumePercent, item.resumeBytes),
                description = activeProgress?.let {
                    modelDownloadProgressButtonDescription(item.model.name, modelSizeText(item), it)
                } ?: modelDownloadStartButtonDescription(
                    item.model.name, modelSizeText(item), modelDownloadFailed(item),
                    item.resumePercent, item.resumeBytes,
                    extra = blockedReason ?: "下好自动替换正在用的整句档"),
                tag = "model-download:${item.model.id}", primary = true,
                enabled = activeProgress != null || blocking == null,
                onClick = {
                    if (activeProgress != null) view.announceForAccessibility(
                        modelDownloadTapProgressText(item.model.name, activeProgress))
                    else onDownload(item)
                })
            lastTierKept -> {
                // 快捷按钮和各档自己那行同步状态：那档在下就原地变进度，
                // 另一档在下就置灰写明原因，不出现点了没反应或重复下载。
                sentenceItems.filter { !it.isDownloaded && it.model.id != item.model.id }.forEach { other ->
                    val otherBlocking = sentenceItems.firstOrNull {
                        it.model.id != other.model.id && it.isDownloading
                    }
                    val otherProgress = other.progress?.takeIf { it.phase.isActive }
                    // 快捷按钮和那档自己那行同一个状态、同一个按钮调用点原地变：
                    // 那档在下显示进度点按朗读，另一档在下置灰写明原因。
                    ModelActionButton(
                        text = otherProgress?.let { modelDownloadPhaseButtonText(it) }
                            ?: modelDownloadStartButtonText(
                                modelDownloadFailed(other), other.resumePercent, other.resumeBytes,
                                shortName = ModelManagementPlan.sentenceTierShortName(other.model.id)),
                        description = otherProgress?.let {
                            modelDownloadProgressButtonDescription(other.model.name, modelSizeText(other), it)
                        } ?: modelDownloadStartButtonDescription(
                            other.model.name, modelSizeText(other), modelDownloadFailed(other),
                            other.resumePercent, other.resumeBytes,
                            extra = otherBlocking?.let {
                                modelDownloadSentenceBlockedReason(it.model.name, it.progress!!)
                            } ?: "下好自动替换这一档"),
                        tag = "model-download:${other.model.id}", primary = true,
                        enabled = otherProgress != null || otherBlocking == null,
                        onClick = {
                            if (otherProgress != null) view.announceForAccessibility(
                                modelDownloadTapProgressText(other.model.name, otherProgress))
                            else onDownload(other)
                        })
                }
            }
            else -> {
                if (!active) ModelActionButton(text = "选用",
                    description = "选用「${item.model.name}」，整句模型切换到这一档",
                    tag = "model-choose:${item.model.id}", primary = true, onClick = onChoose)
                ModelActionButton(text = "删除",
                    description = "删除「${item.model.name}」" +
                        if (active) "，它正在用，删前会说明改用哪一档" else "，正在用的整句档不受影响",
                    tag = "model-delete:${item.model.id}", danger = true, onClick = onDelete)
            }
        }
    }
}

/** 已停用旧模型一行：只列名称、大小 + 删除大按钮。 */
@Composable
private fun LegacyModelRow(
    item: ModelManagementPlan.LegacyModelItem,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("model-legacy-row:${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                TagText("已停用", MaterialTheme.colorScheme.error)
            }
            Text("${modelFormatSize(item.sizeBytes)} · 已下载，用不上",
                style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.width(8.dp))
        ModelActionButton(text = "删除",
            description = "删除「${item.name}」，腾出 ${modelFormatSize(item.sizeBytes)}",
            tag = "model-legacy-delete:${item.id}", danger = true, onClick = onDelete)
    }
}

/** 输入法目录里认不出版本的同名文件：不是 CyIME 认得的版本，只给删除大按钮。 */
@Composable
private fun UnknownFileRow(
    item: ModelItemState,
    onDelete: () -> Unit,
) {
    val files = item.unknownFiles.joinToString("、")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("model-unknown-file"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(files, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text("和「${item.model.name}」同名，认不出版本，挡着它安装",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        ModelActionButton(text = "删除", description = "删除认不出版本的文件 $files",
            tag = "model-unknown-delete:${item.model.id}", danger = true, onClick = onDelete)
    }
}


/** 模型页上说明认不出版本的同名文件：模型商店的卡片和模型详情页共用。 */
internal fun unknownFileNote(files: List<String>): String =
    "输入法目录里有一份认不出版本的 ${files.joinToString("、")}，点获取可以替换"

/** 点获取时目录里有认不出版本的同名文件：说清楚再替换。模型商店和模型详情页共用。 */
@Composable
internal fun ModelReplaceUnknownDialog(
    pending: PendingReplace,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("替换同名文件") },
        text = {
            val files = pending.files.joinToString("、")
            Text("输入法目录里已有一份 $files，认不出是哪一版（可能是自己放进去的，或从别处拷来的）。替换会删掉它，换成下载的「${pending.modelName}」。")
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("model-replace-confirm"), onClick = onConfirm) {
                Text("替换", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 删除模型的确认框：模型管理页和模型详情页共用。 */
@Composable
internal fun ModelDeleteDialog(
    item: ModelItemState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    /** 删当前模型时的回退说明（回退到自动/剩余模型/别的整句档），第二十八版模型管理传。 */
    extraNote: String? = null,
) {
    val context = LocalContext.current
    val note = remember(item.model.id) { modelDeleteNote(context, item.model.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除模型") },
        text = {
            Text("删除「${item.model.name}」？删除后不能恢复，只删模型文件，不影响词库和剪贴板。" +
                (extraNote?.let { "\n$it" } ?: "") +
                (note?.let { "\n$it" } ?: ""))
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("model-delete-confirm"), onClick = onConfirm) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/**
 * 补全词表跟着语言走：语言开着时，打这门语言发现词表不在就会在后台重新下载。
 * 删之前说清楚，免得以为没删掉；语言没开时不提示。
 */
internal fun modelDeleteNote(context: android.content.Context, modelId: String): String? {
    val letters = com.kingzcheung.xime.settings.LetterLanguage.entries
        .firstOrNull { it.wordsModel == modelId } ?: return null
    if (letters.language !in com.kingzcheung.xime.settings.LanguagePreferences.enabled(context)) return null
    val name = letters.language.displayName
    return "${name}还开着，打${name}时会重新下载。"
}

/** 下载线路：网络慢或无法访问时换线路。 */
@Composable
private fun DownloadRegionSection(
    region: DownloadRegion,
    detectedChina: Boolean,
    onRegion: (DownloadRegion) -> Unit,
) {
    SettingsSection(title = "下载线路") {
        Column(Modifier.selectableGroup().testTag("model-source")) {
            DownloadRegion.entries.forEachIndexed { index, option ->
                if (index > 0) ModelRowDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .testTag("model-source:${option.name}")
                    .selectable(region == option, role = Role.RadioButton) { onRegion(option) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (option == DownloadRegion.AUTO)
                            "${option.label}(当前：${if (detectedChina) "中国大陆" else "海外"})" else option.label,
                            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(option.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    RadioButton(selected = region == option, onClick = null)
                }
            }
            ModelRowDivider()
            ModelSectionNote("下载失败会自动换线路。")
        }
    }
}

/** 从本机导入：把自己下好的文件导进来。 */
@Composable
private fun ModelImportSection(
    isImporting: Boolean,
    onImportFiles: (List<Uri>) -> Unit,
    onImportFolder: (Uri) -> Unit,
) {
    val filesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImportFiles(uris)
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(onImportFolder)
    }
    SettingsSection(title = "从本机导入") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("选模型文件、压缩包或文件夹，自动识别是哪个模型。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { filesLauncher.launch(arrayOf("*/*")) }, enabled = !isImporting,
                    modifier = Modifier.testTag("model-import-files")) { Text("选择文件") }
                OutlinedButton(onClick = { folderLauncher.launch(null) }, enabled = !isImporting,
                    modifier = Modifier.testTag("model-import-folder")) { Text("选择文件夹") }
                if (isImporting) Text("正在导入…", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModelSectionNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
}

@Composable
private fun ModelRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
private fun TagText(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
