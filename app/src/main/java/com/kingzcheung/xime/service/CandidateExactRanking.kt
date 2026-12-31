package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import java.text.Normalizer

/**
 * 第43版拼音匹配修复：输入已是完整音节时，引擎前缀补全候选降到精确候选之后。
 *
 * 例：打 gu，引擎补全把 guo 的「国」按词频放第一；精确 gu 的骨、古、顾应排前面，
 * 「国」保留但靠后。判据用候选注释里的拼音拼写（spelling_hints）：注释归一化后
 * 与输入完全相等为精确；注释以输入开头但更长（guo 之于 gu、zi ji 之于 zi）为补全。
 * 注释为空或对不上输入的候选不判补全，保持原相对顺序（不误伤短语、插件、通讯录候选）。
 *
 * cn_en 含数字长串（如账号 liuguohong838146518）不做前缀补全：打 liu 时滤掉，
 * 打全整串时照常出现。纯英文词补全不受影响。
 */
internal object CandidateExactRanking {

    private val SYLLABLES: Set<String> by lazy {
        com.kingzcheung.xime.settings.DoublePinyinScheme.SYLLABLES.toSet()
    }

    /** 输入能否切成完整音节串（gu、liu、guojia 是；g、guoj、zj 不是）。 */
    internal fun isCompleteSyllables(code: String): Boolean {
        val c = code.lowercase()
        if (c.isEmpty() || !c.all { it in 'a'..'z' }) return false
        // 动态规划切分：任一完整切法成立即可（xian = xian 或 xi+an 都算打满）。
        val reachable = BooleanArray(c.length + 1)
        reachable[0] = true
        for (i in c.indices) {
            if (!reachable[i]) continue
            for (len in 1..minOf(6, c.length - i)) {
                if (c.substring(i, i + len) in SYLLABLES) reachable[i + len] = true
            }
        }
        return reachable[c.length]
    }

    /** 注释拼音归一化：去声调符号、空格、分隔符，只留小写字母（nǐ hǎo -> nihao，lv -> lv）。 */
    internal fun normalizeComment(comment: String): String {
        val decomposed = Normalizer.normalize(comment.lowercase(), Normalizer.Form.NFD)
        return decomposed.filter { it in 'a'..'z' }
    }

    /** 补全候选：注释拼音以输入开头但比输入长。注释对不上输入的不算（模糊音、短语不误伤）。 */
    internal fun isCompletion(code: String, candidate: RimeCandidate): Boolean {
        val spelling = normalizeComment(candidate.comment)
        return spelling.length > code.length && spelling.startsWith(code)
    }

    /** cn_en 含数字长串前缀补全：字母+数字长串、比输入长且以输入开头。打全整串不滤。 */
    internal fun isDigitLongStringCompletion(code: String, candidate: RimeCandidate): Boolean {
        val text = candidate.text
        if (text.length < 8 || text.length <= code.length) return false
        if (!text.any { it in '0'..'9' } || !text.any { it in 'a'..'z' || it in 'A'..'Z' }) return false
        return text.lowercase().startsWith(code)
    }

    /**
     * 对变换结果做精确优先 + 长串过滤。无变化返回原结果（null 仍为 null，不干预语义不变）；
     * 有变化时 actions 与候选同步重排/过滤，引擎下标映射不丢。
     */
    fun apply(
        result: CandidateTransformResult?,
        inputText: String,
        engineCandidates: List<RimeCandidate>,
    ): CandidateTransformResult? {
        val code = inputText.lowercase().filter { it in 'a'..'z' }
        if (code.isEmpty() || code != inputText.lowercase()) return result
        val base = result?.candidates ?: engineCandidates
        if (base.size < 2) return result
        val baseActions = result?.actions?.takeIf { it.size == base.size }
            ?: base.indices.map { CandidateAction.engine(it) }

        val kept = base.indices.filterNot { isDigitLongStringCompletion(code, base[it]) }
        val ordered = if (isCompleteSyllables(code)) {
            // 稳定分区：精确/未知在前（原顺序），补全在后（原顺序）。
            kept.filterNot { isCompletion(code, base[it]) } + kept.filter { isCompletion(code, base[it]) }
        } else kept
        if (ordered == base.indices.toList()) return result
        return CandidateTransformResult(
            ordered.map { base[it] },
            ordered.map { baseActions[it] },
        )
    }
}
