package com.kingzcheung.xime.speech

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerFocusTest {
    private val self = floatArrayOf(1f, 0f, 0f)
    @Test fun sameVoiceKept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0.9f, 0.1f, 0f), 32000))
    @Test fun otherVoiceDropped() = assertTrue(SpeakerFocus.isOther(self, floatArrayOf(0f, 1f, 0f), 32000))
    @Test fun borderlineKept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0.35f, 0.94f, 0f), 32000))
    @Test fun shortSegmentKept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0f, 1f, 0f), 8000))
    @Test fun missingPrintKept() {
        assertFalse(SpeakerFocus.isOther(null, floatArrayOf(0f, 1f, 0f), 32000))
        assertFalse(SpeakerFocus.isOther(self, null, 32000))
    }
}
