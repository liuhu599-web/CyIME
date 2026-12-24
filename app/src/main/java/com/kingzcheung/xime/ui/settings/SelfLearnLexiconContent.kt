package com.kingzcheung.xime.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.platform.AppIdentity
import com.kingzcheung.xime.service.CandidateLearning
import com.kingzcheung.xime.service.VoiceSelfLearn
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 词库页「语音自学习」标签（第三十二版从「按键与手势」搬来）：状态行（热词/纠错对/候选记录条数）、
 * 隔离旧记录提示（有才显示）、四字规则常驻；打字候选学习单独成组（选词记忆只管打字排位）；
 * 语音组替换开关与导出/导入/编辑/新建/删除整宽大按钮，删除沉底。空词库只留导入与新建。
 * 导出文件名与文件头不变（[AppIdentity.SELF_LEARN_FILE_NAME] / [AppIdentity.SELF_LEARN_HEADER]）。
 */
@Composable
internal fun SelfLearnLexiconContent() {
    val context = LocalContext.current
    val view = LocalView.current
    var hotwordCount by remember { mutableIntStateOf(VoiceSelfLearn.corrections(context).size) }
    var pairCount by remember { mutableIntStateOf(VoiceSelfLearn.pairs(context).size) }
    var candidateCount by remember { mutableIntStateOf(CandidateLearning.counts(context).size) }
    // 第三十版四字门槛：存量不足四字的对与词隔离（不应用、不作热词、不导出），
    // 数量单独记，有隔离项才提示并可一键删除；总条数含隔离项，免得只剩隔离项时没删除入口。
    var isolatedCount by remember { mutableIntStateOf(VoiceSelfLearn.isolatedCount(context)) }
    val totalCount = hotwordCount + pairCount + candidateCount + isolatedCount
    var status by remember { mutableStateOf("") }
    // 导入替换可选（默认替换，干净词库导入不再被旧污染合并回来）。
    var replaceOnImport by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }

    fun announce(message: String) {
        status = message
        view.announceForAccessibility(message)
    }
    fun refreshCounts() {
        hotwordCount = VoiceSelfLearn.corrections(context).size
        pairCount = VoiceSelfLearn.pairs(context).size
        candidateCount = CandidateLearning.counts(context).size
        isolatedCount = VoiceSelfLearn.isolatedCount(context)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val words = VoiceSelfLearn.corrections(context)
            val pairs = VoiceSelfLearn.pairs(context)
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    val cand = CandidateLearning.exportLines(context)
                    it.write((VoiceSelfLearn.exportText(words, pairs) +
                        cand.joinToString("\n", postfix = if (cand.isEmpty()) "" else "\n"))
                        .toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { announce("自学习词库已导出，共 ${words.size} 个词、${pairs.size} 对错词正词") }
                .onFailure { announce("导出失败：${it.message}") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                }.orEmpty()
                val words = VoiceSelfLearn.parseImport(text)
                val pairs = VoiceSelfLearn.parseImportPairs(text)
                val cand = CandidateLearning.parseImport(text)
                val importable = words.isNotEmpty() || pairs.isNotEmpty() || cand.isNotEmpty()
                if (replaceOnImport && importable) {
                    VoiceSelfLearn.replaceAll(context, words, pairs)
                    CandidateLearning.replaceCounts(context, cand)
                } else if (importable) {
                    pairs.forEach { VoiceSelfLearn.importPair(context, it) }
                    CandidateLearning.importCounts(context, cand)
                    VoiceSelfLearn.importWords(context, words)
                }
                // 文件里只有不足四个字等不符合规则的项时什么都没导入、旧词库没动，
                // 提示不能说已替换/已合并。
                words.size to importable
            }.onSuccess { (count, importable) ->
                announce(if (!importable)
                    "导入文件里没有符合四字以上规则的词条，旧词库未改动"
                else "自学习词库已导入 $count 个词" +
                    if (replaceOnImport) "，已替换旧词库" else "，已合并到旧词库")
                refreshCounts()
            }.onFailure { announce("导入失败：${it.message}") }
        }
    }

    // 内部跳转（选词记忆/自学习词库）带锚点进来时，列表自动滚到那一项再高亮。
    LazyColumn(
        state = rememberSettingsSearchListState(),
        modifier = Modifier.fillMaxSize().testTag("self-learn-lexicon"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("热词 $hotwordCount 个 · 纠错对 $pairCount 对 · 候选记录 $candidateCount 条",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.testTag("self-learn-status"))
                // 四字规则常驻：不用等导入失败才知道为什么没学上。
                Text("语音改错学到的词都在这里。只学四个字以上的完整词和纠错对，不足四字的不学、" +
                    "不用于语音纠错和热词；扩张拼出的碎片只作纠错对，不作热词。" +
                    "词库是一行一个词的文本文件，可以导出给别人，别人导入同样能用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (status.isNotEmpty()) Text(status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        if (isolatedCount > 0) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("有 $isolatedCount 条旧记录不符合四字以上自学习规则，已隔离：不再用于语音纠错和热词，也不会导出。可以一键删除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = {
                    val removed = VoiceSelfLearn.deleteIsolated(context)
                    refreshCounts()
                    announce("已删除 $removed 条隔离的旧记录")
                }, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-delete-isolated")) {
                    Text("删除隔离的旧记录（$isolatedCount 条）")
                }
            }
        }
        item {
            // 打字候选学习单独成组：选词记忆只管打字候选排位，不管语音识别，别和语音自学习混。
            // 它就是「智能联想 › 无痕 › 锁定词序」的反面，同一个开关两处显示；无痕开着时仍不学习。
            SettingsSection(title = "打字候选学习") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    var candidateMemory by remember {
                        mutableStateOf(!SettingsPreferences.isLockWordOrder(context))
                    }
                    Row(Modifier.settingsSearchAnchor("选词记忆", bleed = 16.dp, bleedVertical = 6.dp)
                        .fillMaxWidth()
                        .toggleable(value = candidateMemory, role = Role.Switch) {
                            candidateMemory = it
                            SettingsPreferences.setLockWordOrder(context, !it)
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("选词记忆", style = MaterialTheme.typography.titleSmall)
                            Text("选过的字词下次同拼音排前面，只管打字候选排位，不管语音识别；无痕模式开着时不学习",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = candidateMemory, colors = settingsSwitchColors(), onCheckedChange = null)
                    }
                }
            }
        }
        item {
            SettingsSection(title = "语音自学习词库") {
                Column(Modifier.settingsSearchAnchor("自学习词库导出导入", bleed = 16.dp, bleedVertical = 6.dp)
                    .padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (totalCount == 0) {
                        // 空词库只留导入与新建：没可导出/编辑/删除的对象，不放假入口。
                        Text("词库还是空的。语音上屏后删掉错字、选上四个字以上的正确词，就会自动学习；也可以导入别人导出的词库。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { importLauncher.launch(arrayOf("text/plain", "*/*")) },
                            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-import")) {
                            Text("导入自学习词库")
                        }
                        Button(onClick = {
                            announce("词库已经是空的，之后改错和选词会自动学习")
                        }, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-new")) {
                            Text("新建学习词库")
                        }
                    } else {
                        Row(Modifier.fillMaxWidth()
                            .toggleable(value = replaceOnImport, role = Role.Switch) {
                                replaceOnImport = it
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("导入时替换旧词库", style = MaterialTheme.typography.titleSmall)
                                Text("开着导入干净词库会清掉旧的污染词；关掉是合并",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = replaceOnImport, colors = settingsSwitchColors(), onCheckedChange = null)
                        }
                        Button(onClick = { exportLauncher.launch(AppIdentity.SELF_LEARN_FILE_NAME) },
                            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-export")) {
                            Text("导出自学习词库")
                        }
                        Button(onClick = { importLauncher.launch(arrayOf("text/plain", "*/*")) },
                            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-import")) {
                            Text("导入自学习词库")
                        }
                        Button(onClick = {
                            editing = true
                            announce("已打开自学习词库编辑，语音纠错和候选记录分开列，每行有删除按钮，删完点保存词库")
                        }, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-edit")) {
                            Text("编辑现有词库")
                        }
                        Button(onClick = {
                            // 新建必须有反应：先确认再清、清完朗读。
                            if (!confirmNew) {
                                confirmNew = true
                                announce("新建学习词库会清空现有 $totalCount 条，再点一次确认新建")
                            } else {
                                VoiceSelfLearn.clearAll(context)
                                CandidateLearning.clear(context)
                                confirmNew = false
                                confirmDelete = false
                                refreshCounts()
                                announce("已新建空学习词库，之后改错和选词重新学习")
                            }
                        }, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-new")) {
                            Text(if (confirmNew) "确认新建学习词库" else "新建学习词库")
                        }
                        // 删除沉底：整组最后一个按钮，防误触。
                        Button(onClick = {
                            if (!confirmDelete) {
                                confirmDelete = true
                                announce("再点一次确认删除全部自学习词库")
                            } else {
                                VoiceSelfLearn.clearAll(context)
                                CandidateLearning.clear(context)
                                confirmDelete = false
                                confirmNew = false
                                refreshCounts()
                                announce("自学习词库已删除")
                            }
                        }, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("self-learn-delete")) {
                            Text(if (confirmDelete) "确认删除自学习词库" else "删除自学习词库")
                        }
                    }
                }
            }
        }
    }

    if (editing) {
        SelfLearnEditDialog(
            onDismiss = { editing = false },
            onSaved = { message ->
                editing = false
                refreshCounts()
                announce(message)
            },
            announce = ::announce,
        )
    }
}

