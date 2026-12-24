package com.kingzcheung.xime.util

import android.content.Context
import android.util.Log
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.feedback.FeedbackRecorder
import com.kingzcheung.xime.settings.SettingsPreferences
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.ArrayList
import java.util.concurrent.LinkedBlockingQueue

object FileLogger {
    private const val TAG = "FileLogger"
    private const val MAX_LOG_SIZE = 5 * 1024 * 1024
    private const val MAX_LOG_FILES = 10
    /** 所有 APP 日志合计上限；常驻进程写满单个文件就轮转，不再只在启动时检查。 */
    private const val MAX_TOTAL_LOG_BYTES = 30L * 1024 * 1024
    private val ACTIVE_NAME = Regex("""kime_\d{8}(-[a-z0-9]+)?\.log""")
    private const val QUEUE_CAPACITY = 4096
    
    private var logFile: File? = null
    private var logsDir: File? = null
    private var isInitialized = false
    /** 各进程写自己的文件（:asr → kime_日期-asr.log），不再几个进程追加同一个文件。 */
    private var processSuffix = ""
    private var openedDay: LocalDate? = null

    /**
     * 每次打开日志文件（进程启动、跨天、写满换文件）先写的几行设备信息，在 [init] 前设置。
     * 不受调试日志开关限制，公开版也写；只能放设备和版本信息，不能放用户输入的文字。
     */
    @Volatile
    var fileHeader: String = ""

    /** 用户「记录日志」开关：普通 v/d/i 仍只在 Debug 构建写；[diagnostic] 排查日志
     * 在正式包也写（只许记模型/时长/相似度/字数等数字，绝不记识别文字）。默认关闭。 */
    @Volatile
    private var verboseLoggingEnabled = false
    
    private val logQueue = LinkedBlockingQueue<String>(QUEUE_CAPACITY)
    private var writer: BufferedWriter? = null
    private var running = false
    private val writeLock = Any()
    private var lastDiagnosticKey: String? = null
    private var lastDiagnosticAtMs: Long = 0L

    // java.time 格式化器线程安全；SimpleDateFormat 在多线程写日志时会写出错乱时间。
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val fileDateFormat = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val rotatedFormat = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    /** 当天正在写的文件名（含其他进程的），清理日志时必须保留。 */
    fun isActiveLogName(name: String, today: LocalDate = LocalDate.now()): Boolean =
        ACTIVE_NAME.matches(name) && name.startsWith("kime_${fileDateFormat.format(today)}")
    
    fun init(context: Context) {
        if (isInitialized) return
        if (!com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(context) && !context.isDeviceProtectedStorage) return
        try {
            logsDir = File(context.filesDir, "logs")
            if (!logsDir!!.exists()) {
                logsDir!!.mkdirs()
            }
            
            verboseLoggingEnabled = SettingsPreferences.isVerboseLoggingEnabled(context)
            processSuffix = android.app.Application.getProcessName().substringAfter(':', "")
                .lowercase().filter { it.isLetterOrDigit() }.let { if (it.isEmpty()) "" else "-$it" }
            
            openLogFile()
            // 「问题反馈」录日志：每个进程都跟着 files/feedback/live/ACTIVE 开关（见 FeedbackRecorder）。
            runCatching { FeedbackRecorder.init(context.filesDir, processSuffix) }
            cleanOldLogs()
            cleanRimeLogs(context)
            cleanOrphanedLogs()
            
            running = true
            Thread({ flusherLoop() }, "log-flusher").also { it.isDaemon = true }.start()
            
            isInitialized = true
            i(TAG, "FileLogger initialized, log file: ${logFile!!.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize FileLogger", e)
        }
    }
    
    private fun openLogFile() = synchronized(writeLock) {
        val day = LocalDate.now()
        val today = fileDateFormat.format(day)
        logFile = File(logsDir!!, "kime_$today$processSuffix.log")
        
        if (logFile!!.exists() && logFile!!.length() > MAX_LOG_SIZE) {
            val ts = rotatedFormat.format(LocalDateTime.now())
            val newLogFile = File(logsDir!!, "kime_$ts$processSuffix.log")
            logFile!!.renameTo(newLogFile)
            logFile = File(logsDir!!, "kime_$today$processSuffix.log")
        }
        
        writer?.close()
        writer = BufferedWriter(FileWriter(logFile, true)).also { w ->
            val header = fileHeader
            if (header.isNotEmpty()) {
                val timestamp = dateFormat.format(LocalDateTime.now())
                header.lineSequence().forEach { w.write("$timestamp [I] $TAG: $it\n") }
                w.flush()
            }
        }
        openedDay = day
    }

    /** 写满单个文件或跨天时换文件，并按数量和总大小清理旧日志。 */
    private fun rotateIfNeeded() {
        val file = logFile ?: return
        if (file.length() <= MAX_LOG_SIZE && openedDay == LocalDate.now()) return
        openLogFile()
        cleanOldLogs()
    }
    
