package com.kingzcheung.xime.service

import com.kingzcheung.xime.speech.SpeakerFocus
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
    @Test fun candidateExportParseRoundTrip() {
        val parsed = CandidateLearning.parseImport("候选:t\t天\t3\n候选:l\t刘\t2\n")
        assertEquals(2, parsed.size)
        assertEquals(Triple("t", "天", 3), parsed[0])
    }
    @Test fun speakerBestWindowKeepsSelfSegment() {
        val self = floatArrayOf(1f, 0f)
        // 窗口相似度约 0.9 / 0.1 / 0.1：中位数低但有本人证据，保留防丢尾字
        val windows = listOf(floatArrayOf(0.9f, 0.4359f), floatArrayOf(0.1f, 0.995f),
            floatArrayOf(0.1f, 0.995f))
        assertFalse(SpeakerFocus.isOtherMedian(self, windows, 48000))
        val other = listOf(floatArrayOf(0.1f, 0.995f), floatArrayOf(0.2f, 0.98f))
        assertTrue(SpeakerFocus.isOtherMedian(self, other, 48000))
    }
}
