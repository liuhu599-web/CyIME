package com.kingzcheung.xime.model

import kotlinx.coroutines.*
import java.net.URLDecoder
import java.net.URLEncoder

/** Owned by the application; cancelling a page's await does not cancel its download. */
internal class ModelDownloadQueue(private val scope: CoroutineScope) {
    private val jobs = mutableMapOf<String, Deferred<Unit>>()

    @Synchronized fun start(id: String, download: suspend () -> Unit): Deferred<Unit> =
        startIfAbsent(id, download).first

    /**
     * 同一模型已在下时复用旧任务，第二个返回值 false：调用方据此不重复念「开始下载」、
     * 不把正在跑的进度覆盖回排队中。
     */
    @Synchronized fun startIfAbsent(id: String, download: suspend () -> Unit): Pair<Deferred<Unit>, Boolean> {
        jobs[id]?.takeUnless { it.isCompleted }?.let { return it to false }
        val job = scope.async(start = CoroutineStart.LAZY) { download() }
        jobs[id] = job
        job.invokeOnCompletion { synchronized(this) { if (jobs[id] === job) jobs.remove(id) } }
        job.start()
        return job to true
    }

    @Synchronized fun isActive(id: String): Boolean = jobs[id]?.isCompleted == false
}

// ── 第三十二版第 3 条：模型下载阶段 / 来源 / 进度 / 播报事件 ─────────────────────
// 旧的 ModelDownloadState（Idle/Downloading/Error/Complete）保持原样给其他模块用；
// 这里是模型管理页要的细状态：阶段、来源、按字节加权的百分比、带序号的播报事件。
// 纯逻辑都放在本文件，单测不碰 Android；落盘与流程在 ModelManager。

/** 下载走到哪一步。排队/下载/校验/安装是进行中，完成/失败是终局。 */
enum class ModelDownloadPhase {
    QUEUED, DOWNLOADING, VERIFYING, INSTALLING, COMPLETE, FAILED;

    val isActive: Boolean get() = this == QUEUED || this == DOWNLOADING || this == VERIFYING || this == INSTALLING
    val isTerminal: Boolean get() = this == COMPLETE || this == FAILED
}

/** 这次下载是谁发起的：用户在模型页点下载 / 自动更新 / 后台准备（默认模型、整句保底等）。 */
enum class ModelDownloadSource { MANUAL, AUTO_UPDATE, BACKGROUND }

/** 下载完成后的生效方式，播报时区分「已自动选用」和「点选用才生效」。 */
enum class ModelDownloadCompletion {
    /** 已自动选用并生效（整句档自动替换、自动安排的语音模型、后台备好的默认模型）。 */
    AUTO_SELECTED,
    /** 还没选用，要点这一行的「选用」才生效（手动指定了别的语音组合）。 */
    NEEDS_CHOOSE,
    /** 自动更新换了新版，原来的选用不变。 */
    UPDATED_KEEP_CHOICE,
    /** 还差前置模型，现在选不了（X-ASR 要先有 Paraformer 和 SenseVoice）。 */
    NEEDS_PREREQUISITES,
    /** 只说装好了，不承诺选用状态（其他候选模型等）。 */
    GENERIC,
}

/**
 * 一个模型当前的下载细状态。[percent] 为 null 表示总大小不知道（目录没给大小、
 * 服务器没给总长），界面只念已下字节数，不编百分比。
 */
data class ModelDownloadProgress(
    val modelId: String,
    val phase: ModelDownloadPhase,
    val percent: Int? = null,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val source: ModelDownloadSource = ModelDownloadSource.BACKGROUND,
    /** 失败原因（phase=FAILED 时）。 */
    val message: String? = null,
    val updatedAtMs: Long = 0L,
)

enum class ModelDownloadAnnouncementKind { START, PROGRESS, VERIFYING, INSTALLING, COMPLETE, FAILED }

/**
 * 一条要念给用户听的下载播报。[seq] 全局递增，页面念完按序号确认清除，同一条不念两遍。
 * [persistent] 的（完成/失败）落盘保存：离开页面、退到后台、甚至进程重启后，
 * 下次进模型管理页补播一次；不落盘的（开始/进度/校验/安装）只在页面前台时念，
 * 过期就丢，不在回来时把旧进度一股脑补念。
 */
