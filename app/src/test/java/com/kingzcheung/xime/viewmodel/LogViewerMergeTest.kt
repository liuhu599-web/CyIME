package com.kingzcheung.xime.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class LogViewerMergeTest {
    @Test fun mergesMainAndAsrByTimestamp() {
        val main = listOf(
            "2026-12-22 20:18:40.861 [I] SpeechRecognitionManager: Starting",
            "2026-12-22 20:18:44.002 [I] SpeechRecognitionManager: Microphone level speech=-41.5dBFS")
        val asr = listOf(
            "2026-12-22 20:18:42.000 [I] SpeakerFocus: median=0.5 filtered=false")
        assertEquals(listOf(main[0], asr[0], main[1]),
            LogViewerViewModel.mergeLogLines(main, asr))
    }
}
