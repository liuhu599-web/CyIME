package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import com.kingzcheung.xime.settings.MarketVersionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

object ModelManager {

    private const val TAG = "ModelManager"
    private val downloads = ModelDownloadQueue(kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
    private val _installedRevision = MutableStateFlow(0L)
    val installedRevision: StateFlow<Long> = _installedRevision
    fun notifyInstalledModelsChanged() { _installedRevision.update { it + 1 } }

    internal suspend fun installBundled(context: Context, entry: org.json.JSONObject) {
        val id = entry.getString("id")
        val model = requireNotNull(getModel(id))
        val target = model.versions.first { it.version == entry.getString("version") }
        val guard = installGuards.getOrPut(id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        downloadLocks.getOrPut(id) { Mutex() }.withLock {
            // 已装着同一版或更新的版本就不动；装着旧版时换成安装包里的新版（自动更新从安装包取回也走这里）。
            ModelStorage.migrateLegacyForModel(context, id)
            val installed = installedVersionOf(context, model)
            if (installed != null && !ModelAutoUpdater.isNewer(model, target, installed)) return@withLock
            val root = ModelStorage.getModelsRoot(context).apply { mkdirs() }
            val staging = File(root, ".bundle-$id-${java.util.UUID.randomUUID()}").apply { mkdirs() }
            _downloadStates.update { it + (id to ModelDownloadState.Downloading(0f, 0, -1)) }
            try {
                val files = entry.getJSONArray("files")
                check((0 until files.length()).map { files.getJSONObject(it).getString("name") }.toSet() == target.files.map { it.name }.toSet())
                for (i in 0 until files.length()) {
                    val info = files.getJSONObject(i)
                    val name = info.getString("name")
                    val file = modelDownloadFile(staging, name)
                    file.parentFile?.mkdirs()
                    context.assets.open("bundled-models/$id/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
                    check(file.length() == info.getLong("size")) { "内置模型文件不完整：$name" }
                    verifyModelDigest(file, info.getString("sha256"))
                }
                validateDownloadedModel(staging, target)
                check(guard.install(generation, staging, ModelStorage.getModelDir(context, id)) {
                    MarketVersionStore.setModelVersion(context, id, target.version)
                }) { "内置模型安装已取消：$id" }
                _downloadStates.update { it + (id to ModelDownloadState.Complete) }
                notifyInstalledModelsChanged()
            } catch (error: Exception) {
                _downloadStates.update { it + (id to ModelDownloadState.Error(error.message ?: "内置模型准备失败")) }
                throw error
            } finally { if (staging.exists()) staging.deleteRecursively() }
        }
    }

    /**
     * 安装用户从本机提供的模型文件：[fill] 把文件放进暂存目录，之后与网络下载走同一套
     * 校验（文件清单、大小、sha256）和替换流程，校验不过不会覆盖已安装的模型。
     */
    internal suspend fun installLocal(context: Context, model: ModelInfo, version: ModelVersion,
        replaceUnknown: Boolean = false, fill: (File) -> Unit) {
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        downloadLocks.getOrPut(model.id) { Mutex() }.withLock {
            val root = ModelStorage.getModelsRoot(context).apply { mkdirs() }
            val staging = File(root, ".import-${model.id}-${java.util.UUID.randomUUID()}").apply { mkdirs() }
            try {
                fill(staging)
                validateDownloadedModel(staging, version)
                check(guard.install(generation, staging, ModelStorage.getModelDir(context, model.id)) {
                    if (model.category == ModelCategory.CANDIDATE)
                        CandidateModelAssets.installDownloaded(context, model, version, replaceUnknown)
                    MarketVersionStore.setModelVersion(context, model.id, version.version)
                }) { "模型导入已取消：${model.id}" }
                _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
                notifyInstalledModelsChanged()
            } finally { if (staging.exists()) staging.deleteRecursively() }
        }
    }

    fun isModelReady(context: Context, id: String): Boolean {
        ModelStorage.migrateLegacyForModel(context, id)
        return isModelDownloaded(context, id)
    }

    private var initialized = false
    // 第二十七版目录收口：数据源层只留语音+整句模型（ModelCatalogPolicy），远程合并后也过滤。
    private val _modelsFlow = kotlinx.coroutines.flow.MutableStateFlow<List<ModelInfo>>(ModelCatalogPolicy.filter(BuiltinModelCatalog.models))
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()
    private val installGuards = ConcurrentHashMap<String, ModelInstallGuard>()
    private val _downloadStates = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, ModelDownloadState>> = _downloadStates

    /** 随应用发布、离线可用的模型清单。 */
    val modelsFlow: kotlinx.coroutines.flow.StateFlow<List<ModelInfo>> = _modelsFlow

    fun initialize() {
        if (initialized) return
        initialized = true
        FileLogger.i(TAG, "ModelManager initialized")
    }

    /** 不可变快照，避免下载页刷新期间修改正在遍历的清单。 */
    private fun allModels(): List<ModelInfo> = _modelsFlow.value

    fun getAllModels(): List<ModelInfo> = allModels()

    fun getModel(id: String): ModelInfo? = allModels().find { it.id == id }

    fun getModelsByCategory(category: ModelCategory): List<ModelInfo> =
        allModels().filter { it.category == category }

    /** 启动时用本机存的网上模型目录（[RemoteModelVersions]）补上内置模型的新版本；没有时只用内置版本。 */
    fun loadCachedRemote(context: Context) {
        val remote = RemoteModelVersions.cached(context)
        if (remote.isNotEmpty()) _modelsFlow.value = ModelCatalogPolicy.filter(RemoteModelVersions.merge(BuiltinModelCatalog.models, remote))
    }

    /** 联网读网上模型目录，内置模型有新版本时列出来；读不到时保持原样，内置版本始终离线可用。 */
    suspend fun loadFromRemote(context: Context) {
        // 联网开关关着时打开模型页/语音页也不拉远程目录（以前只靠调用方，RemoteModelVersions.refresh 没门控）。
        if (!com.kingzcheung.xime.settings.SettingsPreferences.isNetworkEnabled(context)) return
        val remote = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { RemoteModelVersions.refresh(context.applicationContext ?: context) }.getOrNull()
        } ?: return
        _modelsFlow.value = ModelCatalogPolicy.filter(RemoteModelVersions.merge(BuiltinModelCatalog.models, remote))
    }


    fun isModelDownloaded(context: Context, id: String): Boolean {
        val model = getModel(id) ?: return false
        return isModelDownloaded(context, model)
    }

    fun isModelDownloaded(context: Context, model: ModelInfo): Boolean {
        // 检测前先尝试迁移旧路径模型到统一目录，保证已下载的旧版可用
        ModelStorage.migrateLegacyForModel(context, model.id)
        val dir = getModelStorageDir(context, model) ?: return false
        if (!dir.exists()) return false

        return installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id)) != null
    }