data class ModelDownloadAnnouncement(
    val seq: Long,
    val modelId: String,
    val kind: ModelDownloadAnnouncementKind,
    val text: String,
    val source: ModelDownloadSource,
    val persistent: Boolean,
    val createdAtMs: Long,
) {
    /** 落盘一行：字段用 | 分隔，文本 URL 编码，模型名和原因里有什么字符都不怕。 */
    internal fun encode(): String = listOf(
        seq.toString(), modelId, kind.name, source.name,
        if (persistent) "1" else "0", createdAtMs.toString(),
        URLEncoder.encode(text, "UTF-8"),
    ).joinToString("|")

    companion object {
        internal fun decode(line: String): ModelDownloadAnnouncement? {
            val parts = line.split("|")
            if (parts.size != 7) return null
            return runCatching {
                ModelDownloadAnnouncement(
                    seq = parts[0].toLong(),
                    modelId = parts[1],
                    kind = ModelDownloadAnnouncementKind.valueOf(parts[2]),
                    source = ModelDownloadSource.valueOf(parts[3]),
                    persistent = parts[4] == "1",
                    createdAtMs = parts[5].toLong(),
                    text = URLDecoder.decode(parts[6], "UTF-8"),
                )
            }.getOrNull()
        }
    }
}

/**
 * 进度状态节流：百分比变了、阶段变了、到终局，或离上次发出满 [minIntervalMs]，
 * 才往外发新状态。下载回调按 64KB 一块来，不节流会把界面和读屏都刷爆；
 * 百分比不知道时靠 500ms 那条保证已下字节数还在动。
 */
internal class ModelDownloadProgressThrottle(private val minIntervalMs: Long = 500L) {
    private var lastPhase: ModelDownloadPhase? = null
    private var lastPercent: Int? = null
    private var lastEmitAtMs: Long = Long.MIN_VALUE / 2

    @Synchronized
    fun shouldEmit(phase: ModelDownloadPhase, percent: Int?, nowMs: Long): Boolean {
        val emit = phase != lastPhase || percent != lastPercent ||
            phase.isTerminal || nowMs - lastEmitAtMs >= minIntervalMs
        if (emit) {
            lastPhase = phase
            lastPercent = percent
            lastEmitAtMs = nowMs
        }
        return emit
    }
}

/**
 * 进度播报门控：只念用户手动下载的、页面在前台时（页面不在前台事件会过期丢弃，
 * 见 ModelManager），每跨过一个 10% 档念一次，且两次至少隔 5 秒。
 * 档位到了但间隔不够时不记账：等间隔够了、还在这一档或更高档时补念当前百分比，
 * 不会因为下得快就把 10%、20% 挤在一起连念。
 */
internal class ModelDownloadProgressAnnouncer(
    private val minIntervalMs: Long = 5_000L,
    private val stepPercent: Int = 10,
) {
    private var lastBucket = 0
    private var lastAnnounceAtMs: Long = Long.MIN_VALUE / 2

    /** 断点续下时把已下档位记账：开始播报已念过已下百分比，进度不紧接着重复念同一档。 */
    @Synchronized
    fun seed(resumePercent: Int?, nowMs: Long) {
        val value = resumePercent ?: return
        lastBucket = value / stepPercent
        lastAnnounceAtMs = nowMs
    }

    @Synchronized
    fun shouldAnnounce(source: ModelDownloadSource, percent: Int?, nowMs: Long): Boolean {
        if (source != ModelDownloadSource.MANUAL) return false
        val value = percent ?: return false
        if (value >= 100) return false // 100% 后面紧跟着校验播报，不再单独念进度。
        val bucket = value / stepPercent
        if (bucket <= lastBucket) return false
        if (nowMs - lastAnnounceAtMs < minIntervalMs) return false
        lastBucket = bucket
        lastAnnounceAtMs = nowMs
        return true
    }
}

/** 按字节加权的百分比：已下完的文件字节 + 当前文件已下字节，除以总字节。大小不知道返回 null。 */
internal fun modelDownloadPercent(downloadedBytes: Long, totalBytes: Long): Int? {
    if (totalBytes <= 0L) return null
    return (downloadedBytes.coerceIn(0L, totalBytes) * 100L / totalBytes).toInt()
}

internal fun modelDownloadByteWeightedPercent(
    completedFileBytes: Long,
    currentFileDownloadedBytes: Long,
    totalBytes: Long,
): Int? = modelDownloadPercent(completedFileBytes + currentFileDownloadedBytes, totalBytes)

/** 断点文件已下的百分比（进程重启后显示「已下百分之几」）；总大小不知道或没断点返回 null。 */
internal fun modelDownloadResumePercent(partialBytes: Long, totalBytes: Long): Int? =
    if (partialBytes <= 0L) null else modelDownloadPercent(partialBytes, totalBytes)

