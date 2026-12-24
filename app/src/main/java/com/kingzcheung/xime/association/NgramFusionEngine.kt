package com.kingzcheung.xime.association

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class NgramFusionEngine(private val context: Context, private val userNgramCache: UserNgramCache = UserNgramCache(context)) {
    companion object {
        private const val TAG = "NgramFusionEngine"
        private const val DEFAULT_LAMBDA = 0.7f
        /** Mixture weights over probabilities: bundled n-gram table, personal data. */
        const val BASE_WEIGHT = 0.7f
        const val USER_WEIGHT = 0.15f
        /** 精确词组搭配权重（第33版）：最高 0.22，渐进分母 4。 */
        const val PHRASE_WEIGHT = 0.22f
        /** 单字复合后缀：手机→壳这类把整词补长的后半截，整词上屏后降权。 */
        private val COMPOSITE_SUFFIXES = setOf("壳", "套", "膜", "链", "扣", "盖", "罩")
        /** Typed observations reach full weight after this many events on the same context. */
        const val USER_CONFIDENCE_EVENTS = 8f

        /**
         * 打包时 .gz 资源会被解压、去掉 .gz 后缀放进安装包（AssetManager 只认去掉后缀的名字），
         * 所以先按去掉后缀的名字读纯文本，找不到再按原名读 gzip。
         */
        internal fun openTextAsset(context: Context, name: String): java.io.Reader {
            val plain = name.removeSuffix(".gz")
            if (plain != name) {
                try {
                    return context.assets.open(plain).reader(Charsets.UTF_8)
                } catch (_: java.io.FileNotFoundException) {
                }
            }
            return java.util.zip.GZIPInputStream(context.assets.open(name)).reader(Charsets.UTF_8)
        }
    }
    
    private var lambda = DEFAULT_LAMBDA
    private var isInitialized = false
    private var baseModel: BaseAssociationModel? = null
    /** 整词后面常接什么（从内置词库生成）；安装包里没有这个文件时为 null，联想照旧只用联想表。 */
    private var wordTable: WordContinuationTable? = null
    // A word boundary and the middle of a word have different next-token
    // distributions. This table counts only adjacent, complete corpus tokens.
    private var nextWordTable: WordContinuationTable? = null
    internal var learningLexicon = LearningLexicon()
        private set

    suspend fun initialize(): Boolean {
        if (isInitialized) return true
        
        val result = userNgramCache.initialize()
        // 第33版：四表在首帧后 IO 并行加载（32版日志顺序加载约2.8秒），不阻塞首帧/首键；
        // 基础表/整词表/接续表互不依赖并发读，学习词库依赖前两张、随后加载。
        coroutineScope {
            val baseDeferred = async(Dispatchers.IO) {
                val wordCompletions = try {
                    openTextAsset(BaseAssociationModel.WORD_COMPLETIONS_ASSET).use(BaseAssociationModel::readWordCompletions)
                } catch (error: Exception) {
                    Log.e(TAG, "Association word completion marks failed to load", error)
                    emptyMap()
                }
                try {
                    context.assets.open(BaseAssociationModel.ASSET).use { input ->
                        java.util.zip.GZIPInputStream(input).reader(Charsets.UTF_8).use {
                            BaseAssociationModel.readWithWordCompletions(it, wordCompletions)
                        }
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Bundled association model failed to load", error)
                    null
                }
            }
            val wordDeferred = async(Dispatchers.IO) {
                try {
                    openTextAsset(WordContinuationTable.ASSET).use(WordContinuationTable::read)
                } catch (error: Exception) {
                    Log.e(TAG, "Word continuation table failed to load", error)
                    null
                }
            }
            val nextDeferred = async(Dispatchers.IO) {
                try {
                    openTextAsset(WordContinuationTable.NEXT_WORD_ASSET).use(WordContinuationTable::read)
                } catch (error: Exception) {
                    Log.e(TAG, "Whole-word transitions failed to load", error)
                    null
                }
            }
            baseModel = baseDeferred.await()
            wordTable = wordDeferred.await()
            nextWordTable = nextDeferred.await()
        }
        learningLexicon = withContext(Dispatchers.IO) {
            LearningLexicon.load(context, wordTable, baseModel?.let { it::hasTwoCharacterContext })
        }
        isInitialized = result || baseModel != null
        return isInitialized
    }

    private fun openTextAsset(name: String): java.io.Reader = openTextAsset(context, name)

    private val typedWordLookup = ::knownWord
    private val lexicalPair = { word: String -> learningLexicon.inDictionary(word) }

    fun recordUserInput(text: String, preceding: String = "", previousCommit: String = "", wordContext: String = "") {
        userNgramCache.recordInput(text, preceding, previousCommit,
            TypedPhraseTable.withinCommit(text, typedWordLookup, lexicalPair), wordContext)
    }

    /** 删除负反馈（第33版）：与 recordUserInput 对应，整段删掉刚上屏词时各减 1。 */
    fun forgetUserInput(text: String, preceding: String = "", previousCommit: String = "", wordContext: String = "") {
        userNgramCache.forgetInput(text, preceding, previousCommit,
            TypedPhraseTable.withinCommit(text, typedWordLookup, lexicalPair), wordContext)
    }

    private fun knownWord(word: String): Boolean = learningLexicon.knows(word)
    
    /** [afterWholeWord]: see [BaseAssociationModel.predict]; only the corpus table depends on it. */
    fun fuseCandidates(
        context: String,
        afterWholeWord: Boolean = false,
    ): List<AssociationCandidate> {
        if (!isInitialized) return emptyList()
        
        // One scale: every source contributes a probability of the continuation given the
        // context, mixed with fixed weights. The corpus table leads; personal observations only
        // add a bounded share, so a rare long phrase cannot outrank 个/是/些 after 这 on its own.
        // 公共表分先单独收集并记来源上文长度，第33版校准（功能词降权/长度收益/长上下文/
        // 复合补全）只作用于公共分，个人学习分后加、不被降权，学过的搭配照常顶上来。
        val publicScores = mutableMapOf<String, Float>()
        val sourceLength = mutableMapOf<String, Int>()
        val baseLength = baseModel?.contextLength(context) ?: 0
        baseModel?.predict(context, BaseAssociationModel.MAX_PER_CONTEXT, afterWholeWord)?.forEach {
            publicScores[it.text] = BASE_WEIGHT * it.score
            sourceLength[it.text] = baseLength
        }
        // The corpus table knows the last one or two characters only. When the context ends with a longer
        // dictionary word (厄尔尼诺), what follows that whole word (现象) joins on the same scale.
        val whole = wordTable?.lookup(context)
        if (whole != null && whole.contextLength > baseLength) {
            for (candidate in whole.candidates) {
                val score = BASE_WEIGHT * candidate.score
                if (score > (publicScores[candidate.text] ?: 0f)) {
                    publicScores[candidate.text] = score
                    sourceLength[candidate.text] = whole.contextLength
                }
            }
        }
        val matched = maxOf(baseLength, whole?.contextLength ?: 0)
        val phrases = userNgramCache.phraseCandidates(context)
        // 精确词组搭配最高 0.22、渐进分母 4（第33版，旧 0.15/8 学了顶不上第一）。
        val phraseConfidence = minOf(1f, phrases.observations / 4f)
        if (afterWholeWord) {
            // The same chat can occur in both tables. Use the stronger estimate,
            // never sum it twice. Preserve the existing personalized distribution.
            val next = nextWordTable?.lookup(context)
            if (next != null && next.contextLength >= matched) {
                for (candidate in next.candidates) {
                    val score = BASE_WEIGHT * candidate.score * (1f - phraseConfidence * 0.5f)
                    if (score > (publicScores[candidate.text] ?: 0f)) {
                        publicScores[candidate.text] = score
                        sourceLength[candidate.text] = next.contextLength
                    }
                }
            }
        }
        learningLexicon.domain?.merge(publicScores, context, matched)
        val allCandidates = mutableMapOf<String, Float>()
        val tail = context.takeLastWhile { it in '一'..'鿿' }
        for ((word, score) in publicScores) {
            // 复合补全：词库拆分表里上文后缀→该词（输入法→皮肤），或单字后缀成词（手机→壳）。
            val composite = afterWholeWord && (
                (2..minOf(4, tail.length)).any { n ->
                    wordTable?.hasContinuation(tail.takeLast(n), word) == true
                } || (word.length == 1 && word in COMPOSITE_SUFFIXES &&
                    (2..minOf(3, tail.length)).any { n -> knownWord(tail.takeLast(n) + word) })
                )
            allCandidates[word] = AssociationRanking.adjust(
                word, score, sourceLength[word] ?: baseLength, composite)
        }
        val exactPersonal = mutableSetOf<String>()
        // Imported personal corpora carry their own counts (0.4·share); typed observations are
        // shares over few events, so they earn weight gradually (n/USER_CONFIDENCE_EVENTS).
        userNgramCache.profileCandidates(context).forEach { candidate ->
            allCandidates[candidate.text] = (allCandidates[candidate.text] ?: 0f) + USER_WEIGHT * candidate.score / 0.4f
        }
        // 打字学到的词组接续（上文最后一个词后面接过的整词）：和学到的字同一个份额、同样按次数慢慢加权。
        // 打完「明天」接「开会」，字的接续里也记了一次「天→开」：同一次打字，整词已经算了，这一份不再给单个「开」，
        // 否则单字「开」总排在「开会」前面。字自己多出来的（单独打过「开」）照常算。
        val explainedByWords = HashMap<String, Float>()
        phrases.words.forEach { (word, share) ->
            val score = PHRASE_WEIGHT * phraseConfidence * share
            exactPersonal.add(word)
            allCandidates[word] = (allCandidates[word] ?: 0f) + score
            val first = word.substring(0, word.offsetByCodePoints(0, 1))
            explainedByWords[first] = (explainedByWords[first] ?: 0f) + score
        }
        // 字三元 0.18/6 + 字二元 0.12/8 插值，getUserCandidates 返回的已是贡献分（第33版）。
        val userCandidates = userNgramCache.getUserCandidates(context, 10)
        exactPersonal.addAll(userNgramCache.trigramWords(context))
        val observations = userNgramCache.observationCount(context)
        // 短上下文仅用于扣掉已经学成整词的单字次数，不给整词再加一次分。
        for ((first, count) in phrases.shorterInitialCounts) {
            val covered = PHRASE_WEIGHT * (count.toFloat() / maxOf(observations.toFloat(), 4f))
            explainedByWords[first] = maxOf(covered, explainedByWords[first] ?: 0f)
        }
        val previous = context.takeLast(2).takeIf { userCandidates.isNotEmpty() && knownWord(it) }
        userCandidates.forEach { (word, userScore) ->
            var score = userScore - (explainedByWords[word] ?: 0f)
            // 旧版整句只学到字。不能拿猜出来的词覆盖已经真实选过的词对，也不能给同一份观察算两次分。
            if (score > 0f && previous != null && word !in explainedByWords) {
                userNgramCache.likelySecond(previous, word)?.let { (second, share) ->
                    val pair = word + second
                    if (knownWord(pair)) {
                        // 两步计数可能来自不同句子。保留至少四分之三给首字，推断最多抵半次真实选词。
                        val inferred = minOf(score * share * .25f, 0.18f / 6f * .5f)
                        allCandidates[pair] = (allCandidates[pair] ?: 0f) + inferred
                        score -= inferred
                    }
                }
            }
            if (score > 0f) allCandidates[word] = (allCandidates[word] ?: 0f) + score
        }

        return allCandidates.map { (word, score) ->
            AssociationCandidate(word, score, exactPersonal = word in exactPersonal)
        }.sortedByDescending { it.score }
    }
    
    suspend fun saveCache() {
        userNgramCache.save()
    }
    
    fun clearCache() {
        userNgramCache.clear()
    }
    
    fun getCacheSize(): Int = userNgramCache.getCacheSize()
    fun learningData(): PersonalLearningData = userNgramCache.snapshot()
    suspend fun importLearningData(data: PersonalLearningData, merge: Boolean = false) = userNgramCache.importData(data, merge)
    
    fun isInitialized(): Boolean = isInitialized
}
