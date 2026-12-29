package com.kingzcheung.xime.service

import android.content.Context
import java.io.File

/**
 * 键盘候选学习（第十九版用户定）：经常打的字词排候选最前面，首字母简拼也算，
 * 不用每次打全拼音。上屏才计次，2 次起置顶，1 次只小幅提前防误选锁死。
 * 次数存本机文件，含单字，随自学习词库导出导入。语音上屏不计（防污染）。
 */
internal object CandidateLearning {
    /** 完整拼音音节表（复用双拼方案的音节清单）：打满音节后不再认前缀常选。 */
    private val COMPLETE_SYLLABLES: Set<String> by lazy {
        com.kingzcheung.xime.settings.DoublePinyinScheme.SYLLABLES.toSet()
    }
    const val FILE = "voice/candidate_counts.txt"
    private const val MAX_ENTRIES = 2000
    @Volatile private var cache: Pair<String, Map<Pair<String, String>, Int>>? = null

    fun counts(context: Context): Map<Pair<String, String>, Int> {
        val file = File(context.filesDir, FILE)
        val key = "${file.length()}:${file.lastModified()}"
        cache?.let { if (it.first == key) return it.second }
        val map = LinkedHashMap<Pair<String, String>, Int>()
        if (file.isFile) runCatching {
            file.readLines(Charsets.UTF_8).forEach { line ->
                val p = line.split('\t')
                if (p.size == 3) p[2].toIntOrNull()?.let { map[p[0] to p[1]] = it }
            }
        }
        return map.also { cache = key to it }
    }

    /**
     * 上屏计次（第33版编码归一化）：多字词全拼与首字母简拼互通——打 meiyou 选「没有」
     * 同时记 my，打 my 选「没有」同时记 meiyou；单字记全拼+首字母。
     * 简拼推导靠读音表切分实际编码（多音字按实际打的读音走，行打 xing 记 x 不记 h）；
     * 切不齐（混拼缩略）只记实际编码，不猜。
     */
    fun record(context: Context, code: String, word: String) {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return
        val c = code.lowercase().filter { it in 'a'..'z' }
        if (c.isEmpty() || word.isEmpty() || word.length > 6 ||
            !word.all { it in '㐀'..'鿿' }) return
        val readings = runCatching {
            val table = com.kingzcheung.xime.handwriting.HanziPinyin.readTable(context)
            word.map { ch -> syllables(table.lookup(ch.code)) }
        }.getOrNull()
        // 长句/分段选词：编码是整串拼音、选的只是其中一段时，按逐字读音在编码里对齐出这一段
        // 的子编码再记（第33版）；对不齐宁可不记，绝不把整串编码记给单个词。
        val effective = alignSubCode(c, word, readings) ?: return
        val keys = deriveCodes(effective, word, readings)
        val map = LinkedHashMap(counts(context))
        keys.forEach { k -> map[k to word] = (map[k to word] ?: 0) + 1 }
        write(context, map)
        com.kingzcheung.xime.util.FileLogger.diagnostic("CandidateLearning",
            "record codeLen=${effective.length} wordLen=${word.length} keys=${keys.size} count=${map[effective to word]}")
    }

    /** 读音表条目（xing2/hang2）拆成无声调音节表。 */
    internal fun syllables(reading: String?): List<String> =
        reading?.split('/')?.map { it.filter { ch -> ch in 'a'..'z' } }
            ?.filter { it.isNotEmpty() }?.distinct().orEmpty()

