package com.kingzcheung.xime.speech

import java.io.File

/**
 * 语音识别参考的用户词：用户自己的词（主进程写的 [USER_FILE]：我的短语、个人词库、用户词库里常选的词，近的在前）和
 * 已启用的细胞词库。识别时给这些词加分（X-ASR 用 sherpa-onnx 原生热词）。
 *
 * 只留 2～[MAX_CHARS] 个汉字的词。九键词组模型里常见的词（单词概率高于 e^[COMMON]）去掉：模型本来就认得，
 * 加分只会把同音的常用词改错。没装九键词组模型时不按常见程度筛，只靠上限。
 * 2026-11-15 合成语音测评（asr-lexicon-1115）：词表 300 词召回 35%→82%，对照句不变；5000 词时开始有少量误加，
 * 所以用户自己的词在前、加分高，细胞词库的词在后、加分低，各自封顶。
 */
internal object VoiceWords {
    const val USER_FILE = "voice/user_words.txt"
    /** 词库评分影子开关与记录（测试版）：只记录 A/B/C 分档，不改变生效热词与权重。 */
    const val SHADOW_SWITCH_FILE = "voice/hotword_shadow_switch.txt"
    const val SHADOW_FILE = "voice/hotword_shadow.txt"
    const val MAX_CHARS = 6
    const val MAX_USER = 1000
    const val MAX_CORRECTED = 50
    const val MAX_CELL = 3000
    /** ln P 高于这个（约百万分之六）的词算常见。输入法 −12.0、豆包 −12.9、原神 −13.2、其中 −10.4、我们 −5.6。 */
    const val COMMON = -12.0
    /** X-ASR 原生热词每字加分：用户词 2.0、细胞词库 1.5（测评 300 词 2.0 召回 137→197，2000 词 1.5 为 185，对照句无误加）。 */
    const val USER_SCORE = 2.0f
    const val CELL_SCORE = 1.5f
    /** SenseVoice 解码时每个 token 的加分（[CtcHotwordSearch]）：300 词 λ3 召回 106→247、无误加；5000 词 λ3 有误加、λ2 无。 */
    const val SV_USER_LAMBDA = 3.0f
    const val SV_CELL_LAMBDA = 2.0f

    data class Word(val text: String, val user: Boolean,
        val xasrScore: Float = if (user) USER_SCORE else CELL_SCORE,
        val svLambda: Float = if (user) SV_USER_LAMBDA else SV_CELL_LAMBDA,
        val tier: Char = ' ')

    private fun isHan(c: Char) = c in '㐀'..'鿿'
    fun eligible(text: String) = text.length in 2..MAX_CHARS && text.all(::isHan)

    /**
     * [user]：用户词，重要的在前。[cell]：细胞词库的词，重要的在前。[model] 为 null 时不按常见程度筛。
     * 同一个词只留一次（用户词优先）。
     */
    fun select(user: Sequence<String>, cell: Sequence<String>, model: WordLanguageModel?,
        priority: Sequence<String> = emptySequence()): List<Word> {
        val seen = HashSet<String>()
        fun common(w: String): Boolean {
            val m = model ?: return false
            val id = m.id(w)
            return id >= 0 && m.unigram(id) > COMMON
        }
        fun take(words: Sequence<String>, limit: Int, isUser: Boolean, skipCommon: Boolean = true): List<Word> =
            words.map { it.trim() }.filter { eligible(it) && it !in seen && !(skipCommon && common(it)) }
                .onEach { seen.add(it) }.take(limit).map { Word(it, isUser) }.toList()
        // 第十六版质量优先：纠错词封顶 50 且恢复常见词筛选（原版规矩）。
        // 第十一版起纠错词不筛常见、最多占满 1000 个用户词名额，日常词被学进去后
        // 以最高分热词干扰所有模型解码，识别越改越差。常见词靠错正词对替换，不靠热词。
        val corrected = take(priority, MAX_CORRECTED, true)
        val own = take(user, MAX_USER - corrected.size, true)
        return corrected + own + take(cell, MAX_CELL, false)
    }