    private fun flusherLoop() {
        val batch = ArrayList<String>(100)
        while (running) {
            try {
                batch.clear()
                batch.add(logQueue.take())
                logQueue.drainTo(batch, 99)

                val w = writer ?: continue
                synchronized(writeLock) {
                    for (line in batch) {
                        w.write(line)
                    }
                    w.flush()
                }
                rotateIfNeeded()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } catch (e: Exception) {
                Log.e(TAG, "Log flusher error", e)
            }
        }
    }
    
    fun isInitialized(): Boolean = isInitialized

    /** 运行时切换 verbose 日志（跨进程通过设置项/onStartInput 同步）。 */
    fun setVerboseLoggingEnabled(enabled: Boolean) {
        verboseLoggingEnabled = enabled
    }
    
    /**
     * 要不要拼调试级日志：开发版开了调试日志，或者用户在「问题反馈」里正在录日志（公开版也录，
     * 只写进录制文件，过 LogRedactor 去掉文字，不进平时的日志文件、不进 logcat）。
     */
    fun isVerboseLoggingEnabled(): Boolean = debugVerbose() || FeedbackRecorder.capturing

    private fun debugVerbose(): Boolean = BuildConfig.DEBUG && verboseLoggingEnabled

    /** 开关是否打开（不看构建类型）；排查日志与跨进程同步用。 */
    fun isDiagnosticLoggingEnabled(): Boolean = verboseLoggingEnabled

    /**
     * 第二十版排查日志：用户开「记录日志」后正式包也落盘。
     * 第十九版把声纹判定写成普通 i 级，正式包被 debugVerbose() 挡掉，导出只有设备信息。
     * 这里单独开一条通道，但调用方只能传数字/模型名/开关状态，不能传用户文字。
     * 每行同步刷盘，识别完立刻导出也不会漏最后一行。
     */
    fun diagnostic(tag: String, message: String) {
        if (!verboseLoggingEnabled || !isInitialized) return
        // 第二十六版隐私：排查日志统一脱敏，汉字/长数字/邮箱/网址不落盘，导出不带打字内容。
        val safeMessage = com.kingzcheung.xime.feedback.LogRedactor.verbose(message)
        // 第33版耗电：不再每行同步写+flush（调用线程被磁盘拖住、唤醒频繁），改入队由 flusher 批量刷盘；
        // 导出/查看前 getAllLogFiles/getCurrentLogFile 会 flushNow，不漏最后一批。
        // 连续 1 秒内完全相同的诊断行只记一行，重复状态行不再刷屏。
        val nowMs = System.currentTimeMillis()
        val dedupeKey = "$tag:$safeMessage"
        synchronized(writeLock) {
            if (dedupeKey == lastDiagnosticKey && nowMs - lastDiagnosticAtMs < 1_000) return
            lastDiagnosticKey = dedupeKey; lastDiagnosticAtMs = nowMs
        }
        Log.i(tag, safeMessage)
        try {
            val line = "${dateFormat.format(LocalDateTime.now())} [I] $tag: $safeMessage\n"
            logQueue.offer(line)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to queue diagnostic log", e)
        }
    }

    private fun verbose(level: Char, tag: String, message: String) {
        if (debugVerbose()) {
            when (level) { 'V' -> Log.v(tag, message); 'D' -> Log.d(tag, message); else -> Log.i(tag, message) }
            writeToFile(level.toString(), tag, message)
        }
        if (FeedbackRecorder.capturing) FeedbackRecorder.offer(level, tag, message)
    }

    fun v(tag: String, message: String) {
        if (isVerboseLoggingEnabled()) verbose('V', tag, message)
    }

    fun d(tag: String, message: String) {
        if (isVerboseLoggingEnabled()) verbose('D', tag, message)
    }

    fun i(tag: String, message: String) {
        if (isVerboseLoggingEnabled()) verbose('I', tag, message)
    }

