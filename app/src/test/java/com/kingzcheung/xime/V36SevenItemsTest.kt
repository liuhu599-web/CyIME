package com.kingzcheung.xime

import com.kingzcheung.xime.service.CellAbbreviationBoost
import com.kingzcheung.xime.service.EmailSuffixes
import com.kingzcheung.xime.ui.keyboard.PasswordKeyboardLogic
import com.kingzcheung.xime.ui.keyboard.PasswordShift
import com.kingzcheung.xime.ui.keyboard.migrateSrArrowVerticalRepeatMs
import com.kingzcheung.xime.ui.keyboard.srImmediateExitCommits
import com.kingzcheung.xime.ui.keyboard.normalizeSrArrowVerticalRepeatMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 第36版八条：上下连发、取消锁定长按、密码底行逗号、邮箱后缀学习+空格上屏、简拼词库进前五、联想空格必上屏。 */
class V36SevenItemsTest {

    // 1 上下连发 1300/1600/2000 默认 1600；1500→1600、900/1200→1300、选回 1300 不被改。
    @Test fun verticalRepeatTiersAndMigration() {
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(1500))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(1200))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(900))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(null, 900))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(null, 500))
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(null, null))
        assertEquals(1300, normalizeSrArrowVerticalRepeatMs(1300))
        assertEquals(2000, normalizeSrArrowVerticalRepeatMs(2000))
        val prefs = source("ui/keyboard/KeyboardInputPreferences.kt")
        assertTrue(prefs.contains("sr_arrow_vertical_repeat_ms_v3"))
        assertTrue(prefs.contains("val srArrowVerticalRepeatMs: Int = 1600"))
    }

    // 2 取消大写锁定长按 1 秒：锁定点按不取消、长按才取消；英文键盘同规则接线。
    @Test fun capsCancelOnlyByLongPress() {
        assertEquals(PasswordShift.CAPS, PasswordKeyboardLogic.tapShift(PasswordShift.CAPS))
        assertEquals(PasswordShift.OFF, PasswordKeyboardLogic.longShift(PasswordShift.CAPS))
        assertEquals(PasswordShift.CAPS, PasswordKeyboardLogic.longShift(PasswordShift.OFF))
        assertEquals(PasswordShift.SINGLE, PasswordKeyboardLogic.tapShift(PasswordShift.OFF))
        assertEquals(PasswordShift.OFF, PasswordKeyboardLogic.tapShift(PasswordShift.SINGLE))
        val password = source("ui/keyboard/PasswordKeyboardLayout.kt")
        assertTrue(password.contains("PasswordShift.CAPS -> \"已锁定大写\""))
        assertFalse(password.contains("PasswordShift.CAPS -> \"取消大写锁定\""))
        val layout = source("ui/keyboard/KeyboardLayout.kt")
        assertTrue(layout.contains("shiftMode == ShiftMode.CAPS -> \"已锁定大写\""))
        assertTrue(layout.contains("shiftMode == ShiftMode.CAPS -> Unit"))
        // 35版 label 不作 pointerInput key 的修复不回退
        assertFalse(layout.contains(".pointerInput(label,"))
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertFalse(sr.contains(".pointerInput(label,"))
    }

    // 3 密码底行 @ 换半角逗号：逗号空格左、点空格右，@ 走数字 2 长按。
    @Test fun passwordBottomComma() {
        val bottom = PasswordKeyboardLogic.bottomKeys
        assertEquals(
            listOf("symbol", "_", "-", ",", "space", ".", "enter", "back"),
            bottom.map { it.first })
        assertEquals(1.5f, bottom.first { it.first == "," }.second, 0.001f)
        assertEquals(3.5f, bottom.first { it.first == "space" }.second, 0.001f)
        assertEquals("@", PasswordKeyboardLogic.digitLongSymbols["2"])
        val password = source("ui/keyboard/PasswordKeyboardLayout.kt")
        assertTrue(password.contains("face = \",\", label = \"逗号\""))
        assertTrue(password.contains("commitNonLetter(\",\")"))
    }

    // 4 邮箱后缀学习：次数降序、同次数最近优先、未用原序在后；只记域名次数时间。
    @Test fun emailSuffixLearningRank() {
        val usage = mapOf(
            "gmail.com" to EmailSuffixes.Usage(5, 100L),
            "163.com" to EmailSuffixes.Usage(5, 200L),
            "qq.com" to EmailSuffixes.Usage(2, 300L),
        )
        val ranked = EmailSuffixes.rank(EmailSuffixes.DOMAINS, usage)
        assertEquals(listOf("163.com", "gmail.com", "qq.com"), ranked.take(3))
        assertEquals("126.com", ranked[3]) // 未用过保持原序
        // 筛选后同样按学习排
        assertEquals(listOf("163.com", "126.com", "139.com"),
            EmailSuffixes.suggestions("abc@1", usage))
        assertEquals("163.com", EmailSuffixes.suggestions("abc@", usage).first())
        // 存档往返只含域名/次数/时间，名单外域名丢弃
        val text = EmailSuffixes.serializeUsage(usage + ("evil.com" to EmailSuffixes.Usage(9, 9L)))
        assertFalse(text.contains("evil.com"))
        assertEquals(usage, EmailSuffixes.parseUsage(text))
        assertEquals(emptyMap<String, EmailSuffixes.Usage>(), EmailSuffixes.parseUsage("垃圾行"))
    }

    // 5 @ 后念第一后缀、空格上屏第一后缀：念法、空格分支、密码键盘空格、打点取消接线。
    @Test fun emailSuffixAnnounceAndSpaceCommit() {
        assertEquals("艾特qq点com", EmailSuffixes.spoken("qq.com"))
        assertEquals("艾特163点com", EmailSuffixes.spoken("163.com"))
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertTrue(sr.contains("EmailSuffixes.isSuggestionList(associationCandidates)"))
        assertTrue(sr.contains("EmailSuffixes.spoken(first)"))
        val router = source("service/ImeKeyRouter.kt")
        // 空格选后缀排在 pendingEnglish 之前，邮箱框直达路也选第一后缀
        assertTrue(router.indexOf("第36版 @ 后焦点停排第一的邮箱后缀") <
            router.indexOf("} else if (pendingEnglish.isNotEmpty())"))
        assertTrue(router.contains("key == \"space\" && EmailSuffixes.isSuggestionList"))
        assertTrue(router.contains("selectDirectFieldEmailSuffix(0)"))
        // 选后缀计数、打点取消候选
        assertTrue(router.contains("recordEmailSuffix(domain)"))
        assertTrue(router.contains("typedDomain(before)?.contains('.') == true"))
        // 密码键盘空格走服务层空格逻辑（@ 后选后缀、无候选插空格），字母继续筛选
        val password = source("ui/keyboard/PasswordKeyboardLayout.kt")
        assertTrue(password.contains("onTap = { onKeyPress(\"space\") }"))
        val commit = source("service/ImeTextCommit.kt")
        assertTrue(commit.contains("text[0].isLetterOrDigit()"))
        // 符号页邮箱后缀同学习排序
        val symbol = source("ui/keyboard/SymbolKeyboardLayout.kt")
        assertTrue(symbol.contains("EmailSuffixes.rank("))
    }

    // 6 简拼命中词库词进前五不抢第一：已在本页提前、缺失注入、多命中填 2–5、日常第一不变。
    @Test fun cellAbbreviationBoostTopFive() {
        // 日常简拼 my：第一名没有不变，词库词美欧从第 8 位提到第 2 位
        val texts = listOf("没有", "美女", "满意", "贸易", "每月", "命运", "模样", "美欧", "梦游")
        val (boosted, origins) = CellAbbreviationBoost.boostOrder(texts, listOf("美欧"))
        assertEquals("没有", boosted.first())
        assertEquals("美欧", boosted[1])
        assertEquals(7, origins[1])
        assertEquals(texts.toSet(), boosted.toSet())
        // 不在本页注入第 2 位（origin null），第一名不动
        val (injected, injectedOrigins) =
            CellAbbreviationBoost.boostOrder(listOf("我们", "问题", "文化"), listOf("巽风震雷刀"))
        assertEquals(listOf("我们", "巽风震雷刀", "问题", "文化"), injected)
        assertEquals(null, injectedOrigins[1])
        // 多个命中填 2–5 位不溢出，第一名是命中词时不重复占位
        val (multi, _) = CellAbbreviationBoost.boostOrder(
            listOf("第一", "甲", "乙", "丙", "丁", "戊"),
            listOf("词一", "词二", "词三", "词四", "词五"))
        assertEquals(listOf("第一", "词一", "词二", "词三", "词四"), multi.take(5))
        val (firstHit, _) = CellAbbreviationBoost.boostOrder(
            listOf("美欧", "没有", "美女"), listOf("美欧", "梦游"))
        assertEquals(listOf("美欧", "梦游", "没有", "美女"), firstHit)
        // 无命中/已在前五原样
        assertEquals(texts, CellAbbreviationBoost.boostOrder(texts, emptyList()).first)
        assertEquals(listOf("没有", "美欧", "美女"),
            CellAbbreviationBoost.boostOrder(listOf("没有", "美欧", "美女"), listOf("美欧")).first)
        // 索引解析：只收两字以上纯汉字且音节对齐，权重降序
        val entries = CellAbbreviationBoost.parseEntries(sequenceOf(
            "name: cell_x", "...",
            "美欧\tmei ou\t100", "梦游\tmeng you\t50", "单\tdan\t999",
            "English\teng lish\t999", "错位\tcuo\t999", "# 注释",
        ))
        val index = CellAbbreviationBoost.buildIndex(entries)
        assertEquals(listOf("美欧"), index["mo"])
        assertEquals(listOf("梦游"), index["my"])
        // 接线：变换层常选强制第一之后提权，只中文全拼
        val coordinator = source("service/CandidateTransformCoordinator.kt")
        assertTrue(coordinator.contains("withCellAbbreviationBoost(forced, inputText, engineCandidates)"))
        assertTrue(coordinator.contains("InputScheme.PINYIN"))
    }

    // 7 联想空格必上屏：置信门槛执行侧已删，有联想空格走 selectAssociation(0)。
    @Test fun associationSpaceAlwaysCommits() {
        val router = source("service/ImeKeyRouter.kt")
        assertFalse(router.contains("associationSpaceConfident"))
        assertFalse(router.contains("低置信联想按空格"))
        assertTrue(router.contains("第36版取消第33版空格置信门槛"))
        assertTrue(router.contains("withEditor { selectAssociation(0) }"))
        // 生成侧连续联想终止规则不动（PredictionManager 仍有链终止判定）
        val prediction = source("service/PredictionManager.kt")
        assertTrue(prediction.contains("continuesAssociationChain"))
    }

    // 8 字母区照天坦：零停稳抬手立即提交、滑过三键只提交最后一键、滑出不提交、同键不重念。
    @Test fun letterImmediateLiftTiantanStyle() {
        val w = 100; val h = 120
        // 快点按：无 Move、Exit 在键内（哪怕贴边）立即提交，不等 80ms 停稳/120ms 取消窗
        assertTrue(srImmediateExitCommits(50f, 60f, w, h))
        assertTrue(srImmediateExitCommits(2f, 60f, w, h))
        // 滑过三键抬手只提交最后一键：前两键 Exit 坐标已进相邻键（键外），最后一键键内抬手
        val exits = listOf(
            "q" to srImmediateExitCommits(108f, 60f, w, h, msSinceLastMove = 10),
            "w" to srImmediateExitCommits(105f, 60f, w, h, msSinceLastMove = 10),
            "e" to srImmediateExitCommits(50f, 60f, w, h, msSinceLastMove = 10),
        )
        assertEquals(listOf("e"), exits.filter { it.second }.map { it.first })
        // Exit 坐标报键内最后位置的兜底：滑动中贴边 Exit 不提交，停稳 50ms 后抬手提交
        assertFalse(srImmediateExitCommits(97f, 60f, w, h, msSinceLastMove = 10))
        assertTrue(srImmediateExitCommits(97f, 60f, w, h, msSinceLastMove = 200))
        // 滑出键盘区抬手不提交（四边外）
        assertFalse(srImmediateExitCommits(50f, -5f, w, h))
        assertFalse(srImmediateExitCommits(50f, 130f, w, h))
        assertFalse(srImmediateExitCommits(-5f, 60f, w, h))
        assertFalse(srImmediateExitCommits(105f, 60f, w, h, msSinceLastMove = 500))
        // 接线：字母键 immediateLift 零停稳、长按不起任务、Move 不重置停稳；同键停留无新 Enter 不重念
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertTrue(sr.contains("if (!immediateLift && (long != null"))
        assertTrue(sr.contains("if (!immediateLift && change != null"))
        assertTrue(sr.contains("srImmediateExitCommits("))
        val keyButton = source("ui/keyboard/KeyButton.kt")
        assertTrue(keyButton.contains("immediateLift = letterGroup?.length == 1"))
        val password = source("ui/keyboard/PasswordKeyboardLayout.kt")
        assertEquals(3, password.split("immediateLift = true").size - 1)
        // 例外不动：候选 200ms、工具栏停留设置（默认 400）、符号/编辑 80ms、密码数字 2 秒武装
        assertTrue(source("ui/keyboard/CandidateBar.kt").contains("minDwellMs = 200L"))
        assertTrue(source("ui/keyboard/CandidateBar.kt").contains("srToolbarDwellMs"))
        assertTrue(source("ui/keyboard/SymbolKeyboardLayout.kt").contains("minDwellMs = 80L"))
        assertTrue(source("ui/keyboard/EditKeyboardLayout.kt").contains("minDwellMs = 80L"))
        assertTrue(password.contains("longPressOnRelease = true"))
    }

    private fun source(relative: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/kingzcheung/xime/$relative"),
            File("src/main/java/com/kingzcheung/xime/$relative"),
        )
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("找不到源码 $relative（工作目录 ${File(".").absolutePath}）")
    }
}