    /** sherpa-onnx 离线 transducer 的热词串（modelingUnit = "bpe"）：每行一个词，字之间空格，行尾 `:分数`。 */
    fun transducerHotwords(words: List<Word>): String = words.joinToString("\n") { w ->
        w.text.toCharArray().joinToString(" ") + " :" + w.xasrScore
    }

    /** 用户词库学到的词最多取这么多（写进 [USER_FILE] 前）；至少选过 [MIN_COMMITS] 次。 */
    const val MAX_LEARNED = 3000
    const val MIN_COMMITS = 2

    /**
     * Rime 用户词库快照（`编码<TAB>文字<TAB>c=次数 d=权重 t=时间`）里的词：2～[MAX_CHARS] 个汉字、选过至少
     * [MIN_COMMITS] 次，最近用过的在前，同时间次数多的在前。
     */
    fun learnedWords(userdbRows: Sequence<String>): List<String> {
        val best = HashMap<String, Pair<Long, Int>>()
        for (line in userdbRows) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 3 || !eligible(cols[1])) continue
            var commits = 0; var tick = 0L
            for (f in cols[2].split(' ')) when {
                f.startsWith("c=") -> commits = f.substring(2).toIntOrNull() ?: 0
                f.startsWith("t=") -> tick = f.substring(2).toLongOrNull() ?: 0L
            }
            if (commits < MIN_COMMITS) continue
            val old = best[cols[1]]
            if (old == null || tick > old.first) best[cols[1]] = tick to maxOf(commits, old?.second ?: 0)
        }
        return best.entries.sortedWith(compareByDescending<Map.Entry<String, Pair<Long, Int>>> { it.value.first }
            .thenByDescending { it.value.second }.thenBy { it.key }).take(MAX_LEARNED).map { it.key }
    }

    data class LearnedStat(val text: String, val commits: Int, val tick: Long)

    /** 同 [learnedWords]，但保留次数与时间，供评分影子记录用。tick 原样保留，不猜单位。 */
    fun learnedStats(userdbRows: Sequence<String>): List<LearnedStat> {
        val best = HashMap<String, LearnedStat>()
        for (line in userdbRows) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 3 || !eligible(cols[1])) continue
            var commits = 0; var tick = 0L
            for (f in cols[2].split(' ')) when {
                f.startsWith("c=") -> commits = f.substring(2).toIntOrNull() ?: 0
                f.startsWith("t=") -> tick = f.substring(2).toLongOrNull() ?: 0L
            }
            if (commits < MIN_COMMITS) continue
            val old = best[cols[1]]
            if (old == null || tick > old.tick)
                best[cols[1]] = LearnedStat(cols[1], maxOf(commits, old?.commits ?: 0), tick)
        }
        return best.values.sortedWith(compareByDescending<LearnedStat> { it.tick }
            .thenByDescending { it.commits }.thenBy { it.text }).take(MAX_LEARNED)
    }

    /** Rime 词库行（`词<TAB>编码<TAB>权重`），按权重从高到低。 */
    internal fun cellWords(lines: Sequence<String>): List<String> {
        val all = lines.toList()
        val start = all.indexOfFirst { it.trimEnd() == "..." } + 1   // 没有 YAML 头时从第一行起
        val rows = ArrayList<Pair<String, Double>>()
        for (line in all.subList(start, all.size)) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cols = line.split('\t')
            val weight = cols.getOrNull(2)?.trim()?.toDoubleOrNull() ?: 0.0
            if (eligible(cols[0])) rows.add(cols[0] to weight)
        }
        return rows.sortedByDescending { it.second }.map { it.first }
    }


    // ---- 词库统一评分（影子版）：只算分记录 A/B/C，不改变生效热词表与权重 ----
    // 启用新权重须另行批准；在此之前 select() 的现行两档照旧生效。
    enum class ScoreSource(val base: Double) { CORRECTED(40.0), OWN(30.0), CELL(18.0) }

    data class ScoreCandidate(
        val text: String,
        val source: ScoreSource,
        val commits: Int = 0,
        val recentDays: Double? = null,
        /** 库内权重分：百分位×12；SCEL 等无校准权重给中性 6。非词库词为 0。 */
        val weightPoints: Double = 0.0,
        val dictCount: Int = 0,
        val dictIndex: Int = -1,
        val code: String = "",
    )

    data class ScoredWord(val text: String, val score: Double, val tier: Char, val source: ScoreSource)

    data class ShadowReport(val a: List<ScoredWord>, val b: List<ScoredWord>, val c: List<ScoredWord>,
        val pool: Int = 0, val correctedPool: Int = 0, val ownPool: Int = 0, val cellPool: Int = 0,
        val belowThreshold: Int = 0, val commonExcluded: Int = 0) {
        fun render(): String = buildString {
            appendLine("词库评分记录")
            appendLine("候选池 $pool 个：纠错词 $correctedPool 个，用户词 $ownPool 个，下载词库 $cellPool 个")
            appendLine("A档 ${a.size} 个，B档 ${b.size} 个，C档 ${c.size} 个，未达40分 $belowThreshold 个，常见词排除 $commonExcluded 个")
            if (pool == 0) appendLine("候选池为空：测试版还没有用户词，也未启用下载词库，或词库文件读不到。")
            else if (a.isEmpty() && b.isEmpty() && c.isEmpty())
                appendLine("全0原因：池里多为纯下载词，基础分加权重最高约34分，未达C档40分；打字主动选过或加入用户词后才会升档。")
            for ((label, list) in listOf("A" to a, "B" to b, "C" to c)) {
                appendLine(label + "档样例：" + list.take(10).joinToString("、") {
                    it.text + "(" + "%.0f".format(it.score) + ")"
                }.ifEmpty { "无" })
            }
        }
    }

    internal fun typingPoints(commits: Int): Double = when {
        commits <= 0 -> 0.0
        commits == 1 -> 12.0
        commits == 2 -> 20.0
        commits <= 4 -> 25.0
        commits <= 9 -> 30.0
        else -> 35.0
    }

    internal fun scoreOf(c: ScoreCandidate, model: WordLanguageModel?): Double {
        var score = c.source.base
        // 纠错词是已证实的错正对，按至少选过 5 次计，稳进 A 档（常见词仍在分档时排除）。
        score += typingPoints(if (c.source == ScoreSource.CORRECTED) maxOf(c.commits, 5) else c.commits)
        c.recentDays?.let { score += 5.0 * Math.pow(0.5, it.coerceAtLeast(0.0) / 14.0) }
        score += c.weightPoints.coerceIn(0.0, 12.0)
        score += when { c.dictCount >= 3 -> 7.0; c.dictCount == 2 -> 4.0; else -> 0.0 }
        // 稀有专名：词组模型里没有或概率极低的词最高加 6；没模型不猜。
        if (model != null) {
            val id = model.id(c.text)
            score += if (id < 0) 6.0 else ((-12.0 - model.unigram(id)) / 4.0 * 6.0).coerceIn(0.0, 6.0)
        }
        if (c.text.length in 3..4) score += 4.0
        // 我的短语/个人词是用户明确给的，保底 B 档；纠错词保底 A 档。
        when (c.source) {
            ScoreSource.CORRECTED -> score = maxOf(score, 70.0)
            // 自己打的 3 字以上词第一梯队（A档）；2 字用户词保底 B 档。
            // 按积累升档：次数/最近使用照常加分，不下调 C 档门槛、不抬下载词基础分。
            ScoreSource.OWN -> score = maxOf(score, if (c.text.length >= 3) 70.0 else 55.0)
            // 下载词库第二梯队：积累再多封顶 B 档，不越过自己打的词。
            ScoreSource.CELL -> score = minOf(score, 69.0)
        }
        return score
    }

    /**
     * 影子分档：常见词硬排除（主动选 5 次以上豁免、只进 B 档封顶），同音簇保留最高 2 个，
     * A 上限 350、B 上限 1200、C 影子上限 1450，总上限 3000、单本词库不超过四成（1200）。
     */
    fun shadowScore(candidates: List<ScoreCandidate>, model: WordLanguageModel?): ShadowReport {
        fun common(w: String): Boolean {
            val m = model ?: return false
            val id = m.id(w)
            return id >= 0 && m.unigram(id) > COMMON
        }
        // 同词合并：来源取最高、次数取最大、共现取最大、权重分取最大、编码取最长。
        val merged = candidates.filter { eligible(it.text) }.groupBy { it.text }.values.map { group ->
            val best = group.maxByOrNull { it.source.base }!!
            best.copy(
                commits = group.maxOf { it.commits },
                recentDays = group.mapNotNull { it.recentDays }.minOrNull(),
                weightPoints = group.maxOf { it.weightPoints },
                dictCount = group.maxOf { it.dictCount },
                dictIndex = group.firstOrNull { it.dictIndex >= 0 }?.dictIndex ?: -1,
                code = group.map { it.code.replace(" ", "").replace("'", "") }.maxByOrNull { it.length } ?: "",
            )
        }
        var belowThreshold = 0
        var commonExcluded = 0
        val scored = merged.mapNotNull { c ->
            val isCommon = common(c.text)
            if (isCommon && c.commits < 5) { commonExcluded++; return@mapNotNull null }
            var score = scoreOf(c, model)
            if (isCommon) score = minOf(score, 69.0)
            val tier = when { score >= 70 -> 'A'; score >= 55 -> 'B'; score >= 40 -> 'C';
                else -> { belowThreshold++; return@mapNotNull null } }
            Triple(c, score, tier)
        }.sortedByDescending { it.second }
        // 同音簇只留最高 2 个（无编码的不成簇）。
        val clusterCount = HashMap<String, Int>()
        val kept = scored.filter { (c, _, _) ->
            if (c.code.isEmpty()) true else {
                val n = (clusterCount[c.code] ?: 0) + 1
                clusterCount[c.code] = n
                n <= 2
            }
        }
        val caps = mapOf('A' to 350, 'B' to 1200, 'C' to 1450)
        val counts = HashMap<Char, Int>()
        val perDict = HashMap<Int, Int>()
        var correctedKept = 0
        val result = kept.filter { (c, _, tier) ->
            if ((counts[tier] ?: 0) >= caps.getValue(tier)) return@filter false
            if (c.source == ScoreSource.CORRECTED && correctedKept >= MAX_CORRECTED) return@filter false
            if (c.dictIndex >= 0 && (perDict[c.dictIndex] ?: 0) >= 1200) return@filter false
            counts[tier] = (counts[tier] ?: 0) + 1
            if (c.source == ScoreSource.CORRECTED) correctedKept++
            if (c.dictIndex >= 0) perDict[c.dictIndex] = (perDict[c.dictIndex] ?: 0) + 1
            true
        }.map { (c, score, tier) -> ScoredWord(c.text, score, tier, c.source) }
        // 池计数按合并后候选真实填：此前漏填全是默认 0，已启用词库明明进池却报池空。
        return ShadowReport(
            result.filter { it.tier == 'A' },
            result.filter { it.tier == 'B' },
            result.filter { it.tier == 'C' },
            pool = merged.size,
            correctedPool = merged.count { it.source == ScoreSource.CORRECTED },
            ownPool = merged.count { it.source == ScoreSource.OWN },
            cellPool = merged.count { it.source == ScoreSource.CELL },
            belowThreshold = belowThreshold,
            commonExcluded = commonExcluded,
        )
    }

    /** 启用新分档（仅测试版批准）：A 2.0/λ3、B 1.5/λ2、C 1.0/λ1.2，只进解码热词不硬替换。 */
    fun selectScored(candidates: List<ScoreCandidate>, model: WordLanguageModel?): Pair<List<Word>, ShadowReport> {
        val report = shadowScore(candidates, model)
        fun toWord(w: ScoredWord): Word {
            val (xasr, sv) = when (w.tier) {
                'A' -> 2.0f to 3.0f
                'B' -> 1.5f to 2.0f
                else -> 1.0f to 1.2f
            }
            return Word(w.text, w.source != ScoreSource.CELL, xasr, sv, w.tier)
        }
        return (report.a + report.b + report.c).map(::toWord) to report
    }

    data class CellRow(val text: String, val code: String, val weight: Double)

    internal fun cellRows(lines: Sequence<String>): List<CellRow> {
        val all = lines.toList()
        val start = all.indexOfFirst { it.trimEnd() == "..." } + 1
        val rows = ArrayList<CellRow>()
        for (line in all.subList(start, all.size)) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (eligible(cols[0])) rows.add(CellRow(cols[0],
                cols.getOrNull(1)?.trim().orEmpty(),
                cols.getOrNull(2)?.trim()?.toDoubleOrNull() ?: 0.0))
        }
        return rows
    }

    @Volatile private var cached: Pair<String, List<Word>>? = null

    /** 设置页打开/切档时强制重算评分记录，不等下一次说话。 */
    fun refreshScoreReport(filesDir: File) {
        cached = null
        forFiles(filesDir)
    }

    /** 当前的词（按文件修改时间缓存）。读不到就是空表，识别照旧。 */
    fun forFiles(filesDir: File): List<Word> = runCatching {
        val userFile = File(filesDir, USER_FILE)
        // 语音纠错词库（第十一版）：单独读作优先词，缓存键带上它，学了新词立刻失效重读。
        val correctionsFile = File(filesDir, "voice/corrections.txt")
        val countsFile = File(filesDir, "voice/candidate_counts.txt")
        val switchFile = File(filesDir, SHADOW_SWITCH_FILE)
        val store = com.kingzcheung.xime.settings.CellDictionaryStore(File(filesDir, "cell-dictionaries"))
        val cellFiles = store.read().applied.sorted().map { store.dictionaryFile(it) }.filter { it.isFile }
        val lm = File(filesDir, "rime/t9_ngram.lm")
        val key = (listOf(userFile, correctionsFile, countsFile, switchFile, lm) + cellFiles)
            .joinToString("|") { "${it.name}:${it.isFile}:${it.length()}:${it.lastModified()}" }
        cached?.let { if (it.first == key) return@runCatching it.second }
        // 第三十版四字门槛：自学习存量短词隔离，不作热词（用户自己的词与细胞词库不受影响）。
        val corrections = if (correctionsFile.isFile)
            correctionsFile.readLines(Charsets.UTF_8).filter { it.trim().length >= 4 } else emptyList()
        val userLines = if (userFile.isFile) userFile.readLines(Charsets.UTF_8) else emptyList()
        val user = userLines.map { it.substringBefore('\t') }
        // 细胞词库各自按权重排好后轮流取，一本大词库（如方舟 5000 多条）不会把别的挤掉。
        val perDictRows = cellFiles.map { f -> f.useLines(Charsets.UTF_8) { cellRows(it) } }
        val perDict = perDictRows.map { rows -> rows.sortedByDescending { it.weight }.map { it.text } }
        val cell = sequence {
            val longest = perDict.maxOfOrNull { it.size } ?: 0
            for (i in 0 until longest) for (d in perDict) if (i < d.size) yield(d[i])
        }
        val model = if (lm.isFile) runCatching { WordNgram.open(lm) }.getOrNull() else null
        var effective = select(user.asSequence(), cell, model, corrections.asSequence())
        // 词库评分影子记录（测试版）：只算分写记录，生效热词就是上面的 effective，不改权重。
        runCatching {
            // 开关三档：enabled 新分档生效、shadow 只记录（39正式版默认，旧热词生效）、legacy 回旧两档。
            val mode = if (switchFile.isFile)
                switchFile.readText(Charsets.UTF_8).trim() else "shadow"
            run {
                // 打字主动选候选次数：同词全拼/简拼两条记录取最大，不重复计。
                val typed = HashMap<String, Pair<String, Int>>()
                if (countsFile.isFile) countsFile.readLines(Charsets.UTF_8).forEach { line ->
                    val cols = line.split('\t')
                    if (cols.size == 3) cols[2].toIntOrNull()?.let { n ->
                        val old = typed[cols[1]]
                        if (old == null || n > old.second) typed[cols[1]] = cols[0] to n
                    }
                }
                val candidates = ArrayList<ScoreCandidate>()
                corrections.forEach { candidates.add(ScoreCandidate(it.trim(), ScoreSource.CORRECTED,
                    commits = typed[it.trim()]?.second ?: 0)) }
                val now = System.currentTimeMillis()
                userLines.forEach { line ->
                    val cols = line.split('\t')
                    val word = cols[0].trim()
                    if (!eligible(word)) return@forEach
                    val metaCommits = cols.getOrNull(2)?.toIntOrNull() ?: 0
                    val tick = cols.getOrNull(3)?.toLongOrNull() ?: 0L
                    // tick 只认明确的纪元秒/毫秒；单位不明就不算最近使用，不猜。
                    val tickMs = when {
                        tick > 1_000_000_000_000L -> tick
                        tick > 1_000_000_000L -> tick * 1000
                        else -> 0L
                    }
                    candidates.add(ScoreCandidate(word, ScoreSource.OWN,
                        commits = maxOf(metaCommits, typed[word]?.second ?: 0),
                        recentDays = if (tickMs in 1..now) (now - tickMs) / 86_400_000.0 else null,
                        code = typed[word]?.first.orEmpty()))
                }
                // 下载/分类词库：共现本数、库内权重百分位（权重全同如 SCEL 给中性 6 分）。
                val dictCountByWord = HashMap<String, Int>()
                perDictRows.forEach { rows ->
                    rows.map { it.text }.distinct().forEach {
                        dictCountByWord[it] = (dictCountByWord[it] ?: 0) + 1
                    }
                }
                perDictRows.forEachIndexed { dictIndex, rows ->
                    val weights = rows.map { it.weight }.sorted()
                    val calibrated = weights.distinct().size > 1
                    rows.forEach { row ->
                        val points = if (!calibrated) 6.0 else {
                            val below = weights.count { it < row.weight }
                            below.toDouble() / (weights.size - 1).coerceAtLeast(1) * 12.0
                        }
                        candidates.add(ScoreCandidate(row.text, ScoreSource.CELL,
                            commits = typed[row.text]?.second ?: 0,
                            weightPoints = points,
                            dictCount = dictCountByWord[row.text] ?: 1,
                            dictIndex = dictIndex,
                            code = row.code.ifEmpty { typed[row.text]?.first.orEmpty() }))
                    }
                }
                val (scoredWords, report) = selectScored(candidates, model)
                if (mode == "enabled" && scoredWords.isNotEmpty()) effective = scoredWords
                val shadowFile = File(filesDir, SHADOW_FILE)
                shadowFile.parentFile?.mkdirs()
                shadowFile.writeText("模式：" + mode + "\n" + report.render(), Charsets.UTF_8)
                com.kingzcheung.xime.util.FileLogger.diagnostic("HotwordScore",
                    "mode=$mode pool=${report.pool} corrected=${report.correctedPool} own=${report.ownPool} cell=${report.cellPool} dicts=${cellFiles.size} a=${report.a.size} b=${report.b.size} c=${report.c.size} below=${report.belowThreshold} commonExcluded=${report.commonExcluded} effective=${effective.size}")
            }
        }
        effective.also { cached = key to it }
    }.getOrDefault(emptyList())
}
