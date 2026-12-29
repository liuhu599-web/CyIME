package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenSessionTest {
    @Test fun settingDefaultOpensFullscreenAndToolbarToggleIsSessionOnly() {
        // 设置常驻开：键盘打开就是全屏；工具栏切半屏只改本次会话，收起重开恢复全屏。
        val session = FullscreenSession(settingDefault = true)
        assertTrue(session.current)
        assertFalse(session.toggle())
        assertTrue(session.reopen())
    }

    @Test fun settingDefaultHalfAndToolbarToggleDoesNotPersist() {
        // 设置常驻关（默认半屏）：工具栏切全屏只本次有效，重开恢复半屏。
        val session = FullscreenSession(settingDefault = false)
        assertFalse(session.current)
        assertTrue(session.toggle())
        assertFalse(session.reopen())
    }
}
