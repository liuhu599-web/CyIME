package com.kingzcheung.xime.service

import android.app.Application
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.SettingsPreferences
import java.util.concurrent.locks.LockSupport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class PickAndSpaceEditorTest {
    private fun nextKey(previous: Long): Long {
        if (previous != 0L) {
            val deadline = previous + 50_000_000L
            val sleep = deadline - System.nanoTime() - 18_000_000L
            if (sleep > 0) LockSupport.parkNanos(sleep)
            while (System.nanoTime() < deadline) Thread.yield()
        }
        return System.nanoTime()
    }

    @Test fun englishCompletionAndNextWordsStayOff() = runBlocking<Unit> {
        // 英文单词补全与「英文下一词」已删、旧值强制关：打 tha 不再出 thank 联想，
        // 手打空格照旧只是空格，不接下一词。
        val app = ApplicationProvider.getApplicationContext<Application>()
        SettingsPreferences.getPrefsPublic(app).edit()
            .putBoolean(EnglishNextWords.PREF_KEY, true)
            .putBoolean(EnglishAutoSpace.PREF_KEY, false).commit()
        assertFalse(EnglishNextWords.isEnabled(app))
        val editor = EditText(app)
        editor.setText("I ")
        editor.setSelection(2)
        val connection = requireNotNull(editor.onCreateInputConnection(EditorInfo()))
        val manager = PredictionManager(app, this, {})
        var state = CandidateState()
        var last = 0L
        for (letter in "tha") {
            last = nextKey(last)
            state = requireNotNull(commitEnglishLetter(state, letter.toString(), false, { true }) {
                connection.commitText(it, 1)
            })
            state = state.copy(associationCandidates = manager.getEnglishAssociations(state.pendingEnglishText, 20))
        }
        assertTrue(state.associationCandidates.toString(),
            state.associationCandidates.none { it == "thank" })
        assertTrue(connection.commitText(" ", 1))
        assertEquals("I tha ", editor.text.toString())
    }

}