/** 大小文字，和模型页 modelFormatSize 同一口径，播报和按钮描述共用。 */
internal fun modelDownloadFormatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes.toDouble() / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))
}

/** 下载按钮原地变的可见文字：排队中 / 下载中37% / 校验中 / 安装中。 */
internal fun modelDownloadPhaseButtonText(progress: ModelDownloadProgress): String = when (progress.phase) {
    ModelDownloadPhase.QUEUED -> "排队中"
    ModelDownloadPhase.DOWNLOADING -> progress.percent?.let { "下载中$it%" } ?: "下载中"
    ModelDownloadPhase.VERIFYING -> "校验中"
    ModelDownloadPhase.INSTALLING -> "安装中"
    ModelDownloadPhase.COMPLETE -> "下载完成"
    ModelDownloadPhase.FAILED -> "重试下载"
}

/** 行状态文字：阶段 + 百分比（或已下字节数）/ 失败原因。 */
internal fun modelDownloadStatusText(progress: ModelDownloadProgress): String = when (progress.phase) {
    ModelDownloadPhase.QUEUED -> "排队等待下载"
    ModelDownloadPhase.DOWNLOADING -> progress.percent?.let { "下载中 $it%" }
        ?: if (progress.bytesDownloaded > 0) "下载中，已下 ${modelDownloadFormatBytes(progress.bytesDownloaded)}"
        else "下载中"
    ModelDownloadPhase.VERIFYING -> "校验中"
    ModelDownloadPhase.INSTALLING -> "安装中"
    ModelDownloadPhase.COMPLETE -> "下载完成"
    ModelDownloadPhase.FAILED -> "下载失败" + (progress.message?.let { "：$it" } ?: "")
}

/**
 * 下载进行中按钮的读屏描述：模型名、大小、阶段百分比都带上，
 * 点按只朗读进度（不重复触发下载），描述里把这件事说清。
 */
internal fun modelDownloadProgressButtonDescription(
    modelName: String,
    sizeText: String,
    progress: ModelDownloadProgress,
): String {
    val state = when (progress.phase) {
        ModelDownloadPhase.QUEUED -> "排队等待下载"
        ModelDownloadPhase.DOWNLOADING -> progress.percent?.let { "下载中百分之$it" }
            ?: "下载中，已下 ${modelDownloadFormatBytes(progress.bytesDownloaded)}"
        ModelDownloadPhase.VERIFYING -> "正在校验下载的文件"
        ModelDownloadPhase.INSTALLING -> "正在安装"
        ModelDownloadPhase.COMPLETE -> "下载完成"
        ModelDownloadPhase.FAILED -> "下载失败"
    }
    return "「$modelName」，大小 $sizeText，$state。点按朗读当前进度，不会重复下载"
}

/** 点按进行中按钮时念的那句进度。 */
internal fun modelDownloadTapProgressText(modelName: String, progress: ModelDownloadProgress): String =
    "「$modelName」${modelDownloadStatusText(progress)}"

/** 未下载时下载按钮的可见文字：有断点就写继续下载和已下百分比，失败过写重试。 */
internal fun modelDownloadStartButtonText(
    failed: Boolean,
    resumePercent: Int?,
    resumeBytes: Long,
    shortName: String? = null,
): String {
    val verb = when {
        failed -> "重试下载"
        resumePercent != null || resumeBytes > 0L -> "继续下载"
        else -> "下载"
    }
    val base = if (shortName != null) "$verb$shortName" else verb
    return if (resumePercent != null) "$base（已下$resumePercent%）" else base
}

/** 未下载时下载按钮的读屏描述：模型名、大小、断点、失败重试都写清。 */
internal fun modelDownloadStartButtonDescription(
    modelName: String,
    sizeText: String,
    failed: Boolean,
    resumePercent: Int?,
    resumeBytes: Long,
    extra: String? = null,
): String {
    val action = when {
        failed && resumePercent != null -> "重试下载「$modelName」，大小 $sizeText，上次已下百分之$resumePercent，接着下"
        failed -> "重试下载「$modelName」，大小 $sizeText"
        resumePercent != null -> "继续下载「$modelName」，大小 $sizeText，已下百分之$resumePercent，接着下，不用从头下"
        resumeBytes > 0L -> "继续下载「$modelName」，大小 $sizeText，已下 ${modelDownloadFormatBytes(resumeBytes)}，接着下"
        else -> "下载「$modelName」，大小 $sizeText"
    }
    return if (extra.isNullOrBlank()) action else "$action。$extra"
}

