package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSelfLearnTest {
    @Test fun correctionWithinWindowLearned() =
        assertTrue(VoiceSelfLearn.shouldLearn("推拿", "我想去推拉店", 1000, 2000, deletedAfterVoice = true))
    @Test fun typingAfterVoiceWithoutDeletionNotLearned() =
        // 第十六版：语音后随手打的词不学，防热词污染。
        assertFalse(VoiceSelfLearn.shouldLearn("推拿", "我想去推拉店", 1000, 2000))
    @Test fun wordAlreadyInVoiceTextNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("推拿", "我想去推拿店", 1000, 2000))
    @Test fun expiredWindowNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("推拿", "推拉", 0, VoiceSelfLearn.WINDOW_MS + 1, deletedAfterVoice = true))
    @Test fun exportImportRoundTrip() {
        val text = VoiceSelfLearn.exportText(listOf("推拿", "天坦读屏", "推拿"))
        assertEquals(listOf("推拿", "天坦读屏"), VoiceSelfLearn.parseImport(text + "拿\nabc\n"))
    }
    @Test fun singleCharNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("拿", "推拉", 1000, 2000))
    @Test fun wordInVoiceTextLearnedAfterDeletion() =
        assertTrue(VoiceSelfLearn.shouldLearn("识别", "语音识别错了", 1000, 2000, deletedAfterVoice = true))
    @Test fun pairFromDeletedWrongWord() {
        assertEquals("推拉" to "推拿", VoiceSelfLearn.pairFor("推拉", "推拿", "我想去推拉店"))
        assertEquals("拉" to "拿", VoiceSelfLearn.pairFor("拉", "拿", "我想去推拉店"))
        // 删了整句再选词对不上，不猜。
        assertEquals(null, VoiceSelfLearn.pairFor("我想去推拉店", "推拿", "我想去推拉店"))
        assertEquals(null, VoiceSelfLearn.pairFor("推拿", "推拿", "我想去推拿店"))
        assertEquals(null, VoiceSelfLearn.pairFor("天坦", "推拿", "我想去推拉店"))
    }
    @Test fun pairExamplesFromUser() {
        // 第十八版用户例子：天坛毒品→天坦读屏（分段选天坦+读屏攒满成对）、候选制→候选字。
        assertEquals("天坛毒品" to "天坦读屏", VoiceSelfLearn.pairFor("天坛毒品", "天坦读屏", "天坛毒品"))
        assertEquals("候选制" to "候选字", VoiceSelfLearn.pairFor("候选制", "候选字", "候选制"))
        assertEquals("制" to "字", VoiceSelfLearn.pairFor("制", "字", "候选制"))
    }
    @Test fun commonSinglePairNotLearnedOrImported() {
        // 第二十一版：是→自 污染后每次说「是」都变「自」，高频单字对一律不学不导入。
        assertEquals(null, VoiceSelfLearn.pairFor("是", "自", "是不是"))
        assertEquals(null, VoiceSelfLearn.pairFor("自", "是", "自己"))
        assertEquals("制" to "字", VoiceSelfLearn.pairFor("制", "字", "候选制"))
        assertEquals(listOf("制" to "字"),
            VoiceSelfLearn.parseImportPairs("是→自\n自→是\n制→字\n"))
        // 互逆对两条都丢。
        assertEquals(emptyList<Pair<String, String>>(),
            VoiceSelfLearn.safePairs(listOf("推拉" to "推拿", "推拿" to "推拉")))
    }
    @Test fun exportImportPairsRoundTrip() {
        val text = VoiceSelfLearn.exportText(listOf("推拿"), listOf("推拉" to "推拿"))
        assertEquals(listOf("推拉" to "推拿"), VoiceSelfLearn.parseImportPairs(text))
        assertEquals(listOf("推拿"), VoiceSelfLearn.parseImport(text))
    }
}