    /**
     * 由实际编码推出要记的全部编码：实际编码必记；多字词再补另一形态（全拼↔简拼），
     * 单字补首字母。[readings] 为逐字常用读音（无声调），拿不到时只记实际编码与单字首字母。
     */
    internal fun deriveCodes(code: String, word: String, readings: List<List<String>>?): Set<String> {
        val keys = mutableSetOf(code)
        if (word.length == 1) {
            keys.add(code.take(1))
            // 单字打简拼选的也补全拼：首字母对得上的读音（行打 x 补 xing、打 h 补 hang），
            // 这样下次打全拼也排前面；多音字只补实际对上的那个读音，不霸榜。
            readings?.firstOrNull()?.firstOrNull { it.startsWith(code) }?.let { keys.add(it) }
            return keys
        }
        if (readings == null || readings.size != word.length || readings.any { it.isEmpty() }) return keys
        if (code.length == word.length) {
            // 打的是简拼：逐字挑首字母对得上的读音拼全拼（行打 h 拼 hang、打 x 拼 xing）。
            val full = readings.mapIndexed { i, options ->
                options.firstOrNull { it.startsWith(code[i]) } ?: options.first()
            }.joinToString("")
            if (full.length > code.length) keys.add(full)
            return keys
        }
        // 打的是全拼（或混拼）：把编码按逐字读音切分，切齐才推简拼，多音字以实际切中的读音为准。
        val initials = StringBuilder()
        fun segment(charIndex: Int, pos: Int): Boolean {
            if (charIndex == word.length) return pos == code.length
            for (syllable in readings[charIndex]) {
                if (code.startsWith(syllable, pos)) {
                    initials.append(syllable[0])
                    if (segment(charIndex + 1, pos + syllable.length)) return true
                    initials.deleteCharAt(initials.length - 1)
                }
            }
            return false
        }
        if (segment(0, 0) && initials.length == word.length) keys.add(initials.toString())
        return keys
    }

    /**
     * 编码与词对齐：编码长度与词的全拼/简拼相称时原样返回；编码明显更长（整串拼音里选一段）
     * 时逐字读音在编码中顺序定位，拼出这一段的子编码；定位不到返回 null（不记）。
     * 无读音表时编码过长也返回 null，避免整串记给单词。
     */
    internal fun alignSubCode(code: String, word: String, readings: List<List<String>>?): String? {
        if (word.length == 1) return code
        if (readings == null || readings.size != word.length || readings.any { it.isEmpty() }) {
            return if (code.length <= word.length * 6) code else null
        }
        val fullLengths = readings.map { options -> options.maxOf { it.length } }
        if (code.length <= fullLengths.sum() || code.length == word.length) return code
        // 在整串编码里顺序找每字的一个读音（多音字以实际出现的那段为准）。
        var pos = 0
        val sub = StringBuilder()
        for (options in readings) {
            var found: String? = null
            var foundAt = Int.MAX_VALUE
            for (syllable in options) {
                val at = code.indexOf(syllable, pos)
                if (at >= 0 && at < foundAt) { foundAt = at; found = syllable }
            }
            val syllable = found ?: return null
            sub.append(syllable)
            pos = foundAt + syllable.length
        }
        return sub.toString()
    }

    /** 简拼编码（多字词码长=字数）：歧义大，强制第一的门槛比全拼高。 */
    internal fun isInitialsCode(code: String, word: String): Boolean =
        word.length > 1 && code.length == word.length

    /**
     * 能否强制第一：精确全拼 2 次起；简拼至少 3 次，或比同编码第二名多 2 次，
     * 否则只提前不置顶（防 my 这类简拼被一个词长期霸占）。
     */
    internal fun canForceTop(count: Int, code: String, word: String, secondCount: Int): Boolean {
        if (count < 2) return false
        if (!isInitialsCode(code, word)) return true
        return count >= 3 || count - secondCount >= 2
    }

    /** 删除负反馈（第33版）：整段删掉刚上屏的词，该词全部编码次数各减 1，最低 0，减到 0 删行。 */
    fun decrement(context: Context, word: String) {
        if (word.isEmpty()) return
        val map = LinkedHashMap(counts(context))
        var changed = false
        for (key in map.keys.filter { it.second == word }) {
            val next = (map[key] ?: 0) - 1
            if (next <= 0) map.remove(key) else map[key] = next
            changed = true
        }
        if (changed) write(context, map)
    }

    /**
     * 联想上屏计次（第二十版用户定）：联想词没有拼音码，用读音表拼出全拼码再计次，
     * 之后打拼音、打首字母都能排前；联想列表本身也按总次数重排（见 [reorderAssociation]）。
     */
    fun recordAssociation(context: Context, word: String) {
        if (word.isEmpty() || word.length > 6 || !word.all { it in '㐀'..'鿿' }) return
        // 第33版多音字记常用读音：逐字至多 2 个读音、组合至多 4 个编码（行记 xing 与 hang，
        // 之后打 xing/x/hang/h 都排前）；限量防一个字霸占一堆编码。record 内再补简拼。
        val codes = runCatching {
            val table = com.kingzcheung.xime.handwriting.HanziPinyin.readTable(context)
            val perChar = word.map { syllables(table.lookup(it.code)).take(2) }
            if (perChar.any { it.isEmpty() }) emptyList()
            else perChar.fold(listOf("")) { acc, options ->
                acc.flatMap { prefix -> options.map { prefix + it } }
            }.distinct().take(4)
        }.getOrNull().orEmpty()
        if (codes.isNotEmpty()) codes.forEach { record(context, it, word) }
        else com.kingzcheung.xime.util.FileLogger.diagnostic("CandidateLearning",
            "recordAssociation noPinyin wordLen=${word.length}")
    }