/** 一行模型合并后的读屏描述：名称、用途、大小、状态一次念完，按钮另算不混进来。 */
internal fun modelDownloadRowDescription(
    modelName: String,
    purpose: String,
    sizeText: String,
    statusText: String,
    extraDetail: String? = null,
): String = listOfNotNull(
    "「$modelName」",
    purpose.takeIf { it.isNotBlank() },
    "大小 $sizeText",
    statusText,
    extraDetail?.takeIf { it.isNotBlank() },
).joinToString("，")

/** 开始下载播报：念模型名和大小，有断点说清接着下。 */
internal fun modelDownloadStartText(
    modelName: String,
    sizeText: String,
    phase: ModelDownloadPhase,
    resumePercent: Int?,
): String {
    // 排队还是已开下由按钮上的「排队中/下载中百分之几」说，开始播报只念名和大小。
    val head = "开始下载「$modelName」，大小 $sizeText"
    return if (resumePercent != null && resumePercent > 0) "$head，已下百分之$resumePercent，接着下" else head
}

internal fun modelDownloadProgressText(modelName: String, percent: Int): String =
    "「$modelName」已下载百分之$percent"

internal fun modelDownloadVerifyingText(modelName: String): String =
    "「$modelName」正在校验下载的文件"

internal fun modelDownloadInstallingText(modelName: String): String =
    "「$modelName」正在安装"

/**
 * 完成强提示：区分已自动选用 / 点选用才生效 / 自动更新换新版 / 还差前置模型，
 * 联网开关还开着时提醒关掉（下完不关是隐私口径，第三十一版定的）。
 */
internal fun modelDownloadCompleteText(
    modelName: String,
    source: ModelDownloadSource,
    completion: ModelDownloadCompletion,
    networkOn: Boolean,
): String {
    val head = if (source == ModelDownloadSource.AUTO_UPDATE)
        "自动更新完成：「$modelName」已换成新版" else "下载完成：「$modelName」"
    val outcome = when (completion) {
        ModelDownloadCompletion.AUTO_SELECTED -> "已自动选用并生效"
        ModelDownloadCompletion.NEEDS_CHOOSE -> "还没有选用，点这一行的「选用」才生效"
        ModelDownloadCompletion.UPDATED_KEEP_CHOICE -> "原来的选用不变"
        ModelDownloadCompletion.NEEDS_PREREQUISITES ->
            "还不能选用，先下载 Paraformer 和 SenseVoice，再点「选用」"
        ModelDownloadCompletion.GENERIC -> "已经装好"
    }
    val network = if (networkOn) "。联网开关还开着，记得在本页上方关掉" else ""
    return "$head，$outcome$network"
}

/** 失败播报：念原因并指到重试入口；原因里已经写了重试就不重复。 */
internal fun modelDownloadFailureText(
    modelName: String,
    reason: String,
    source: ModelDownloadSource,
): String {
    val head = if (source == ModelDownloadSource.AUTO_UPDATE)
        "自动更新「$modelName」失败" else "「$modelName」下载失败"
    val clean = reason.trim().trimEnd('。')
    val retry = if ("重试" in clean) "" else "。可以点「重试下载」再试"
    return "$head：$clean$retry"
}

/** 整句模型一次只能下一档：别的档在下时，这档入口置灰的原因（可见文字和读屏描述共用）。 */
internal fun modelDownloadSentenceBlockedReason(
    blockingName: String,
    blockingProgress: ModelDownloadProgress,
): String = "「$blockingName」${modelDownloadStatusText(blockingProgress)}，" +
    "整句模型一次只能下一档，它下完再下载这一档"

/**
 * 语音模型下完的生效方式：自动安排（没手动指定）下完就自动用上；
 * 手动组合里正好包含它，组合齐了也自动生效；手动指定了别的组合，要点「选用」。
 * X-ASR 没齐 Paraformer + SenseVoice 时还选不了。
 */
internal fun modelDownloadSpeechCompletion(
    modelId: String,
    manualChoice: String?,
    downloadedIdsAfter: Set<String>,
): ModelDownloadCompletion {
    if (modelId == "xasr-zh-en-punct-int8" &&
        !("paraformer-zh-en-int8" in downloadedIdsAfter && "sensevoice-multilingual-int8" in downloadedIdsAfter)) {
        return ModelDownloadCompletion.NEEDS_PREREQUISITES
    }
    if (manualChoice == null) return ModelDownloadCompletion.AUTO_SELECTED
    return if (modelId in ModelManagementPlan.speechIdsInChoice(manualChoice))
        ModelDownloadCompletion.AUTO_SELECTED else ModelDownloadCompletion.NEEDS_CHOOSE
}
