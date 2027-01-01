package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置说明统一短版（用户 2027-01-02：开关简短说明干啥的即可）：短的原样，长的按分句取，不截半句。 */
class SettingsShortDetailTest {

    @Test fun shortDetailStaysAsIs() {
        assertEquals("有新版本时提示，不自动下载", shortSettingsDetail("有新版本时提示，不自动下载"))
        assertEquals("", shortSettingsDetail("  "))
    }

    @Test fun exampleParentheticalDroppedStatusKept() {
        assertEquals(
            "直接辅助 · 双拼两码后直接敲 1–2 键形码；不显示「辅」键",
            shortSettingsDetail("直接辅助 · 双拼两码后直接敲 1–2 键形码（如 xnld），切回全拼自动停用，不显示「辅」键"),
        )
        assertEquals(
            "全拼打完拼音直接接两码形码，只认拼音里不会出现的两码",
            shortSettingsDetail(
                "全拼打完拼音直接接两码形码（如 xiaold → 小），只认拼音里不会出现的两码（ld、nz 可以，zh、an 会当拼音）；" +
                    "完整拼音照常，和简拼撞码时常用词仍排前（xiaold 也是「小老弟」），不显示「辅」键",
            ),
        )
    }

    @Test fun privacyClauseKeptEvenWhenLater() {
        assertEquals(
            "日志仅记录键盘功能的使用情况、错误信息和所在应用；无痕模式和密码框中不记录",
            shortSettingsDetail(
                "日志仅记录键盘功能的使用情况、错误信息和所在应用。" +
                    "输入内容会在记录前替换为字数标记（如“〔3字〕”）。无痕模式和密码框中不记录。日志保存在本机，发送前可预览。",
            ),
        )
        assertEquals(
            "只在本机计数，不记录输入内容，不联网。密码框和无痕模式不计数",
            shortSettingsDetail("只在本机计数，不记录输入内容，不联网。密码框和无痕模式不计数。卸载重装前在「备份与恢复」导出备份，统计会一起带走，恢复时合并。"),
        )
    }

    @Test fun warningAndNonExampleParentheticalKept() {
        assertEquals(
            "删除词库后不能恢复（不会删你自己的词库）；请先导出备份再继续操作确认",
            shortSettingsDetail("删除词库后不能恢复（不会删你自己的词库），请先导出备份再继续操作确认"),
        )
        assertEquals(
            "关着：模型下载、更新、同步全不联网；要下载模型先打开本页这个开关",
            shortSettingsDetail("关着：模型下载、更新、同步全不联网；要下载模型先打开本页这个开关，下完在本页关掉"),
        )
    }

    @Test fun listedJumpKept() {
        assertEquals(
            "长按可在同一语言里排序；语言的先后和默认组合在「语言与方案」里改",
            shortSettingsDetail("长按可在同一语言里排序；语言的先后和默认组合在「语言与方案」里改。", jumps = listOf("语言与方案")),
        )
    }

    @Test fun danglingClauseCompleted() {
        assertEquals(
            "候选栏中没有所需文字时，可点击键盘菜单中的「错词反馈」记录当前句子",
            shortSettingsDetail("候选栏中没有所需文字时，可点击键盘菜单中的「错词反馈」记录当前句子。"),
        )
    }

    @Test fun singleClauseWithNumbersKeptWhole() {
        val detail = "配合分号键、「辅」键或实体键盘 ` 引导输入 1–5（或右手对称 6–9、0）按声调筛字"
        assertEquals(detail, shortSettingsDetail(detail))
    }

    @Test fun numericClauseKept() {
        assertEquals(
            "打开后候选顺序随使用慢慢改变，常用词会排到前面来；停顿超过 5 秒不计时",
            shortSettingsDetail("打开后候选顺序随使用慢慢改变，常用词会排到前面来。停顿超过 5 秒不计时。后面还有一大段说明文字继续写下去凑长度。"),
        )
    }

    @Test fun aboutHelpLinesAreShortAndCoverKeyGestures() {
        assertTrue(ABOUT_HELP_LINES.all { it.length <= 32 })
        val help = ABOUT_HELP_LINES.joinToString("\n")
        listOf("半屏", "全屏", "空格", "上滑取消", "候选", "剪贴板", "联网").forEach {
            assertTrue("帮助缺「$it」", it in help)
        }
        assertTrue(ABOUT_PRIVACY_LINES.all { it.length <= 32 })
        val privacy = ABOUT_PRIVACY_LINES.joinToString("\n")
        listOf("本机", "联网开关默认关", "备份", "脱敏").forEach {
            assertTrue("隐私缺「$it」", it in privacy)
        }
    }
}
