package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** GitHub's immutable release-asset endpoint otherwise returns JSON rather than model bytes. */
internal fun modelDownloadRequest(url: String): Request.Builder {
    val builder = Request.Builder().url(url)
    val parsed = builder.build().url
    if (parsed.host == "api.github.com" &&
        Regex("/repos/[^/]+/[^/]+/releases/assets/[0-9]+").matches(parsed.encodedPath)) {
        builder.header("Accept", "application/octet-stream")
    }
    return builder
}

/** 网断了、连不上、等不到数据：已下的部分还留着，下次接着续。 */
internal const val NETWORK_FAILURE_TEXT = "连不上下载服务器，请检查网络后点重试"

/** 下载完了但安装被拦下（期间删了模型等）：细状态里带这个原因，ModelManager 据此播报失败。 */
internal const val INSTALL_DECLINED_TEXT = "下载完了但没有装上，可能下载期间删过这个模型"

/** 把下载/安装失败换成用户看得懂、知道下一步做什么的一句话。 */
internal fun modelFailureText(error: Throwable): String {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    val text = chain.mapNotNull { it.message }.joinToString(" ")
    return when {
        chain.any { it is java.net.UnknownHostException || it is java.net.SocketException ||
            it is java.net.SocketTimeoutException || it is java.net.ProtocolException ||
            it is java.io.EOFException || it is javax.net.ssl.SSLException } -> NETWORK_FAILURE_TEXT
        "ENOSPC" in text || "No space left" in text -> "存储空间不够，清理一些空间后点重试"
        // 这条的 cause 是旧文件的校验失败，要先于“不完整”判断。
        "保留已有不同版本" in text -> "输入法目录里有一份认不出版本的同名文件，为免覆盖没有安装；点重试可以替换它"
        "校验失败" in text || "不完整" in text -> "下载的文件不完整，请点重试重新下载"
        else -> "下载失败：${chain.firstNotNullOfOrNull { it.message } ?: "未知原因"}。可点重试"
    }
}

/** 下到一半断了：[written] 是这次请求新写进 .part 的字节数，大于 0 说明有进展、值得接着续。 */
internal class ResumableInterruption(cause: IOException, val written: Long) : IOException(cause.message, cause)

/** 这条线路明显太慢，还有没试过的线路时先换过去（见 [SlowRouteGuard]）。 */
internal class SlowRouteException(message: String) : IOException(message)

/**
 * 下载头 [WINDOW_MS] 毫秒的平均速度低于 [MIN_BYTES_PER_SECOND] 时判为慢线路。
 * 只看大文件（小文件慢几秒无所谓）；只在 [enabled]（后面还有没试过的线路）时生效，最后一条线路照常下完。
 */
internal class SlowRouteGuard(
    private val enabled: Boolean,
    private val totalBytes: Long,
    private val startMs: Long,
) {
    private var checked = false

    /** 返回 true 表示该放弃这条线路。 */
    fun isSlow(downloadedBytes: Long, nowMs: Long): Boolean {
        if (!enabled || checked || totalBytes in 0 until MIN_FILE_BYTES) return false
        val elapsed = nowMs - startMs
        if (elapsed < WINDOW_MS) return false
        checked = true
        return downloadedBytes * 1000 < MIN_BYTES_PER_SECOND * elapsed
    }

    companion object {
        const val WINDOW_MS = 15_000L
        /** 150 KB/s：200 多 MB 的语音模型按这个速度要二十多分钟。 */
        const val MIN_BYTES_PER_SECOND = 150L * 1024
        const val MIN_FILE_BYTES = 8L * 1024 * 1024
    }
}

object ModelDownloader {

    private const val TAG = "ModelDownloader"
    private const val CONNECT_TIMEOUT = 30L
    /**
     * 这么久一个字节都没来就当断了，接着续传。原来是 300 秒：移动数据断开又连上，旧连接不会报错，
     * 下载要干等 5 分钟才接着下（12-15 模拟器）。
     */
    private const val READ_TIMEOUT = 30L
    private const val MAX_RETRIES = 3
    /** 一个文件最多续传几次（每次都下到了新内容才算）。 */
    private const val MAX_RESUMES = 20
    private const val RESUME_DELAY_MS = 1500L

