package com.kingzcheung.xime.util

import com.kingzcheung.xime.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileLoggerTest {
    private val previousEnabled = FileLogger.isVerboseLoggingEnabled()

    @After fun restoreLogging() {
        FileLogger.setVerboseLoggingEnabled(previousEnabled)
    }

    @Test fun disabledVerboseLoggingDoesNotEvaluateHotPathMessages() {
        FileLogger.setVerboseLoggingEnabled(false)
        var evaluations = 0
        repeat(1_000) {
            FileLogger.i("FileLoggerTest") {
                evaluations++
                "T9 diagnostic $it"
            }
        }
        assertEquals(0, evaluations)
    }

    @Test fun diagnosticGateFollowsToggleInAnyBuild() {
        // 第二十版：正式包开「记录日志」排查日志也要写，门槛不能再看 BuildConfig.DEBUG。
        FileLogger.setVerboseLoggingEnabled(true)
        assertTrue(FileLogger.isDiagnosticLoggingEnabled())
        FileLogger.setVerboseLoggingEnabled(false)
        assertFalse(FileLogger.isDiagnosticLoggingEnabled())
    }

    @Test fun explicitEnableEvaluatesMessagesOnlyInDebugBuilds() {
        FileLogger.setVerboseLoggingEnabled(true)
        var evaluations = 0
        FileLogger.i("FileLoggerTest") {
            evaluations++
            "Enabled diagnostic"
        }
        assertEquals(if (BuildConfig.DEBUG) 1 else 0, evaluations)
    }
}
