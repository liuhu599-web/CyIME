package com.kingzcheung.xime.service

import android.content.SharedPreferences

/**
 * 打 @ 时给常用邮箱后缀（默认开）：光标前是「邮箱名@」时候选栏给 qq.com、163.com 这些，
 * 接着打的字母、数字和点只留开头对得上的（中文键盘下也原样上屏，不进拼音）；点一个补上没打完的那段，不加空格。
 * 中文符号面板打的全角 ＠ 也认，选后缀时换成半角 @。只看光标前已有的文字，不联网。
 * 第36版后缀学习：点选候选/空格上屏/符号页点选才计数，只记后缀域名+次数+最近时间，
 * 不记邮箱全称，密码框与无痕不学，手打完整后缀不计数；常用排前，同次数最近优先。
 */
internal object EmailSuffixes {
    /** 设置键，默认开。 */
    const val PREF_KEY = com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.EMAIL_SUFFIXES_KEY

    /** 第36版后缀学习存档键：每行「域名\t次数\t最近毫秒」，只记后缀不记邮箱全称。 */
    const val USAGE_KEY = "email_suffix_usage_v1"

    data class Usage(val count: Int, val lastUsedMs: Long)

    /** 按学习排序：次数降序、同次数最近优先、没用过的保持原序排后面。 */
    fun rank(domains: List<String>, usage: Map<String, Usage>): List<String> =
        domains.withIndex().sortedWith(
            compareByDescending<IndexedValue<String>> { usage[it.value]?.count ?: 0 }
                .thenByDescending { usage[it.value]?.lastUsedMs ?: 0L }
                .thenBy { it.index }
        ).map { it.value }

    fun parseUsage(text: String?): Map<String, Usage> = text.orEmpty().lineSequence()
        .mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 3 || p[0] !in DOMAINS) null
            else {
                val count = p[1].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val last = p[2].toLongOrNull() ?: return@mapNotNull null
                p[0] to Usage(count, last)
            }
        }.toMap()

    fun serializeUsage(usage: Map<String, Usage>): String =
        usage.entries.filter { it.key in DOMAINS && it.value.count > 0 }
            .joinToString("\n") { "${it.key}\t${it.value.count}\t${it.value.lastUsedMs}" }

    fun loadUsage(prefs: SharedPreferences): Map<String, Usage> =
        parseUsage(prefs.getString(USAGE_KEY, null))

    /** 点选一次计数（调用方负责密码框/无痕门禁）；域名不在名单不记。 */
    fun recordUsage(prefs: SharedPreferences, domain: String, nowMs: Long = System.currentTimeMillis()) {
        if (domain !in DOMAINS) return
        val usage = loadUsage(prefs).toMutableMap()
        val old = usage[domain]
        usage[domain] = Usage((old?.count ?: 0) + 1, nowMs)
        prefs.edit().putString(USAGE_KEY, serializeUsage(usage)).apply()
    }

    /** 第36版 @ 后朗读第一后缀的念法：艾特qq点com，不啰嗦。 */
    fun spoken(domain: String): String = "艾特" + domain.replace(".", "点")

    /** 读光标前多少个字：够放下邮箱名和后缀，也不少于联想上下文（25）。 */
    const val CONTEXT_LENGTH = 64

    /**
     * 国内常用的在前。符号面板「@」页也从这里取（SymbolData），两处一份名单（#863：以前面板 15 个、候选栏 10 个）。
     */
    val DOMAINS = listOf(
        "qq.com", "163.com", "gmail.com", "126.com", "outlook.com",
        "foxmail.com", "icloud.com", "hotmail.com", "sina.com", "yahoo.com",
        "vip.qq.com", "139.com", "yeah.net", "aliyun.com", "sohu.com",
    )

    // 邮箱名（字母、数字和 . _ % + -）+ @（中文符号面板给全角 ＠）+ 已经打了的一段后缀，都在光标前的最后。
    // 第八版读屏版：单独打一个 @（前面没邮箱名）也给后缀——用户实测输入 @ 后候选栏没后缀，
    // 先出后缀再补邮箱名也方便；中文后跟 @（微博@）仍不给，免得提及人时冒出来。
    private val pattern = Regex("(?:[A-Za-z0-9._%+-]+|(?<![A-Za-z0-9._%+\u4e00-\u9fff]))([@＠])([A-Za-z0-9.-]*)$")

    /** 中文键盘的句号键、全角点：给着后缀时接着打的点按半角 . 上屏。 */
    val DOTS = setOf(".", "。", "．")

    /** 光标前正在打邮箱 @ 后面那段时，已经打了的那段（可以是空串）；不是邮箱返回 null。 */
    fun typedDomain(before: CharSequence?): String? =
        before?.let { pattern.find(it)?.groupValues?.get(2) }

    /** 开头对得上、还没打完的后缀；[typed] 为空时全部给。按学习排序（第36版）。 */
    fun matching(typed: String, usage: Map<String, Usage> = emptyMap()): List<String> =
        rank(DOMAINS.filter { it.length > typed.length && it.startsWith(typed, ignoreCase = true) }, usage)

    /** 光标前 [before] 正在打邮箱时给的后缀；不是邮箱时为空。按学习排序（第36版）。 */
    fun suggestions(before: CharSequence?, usage: Map<String, Usage> = emptyMap()): List<String> =
        typedDomain(before)?.let { matching(it, usage) }.orEmpty()

    /** 选了 [domain] 还要补上的那段；光标前已经对不上（挪了光标、改了字）返回 null。 */
    fun remainder(before: CharSequence?, domain: String): String? {
        val typed = typedDomain(before) ?: return null
        return domain.takeIf { it in matching(typed) }?.substring(typed.length)
    }

    /**
     * 选了 [domain] 时光标前要换掉的那段和换成的字：「@ 已经打的」→「@ 整个后缀」（全角 ＠ 一起换成半角）。
     * 光标前已经对不上返回 null。
     */
    fun completion(before: CharSequence?, domain: String): Pair<String, String>? {
        val match = before?.let { pattern.find(it) } ?: return null
        val typed = match.groupValues[2]
        if (domain !in matching(typed)) return null
        return match.groupValues[1] + typed to "@" + domain
    }

    /** 接着打 [next] 后还有对得上的后缀（[before] 是光标前的文字）。 */
    fun continues(before: CharSequence?, next: String): Boolean =
        typedDomain(before)?.let { matching(it + next).isNotEmpty() } == true

    /** 候选栏上现在是邮箱后缀（不是英文补全或中文联想）。 */
    fun isSuggestionList(words: List<String>): Boolean = words.isNotEmpty() && words.all { it in DOMAINS }
}
