package com.kingzcheung.xime

import com.kingzcheung.xime.clipboard.clipboardShowsInCandidateBar
import com.kingzcheung.xime.data.SymbolData
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.MainType
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.PanelType
import com.kingzcheung.xime.ui.keyboard.PasswordKeyboardLogic
import com.kingzcheung.xime.ui.keyboard.PasswordShift
import com.kingzcheung.xime.ui.keyboard.SR_CAPS_LOCK_LONG_PRESS_MS
import com.kingzcheung.xime.ui.keyboard.SR_LONG_PRESS_INITIAL_MS
import com.kingzcheung.xime.ui.keyboard.SR_VERTICAL_LONG_PRESS_INITIAL_MS
import com.kingzcheung.xime.ui.keyboard.migrateSrArrowHorizontalRepeatMs
import com.kingzcheung.xime.ui.keyboard.migrateSrArrowVerticalRepeatMs
import com.kingzcheung.xime.ui.keyboard.migrateSrToolbarDwellMs
import com.kingzcheung.xime.viewmodel.KeyboardShiftState
import com.kingzcheung.xime.viewmodel.ShiftMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 第34版六条：上下左右连发拆分、锁定长按 1000、锁定直写、取消复制浮窗、密码键盘、工具栏停留改档。 */
class V34PasswordKeyboardTest {

