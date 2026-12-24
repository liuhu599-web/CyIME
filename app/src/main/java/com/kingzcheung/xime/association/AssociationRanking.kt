package com.kingzcheung.xime.association

import kotlin.math.log2

/**
 * 第33版联想第一名目标函数（离线评测定值，资产复算见交付报告）：
 * 语料概率排的是「下一个 token 多常见」，的/了/啊天然占第一，但对打字没用。
 * 这里在融合分之后做一层校准：功能词降权、内容词按长度给信息量收益、
 * 长上下文证据加成、复合补全（手机→壳、输入法→皮肤）降权。
 * 个人学习分不走这层（调用方只对公共表分校准），学过的搭配照常顶上来。
 */
internal object AssociationRanking {
    /** 功能词降权系数（评测 0.25：我们→这里、今天→晚上、设置→里、今天晚上→去）。 */
    const val FUNCTION_FACTOR = 0.25f
    /** 内容词每多一字的信息量收益。 */
    const val LENGTH_GAIN = 0.15f
    /** 3 字以上上下文证据相对末 1–2 字的校准倍数（功能词不吃这个加成）。 */
    const val LONG_CONTEXT_BOOST = 1.5f
    /** 复合补全降权：整词已上屏，后面接的是把词补长的后半截，不是下一个词。 */
    const val COMPOSITE_FACTOR = 0.35f

    /** 语法功能词：降权但不删除，下载→了、输入法→的这类真高频仍可排前，只是要靠概率本身赢。 */
    val FUNCTION_WORDS: Set<String> = setOf(
        "的", "了", "啊", "都", "是", "否", "在", "就", "也", "吗", "呢", "吧", "么",
        "着", "过", "和", "但", "而", "被", "把", "让", "给", "向", "从", "到", "对",
        "为", "以", "之", "其", "这", "那", "个", "些", "有", "没", "不", "很", "还",
        "又", "再", "才", "刚", "已", "将", "要", "会", "能", "可", "得", "地", "啦",
        "哦", "哈", "呀", "哇", "嗯", "嘛", "咯", "哟",
        "我们", "你们", "他们", "她们", "这个", "那个", "什么", "怎么", "一个", "一下",
        "就是", "还是", "或者", "但是", "因为", "所以", "如果", "已经", "可以", "应该",
        "需要", "觉得", "知道", "时候",
    )

    fun isFunctionWord(word: String): Boolean = word in FUNCTION_WORDS

    /**
     * 公共表融合分校准。[sourceContextLength] 是给出这个候选的表实际用了几个字上文；
     * [composite] 是复合补全（词库整词拆分的后半截）。
     */
    fun adjust(word: String, score: Float, sourceContextLength: Int, composite: Boolean): Float {
        var value = score
        val function = isFunctionWord(word)
        if (function) value *= FUNCTION_FACTOR
        else if (word.length >= 2) value *= 1f + LENGTH_GAIN * (word.length - 1)
        if (composite) value *= COMPOSITE_FACTOR
        else if (!function && sourceContextLength >= 3) value *= LONG_CONTEXT_BOOST
        return value
    }

    /**
     * 联想常选重排加成（名次提前量）：对数增长区分 5 次与 18 次，上限 8；
     * 功能词上限 3.5，免得的/了在无关上下文霸榜。1 次小幅提前防误选锁死。
     */
    fun reorderBoost(count: Int, word: String): Double {
        if (count <= 0) return 0.0
        if (count == 1) return 0.5
        val boost = minOf(8.0, 1.0 + 2.0 * log2(count.toDouble()))
        return if (isFunctionWord(word)) minOf(boost, 3.5) else boost
    }

    /**
     * 空格上屏联想第一名的置信门槛（离线评测校准）：融合分至少 0.02 且领先第二名 1.5 倍，
     * 或精确个人搭配命中。谢谢→你（0.216）、下载→了、设置→里、今天晚上→去能过；
     * 手机→壳（与里几乎同分）、我们→这里（分太低）不过，空格只插空格不清摸选机会。
     */
    const val SPACE_MIN_SCORE = 0.02f
    const val SPACE_MIN_MARGIN = 1.5f

    fun spaceConfident(topScore: Float, secondScore: Float, exactPersonalHit: Boolean): Boolean =
        exactPersonalHit || (topScore >= SPACE_MIN_SCORE &&
            (secondScore <= 0f || topScore >= secondScore * SPACE_MIN_MARGIN))
}
