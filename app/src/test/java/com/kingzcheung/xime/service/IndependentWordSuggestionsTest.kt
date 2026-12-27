package com.kingzcheung.xime.service

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.settings.PersonalDictManager
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class IndependentWordSuggestionsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = SettingsPreferences.getPrefsPublic(app)

    @After fun release() {
        AssociationManager.release()
    }

    @Test fun chinesePredictionInheritsLegacyChoiceButEnglishCompletionIsForcedOff() {
        // 第二十七版「英文补全建议」入口删、旧值强制关；中文上屏联想照旧继承旧开关。
        for (old in listOf(null, false, true)) {
            prefs.edit().clear().commit()
            old?.let { prefs.edit().putBoolean(SettingsPreferences.KEY_SMART_PREDICTION_ENABLED, it).commit() }
            val initial = old ?: true
            assertEquals(initial, SettingsPreferences.isSmartPredictionEnabled(app))
            assertFalse(SettingsPreferences.isDirectWordCompletionEnabled(app))
            SettingsPreferences.setSmartPredictionEnabled(app, !initial)
            assertFalse(SettingsPreferences.isDirectWordCompletionEnabled(app))
            SettingsPreferences.setDirectWordCompletionEnabled(app, true)
            SettingsPreferences.setSmartPredictionEnabled(app, initial)
            assertFalse(SettingsPreferences.isDirectWordCompletionEnabled(app))
            assertEquals(old != null, prefs.contains(SettingsPreferences.KEY_SMART_PREDICTION_ENABLED))
        }
        prefs.edit().clear().putBoolean("english_completion_enabled", false).commit()
        assertTrue(SettingsPreferences.isSmartPredictionEnabled(app))
        assertFalse(SettingsPreferences.isDirectWordCompletionEnabled(app))
    }

    @Test fun chineseAndExactPhraseFollowTheirSwitchesEnglishPrefixAndNextAreForcedOff() = runBlocking<Unit> {
        // 英文前缀补全与英文下一词第二十七版都已删、强制关，不随旧开关变。
        val phrase = PersonalDictManager.getCustomPhraseFile(app)
        phrase.parentFile!!.mkdirs()
        phrase.writeText("测试Alpha2\thel\t9\n")
        val manager = PredictionManager(app, this, {})
        val both = listOf(false, true)
        for (chinese in both) for (prefix in both) for (next in both) for (shortcut in both) {
            SettingsPreferences.setSmartPredictionEnabled(app, chinese)
            SettingsPreferences.setDirectWordCompletionEnabled(app, prefix)
            prefs.edit().putBoolean(EnglishNextWords.PREF_KEY, next).commit()
            EnglishPhrases.setEnabled(app, shortcut)
            AssociationManager.release()
            val letterCandidates = manager.getEnglishAssociations("hel", 20)
            assertFalse("hello" in letterCandidates)
            assertEquals(shortcut, letterCandidates.firstOrNull() == "测试Alpha2")
            assertEquals(chinese, manager.getChineseAssociations("明天", 5).isNotEmpty())
            assertFalse(EnglishNextWords.isEnabled(app))
        }
    }
}
