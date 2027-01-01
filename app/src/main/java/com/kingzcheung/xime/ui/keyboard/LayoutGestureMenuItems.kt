package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.settings.LayoutKind
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 布局手势开关（[ToolbarButton.LAYOUT_GESTURES]）和普通入口一样可在「排列」里隐藏、排序；
 * 只在适用的布局出现（排列页同样只列出当前键盘会出现的）；这里决定适用布局、开关状态和存储键。
 */
internal fun ToolbarButton.appliesTo(kind: LayoutKind): Boolean = when (this) {
    ToolbarButton.T9_FLICK -> kind == LayoutKind.T9
    ToolbarButton.FOURTEEN_SWIPE -> kind == LayoutKind.MERGED
    ToolbarButton.KANA_HINTS -> kind == LayoutKind.KANA_KEYPAD
    ToolbarButton.FLICK_DISC -> kind in setOf(LayoutKind.T9, LayoutKind.MERGED, LayoutKind.KANA_KEYPAD)
    else -> true
}

internal fun ToolbarButton.gestureOn(prefs: KeyboardInputPreferences, chinese: Boolean = false, nine: Boolean = false): Boolean = when (this) {
    ToolbarButton.T9_FLICK -> prefs.t9FlickLettersActive
    ToolbarButton.FOURTEEN_SWIPE -> prefs.fourteenLetterSwipeActive
    ToolbarButton.KANA_HINTS -> prefs.kanaDirectionHints
    ToolbarButton.FLICK_DISC -> prefs.flickDirectionDisc
    else -> false
}

/**
 * 不归「键上滑动」管的开关的存储键（旧键随新键一起写，保持读取兼容）。
 * 拂动、左右选字母走 [keySlideTarget]，只存 key_slide_* 一份，这里不列（12-14 查重复）。
 */
internal fun ToolbarButton.gestureKeys(): List<String> = when (this) {
    ToolbarButton.KANA_HINTS -> listOf("kana_direction_hints")
    ToolbarButton.FLICK_DISC -> listOf("flick_direction_disc_v2", "flick_direction_disc")
    else -> emptyList()
}

/** 菜单里拂动、左右选字母两个开关就是当前键盘「键上滑动」的一项（12-13）：管哪个键盘、哪一项。 */
internal fun ToolbarButton.keySlideTarget(chinese: Boolean = false, nine: Boolean = false): Pair<SlideKeyboard, KeySlide>? = when (this) {
    ToolbarButton.T9_FLICK -> SlideKeyboard.T9 to KeySlide.KEY_LETTERS
    ToolbarButton.FOURTEEN_SWIPE -> SlideKeyboard.MERGED to KeySlide.KEY_LETTERS
    else -> null
}

/**
 * 拂动、左右选字母：读存着的设置，只改这一个键盘的「键上滑动」（开 = 加上它、冲突的关掉，关 = 拿掉它，一样不剩退回角标），
 * 别的键盘不动，没有锁。
 * 其余开关只改这一项的键，避免用整份偏好覆盖其他设置刚写入的值。
 */
internal fun ToolbarButton.flipGesture(context: Context, prefs: KeyboardInputPreferences, chinese: Boolean = false, nine: Boolean = false) {
    keySlideTarget(chinese, nine)?.let { (keyboard, slide) ->
        val stored = KeyboardInputPreferences.read(context)
        stored.toggleKeySlide(keyboard, slide, slide !in stored.keySlides[keyboard]).save(context)
        return
    }
    val next = !gestureOn(prefs, chinese, nine)
    val edit = SettingsPreferences.getPrefsPublic(context).edit()
    gestureKeys().forEach { edit.putBoolean(it, next) }
    edit.apply()
}
