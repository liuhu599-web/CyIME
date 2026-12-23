package com.kingzcheung.xime.service

import android.content.Context
import java.io.File

/**
 * 键盘候选学习（第十九版用户定）：经常打的字词排候选最前面，首字母简拼也算，
 * 不用每次打全拼音。上屏才计次，2 次起置顶，1 次只小幅提前防误选锁死。
 * 次数存本机文件，含单字，随自学习词库导出导入。语音上屏不计（防污染）。
 */
internal object CandidateLearning {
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

    /** 上屏计次：全拼码、简拼码（码长=字数时）、单字首字母都记，打 tian 选天后打 t 也排前。 */
    fun record(context: Context, code: String, word: String) {
        if (com.kingzcheung.xime.settings.IncognitoState.active) return
        val c = code.lowercase().filter { it in 'a'..'z' }
        if (c.isEmpty() || word.isEmpty() || word.length > 6 ||
            !word.all { it in '㐀'..'鿿' }) return
        val keys = mutableSetOf(c)
        if (word.length == 1) keys.add(c.take(1))
        if (c.length == word.length) keys.add(c)
        val map = LinkedHashMap(counts(context))
        keys.forEach { k -> map[k to word] = (map[k to word] ?: 0) + 1 }
        write(context, map)
        com.kingzcheung.xime.util.FileLogger.diagnostic("CandidateLearning",
            "record code=$c word=$word wordLen=${word.length} count=${map[c to word]}")
    }

    /**
     * 联想上屏计次（第二十版用户定）：联想词没有拼音码，用读音表拼出全拼码再计次，
     * 之后打拼音、打首字母都能排前；联想列表本身也按总次数重排（见 [reorderAssociation]）。
     */
    fun recordAssociation(context: Context, word: String) {
        if (word.isEmpty() || word.length > 6 || !word.all { it in '㐀'..'鿿' }) return
        val code = runCatching {
            val table = com.kingzcheung.xime.handwriting.HanziPinyin.readTable(context)
            pinyinCode(word.map { table.lookup(it.code) })
        }.getOrNull()
        if (!code.isNullOrEmpty()) record(context, code, word)
        else com.kingzcheung.xime.util.FileLogger.diagnostic("CandidateLearning",
            "recordAssociation noPinyin word=$word wordLen=${word.length}")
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
        return word.length == 1 && c.length >= 2 && keyCode.length > c.length &&
            keyCode.startsWith(c) && c.any { it in "aeiou" }
    }

    fun topLearned(counts: Map<Pair<String, String>, Int>, code: String,
                   exclude: Set<String>): String? {
        val c = code.lowercase().filter { it in 'a'..'z' }
        if (c.isEmpty()) return null
        return counts.entries
            .filter { (key, n) -> n >= 2 && key.second !in exclude &&
                codeMatches(key.first, key.second, c) }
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
        fun boost(n: Int): Double = when {
            n >= 2 -> 2.0 + minOf(4.0, (n - 1) * 1.0)
            n == 1 -> 0.5
            else -> 0.0
        }
        return words.indices
            .sortedWith(compareBy<Int> { it - boost(best[it]) }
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
        val top = words.indices.filter { scores[it] >= 2 }
            .sortedWith(compareByDescending<Int> { scores[it] }.thenBy { it })
        val rest = words.indices.filter { scores[it] < 2 }.toMutableList()
        // 1 次的提前到 rest 第 3 位（小幅提前，不锁死第一）
        val once = rest.filter { scores[it] == 1 }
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
