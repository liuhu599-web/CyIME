package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.*
import org.junit.Test

class CursorGesturePolicyTest {
    @Test fun spaceHoldIsAlwaysVoiceWhateverWasStored() {
        // 第二十七版长按空格三选一删、固定按住说话：旧存值移动光标/连续空格一律不算，
        // 键盘滑动移光标旧选择也不恢复长按移光标。
        for (gesture in CursorGestureMode.entries) for (hold in SpaceHoldAction.entries) {
            val prefs = KeyboardInputPreferences(spaceHold = hold, cursorGesture = gesture)
            assertEquals("$gesture + $hold", SpaceHoldAction.VOICE_TOGGLE, prefs.effectiveSpaceHold)
            assertEquals(200L, prefs.spaceHoldDelayMs)
        }
    }
    @Test fun changingCursorSurfaceNeverChangesSpaceHold() {
        val voice = KeyboardInputPreferences(spaceHold = SpaceHoldAction.VOICE_TOGGLE)
        for (gesture in CursorGestureMode.entries)
            assertEquals(SpaceHoldAction.VOICE_TOGGLE, voice.copy(cursorGesture = gesture).effectiveSpaceHold)
    }
}
