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
            updateDownloadProgress(context, model, ModelDownloadProgress(id,
                ModelDownloadPhase.INSTALLING, null, 0L, -1L,
                activeRuns[id]?.source ?: ModelDownloadSource.BACKGROUND,
                updatedAtMs = System.currentTimeMillis()))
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
                updateDownloadProgress(context, model, ModelDownloadProgress(id,
                    ModelDownloadPhase.COMPLETE, 100, 0L, -1L,
                    activeRuns[id]?.source ?: ModelDownloadSource.BACKGROUND,
                    updatedAtMs = System.currentTimeMillis()))
                notifyInstalledModelsChanged()
            } catch (error: Exception) {
                _downloadStates.update { it + (id to ModelDownloadState.Error(error.message ?: "内置模型准备失败")) }
                // 内置模型准备失败以前只留一个 Error 状态、没人念：落一条持久失败播报，
                // 下次进模型管理页补播（成功不播，首次启动装一排内置模型不能连念）。
                updateDownloadProgress(context, model, ModelDownloadProgress(id,
                    ModelDownloadPhase.FAILED, null, 0L, -1L,
                    activeRuns[id]?.source ?: ModelDownloadSource.BACKGROUND,
                    error.message ?: "内置模型准备失败", System.currentTimeMillis()),
                    // 从安装包取回失败还会改走下载：有账本时这不是终局，不念失败、不清账本；
                    // 独立准备失败没账本，落持久播报补念。
                    announceFailureIfNoRun = true, terminal = false)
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
            updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                ModelDownloadPhase.INSTALLING, null, 0L, -1L,
                activeRuns[model.id]?.source ?: ModelDownloadSource.BACKGROUND,
                updatedAtMs = System.currentTimeMillis()))
            try {
                fill(staging)
                validateDownloadedModel(staging, version)
                check(guard.install(generation, staging, ModelStorage.getModelDir(context, model.id)) {
                    if (model.category == ModelCategory.CANDIDATE)
                        CandidateModelAssets.installDownloaded(context, model, version, replaceUnknown)
                    MarketVersionStore.setModelVersion(context, model.id, version.version)
                }) { "模型导入已取消：${model.id}" }
                _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
                updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                    ModelDownloadPhase.COMPLETE, 100, 0L, -1L,
                    activeRuns[model.id]?.source ?: ModelDownloadSource.BACKGROUND,
                    updatedAtMs = System.currentTimeMillis()))
                notifyInstalledModelsChanged()
            } catch (error: Exception) {
                // 导入失败由导入入口自己播报结果，这里只把行状态落到失败，不重复念。
                updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                    ModelDownloadPhase.FAILED, null, 0L, -1L,
                    activeRuns[model.id]?.source ?: ModelDownloadSource.BACKGROUND,
                    error.message ?: "模型导入失败", System.currentTimeMillis()),
                    terminal = false)
                throw error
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

    // ── 第三十二版第 3 条：细进度 + 带序号的持久播报事件 ──────────────────────────
    // downloadStates 是旧口径（其他模块在用）；downloadProgress 带阶段/来源/百分比，
    // 模型管理页按钮原地变下载中百分之几/校验中/安装中靠它。播报不走列表顶部
    // live region：事件进 announcements 队列，页面前台时逐条 announceForAccessibility
    // 念完按序号清除；完成/失败落盘，离开回来、进程重启后下次进页补播一次。
    private val _downloadProgress = MutableStateFlow<Map<String, ModelDownloadProgress>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, ModelDownloadProgress>> = _downloadProgress

    private val _announcements = MutableStateFlow<List<ModelDownloadAnnouncement>>(emptyList())
    val downloadAnnouncements: StateFlow<List<ModelDownloadAnnouncement>> = _announcements

    private const val ANNOUNCE_PREFS = "model_download_announcements"
    private const val ANNOUNCE_KEY_EVENTS = "events"
    private const val ANNOUNCE_KEY_SEQ = "seq"
    private const val MAX_PERSISTENT_ANNOUNCEMENTS = 20

    private val announcementLock = Any()
    private var announcementsLoaded = false
    private var announcementSeq = 0L

    /** 一次下载的播报账本：进度门控、校验/安装各念一次、终局只念一次。 */
    private class DownloadRun(
        val source: ModelDownloadSource,
        val completion: (() -> ModelDownloadCompletion?)?,
    ) {
        val progressAnnouncer = ModelDownloadProgressAnnouncer()
        var verifyingAnnounced = false
        var installingAnnounced = false
        var startAnnounced = false
        var terminalAnnounced = false
    }
    private val activeRuns = ConcurrentHashMap<String, DownloadRun>()
    /** 立账本和启动任务要原子：任务在 IO 线程一启动就读账本念开始，不能读到空的。 */
    private val downloadStartLock = Any()

    /** 进程重启后把落盘的完成/失败播报读回来；页面和下载入口都会先调，重复调无害。 */
    fun loadDownloadAnnouncements(context: Context) {
        synchronized(announcementLock) {
            if (announcementsLoaded) return
            announcementsLoaded = true
            val prefs = context.applicationContext
                .getSharedPreferences(ANNOUNCE_PREFS, Context.MODE_PRIVATE)
            announcementSeq = prefs.getLong(ANNOUNCE_KEY_SEQ, 0L)
            val stored = prefs.getString(ANNOUNCE_KEY_EVENTS, "").orEmpty()
                .lineSequence().mapNotNull { ModelDownloadAnnouncement.decode(it) }
                .filter { it.persistent }.sortedBy { it.seq }.toList()
            if (stored.isNotEmpty()) {
                announcementSeq = maxOf(announcementSeq, stored.maxOf { it.seq })
                _announcements.value = (stored + _announcements.value)
                    .distinctBy { it.seq }.sortedBy { it.seq }
            }
        }
    }

    private fun persistAnnouncementsLocked(context: Context) {
        val persistent = _announcements.value.filter { it.persistent }
            .takeLast(MAX_PERSISTENT_ANNOUNCEMENTS)
        context.applicationContext.getSharedPreferences(ANNOUNCE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(ANNOUNCE_KEY_SEQ, announcementSeq)
            .putString(ANNOUNCE_KEY_EVENTS, persistent.joinToString("\n") { it.encode() })
            // commit 不用 apply：完成播报落盘后进程马上被杀也要能补播，只在终局写，不频繁。
            .commit()
    }

    private fun emitAnnouncement(
        context: Context,
        modelId: String,
        kind: ModelDownloadAnnouncementKind,
        text: String,
        source: ModelDownloadSource,
        persistent: Boolean,
    ) {
        loadDownloadAnnouncements(context)
        synchronized(announcementLock) {
            val event = ModelDownloadAnnouncement(
                seq = ++announcementSeq, modelId = modelId, kind = kind, text = text,
                source = source, persistent = persistent, createdAtMs = System.currentTimeMillis())
            var next = _announcements.value + event
            // 落盘的只留最近几条，免得攒一堆旧完成回来连念；不落盘的过期由页面清。
            val persistentEvents = next.filter { it.persistent }
            if (persistentEvents.size > MAX_PERSISTENT_ANNOUNCEMENTS) {
                val drop = persistentEvents.dropLast(MAX_PERSISTENT_ANNOUNCEMENTS).map { it.seq }.toSet()
                next = next.filterNot { it.seq in drop }
            }
            _announcements.value = next
            if (persistent) persistAnnouncementsLocked(context)
        }
    }

    /** 页面念完一条按序号清除；同一条不会再念第二遍。 */
    fun ackDownloadAnnouncement(context: Context, seq: Long) {
        synchronized(announcementLock) {
            val before = _announcements.value
            val next = before.filterNot { it.seq == seq }
            if (next.size == before.size) return
            _announcements.value = next
            if (before.any { it.seq == seq && it.persistent }) persistAnnouncementsLocked(context)
        }
    }

    /**
     * 丢掉不落盘的播报（开始/进度/校验/安装）：页面离开或退后台时调，
     * 回来只补播完成/失败，不把旧进度补念一遍。[upToSeq] 只丢进页之前攒的。
     */
    fun dropEphemeralDownloadAnnouncements(context: Context, upToSeq: Long = Long.MAX_VALUE) {
        synchronized(announcementLock) {
            _announcements.value = _announcements.value
                .filter { it.persistent || it.seq > upToSeq }
        }
    }

    /** 这条下载的完成/失败值不值得进模型管理页播报：手动、自动更新、语音/整句模型都念。 */
    private fun announcementRelevant(model: ModelInfo, source: ModelDownloadSource): Boolean =
        source != ModelDownloadSource.BACKGROUND ||
            model.id in ModelManagementPlan.speechModelIds ||
            model.id in ModelManagementPlan.sentenceModelIds

    private fun defaultCompletion(context: Context, model: ModelInfo, source: ModelDownloadSource): ModelDownloadCompletion =
        when {
            source == ModelDownloadSource.AUTO_UPDATE -> ModelDownloadCompletion.UPDATED_KEEP_CHOICE
            model.id in ModelManagementPlan.sentenceModelIds ->
                if (activeSentenceTier(context) == model.id) ModelDownloadCompletion.AUTO_SELECTED
                else ModelDownloadCompletion.NEEDS_CHOOSE
            model.id in ModelManagementPlan.speechModelIds ->
                modelDownloadSpeechCompletion(model.id, null,
                    ModelManagementPlan.speechModelIds.filter { id ->
                        getModel(id)?.let { isModelDownloaded(context, it) } == true
                    }.toSet())
            else -> ModelDownloadCompletion.GENERIC
        }

    /**
     * 细状态的唯一入口：更新 downloadProgress，并按规矩生成播报事件——
     * 手动下载进度每 10% 且间隔够 5 秒念一次（门控在 ModelDownloadProgressAnnouncer），
     * 校验/安装各念一次，完成/失败落盘强提示。没有进行中账本时（导入、内置准备）
     * 只更新行状态不念，除非 [announceFailureIfNoRun]（静默失败也要播）。
     */
    internal fun updateDownloadProgress(
        context: Context,
        model: ModelInfo,
        progress: ModelDownloadProgress,
        announceFailureIfNoRun: Boolean = false,
        /** false = 中间失败（安装包取回失败改走下载）：只更新行状态，不念终局、不清账本。 */
        terminal: Boolean = true,
    ) {
        val app = context.applicationContext
        _downloadProgress.update { it + (model.id to progress) }
        val run = activeRuns[model.id]
        if (run == null) {
            if (announceFailureIfNoRun && progress.phase == ModelDownloadPhase.FAILED &&
                announcementRelevant(model, progress.source)) {
                emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.FAILED,
                    modelDownloadFailureText(model.name, progress.message ?: "未知原因", progress.source),
                    progress.source, persistent = true)
            }
            return
        }
        if (!terminal) return
        val now = System.currentTimeMillis()
        when (progress.phase) {
            ModelDownloadPhase.DOWNLOADING -> {
                if (run.progressAnnouncer.shouldAnnounce(run.source, progress.percent, now)) {
                    emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.PROGRESS,
                        modelDownloadProgressText(model.name, progress.percent!!),
                        run.source, persistent = false)
                }
            }
            ModelDownloadPhase.VERIFYING -> {
                if (run.source == ModelDownloadSource.MANUAL && !run.verifyingAnnounced) {
                    run.verifyingAnnounced = true
                    emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.VERIFYING,
                        modelDownloadVerifyingText(model.name), run.source, persistent = false)
                }
            }
            ModelDownloadPhase.INSTALLING -> {
                if (run.source == ModelDownloadSource.MANUAL && !run.installingAnnounced) {
                    run.installingAnnounced = true
                    emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.INSTALLING,
                        modelDownloadInstallingText(model.name), run.source, persistent = false)
                }
            }
            ModelDownloadPhase.COMPLETE -> {
                if (!run.terminalAnnounced) {
                    run.terminalAnnounced = true
                    if (announcementRelevant(model, run.source)) {
                        val completion = runCatching { run.completion?.invoke() }.getOrNull()
                            ?: defaultCompletion(app, model, run.source)
                        emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.COMPLETE,
                            modelDownloadCompleteText(model.name, run.source, completion,
                                com.kingzcheung.xime.settings.SettingsPreferences.isNetworkEnabled(app)),
                            run.source, persistent = true)
                    }
                }
                activeRuns.remove(model.id, run)
            }
            ModelDownloadPhase.FAILED -> {
                if (!run.terminalAnnounced) {
                    run.terminalAnnounced = true
                    if (announcementRelevant(model, run.source)) {
                        emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.FAILED,
                            modelDownloadFailureText(model.name,
                                progress.message ?: "未知原因", run.source),
                            run.source, persistent = true)
                    }
                }
                activeRuns.remove(model.id, run)
            }
            ModelDownloadPhase.QUEUED -> Unit
        }
    }

    /**
     * 调用方发现下载没下成、但流程里没发过失败状态时补一条（静默失败也播）：
     * 如自动更新下完版本却没换上。已经完成播报过的不会再补失败，免得前后矛盾。
     * 返回是否真的补了。
     */
    fun reportSilentDownloadFailure(
        context: Context,
        model: ModelInfo,
        source: ModelDownloadSource,
        reason: String,
    ): Boolean {
        val current = _downloadProgress.value[model.id]
        if (current?.phase == ModelDownloadPhase.COMPLETE ||
            current?.phase == ModelDownloadPhase.FAILED) return false
        if (!activeRuns.containsKey(model.id)) {
            activeRuns[model.id] = DownloadRun(source, null)
        }
        _downloadStates.update { it + (model.id to ModelDownloadState.Error(reason)) }
        updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
            ModelDownloadPhase.FAILED, null, current?.bytesDownloaded ?: 0L,
            current?.totalBytes ?: -1L, source, reason, System.currentTimeMillis()))
        return true
    }

    /** 断点保留字节与总字节（进程重启后行上显示已下百分比、按钮变继续下载）。 */
    fun partialDownloadInfo(context: Context, model: ModelInfo): Pair<Long, Long> =
        ModelDownloader.partialDownloadBytes(context, model)

    private fun announcementSizeText(model: ModelInfo, version: ModelVersion?): String {
        val target = version ?: model.resolvedVersion()
        target?.size?.takeIf { it.isNotBlank() }?.let { return it }
        val bytes = target?.files?.sumOf { it.sizeBytes } ?: 0L
        return if (bytes > 0) modelDownloadFormatBytes(bytes) else "大小未知"
    }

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
            _downloadProgress.update { it - id }
            activeRuns.remove(id)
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
        replaceUnknown: Boolean = false,
        /** 谁发起的：手动下载才念开始/进度/校验/安装，自动更新和后台只念完成/失败。 */
        source: ModelDownloadSource = ModelDownloadSource.BACKGROUND,
        /** 完成时怎么生效（已自动选用/点选用）；不给就按模型类别推断。 */
        completion: (() -> ModelDownloadCompletion?)? = null): kotlinx.coroutines.Deferred<Unit> {
        val app = context.applicationContext
        loadDownloadAnnouncements(app)
        val key = "${model.id}:${(version ?: model.resolvedVersion())?.version.orEmpty()}" + if (replaceUnknown) ":replace" else ""
        // 任务先等启动方把账本立好再往下走（见 downloadStartLock）。
        val (job, started) = synchronized(downloadStartLock) {
            downloads.startIfAbsent(key) {
            synchronized(downloadStartLock) { }
            // 开始播报在任务里发：断点大小要读盘，且同一模型重复点只念一次。
            val run = activeRuns[model.id]
            if (run != null && !run.startAnnounced) {
                run.startAnnounced = true
                val (partial, total) = partialDownloadInfo(app, model)
                val resumePercent = modelDownloadResumePercent(partial, total)
                run.progressAnnouncer.seed(resumePercent, System.currentTimeMillis())
                updateDownloadProgress(app, model, ModelDownloadProgress(model.id,
                    ModelDownloadPhase.QUEUED, resumePercent, partial, total, source,
                    updatedAtMs = System.currentTimeMillis()))
                if (source == ModelDownloadSource.MANUAL) {
                    emitAnnouncement(app, model.id, ModelDownloadAnnouncementKind.START,
                        modelDownloadStartText(model.name, announcementSizeText(model, version),
                            ModelDownloadPhase.QUEUED, resumePercent),
                        source, persistent = false)
                }
            }
            if (!installFromPackage(app, model, onProgress, version, onlyIfDefaultPending, replaceUnknown, source))
                performDownload(app, model, onProgress, version, onlyIfDefaultPending, replaceUnknown, source)
            }.also { (_, started) ->
                if (started) {
                    // 账本和排队状态立刻立起来：按钮原地变「排队中」，焦点不丢；
                    // 已经在下的同一模型不覆盖进度、不重复念开始。
                    activeRuns[model.id] = DownloadRun(source, completion)
                    updateDownloadProgress(app, model, ModelDownloadProgress(model.id,
                        ModelDownloadPhase.QUEUED, null, 0L, -1L, source,
                        updatedAtMs = System.currentTimeMillis()))
                }
            }
        }
        return job
    }

    /**
     * 完整版安装包里带着这个模型（设置向导或用户删掉了手机上的那份）：直接从安装包取回，不联网。
     * 包里没有、或取回失败时返回 false，照常下载。
     */
    private suspend fun installFromPackage(context: Context, model: ModelInfo, onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?, onlyIfDefaultPending: Boolean, replaceUnknown: Boolean,
        source: ModelDownloadSource): Boolean {
        val target = version ?: model.resolvedVersion() ?: return false
        val packaged = BundledModelInstaller.packagedSource(context, model, target, replaceUnknown) ?: return false
        if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
            finishDeclinedInstall(context, model, onProgress, onlyIfDefaultPending, source)
            return true
        }
        return try {
            onProgress(ModelDownloadState.Downloading(0f, 0, -1))
            updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                ModelDownloadPhase.INSTALLING, null, 0L, -1L, source,
                updatedAtMs = System.currentTimeMillis()))
            packaged()
            _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
            updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                ModelDownloadPhase.COMPLETE, 100, 0L, -1L, source,
                updatedAtMs = System.currentTimeMillis()))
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
        onlyIfDefaultPending: Boolean = false, replaceUnknown: Boolean = false,
        source: ModelDownloadSource = ModelDownloadSource.BACKGROUND,
        completion: (() -> ModelDownloadCompletion?)? = null) {
        downloadModelInBackground(context, model, onProgress, version, onlyIfDefaultPending,
            replaceUnknown, source, completion).await()
    }

    /**
     * 下载完了但安装被拦下、或后台准备已不需要：以前只发 Idle 静默结束。
     * 后台准备且用户已处理掉默认模型时照旧静默（不是失败，是不需要了）；
     * 其他情况（手动下载期间删了模型等）落失败状态并播报原因加重试。
     */
    private fun finishDeclinedInstall(
        context: Context,
        model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit,
        onlyIfDefaultPending: Boolean,
        source: ModelDownloadSource,
    ) {
        if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
            activeRuns.remove(model.id)
            _downloadProgress.update { it - model.id }
            _downloadStates.update { it + (model.id to ModelDownloadState.Idle) }
            onProgress(ModelDownloadState.Idle)
            return
        }
        val current = _downloadProgress.value[model.id]
        _downloadStates.update { it + (model.id to ModelDownloadState.Error(INSTALL_DECLINED_TEXT)) }
        updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
            ModelDownloadPhase.FAILED, null, current?.bytesDownloaded ?: 0L,
            current?.totalBytes ?: -1L, source, INSTALL_DECLINED_TEXT,
            System.currentTimeMillis()))
        onProgress(ModelDownloadState.Error(INSTALL_DECLINED_TEXT))
    }

    private suspend fun performDownload(
        context: Context,
        model: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion?,
        onlyIfDefaultPending: Boolean,
        replaceUnknown: Boolean = false,
        source: ModelDownloadSource = ModelDownloadSource.BACKGROUND,
    ) {
        val guard = installGuards.getOrPut(model.id) { ModelInstallGuard() }
        val generation = guard.currentGeneration()
        val completionBeforeRequest = guard.completionRevision
        // 还没拿到这个模型的安装锁时是排队中（导入/删除/另一路下载占着），按钮写明排队。
        updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
            ModelDownloadPhase.QUEUED,
            _downloadProgress.value[model.id]?.percent,
            _downloadProgress.value[model.id]?.bytesDownloaded ?: 0L,
            _downloadProgress.value[model.id]?.totalBytes ?: -1L, source,
            updatedAtMs = System.currentTimeMillis()))
        // 自动准备与市场点击同一模型时串行；仅合并排队期间已完成的同版本下载。
        downloadLocks.getOrPut(model.id) { Mutex() }.withLock {
            if (onlyIfDefaultPending && !DefaultModelInstaller.isPendingDefault(context, model.id)) {
                finishDeclinedInstall(context, model, onProgress, onlyIfDefaultPending, source)
                return@withLock
            }
            val target = version ?: model.resolvedVersion()
            val installed = MarketVersionStore.getModelVersion(context, model.id)
            if (guard.completionRevision != completionBeforeRequest && target != null &&
                installed == target.version && hasDownloadedModelFiles(ModelStorage.getModelDir(context, model.id), target) &&
                (model.category != ModelCategory.CANDIDATE || isModelDownloaded(context, model))) {
                _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
                updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                    ModelDownloadPhase.COMPLETE, 100, 0L, -1L, source,
                    updatedAtMs = System.currentTimeMillis()))
                onProgress(ModelDownloadState.Complete)
                return@withLock
            }
            val (partial, partialTotal) = partialDownloadInfo(context, model)
            val starting = ModelDownloadState.Downloading(
                (modelDownloadResumePercent(partial, partialTotal) ?: 0) / 100f, partial, partialTotal)
            _downloadStates.update { it + (model.id to starting) }
            updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                ModelDownloadPhase.DOWNLOADING, modelDownloadResumePercent(partial, partialTotal),
                partial, partialTotal, source, updatedAtMs = System.currentTimeMillis()))
            onProgress(starting)
            try {
                if (model.category == ModelCategory.CANDIDATE && target != null &&
                    runCatching { validateDownloadedModel(ModelStorage.getModelDir(context, model.id), target) }.isSuccess) {
                    // A previous runtime conflict must not force another large network download.
                    updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                        ModelDownloadPhase.INSTALLING, 100, partial, partialTotal, source,
                        updatedAtMs = System.currentTimeMillis()))
                    val applied = guard.applyExisting(generation,
                        isStillRequested = { !onlyIfDefaultPending || DefaultModelInstaller.isPendingDefault(context, model.id) }) {
                        CandidateModelAssets.installDownloaded(context, model, target, replaceUnknown)
                        MarketVersionStore.setModelVersion(context, model.id, target.version)
                    }
                    if (applied) {
                        _downloadStates.update { it + (model.id to ModelDownloadState.Complete) }
                        updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                            ModelDownloadPhase.COMPLETE, 100, partial, partialTotal, source,
                            updatedAtMs = System.currentTimeMillis()))
                        notifyInstalledModelsChanged()
                        onProgress(ModelDownloadState.Complete)
                    } else {
                        finishDeclinedInstall(context, model, onProgress, onlyIfDefaultPending, source)
                    }
                    return@withLock
                }
                var installDeclined = false
                ModelDownloader.downloadModel(context, model, { state ->
                    if (state is ModelDownloadState.Idle) {
                        // 下载器说安装被拦下：先扣住不发，下面按来源决定静默还是播报失败。
                        installDeclined = true
                    } else {
                        _downloadStates.update { it + (model.id to state) }
                        if (state is ModelDownloadState.Complete) {
                            // 日语词库下好马上解开、引擎设为只读，不等下次 Rime 准备。
                            com.kingzcheung.xime.settings.JapanesePack.afterInstall(context, model.id)
                            // 轻量版下好汉字手写模型时，生僻字模板一起下。
                            com.kingzcheung.xime.handwriting.HandwritingRarePack.afterInstall(context, model)
                            notifyInstalledModelsChanged()
                        }
                        onProgress(state)
                    }
                }, version, install = { staging, destination ->
                    guard.install(generation, staging, destination,
                        isStillRequested = { !onlyIfDefaultPending || DefaultModelInstaller.isPendingDefault(context, model.id) }) {
                        if (model.category == ModelCategory.CANDIDATE && target != null) {
                            CandidateModelAssets.installDownloaded(context, model, target, replaceUnknown)
                        }
                        if (target != null) MarketVersionStore.setModelVersion(context, model.id, target.version)
                    }
                }, source = source, onDetail = { detail ->
                    updateDownloadProgress(context, model, detail)
                })
                if (installDeclined) {
                    finishDeclinedInstall(context, model, onProgress, onlyIfDefaultPending, source)
                }
            } catch (cancelled: CancellationException) {
                _downloadStates.update { states ->
                    if (states[model.id] is ModelDownloadState.Downloading)
                        states + (model.id to ModelDownloadState.Idle) else states
                }
                // 取消也落失败状态并播报，行上能点重试；断点文件留着，接着下。
                val current = _downloadProgress.value[model.id]
                if (current?.phase?.isActive == true) {
                    updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                        ModelDownloadPhase.FAILED, null, current.bytesDownloaded,
                        current.totalBytes, source, "下载已取消", System.currentTimeMillis()))
                }
                throw cancelled
            } catch (error: Exception) {
                val state = ModelDownloadState.Error(modelFailureText(error))
                _downloadStates.update { it + (model.id to state) }
                updateDownloadProgress(context, model, ModelDownloadProgress(model.id,
                    ModelDownloadPhase.FAILED, null,
                    _downloadProgress.value[model.id]?.bytesDownloaded ?: 0L,
                    _downloadProgress.value[model.id]?.totalBytes ?: -1L, source,
                    state.message, System.currentTimeMillis()))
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
                _downloadProgress.update { it - model.id }
                activeRuns.remove(model.id)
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
                _downloadProgress.update { it - model.id }
                activeRuns.remove(model.id)
            }
            success
        }
    }
}
