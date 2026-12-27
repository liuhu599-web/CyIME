package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class UserNgramContextTest {
    @Test fun longerContextInterpolatesWithBigramsInsteadOfMaskingThem() {
        // 第33版：字三元（最高 0.18、分母 6）与字二元（最高 0.12、分母 8）插值相加，
        // 一次偶然三元不再完全遮蔽上百次二元；三元证据只给「习」加分。
        val bigrams = NgramTrie()
        val trigrams = NgramTrie()
        bigrams.insert(listOf("学", "校"), 100)
        bigrams.insert(listOf("学", "习"), 1)
        trigrams.insert(listOf("想", "学", "习"), 1)
        val mixed = predictLearnedContinuation(bigrams, trigrams, listOf("我", "想", "学")).toMap()
        assertEquals(setOf("校", "习"), mixed.keys)
        assertEquals((0.12f * 100 / 101).toDouble(), mixed.getValue("校").toDouble(), 0.0001)
        assertEquals((0.18f / 6 + 0.12f / 101).toDouble(), mixed.getValue("习").toDouble(), 0.0001)
        assertEquals(listOf("校", "习"), predictLearnedContinuation(bigrams, trigrams, listOf("上", "学")).sortedByDescending { it.second }.map { it.first })
        assertTrue(predictLearnedContinuation(bigrams, trigrams, emptyList()).isEmpty())
    }
}
