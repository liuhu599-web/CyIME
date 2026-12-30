package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import org.junit.Assert.*
import org.junit.Test

class CandidateSelectionSourceTest {
    @Test fun supplementaryCharactersConsumeOneSyllableInT9() {
        assertEquals(0, null.t9CandidateLength())
        assertEquals(1, "𪚥".t9CandidateLength())
        assertEquals(2, "𬜯村".t9CandidateLength())
        assertEquals(2, "卡箍".t9CandidateLength())
    }

    @Test fun tappingTheSameItemSurvivesUnrelatedCandidateUpdatesOnlyInTheSameRevision() {
        val before = CandidateState(candidates = listOf("你", "泥"), candidateComments = listOf("ni", "ni"),
            inputText = "ni", engineRevision = 7)
        val after = before.copy(candidates = listOf("你", "尼"))
        assertTrue(before.stillOffers(after, 0, null))
        assertFalse(before.stillOffers(after, 1, null))
        assertFalse(before.stillOffers(after.copy(engineRevision = 8), 0, null))
        assertFalse(before.stillOffers(after.copy(inputText = "nin"), 0, null))
        assertFalse(before.stillOffers(after.copy(candidateComments = listOf("other")), 0, null))
    }
    @Test fun appendAndSuggestionRefreshKeepExistingTapIdentityButReorderDoesNot() {
        val original = CandidateState(candidates = listOf("是", "时"), inputText = "74", engineRevision = 7,
            expandedCandidates = listOf(RimeCandidate("是", "shi")))
        assertTrue(original.hasSameSelectionSource(original.copy(associationCandidates = listOf("好的"))))
        assertTrue(original.hasSameSelectionSource(original.copy(expandedCandidates = original.expandedCandidates + RimeCandidate("时", "shi"))))
        assertFalse(original.hasSameSelectionSource(original.copy(engineRevision = 8)))
        assertFalse(original.hasSameSelectionSource(original.copy(candidates = listOf("时", "是"))))
        assertFalse(original.hasSameSelectionSource(original.copy(expandedCandidates = listOf(RimeCandidate("时", "shi")))))
    }
    @Test fun expandedListClearedByRefreshDoesNotDropQueuedSelection() {
        // 联想用完再打字母：展开列表刚拉全量就点选，组合刷新把展开列表清掉，
        // 引擎修订与编码没变时已入队的全局选词不能被丢掉。
        val expanded = RimeCandidate("你", "ni")
        val before = CandidateState(candidates = listOf("你", "泥"), inputText = "ni", engineRevision = 7,
            expandedCandidates = listOf(expanded), expandedCandidatesLoaded = true)
        val cleared = before.copy(expandedCandidates = emptyList(), expandedCandidatesLoaded = false)
        assertTrue(before.stillOffers(cleared, 0, expanded))
        assertFalse(before.stillOffers(cleared.copy(engineRevision = 8), 0, expanded))
        assertFalse(before.stillOffers(cleared.copy(inputText = "nin"), 0, expanded))
    }
}
