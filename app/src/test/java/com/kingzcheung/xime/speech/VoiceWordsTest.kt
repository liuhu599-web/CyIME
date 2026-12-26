package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWordsTest {
    /** 只认得「我们」「其中」「原神」三个词的词组模型。 */
    private val model = object : WordLanguageModel {
        val words = listOf("我们" to -5.6, "其中" to -10.4, "原神" to -13.2)
        override fun id(text: String) = words.indexOfFirst { it.first == text }
        override fun unigram(id: Int) = words[id].second
        override fun bigram(history: Int, word: Int) = 0.0
        override fun trigram(history2: Int, history: Int, word: Int) = 0.0
    }

    @Test fun commonWordsAndNonHanzi_areLeftOut_userWordsFirst() {
        val got = VoiceWords.select(
            sequenceOf("我们", "烟绯", "原神", "其中", "a卡", "丹", "七个字的长词啊", "丹恒"),
            sequenceOf("丹恒", "刻晴", "其中"), model)
        assertEquals(listOf("烟绯" to true, "原神" to true, "丹恒" to true, "刻晴" to false), got.map { it.text to it.user })
    }

    @Test fun correctedWords_commonFilteredAndCapped() {
        // 第十六版质量优先：纠错词恢复常见词筛选、封顶，防热词污染所有模型。
        val got = VoiceWords.select(sequenceOf("烟绯"), emptySequence(), model, sequenceOf("我们", "原神"))
        assertEquals(listOf("原神" to true, "烟绯" to true), got.map { it.text to it.user })
    }

    @Test fun withoutModel_onlyShapeAndLimitsApply() {
        val user = (0 until VoiceWords.MAX_USER + 5).map { "词" + ('一' + it % 20) + ('甲' + it / 20) }.asSequence()
        val got = VoiceWords.select(user + sequenceOf("我们"), emptySequence(), null)
        assertEquals(VoiceWords.MAX_USER, got.size)
        assertTrue(got.all { it.user })
    }

    @Test fun transducerHotwords_spaceSeparatedCharsWithScore() {
        val text = VoiceWords.transducerHotwords(listOf(VoiceWords.Word("烟绯", true), VoiceWords.Word("刻晴", false)))
        assertEquals("烟 绯 :2.0\n刻 晴 :1.5", text)
    }

    @Test fun learnedWords_recentFirst_needTwoCommits() {
        val rows = sequenceOf(
            "# Rime user dictionary",
            "yan fei\t烟绯\tc=5 d=1.2 t=300",
            "ke qing\t刻晴\tc=2 d=1 t=900",
            "wo men\t我们\tc=40 d=3 t=900",
            "dan heng\t丹恒\tc=1 d=1 t=1000",
            "a\t啊\tc=9 d=1 t=1000",
            "ni hao shi jie a\t你好世界啊啊啊\tc=3 d=1 t=1000",
            "yan fei\t烟绯\tc=-1 d=0 t=100",
        )
        assertEquals(listOf("我们", "刻晴", "烟绯"), VoiceWords.learnedWords(rows))
    }

    @Test fun cellWords_skipHeader_sortByWeight() {
        val lines = sequenceOf("# 注释", "---", "name: x", "...", "安柏\tan bo\t600", "可莉\tke li\t3750", "Q版\tq ban\t9999", "", "迪卢克\tdi lu ke")
        assertEquals(listOf("可莉", "安柏", "迪卢克"), VoiceWords.cellWords(lines))
        assertEquals(listOf("可莉"), VoiceWords.cellWords(sequenceOf("可莉\tke li\t1")))
    }

    @Test fun shadowScore_pureScelWord_staysBelowC() {
        // 纯下载词库词：18 + 中性权重 6 = 24 分（两字），不进 C 档。
        val report = VoiceWords.shadowScore(listOf(
            VoiceWords.ScoreCandidate("烟绯", VoiceWords.ScoreSource.CELL,
                weightPoints = 6.0, dictCount = 1, dictIndex = 0, code = "yanfei")), null)
        assertTrue(report.a.isEmpty() && report.b.isEmpty() && report.c.isEmpty())
        // 池计数必须真实填：词进了池只是未达40分，不能报池空。
        assertEquals(1, report.pool); assertEquals(1, report.cellPool)
        assertEquals(1, report.belowThreshold); assertEquals(0, report.commonExcluded)
    }

    @Test fun shadowScore_typedTwice_entersC_typedFiveRecent_entersB() {
        val c = VoiceWords.shadowScore(listOf(
            VoiceWords.ScoreCandidate("烟绯", VoiceWords.ScoreSource.CELL, commits = 2,
                weightPoints = 6.0, dictCount = 1, dictIndex = 0, code = "yanfei")), null)
        assertEquals(listOf("烟绯"), c.c.map { it.text })
        val b = VoiceWords.shadowScore(listOf(
            VoiceWords.ScoreCandidate("烟绯", VoiceWords.ScoreSource.CELL, commits = 5,
                recentDays = 0.0, weightPoints = 6.0, dictCount = 1, dictIndex = 0,
                code = "yanfei")), null)
        assertEquals(listOf("烟绯"), b.b.map { it.text })
    }

    @Test fun shadowScore_corrected_entersA_commonExcludedUnlessTypedFive() {
        val report = VoiceWords.shadowScore(listOf(
            VoiceWords.ScoreCandidate("原神", VoiceWords.ScoreSource.CORRECTED, code = "yuanshen"),
            VoiceWords.ScoreCandidate("我们", VoiceWords.ScoreSource.CELL, commits = 2,
                weightPoints = 12.0, dictCount = 3, dictIndex = 0, code = "women"),
            VoiceWords.ScoreCandidate("其中", VoiceWords.ScoreSource.CELL, commits = 5,
                weightPoints = 12.0, dictCount = 3, dictIndex = 0, code = "qizhong"),
        ), model)
        assertEquals(listOf("原神"), report.a.map { it.text })
        assertTrue(report.b.none { it.text == "我们" } && report.c.none { it.text == "我们" })
        // 常见词选过 5 次豁免，但封顶 B 档。
        assertEquals(listOf("其中"), report.b.map { it.text })
        assertEquals(3, report.pool); assertEquals(1, report.correctedPool)
        assertEquals(2, report.cellPool); assertEquals(1, report.commonExcluded)
    }

    @Test fun shadowScore_homophoneCluster_keepsTopTwo() {
        val words = listOf("烟绯", "颜飞", "言非").mapIndexed { i, w ->
            VoiceWords.ScoreCandidate(w, VoiceWords.ScoreSource.CELL, commits = 10 - i * 3,
                weightPoints = 12.0, dictCount = 3, dictIndex = 0, code = "yanfei")
        }
        val report = VoiceWords.shadowScore(words, null)
        val kept = report.a + report.b + report.c
        assertEquals(2, kept.size)
        assertTrue(kept.none { it.text == "言非" })
    }

    @Test fun shadowScore_ownThreeChars_firstTier_cellCappedSecondTier() {
        val report = VoiceWords.shadowScore(listOf(
            VoiceWords.ScoreCandidate("通达信", VoiceWords.ScoreSource.OWN, code = "tongdaxin"),
            VoiceWords.ScoreCandidate("烟绯", VoiceWords.ScoreSource.CELL, commits = 20,
                recentDays = 0.0, weightPoints = 12.0, dictCount = 3, dictIndex = 0, code = "yanfei"),
        ), null)
        assertEquals(listOf("通达信"), report.a.map { it.text })
        assertEquals(listOf("烟绯"), report.b.map { it.text })
    }

    @Test fun selectScored_tierWeights() {
        val (words, _) = VoiceWords.selectScored(listOf(
            VoiceWords.ScoreCandidate("原神", VoiceWords.ScoreSource.CORRECTED, code = "yuanshen"),
            VoiceWords.ScoreCandidate("烟绯", VoiceWords.ScoreSource.CELL, commits = 2,
                weightPoints = 6.0, dictCount = 1, dictIndex = 0, code = "yanfei"),
        ), null)
        val a = words.first { it.text == "原神" }
        val c = words.first { it.text == "烟绯" }
        assertEquals(2.0f, a.xasrScore); assertEquals(3.0f, a.svLambda)
        assertEquals(1.0f, c.xasrScore); assertEquals(1.2f, c.svLambda)
    }
}
