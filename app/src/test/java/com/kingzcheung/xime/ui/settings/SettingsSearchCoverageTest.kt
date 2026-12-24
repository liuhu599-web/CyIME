package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 门禁（12-08 立、第三十一版删搜索框后照旧）：设置页上的每一行都要在内部跳转表里有一条，
 * 工具栏长按、说明指路才跳得到那一行。
 *
 * 扫 ui/settings 下所有页面源码（[SettingsRowScanner]），每个开关、条目、选择行、带定位的滑条，
 * 标题都必须是跳转表里某一条的标题、定位名或所在组；不用跳到的写进 [SettingsSearchExempt] 并写理由。
 * 新加、改名、合并设置后没同步跳转表，这里直接失败，并列出是哪个文件哪一行。
 */
class SettingsSearchCoverageTest {
    private val rows by lazy {
        val dir = File("src/main/java/com/kingzcheung/xime/ui/settings")
        SettingsRowScanner.scan(dir.listFiles { f -> f.extension == "kt" }!!.associate { it.name to it.readText() })
    }
    private val covered by lazy {
        SettingsSearchIndex.flatMap { listOfNotNull(it.title, it.anchor, it.section) }.toSet()
    }

    @Test fun scannerSeesThePages() {
        // 扫描器坏了（一行都认不出）时这一条先失败，免得下面「全都在跳转表里」是假的。
        assertTrue("只认出 ${rows.size} 行", rows.size > 250)
        val keys = rows.mapNotNull { it.key }.toSet()
        for (k in listOf("候选页笔画按钮", "声调筛选", "点按振动", "工具快捷键", "深色遮罩", "拂动提示")) assertTrue("没认出「$k」", k in keys)
    }

    @Test fun everySettingRowIsInJumpIndex() {
        val missing = rows.filter { it.key != null && it.key !in covered && it.key !in SettingsSearchExempt.rows }
        assertTrue("这些设置不在内部跳转表里，在 SettingsSearch.kt 补一条（不用跳到的写进 SettingsSearchExempt 并写理由）：\n" +
            missing.joinToString("\n"), missing.isEmpty())
    }

    @Test fun everyBuiltTitleIsInJumpIndexOrExplained() {
        val dynamic = rows.filter { it.key == null }
        val unknown = dynamic.filter {
            it.dynamicId !in SettingsSearchExempt.dynamicTitles && it.dynamicId !in SettingsSearchExempt.dynamicReasons
        }
        assertTrue("这些行的标题是拼出来的，在 SettingsSearchExempt 里列出它可能的标题或写明不进跳转表的理由：\n" +
            unknown.joinToString("\n") { it.dynamicId }, unknown.isEmpty())
        val missing = SettingsSearchExempt.dynamicTitles.flatMap { (id, titles) -> titles().filter { it !in covered }.map { "$id → $it" } }
        assertTrue("这些标题不在跳转表里：\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    @Test fun exemptionsAreStillOnThePages() {
        val keys = rows.mapNotNull { it.key }.toSet()
        val ids = rows.filter { it.key == null }.map { it.dynamicId }.toSet()
        val stale = SettingsSearchExempt.rows.keys.filter { it !in keys } +
            (SettingsSearchExempt.dynamicTitles.keys + SettingsSearchExempt.dynamicReasons.keys).filter { it !in ids }
        assertEquals("例外表里这些已经不在页面上了，删掉：", emptyList<String>(), stale)
        val alsoIndexed = SettingsSearchExempt.rows.keys.filter { it in covered }
        assertEquals("例外表里这些其实已经在跳转表里，删掉：", emptyList<String>(), alsoIndexed)
    }

    @Test fun strokeAndToneFiltersAreSeparateRows() {
        // 第三十一版无搜索框：只断言三行是页面上三个独立开关（各一行，不合并成一行）。
        val keys = rows.mapNotNull { it.key }
        for (title in listOf("候选页笔画按钮", "打拼音时划笔画", "声调筛选")) {
            assertEquals(title, 1, keys.count { it == title })
        }
    }
}