    internal val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun downloadModel(
        context: Context,
        modelInfo: ModelInfo,
        onProgress: (ModelDownloadState) -> Unit,
        version: ModelVersion? = null,
        install: (File, File) -> Boolean = { staging, destination -> installDownloadedModel(staging, destination); true },
        /** 第三十二版细状态（阶段/来源/字节百分比）；旧 [onProgress] 照常发，其他模块不用改。 */
        source: ModelDownloadSource = ModelDownloadSource.BACKGROUND,
        onDetail: (ModelDownloadProgress) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        // 细状态统一从这里发：节流（百分比变化或 500ms）后同时喂旧回调和细回调，
        // 两边看到的百分比永远一致。终局/阶段变化不受节流挡。
        val throttle = ModelDownloadProgressThrottle()
        fun emit(phase: ModelDownloadPhase, downloaded: Long, total: Long, message: String? = null) {
            val percent = modelDownloadPercent(downloaded, total)
            if (!throttle.shouldEmit(phase, percent, System.currentTimeMillis())) return
            onDetail(ModelDownloadProgress(modelInfo.id, phase, percent, downloaded, total, source,
                message, System.currentTimeMillis()))
            when (phase) {
                ModelDownloadPhase.COMPLETE -> onProgress(ModelDownloadState.Complete)
                ModelDownloadPhase.FAILED -> onProgress(ModelDownloadState.Error(message ?: "下载失败"))
                else -> onProgress(ModelDownloadState.Downloading(
                    (percent ?: 0) / 100f, downloaded, total))
            }
        }
        fun fail(message: String) = emit(ModelDownloadPhase.FAILED, 0L, -1L, message)

        // 第二十六版联网总开关：关着不下载，提示先打开联网开关。
        if (!com.kingzcheung.xime.settings.SettingsPreferences.isNetworkEnabled(context)) {
            fail("联网开关关着，先打开联网开关再下载模型")
            return@withContext
        }
        FileLogger.i(TAG, "Starting download: ${modelInfo.id}")

        val target = version ?: modelInfo.resolvedVersion()
        if (target == null) {
            fail("模型没有可用版本")
            return@withContext
        }
        // 第二十七版：目录外模型（手写/日语/翻译/Qwen3/声纹/拍照等）即使有人直传对象也不下载；
        // 明文 http、无 sha256 的来源一律拒绝（以前空哈希在 verifyModelDigest 里直接放行）。
        ModelCatalogPolicy.downloadRejection(modelInfo, target)?.let { reason ->
            fail(reason)
            return@withContext
        }
        // 总字节：文件清单大小齐全才算得准；归档包大小目录里没有，下的时候按服务器总长算。
        // 归档包是压缩大小、文件清单是解压后大小，不能混算百分比，归档只认服务器总长。
        val knownTotal = if (target.archiveUrl != null) -1L else
            target.files.takeIf { it.isNotEmpty() && it.all { f -> f.sizeBytes > 0 } }
                ?.sumOf { it.sizeBytes } ?: -1L
        // 断点保留的字节：进度从这里起步不回退（前面几个文件要重下时，
        // 按字节算的原始进度会先低于断点百分比，取较大者，界面不倒退）。
        val resumeFloor = partialDownloadBytes(context, modelInfo, target).first
            .let { if (knownTotal > 0) it.coerceAtMost(knownTotal) else it }
        var lastDownloaded = resumeFloor
        var lastTotal = knownTotal
        fun emitPhase(phase: ModelDownloadPhase, downloaded: Long = lastDownloaded, total: Long = lastTotal) {
            val shown = maxOf(downloaded, resumeFloor)
            lastDownloaded = shown
            if (total > 0) lastTotal = total
            emit(phase, shown, lastTotal)
        }

        val storageDir = getStorageDir(context, modelInfo)
        // 断点续传：下到一半的文件放在 models/.partial/，两周没动的清掉（见 ResumableDownload.kt）。
        PartialDownloads.prune(ModelStorage.getModelsRoot(context), System.currentTimeMillis())
        // 暂存在数据目录里：缓存目录里写出的文件挪进模型目录后，系统仍按缓存统计它，模型会被算成几百 MB 的“缓存”。
        val staging = File(ModelStorage.getModelsRoot(context), ".download-${modelInfo.id}-${UUID.randomUUID()}").apply { mkdirs() }

        try {
            emitPhase(ModelDownloadPhase.DOWNLOADING, resumeFloor, knownTotal)
            if (target.archiveUrl != null) {
                downloadAndExtractArchive(context, DownloadMirrors.candidates(context, target.archiveUrl, target.archiveMirrors),
                    staging, target.sha256,
                    onBytes = { downloaded, total -> emitPhase(ModelDownloadPhase.DOWNLOADING, downloaded, total) },
                    onPhase = { phase -> emitPhase(phase) })
                // 归档路径解压时已报安装中，最终校验并入安装阶段，按钮不来回跳校验/安装。
                emitPhase(ModelDownloadPhase.INSTALLING)
                validateDownloadedModel(staging, target)
            } else {
                downloadFiles(context, target.files, staging,
                    onBytes = { downloaded, total -> emitPhase(ModelDownloadPhase.DOWNLOADING, downloaded, total) },
                    onPhase = { phase -> emitPhase(phase) })
                emitPhase(ModelDownloadPhase.VERIFYING)
                validateDownloadedModel(staging, target)
                emitPhase(ModelDownloadPhase.INSTALLING)
            }
            currentCoroutineContext().ensureActive()
            if (!install(staging, storageDir)) {
                // 安装被拦下（下载期间删了模型、后台准备已不需要等）：以前只发 Idle 静默结束，
                // 用户看不出下没下成。现在照常发 Idle 给旧回调，细状态由 ModelManager
                // 按来源决定念不念失败（手动下载必念，后台不需要的不打扰）。
                onProgress(ModelDownloadState.Idle)
                return@withContext
            }
            FileLogger.i(TAG, "Download complete: ${modelInfo.id}")
            emit(ModelDownloadPhase.COMPLETE, if (lastTotal > 0) lastTotal else lastDownloaded, lastTotal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.e(TAG, "Download failed: ${modelInfo.id}: ${e.message}", e)
            fail(modelFailureText(e))
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun getStorageDir(context: Context, modelInfo: ModelInfo): File {
        // 统一规则：所有模型一律存 filesDir/models/<id>/
        return ModelStorage.getModelDir(context, modelInfo.id)
    }

    private suspend fun downloadFiles(
        context: Context,
        files: List<ModelFile>,
        targetDir: File,
        /** (已下总字节, 总字节或 -1)：按字节加权，不再按文件个数平均——大文件下到一半不再假装快好了。 */
        onBytes: (Long, Long) -> Unit,
        onPhase: (ModelDownloadPhase) -> Unit,
    ) {
        val totalFiles = files.size
        // 每个文件大小都给了才有可信总字节；缺一个就只报已下字节，不编百分比。
        val totalBytes = files.takeIf { it.isNotEmpty() && it.all { f -> f.sizeBytes > 0 } }
            ?.sumOf { it.sizeBytes } ?: -1L
        var completedBytes = 0L

        files.forEachIndexed { index, file ->
            FileLogger.i(TAG, "Downloading ${file.name} (${index + 1}/$totalFiles)")
            val target = modelDownloadFile(targetDir, file.name)
            val urls = DownloadMirrors.candidates(context, file.downloadUrl, file.mirrors)
            if (urls.isEmpty()) throw IOException("缺少下载地址：${file.name}")
            val modelsRoot = ModelStorage.getModelsRoot(context)
            var lastError: Exception? = null
            // 慢线路先跳过、排到最后再试：只按地区排序时，一条能连上但很慢的线路会一直下到底，不会换到快的。
            val pending = ArrayDeque(urls)
            val slow = ArrayDeque<String>()
            // 有进展的中断（断网、超时）不算这条线路失败，接着续；没进展才换下一条。防止网一直抖时死循环，续传次数有上限。
            var resumes = 0
            while (pending.isNotEmpty() || slow.isNotEmpty()) {
                val url = pending.removeFirstOrNull() ?: slow.removeFirst()
                currentCoroutineContext().ensureActive()
                // 有 sha256 时各线路共用一份 .part（同一个文件），没有时每条线路一份。
                val partial = PartialDownloads.partialFile(modelsRoot, file.sha256, url)
                var written = 0L
                try {
                    written = downloadSingleFile(url, partial, file.sizeBytes, skipIfSlow = pending.isNotEmpty()) { fileDownloaded, _ ->
                        onBytes(completedBytes + fileDownloaded, totalBytes)
                    }
                    // 换线路的前提是内容一致：每条线路下载完都按目录哈希校验。
                    // 校验大文件要等一会儿，按钮原地变「校验中」，不让用户以为卡死了。
                    // 断点已下完的文件 resumeInto 不发进度，校验前先把百分比补到这个文件末尾。
                    onBytes(completedBytes + partial.length(), totalBytes)
                    onPhase(ModelDownloadPhase.VERIFYING)
                    try {
                        verifyModelDigest(partial, file.sha256)
                    } catch (e: IOException) {
                        partial.delete() // 内容坏了，续不了，下次从头下
                        throw e
                    }
                    PartialDownloads.promote(partial, target)
                    completedBytes += if (file.sizeBytes > 0) file.sizeBytes else target.length()
                    onBytes(completedBytes, totalBytes)
                    lastError = null
                    break
                } catch (e: CancellationException) {
                    // 取消（或进程被杀）时留着 .part，下次点下载接着下。
                    throw e
                } catch (e: SlowRouteException) {
                    FileLogger.w(TAG, "${file.name} 从 $url 下载太慢（${e.message}），先换下一条线路，已下的部分留着续传")
                    slow.addLast(url)
                } catch (e: Exception) {
                    if (e is ResumableInterruption) written = e.written
                    lastError = e
                    if (written > 0 && resumes < MAX_RESUMES) {
                        resumes++
                        FileLogger.w(TAG, "${file.name} 从 $url 下了 ${written / 1024} KB 后中断（${e.message}），接着续传")
                        delay(RESUME_DELAY_MS)
                        pending.addFirst(url)
                    } else {
                        FileLogger.w(TAG, "${file.name} 从 $url 下载失败，尝试下一条线路：${e.message}")
                    }
                }
            }
            lastError?.let { throw it }
        }
    }

    /** 从 [partial] 现有长度接着下；返回本次新写入的字节数。中途断了抛 [ResumableInterruption]，带上已写字节数。 */
    private suspend fun downloadSingleFile(
        url: String,
        partial: File,
        expectedSize: Long,
        skipIfSlow: Boolean = false,
        /** (这个文件已下字节含断点续上的, 这个文件总字节或 -1)。 */
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Long {
        val coroutine = currentCoroutineContext()
        var guard: SlowRouteGuard? = null
        var written = 0L
        try {
            written = resumeInto(partial, expectedSize, open = { offset -> open(url, offset) },
                onBytes = { downloaded, total, newBytes ->
                    written = newBytes
                    onProgress(downloaded, total)
                    // 慢不慢只看这一次请求自己下了多少，续上的旧字节不算。
                    val g = guard ?: SlowRouteGuard(skipIfSlow, total, System.currentTimeMillis()).also { guard = it }
                    if (g.isSlow(newBytes, System.currentTimeMillis())) {
                        throw SlowRouteException("${newBytes / 1024} KB / ${SlowRouteGuard.WINDOW_MS / 1000} s")
                    }
                },
                checkCancelled = { coroutine.ensureActive() })
        } catch (e: SlowRouteException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw ResumableInterruption(e, written)
        }
        FileLogger.i(TAG, "Downloaded ${partial.name}: +$written bytes (${partial.length()} in all)")
        return written
    }

    /** 发请求；[offset] > 0 时带 Range。 */
    private fun open(url: String, offset: Long): RangeResponse {
        require(url.startsWith("https://", ignoreCase = true)) { "模型只从 HTTPS 下载" }
        val builder = modelDownloadRequest(url)
        if (offset > 0) builder.header("Range", "bytes=$offset-")
        val response = client.newCall(builder.build()).execute()
        val body = response.body ?: run { response.close(); throw IOException("Response body is null") }
        return RangeResponse(response.code, response.header("Content-Range"), body.contentLength(), body.byteStream())
    }

    private suspend fun downloadArchive(
        url: String,
        partial: File,
        onBytes: (Long, Long) -> Unit
    ): Long {
        val coroutine = currentCoroutineContext()
        var written = 0L
        try {
            written = resumeInto(partial, 0L, open = { offset -> open(url, offset) },
                onBytes = { downloaded, total, newBytes ->
                    written = newBytes
                    onBytes(downloaded, total)
                },
                checkCancelled = { coroutine.ensureActive() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw ResumableInterruption(e, written)
        }
        FileLogger.i(TAG, "Archive downloaded: +$written bytes (${partial.length()} in all)")
        return written
    }

    private suspend fun downloadAndExtractArchive(
        context: Context,
        archiveUrls: List<String>,
        targetDir: File,
        sha256: String = "",
        onBytes: (Long, Long) -> Unit,
        onPhase: (ModelDownloadPhase) -> Unit,
    ) {
        if (archiveUrls.isEmpty()) throw IOException("缺少下载地址")
        val modelsRoot = ModelStorage.getModelsRoot(context)

        // 每轮先试偏好线路，失败换下一条；重试次数不少于线路数，保证每条至少试一次。
        // 有进展的中断（续传）不占重试次数，但有上限。
        val attempts = maxOf(MAX_RETRIES, archiveUrls.size)
        var attempt = 1
        var resumes = 0
        while (attempt <= attempts) {
            val archiveUrl = archiveUrls[(attempt - 1) % archiveUrls.size]
            // 有 sha256 时各线路共用一份 .part；没有时按线路分开，不把别处的内容拼进来。
            val partial = PartialDownloads.partialFile(modelsRoot, sha256, archiveUrl)
            try {
                downloadArchive(archiveUrl, partial, onBytes)
                onPhase(ModelDownloadPhase.VERIFYING)
                try {
                    verifyModelDigest(partial, sha256)
                } catch (e: IOException) {
                    partial.delete()
                    throw e
                }
                onPhase(ModelDownloadPhase.INSTALLING)
                extractTarBz2(partial, targetDir)
                partial.delete()
                return
            } catch (e: CancellationException) {
                throw e // .part 留着，下次接着下
            } catch (e: Exception) {
                FileLogger.e(TAG, "Attempt $attempt/$attempts ($archiveUrl) failed: ${e.message}")
                val written = (e as? ResumableInterruption)?.written ?: 0L
                if (written > 0 && resumes < MAX_RESUMES) {
                    resumes++
                    delay(RESUME_DELAY_MS)
                    continue // 同一条线路接着续，不算一次失败
                }
                if (attempt < attempts) {
                    val delayMs = 1000L * (1L shl (attempt - 1))
                    delay(delayMs)
                    attempt++
                } else {
                    throw e
                }
            }
        }
    }

    internal fun extractTarBz2(archiveFile: File, targetDir: File) {
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 65536).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        var entry = tarIn.nextEntry
                        while (entry != null) {
                            val rawName = entry.name
                            val parts = rawName.split("/", limit = 2)
                            val entryName = if (parts.size > 1) parts[1] else rawName

                            if (entryName.isNotEmpty() && !entry.isDirectory && !entryName.startsWith("test_wavs/")) {
                                if (!entry.isFile) throw IOException("不支持的模型归档条目")
                                val outputFile = modelDownloadFile(targetDir, entryName)
                                outputFile.parentFile?.mkdirs()
                                FileOutputStream(outputFile).use { out ->
                                    val buffer = ByteArray(8192)
                                    var len: Int
                                    while (tarIn.read(buffer).also { len = it } != -1) {
                                        out.write(buffer, 0, len)
                                    }
                                }
                            }
                            entry = tarIn.nextEntry
                        }
                    }
                }
            }
        }
    }

    /**
     * 断点文件里保留的字节和总字节（进程重启后显示「已下百分之几、继续下载」用）。
     * 多文件模型只有下到一半的那个文件留着 .part，下完的文件在暂存目录里、失败就清掉了，
     * 所以这里是「还留着多少」，不是「上次下到哪」。归档包总大小目录里没有，总字节给 -1，
     * 界面只念已下字节数。每个文件在几条线路下的 .part 取最大的那份（有 sha256 时共用一份）。
     */
    fun partialDownloadBytes(context: Context, modelInfo: ModelInfo, version: ModelVersion? = null): Pair<Long, Long> {
        val target = version ?: modelInfo.resolvedVersion() ?: return 0L to -1L
        val modelsRoot = ModelStorage.getModelsRoot(context)
        fun partialOf(sha256: String, urls: List<String>): Long =
            urls.maxOfOrNull { url ->
                PartialDownloads.partialFile(modelsRoot, sha256, url)
                    .takeIf { it.isFile }?.length() ?: 0L
            } ?: 0L
        if (target.archiveUrl != null) {
            return partialOf(target.sha256, listOf(target.archiveUrl) + target.archiveMirrors) to -1L
        }
        var partial = 0L
        for (file in target.files) {
            val bytes = partialOf(file.sha256, listOf(file.downloadUrl) + file.mirrors)
            partial += if (file.sizeBytes > 0) bytes.coerceAtMost(file.sizeBytes) else bytes
        }
        val total = target.files.takeIf { it.isNotEmpty() && it.all { f -> f.sizeBytes > 0 } }
            ?.sumOf { it.sizeBytes } ?: -1L
        return partial to total
    }

    suspend fun getDownloadSize(modelInfo: ModelInfo, version: ModelVersion? = null): Long {
        val target = version ?: modelInfo.resolvedVersion()
        val url = target?.archiveUrl ?: target?.files?.firstOrNull()?.downloadUrl ?: return -1
        if (!url.startsWith("https://", ignoreCase = true)) return -1
        return try {
            val request = modelDownloadRequest(url).head().build()
            val response = client.newCall(request).execute()
            response.body?.contentLength() ?: -1
        } catch (e: Exception) {
            -1
        }
    }
}
