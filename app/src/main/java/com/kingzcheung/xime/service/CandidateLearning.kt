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
        var s = counts[c to word] ?: 0
        if (word.length == 1 && c.length > 1) s = maxOf(s, counts[c.take(1) to word] ?: 0)
        return s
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
            .map { "候选:${it.key.first}\t${it.key.second}\t${it.value}" }

    fun parseImport(text: String): List<Triple<String, String, Int>> =
        text.lineSequence().map { it.trim() }.filter { it.startsWith("候选:") }
            .mapNotNull { line ->
                val p = line.removePrefix("候选:").split('\t')
                if (p.size == 3) p[2].toIntOrNull()?.let { Triple(p[0], p[1], it) } else null
            }.filter { it.first.all { c -> c in 'a'..'z' } && it.second.isNotEmpty() &&
                it.second.all { c -> c in '㐀'..'鿿' } && it.third in 1..10000 }.toList()
}
