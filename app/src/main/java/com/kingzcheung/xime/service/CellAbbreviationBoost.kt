package com.kingzcheung.xime.service

import android.content.Context
import com.kingzcheung.xime.settings.CellDictionaryManager
import java.io.File

/**
 * 第36版简拼命中已启用词库词进候选前五（不抢第一）：
 * 下载/分类词库词条权重低（搜狗包一律 100），打首字母简拼时被常用词挤出首屏，
 * 看着像词库没启用。简拼编码与已启用词库两字以上词条首字母精确对上时，
 * 该词提到第 2–5 位（不在本页就注入），第一名原样不动（常选学习强制第一也不抢），
 * 完整全拼与主词库排序不动。多个命中按候选原序（已在本页）/词库权重序（注入）填 2–5 位。
 *
 * 索引随已应用词库集合与词库文件戳失效重建；总词条封顶 [MAX_ENTRIES]、每简拼码封顶
 * [MAX_PER_CODE] 个，内存可控。大词库（文件合计 > [SYNC_LOAD_MAX_BYTES]）后台懒加载，
 * 加载完之前的简拼先不提权，不卡按键线程。
 */
internal object CellAbbreviationBoost {
    const val MAX_ENTRIES = 120_000
    const val MAX_PER_CODE = 12
    private const val SYNC_LOAD_MAX_BYTES = 2_000_000L

    @Volatile private var cache: Pair<String, Map<String, List<String>>>? = null
    @Volatile private var loadingKey: String? = null

    /** 词库 dict.yaml 行解析：词\t音节 音节\t权重。只收两字以上纯汉字、音节数与字数对齐的词条。 */
    internal fun parseEntries(lines: Sequence<String>): List<Triple<String, String, Int>> {
        val out = ArrayList<Triple<String, String, Int>>()
        var inBody = false
        for (line in lines) {
            if (!inBody) {
                if (line.trim() == "...") inBody = true
                continue
            }
            if (line.isBlank() || line.startsWith("#")) continue
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val word = parts[0].trim()
            if (word.length < 2 || !word.all { it in '㐀'..'鿿' }) continue
            val syllables = parts[1].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (syllables.size != word.length) continue
            if (!syllables.all { s -> s.all { it in 'a'..'z' } }) continue
            val initials = syllables.joinToString("") { it.take(1) }
            val weight = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
            out.add(Triple(initials, word, weight))
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }

    /** 简拼码 -> 词表（权重降序、同权重原序，每码封顶）。 */
    internal fun buildIndex(entries: List<Triple<String, String, Int>>): Map<String, List<String>> {
        val grouped = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
        for ((code, word, weight) in entries) {
            val list = grouped.getOrPut(code) { mutableListOf() }
            if (list.none { it.first == word }) list.add(word to weight)
        }
        return grouped.mapValues { (_, words) ->
            words.withIndex()
                .sortedWith(compareByDescending<IndexedValue<Pair<String, Int>>> { it.value.second }
                    .thenBy { it.index })
                .take(MAX_PER_CODE).map { it.value.first }
        }
    }

    /**
     * 提权重排（纯函数）：第一名不动，命中词填第 2–5 位。
     * 返回 (新词表, 每项原下标或 null=注入)。无命中/已在前五原样返回原下标序。
     */
    internal fun boostOrder(texts: List<String>, hits: List<String>): Pair<List<String>, List<Int?>> {
        val identity = texts to texts.indices.map { it as Int? }
        if (texts.isEmpty() || hits.isEmpty()) return identity
        val hitSet = hits.filter { it.length >= 2 }.distinct()
        if (hitSet.isEmpty()) return identity
        val first = texts.first()
        // 已在本页的命中按候选原序，注入的按词库序；第一名本身是命中词时不重复占位。
        val existing = texts.drop(1).filter { it in hitSet }
        val missing = hitSet.filter { it != first && it !in texts }
        val promoted = (existing + missing).take(4)
        if (promoted.isEmpty()) return identity
        val promotedSet = promoted.toSet()
        val rest = texts.drop(1).filter { it !in promotedSet }
        val result = listOf(first) + promoted + rest
        if (result == texts) return identity
        val origins = result.map { word ->
            val idx = texts.indexOf(word)
            if (idx >= 0) idx else null
        }
        return result to origins
    }

    /** 简拼码查已启用词库命中词；索引未就绪（大词库后台加载中）返回空。 */
    fun hits(context: Context, code: String): List<String> {
        val c = code.lowercase()
        if (c.length !in 2..8 || !c.all { it in 'a'..'z' }) return emptyList()
        val store = CellDictionaryManager.store(context)
        val applied = runCatching { store.read().applied }.getOrNull().orEmpty()
        if (applied.isEmpty()) return emptyList()
        val files = applied.sorted().mapNotNull { id ->
            runCatching { store.dictionaryFile(id) }.getOrNull()?.takeIf { it.isFile }
        }
        if (files.isEmpty()) return emptyList()
        val key = files.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
        cache?.let { if (it.first == key) return it.second[c].orEmpty() }
        val totalBytes = files.sumOf { it.length() }
        if (totalBytes > SYNC_LOAD_MAX_BYTES) {
            if (loadingKey != key) {
                loadingKey = key
                Thread({
                    runCatching { cache = key to loadIndex(files) }
                    if (loadingKey == key) loadingKey = null
                }, "cell-abbrev-index").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
            }
            return emptyList()
        }
        val index = runCatching { loadIndex(files) }.getOrNull() ?: return emptyList()
        cache = key to index
        return index[c].orEmpty()
    }

    private fun loadIndex(files: List<File>): Map<String, List<String>> {
        val entries = ArrayList<Triple<String, String, Int>>()
        for (file in files) {
            if (entries.size >= MAX_ENTRIES) break
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                entries.addAll(parseEntries(lines).take(MAX_ENTRIES - entries.size))
            }
        }
        return buildIndex(entries)
    }
}
