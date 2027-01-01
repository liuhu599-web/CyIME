package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.settings.LayoutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 布局手势开关是普通入口：可排列；只在适用的布局出现，状态取自当前设置。 */
class LayoutGestureMenuItemsTest {
    private val prefs = KeyboardInputPreferences(t9FlickLetters = true, fourteenLetterSwipe = false,
        kanaDirectionHints = true, flickDirectionDisc = false, glideTyping = true)

    private fun shown(kind: LayoutKind) = ToolbarButton.LAYOUT_GESTURES.filter { it.appliesTo(kind) }

    @Test fun eachLayoutShowsOnlyItsOwnToggles() {
        // 滑行开关已移出布局手势组：各布局只剩自己的开关，26 键没有。
        assertEquals(listOf(ToolbarButton.T9_FLICK, ToolbarButton.FLICK_DISC), shown(LayoutKind.T9))
        assertEquals(listOf(ToolbarButton.FOURTEEN_SWIPE, ToolbarButton.FLICK_DISC), shown(LayoutKind.MERGED))
        assertEquals(listOf(ToolbarButton.KANA_HINTS, ToolbarButton.FLICK_DISC), shown(LayoutKind.KANA_KEYPAD))
        assertEquals(emptyList<ToolbarButton>(), shown(LayoutKind.ALPHABETIC))
        for (kind in listOf(LayoutKind.HANDWRITING, LayoutKind.NUMBER, LayoutKind.STROKE_KEYPAD))
            assertTrue(shown(kind).isEmpty())
    }

    @Test fun stateFollowsSettings() {
        assertEquals(listOf(true, false, true, false), ToolbarButton.LAYOUT_GESTURES.map { it.gestureOn(prefs) })
        assertEquals(listOf("flick_direction_disc_v2", "flick_direction_disc"), ToolbarButton.FLICK_DISC.gestureKeys())
    }



    @Test fun nineKeyGlideOwnsDirectionalDragsAndRestoresPreviousFlickSetting() {
        val glide = prefs.copy(t9GlideTyping = true, cursorGesture = CursorGestureMode.NONE)
        assertEquals(false, ToolbarButton.T9_FLICK.gestureOn(glide))
        assertEquals(SlideKeyboard.T9 to KeySlide.KEY_LETTERS, ToolbarButton.T9_FLICK.keySlideTarget())
        assertTrue(ToolbarButton.T9_FLICK.gestureOn(glide.copy(t9GlideTyping = false)))
    }

    @Test fun arrangeableTogglesInDefaultMenuBeforeArrange() {
        // 第八版自定义工具栏池只放读屏版有的，布局手势开关不在池里，但仍是开关类。
        assertTrue(ToolbarButton.LAYOUT_GESTURES.all { it in ToolbarButton.TOGGLES })
        val menu = QuickActionLayout.defaultMenu(emptyList())
        assertEquals(ToolbarButton.ARRANGE.id, menu.last())
        assertEquals(ToolbarButton.LAYOUT_GESTURES.map { it.id }, menu.dropLast(1).takeLast(4))
    }
}
