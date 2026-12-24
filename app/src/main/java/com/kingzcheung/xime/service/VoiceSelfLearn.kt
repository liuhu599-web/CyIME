package com.kingzcheung.xime.service

import android.content.Context
import com.kingzcheung.xime.speech.VoiceWords
import java.io.File
import kotlin.math.abs

/**
 * 自学习语音纠错（第八版用户定，第三十版四字门槛）：语音上屏后记下这段文字；用户随后在同一
 * 输入框、同一编辑位置、60 秒内删掉错字并选上正确词，才学。纠错对错词正词都至少
 * [MIN_CHARS] 字、学到的热词至少 [MIN_CHARS] 字，删选不等长也学（删 3 选 4、删 6 选 7/8：
 * 能成对学对，选上的四至六字词本身学热词）；不够靠删字处左右上下文扩张到四字以上
 * （优先向右、再向左补，如删「日志打给你」的「打」选「发」学「日志打给你→日志发给你」），
 * 扩不到不学，单字错词禁止无上下文全局替换。第三十二版碎片守卫：扩张的差异段与相邻
 * 上下文重复（如删「离职」选「模型」、右边正是「模型」，扩成「模型模型」）时对齐含糊，
 * 整轮不学对；热词只学用户整段选上的完整词，扩张拼出的整段（里的上下、坦输入法、
 * 剪贴板里这类截断碎片）只作纠错对的正边、不作热词。存量不足四字的对与词隔离：不应用、不作热词、
 * 不导出，词库编辑页提示数量并可一键删除。只在本机文件，不上传；无痕模式不学。
 * 打字候选学习（CandidateLearning 计数）不受四字门槛影响，不走这里。
 */
internal object VoiceSelfLearn {
    const val CORRECTIONS_FILE = "voice/corrections.txt"
    /** 错词→正词对（第十四版）：热词只是加分、不保证认对，用户亲手删掉的错词和选上的正词
     *  成对记下，下次语音结果上屏前直接替换，学了就一定生效。 */
    const val PAIRS_FILE = "voice/correction_pairs.txt"
    /** 第三十版触发窗口：语音上屏→开始删字、删字→选词各 60 秒内（旧 10 分钟太宽，
     *  语音后随手打字举例都可能误学）。连续删字每下刷新窗口。 */
    const val WINDOW_MS = 60_000L
    /** 四字门槛（第三十版用户拍板）：纠错对两边、学到的热词都至少这么多字。 */
    const val MIN_CHARS = 4
    /** 纠错对单边上限：扩张只补到四五字，整段删选最多八个字，太长不猜。 */
    const val MAX_PAIR_CHARS = 8
    /** 删字时左右各保存的上下文汉字数（扩张锚点）。 */
    private const val CONTEXT_CHARS = 4
    /** 光标位置容差：删字与选词光标差超过这个数算跳走，待学习失效。 */
    private const val CURSOR_TOLERANCE = 2
    private const val MAX_CORRECTIONS = 500

    /**
     * 纯功能字：扩张锚点不能只拿这类字拼碎片（如「的打→的发」），
     * 锚点上下文里至少要有一个实义字。给/你不在表里：「日志打给你」的
     * 右上下文「给你」加左「日志」是实义锚点，照常学。
     */
    private const val FUNCTION_CHARS = "的了是吗呢吧啊呀哦嗯么之和与及或把被让对从到为在也都还就而但"

    private fun isHan(c: Char) = c in '㐀'..'鿿'
    private fun hanzi(text: String) = text.filter(::isHan)

    /** 学到的热词资格：四字门槛 + 热词表上限（VoiceWords 只收 2~6 字，这里收紧下限）。 */
    fun learnedEligible(word: String): Boolean =
        word.length in MIN_CHARS..VoiceWords.MAX_CHARS && word.all(::isHan)

