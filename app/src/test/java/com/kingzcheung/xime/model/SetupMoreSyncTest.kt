package com.kingzcheung.xime.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.SpaceHoldAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 引导页已删；还活着的几项（角标方向、取消键、语音标点）引导写入与设置页读取仍是同一处。
 * 已删/强制的几项（退格直接删字、只清空光标前、长按空格三选一）写什么都读回强制值。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class SetupMoreSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun moreConfigWritesWhatSettingsPagesRead() {
        val from = SetupGuide.readMoreChoices(context)
        val to = from.copy(reverseSwipe = !from.reverseSwipe,
            cancelButton = !from.cancelButton, autoPunctuation = !from.autoPunctuation)
        SetupGuide.applyMore(context, from, to)
        val keys = KeyboardInputPreferences.read(context)
        assertEquals(to.reverseSwipe, keys.reverseSymbolSwipe)
        assertEquals(to.cancelButton, SettingsPreferences.shouldShowCandidateCancelButton(context))
        assertEquals(to.autoPunctuation, SettingsPreferences.isSttAutoPunctuation(context))
        assertEquals(to, SetupGuide.readMoreChoices(context))
    }

    @Test fun deletedChoicesReadBackForcedValues() {
        val from = SetupGuide.readMoreChoices(context)
        val to = from.copy(deleteSkipsAssociation = true, clearBeforeCursorOnly = true,
            spaceHold = SpaceHoldAction.CURSOR)
        SetupGuide.applyMore(context, from, to)
        assertFalse(SettingsPreferences.isDeleteSkipsAssociation(context))
        assertFalse(KeyboardInputPreferences.read(context).clearBeforeCursorOnly)
        assertEquals(SpaceHoldAction.VOICE_TOGGLE, KeyboardInputPreferences.read(context).effectiveSpaceHold)
        val back = SetupGuide.readMoreChoices(context)
        assertFalse(back.deleteSkipsAssociation)
        assertFalse(back.clearBeforeCursorOnly)
        assertEquals(SpaceHoldAction.VOICE_TOGGLE, back.spaceHold)
    }

    @Test fun settingsPageChangesShowUpHere() {
        val before = SetupGuide.readMoreChoices(context)
        SettingsPreferences.setShowCandidateCancelButton(context, !before.cancelButton)
        KeyboardInputPreferences.read(context).copy(reverseSymbolSwipe = !before.reverseSwipe).save(context)
        val after = SetupGuide.readMoreChoices(context)
        assertEquals(!before.cancelButton, after.cancelButton)
        assertEquals(!before.reverseSwipe, after.reverseSwipe)
    }
}