/**
 * 编辑现有词库：语音纠错（错词→正词、学到的词）与候选记录分两组，每行一个删除按钮，
 * 读屏逐行滑到就能删，不用在文本框里挪光标找行。隔离项不在这里重复提示——
 * 词库页状态区已经提示并有一键删除，保存时隔离项原样保留等一键删除，不悄悄清。
 */
@Composable
private fun SelfLearnEditDialog(
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
    announce: (String) -> Unit,
) {
    val context = LocalContext.current
    var editWords by remember { mutableStateOf(VoiceSelfLearn.corrections(context)) }
    var editPairs by remember { mutableStateOf(VoiceSelfLearn.pairs(context)) }
    var editCand by remember { mutableStateOf(
        CandidateLearning.counts(context).entries
            .sortedByDescending { it.value }
            .map { Triple(it.key.first, it.key.second, it.value) }) }
    AlertDialog(onDismissRequest = onDismiss,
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
                            announce("已删除错词正词对 ${pair.first}到${pair.second}，保存后生效")
                        }, modifier = Modifier.semantics {
                            contentDescription = "删除错词正词对 ${pair.first}到${pair.second}"
                            role = Role.Button
                        }) { Text("删除") }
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
                            announce("已删除词 $word，保存后生效")
                        }, modifier = Modifier.semantics {
                            contentDescription = "删除词 $word"
                            role = Role.Button
                        }) { Text("删除") }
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
                            announce("已删除候选记录 ${cand.second}，保存后生效")
                        }, modifier = Modifier.semantics {
                            contentDescription = "删除候选记录 ${cand.first} ${cand.second}"
                            role = Role.Button
                        }) { Text("删除") }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                // 删对联动：被删对的正词热词无其他对支撑时一并删；
                // 隔离项不在编辑列表里，保存时保留等一键删除，不悄悄清。
                val removedPairs = VoiceSelfLearn.pairs(context).filter { it !in editPairs }
                val keptWords = VoiceSelfLearn.pruneUnsupportedHotwords(editWords, editPairs, removedPairs)
                VoiceSelfLearn.replaceAll(context, keptWords, editPairs, preserveIsolated = true)
                CandidateLearning.replaceCounts(context, editCand)
                onSaved("词库已保存，共 ${keptWords.size} 个词、${editPairs.size} 对错词正词、${editCand.size} 条候选记录")
            }) { Text("保存词库") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        })
}
