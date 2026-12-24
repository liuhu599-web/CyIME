package com.kingzcheung.xime.viewmodel

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import com.kingzcheung.xime.platform.AndroidPlatform

data class LogViewerUiState(
    val logFiles: List<File> = emptyList(),
    val selectedLogFile: File? = null,
    val logContent: String = "",
    /** 已在后台拆好的行；只含文件最后 [LogViewerViewModel.TAIL_BYTES]。 */
    val logLines: List<String> = emptyList(),
    val isTruncated: Boolean = false,
    val isLoading: Boolean = false,
    val errorMsg: String? = null
)

sealed class LogViewerEvent {
    data class ShareFile(val uri: Uri, val subject: String, val mimeType: String) : LogViewerEvent()
    data class SavedToDownloads(val path: String) : LogViewerEvent()
    data class ShowError(val message: String) : LogViewerEvent()
}

class LogViewerViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val TAG = "LogViewerViewModel"
    
    private val _uiState = MutableStateFlow(LogViewerUiState())
    val uiState: StateFlow<LogViewerUiState> = _uiState.asStateFlow()
    
    private val _events = MutableSharedFlow<LogViewerEvent>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<LogViewerEvent> = _events.asSharedFlow()
    
    init {
        loadLogFiles()
    }
    
    fun loadLogFiles() {
        FileLogger.flushNow() // 导出/查看前刷盘，最后一行排查日志不能漏
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMsg = null) }
            
            try {
                val logsDir = File(context.filesDir, "logs")
                if (!logsDir.exists()) {
                    logsDir.mkdirs()
                    Log.i(TAG, "Created logs directory: ${logsDir.absolutePath}")
                }
                
                val allFiles = withContext(Dispatchers.IO) {
                    logsDir.listFiles()?.toList() ?: emptyList()
                }
                
                val logFiles = allFiles
                    .filter { it.isFile && it.name.endsWith(".log") }
                    .sortedByDescending { it.lastModified() }
                // 第二十版直达正确日志：主日志有麦克风/模型记录、-asr 日志有声纹判定，
                // 两个文件名太像，读屏容易选错（12-22 导出只有设备信息的就是 -asr 那份）。
                // 进来先把今日两份按时间合并成一份并直接打开，分享/保存默认就是它。
                val merged = withContext(Dispatchers.IO) { buildMergedDiagnosticLog(logsDir) }
                val ordered = if (merged != null)
                    listOf(merged) + logFiles.filter { it.absolutePath != merged.absolutePath }
                else logFiles
                _uiState.update { it.copy(
                    logFiles = ordered,
                    isLoading = false
                )}
                if (merged != null && _uiState.value.selectedLogFile == null) selectLogFile(merged)
            } catch (e: Exception) {
                Log.e(TAG, "Error loading log files", e)
                _uiState.update { it.copy(
                    isLoading = false,
                    errorMsg = e.message
                )}
            }
        }
    }
    
    fun goBackToList() {
        _uiState.update { it.copy(selectedLogFile = null, logContent = "", logLines = emptyList(), isTruncated = false, errorMsg = null) }
    }
    
    fun selectLogFile(file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, selectedLogFile = file) }
            
            try {
                val (content, truncated) = withContext(Dispatchers.IO) { readTail(file) }
                val lines = withContext(Dispatchers.Default) { content.lines() }
                
                _uiState.update { it.copy(
                    logContent = content,
                    logLines = lines,
                    isTruncated = truncated,
                    isLoading = false
                )}
            } catch (e: Exception) {
                Log.e(TAG, "Error reading log file", e)
                _uiState.update { it.copy(
                    isLoading = false,
                    errorMsg = "读取日志失败: ${e.message}"
                )}
            }
        }
    }
    
    fun deleteLogFile(file: File) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                file.delete()
                if (FileLogger.getCurrentLogFile()?.absolutePath == file.absolutePath) {
                    FileLogger.reopenLogFile()
                }
            }
            
            val wasSelected = _uiState.value.selectedLogFile == file
            _uiState.update { state ->
                val newFiles = state.logFiles.filter { it != file }
                state.copy(
                    logFiles = newFiles,
                    selectedLogFile = if (state.selectedLogFile == file) null else state.selectedLogFile,
                    logContent = if (state.selectedLogFile == file) "" else state.logContent,
                    logLines = if (state.selectedLogFile == file) emptyList() else state.logLines
                )
            }
            
            if (wasSelected && _uiState.value.logFiles.isNotEmpty()) {
                selectLogFile(_uiState.value.logFiles.first())
            }
        }
    }
    
    fun clearAllLogs() {
        viewModelScope.launch {
            // 第二十三版：清空后界面状态一起清，不然还显示旧的合并日志行（用户：点了没清空）。
            _uiState.update { it.copy(isLoading = true, selectedLogFile = null,
                logContent = "", logLines = emptyList(), isTruncated = false) }
            withContext(Dispatchers.IO) {
                FileLogger.clearAllLogs()
            }
            _events.tryEmit(LogViewerEvent.ShowError("日志已清空"))
            
            loadLogFiles()
        }
    }
    
    /** 今日主日志 + -asr 日志合并成一份排查日志；两份都没有返回 null。 */
    private fun buildMergedDiagnosticLog(logsDir: File): File? {
        val today = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")
            .format(java.time.LocalDate.now())
        val main = File(logsDir, "kime_$today.log")
        val asr = File(logsDir, "kime_$today-asr.log")
        if (!main.isFile && !asr.isFile) return null
        val merged = File(logsDir, com.kingzcheung.xime.platform.AppIdentity.diagnosticLogFileName(
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd").format(java.time.LocalDate.now())))
        val lines = mergeLogLines(
            if (main.isFile) main.readLines() else emptyList(),
            if (asr.isFile) asr.readLines() else emptyList())
        // 第二十六版隐私：导出合并日志逐行脱敏，旧日志里的候选字/拼音码也不带出去。
        val fieldRedact = Regex("""(code|word|first|top|inject|list)=\S+""")
        val safeLines = lines.map { line ->
            fieldRedact.replace(com.kingzcheung.xime.feedback.LogRedactor.verbose(line)) { m ->
                "${m.groupValues[1]}=redacted"
            }
        }
        merged.writeText(safeLines.joinToString("\n", postfix = "\n"))
        return merged
    }

    /** 分享/保存合并日志前重新合并，刚识别完的新行也带上。 */
    private fun refreshIfMerged(file: File): File =
        if (com.kingzcheung.xime.platform.AppIdentity.isDiagnosticLogFileName(file.name) ||
            file.name.endsWith("-diagnostic.log"))
            buildMergedDiagnosticLog(file.parentFile ?: return file) ?: file
        else file

    /** 只读最后一段，从第一个完整行开始；完整文件用分享或保存。 */
    private fun readTail(file: File): Pair<String, Boolean> {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val start = (length - TAIL_BYTES).coerceAtLeast(0L)
            val bytes = ByteArray((length - start).toInt())
            raf.seek(start)
            raf.readFully(bytes)
            val text = String(bytes, Charsets.UTF_8)
            return if (start == 0L) text to false else text.substringAfter('\n') to true
        }
    }

    companion object {
        const val TAIL_BYTES = 512 * 1024

        /** 两份日志按行首时间戳合并；无时间戳的续行跟在上一行后面。 */
        internal fun mergeLogLines(main: List<String>, asr: List<String>): List<String> {
            fun keyed(lines: List<String>): List<Pair<String, String>> {
                var last = ""
                return lines.map { line ->
                    if (line.length >= 23 && line[4] == '-' && line[7] == '-') last = line.take(23)
                    last to line
                }
            }
            return (keyed(main) + keyed(asr)).sortedBy { it.first }.map { it.second }
        }
    }

    fun shareLogFile(file: File) {
        FileLogger.flushNow()
        viewModelScope.launch {
            try {
                val target = withContext(Dispatchers.IO) { refreshIfMerged(file) }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    target
                )
                _events.emit(LogViewerEvent.ShareFile(
                    uri = uri,
                    subject = "离线输入法日志 - ${target.name}",
                    mimeType = "text/plain"
                ))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to share log file", e)
                _events.emit(LogViewerEvent.ShowError("分享失败: ${e.message}"))
            }
        }
    }
    
    fun saveToDownloads(file: File) {
        FileLogger.flushNow()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val file = refreshIfMerged(file)
                    if (AndroidPlatform.mediaStoreDownloads) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = context.contentResolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                        ) ?: throw Exception("Failed to create MediaStore entry")
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            file.inputStream().use { it.copyTo(output) }
                        }
                    } else {
                        val dest = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            file.name
                        )
                        file.copyTo(dest, overwrite = true)
                    }
                }
                _events.emit(LogViewerEvent.SavedToDownloads("Download/${file.name}"))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save log file", e)
                _events.emit(LogViewerEvent.ShowError("保存失败: ${e.message}"))
            }
        }
    }
}