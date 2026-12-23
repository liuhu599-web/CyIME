package com.kingzcheung.xime.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.model.DownloadMirrors
import com.kingzcheung.xime.model.DownloadRegion
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelImporter
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.model.ModelVersion
import com.kingzcheung.xime.model.ModelManagementPlan
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.MarketVersionStore
import com.kingzcheung.xime.speech.AsrModelManager
import com.kingzcheung.xime.speech.SpeechPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModelItemState(
    val model: ModelInfo,
    val isDownloaded: Boolean = false,
    val diskSize: Long = 0,
    val downloadState: ModelDownloadState = ModelDownloadState.Idle,
    /** 本地已下载的模型版本（无则未下载或版本未知） */
    val installedVersion: String? = null,
    /** 输入法目录里和这个候选模型同名、认不出版本的文件（挡着下载的这一版装不上）。 */
    val unknownFiles: List<String> = emptyList(),
) {
    /** 是否已有更新：已下载且本地版本 != 索引默认版本。 */
    val hasUpdate: Boolean
        get() {
            if (!isDownloaded || installedVersion == null) return false
            val latest = model.resolvedVersion()?.version ?: return false
            return installedVersion != latest
        }
}

data class ModelManagementUiState(
    val models: List<ModelItemState> = emptyList(),
    val isLoading: Boolean = true,
    val toastMessage: String? = null,
    /** 当前选中的模型 id → 版本字符串（空表示默认版本） */
    val selectedVersions: Map<String, String> = emptyMap(),
    /** 分类过滤：null 表示全部 */
    val selectedCategory: ModelCategory? = null,
    /** 正在从本机导入模型文件。 */
    val isImporting: Boolean = false,
    /** 点了获取，但目录里有认不出版本的同名文件：等用户确认替换。 */
    val pendingReplace: PendingReplace? = null,
    /** 模型下载线路偏好。 */
    val downloadRegion: DownloadRegion = DownloadRegion.AUTO,
    /** 自动模式下的判断结果：是否按中国大陆线路下载。 */
    val detectedChina: Boolean = false,
    /** 已停用的旧模型（白名单外已装文件）：模型管理单独一组，只列名称大小 + 删除。 */
    val legacyModels: List<ModelManagementPlan.LegacyModelItem> = emptyList(),
    /** 操作结果播报（模型管理页 live region 朗读，不只 Toast）；与 toastMessage 同步设置。 */
    val announcement: String? = null,
    /** 现在识别在用的语音模型 id（手动组合或自动安排），行状态念「当前选用」。 */
    val currentSpeechIds: Set<String> = emptySet(),
    /** 语音页手动组合单选的当前值；null = 自动。 */
    val manualSpeechChoice: String? = null,
    /** 现在生效的整句档 id；没有为 null。 */
    val activeSentenceTier: String? = null,
) {
    /** 商店里按分类过滤后的模型列表；已全部退役的条目不再提供下载（已下载的仍在模型管理里可删）。 */
    val filteredModels: List<ModelItemState>
        get() = models.filter { it.model.downloadableVersions.isNotEmpty() &&
            (selectedCategory == null || it.model.category == selectedCategory) }
}

/** 获取 [modelId] 前要替换的认不出版本的文件 [files]；[version] 为空时装默认版本。 */
data class PendingReplace(val modelId: String, val modelName: String, val files: List<String>, val version: ModelVersion?)

class ModelManagementViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _uiState = MutableStateFlow(ModelManagementUiState(
        downloadRegion = DownloadMirrors.region(context),
        detectedChina = DownloadMirrors.detectChina(context),
    ))
    val uiState: StateFlow<ModelManagementUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            ModelManager.modelsFlow.drop(1).collectLatest { loadModels() }
        }
        viewModelScope.launch {
            var completed = emptySet<String>()
            ModelManager.downloadStates.collectLatest { states ->
                _uiState.update { current ->
                    current.copy(models = current.models.map { item ->
                        val state = states[item.model.id]
                        if (state == null) item else item.copy(downloadState =
                            if (state is ModelDownloadState.Complete) ModelDownloadState.Idle else state)
                    })
                }
                val nowCompleted = states.filterValues { it is ModelDownloadState.Complete }.keys
                if ((nowCompleted - completed).isNotEmpty()) loadModels()
                completed = nowCompleted
            }
        }
        viewModelScope.launch {
            loadModels()
            refreshFromRemote()
        }
    }

    private suspend fun loadModels() {
        // 安装包里本来就有的拍照识别引擎、日语词库和引擎（带模型的安装包）不列出来。
        val packaged = withContext(Dispatchers.IO) { com.kingzcheung.xime.model.packagedPacks(context) }
        val allModels = ModelManager.getAllModels().filterNot { it.id in packaged }
        val versions = withContext(Dispatchers.IO) {
            MarketVersionStore.getAllModelVersions(context)
        }
        val items = allModels.map { model ->
            val runtimeDownloaded = withContext(Dispatchers.IO) {
                ModelManager.isModelDownloaded(context, model)
            }
            // 整句非当前档只存下载副本、rime/ 里是别的档：也算已下载（可选用切换、可删）。
            val storedVersion = withContext(Dispatchers.IO) {
                ModelManager.storedVersionOf(context, model)
            }
            val downloaded = runtimeDownloaded || storedVersion != null
            val size = if (downloaded) {
                maxOf(withContext(Dispatchers.IO) {
                    ModelManager.getModelSizeOnDisk(context, model.id)
                }, storedVersion?.files?.sumOf { it.sizeBytes } ?: 0L)
            } else 0L
            ModelItemState(
                model = model,
                isDownloaded = downloaded,
                diskSize = size,
                unknownFiles = if (runtimeDownloaded) emptyList() else withContext(Dispatchers.IO) {
                    ModelManager.unknownRuntimeFiles(context, model)
                },
                installedVersion = if (downloaded) withContext(Dispatchers.IO) {
                    ModelManager.installedVersionOf(context, model)?.version
                } ?: storedVersion?.version ?: versions[model.id] else null,
                downloadState = ModelManager.downloadStates.value[model.id]
                    ?.takeUnless { it is ModelDownloadState.Complete } ?: ModelDownloadState.Idle,
            )
        }
        val extra = withContext(Dispatchers.IO) {
            val manager = AsrModelManager(context)
            val manual = manager.manualDictation(InputLanguage.CHINESE)
            val plan = runCatching { manager.plannedDictation(InputLanguage.CHINESE) }.getOrNull()
            val current = plan?.let {
                (listOfNotNull(it.draft) + it.steps.map { step -> step.model })
                    .mapNotNull { short -> ModelManagementPlan.speechModelId(short) }.toSet()
            } ?: ModelManagementPlan.speechIdsInChoice(manual)
            Triple(ModelManager.legacyInstalledModels(context), current, manual) to
                ModelManager.activeSentenceTier(context)
        }
        _uiState.update { it.copy(models = items, isLoading = false,
            legacyModels = extra.first.first, currentSpeechIds = extra.first.second,
            manualSpeechChoice = extra.first.third, activeSentenceTier = extra.second) }
    }

    /** 操作结果：模型管理页用 live region 朗读 announcement，其它旧页照旧弹 toastMessage。 */
    private fun announce(message: String) {
        _uiState.update { it.copy(announcement = message, toastMessage = message) }
    }

    fun clearAnnouncement() {
        _uiState.update { it.copy(announcement = null) }
    }

    /** 选用语音模型：写语音页同一手动组合单选（[ModelManagementPlan.speechChoiceFor]），下次说话生效。 */
    fun chooseSpeechModel(modelId: String) {
        val item = _uiState.value.models.firstOrNull { it.model.id == modelId } ?: return
        val downloadedIds = _uiState.value.models.filter { it.isDownloaded }.map { it.model.id }.toSet()
        val choice = ModelManagementPlan.speechChoiceFor(modelId, downloadedIds)
        if (choice == null) {
            announce("选用「${item.model.name}」要先下载 Paraformer 和 SenseVoice")
            return
        }
        AsrModelManager(context).setManualDictation(InputLanguage.CHINESE, choice)
        announce("已选用「${item.model.name}」：${SpeechPlanner.label(choice)}，下次说话生效，语音转文本页的单选已同步")
        viewModelScope.launch { loadModels() }
    }

    /** 回到自动安排（清手动组合），与语音页选「自动」同一设置。 */
    fun restoreAutoSpeech() {
        AsrModelManager(context).setManualDictation(InputLanguage.CHINESE, null)
        announce("已恢复自动：按已下载的语音模型自动安排，下次说话生效")
        viewModelScope.launch { loadModels() }
    }

    /** 选用已下载的整句档：装上生效、替换当前档（下好自动替换走下载完成同一条路）。 */
    fun chooseSentenceTier(modelId: String) {
        val item = _uiState.value.models.firstOrNull { it.model.id == modelId } ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val model = ModelManager.getModel(modelId) ?: return@withContext false
                val version = ModelManager.storedVersionOf(context, model)
                    ?: ModelManager.installedVersionOf(context, model)
                    ?: model.resolvedVersion() ?: return@withContext false
                runCatching {
                    com.kingzcheung.xime.model.CandidateModelAssets.installDownloaded(context, model, version)
                }.isSuccess
            }
            announce(if (ok) "已选用「${item.model.name}」，整句模型已切换"
                else "切换到「${item.model.name}」失败，请重新下载这一档")
            loadModels()
        }
    }

    /** 删已停用旧模型（只删模型文件，不碰用户词库/剪贴板）。 */
    fun deleteLegacyModel(modelId: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { ModelManager.deleteLegacyModel(context, modelId) }
            announce(result.message)
            loadModels()
        }
    }

    private suspend fun refreshFromRemote() {
        _uiState.update { it.copy(isLoading = true) }
        ModelManager.loadFromRemote(context)
        loadModels()
    }

    fun refresh() {
        // 连点防抖：刷新进行中忽略后续点击（重复拉取网络 index 徒增开销）
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            refreshFromRemote()
        }
    }

    /** 仅重新检查本地下载状态（不重新拉取远程 index），用于从本地管理页返回后同步。 */
    fun refreshDownloadedState() {
        viewModelScope.launch { loadModels() }
    }

    fun selectVersion(modelId: String, version: String) {
        _uiState.update {
            it.copy(selectedVersions = it.selectedVersions + (modelId to version))
        }
    }

    fun selectCategory(category: ModelCategory?) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    /**
     * [replaceUnknown]：用户在提示框里确认替换认不出版本的同名文件。没确认过、目录里又有这样的文件时，
     * 先弹提示（[pendingReplace]），不直接下载：以前下载完装不上，按钮又回到「获取」，用户看不出原因。
     */
    fun downloadModel(modelId: String, version: ModelVersion? = null, replaceUnknown: Boolean = false) {
        val index = _uiState.value.models.indexOfFirst { it.model.id == modelId }
        if (index < 0) return
        val unknown = _uiState.value.models[index].unknownFiles
        if (!replaceUnknown && unknown.isNotEmpty()) {
            _uiState.update { it.copy(pendingReplace = PendingReplace(modelId,
                it.models[index].model.name, unknown, version)) }
            return
        }

        viewModelScope.launch {
            updateModelState(index) {
                it.copy(downloadState = ModelDownloadState.Downloading(0f, 0, -1))
            }

            var downloadError: String? = null
            val selectedVersion = version
                ?: _uiState.value.selectedVersions[modelId]?.let { versionStr ->
                    ModelManager.getModel(modelId)?.versions?.firstOrNull { it.version == versionStr }
                }
            ModelManager.downloadModel(context, _uiState.value.models[index].model, { state ->
                when (state) {
                    is ModelDownloadState.Downloading -> {
                        updateModelState(index) { it.copy(downloadState = state) }
                    }
                    is ModelDownloadState.Error -> {
                        downloadError = state.message
                        updateModelState(index) { it.copy(downloadState = state) }
                    }
                    else -> {}
                }
            }, selectedVersion, replaceUnknown = replaceUnknown)

            if (downloadError != null) {
                // 失败原因留在按钮和详情页上，再弹一句：以前这里改回空闲，按钮回到「获取」，看不出发生了什么。
                val unknownNow = withContext(Dispatchers.IO) {
                    ModelManager.unknownRuntimeFiles(context, _uiState.value.models[index].model)
                }
                updateModelState(index) { it.copy(unknownFiles = unknownNow) }
                announce("下载「${_uiState.value.models[index].model.name}」失败：$downloadError")
            } else {
                val downloaded = withContext(Dispatchers.IO) {
                    ModelManager.isModelDownloaded(context, modelId)
                }
                val size = if (downloaded) {
                    withContext(Dispatchers.IO) {
                        ModelManager.getModelSizeOnDisk(context, modelId)
                    }
                } else 0L
                // 版本由 ModelManager 与最终安装一起记录，UI 不在删除后补写旧下载版本。
                val actualVersion = if (downloaded) withContext(Dispatchers.IO) {
                    MarketVersionStore.getModelVersion(context, modelId)
                } else null
                updateModelState(index) {
                    it.copy(
                        isDownloaded = downloaded,
                        diskSize = size,
                        installedVersion = actualVersion,
                        downloadState = ModelDownloadState.Idle,
                        unknownFiles = if (downloaded) emptyList() else it.unknownFiles,
                    )
                }
                if (downloaded) {
                    // 特意装了旧版本就固定在这一版，不被自动更新换掉；装最新版时解除。
                    withContext(Dispatchers.IO) {
                        val model = _uiState.value.models[index].model
                        com.kingzcheung.xime.model.ModelAutoUpdater.onUserInstalled(context, model,
                            model.versions.firstOrNull { it.version == actualVersion })
                    }
                    // 词组模型键盘马上换上（RimeEngine.reloadT9ModelIfChanged），其他候选模型仍要重启输入法。
                    val ngram = modelId in com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_TIERS
                    val name = _uiState.value.models[index].model.name
                    val message = when {
                        ngram -> "「$name」下载完成，已自动替换，正在用这一档"
                        ModelManager.getModel(modelId)?.category == com.kingzcheung.xime.model.ModelCategory.CANDIDATE ->
                            "「$name」已安装，重新启动输入法后生效"
                        else -> "「$name」下载完成"
                    }
                    announce(message)
                    loadModels()
                }
            }
        }
    }

    fun deleteModel(modelId: String) {
        val item = _uiState.value.models.firstOrNull { it.model.id == modelId }
        val name = item?.model?.name ?: modelId
        val isTier = modelId in ModelManagementPlan.sentenceModelIds
        viewModelScope.launch {
            // 生效档现查，不用可能过期的界面状态判删哪条路。
            val activeTier = if (isTier) withContext(Dispatchers.IO) {
                ModelManager.activeSentenceTier(context)
            } else _uiState.value.activeSentenceTier
            // 整句非当前档：只删存着的下载副本，不碰 rime/ 里正在用的那一档
            // （走 deleteModel 会因同名文件是别的档的而删不掉）。
            if (isTier && activeTier != modelId && item?.isDownloaded == true) {
                val success = withContext(Dispatchers.IO) {
                    val model = ModelManager.getModel(modelId) ?: return@withContext false
                    // 没有生效档时 rime/ 里可能还留着这一档的运行副本（被停用过）：认得出版本才一并清。
                    if (activeTier == null) {
                        com.kingzcheung.xime.model.CandidateModelAssets.removeRuntimeCopy(context, model)
                    }
                    ModelManager.deleteStoredDownload(context, model)
                }
                if (success) withContext(Dispatchers.IO) {
                    com.kingzcheung.xime.model.CandidateModelAssets.setDisabled(context, modelId, true)
                }
                announce(if (success) "已删除「$name」，正在用的整句档没受影响" else "删除「$name」失败")
                loadModels()
                return@launch
            }
            // 删当前整句档且还有别的档已下载：删完把那一档装上生效（最后一档由 blocksDelete 总闸拦住）。
            val otherTier = if (isTier && activeTier == modelId)
                _uiState.value.models.firstOrNull {
                    it.model.id in ModelManagementPlan.sentenceModelIds && it.model.id != modelId && it.isDownloaded
                } else null
            val otherVersion = otherTier?.let { other ->
                withContext(Dispatchers.IO) {
                    ModelManager.getModel(other.model.id)?.let { model ->
                        ModelManager.storedVersionOf(context, model)
                            ?: ModelManager.installedVersionOf(context, model) ?: model.resolvedVersion()
                    }
                }
            }
            val wasCurrentSpeech = modelId in _uiState.value.currentSpeechIds
            val success = withContext(Dispatchers.IO) {
                ModelManager.deleteModel(context, modelId)
            }
            if (success) {
                withContext(Dispatchers.IO) {
                    MarketVersionStore.removeModelVersion(context, modelId)
                    com.kingzcheung.xime.model.ModelAutoUpdater.onUserDeleted(context, modelId)
                    // 删的是正在用的语音模型：清失效的手动组合/旧选择，回退自动按剩余模型安排。
                    AsrModelManager(context).onSpeechModelDeleted(modelId)
                }
                val message = when {
                    otherTier != null && otherVersion != null -> {
                        val installed = withContext(Dispatchers.IO) {
                            runCatching {
                                com.kingzcheung.xime.model.CandidateModelAssets.installDownloaded(
                                    context, otherTier.model, otherVersion)
                            }.isSuccess
                        }
                        if (installed) "已删除「$name」，整句模型改用「${otherTier.model.name}」"
                        else "已删除「$name」，但改用「${otherTier.model.name}」失败，请在整句模型组点选用它"
                    }
                    wasCurrentSpeech -> "已删除「$name」，语音识别已回退到自动，按剩余已下载模型安排"
                    else -> "已删除「$name」"
                }
                announce(message)
            } else {
                // 以前删不掉时什么都不提示，看起来像按钮没反应。
                announce(if (isTier) "删除「$name」失败：它是手机上唯一的整句模型，要保留；下载别的档，下好自动替换它"
                    else "删除「$name」失败")
            }
            loadModels()
        }
    }

    /** 提示框里点了「替换」：下载并换掉认不出版本的同名文件。 */
    fun confirmReplace() {
        val pending = _uiState.value.pendingReplace ?: return
        _uiState.update { it.copy(pendingReplace = null) }
        downloadModel(pending.modelId, pending.version, replaceUnknown = true)
    }

    fun dismissReplace() {
        _uiState.update { it.copy(pendingReplace = null) }
    }

    /** 模型管理里删掉认不出版本的同名文件（用户已确认）。 */
    fun deleteUnknownFiles(modelId: String) {
        val model = ModelManager.getModel(modelId) ?: return
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) { ModelManager.deleteUnknownRuntimeFiles(context, model) }
            loadModels()
            announce(if (success) "已删除认不出版本的文件" else "删除失败")
        }
    }

    fun setDownloadRegion(region: DownloadRegion) {
        DownloadMirrors.setRegion(context, region)
        _uiState.update { it.copy(downloadRegion = region) }
    }

    /** 从选中的文件、整合包或文件夹导入；按哈希自动认出属于哪个模型。 */
    fun importDocuments(uris: List<Uri>) = runImport { ModelImporter.importDocuments(context, uris) }

    fun importTree(treeUri: Uri) = runImport { ModelImporter.importTree(context, treeUri) }

    private fun runImport(block: suspend () -> ModelImporter.Report) {
        if (_uiState.value.isImporting) return
        _uiState.update { it.copy(isImporting = true) }
        viewModelScope.launch {
            val message = try { block().message() } catch (e: Exception) { "导入失败：${e.message}" }
            loadModels()
            _uiState.update { it.copy(isImporting = false, announcement = message, toastMessage = message) }
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    private fun updateModelState(index: Int, transform: (ModelItemState) -> ModelItemState) {
        _uiState.update { state ->
            val updated = state.models.toMutableList()
            updated[index] = transform(updated[index])
            state.copy(models = updated)
        }
    }
}