    /** 高频路径先检查开关，关闭时连字符串插值也不执行。 */
    inline fun i(tag: String, message: () -> String) {
        if (isVerboseLoggingEnabled()) i(tag, message())
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w(tag, message, throwable)
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }
        writeToFile("W", tag, fullMessage)
    }
    
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }
        writeToFile("E", tag, fullMessage)
    }
    
    fun wtf(tag: String, message: String, throwable: Throwable? = null) {
        Log.wtf(tag, message, throwable)
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }
        writeToFile("F", tag, fullMessage)
    }
    
    private fun writeToFile(level: String, tag: String, message: String) {
        if (!isInitialized) return
        if (level != "V" && level != "D" && level != "I" && FeedbackRecorder.capturing) {
            FeedbackRecorder.offer(level[0], tag, message)
        }
        try {
            val timestamp = dateFormat.format(LocalDateTime.now())
            val logLine = "$timestamp [$level] $tag: $message\n"
            logQueue.offer(logLine)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to queue log", e)
        }
    }
    
    private fun cleanOldLogs() {
        try {
            logsDir?.let { dir ->
                val logFiles = dir.listFiles()
                    ?.filter { it.name.startsWith("kime_") && it.name.endsWith(".log") }
                    ?.sortedByDescending { it.lastModified() }
                    ?: emptyList()
                
                var total = 0L
                logFiles.forEachIndexed { index, file ->
                    total += file.length()
                    val overLimit = index >= MAX_LOG_FILES || total > MAX_TOTAL_LOG_BYTES
                    // 其他进程今天正在写的文件不删：删了空间也不释放，新日志还会丢。
                    if (overLimit && file != logFile && !isActiveLogName(file.name)) file.delete()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean old logs", e)
        }
    }
    
    fun getCurrentLogFile(): File? { flushNow(); return logFile }
    
    fun getAllLogFiles(): List<File> {
        flushNow()
        return logsDir?.listFiles()
            ?.filter { it.name.startsWith("kime_") && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }
    
    fun clearAllLogs() {
        try {
            // 第二十三版真清空：截断而不是删文件。:asr 进程还开着自己的日志文件，
            // 删掉后它写进已删除的文件、合并日志又从旧内容重建，看起来没清掉。
            // 截断后各进程追加写都从文件头开始；合并份直接删。
            logsDir?.listFiles()
                ?.filter { it.name.startsWith("kime_") ||
                    com.kingzcheung.xime.platform.AppIdentity.isDiagnosticLogFileName(it.name) }
                ?.forEach { f ->
                    if (f.name.endsWith("-diagnostic.log") ||
                        com.kingzcheung.xime.platform.AppIdentity.isDiagnosticLogFileName(f.name)) f.delete()
                    else runCatching { java.io.RandomAccessFile(f, "rw").use { it.setLength(0) } }
                }
            logQueue.clear()
            openLogFile()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear logs", e)
        }
    }
    
    private fun cleanOrphanedLogs() {
        try {
            logsDir?.let { dir ->
                dir.listFiles()
                    ?.filter { it.name.endsWith(".log") && !it.name.startsWith("kime_") }
                    ?.forEach { file ->
                        if (file.length() > MAX_LOG_SIZE) {
                            file.delete()
                        }
                    }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean orphaned logs", e)
        }
    }

    private fun cleanRimeLogs(context: Context) {
        try {
            val rimeLogDir = File(File(context.filesDir, "rime"), "logs")
            if (!rimeLogDir.exists()) return
            rimeLogsToDelete(rimeLogDir.listFiles()?.toList().orEmpty()).forEach { it.delete() }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean rime logs", e)
        }
    }

    /**
     * librime 用 glog 写日志，文件名是 rime.kime.<主机>.<用户>.log.WARNING.<时间>.<进程号>，不以 .log 结尾，
     * 以前只认 .log，一个都没清过：每次启动引擎都多几个文件。保留最新 [MAX_LOG_FILES] 个，单个超过
     * [MAX_LOG_SIZE] 的删掉；指向最新文件的 rime.kime.WARNING 等链接不动。
     */
    internal fun rimeLogsToDelete(files: List<File>): List<File> {
        val logs = files.filter { it.isFile && RIME_LOG.matches(it.name) }.sortedByDescending { it.lastModified() }
        return (logs.drop(MAX_LOG_FILES) + logs.filter { it.length() > MAX_LOG_SIZE }).distinct()
    }

    private val RIME_LOG = Regex(""".+\.log(\.(INFO|WARNING|ERROR|FATAL)\..+)?""")

    fun reopenLogFile() {
        openLogFile()
    }

    fun flush() {
        writer?.flush()
    }

    /**
     * 同步把队列中尚未落盘的日志全部写出并 flush。
     * 崩溃处理器必须用这个而不是 [flush]：[flush] 只刷 writer，
     * 队列里的行仍依赖后台 flusher 线程，进程即将被杀时会丢失。
     */
    fun flushNow() {
        if (!isInitialized) return
        try {
            val batch = ArrayList<String>(logQueue.size)
            logQueue.drainTo(batch)
            val w = writer ?: return
            synchronized(writeLock) {
                for (line in batch) {
                    w.write(line)
                }
                w.flush()
            }
            // 第33版：flusher 可能刚取走一批还没写完，等一小下再排一次，导出不漏尾巴。
            runCatching { Thread.sleep(50) }
            val rest = ArrayList<String>()
            logQueue.drainTo(rest)
            if (rest.isNotEmpty()) synchronized(writeLock) {
                for (line in rest) w.write(line)
                w.flush()
            }
        } catch (e: Exception) {
            Log.e(TAG, "flushNow failed", e)
        }
    }
}