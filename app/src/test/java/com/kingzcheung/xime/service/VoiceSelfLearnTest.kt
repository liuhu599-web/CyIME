package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSelfLearnTest {
    @Test fun correctionWithinWindowLearned() =
        assertTrue(VoiceSelfLearn.shouldLearn("推拿", "我想去推拉店", 1000, 2000))
    @Test fun wordAlreadyInVoiceTextNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("推拿", "我想去推拿店", 1000, 2000))
    @Test fun expiredWindowNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("推拿", "推拉", 0, VoiceSelfLearn.WINDOW_MS + 1))
    @Test fun singleCharNotLearned() =
        assertFalse(VoiceSelfLearn.shouldLearn("拿", "推拉", 1000, 2000))
}
