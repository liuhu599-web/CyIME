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
    /** 错词→正词对（第十四版）：热词只是加分、不保证认对，用户亲手删掉的错词和选上的正词
     *  成对记下，下次语音结果上屏前直接替换，学了就一定生效。 */
    const val PAIRS_FILE = "voice/correction_pairs.txt"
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
    /** 语音上屏后用户逐字删掉的文字（按原文顺序拼回），用来推断错词。 */
    @Volatile private var deletedText: String = ""

    fun recordVoiceCommit(text: String, nowMs: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        // 同一会话分段定稿会多次记录：拼起来保留整句，别被最后一段（常是标点/短句）覆盖。
        lastVoiceText = if (nowMs - lastVoiceAtMs in 0..WINDOW_MS && lastVoiceText.isNotEmpty())
            (lastVoiceText + text).takeLast(500) else text
        lastVoiceAtMs = nowMs
        deletedAfterVoice = false
        pendingSingle = ""
        deletedText = ""
    }

    /** 用户删已上屏文字时调用（删拼音组合不算）；[deleted] 是这一下删掉的字。 */
    fun noteDeletion(deleted: String = "", nowMs: Long = System.currentTimeMillis()) {
        if (nowMs - lastVoiceAtMs in 0..WINDOW_MS) {
            deletedAfterVoice = true
            // 退格从后往前删：新删的字在已删文字的前面。
            if (deleted.isNotEmpty()) deletedText = (deleted + deletedText).takeLast(50)
        }
    }

    /**
     * 推断错词→正词对：删掉的汉字与选上的正词等长、不同、且删掉的确实在语音原文里，
     * 才成对（如删「推拉」选「推拿」）。删了整句再选词的对不上，不猜。
     */
    fun pairFor(deleted: String, correct: String, voiceText: String): Pair<String, String>? {
        val wrong = deleted.filter { it in '㐀'..'鿿' }
        if (wrong.length !in 1..VoiceWords.MAX_CHARS || wrong.length != correct.length) return null
        if (wrong == correct || !correct.all { it in '㐀'..'鿿' }) return null
        if (wrong !in voiceText) return null
        return wrong to correct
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

    /**
     * 用户选词上屏时调用；算纠错就写入词库并立刻进语音热词表，删掉的错词与正词等长时
     * 还成对记下供下次直接替换。返回实际学到的词，没学返回 null（只记日志，不朗读）。
     */
    fun learnFromCandidate(context: Context, word: String, nowMs: Long = System.currentTimeMillis()): String? {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return null
        var target = word
        // 单字改一个错别字：删一字选一字，直接成对学（以前单字全被 eligible 筛掉）。
        val singlePair = if (word.length == 1 && deletedAfterVoice &&
            nowMs - lastVoiceAtMs in 0..WINDOW_MS) pairFor(deletedText, word, lastVoiceText) else null
        if (singlePair != null) {
            val ok = runCatching { writePair(context, singlePair); true }.getOrDefault(false)
            if (ok) {
                com.kingzcheung.xime.util.FileLogger.i("VoiceSelfLearn",
                    "learned pair len=1 pairs=${pairs(context).size}")
                deletedText = ""; pendingSingle = ""
                return word
            }
            return null
        }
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
        val pair = if (deletedAfterVoice) pairFor(deletedText, target, lastVoiceText) else null
        val learned = runCatching {
            if (pair != null) writePair(context, pair)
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
        if (learned) {
            // 只记数量不记词本身：下次查日志能看出学没学、成没成对。
            com.kingzcheung.xime.util.FileLogger.i("VoiceSelfLearn",
                "learned word len=${target.length} pair=${pair != null} " +
                    "words=${corrections(context).size} pairs=${pairs(context).size}")
            deletedText = ""
        }
        return if (learned) target else null
    }

    fun importPair(context: Context, pair: Pair<String, String>) = writePair(context, pair)

    private fun writePair(context: Context, pair: Pair<String, String>) {
        val file = File(context.filesDir, PAIRS_FILE)
        file.parentFile?.mkdirs()
        val existing = pairs(context).filter { it.first != pair.first }
        val updated = (listOf(pair) + existing).take(MAX_CORRECTIONS)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(updated.joinToString("\n", postfix = "\n") { "${it.first}\t${it.second}" }, Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        pairsCache = null
    }

    fun pairs(context: Context): List<Pair<String, String>> = runCatching {
        File(context.filesDir, PAIRS_FILE).takeIf { it.isFile }
            ?.readLines(Charsets.UTF_8)?.mapNotNull { VoiceCorrections.parseLine(it) }.orEmpty()
    }.getOrDefault(emptyList())

    @Volatile private var pairsCache: Pair<String, VoiceCorrections>? = null

    /** 已学的错词→正词替换器（按文件大小+修改时间缓存，学了新词立刻失效）。 */
    fun learnedCorrections(context: Context): VoiceCorrections {
        val file = File(context.filesDir, PAIRS_FILE)
        val key = "${file.length()}:${file.lastModified()}"
        pairsCache?.let { if (it.first == key) return it.second }
        val rules = if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        return VoiceCorrections.parse(rules).also { pairsCache = key to it }
    }

    /** 导出文本：一行一个词，错词→正词对一行「错词→正词」，# 开头是说明。 */
    fun exportText(words: List<String>, pairs: List<Pair<String, String>> = emptyList()): String =
        "# CyIME读屏版自学习词库，一行一个词；带箭头的是错词到正词\n" +
            words.distinct().joinToString("\n", postfix = if (words.isEmpty()) "" else "\n") +
            pairs.distinct().joinToString("\n", postfix = if (pairs.isEmpty()) "" else "\n") { "${it.first}→${it.second}" }

    /** 导入文本解析：跳过空行和 # 说明行，只收 2~6 个汉字的词；错正词对收正词。 */
    fun parseImport(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { VoiceCorrections.parseLine(it)?.second ?: it }
            .filter { VoiceWords.eligible(it) }.distinct().take(MAX_CORRECTIONS).toList()

    /** 导入文本里的错词→正词对。 */
    fun parseImportPairs(text: String): List<Pair<String, String>> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { VoiceCorrections.parseLine(it) }
            .filter { (wrong, right) -> wrong.length in 1..VoiceWords.MAX_CHARS &&
                wrong.all { c -> c in '㐀'..'鿿' } && right.all { c -> c in '㐀'..'鿿' } }
            .distinctBy { it.first }.take(MAX_CORRECTIONS).toList()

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
