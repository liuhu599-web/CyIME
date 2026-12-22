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
    @Test fun exportImportPairsRoundTrip() {
        val text = VoiceSelfLearn.exportText(listOf("推拿"), listOf("推拉" to "推拿"))
        assertEquals(listOf("推拉" to "推拿"), VoiceSelfLearn.parseImportPairs(text))
        assertEquals(listOf("推拿"), VoiceSelfLearn.parseImport(text))
    }
}
