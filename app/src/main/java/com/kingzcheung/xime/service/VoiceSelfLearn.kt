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
    /**
     * 高频常用单字（第二十一版防污染）：这类字做错词全局替换极危险——
     * 学到「是→自」后每次说「是」都被换成「自」。单字对错词在表里一律不学、
     * 不导入、已学到的也不再应用；「制→字」「闻→纹」这类少见错字照常生效。
     */
    private const val COMMON_SINGLE = "是自的了和在有我你他她它这那不也就都还很把被让给对从到为与及或但如果因为所以可以没有一个上中下里后前时年人大小多少好来去说看听想知道吗呢吧啊呀哦嗯么什怎哪谁几多很更最太真假新旧长短高低快慢早晚今明昨天日月年"
    internal fun safePair(pair: Pair<String, String>): Boolean =
        pair.first != pair.second &&
            !(pair.first.length == 1 && pair.first[0] in COMMON_SINGLE) &&
            !(pair.second.length == 1 && pair.second[0] in COMMON_SINGLE && pair.first.length == 1 &&
                pair.first[0] in COMMON_SINGLE)
    /** 互逆对（是→自 与 自→是 同时存在）是污染回路，两条都丢。 */
    internal fun safePairs(pairs: List<Pair<String, String>>): List<Pair<String, String>> {
        val set = pairs.toSet()
        return pairs.filter { safePair(it) && (it.second to it.first) !in set }
    }

    @Volatile private var lastVoiceText: String = ""
    @Volatile private var lastVoiceAtMs: Long = 0L
    /** 语音上屏后用户删过已上屏文字：改错字的明确信号（第十三版）。 */
    @Volatile private var deletedAfterVoice: Boolean = false
    /** 逐字选的单字先攒着，攒满 2 字拼成词学（改错字常逐字选，单字以前全被筛掉）。 */
    @Volatile private var pendingSingle: String = ""
    @Volatile private var pendingSingleAtMs: Long = 0L
    /** 第十八版：分段选上的正确文字先攒着，攒满与删掉错字等长才成对。
     *  以前选第一个词就清掉删字记录：删「天坛毒品」选「天坦」+「读屏」，
     *  第一段长度对不上不成对、记录又被清，第二段更成不了对，只剩热词加分不保证认对。 */
    @Volatile private var pendingCorrect: String = ""
    @Volatile private var pendingCorrectAtMs: Long = 0L
    /** 语音上屏后用户逐字删掉的文字（按原文顺序拼回），用来推断错词。 */
    @Volatile private var deletedText: String = ""
    /** 删掉文字前面的一个字（第十九版）：只删「坛毒品」保留「天」时，成对要补回天，
     *  导出才是「天坛毒品→天坦读屏」，不丢天。 */
    @Volatile private var deletionContext: String = ""

    fun recordVoiceCommit(text: String, nowMs: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        // 同一会话分段定稿会多次记录：拼起来保留整句，别被最后一段（常是标点/短句）覆盖。
        lastVoiceText = if (nowMs - lastVoiceAtMs in 0..WINDOW_MS && lastVoiceText.isNotEmpty())
            (lastVoiceText + text).takeLast(500) else text
        lastVoiceAtMs = nowMs
        deletedAfterVoice = false
        pendingSingle = ""
        pendingCorrect = ""
        deletedText = ""
        deletionContext = ""
    }

    /** 用户删已上屏文字时调用（删拼音组合不算）；[deleted] 是这一下删掉的字。 */
    fun noteDeletion(deleted: String = "", contextBefore: String = "", nowMs: Long = System.currentTimeMillis()) {
        if (nowMs - lastVoiceAtMs in 0..WINDOW_MS) {
            // 已选了一部分正确词又接着删：新一轮纠错，攒的正确词作废重来。
            if (pendingCorrect.isNotEmpty()) pendingCorrect = ""
            deletedAfterVoice = true
            // 退格从后往前删：新删的字在已删文字的前面。
            if (deleted.isNotEmpty()) deletedText = (deleted + deletedText).takeLast(50)
            if (contextBefore.isNotEmpty()) deletionContext = contextBefore.takeLast(1)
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
        if (!safePair(wrong to correct)) return null
        return wrong to correct
    }

    /** 纯判断：这次选的词算不算语音纠错。词已在语音原文里、太长太短、超窗口都不学。 */
    fun shouldLearn(word: String, voiceText: String, voiceAtMs: Long, nowMs: Long,
        deletedAfterVoice: Boolean = false): Boolean =
        VoiceWords.eligible(word) && voiceText.isNotEmpty() &&
            // 第十六版质量优先：必须先删过语音上屏的文字才算纠错。
            // 以前语音后 10 分钟内随手打的任何词都学成高分热词，词表被日常词污染，
            // 几个模型共用热词一起变差。没删字打的词一律不学。
            deletedAfterVoice &&
            nowMs - voiceAtMs in 0..WINDOW_MS

    /**
     * 用户选词上屏时调用；算纠错就写入词库并立刻进语音热词表，删掉的错词与正词等长时
     * 还成对记下供下次直接替换。返回实际学到的词，没学返回 null（只记日志，不朗读）。
     */
    fun learnFromCandidate(context: Context, word: String, nowMs: Long = System.currentTimeMillis()): String? {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return null
        if (!deletedAfterVoice || nowMs - lastVoiceAtMs !in 0..WINDOW_MS) return null
        if (word.isEmpty() || word.length > VoiceWords.MAX_CHARS ||
            !word.all { it in '㐀'..'鿿' }) return null
        val deletedHanzi = deletedText.filter { it in '㐀'..'鿿' }
        // 分段选词攒正确文字：删 4 字选「天坦」再选「读屏」，攒满 4 字与错词成对。
        if (pendingCorrect.isEmpty() || nowMs - pendingCorrectAtMs !in 0..60_000) pendingCorrect = ""
        pendingCorrect += word; pendingCorrectAtMs = nowMs
        val accumulated = pendingCorrect
        if (deletedHanzi.isNotEmpty() && accumulated.length < deletedHanzi.length) {
            // 还没攒满：这一段先作热词学，删字记录保留等下一段。
            if (VoiceWords.eligible(word)) runCatching { writeCorrections(context, word) }
            com.kingzcheung.xime.util.FileLogger.i("VoiceSelfLearn",
                "accumulating correct=${accumulated.length}/${deletedHanzi.length}")
            return word
        }
        val pair = pairFor(deletedText, accumulated, lastVoiceText)
            ?: pairFor(deletedText, word, lastVoiceText)
        // 补回保留的前字：删「坛毒品」选「坦读屏」、前面留着「天」，
        // 成对扩成「天坛毒品→天坦读屏」（第十九版，导出丢天根因）。
        val expandedPair = pair?.let { (wrong, right) ->
            val ctx = deletionContext
            if (ctx.length == 1 && ctx[0] in '㐀'..'鿿' && (ctx + wrong) in lastVoiceText &&
                wrong.length < VoiceWords.MAX_CHARS) (ctx + wrong) to (ctx + right) else pair
        }
        val target = if (expandedPair != null) expandedPair.second else word
        if (expandedPair == null && !shouldLearn(target, lastVoiceText, lastVoiceAtMs, nowMs, deletedAfterVoice))
            return null
        val learned = runCatching {
            if (expandedPair != null) writePair(context, expandedPair)
            if (VoiceWords.eligible(target)) writeCorrections(context, target)
            true
        }.getOrDefault(false)
        if (learned) {
            com.kingzcheung.xime.util.FileLogger.i("VoiceSelfLearn",
                "learned word len=${target.length} pair=${expandedPair != null} " +
                    "words=${corrections(context).size} pairs=${pairs(context).size}")
            deletedText = ""; pendingCorrect = ""; pendingSingle = ""; deletionContext = ""
        }
        return if (learned) target else null
    }

    private fun writeCorrections(context: Context, target: String) {
        val file = File(context.filesDir, CORRECTIONS_FILE)
        file.parentFile?.mkdirs()
        val existing = if (file.isFile) file.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
        val updated = (listOf(target) + existing.filter { it != target }).take(MAX_CORRECTIONS)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(updated.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
    }

    fun importPair(context: Context, pair: Pair<String, String>) = writePair(context, pair)

    private fun writePair(context: Context, pair: Pair<String, String>) {
        if (!safePair(pair)) return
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
            ?.readLines(Charsets.UTF_8)?.mapNotNull { VoiceCorrections.parseLine(it) }
            ?.let { safePairs(it) }.orEmpty()
    }.getOrDefault(emptyList())

    @Volatile private var pairsCache: Pair<String, VoiceCorrections>? = null

    /** 已学的错词→正词替换器（按文件大小+修改时间缓存，学了新词立刻失效）。 */
    fun learnedCorrections(context: Context): VoiceCorrections {
        val file = File(context.filesDir, PAIRS_FILE)
        val key = "${file.length()}:${file.lastModified()}"
        pairsCache?.let { if (it.first == key) return it.second }
        // 第十八版单字对生效（制→字），第二十一版加防污染：高频常用单字错词
        // （是→自）与互逆对一律不应用，旧词库里已有也立刻失效。
        val safe = safePairs(pairs(context)).joinToString("\n") { "${it.first}\t${it.second}" }
        return VoiceCorrections.parse(safe).also { pairsCache = key to it }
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
            .distinctBy { it.first }.toList().let { safePairs(it) }.take(MAX_CORRECTIONS).toList()

    /** 导入合并：新词在前，写回词库并置顶语音热词。返回导入词数。 */
    fun importWords(context: Context, words: List<String>): Int {
        if (words.isEmpty()) return 0
        val merged = (words + corrections(context).filter { it !in words }).take(MAX_CORRECTIONS)
        val file = File(context.filesDir, CORRECTIONS_FILE)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(merged.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        return words.size
    }

    /** 删除全部自学习词库（词、错正对；第二十一版用户定，可删后新建重新学）。 */
    fun clearAll(context: Context) {
        runCatching { File(context.filesDir, CORRECTIONS_FILE).delete() }
        runCatching { File(context.filesDir, PAIRS_FILE).delete() }
        pairsCache = null
        lastVoiceText = ""; deletedText = ""; pendingCorrect = ""; pendingSingle = ""
    }

    /** 导入替换：清空旧词库后只写入导入的词与对（干净词库导入不再被旧污染合并回来）。 */
    fun replaceAll(context: Context, words: List<String>, pairs: List<Pair<String, String>>) {
        clearAll(context)
        if (words.isNotEmpty()) importWords(context, words)
        safePairs(pairs).forEach { writePair(context, it) }
    }

    fun corrections(context: Context): List<String> = runCatching {
        File(context.filesDir, CORRECTIONS_FILE).takeIf { it.isFile }
            ?.readLines(Charsets.UTF_8)?.filter { VoiceWords.eligible(it) }.orEmpty()
    }.getOrDefault(emptyList())
}