    /**
     * 一对纠错能不能用：两边都四字以上、全汉字、不同、错词不是纯功能字碎片。
     * 存量短对（问题→问天、的打→的发等）一律不过，隔离不应用。
     */
    internal fun safePair(pair: Pair<String, String>): Boolean =
        pair.first.length in MIN_CHARS..MAX_PAIR_CHARS &&
            pair.second.length in MIN_CHARS..MAX_PAIR_CHARS &&
            pair.first != pair.second &&
            pair.first.all(::isHan) && pair.second.all(::isHan) &&
            pair.first.any { it !in FUNCTION_CHARS }

    /**
     * 一批对里有效的：过 [safePair]，同错词只留第一条（文件里新的在前，第一条即最新），
     * 互逆对只留先出现的那条（最新一次明确纠错为准），不再成对静默消失。
     */
    internal fun safePairs(pairs: List<Pair<String, String>>): List<Pair<String, String>> {
        val kept = ArrayList<Pair<String, String>>()
        for (pair in pairs) {
            if (!safePair(pair)) continue
            if (kept.any { it.first == pair.first }) continue
            if (kept.any { it.first == pair.second && it.second == pair.first }) continue
            kept.add(pair)
        }
        return kept
    }

    /**
     * 写入新对后的完整列表（新的在前）：删同错词旧对、删旧反向对
     * （先学 A→B 再学 B→A 只剩后者），其余保留。
     */
    internal fun mergePair(existing: List<Pair<String, String>>,
        pair: Pair<String, String>): List<Pair<String, String>> =
        if (!safePair(pair)) safePairs(existing)
        else (listOf(pair) + existing.filter {
            it.first != pair.first && !(it.first == pair.second && it.second == pair.first)
        }).let { safePairs(it) }.take(MAX_CORRECTIONS)

    /** 删掉的对的正词热词联动：正词若无其他对支撑，一并从热词里去掉。 */
    internal fun pruneUnsupportedHotwords(words: List<String>,
        remainingPairs: List<Pair<String, String>>,
        removedPairs: List<Pair<String, String>>): List<String> {
        val supported = remainingPairs.map { it.second }.toSet()
        val orphaned = removedPairs.map { it.second }.filter { it !in supported }.toSet()
        return words.filter { it !in orphaned }
    }

    /** 存量隔离项：不足四字（或不合规）的对与词，不应用、不作热词、不导出。 */
    internal fun isolatedPairsOf(pairs: List<Pair<String, String>>): List<Pair<String, String>> =
        pairs.filter { !safePair(it) }
    internal fun isolatedWordsOf(words: List<String>): List<String> =
        words.filter { it.isNotBlank() && !learnedEligible(it) }

    /** 一批对做成替换器（方向就是错词→正词，只在语音原文上替换错词）。 */
    internal fun correctionsFor(pairs: List<Pair<String, String>>): VoiceCorrections =
        VoiceCorrections.parse(safePairs(pairs).joinToString("\n") { "${it.first}\t${it.second}" })

    @Volatile private var lastVoiceText: String = ""
    @Volatile private var lastVoiceAtMs: Long = 0L
    /** 一轮待学习删字：删掉的文字（原文顺序）、左右上下文、编辑框标识、起始光标、时间。 */
    @Volatile private var deletedText: String = ""
    @Volatile private var deletionLeftContext: String = ""
    @Volatile private var deletionRightContext: String = ""
    @Volatile private var deletionEditorKey: String = ""
    /** 第一一下删字前的光标位置（-1 不知道）；选词时光标应在此减删字数加已选段数附近。 */
    @Volatile private var deletionCursorStart: Int = -1
    @Volatile private var lastDeletionAtMs: Long = 0L
    /** 分段选上的正确文字先攒着，攒满与删掉错字等长才成对（第十八版）。 */
    @Volatile private var pendingCorrect: String = ""
    @Volatile private var pendingCorrectAtMs: Long = 0L

