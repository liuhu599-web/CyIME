package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import java.text.Normalizer

/**
 * 第43版拼音匹配修复：输入已是完整音节时，引擎前缀补全候选降到精确候选之后。
 *
 * 例：打 gu，引擎补全把 guo 的「国」按词频放第一；精确 gu 的骨、古、顾应排前面，
 * 「国」保留但靠后。判据用单字读音表（handwriting/hanzi_pinyin.tsv）逐字拼读音：
 * 读音与输入完全相等为精确；读音以输入开头但更长（guo 之于 gu、ziji 之于 zi）为补全。
 * 不能靠候选注释：引擎 corrector 过滤器在注释未打开时把注释清空，真机注释为空，
 * 上一版靠注释判据在真机漏掉「国」（单测手工写注释测不出）。读音表查不到时才退回注释判据；
 * 读音与注释都对不上输入的候选不判补全，保持原相对顺序（不误伤短语、插件、通讯录候选）。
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

    /** 读音归一化：ü 系写 v（lǜ -> lv，与全拼输入一致），去声调只留小写字母。 */
    internal fun normalizeReading(reading: String): String {
        val v = reading.lowercase().map { if (it in "üǖǘǚǜ") 'v' else it }.joinToString("")
        return Normalizer.normalize(v, Normalizer.Form.NFD).filter { it in 'a'..'z' }
    }

    /** 候选逐字读音拼出的全部拼写（多音字组合，上限防爆）；查不到任一字返回空。 */
    internal fun spellings(text: String, lookup: (Int) -> String?): List<String> {
        var combos = listOf("")
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val readings = lookup(cp)?.split('/')?.map(::normalizeReading)
                ?.filter { it.isNotEmpty() }?.distinct().orEmpty()
            if (readings.isEmpty()) return emptyList()
            combos = combos.flatMap { prefix -> readings.map { prefix + it } }.take(64)
            index += Character.charCount(cp)
        }
        return combos
    }

    /**
     * 补全候选：读音（或兜底注释）以输入开头但比输入长。
     * 有任一读音与输入完全相等是精确，不算补全（多音字按实际读音走）。
     * 对不上输入的不算（模糊音、短语不误伤）。
     */
    internal fun isCompletion(
        code: String,
        candidate: RimeCandidate,
        lookup: ((Int) -> String?)? = null,
    ): Boolean {
        val spellings = lookup?.let { spellings(candidate.text, it) }.orEmpty()
            .ifEmpty { listOf(normalizeComment(candidate.comment)).filter { it.isNotEmpty() } }
        if (spellings.any { it == code }) return false
        return spellings.any { it.length > code.length && it.startsWith(code) }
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
        lookup: ((Int) -> String?)? = null,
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
            kept.filterNot { isCompletion(code, base[it], lookup) } + kept.filter { isCompletion(code, base[it], lookup) }
        } else kept
        if (ordered == base.indices.toList()) return result
        return CandidateTransformResult(
            ordered.map { base[it] },
            ordered.map { baseActions[it] },
        )
    }
}