    /** 读音表条目（如 tian1、xing2/hang2）拼全拼码：取第一个读音、去声调数字。 */
    internal fun pinyinCode(readings: List<String?>): String? {
        val parts = readings.map { reading ->
            val first = reading?.substringBefore('/')?.filter { it in 'a'..'z' }.orEmpty()
            if (first.isEmpty()) return null
            first
        }
        return parts.joinToString("")
    }

    /** 这个码学到的最常用词（2 次以上）；不在当前候选页时注入第一位，见变换层。 */
    /**
     * 编码与学习记录是否对应（第二十一版深查）：以前单字首字母无条件匹配，
     * 打 sb/shib（两个音节）也把学过的「是」注入第一位，朗读的还是第一个音节候选。
     * 现在只认：编码完全相同；或单字全拼还没打完（ti 是 tian 的前缀且带元音）。
     * 多字词只认完整编码（全拼或首字母串），不提前注入。
     */
    internal fun codeMatches(keyCode: String, word: String, code: String): Boolean {
        val c = code.lowercase().filter { it in 'a'..'z' }
        if (c.isEmpty()) return false
        if (keyCode == c) return true
        // 已打完整拼音音节时精确候选优先：ha 是完整音节，hang 的「行」只是前缀匹配，
        // 不许靠常选顶到 ha 的「哈」前面。没打完（ti 之于 tian）才认前缀。
        if (c in COMPLETE_SYLLABLES) return false
        return word.length == 1 && c.length >= 2 && keyCode.length > c.length &&
            keyCode.startsWith(c) && c.any { it in "aeiou" }
    }

    fun topLearned(counts: Map<Pair<String, String>, Int>, code: String,
                   exclude: Set<String>): String? {
        val c = code.lowercase().filter { it in 'a'..'z' }
        if (c.isEmpty()) return null
        val matching = counts.entries
            .filter { (key, n) -> n >= 2 && key.second !in exclude &&
                codeMatches(key.first, key.second, c) &&
                // 完整单音节只许单字精确常选置顶：在 zi 下选过的「自己」是前缀选词，
                // 不许顶到 zi 的精确候选「字」前面（ha 的「行」同理）。
                !(c in COMPLETE_SYLLABLES && key.second.length > 1) }
        // 简拼门槛：同编码第二名次数作参照，够格（3 次或领先 2 次）才注入第一。
        return matching
            .filter { (key, n) ->
                val second = matching.filter { it.key.second != key.second }
                    .maxOfOrNull { it.value } ?: 0
                canForceTop(n, c, key.second, second)
            }
            .maxWithOrNull(compareBy({ it.value }, { it.key.first.length }))
            ?.key?.second
    }

    /**
     * 联想重排（第二十二版：次数 + 上下文一起算）。
     * 上下文顺序是联想表按上文算的，本身就是相关性；第二十版常选词无条件置顶，
     * 上下文排很后（这句里不搭）的常选词也会顶到第一，空格一按就上错词。
     * 现在按「上下文名次 − 次数加成」排：选过 2 次以上加成随次数涨（封顶），
     * 上下文靠前又常选的置顶；上下文排很后的只提前几位，不硬顶第一。
     * 选过 1 次只小幅提前。次数取同一词各编码的最大值，不把全拼+首字母重复计。
     */
    fun reorderAssociation(counts: Map<Pair<String, String>, Int>, words: List<String>): List<String> {
        if (words.size < 2) return words
        val best = words.map { w -> counts.entries.filter { it.key.second == w }.maxOfOrNull { it.value } ?: 0 }
        if (best.all { it == 0 }) return words
        // 第33版对数加成（1+2log2次数，上限8，功能词上限3.5）：5 次与 18 次不再同加成，
        // 的/了这类功能词在无关上下文也顶不到第一。精确个人上下文命中注入在融合层处理。
        fun boost(n: Int, word: String): Double =
            com.kingzcheung.xime.association.AssociationRanking.reorderBoost(n, word)
        return words.indices
            .sortedWith(compareBy<Int> { it - boost(best[it], words[it]) }
                .thenByDescending { best[it] }.thenBy { it })
            .map { words[it] }
    }

