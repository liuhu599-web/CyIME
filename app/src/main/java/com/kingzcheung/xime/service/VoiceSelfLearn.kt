package com.kingzcheung.xime.service

import android.content.Context
import com.kingzcheung.xime.speech.VoiceWords
import java.io.File

/**
 * 自学习语音纠错（第八版用户定）：语音上屏后记下这段文字；用户随后改字时选上的正确词
 * （拼音候选上屏的词）加入自学习词库——拼音候选靠 Rime 用户词典调频优先，语音识别把这些词
 * 放进热词表最前面参考纠错。只在本机文件，不上传；无痕模式不学。
 */
internal object VoiceSelfLearn {
    const val CORRECTIONS_FILE = "voice/corrections.txt"
    /** 语音上屏后多久内选的词算纠错。 */
    const val WINDOW_MS = 10 * 60 * 1000L
    private const val MAX_CORRECTIONS = 500

    @Volatile private var lastVoiceText: String = ""
    @Volatile private var lastVoiceAtMs: Long = 0L

    fun recordVoiceCommit(text: String, nowMs: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        lastVoiceText = text
        lastVoiceAtMs = nowMs
    }

    /** 纯判断：这次选的词算不算语音纠错。词已在语音原文里、太长太短、超窗口都不学。 */
    fun shouldLearn(word: String, voiceText: String, voiceAtMs: Long, nowMs: Long): Boolean =
        VoiceWords.eligible(word) && voiceText.isNotEmpty() && word !in voiceText &&
            nowMs - voiceAtMs in 0..WINDOW_MS

    /** 用户选词上屏时调用；算纠错就写入词库并立刻进语音热词表。返回是否学了。 */
    fun learnFromCandidate(context: Context, word: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return false
        if (!shouldLearn(word, lastVoiceText, lastVoiceAtMs, nowMs)) return false
        return runCatching {
            val file = File(context.filesDir, CORRECTIONS_FILE)
            file.parentFile?.mkdirs()
            val existing = if (file.isFile) file.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
            val updated = (listOf(word) + existing.filter { it != word }).take(MAX_CORRECTIONS)
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(updated.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
            // 立刻进语音热词表最前面，下一次语音就参考；拼音候选优先靠选词本身的 Rime 调频。
            val userFile = File(context.filesDir, VoiceWords.USER_FILE)
            userFile.parentFile?.mkdirs()
            val userWords = if (userFile.isFile) userFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
            val merged = (updated + userWords.filter { it !in updated }).take(VoiceWords.MAX_USER)
            val userTemp = File(userFile.parentFile, "${userFile.name}.tmp")
            userTemp.writeText(merged.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            if (!userTemp.renameTo(userFile)) { userFile.delete(); userTemp.renameTo(userFile) }
            true
        }.getOrDefault(false)
    }

    fun corrections(context: Context): List<String> = runCatching {
        File(context.filesDir, CORRECTIONS_FILE).takeIf { it.isFile }
            ?.readLines(Charsets.UTF_8)?.filter { VoiceWords.eligible(it) }.orEmpty()
    }.getOrDefault(emptyList())
}
