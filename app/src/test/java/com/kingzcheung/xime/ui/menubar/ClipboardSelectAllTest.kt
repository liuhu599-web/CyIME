package com.kingzcheung.xime.ui.menubar

import org.junit.Assert.assertEquals
import org.junit.Test

/** 第二十九版真列表：多选只有一个全选圈，选当前标签全部记录；再点只取消这一批。 */
class ClipboardSelectAllTest {
    @Test fun togglingSelectAllLeavesHandPickedOthersAlone() {
        val recent = setOf("text:2", "text:3")
        // Some records picked by hand outside this tab: select-all here keeps them.
        val picked = toggleClipboardSection(setOf("text:1", "text:2"), recent)
        assertEquals(setOf("text:1", "text:2", "text:3"), picked)
        // Tapping it again clears only that section.
        assertEquals(setOf("text:1"), toggleClipboardSection(picked, recent))
        // An empty section changes nothing.
        assertEquals(setOf("text:2"), toggleClipboardSection(setOf("text:2"), emptySet()))
    }
}