    // 1 编辑方向键：上下首发 1000 连发 500/700/900 默认 900；左右首发 600 连发 300/400/500 默认 400。
    @Test fun arrowRepeatMigrationAndInitialDelays() {
        assertEquals(1000L, SR_VERTICAL_LONG_PRESS_INITIAL_MS)
        assertEquals(600L, SR_LONG_PRESS_INITIAL_MS)
        // 旧统一存档落左右
        assertEquals(300, migrateSrArrowHorizontalRepeatMs(300))
        assertEquals(400, migrateSrArrowHorizontalRepeatMs(400))
        assertEquals(500, migrateSrArrowHorizontalRepeatMs(500))
        assertEquals(400, migrateSrArrowHorizontalRepeatMs(null))
        // 第36版上下放慢 1300/1600/2000 默认 1600：v2 900/1200→1300、1500→1600、无存档→1600
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(null))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(900))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(1200))
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(1500))
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(400))
    }

    // 6 工具栏停留默认 400 档位 300/400/600，旧存档 800→600、600→600、400→400。
    @Test fun toolbarDwellMigration() {
        assertEquals(400, migrateSrToolbarDwellMs(null))
        assertEquals(400, migrateSrToolbarDwellMs(400))
        assertEquals(600, migrateSrToolbarDwellMs(600))
        assertEquals(600, migrateSrToolbarDwellMs(800))
        assertEquals(300, migrateSrToolbarDwellMs(300))
    }

    // 2 大小写锁定长按至少 1000ms；单次大写只大写下一个字母，数字符号不消耗。
    @Test fun capsLockThresholdAndSingleNotConsumedByDigits() {
        assertEquals(1000L, SR_CAPS_LOCK_LONG_PRESS_MS)
        // 密码键盘状态机
        assertEquals(PasswordShift.SINGLE, PasswordKeyboardLogic.tapShift(PasswordShift.OFF))
        assertEquals(PasswordShift.OFF, PasswordKeyboardLogic.tapShift(PasswordShift.SINGLE))
        assertEquals(PasswordShift.CAPS, PasswordKeyboardLogic.longShift(PasswordShift.OFF))
        assertEquals(PasswordShift.CAPS, PasswordKeyboardLogic.tapShift(PasswordShift.CAPS)) // 第36版锁定点按不取消
        // 先点大写、打数字、再打字母：字母仍大写，之后回小写
        var state = PasswordKeyboardLogic.tapShift(PasswordShift.OFF)
        state = PasswordKeyboardLogic.applyNonLetter(state)
        val (text, next) = PasswordKeyboardLogic.applyLetter(state, "a")
        assertEquals("A", text)
        assertEquals(PasswordShift.OFF, next)
        // 锁定后字母持续大写
        val (locked, still) = PasswordKeyboardLogic.applyLetter(PasswordShift.CAPS, "b")
        assertEquals("B", locked)
        assertEquals(PasswordShift.CAPS, still)
        // 英文键盘 Shift 状态机同口径：数字不消耗单次大写，字母消耗
        val shift = KeyboardShiftState()
        shift.singleTap()
        assertEquals(ShiftMode.SINGLE, shift.mode.value)
        shift.onCharacterTyped(isLetter = false)
        assertEquals(ShiftMode.SINGLE, shift.mode.value)
        shift.onCharacterTyped(isLetter = true)
        assertEquals(ShiftMode.OFF, shift.mode.value)
    }

    // 4 读屏模式取消复制浮窗，只进剪贴板；普通模式保留。
    @Test fun clipboardFloatSuppressedInScreenReaderMode() {
        assertFalse(clipboardShowsInCandidateBar(showInBar = true, screenReaderTyping = true))
        assertTrue(clipboardShowsInCandidateBar(showInBar = true, screenReaderTyping = false))
        assertFalse(clipboardShowsInCandidateBar(showInBar = false, screenReaderTyping = false))
    }

    // 5 密码键盘布局权重与底行顺序：第36版逗号空格左、点空格右，返回底右（@ 走数字 2 长按）。
    @Test fun passwordLayoutWeightsAndBottomOrder() {
        assertEquals(0.8f, PasswordKeyboardLogic.DIGIT_ROW_HEIGHT_WEIGHT, 0.001f)
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), PasswordKeyboardLogic.digits)
        assertEquals("!", PasswordKeyboardLogic.digitLongSymbols["1"])
        assertEquals("@", PasswordKeyboardLogic.digitLongSymbols["2"])
        assertEquals(")", PasswordKeyboardLogic.digitLongSymbols["0"])
        val bottom = PasswordKeyboardLogic.bottomKeys
        assertEquals(listOf("symbol", "_", "-", ",", "space", ".", "enter", "back"), bottom.map { it.first })
        assertEquals(15f, bottom.sumOf { it.second.toDouble() }.toFloat(), 0.001f)
        assertEquals(2f, bottom.first { it.first == "symbol" }.second, 0.001f)
        assertEquals(1.5f, bottom.first { it.first == "," }.second, 0.001f)
        assertEquals(3.5f, bottom.first { it.first == "space" }.second, 0.001f)
        assertEquals(1.5f, bottom.first { it.first == "." }.second, 0.001f)
        assertEquals(2f, bottom.last().second, 0.001f)
        // 逗号在空格左、点在空格右
        val ids = bottom.map { it.first }
        assertTrue(ids.indexOf(",") < ids.indexOf("space"))
        assertTrue(ids.indexOf(".") > ids.indexOf("space"))
        // 返回清锁定
        assertEquals(PasswordShift.OFF, PasswordKeyboardLogic.resetOnReturn())
    }

    // 5 符号补五个全角形进中页（＼－．＜＞＾，其中脱字符全角形）。
    @Test fun fullWidthSymbolsCompleted() {
        val chinese = SymbolData.categories.first { it.name == "中" }.symbols
        listOf("＼", "－", "．", "＜", "＞", "＾").forEach {
            assertTrue("中页缺 $it", it in chinese)
        }
    }

    // 3/5 入口与直写接线源码门禁：无拼音左键「密码」、有拼音分词、锁定直写、符号返回回密码键盘。
    @Test fun passwordEntryAndDirectCommitWiring() {
        val layout = source("ui/keyboard/KeyboardLayout.kt")
        assertTrue(layout.contains("passwordEntry = srMergedSplitKey"))
        assertTrue(layout.contains("passwordEntry -> \"密码\""))
        assertTrue(layout.contains("onKeyPress(\"password_keyboard\")"))
        // 有拼音长按只分词不锁定：splitLabel 时不挂长按锁定
        assertTrue(layout.contains("if (splitLabel || passwordEntry || tapKey != null) null"))
        assertTrue(layout.contains("longPressInitialMs = SR_CAPS_LOCK_LONG_PRESS_MS"))
        val view = source("ui/keyboard/KeyboardView.kt")
        assertTrue(view.contains("key == \"password_keyboard\""))
        assertTrue(view.contains("viewModel.enterPanel(PanelType.PASSWORD)"))
        assertTrue(view.contains("PanelType.PASSWORD -> PasswordKeyboardLayout("))
        // 锁定状态字母直写大写不进 Rime
        assertTrue(view.contains("ShiftMode.CAPS ->\n                                    callbacks.onCommitPasswordText?.invoke(key.uppercase())") ||
            view.contains("callbacks.onCommitPasswordText?.invoke(key.uppercase())"))
        val vm = source("viewmodel/KeyboardViewModel.kt")
        assertTrue(vm.contains("behindIsPassword"))
        val commit = source("service/ImeTextCommit.kt")
        assertTrue(commit.contains("fun commitPasswordText"))
        assertTrue(commit.contains("commitTextSilently(text, isSensitive = true)"))
        // 密码页是面板型，返回回打字键盘
        val page = KeyboardPage.Panel(PanelType.PASSWORD, MainType.FULL)
        assertEquals(PanelType.PASSWORD, page.type)
        assertEquals(MainType.FULL, page.returnTo)
        assertTrue(OverlayRoute.Symbol is OverlayRoute)
    }

    // 1/6 设置页两行与档位源码门禁。
    @Test fun settingsRowsAndTiers() {
        val settings = source("ui/settings/InputExperienceSettings.kt")
        assertTrue(settings.contains("编辑上下连发速度"))
        assertTrue(settings.contains("编辑左右连发速度"))
        assertTrue(settings.contains("Triple(2000, \"慢速\", \"2000 毫秒\")"))
        assertTrue(settings.contains("Triple(300, \"快速\", \"300 毫秒\"), Triple(400, \"中速\", \"400 毫秒\"), Triple(600, \"慢速\", \"600 毫秒\")"))
        val edit = source("ui/keyboard/EditKeyboardLayout.kt")
        assertTrue(edit.contains("srArrowVerticalRepeatMs"))
        assertTrue(edit.contains("SR_VERTICAL_LONG_PRESS_INITIAL_MS"))
        // 清除全部至少 800 不变
        val bar = source("ui/keyboard/CandidateBar.kt")
        assertTrue(bar.contains("maxOf(LocalKeyboardInputPreferences.current.srToolbarDwellMs.toLong(), 800L)"))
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
