package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import java.text.Normalizer

/**
 * 第43版拼音匹配修复：输入已是完整音节时，精确候选排前面，不相关音节沉底。
 *
 * 例一：打 gu，引擎补全把 guo 的「国」按词频放第一；精确 gu 的骨、古、顾应排前面，
 * 「国」保留但靠后。例二（用户截图）：打 hai 候选里混着是/时/石（shi）、好（hao），
 * 打 bai 混着还（hai）、包/保（bao），夹在精确候选中间甚至前面。只降补全挡不住这类
 * 既非精确、也非前缀补全的已知读音候选，所以完整音节时按三档稳定重排（不滤除）：
 *
 * - 第一档原位：精确读音、读音未知（读音表查不到且注释不是拼音）、受保护候选
 *   （插件/通讯录/常选注入/简拼注入等非引擎动作，及协调器传入的常选、简拼命中词）。
 *   未知不判不相关，短语、插件、通讯录、含符号数字的候选不误伤。
 * - 第二档靠后：与输入相关的非精确候选——前缀补全（guo 之于 gu、haishi 之于 hai）、
 *   标准模糊音等价（zi 之于知 zhi、xin 之于星 xing，不看开关是否打开：开了是用户要的，
 *   没开也只是排在精确之后）、一字母纠错（hao 之于 hai、bao/hai 之于 bai，
 *   含相邻字母打反）。这类可能是纠错/模糊音的正当候选，保留在精确之后、沉底之前。
 * - 第三档沉底：已知读音既非精确、非补全、非模糊音、非一字母纠错的不相关音节
 *   （shi 之于 hai）。只沉到本页最后不滤除：简拼、短语等靠别的方式命中的候选
 *   翻到页尾/展开页仍找得到，不会整页被清空（无精确候选时顺序基本不变）。
 *
 * 判据用单字读音表（handwriting/hanzi_pinyin.tsv）逐字拼读音，多音字任一读音组合
 * 对上即算对上；多字词组逐音节对齐（精确/补全/模糊音走 DP，不受组合枚举上限影响）。
 * 不能靠候选注释：引擎 corrector 过滤器在注释未打开时把注释清空，真机注释为空，
 * 上一版靠注释判据在真机漏掉「国」（单测手工写注释测不出）。读音表查不到任一字时
 * 才退回注释判据，且注释须能切成拼音音节才算已知读音（英文释义等不误判）。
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

    /** 读音归一化：ü 系写 v（lǜ -> lv，与全拼输入一致），去声调只留小写字母。 */
    internal fun normalizeReading(reading: String): String {
        val v = reading.lowercase().map { if (it in "üǖǘǚǜ") 'v' else it }.joinToString("")
        return Normalizer.normalize(v, Normalizer.Form.NFD).filter { it in 'a'..'z' }
    }

    /** 逐字读音（每字一组多音读音）；任一字查不到返回 null（未知，不判不相关）。 */
    private fun readingsPerChar(text: String, lookup: (Int) -> String?): List<List<String>>? {
        val perChar = ArrayList<List<String>>()
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val readings = lookup(cp)?.split('/')?.map(::normalizeReading)
                ?.filter { it.isNotEmpty() }?.distinct().orEmpty()
            if (readings.isEmpty()) return null
            perChar.add(readings)
            index += Character.charCount(cp)
        }
        return perChar.takeIf { it.isNotEmpty() }
    }

    /**
     * 注释退回判据：注释按分隔符切词、逐词归一化，每词都是拼音音节才算已知读音
     * （"guo jia"、"guó" 可以；英文释义、"[短语]" 不行，按未知保留）。
     * 返回与逐字读音同形的单组合；对不上返回 null。
     */
    private fun commentReadings(comment: String): List<List<String>>? {
        val tokens = comment.lowercase().split(Regex("[^\\p{L}]+"))
            .map(::normalizeReading).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.any { it !in SYLLABLES }) return null
        return tokens.map { listOf(it) }
    }

    /** 标准模糊音组（与 SpellingPatches.Fuzzy 同组）：读音的模糊等价拼写，含声母+韵母同变。 */
    private fun fuzzyVariants(reading: String): Set<String> {
        val initials = ArrayList<String>()
        initials.add(reading)
        when {
            reading.startsWith("zh") -> initials.add("z" + reading.drop(2))
            reading.startsWith("z") -> initials.add("zh" + reading.drop(1))
            reading.startsWith("ch") -> initials.add("c" + reading.drop(2))
            reading.startsWith("c") -> initials.add("ch" + reading.drop(1))
            reading.startsWith("sh") -> initials.add("s" + reading.drop(2))
            reading.startsWith("s") -> initials.add("sh" + reading.drop(1))
        }
        when {
            reading.startsWith("n") -> initials.add("l" + reading.drop(1))
            reading.startsWith("l") -> {
                initials.add("n" + reading.drop(1))
                initials.add("r" + reading.drop(1))
            }
            reading.startsWith("r") -> initials.add("l" + reading.drop(1))
            reading.startsWith("f") -> initials.add("h" + reading.drop(1))
            reading.startsWith("h") -> initials.add("f" + reading.drop(1))
        }
        fun finalVariant(s: String): String? = when {
            s.endsWith("iang") -> s.dropLast(4) + "ian"
            s.endsWith("ian") -> s.dropLast(3) + "iang"
            s.endsWith("uang") -> s.dropLast(4) + "uan"
            s.endsWith("uan") -> s.dropLast(3) + "uang"
            s.endsWith("ang") -> s.dropLast(3) + "an"
            s.endsWith("an") -> s.dropLast(2) + "ang"
            s.endsWith("eng") -> s.dropLast(3) + "en"
            s.endsWith("en") -> s.dropLast(2) + "eng"
            s.endsWith("ing") -> s.dropLast(3) + "in"
            s.endsWith("in") -> s.dropLast(2) + "ing"
            else -> null
        }
        val variants = HashSet<String>()
        for (initial in initials) {
            variants.add(initial)
            finalVariant(initial)?.let { variants.add(it) }
        }
        variants.remove(reading)
        return variants
    }

    /** 一字母纠错：替换/多一字母/少一字母/相邻打反（hao 之于 hai、bao 之于 bai）。 */
    private fun isOneEditAway(a: String, b: String): Boolean {
        if (a == b) return false
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        if (a.length == b.length) {
            val diff = a.indices.filter { a[it] != b[it] }
            return diff.size == 1 ||
                (diff.size == 2 && diff[1] == diff[0] + 1 &&
                    a[diff[0]] == b[diff[1]] && a[diff[1]] == b[diff[0]])
        }
        val (short, long) = if (a.length < b.length) a to b else b to a
        var i = 0
        var j = 0
        var skipped = false
        while (i < short.length && j < long.length) {
            if (short[i] == long[j]) {
                i++; j++
            } else {
                if (skipped) return false
                skipped = true
                j++
            }
        }
        return true
    }

    /** 候选档位：0 精确/未知原位，1 相关非精确靠后，2 已知不相关沉底。 */
    internal fun tier(
        code: String,
        candidate: RimeCandidate,
        lookup: ((Int) -> String?)? = null,
    ): Int {
        val perChar = lookup?.let { readingsPerChar(candidate.text, it) }
            ?: commentReadings(candidate.comment)
            ?: return 0
        // 精确：逐字读音拼起来与输入完全相等（DP，多音字组合再多也不漏）。
        val exactMemo = HashMap<Pair<Int, Int>, Boolean>()
        fun exact(i: Int, pos: Int): Boolean {
            if (i == perChar.size) return pos == code.length
            if (pos >= code.length) return false
            return exactMemo.getOrPut(i to pos) {
                perChar[i].any { code.startsWith(it, pos) && exact(i + 1, pos + it.length) }
            }
        }
        if (exact(0, 0)) return 0
        // 相关：逐音节精确/模糊对齐后输入已打完（后面还有字 = 补全），
        // 或剩余输入是下一读音的前缀（单字补全 guo 之于 gu）。
        val fuzzyCache = HashMap<String, Set<String>>()
        val relatedMemo = HashMap<Pair<Int, Int>, Boolean>()
        fun related(i: Int, pos: Int): Boolean {
            if (pos == code.length) return i > 0
            if (i == perChar.size) return false
            return relatedMemo.getOrPut(i to pos) {
                val rest = code.substring(pos)
                perChar[i].any { reading ->
                    (reading.length > rest.length && reading.startsWith(rest)) ||
                        (code.startsWith(reading, pos) && related(i + 1, pos + reading.length)) ||
                        (1..minOf(6, rest.length)).any { len ->
                            val segment = code.substring(pos, pos + len)
                            segment != reading && segment in SYLLABLES &&
                                segment in fuzzyCache.getOrPut(reading) { fuzzyVariants(reading) } &&
                                related(i + 1, pos + len)
                        }
                }
            }
        }
        if (related(0, 0)) return 1
        // 一字母纠错：枚举读音组合（上限防爆；超限只影响这一档，不影响精确/补全/模糊）。
        var combos = listOf("")
        for (readings in perChar) {
            combos = combos.flatMap { prefix -> readings.map { prefix + it } }.take(64)
        }
        if (combos.any { isOneEditAway(it, code) }) return 1
        return 2
    }

    /** cn_en 含数字长串前缀补全：字母+数字长串、比输入长且以输入开头。打全整串不滤。 */
    internal fun isDigitLongStringCompletion(code: String, candidate: RimeCandidate): Boolean {
        val text = candidate.text
        if (text.length < 8 || text.length <= code.length) return false
        if (!text.any { it in '0'..'9' } || !text.any { it in 'a'..'z' || it in 'A'..'Z' }) return false
        return text.lowercase().startsWith(code)
    }

    /**
     * 对变换结果做精确优先 + 不相关沉底 + 长串过滤。无变化返回原结果
     * （null 仍为 null，不干预语义不变）；有变化时 actions 与候选同步重排/过滤，
     * 引擎下标映射不丢。[protectedTexts] 是协调器已确认的常选/简拼命中词，
     * 即使读音对不上输入也不沉底（常选注入、插件、通讯录靠非引擎动作同样受保护）。
     */
    fun apply(
        result: CandidateTransformResult?,
        inputText: String,
        engineCandidates: List<RimeCandidate>,
        lookup: ((Int) -> String?)? = null,
        protectedTexts: Set<String> = emptySet(),
    ): CandidateTransformResult? {
        val code = inputText.lowercase().filter { it in 'a'..'z' }
        if (code.isEmpty() || code != inputText.lowercase()) return result
        val base = result?.candidates ?: engineCandidates
        if (base.size < 2) return result
        val baseActions = result?.actions?.takeIf { it.size == base.size }
            ?: base.indices.map { CandidateAction.engine(it) }

        val kept = base.indices.filterNot { isDigitLongStringCompletion(code, base[it]) }
        val ordered = if (isCompleteSyllables(code)) {
            // 稳定三档分区：档内保持原相对顺序（词频/常选重排不打乱）。
            val tiers = kept.map { index ->
                if (baseActions[index].isPluginCandidate || base[index].text in protectedTexts) 0
                else tier(code, base[index], lookup)
            }
            kept.indices.sortedBy { tiers[it] }.map { kept[it] }
        } else kept
        if (ordered == base.indices.toList()) return result
        return CandidateTransformResult(
            ordered.map { base[it] },
            ordered.map { baseActions[it] },
        )
    }
}
