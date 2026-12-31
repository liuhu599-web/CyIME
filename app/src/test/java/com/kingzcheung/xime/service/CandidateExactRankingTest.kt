package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateExactRankingTest {

    private fun texts(result: CandidateTransformResult?) = result?.candidates?.map { it.text }

    @Test fun completeSyllableCompletionDemotedAfterExact() {
        // 用户截图：打 gu 引擎把 guo 的「国」放第一，精确 gu 的骨、古、顾应排前面。
        val engine = listOf(
            RimeCandidate("国", "guo"), RimeCandidate("骨", "gu"), RimeCandidate("古", "gu"),
            RimeCandidate("顾", "gu"), RimeCandidate("国家", "guo jia"), RimeCandidate("姑", "gu"),
        )
        val result = CandidateExactRanking.apply(null, "gu", engine)
        assertEquals(listOf("骨", "古", "顾", "姑", "国", "国家"), texts(result))
        // actions 保留引擎下标映射，选词不串位。
        assertEquals(listOf(1, 2, 3, 5, 0, 4),
            result!!.actions.map { it.engineIndex })
    }

    @Test fun ziExactBeatsCompletionWord() {
        val engine = listOf(
            RimeCandidate("自己", "zi ji"), RimeCandidate("字", "zi"), RimeCandidate("自", "zi"),
        )
        assertEquals(listOf("字", "自", "自己"),
            texts(CandidateExactRanking.apply(null, "zi", engine)))
    }

    @Test fun incompleteCodeKeepsEngineOrder() {
        // 没打满音节（g、guoj）补全正是要的，不重排。
        val engine = listOf(RimeCandidate("国", "guo"), RimeCandidate("骨", "gu"))
        assertNull(CandidateExactRanking.apply(null, "g", engine))
        assertFalse(CandidateExactRanking.isCompleteSyllables("guoj"))
        assertFalse(CandidateExactRanking.isCompleteSyllables("zj"))
        assertTrue(CandidateExactRanking.isCompleteSyllables("gu"))
        assertTrue(CandidateExactRanking.isCompleteSyllables("liu"))
        assertTrue(CandidateExactRanking.isCompleteSyllables("guojia"))
    }

    @Test fun digitLongStringNotPrefixCompleted() {
        // 用户截图：打 liu 冒出账号长串。滤掉；精确汉字顺序不动；打全整串照常出现。
        val engine = listOf(
            RimeCandidate("刘", "liu"), RimeCandidate("六", "liu"), RimeCandidate("留", "liu"),
            RimeCandidate("liuguohong838146518", ""),
        )
        assertEquals(listOf("刘", "六", "留"),
            texts(CandidateExactRanking.apply(null, "liu", engine)))
        val full = listOf(RimeCandidate("liuguohong838146518", ""), RimeCandidate("刘", "liu"))
        assertNull(CandidateExactRanking.apply(null, "liuguohong838146518", full))
        // 纯英文词补全不滤，短的字母数字混合不滤。
        val english = listOf(RimeCandidate("刘", "liu"), RimeCandidate("liuxing", ""))
        assertNull(CandidateExactRanking.apply(null, "liu", english))
    }

    @Test fun unknownCommentNotDemoted() {
        // 注释为空/对不上输入（短语、插件候选）保持原位，不误伤。
        val engine = listOf(
            RimeCandidate("短语", ""), RimeCandidate("国", "guo"), RimeCandidate("骨", "gu"),
        )
        assertEquals(listOf("短语", "骨", "国"),
            texts(CandidateExactRanking.apply(null, "gu", engine)))
    }

    @Test fun emptyCommentDemotedByReadingTable() {
        // 真机注释被引擎清空：靠读音表判，国 guó 降后，骨 gǔ/gú、古 gǔ 精确在前，国家 guójia 降后。
        val readings = mapOf(
            "国" to "guó", "骨" to "gǔ/gú", "古" to "gǔ", "顾" to "gù",
            "姑" to "gū", "家" to "jiā", "行" to "xíng/háng", "哈" to "hā", "绿" to "lǜ",
        )
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        val engine = listOf(
            RimeCandidate("国", ""), RimeCandidate("谷", ""), RimeCandidate("骨", ""),
            RimeCandidate("古", ""), RimeCandidate("国家", ""), RimeCandidate("姑", ""),
        )
        // 谷读音表模拟里没有：未知保持原位不误伤，其余精确在前补全在后。
        assertEquals(listOf("谷", "骨", "古", "姑", "国", "国家"),
            texts(CandidateExactRanking.apply(null, "gu", engine, lookup)))
        // 多音字：打 ha 时行 háng 是补全降后；打 hang 时行是精确不动。
        val ha = listOf(RimeCandidate("行", ""), RimeCandidate("哈", ""))
        assertEquals(listOf("哈", "行"), texts(CandidateExactRanking.apply(null, "ha", ha, lookup)))
        assertNull(CandidateExactRanking.apply(null, "hang",
            listOf(RimeCandidate("行", ""), RimeCandidate("哈", "")), lookup))
        // ü 写 v：打 lv 绿是精确；打 l 不是完整音节不重排。
        assertNull(CandidateExactRanking.apply(null, "lv",
            listOf(RimeCandidate("绿", ""), RimeCandidate("哈", "")), lookup))
    }

    @Test fun alreadyExactFirstUnchanged() {
        val engine = listOf(RimeCandidate("骨", "gu"), RimeCandidate("古", "gu"))
        assertNull(CandidateExactRanking.apply(null, "gu", engine))
    }
}
