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
    /** 语音上屏后用户删过已上屏文字：改错字的明确信号（第十三版）。 */
    @Volatile private var deletedAfterVoice: Boolean = false
    /** 逐字选的单字先攒着，攒满 2 字拼成词学（改错字常逐字选，单字以前全被筛掉）。 */
    @Volatile private var pendingSingle: String = ""
    @Volatile private var pendingSingleAtMs: Long = 0L

    fun recordVoiceCommit(text: String, nowMs: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        // 同一会话分段定稿会多次记录：拼起来保留整句，别被最后一段（常是标点/短句）覆盖。
        lastVoiceText = if (nowMs - lastVoiceAtMs in 0..WINDOW_MS && lastVoiceText.isNotEmpty())
            (lastVoiceText + text).takeLast(500) else text
        lastVoiceAtMs = nowMs
        deletedAfterVoice = false
        pendingSingle = ""
    }

    /** 用户删已上屏文字时调用（删拼音组合不算）。 */
    fun noteDeletion(nowMs: Long = System.currentTimeMillis()) {
        if (nowMs - lastVoiceAtMs in 0..WINDOW_MS) deletedAfterVoice = true
    }

    /** 纯判断：这次选的词算不算语音纠错。词已在语音原文里、太长太短、超窗口都不学。 */
    fun shouldLearn(word: String, voiceText: String, voiceAtMs: Long, nowMs: Long,
        deletedAfterVoice: Boolean = false): Boolean =
        VoiceWords.eligible(word) && voiceText.isNotEmpty() &&
            // 第十三版：以前词在语音原文里出现过就不学，但改错字选的正确词
            // 常与原文重叠（如原文「语音识别」改选「识别」），全被筛掉。
            // 删过字就是改错信号，此时照学；没删过仍要求词不在原文里防误学。
            (word !in voiceText || deletedAfterVoice) &&
            nowMs - voiceAtMs in 0..WINDOW_MS

    /** 用户选词上屏时调用；算纠错就写入词库并立刻进语音热词表。返回是否学了。 */
    /** 返回实际学到的词（逐字选时是拼成的词），没学返回 null，供朗读提示验证。 */
    fun learnFromCandidate(context: Context, word: String, nowMs: Long = System.currentTimeMillis()): String? {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return null
        var target = word
        // 单字候选：攒两个拼词学。改一个错别字常逐字选，以前单字全被 eligible 筛掉。
        if (word.length == 1 && word[0] in '㐀'..'鿿' &&
            nowMs - lastVoiceAtMs in 0..WINDOW_MS && deletedAfterVoice) {
            if (pendingSingle.isNotEmpty() && nowMs - pendingSingleAtMs in 0..60_000) {
                target = pendingSingle + word
                pendingSingle = ""
            } else {
                pendingSingle = word; pendingSingleAtMs = nowMs; return null
            }
        }
        if (!shouldLearn(target, lastVoiceText, lastVoiceAtMs, nowMs, deletedAfterVoice)) return null
        val learned = runCatching {
            val file = File(context.filesDir, CORRECTIONS_FILE)
            file.parentFile?.mkdirs()
            val existing = if (file.isFile) file.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
            val updated = (listOf(target) + existing.filter { it != target }).take(MAX_CORRECTIONS)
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
        return if (learned) target else null
    }

    /** 导出文本：一行一个词，# 开头是说明。别人导入后同样进语音热词和自学习词库。 */
    fun exportText(words: List<String>): String =
        "# CyIME读屏版自学习词库，一行一个词\n" + words.distinct().joinToString("\n", postfix = "\n")

    /** 导入文本解析：跳过空行和 # 说明行，只收 2~6 个汉字的词。 */
    fun parseImport(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .filter { VoiceWords.eligible(it) }.distinct().take(MAX_CORRECTIONS).toList()

    /** 导入合并：新词在前，写回词库并置顶语音热词。返回导入词数。 */
    fun importWords(context: Context, words: List<String>): Int {
        if (words.isEmpty()) return 0
        val merged = (words + corrections(context).filter { it !in words }).take(MAX_CORRECTIONS)
        val file = File(context.filesDir, CORRECTIONS_FILE)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(merged.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        val userFile = File(context.filesDir, VoiceWords.USER_FILE)
        userFile.parentFile?.mkdirs()
        val userWords = if (userFile.isFile) userFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
        val all = (merged + userWords.filter { it !in merged }).take(VoiceWords.MAX_USER)
        val userTemp = File(userFile.parentFile, "${userFile.name}.tmp")
        userTemp.writeText(all.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!userTemp.renameTo(userFile)) { userFile.delete(); userTemp.renameTo(userFile) }
        return words.size
    }

    fun corrections(context: Context): List<String> = runCatching {
        File(context.filesDir, CORRECTIONS_FILE).takeIf { it.isFile }
            ?.readLines(Charsets.UTF_8)?.filter { VoiceWords.eligible(it) }.orEmpty()
    }.getOrDefault(emptyList())
}
