package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateLearningTest {
    @Test fun frequentSingleCharTopsInitialCode() {
        val counts = mapOf(("t" to "天") to 3, ("l" to "刘") to 2)
        assertEquals(listOf(2, 0, 1),
            CandidateLearning.reorderIndices(counts, "t", listOf("他", "她", "天")))
        assertEquals(listOf(1, 0),
            CandidateLearning.reorderIndices(counts, "l", listOf("了", "刘")))
    }
    @Test fun onceOnlyAdvancesNotTop() {
        val counts = mapOf(("t" to "天") to 1)
        assertEquals(listOf(0, 1, 3, 2),
            CandidateLearning.reorderIndices(counts, "t", listOf("他", "她", "它", "天")))
    }
    @Test fun topLearnedInjectsWordMissingFromPage() {
        val counts = mapOf(("tian" to "天") to 5, ("t" to "天") to 5, ("tian" to "田") to 1)
        assertEquals("天", CandidateLearning.topLearned(counts, "tian", setOf("田", "甜")))
        assertEquals(null, CandidateLearning.topLearned(counts, "tian", setOf("天", "田")))
        assertEquals("天", CandidateLearning.topLearned(counts, "t", setOf("他")))
    }
    @Test fun singleCharInitialDoesNotPolluteTwoSyllables() {
        // 第二十一版用户日志：s 是学了 6 次，打 sb/shib 不许把「是」注入第一位。
        val counts = mapOf(("s" to "是") to 6, ("shi" to "是") to 1, ("sbs" to "是不是") to 4)
        assertEquals(null, CandidateLearning.topLearned(counts, "sb", emptySet()))
        assertEquals(null, CandidateLearning.topLearned(counts, "shib", emptySet()))
        assertEquals("是不是", CandidateLearning.topLearned(counts, "sbs", emptySet()))
        assertEquals("是", CandidateLearning.topLearned(counts, "s", emptySet()))
        assertEquals(0, CandidateLearning.score(counts, "sb", "是"))
        // ti 本身是完整音节（体/提），精确候选优先，tian 的「天」不顶第一（同 ha 的「行」）。
        val tian = mapOf(("tian" to "天") to 5, ("t" to "天") to 5)
        assertEquals(null, CandidateLearning.topLearned(tian, "ti", emptySet()))
        assertEquals("天", CandidateLearning.topLearned(tian, "t", emptySet()))
    }
    @Test fun associationCountsAndReorder() {
        assertEquals("tiantan", CandidateLearning.pinyinCode(listOf("tian1", "tan3")))
        assertEquals("hang", CandidateLearning.pinyinCode(listOf("hang2/xing2")))
        val counts = mapOf(("dushu" to "读书") to 3, ("xuexi" to "学习") to 1)
        assertEquals(listOf("读书", "看报", "学习"),
            CandidateLearning.reorderAssociation(counts, listOf("看报", "学习", "读书")))
        // 第二十二版：常选但上下文排很后（这句不搭）只提前几位，不硬顶第一；
        // 上下文靠前又常选的才置顶。
        val far = mapOf(("dushu" to "读书") to 3)
        val context = listOf("开会", "吃饭", "睡觉", "上班", "回家", "读书", "看报")
        assertEquals("开会", CandidateLearning.reorderAssociation(far, context).first())
        assertEquals(listOf("读书", "开会", "吃饭"),
            CandidateLearning.reorderAssociation(far, listOf("开会", "吃饭", "读书")))
    }
    @Test fun candidateExportParseRoundTrip() {
        // 第二十四版空格分隔（读屏可见），旧制表符格式照样认。
        val spaced = CandidateLearning.parseImport("候选:t 天 3\n候选:yanzm 验证码 1\n")
        assertEquals(listOf(Triple("t", "天", 3), Triple("yanzm", "验证码", 1)), spaced)
        val parsed = CandidateLearning.parseImport("候选:t\t天\t3\n候选:l\t刘\t2\n")
        assertEquals(2, parsed.size)
        assertEquals(Triple("t", "天", 3), parsed[0])
    }

    @Test fun completeSyllableExactCandidateBeatsPrefixLearned() {
        // 用户报：打 ha 第一候选是「行」应是「哈」。hang 的常选「行」只是前缀匹配，
        // ha 已是完整音节，不许注入/重排顶到精确候选前面。
        val counts = mapOf(("hang" to "行") to 9, ("h" to "行") to 9)
        assertEquals(null, CandidateLearning.topLearned(counts, "ha", setOf("哈", "蛤")))
        assertEquals(0, CandidateLearning.score(counts, "ha", "行"))
        assertEquals(listOf(0, 1, 2),
            CandidateLearning.reorderIndices(counts, "ha", listOf("哈", "蛤", "行")))
    }
    @Test fun initialOnlyLearnedCanStillTop() {
        // 只打声母/简拼 h：常选常用可排第一。
        val counts = mapOf(("hang" to "行") to 9, ("h" to "行") to 9)
        assertEquals("行", CandidateLearning.topLearned(counts, "h", setOf("哈")))
        assertEquals(listOf(1, 0),
            CandidateLearning.reorderIndices(counts, "h", listOf("哈", "行")))
    }
    @Test fun exactLearnedStillTopsCompleteSyllable() {
        // 常选本身精确匹配完整音节时仍第一。
        val counts = mapOf(("ha" to "哈") to 5, ("hang" to "行") to 9)
        assertEquals("哈", CandidateLearning.topLearned(counts, "ha", setOf("蛤")))
        assertEquals(listOf(1, 0),
            CandidateLearning.reorderIndices(counts, "ha", listOf("蛤", "哈")))
    }

    @Test fun completeSyllableZiExactBeatsLearnedMultiChar() {
        // 用户例子：打 zi 第一应是「字」，在 zi 下常选的「自己」不许顶第一。
        val counts = mapOf(("zi" to "自己") to 9, ("zj" to "自己") to 9, ("ziji" to "自己") to 9)
        assertEquals(null, CandidateLearning.topLearned(counts, "zi", setOf("字", "自")))
        assertEquals(listOf(0, 1, 2),
            CandidateLearning.reorderIndices(counts, "zi", listOf("字", "自", "自己")))
        // 简拼 zj 下「自己」仍可第一。
        assertEquals("自己", CandidateLearning.topLearned(counts, "zj", setOf("字")))
    }
}
