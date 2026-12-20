package com.kingzcheung.xime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** 第八版自定义工具栏（照天坦）：可选、排序、最多 6 个，池里只放读屏版有的。 */
class SrToolbarCustomizeTest {
    @Test fun keepsChosenOrderAndCapsAtSix() {
        val ids = listOf("clipboard", "settings", "edit", "clear_all", "sms_code", "phrases", "ocr")
        assertEquals(ids.take(6), ToolbarButton.normalizeToolbarIds(ids))
    }

    @Test fun dropsButtonsOutsidePool() {
        assertEquals(listOf("clipboard", "edit"),
            ToolbarButton.normalizeToolbarIds(listOf("emoji", "clipboard", "voice", "edit", "glass")))
    }

    @Test fun fallsBackToDefaultWhenEmpty() {
        assertEquals(ToolbarButton.DEFAULT_VISIBLE.map { it.id },
            ToolbarButton.normalizeToolbarIds(emptyList()))
    }
}
