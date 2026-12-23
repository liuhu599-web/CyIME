package com.kingzcheung.xime.speech

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerFocusTest {
    private val self = floatArrayOf(1f, 0f, 0f)
    @Test fun sameVoiceKept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0.9f, 0.1f, 0f), 32000))
    @Test fun otherVoiceDropped() = assertTrue(SpeakerFocus.isOther(self, floatArrayOf(0f, 1f, 0f), 32000))
    @Test fun borderlineKept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0.45f, 0.89f, 0f), 32000))
    @Test fun selfAt037Kept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0.37f, 0.93f, 0f), 32000)) // 第二十五版本人 0.37 不再被滤
    @Test fun clearlyOtherDropped() = assertTrue(SpeakerFocus.isOther(self, floatArrayOf(0.2f, 0.98f, 0f), 32000))
    // 第十九版：任一窗口像本人就保留整段防丢尾字，中位数低也不删。
    @Test fun medianOtherDropped() = assertFalse(SpeakerFocus.isOtherMedian(self,
        listOf(floatArrayOf(0f, 1f, 0f), floatArrayOf(0.1f, 0.99f, 0f), floatArrayOf(0.9f, 0.1f, 0f)), 48000))
    @Test fun allWindowsOtherDropped() = assertTrue(SpeakerFocus.isOtherMedian(self,
        listOf(floatArrayOf(0f, 1f, 0f), floatArrayOf(0.1f, 0.99f, 0f), floatArrayOf(0.2f, 0.98f, 0f)), 48000))
    @Test fun medianSelfKept() = assertFalse(SpeakerFocus.isOtherMedian(self,
        listOf(floatArrayOf(0.9f, 0.1f, 0f), floatArrayOf(0.8f, 0.2f, 0f), floatArrayOf(0f, 1f, 0f)), 48000))
    @Test fun shortSegmentKept() = assertFalse(SpeakerFocus.isOther(self, floatArrayOf(0f, 1f, 0f), 8000))
    @Test fun oneSecondOtherDropped() = assertTrue(SpeakerFocus.isOther(self, floatArrayOf(0f, 1f, 0f), 16000))
    @Test fun missingPrintKept() {
        assertFalse(SpeakerFocus.isOther(null, floatArrayOf(0f, 1f, 0f), 32000))
        assertFalse(SpeakerFocus.isOther(self, null, 32000))
    }
}
