package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * 读屏版已删打字统计入口（视觉统计、还记数据）：首页「智能」组不再放这一行，
 * 内部跳转表里也不再有「打字统计」条目，免得旧指路跳到不存在的入口。
 * （TypingStatsSmartRow 函数本体是死代码，未在首页调用。）
 */
class TypingStatsEntryTest {
    private val main = File("src/main/java/com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt").readText()

    @Test fun smartSectionNoLongerShowsTheTypingStatsSwitch() {
        val smart = main.substringAfter("searchKey = \"智能\"").substringBefore("R.string.section_system")
        assertFalse("智能组里不该再有打字统计一行", smart.contains("TypingStatsSmartRow("))
        assertFalse(SettingsSearchIndex.any { it.title == "打字统计" })
    }
}