    /** 删除全部候选次数（第二十一版：删除/新建自学习词库）。 */
    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
        cache = null
    }

    /** 导入替换：先清空旧次数，再写入导入的。 */
    fun replaceCounts(context: Context, entries: List<Triple<String, String, Int>>) {
        clear(context)
        if (entries.isNotEmpty()) write(context, entries.associate { (it.first to it.second) to it.third })
    }

    fun importCounts(context: Context, entries: List<Triple<String, String, Int>>) {
        if (entries.isEmpty()) return
        val map = LinkedHashMap(counts(context))
        entries.forEach { (code, word, n) ->
            val k = code to word
            map[k] = maxOf(map[k] ?: 0, n)
        }
        write(context, map)
    }

    private fun write(context: Context, map: Map<Pair<String, String>, Int>) {
        runCatching {
            val file = File(context.filesDir, FILE)
            file.parentFile?.mkdirs()
            val lines = map.entries.sortedByDescending { it.value }.take(MAX_ENTRIES)
                .joinToString("\n", postfix = "\n") { "${it.key.first}\t${it.key.second}\t${it.value}" }
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(lines, Charsets.UTF_8)
            if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
            cache = null
        }
    }

    fun score(counts: Map<Pair<String, String>, Int>, code: String, word: String): Int {
        val c = code.lowercase().filter { it in 'a'..'z' }
        if (c.isEmpty()) return 0
        return counts.entries.filter { it.key.second == word && codeMatches(it.key.first, word, c) }
            .maxOfOrNull { it.value } ?: 0
    }

    /** 重排下标：2 次以上置顶（次数多在前），1 次提前到第 3 位。返回新顺序的原下标。 */
    fun reorderIndices(counts: Map<Pair<String, String>, Int>, code: String, words: List<String>): List<Int> {
        if (code.isEmpty() || words.size < 2) return words.indices.toList()
        val scores = words.map { score(counts, code, it) }
        if (scores.all { it == 0 }) return words.indices.toList()
        // 简拼门槛（第33版）：简拼 2 次且没领先第二名 2 次的只提前、不强制第一。
        fun eligible(index: Int): Boolean {
            if (code.lowercase().filter { it in 'a'..'z' } in COMPLETE_SYLLABLES &&
                words[index].length > 1) return false
            val second = words.indices.filter { it != index }.maxOfOrNull { scores[it] } ?: 0
            return canForceTop(scores[index], code.lowercase().filter { it in 'a'..'z' }, words[index], second)
        }
        val top = words.indices.filter { eligible(it) }
            .sortedWith(compareByDescending<Int> { scores[it] }.thenBy { it })
        val rest = words.indices.filter { !eligible(it) }.toMutableList()
        // 1 次（及简拼未够格的 2 次）提前到 rest 第 3 位（小幅提前，不锁死第一）
        val once = rest.filter { scores[it] >= 1 }
        if (once.isNotEmpty()) {
            rest.removeAll(once)
            rest.addAll(minOf(2, rest.size), once)
        }
        return top + rest
    }

    fun exportLines(context: Context): List<String> =
        counts(context).entries.sortedByDescending { it.value }
            .map { "候选:${it.key.first} ${it.key.second} ${it.value}" } // 第二十四版空格分隔，制表符读屏看不见、字和次数粘一起

    fun parseImport(text: String): List<Triple<String, String, Int>> =
        text.lineSequence().map { it.trim() }.filter { it.startsWith("候选:") }
            .mapNotNull { line ->
                val p = line.removePrefix("候选:").split(Regex("[\\t ]+")) // 空格和旧制表符都认
                if (p.size == 3) p[2].toIntOrNull()?.let { Triple(p[0], p[1], it) } else null
            }.filter { it.first.all { c -> c in 'a'..'z' } && it.second.isNotEmpty() &&
                it.second.all { c -> c in '㐀'..'鿿' } && it.third in 1..10000 }.toList()
}
