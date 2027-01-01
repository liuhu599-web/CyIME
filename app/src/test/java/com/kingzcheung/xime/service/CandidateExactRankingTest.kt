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

    @Test fun haiUnrelatedSyllablesSinkBelowExact() {
        // 用户截图：打 hai 混着是/时/石（shi）、好（hao）。精确 hai 先排完，
        // 好是一字母纠错、还是是补全，排精确之后；shi 不相关沉底但不滤除。
        val readings = mapOf(
            "是" to "shì", "还" to "hái/huán", "时" to "shí", "海" to "hǎi",
            "石" to "shí/dàn", "好" to "hǎo/hào", "孩" to "hái",
        )
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        val engine = listOf(
            RimeCandidate("是", ""), RimeCandidate("还", ""), RimeCandidate("时", ""),
            RimeCandidate("海", ""), RimeCandidate("石", ""), RimeCandidate("好", ""),
            RimeCandidate("孩", ""), RimeCandidate("还是", ""),
        )
        val result = CandidateExactRanking.apply(null, "hai", engine, lookup)
        assertEquals(listOf("还", "海", "孩", "好", "还是", "是", "时", "石"), texts(result))
        assertEquals(listOf(1, 3, 6, 5, 7, 0, 2, 4), result!!.actions.map { it.engineIndex })
    }

    @Test fun baiUnrelatedSyllablesSinkBelowExact() {
        // 用户截图：打 bai 混着还（hai）、包/保（bao），都是一字母纠错，
        // 排精确 bai 之后、不夹在中间；不相关 shi 沉到最后。
        val readings = mapOf(
            "包" to "bāo", "白" to "bái", "还" to "hái/huán", "百" to "bǎi",
            "保" to "bǎo", "摆" to "bǎi", "是" to "shì",
        )
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        val engine = listOf(
            RimeCandidate("包", ""), RimeCandidate("白", ""), RimeCandidate("还", ""),
            RimeCandidate("百", ""), RimeCandidate("保", ""), RimeCandidate("摆", ""),
            RimeCandidate("是", ""),
        )
        assertEquals(listOf("白", "百", "摆", "包", "还", "保", "是"),
            texts(CandidateExactRanking.apply(null, "bai", engine, lookup)))
        // 无读音表时退回注释判据，结论一致。
        val commented = listOf(
            RimeCandidate("是", "shi"), RimeCandidate("还", "hai"), RimeCandidate("好", "hao"),
        )
        assertEquals(listOf("还", "好", "是"),
            texts(CandidateExactRanking.apply(null, "hai", commented)))
    }

    @Test fun fuzzySyllableKeptAfterExactBeforeUnrelated() {
        // 模糊音正当候选不沉底：打 zi 知（zhi）排精确字/自之后、不相关是（shi）之前；
        // 打 xin 星（xing）同理。
        val readings = mapOf(
            "知" to "zhī", "字" to "zì", "是" to "shì", "自" to "zì",
            "星" to "xīng", "心" to "xīn", "新" to "xīn",
        )
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        assertEquals(listOf("字", "自", "知", "是"),
            texts(CandidateExactRanking.apply(null, "zi",
                listOf(RimeCandidate("知", ""), RimeCandidate("字", ""),
                    RimeCandidate("是", ""), RimeCandidate("自", "")), lookup)))
        assertEquals(listOf("心", "新", "星"),
            texts(CandidateExactRanking.apply(null, "xin",
                listOf(RimeCandidate("星", ""), RimeCandidate("心", ""),
                    RimeCandidate("新", "")), lookup)))
    }

    @Test fun protectedAndUnknownCandidatesNotSunk() {
        // 插件/通讯录/常选注入（非引擎动作）、协调器保护名单、读音未知都不沉底。
        val readings = mapOf("好" to "hǎo", "还" to "hái", "是" to "shì", "海" to "hǎi")
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        val plugin = CandidateTransformResult(
            listOf(RimeCandidate("好", ""), RimeCandidate("还", ""), RimeCandidate("是", "")),
            listOf(CandidateAction.plugin("好"), CandidateAction.engine(0), CandidateAction.engine(1)),
        )
        assertEquals(listOf("好", "还", "是"),
            texts(CandidateExactRanking.apply(plugin, "hai", emptyList(), lookup)))
        val contact = CandidateTransformResult(
            listOf(RimeCandidate("是", ""), RimeCandidate("海", ""), RimeCandidate("好", "")),
            listOf(CandidateAction.contact("是"), CandidateAction.engine(0), CandidateAction.engine(1)),
        )
        assertEquals(listOf("是", "海", "好"),
            texts(CandidateExactRanking.apply(contact, "hai", emptyList(), lookup)))
        // 常选强制第一的引擎候选靠保护名单留位。
        val engine = listOf(RimeCandidate("是", ""), RimeCandidate("好", ""), RimeCandidate("还", ""))
        assertEquals(listOf("好", "还", "是"),
            texts(CandidateExactRanking.apply(null, "hai", engine, lookup, setOf("好"))))
        // 读音表查不到、注释也不是拼音：未知保留原位。
        val unknown = listOf(
            RimeCandidate("短语", "phrase"), RimeCandidate("还", ""), RimeCandidate("是", ""),
        )
        assertEquals(listOf("短语", "还", "是"),
            texts(CandidateExactRanking.apply(null, "hai", unknown, lookup)))
    }

    @Test fun multiCharPhraseTiersByWholeReading() {
        // 多字词组按整词读音拼写判：国家精确、国家人补全、关系/国（读音短于输入）沉底。
        val readings = mapOf(
            "关" to "guān", "系" to "xì", "国" to "guó", "家" to "jiā",
            "人" to "rén", "郭" to "guō", "嘉" to "jiā",
        )
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        val engine = listOf(
            RimeCandidate("关系", ""), RimeCandidate("国家", ""), RimeCandidate("国", ""),
            RimeCandidate("国家人", ""), RimeCandidate("郭嘉", ""),
        )
        assertEquals(listOf("国家", "郭嘉", "国家人", "关系", "国"),
            texts(CandidateExactRanking.apply(null, "guojia", engine, lookup)))
    }

    @Test fun lvExactBeatsNearAndUnrelated() {
        // lv 旧例不回归：绿精确第一，路（lu）一字母纠错居中，哈（ha）不相关沉底。
        val readings = mapOf("哈" to "hā", "路" to "lù", "绿" to "lǜ")
        val lookup = { cp: Int -> readings[String(Character.toChars(cp))] }
        val engine = listOf(RimeCandidate("哈", ""), RimeCandidate("路", ""), RimeCandidate("绿", ""))
        assertEquals(listOf("绿", "路", "哈"),
            texts(CandidateExactRanking.apply(null, "lv", engine, lookup)))
    }
}