    private val hasPendingRound: Boolean get() = deletedText.isNotEmpty()

    /** 退格时要不要读上下文给自学习：语音刚上屏 60 秒内、或一轮删字还没超时。 */
    fun shouldCaptureDeletion(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs - lastVoiceAtMs in 0..WINDOW_MS ||
            (hasPendingRound && nowMs - lastDeletionAtMs in 0..WINDOW_MS)

    /** 有没有待学习的删字（选词时据此才读光标位置，平时不增加开销）。 */
    fun hasPendingDeletion(nowMs: Long = System.currentTimeMillis()): Boolean =
        hasPendingRound && nowMs - lastDeletionAtMs in 0..WINDOW_MS

    /** 待学习失效：发送、光标跳走、新语音上屏（recordVoiceCommit 内含）时调用。 */
    fun invalidatePending() {
        deletedText = ""; deletionLeftContext = ""; deletionRightContext = ""
        deletionEditorKey = ""; deletionCursorStart = -1; lastDeletionAtMs = 0L
        pendingCorrect = ""; pendingCorrectAtMs = 0L
    }

    fun recordVoiceCommit(text: String, nowMs: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        // 新语音上屏使上一轮待学习失效（还没选完的纠错作废，不跟新句串）。
        invalidatePending()
        // 同一会话分段定稿会多次记录：拼起来保留整句，别被最后一段（常是标点/短句）覆盖。
        lastVoiceText = if (nowMs - lastVoiceAtMs in 0..WINDOW_MS && lastVoiceText.isNotEmpty())
            (lastVoiceText + text).takeLast(500) else text
        lastVoiceAtMs = nowMs
    }

    /** 上下文里贴着删字处的连续汉字（标点/字母截断），最多 [CONTEXT_CHARS] 个。 */
    private fun leftHanzi(contextBefore: String): String =
        contextBefore.takeLastWhile(::isHan).takeLast(CONTEXT_CHARS)
    private fun rightHanzi(contextAfter: String): String =
        contextAfter.takeWhile(::isHan).take(CONTEXT_CHARS)

    /**
     * 用户删已上屏文字时调用（删拼音组合不算）。[deleted] 是这一下删掉的字，
     * [contextBefore]/[contextAfter] 是删前光标前后文字，[editorKey] 是输入框标识
     * （包名+字段），[cursorBefore] 是删前光标位置（不知道传 -1）。
     * 换了输入框、光标跳到别处删字：旧一轮作废，从这一下重新记，不拼碎片。
     */
    fun noteDeletion(deleted: String = "", contextBefore: String = "", contextAfter: String = "",
        editorKey: String = "", cursorBefore: Int = -1,
        nowMs: Long = System.currentTimeMillis()) {
        if (deleted.isEmpty()) return
        // 已选了一部分正确词又接着删：不是接着纠错（删的多半是刚选的段），旧轮作废重记。
        val continuing = hasPendingRound && pendingCorrect.isEmpty() &&
            nowMs - lastDeletionAtMs in 0..WINDOW_MS &&
            (deletionEditorKey.isEmpty() || editorKey.isEmpty() || deletionEditorKey == editorKey) &&
            cursorContinues(cursorBefore)
        if (!continuing) {
            // 新一轮：必须在语音上屏 60 秒内开始删，太晚的删字不算纠错这句语音。
            if (nowMs - lastVoiceAtMs !in 0..WINDOW_MS) { invalidatePending(); return }
            invalidatePending()
            deletionRightContext = rightHanzi(contextAfter)
            deletionEditorKey = editorKey
            deletionCursorStart = cursorBefore
        }
        // 退格从后往前删：新删的字在已删文字的前面；左上下文随删字往左更新，
        // 右上下文保留第一下删字时删字段右边的文字。
        deletedText = (deleted + deletedText).takeLast(50)
        deletionLeftContext = leftHanzi(contextBefore)
        if (deletionEditorKey.isEmpty()) deletionEditorKey = editorKey
        lastDeletionAtMs = nowMs
    }

    /** 这一下删字的光标是否接在上一轮删字处（容差内）；任一位置不知道时不拦。 */
    private fun cursorContinues(cursorBefore: Int): Boolean {
        if (cursorBefore < 0 || deletionCursorStart < 0) return true
        val expected = deletionCursorStart - deletedText.length + pendingCorrect.length
        return abs(cursorBefore - expected) <= CURSOR_TOLERANCE
    }

    /**
     * 删字与选词的绑定判断（纯函数）：同一输入框、光标在删字处容差内。
     * 标识或位置任一不知道时不靠它拦（靠时间窗与语音原文校验）。
     */
    internal fun bindingOk(savedEditorKey: String, editorKey: String,
        expectedCursor: Int, cursor: Int): Boolean =
        (savedEditorKey.isEmpty() || editorKey.isEmpty() || savedEditorKey == editorKey) &&
            (expectedCursor < 0 || cursor < 0 || abs(cursor - expectedCursor) <= CURSOR_TOLERANCE)

    /**
     * 限长读 ExtractedText 时的光标绝对位置：selectionStart 是相对返回文本的，
     * 必须加 startOffset；任一为负（读不到）返回 -1 表示不知道，不靠它拦。
     */
    internal fun absoluteCursor(startOffset: Int, selectionStart: Int): Int =
        if (startOffset < 0 || selectionStart < 0) -1 else startOffset + selectionStart

    /**
     * 选词学习要比对的光标：输入串显示在输入框里时，拼音组合串占着光标前
     * [compositionCaret] 个位置，删字处在组合串前面，要减掉；联想选词上屏后
     * 光标已前移所选词长度，调用方须在上屏前捕获。算出负数说明对不上，返回 -1 不拦。
     */
    internal fun learnCursor(rawCursor: Int, compositionCaret: Int): Int =
        if (rawCursor < 0 || compositionCaret < 0 || rawCursor < compositionCaret) -1
        else rawCursor - compositionCaret

    /**
     * 推断错词→正词对（不扩张）：删掉的汉字与选上的正词都四字以上（不等长也行，
     * 如删 6 选 7）、不同、且删掉的确实在语音原文里，才成对。
     * 方向永远是删掉的错词→选上的正词。有一边不足四字走 [expandedPairFor]
     * 靠上下文扩张，这里直接不学。
     */
    fun pairFor(deleted: String, correct: String, voiceText: String): Pair<String, String>? {
        val wrong = hanzi(deleted)
        if (wrong.isEmpty() || correct.isEmpty() || !correct.all(::isHan)) return null
        if (wrong !in voiceText) return null
        return (wrong to correct).takeIf { safePair(it) }
    }

    /**
     * 不足四字的纠错靠左右上下文扩张（纯函数）：优先向右取上下文、再向左补，
     * 两边都扩到四字以上才学，扩不到返回 null。例：删「日志打给你」的「打」选「发」，
     * 左「日志」右「给你」→「日志打给你→日志发给你」；删 3 选 4 不等长同样靠锚点
     * 扩成四字以上的对。锚点上下文不能全是功能字（的/了/是…），至少含一个实义字；
     * 扩张后的错词必须能在语音原文里找到（上下文对不上原文就不猜）。
     * 碎片守卫（第三十二版，保守）：差异段（删掉的/选上的，两字以上）与紧挨着的
     * 上下文重复时，扩张上下文与差异段对不齐——如删「离职」选「模型」、右上下文正是
     * 「模型」，扩出来是相邻重复的「模型模型」，哪一段是纠正的说不清，整轮不学对
     * （换锚点拼出的也多半是碎片，不逐档凑）。扩张正边恰好是两字以上单元的相邻
     * 重复（模型模型）同样不学。用户整段删选四字以上走 [pairFor] 不受此限。
     */
    fun expandedPairFor(deleted: String, correct: String, leftContext: String,
        rightContext: String, voiceText: String): Pair<String, String>? {
        val wrong = hanzi(deleted)
        if (wrong.isEmpty() || correct.isEmpty() || !correct.all(::isHan)) return null
        if (wrong.length >= MIN_CHARS && correct.length >= MIN_CHARS)
            return pairFor(deleted, correct, voiceText)
        if (wrong !in voiceText) return null
        val left = leftHanzi(leftContext)
        val right = rightHanzi(rightContext)
        // 差异段与相邻上下文重复：扩张对齐含糊（模型模型式相邻重复），保守整轮不学。
        if (listOf(wrong, correct).any { segment ->
                segment.length >= 2 && (right.startsWith(segment) || left.endsWith(segment))
            }) return null
        val need = maxOf(MIN_CHARS - wrong.length, MIN_CHARS - correct.length)
        // 向右优先：右上下文先取（至少取两字作锚点、取满需求为止），不够再向左补
        // （同样至少两字）；逐档回退试，取第一个锚点合格且能在原文找到的。
        val rightPreferred = minOf(right.length, maxOf(need, 2))
        for (rightTake in rightPreferred downTo 0) {
            val leftNeed = need - rightTake
            val leftPreferred = minOf(left.length, maxOf(leftNeed, if (rightTake in 1 until need) 2 else 0))
            for (leftTake in leftPreferred downTo maxOf(leftNeed, 0)) {
                if (wrong.length + rightTake + leftTake < MIN_CHARS ||
                    correct.length + rightTake + leftTake < MIN_CHARS) continue
                val anchor = left.takeLast(leftTake) + right.take(rightTake)
                if (anchor.isEmpty() || anchor.all { it in FUNCTION_CHARS }) continue
                val expandedWrong = left.takeLast(leftTake) + wrong + right.take(rightTake)
                val expandedRight = left.takeLast(leftTake) + correct + right.take(rightTake)
                if (expandedWrong !in voiceText) continue
                // 扩张正边是相邻重复（模型模型）而错边不是：碎片，不学这一档。
                if (isExactDouble(expandedRight) && !isExactDouble(expandedWrong)) continue
                // 锚点取得多时正词可能超八个字上限：换少取一点的锚点再试，不整轮放弃。
                val pair = expandedWrong to expandedRight
                if (safePair(pair)) return pair
            }
        }
        return null
    }

    /** 两字以上单元的相邻重复（模型模型、真的真的）；单字叠字（妈妈）不算。 */
    internal fun isExactDouble(text: String): Boolean =
        text.length >= 4 && text.length % 2 == 0 &&
            text.substring(0, text.length / 2) == text.substring(text.length / 2)

    /**
     * 这一轮学哪些热词（第三十二版）：只学用户整段选上的完整词 [accumulated]
     * （分段选攒成的整段也算），四至六字才入。扩张拼出的纠错对正边
     * （[pair] 的第二边，如里的上下、坦输入法、上品分句、剪贴板里）是截断碎片，
     * 只作替换对的正边、绝不作热词——热词会拿碎片去加分识别，越学越偏。
     * 用户整段选上天坦输入法、长按触发这类完整词照常学。
     */
    internal fun hotwordsFor(accumulated: String, pair: Pair<String, String>?): List<String> =
        listOf(accumulated).filter { learnedEligible(it) }

    /** 纯判断：这次选的词算不算语音纠错热词。四字门槛、必须先删过字、60 秒窗内。 */
    fun shouldLearn(word: String, voiceText: String, voiceAtMs: Long, nowMs: Long,
        deletedAfterVoice: Boolean = false): Boolean =
        learnedEligible(word) && voiceText.isNotEmpty() && deletedAfterVoice &&
            nowMs - voiceAtMs in 0..WINDOW_MS

    /**
     * 用户选词上屏时调用（[cursorBefore] 是选词前光标位置；联想选词先上屏的，
     * 调用方在上屏前捕获这个位置再传进来，上屏后光标已前移所选词长度，
     * 拿上屏后的位置比对会把四字选词误判成光标跳走）。
     * 绑定校验不过（换框/光标跳走/超时）待学习失效不学。攒的分段还没到删字
     * 长度就等下一段；攒满或超过（删 3 选 4、删 6 选 7/8 不等长）这一轮完成：
     * 能成对学对，选上的四至六字词本身学热词。学到返回正词，没学返回 null。
     */
    fun learnFromCandidate(context: Context, word: String, editorKey: String = "",
        cursorBefore: Int = -1, nowMs: Long = System.currentTimeMillis()): String? {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return null
        if (!hasPendingRound) return null
        if (nowMs - lastDeletionAtMs !in 0..WINDOW_MS) { invalidatePending(); return null }
        val expectedCursor = if (deletionCursorStart < 0) -1
            else deletionCursorStart - deletedText.length + pendingCorrect.length
        if (!bindingOk(deletionEditorKey, editorKey, expectedCursor, cursorBefore)) {
            invalidatePending(); return null
        }
        // 选词上限按纠错对单边上限（八个字），不按热词上限（六个字）：
        // 七、八个字的正词成不了热词，但纠错对要能学。
        if (word.isEmpty() || word.length > MAX_PAIR_CHARS || !word.all(::isHan)) return null
        val deletedHanzi = hanzi(deletedText)
        if (deletedHanzi.isEmpty()) { invalidatePending(); return null }
        if (pendingCorrect.isEmpty() || nowMs - pendingCorrectAtMs !in 0..WINDOW_MS) pendingCorrect = ""
        pendingCorrect += word; pendingCorrectAtMs = nowMs
        val accumulated = pendingCorrect
        if (accumulated.length < deletedHanzi.length) {
            // 还没攒满等下一段；分段本身不足四字不先作热词学（四字门槛）。
            com.kingzcheung.xime.util.FileLogger.i("VoiceSelfLearn",
                "accumulating correct=${accumulated.length}/${deletedHanzi.length}")
            return word
        }
        // 攒满等长、或选得比删的多（删 3 选 4、删 6 选 7/8）：这一轮纠错完成。
        // 成对（或扩张成对）就学对；热词只学整段选上的完整词本身（删 3 选 4 的四字正词），
        // 扩张拼出的整段是碎片、不作热词（第三十二版，见 hotwordsFor）。
        val pair = expandedPairFor(deletedText, accumulated, deletionLeftContext,
            deletionRightContext, lastVoiceText)
        val target = pair?.second ?: accumulated
        val hotwords = hotwordsFor(accumulated, pair).filter {
            shouldLearn(it, lastVoiceText, lastDeletionAtMs, nowMs, deletedAfterVoice = true)
        }
        val learned = runCatching {
            if (pair != null) writePair(context, pair)
            hotwords.forEach { writeCorrections(context, it) }
            pair != null || hotwords.isNotEmpty()
        }.getOrDefault(false)
        invalidatePending()
        if (learned) com.kingzcheung.xime.util.FileLogger.i("VoiceSelfLearn",
            "learned word len=${target.length} pair=${pair != null} " +
                "words=${corrections(context).size} pairs=${pairs(context).size}")
        return if (learned) target else null
    }

    private fun writeLines(file: File, lines: List<String>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(lines.joinToString("\n", postfix = if (lines.isEmpty()) "" else "\n"),
            Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
    }

    private fun rawWords(context: Context): List<String> = runCatching {
        File(context.filesDir, CORRECTIONS_FILE).takeIf { it.isFile }
            ?.readLines(Charsets.UTF_8)?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    }.getOrDefault(emptyList())

    private fun rawPairs(context: Context): List<Pair<String, String>> = runCatching {
        File(context.filesDir, PAIRS_FILE).takeIf { it.isFile }
            ?.readLines(Charsets.UTF_8)?.mapNotNull { VoiceCorrections.parseLine(it) }.orEmpty()
    }.getOrDefault(emptyList())

    private fun writeCorrections(context: Context, target: String) {
        if (!learnedEligible(target)) return
        val existing = rawWords(context)
        writeLines(File(context.filesDir, CORRECTIONS_FILE),
            (listOf(target) + existing.filter { it != target }).take(MAX_CORRECTIONS))
    }

    fun importPair(context: Context, pair: Pair<String, String>) = writePair(context, pair)

    private fun writePair(context: Context, pair: Pair<String, String>) {
        if (!safePair(pair)) return
        val before = rawPairs(context)
        val updated = mergePair(before, pair)
        // 隔离的存量短对原样保留在文件里（等用户一键删除），不因学新对被悄悄清掉；
        // 被新对顶掉的同错词/反向旧对不在保留之列。
        val keptIsolated = isolatedPairsOf(before).filter {
            it.first != pair.first && !(it.first == pair.second && it.second == pair.first)
        }
        writeLines(File(context.filesDir, PAIRS_FILE),
            (updated + keptIsolated).map { "${it.first}\t${it.second}" })
        pairsCache = null
        // 联动：被顶掉的旧对正词若无其他对支撑，从热词里去掉
        // （如反向学习后旧正词已是错词，不能再作热词加分）。
        val removed = before.filter { it !in updated && it !in keptIsolated }
        if (removed.isNotEmpty()) {
            val words = rawWords(context)
            val pruned = pruneUnsupportedHotwords(words, updated, removed)
            if (pruned.size != words.size)
                writeLines(File(context.filesDir, CORRECTIONS_FILE), pruned)
        }
    }

    /** 有效纠错对（四字以上）：应用、导出、编辑页列表都只认这批。 */
    fun pairs(context: Context): List<Pair<String, String>> = safePairs(rawPairs(context))

    /** 有效学到的词（四字以上热词）。 */
    fun corrections(context: Context): List<String> =
        rawWords(context).filter { learnedEligible(it) }.distinct()

    /** 隔离项数量（不符合四字以上规则的存量对+词，去重后条数）：不应用不导出，
     *  编辑页置顶提示；与 [deleteIsolated] 返回的删除条数同口径，朗读不打架。 */
    fun isolatedCount(context: Context): Int =
        isolatedPairsOf(rawPairs(context)).distinct().size +
            isolatedWordsOf(rawWords(context)).distinct().size

    /**
     * 一键删除隔离项，返回删掉的条数（与 [isolatedCount] 同口径）。
     * 只删隔离项本身：四字以上热词哪怕曾是某条隔离对的正词，也是独立保留的词，
     * 不联动删除（用户没说要删它，删隔离不许顺手带走）。不自动翻转任何对。
     */
    fun deleteIsolated(context: Context): Int {
        val rawP = rawPairs(context); val rawW = rawWords(context)
        val validPairs = safePairs(rawP)
        val removedPairs = isolatedPairsOf(rawP)
        val keptWords = rawW.filter { learnedEligible(it) }.distinct()
        val removed = removedPairs.distinct().size + isolatedWordsOf(rawW).distinct().size
        writeLines(File(context.filesDir, PAIRS_FILE),
            validPairs.map { "${it.first}\t${it.second}" })
        writeLines(File(context.filesDir, CORRECTIONS_FILE), keptWords)
        pairsCache = null
        return removed
    }

    @Volatile private var pairsCache: Pair<String, VoiceCorrections>? = null

    /** 已学的错词→正词替换器（按文件大小+修改时间缓存，学了新词立刻失效）。
     *  只含四字以上有效对，存量短对隔离不应用。 */
    fun learnedCorrections(context: Context): VoiceCorrections {
        val file = File(context.filesDir, PAIRS_FILE)
        val key = "${file.length()}:${file.lastModified()}"
        pairsCache?.let { if (it.first == key) return it.second }
        return correctionsFor(rawPairs(context)).also { pairsCache = key to it }
    }

    /**
     * 导出文本：一行一个词，错词→正词对一行「错词→正词」，# 开头是说明。
     * 只导出有效四字以上对和词，隔离短项不导出（导给别人也不会被应用，免得误导）。
     */
    fun exportText(words: List<String>, pairs: List<Pair<String, String>> = emptyList()): String {
        val validWords = words.filter { learnedEligible(it) }.distinct()
        val validPairs = safePairs(pairs)
        return "# 离线输入法自学习词库，一行一个词；带箭头的是错词到正词\n" +
            validWords.joinToString("\n", postfix = if (validWords.isEmpty()) "" else "\n") +
            validPairs.joinToString("\n", postfix = if (validPairs.isEmpty()) "" else "\n") {
                "${it.first}→${it.second}" }
    }

    /** 导入文本解析：跳过空行和 # 说明行，只收四字以上汉字的词；错正词对收正词（同样四字以上）。 */
    fun parseImport(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { VoiceCorrections.parseLine(it)?.second ?: it }
            .filter { learnedEligible(it) }.distinct().take(MAX_CORRECTIONS).toList()

    /** 导入文本里的错词→正词对：不足四字一律过滤不导入；互逆对留先出现的一条。 */
    fun parseImportPairs(text: String): List<Pair<String, String>> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { VoiceCorrections.parseLine(it) }.toList()
            .let { safePairs(it) }.take(MAX_CORRECTIONS)

    /** 导入合并：新词在前（只收四字以上），写回词库。返回实际导入词数。 */
    fun importWords(context: Context, words: List<String>): Int {
        val valid = words.filter { learnedEligible(it) }.distinct()
        if (valid.isEmpty()) return 0
        val merged = (valid + rawWords(context).filter { it !in valid }).take(MAX_CORRECTIONS)
        writeLines(File(context.filesDir, CORRECTIONS_FILE), merged)
        return valid.size
    }

    /** 删除全部自学习词库（词、错正对，含隔离项；第二十一版用户定，可删后新建重新学）。 */
    fun clearAll(context: Context) {
        runCatching { File(context.filesDir, CORRECTIONS_FILE).delete() }
        runCatching { File(context.filesDir, PAIRS_FILE).delete() }
        pairsCache = null
        lastVoiceText = ""; invalidatePending()
    }

    /**
     * 导入替换：清空旧词库后只写入导入的词与对（干净词库导入不再被旧污染合并回来）。
     * [preserveIsolated] 给编辑页保存用：隔离项不在编辑列表里，保存时原样留着，
     * 等用户一键删除，不悄悄清掉；导入替换默认连隔离项一起清。
     */
    fun replaceAll(context: Context, words: List<String>, pairs: List<Pair<String, String>>,
        preserveIsolated: Boolean = false) {
        val keptWords = if (preserveIsolated) isolatedWordsOf(rawWords(context)) else emptyList()
        val keptPairs = if (preserveIsolated) isolatedPairsOf(rawPairs(context)) else emptyList()
        clearAll(context)
        val validWords = words.filter { learnedEligible(it) }.distinct()
        if (validWords.isNotEmpty() || keptWords.isNotEmpty())
            writeLines(File(context.filesDir, CORRECTIONS_FILE),
                (validWords + keptWords.filter { it !in validWords }).take(MAX_CORRECTIONS))
        val validPairs = safePairs(pairs)
        if (validPairs.isNotEmpty() || keptPairs.isNotEmpty())
            writeLines(File(context.filesDir, PAIRS_FILE),
                (validPairs + keptPairs).map { "${it.first}\t${it.second}" })
        pairsCache = null
    }
}