    /** 实际装着的版本（按文件内容认，老版本留下的文件也能认出），未安装为 null。 */
    fun installedVersionOf(context: Context, model: ModelInfo): ModelVersion? {
        val dir = getModelStorageDir(context, model)?.takeIf { it.exists() } ?: return null
        return installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id))
    }

    /** rime/ 里和候选模型 [model] 同名、认不出版本的文件名（见 [CandidateModelAssets.unknownRuntimeFiles]）；其他模型为空。 */
    fun unknownRuntimeFiles(context: Context, model: ModelInfo): List<String> =
        if (model.category == ModelCategory.CANDIDATE) CandidateModelAssets.unknownRuntimeFiles(context, model) else emptyList()

    /** 用户在模型管理里确认删除认不出版本的同名文件；和安装互斥，CyIME 认得的文件不动。 */
    fun deleteUnknownRuntimeFiles(context: Context, model: ModelInfo): Boolean {
        if (model.category != ModelCategory.CANDIDATE) return false
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val success = synchronized(guard) { CandidateModelAssets.removeUnknownRuntimeFiles(context, model) }
        if (success) notifyInstalledModelsChanged()
        return success
    }

    fun getModelStorageDir(context: Context, model: ModelInfo): File? {
        // A downloaded candidate cache is not installed until Rime can actually read it.
        if (model.category == ModelCategory.CANDIDATE) return CandidateModelAssets.existingDirectory(context, model)
        return ModelStorage.getModelDir(context, model.id)
    }

    fun getModelStorageDir(context: Context, id: String): File? {
        val model = getModel(id) ?: return null
        return getModelStorageDir(context, model)
    }

    fun getModelSizeOnDisk(context: Context, id: String): Long {
        val model = getModel(id) ?: return 0
        val dir = getModelStorageDir(context, model) ?: return 0
        if (!dir.exists()) return 0

        val version = installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id)) ?: return 0
        return version.files.sumOf { fileInfo ->
            val file = findModelFile(dir, version, fileInfo.name)
            if (file.exists()) file.length() else 0
        }
    }

    fun getDownloadedModels(context: Context): List<ModelInfo> {
        return allModels().filter { isModelDownloaded(context, it) }
    }

    // ── 第二十八版模型管理：整句档已下载判定、已停用旧模型扫描/删除、入口汇总 ──
    // 白名单（ModelCatalogPolicy）只管下载目录；已装的旧模型绕白名单扫盘，
    // 在模型管理「已停用的旧模型」组里可见可删，不再被整表滤掉。

    private fun dirSize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** models/<id> 里存着一份完整下载（整句非当前档只存下载、rime/ 里是别的档，[isModelDownloaded] 认不出它）。 */
    fun storedVersionOf(context: Context, model: ModelInfo): ModelVersion? {
        val dir = ModelStorage.getModelDir(context, model.id)
        if (!dir.exists()) return null
        return model.versions.firstOrNull { hasDownloadedModelFiles(dir, it) }
    }

    fun hasStoredModel(context: Context, model: ModelInfo): Boolean = storedVersionOf(context, model) != null

    /** 现在生效的整句档（rime/ 里的文件是哪一档）；一档都没生效为 null。 */
    fun activeSentenceTier(context: Context): String? =
        CandidateModelCatalog.NGRAM_TIERS.firstOrNull { id ->
            getModel(id)?.let { CandidateModelAssets.existingDirectory(context, it) != null } == true
        }

    /** 日语词库解包目录算不算下载留下的：安装包自带词库时解包副本不算旧模型，不列不删。 */
    private fun japaneseDictionaryUnpackedDir(context: Context): File? {
        val dir = File(context.filesDir, "rime/azookey/dictionary")
        if (!dir.exists()) return null
        val downloaded = ModelStorage.getModelDir(context, BuiltinModelCatalog.JAPANESE_DICTIONARY).exists()
        val bundled = com.kingzcheung.xime.settings.JapanesePack.dictionaryBundled(context)
        return dir.takeIf { downloaded || !bundled }
    }

    /**
     * 已停用的旧模型（手写/生僻字/声纹/Qwen3/日语/Zipformer/翻译等）：扫 models/、旧 asr_models/、
     * 手写旧路径（filesDir 根目录两个专属文件）、日语词库解包目录，以及只剩 rime/ 运行副本的
     * 已停用候选模型（九键语法/长句增强）。用户词库、剪贴板、个人手写模型不在扫描范围。
     */
    fun legacyInstalledModels(context: Context): List<ModelManagementPlan.LegacyModelItem> {
        val dirs = mutableListOf<ModelManagementPlan.InstalledDir>()
        fun scan(root: File) {
            root.listFiles()?.filter { it.isDirectory }?.forEach {
                dirs += ModelManagementPlan.InstalledDir(it.name, dirSize(it))
            }
        }
        scan(ModelStorage.getModelsRoot(context))
        scan(File(context.filesDir, "asr_models"))
        // 手写模型旧路径：filesDir 根目录只认它两个专属文件，别的用户文件不动。
        val ochwproRoot = listOf("ochwpro.onnx", "char_index.json")
            .sumOf { File(context.filesDir, it).takeIf { f -> f.isFile }?.length() ?: 0L }
        if (ochwproRoot > 0) dirs += ModelManagementPlan.InstalledDir("ochwpro", ochwproRoot)
        japaneseDictionaryUnpackedDir(context)?.let {
            dirs += ModelManagementPlan.InstalledDir(BuiltinModelCatalog.JAPANESE_DICTIONARY, dirSize(it))
        }
        // 已停用候选模型可能只剩 rime/ 里的运行副本（models/ 下载已清）：认得出版本才列，删时也只删认得的。
        val runtime = File(context.filesDir, "rime")
        for (model in BuiltinModelCatalog.models) {
            if (model.category != ModelCategory.CANDIDATE || ModelCatalogPolicy.isDownloadable(model.id)) continue
            if (dirs.any { it.id == model.id }) continue
            if (CandidateModelAssets.existingDirectory(context, model) == null) continue
            val size = model.versions.flatMap { it.files }.map { it.name }.distinct()
                .sumOf { name -> runCatching { modelDownloadFile(runtime, name) }.getOrNull()
                    ?.takeIf { it.isFile }?.length() ?: 0L }
            if (size > 0) dirs += ModelManagementPlan.InstalledDir(model.id, size)
        }
        val catalogNames = BuiltinModelCatalog.models.associate { it.id to it.name }
        return ModelManagementPlan.mergeLegacyInstalled(dirs, catalogNames)
    }

    data class LegacyDeleteResult(val success: Boolean, val message: String)

    /**
     * 删一个已停用旧模型：只删模型文件（models/<id>、asr_models/<id>、手写旧路径专属文件、
     * 日语词库解包目录、认得出版本的候选运行副本），不碰用户词库/剪贴板/个人数据。
     * 白名单模型不走这里（[deleteModel] 管），隐藏目录和带路径分隔符的 id 一律拒绝。
     */
    fun deleteLegacyModel(context: Context, id: String): LegacyDeleteResult {
        if (ModelCatalogPolicy.isDownloadable(id) || id.startsWith(".") ||
            id.contains('/') || id.contains('\\') || id.isBlank()) {
            return LegacyDeleteResult(false, "这个模型不能在这里删除")
        }
        val name = ModelManagementPlan.legacyName(id,
            BuiltinModelCatalog.models.firstOrNull { it.id == id }?.name)
        var ok = true
        var keptUnknownRuntime = false
        // 候选类旧模型先清 rime/ 运行副本：同名文件认不出版本（可能是用户自己的）时保留它，只删下载副本。
        BuiltinModelCatalog.models.firstOrNull { it.id == id && it.category == ModelCategory.CANDIDATE }?.let { model ->
            val runtime = File(context.filesDir, "rime")
            val runtimePresent = model.versions.flatMap { it.files }.map { it.name }.distinct()
                .any { runCatching { modelDownloadFile(runtime, it) }.getOrNull()?.exists() == true }
            if (runtimePresent && !CandidateModelAssets.removeRuntimeCopy(context, model)) {
                keptUnknownRuntime = true
            }
        }
        for (dir in listOf(ModelStorage.getModelDir(context, id), File(context.filesDir, "asr_models/$id"))) {
            if (dir.exists() && !dir.deleteRecursively()) ok = false
        }
        if (id == "ochwpro") {
            for (fileName in listOf("ochwpro.onnx", "char_index.json")) {
                val file = File(context.filesDir, fileName)
                if (file.exists() && !file.delete()) ok = false
            }
        }
        if (id == BuiltinModelCatalog.JAPANESE_DICTIONARY) {
            japaneseDictionaryUnpackedDir(context)?.let { if (!it.deleteRecursively()) ok = false }
        }
        if (ok) {
            MarketVersionStore.removeModelVersion(context, id)
            ModelAutoUpdater.onUserDeleted(context, id)
            notifyInstalledModelsChanged()
            _downloadStates.update { it - id }
        }
        return when {
            !ok -> LegacyDeleteResult(false, "删除「$name」失败，有些文件没删掉")
            keptUnknownRuntime -> LegacyDeleteResult(true,
                "已删除「$name」的下载副本；输入法目录里同名文件认不出版本，可能是你自己的，没动它")
            else -> LegacyDeleteResult(true, "已删除「$name」")
        }
    }

    /**
     * 模型管理入口汇总：已下载个数与总大小（含整句存着的非当前档和已停用旧模型）。
     * 整句生效档在 models/ 与 rime/ 是硬链接同一份，只算一份（取较大者）。
     */
    fun installedModelSummary(context: Context): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        for (model in allModels()) {
            val downloaded = isModelDownloaded(context, model) || hasStoredModel(context, model)
            if (!downloaded) continue
            count++
            bytes += maxOf(getModelSizeOnDisk(context, model.id),
                dirSize(ModelStorage.getModelDir(context, model.id)))
        }
        val legacy = legacyInstalledModels(context)
        count += legacy.size
        bytes += legacy.sumOf { it.sizeBytes }
        return count to bytes
    }

    suspend fun downloadModel(
        context: Context,
        id: String,
        onProgress: (ModelDownloadState) -> Unit
    ) {
        val model = getModel(id)
        if (model == null) {
            onProgress(ModelDownloadState.Error("未知模型: $id"))
            return
        }
        downloadModel(context, model, onProgress)
    }

    fun downloadModelInBackground(context: Context, model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit = {}, version: ModelVersion? = null,
        onlyIfDefaultPending: Boolean = false,
        /** 用户在模型页确认替换认不出版本的同名文件（[unknownRuntimeFiles]）；只有模型页传 true。 */
        replaceUnknown: Boolean = false): kotlinx.coroutines.Deferred<Unit> {
        val app = context.applicationContext
        val key = "${model.id}:${(version ?: model.resolvedVersion())?.version.orEmpty()}" + if (replaceUnknown) ":replace" else ""
        return downloads.start(key) {
            if (!installFromPackage(app, model, onProgress, version, onlyIfDefaultPending, replaceUnknown))
                performDownload(app, model, onProgress, version, onlyIfDefaultPending, replaceUnknown)
        }
    }

    /**
     * 完整版安装包里带着这个模型（设置向导或用户删掉了手机上的那份）：直接从安装包取回，不联网。
     * 包里没有、或取回失败时返回 false，照常下载。
     */
    private suspend fun installFromPackage(context: Context, model: ModelInfo, onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?, onlyIfDefaultPending: Boolean, replaceUnknown: Boolean): Boolean {
        val target = version ?: model.resolvedVersion() ?: return false
        val source = BundledModelInstaller.packagedSource(context, model, target, replaceUnknown) ?: return false
        if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
            onProgress(ModelDownloadState.Idle)
            return true
        }
        return try {
            onProgress(ModelDownloadState.Downloading(0f, 0, -1))
            source()
            _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
            onProgress(ModelDownloadState.Complete)
            true
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) {
            FileLogger.w(TAG, "从安装包取回 ${model.id} 失败，改为下载：${error.message}")
            false
        }
    }

    suspend fun downloadModel(context: Context, model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit, version: ModelVersion? = null,
        onlyIfDefaultPending: Boolean = false, replaceUnknown: Boolean = false) {
        downloadModelInBackground(context, model, onProgress, version, onlyIfDefaultPending, replaceUnknown).await()
    }

    private suspend fun performDownload(
        context: Context,
        model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?,
        onlyIfDefaultPending: Boolean,
        replaceUnknown: Boolean = false,
    ) {
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        val completionBeforeRequest = guard.completionRevision
        // 自动准备与市场点击同一模型时串行；仅合并排队期间已完成的同版本下载。
        downloadLocks.getOrPut(model.id) { Mutex() }.withLock {
            if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
                onProgress(ModelDownloadState.Idle)
                return@withLock
            }
            val target = version ?: model.resolvedVersion()
            val installed = MarketVersionStore.getModelVersion(context, model.id)
            if (guard.completionRevision != completionBeforeRequest && target != null &&
                installed == target.version && hasDownloadedModelFiles(ModelStorage.getModelDir(context, model.id), target) &&
                (model.category != ModelCategory.CANDIDATE || isModelDownloaded(context, model))) {
                _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
                onProgress(ModelDownloadState.Complete)
                return@withLock
            }
            val starting = ModelDownloadState.Downloading(0f, 0, -1)
            _downloadStates.update { it + (model.id to starting) }
            onProgress(starting)
            try {
                if (model.category == ModelCategory.CANDIDATE && target != null &&
                    runCatching { validateDownloadedModel(ModelStorage.getModelDir(context, model.id), target) }.isSuccess) {
                    // A previous runtime conflict must not force another large network download.
                    val applied = guard.applyExisting(generation,
                        isStillRequested = { !onlyIfDefaultPending || DefaultModelInstaller.isPendingDefault(context, model.id) }) {
                        CandidateModelAssets.installDownloaded(context, model, target, replaceUnknown)
                        MarketVersionStore.setModelVersion(context, model.id, target.version)
                    }
                    val state = if (applied) ModelDownloadState.Complete else ModelDownloadState.Idle
                    _downloadStates.update { it + (model.id to state) }
                    if (applied) notifyInstalledModelsChanged()
                    onProgress(state)
                    return@withLock
                }
                ModelDownloader.downloadModel(context, model, { state ->
                    _downloadStates.update { it + (model.id to state) }
                    if (state is ModelDownloadState.Complete) {
                        // 日语词库下好马上解开、引擎设为只读，不等下次 Rime 准备。
                        com.kingzcheung.xime.settings.JapanesePack.afterInstall(context, model.id)
                        // 轻量版下好汉字手写模型时，生僻字模板一起下。
                        com.kingzcheung.xime.handwriting.HandwritingRarePack.afterInstall(context, model)
                        notifyInstalledModelsChanged()
                    }
                    onProgress(state)
                }, version, install = { staging, destination ->
                    guard.install(generation, staging, destination,
                        isStillRequested = { !onlyIfDefaultPending || DefaultModelInstaller.isPendingDefault(context, model.id) }) {
                        if (model.category == ModelCategory.CANDIDATE && target != null) {
                            CandidateModelAssets.installDownloaded(context, model, target, replaceUnknown)
                        }
                        if (target != null) MarketVersionStore.setModelVersion(context, model.id, target.version)
                    }
                })
            } catch (cancelled: CancellationException) {
                _downloadStates.update { states ->
                    if (states[model.id] is ModelDownloadState.Downloading)
                        states + (model.id to ModelDownloadState.Idle) else states
                }
                throw cancelled
            } catch (error: Exception) {
                val state = ModelDownloadState.Error(modelFailureText(error))
                _downloadStates.update { it + (model.id to state) }
                onProgress(state)
            }
        }
    }

    /** 只删 models/ 里的下载副本，不碰 rime/ 里正在用的同名文件；用于被另一档替代的模型。 */
    internal fun deleteStoredDownload(context: Context, model: ModelInfo): Boolean {
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        return guard.delete {
            val dir = ModelStorage.getModelDir(context, model.id)
            val success = !dir.exists() || dir.deleteRecursively()
            if (success) {
                MarketVersionStore.removeModelVersion(context, model.id)
                notifyInstalledModelsChanged()
                _downloadStates.update { it + (model.id to ModelDownloadState.Idle) }
            }
            success
        }
    }

    fun deleteModel(context: Context, id: String): Boolean {
        val model = getModel(id) ?: return false
        return deleteModel(context, model)
    }

    fun deleteModel(context: Context, model: ModelInfo): Boolean {
        // 轻量版最后一档整句模型不能删（12-14 他）：哪条路来删都在这里挡住，只能下别的档替换。
        if (SentenceModelGuarantee.blocksDelete(context, model.id)) {
            FileLogger.i(TAG, "${model.id} 是手机上唯一的整句模型，不删；要换请下载别的档")
            return false
        }
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        return guard.delete {
            if (model.category == ModelCategory.CANDIDATE && !CandidateModelAssets.removeRuntimeCopy(context, model)) return@delete false
            val dir = if (model.category == ModelCategory.CANDIDATE) ModelStorage.getModelDir(context, model.id)
                else getModelStorageDir(context, model) ?: return@delete false
            val version = installedModelVersion(dir, model, MarketVersionStore.getModelVersion(context, model.id))
                ?: model.resolvedVersion()
            var success = true
            for (fileInfo in version?.files.orEmpty()) {
                val file = findModelFile(dir, version!!, fileInfo.name)
                if (file.exists() && !file.delete()) success = false
            }
            if (success) {
                if (model.category == ModelCategory.ASR) com.kingzcheung.xime.speech.OptimizedEncoder.forget(context, model.id)
                MarketVersionStore.removeModelVersion(context, model.id)
                DefaultModelInstaller.markHandled(context, model.id)
                notifyInstalledModelsChanged()
                _downloadStates.update { it + (model.id to ModelDownloadState.Idle) }
            }
            success
        }
    }
}
