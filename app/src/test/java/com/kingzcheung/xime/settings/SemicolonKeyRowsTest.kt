package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 微软双拼（ing 在分号上）：26 键第二排补一个分号键；已有分号或排不下时保持原样。 */
class SemicolonKeyRowsTest {
    private val qwerty = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { row -> row.map(Char::toString) }

    @Test fun qwertyGetsASemicolonAfterL() {
        val rows = KeysConfigHelper.withSemicolonKey(qwerty)
        assertEquals(qwerty[1] + ";", rows[1])
        assertEquals(listOf(qwerty[0], qwerty[2]), listOf(rows[0], rows[2]))
        assertEquals(rows, KeysConfigHelper.withSemicolonKey(rows))
    }

    @Test fun fullOrUnusualRowsStayAsTheyAre() {
        val colemak = listOf("qwfpgjluy;", "arstdhneio", "zxcvbkm").map { row -> row.map(Char::toString) }
        assertEquals(colemak, KeysConfigHelper.withSemicolonKey(colemak))
        val honeycomb = listOf("qwerty", "uiopasd", "fghjkl", "zxcvbnm").map { row -> row.map(Char::toString) }
        assertEquals(honeycomb, KeysConfigHelper.withSemicolonKey(honeycomb))
    }

    @Test fun middleRowSemicolonDefaultsOnOnlyForImportedMspy() {
        // 微软双拼已删（只留小鹤）：内置微软 id 不再默认中排分号，跟随统一开关；
        // 导入的 Rime 微软双拼（double_pinyin_mspy）仍默认开启，ing 放到 Shift 时隐藏。
        assertFalse(KeysConfigHelper.hasMiddleRowSemicolon(DoublePinyinScheme.MICROSOFT_ID, semicolonOnShiftSetting = false, qwertySemicolonSetting = false))
        assertTrue(KeysConfigHelper.hasMiddleRowSemicolon(DoublePinyinScheme.MICROSOFT_ID, semicolonOnShiftSetting = false, qwertySemicolonSetting = true))
        assertTrue(KeysConfigHelper.hasMiddleRowSemicolon("double_pinyin_mspy", semicolonOnShiftSetting = false, qwertySemicolonSetting = false))
        assertFalse(KeysConfigHelper.hasMiddleRowSemicolon("double_pinyin_mspy", semicolonOnShiftSetting = true, qwertySemicolonSetting = false))
        assertFalse(KeysConfigHelper.hasMiddleRowSemicolon("double_pinyin_mspy", semicolonOnShiftSetting = true, qwertySemicolonSetting = true))
        // 全拼与小鹤由统一的「中排显示分号键」控制。
        assertFalse(KeysConfigHelper.hasMiddleRowSemicolon("rime_ice", semicolonOnShiftSetting = false, qwertySemicolonSetting = false))
        assertTrue(KeysConfigHelper.hasMiddleRowSemicolon("rime_ice", semicolonOnShiftSetting = false, qwertySemicolonSetting = true))
        assertFalse(KeysConfigHelper.hasMiddleRowSemicolon("double_pinyin_flypy", semicolonOnShiftSetting = false, qwertySemicolonSetting = false))
        assertTrue(KeysConfigHelper.hasMiddleRowSemicolon("double_pinyin_flypy", semicolonOnShiftSetting = false, qwertySemicolonSetting = true))
    }

}
