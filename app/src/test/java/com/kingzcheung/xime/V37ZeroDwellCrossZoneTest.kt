package com.kingzcheung.xime

import com.kingzcheung.xime.ui.keyboard.SrHoverCoordinator
import com.kingzcheung.xime.ui.keyboard.SrHoverExitOutcome
import com.kingzcheung.xime.ui.keyboard.resolveSrHoverExit
import com.kingzcheung.xime.ui.keyboard.srImmediateExitCommits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 第37版全键盘天坦式零停稳跨区滑动抬手激活：字母↔工具栏↔候选↔编辑/符号面板
 * 手指不抬跨区，旧键不误触发、最后键抬手只触发一次；长按阈值不变；
 * 编辑上下滑到抬手立即移一行、按住首发1000连发1600、滑走停连发不补步、
 * 连发后原地抬手不额外移一行。协调器/结算为纯逻辑，跨区序列在此全覆盖。
 */
class V37ZeroDwellCrossZoneTest {

    private fun tap(c: SrHoverCoordinator, id: Long, inside: Boolean = true) =
        resolveSrHoverExit(c, id, inside, longFired = false, longPressOnce = false,
            hasLongRelease = false, hasLongEnd = false)

    // 跨区顺序一：旧键 Exit 先到且坐标已在键外（字母→工具栏），不触发；新键抬手触发。
    @Test fun crossZoneOldExitFirstOutside() {
        val c = SrHoverCoordinator()
        val letter = 1L; val toolbar = 2L
        assertTrue(c.entered(letter))
        assertEquals(SrHoverExitOutcome.NONE, tap(c, letter, inside = false))
        assertTrue(c.entered(toolbar))
        assertEquals(SrHoverExitOutcome.TAP, tap(c, toolbar))
        // 抬手只触发一次：重复 Exit 不再触发
        assertEquals(SrHoverExitOutcome.NONE, tap(c, toolbar))
    }

    // 跨区顺序二：新键 Enter 先到、旧键 Exit 迟到且坐标被报成键内（工具栏→候选、
    // 候选→字母、主键盘→编辑面板键、面板→工具栏同理），旧键一律不触发。
    @Test fun crossZoneNewEnterFirstLateOldExit() {
        val zones = listOf(10L to 20L, 20L to 30L, 30L to 10L, 10L to 40L, 40L to 20L)
        for ((old, new) in zones) {
            val c = SrHoverCoordinator()
            assertTrue(c.entered(old))
            assertTrue(c.entered(new))
            assertEquals(SrHoverExitOutcome.NONE, tap(c, old, inside = true))
            assertEquals(SrHoverExitOutcome.TAP, tap(c, new))
        }
    }

    // 快速滑过三键只触发最后键；滑出键盘四边抬手不触发。
    @Test fun slideOverOnlyLastAndSlideOutNone() {
        val c = SrHoverCoordinator()
        assertTrue(c.entered(1L)); assertTrue(c.entered(2L)); assertTrue(c.entered(3L))
        assertEquals(SrHoverExitOutcome.NONE, tap(c, 1L))
        assertEquals(SrHoverExitOutcome.NONE, tap(c, 2L))
        assertEquals(SrHoverExitOutcome.TAP, tap(c, 3L))
        val w = 100; val h = 50
        assertFalse(srImmediateExitCommits(-1f, 25f, w, h))
        assertFalse(srImmediateExitCommits(101f, 25f, w, h))
        assertFalse(srImmediateExitCommits(50f, -1f, w, h))
        assertFalse(srImmediateExitCommits(50f, 51f, w, h))
        val c2 = SrHoverCoordinator()
        assertTrue(c2.entered(9L))
        assertEquals(SrHoverExitOutcome.NONE, tap(c2, 9L, inside = false))
    }

    // 同键重复 Enter 不重念不重启：返回 false 且不取消已登记长按；换键才取消旧长按。
    @Test fun repeatEnterNoRestartAndChangeCancelsLongPress() {
        val c = SrHoverCoordinator()
        var cancelled = 0
        assertTrue(c.entered(1L))
        c.setCancel(1L) { cancelled++ }
        assertFalse(c.entered(1L))
        assertEquals(0, cancelled)
        assertTrue(c.entered(2L))
        assertEquals(1, cancelled)
        // 迟到登记（已非当前键）立即取消，防旧长按在新键上触发
        var staleCancelled = 0
        c.setCancel(1L) { staleCancelled++ }
        assertEquals(1, staleCancelled)
    }

    // 长按武装（密码数字满2秒）键内抬手执行、滑开取消；
    // 连发（删除/方向）键内抬手只报落点、滑开不报不补步；
    // 长按单次已触发抬手不补点按；短按仍点按。
    @Test fun longPressArmedRepeatAndOnceOutcomes() {
        fun resolve(inside: Boolean, fired: Boolean, once: Boolean,
                    release: Boolean = false, end: Boolean = false): SrHoverExitOutcome {
            val c = SrHoverCoordinator(); c.entered(1L)
            return resolveSrHoverExit(c, 1L, inside, fired, once, release, end)
        }
        assertEquals(SrHoverExitOutcome.LONG_RELEASE,
            resolve(inside = true, fired = true, once = true, release = true))
        assertEquals(SrHoverExitOutcome.NONE,
            resolve(inside = false, fired = true, once = true, release = true))
        assertEquals(SrHoverExitOutcome.LONG_END,
            resolve(inside = true, fired = true, once = false, end = true))
        assertEquals(SrHoverExitOutcome.NONE,
            resolve(inside = false, fired = true, once = false, end = true))
        assertEquals(SrHoverExitOutcome.NONE,
            resolve(inside = true, fired = true, once = true))
        assertEquals(SrHoverExitOutcome.TAP,
            resolve(inside = true, fired = false, once = false, end = true))
        // 连发中滑到别键：新键 Enter 取消连发计时，旧键迟到 Exit 即使键内也不报落点不补步
        val c = SrHoverCoordinator()
        var repeatCancelled = 0
        assertTrue(c.entered(1L))
        c.setCancel(1L) { repeatCancelled++ }
        assertTrue(c.entered(2L))
        assertEquals(1, repeatCancelled)
        assertEquals(SrHoverExitOutcome.NONE,
            resolveSrHoverExit(c, 1L, true, longFired = true, longPressOnce = false,
                hasLongRelease = false, hasLongEnd = true))
        assertEquals(SrHoverExitOutcome.TAP, tap(c, 2L))
    }

    // 方向性贴边：从底边滑入工具栏（向上移动）后底边附近快速抬手触发；
    // 向上滑出顶边不触发；候选向下滑到字母：旧键底边滑出不触发，新键顶边附近抬手触发。
    @Test fun directionalEdgeCrossZone() {
        val w = 100; val h = 50
        assertTrue(srImmediateExitCommits(50f, 48f, w, h, msSinceLastMove = 10, moveDy = -8f))
        assertFalse(srImmediateExitCommits(50f, 2f, w, h, msSinceLastMove = 10, moveDy = -8f))
        assertFalse(srImmediateExitCommits(50f, 48f, w, h, msSinceLastMove = 10, moveDy = 8f))
        assertTrue(srImmediateExitCommits(50f, 2f, w, h, msSinceLastMove = 10, moveDy = 8f))
        // 停稳后贴边抬手照常触发；审核测试版删无方向贴边兜底，无方向贴边也触发
        assertTrue(srImmediateExitCommits(50f, 48f, w, h, msSinceLastMove = 200, moveDy = 8f))
        assertTrue(srImmediateExitCommits(50f, 48f, w, h, msSinceLastMove = 10))
        // 最右边展开按钮：从左摸到右边缘顺手抬起放行（allowRightEdgeCommit），
        // 中间键同情形仍按向右滑出不触发；越界抬手两种都不触发。
        assertFalse(srImmediateExitCommits(97f, 25f, w, h, msSinceLastMove = 10, moveDx = 8f))
        assertTrue(srImmediateExitCommits(97f, 25f, w, h, msSinceLastMove = 10, moveDx = 8f,
            allowRightEdgeCommit = true))
        // 最小修复右边缘容差：展开滑到头擦出右界 16px 内、左界 4px 内抬手仍展开；
        // 擦出更多或上下越界不触发；中间键越界照旧不触发。
        assertTrue(srImmediateExitCommits(101f, 25f, w, h, msSinceLastMove = 10, moveDx = 8f,
            allowRightEdgeCommit = true))
        assertTrue(srImmediateExitCommits(116f, 25f, w, h, allowRightEdgeCommit = true))
        assertFalse(srImmediateExitCommits(117f, 25f, w, h, allowRightEdgeCommit = true))
        assertTrue(srImmediateExitCommits(-4f, 25f, w, h, allowRightEdgeCommit = true))
        assertFalse(srImmediateExitCommits(-5f, 25f, w, h, allowRightEdgeCommit = true))
        assertFalse(srImmediateExitCommits(110f, -1f, w, h, allowRightEdgeCommit = true))
        assertFalse(srImmediateExitCommits(101f, 25f, w, h))
    }

    // 编辑面板上下/左右口径：滑到抬手立即移（@lift）、按住首发1000/600、
    // 连发默认1600/400、松手 long_end 只念落点不移行（不额外多走）。
    @Test fun editArrowLiftAndRepeatWiring() {
        val edit = source("ui/keyboard/EditKeyboardLayout.kt")
        assertTrue(edit.contains("SR_VERTICAL_LONG_PRESS_INITIAL_MS"))
        assertTrue(edit.contains("\"@lift\""))
        assertTrue(edit.contains("\"@long_first\""))
        assertTrue(edit.contains("\"@repeat:\$index\""))
        assertTrue(edit.contains("@long_end:\$index\""))
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertTrue(sr.contains("SR_VERTICAL_LONG_PRESS_INITIAL_MS = 1000L"))
        assertTrue(sr.contains("SR_LONG_PRESS_INITIAL_MS = 600L"))
        assertTrue(sr.contains("SR_CAPS_LOCK_LONG_PRESS_MS = 1000L"))
        val prefs = source("ui/keyboard/KeyboardInputPreferences.kt")
        assertTrue(prefs.contains("val srArrowVerticalRepeatMs: Int = 1600"))
        assertTrue(prefs.contains("val srArrowRepeatMs: Int = 400"))
        val controller = source("service/ImeSchemaController.kt")
        assertTrue(controller.contains("long_end 是长按松手，只念最终整行、不移动不发键"))
    }

    // 源码门禁：全键盘无停稳参数、清除全部无800停留、候选无200停留、
    // 展开收起无300停留、工具栏停留设置与搜索入口移除、空格接协调器、
    // 密码数字2000不变、版本37。
    @Test fun zeroDwellSourceGatesAndVersion() {
        val keyboardFiles = listOf(
            "ui/keyboard/ScreenReaderMode.kt", "ui/keyboard/KeyButton.kt",
            "ui/keyboard/CandidateBar.kt", "ui/keyboard/CandidatePage.kt",
            "ui/keyboard/SymbolKeyboardLayout.kt", "ui/keyboard/EditKeyboardLayout.kt",
            "ui/keyboard/PasswordKeyboardLayout.kt", "ui/keyboard/KeyboardLayout.kt",
            "ui/keyboard/KeyboardBackButton.kt", "ui/keyboard/MenuBar.kt",
        )
        for (f in keyboardFiles) {
            val s = source(f)
            assertFalse(f, s.contains("minDwellMs"))
            assertFalse(f, s.contains("immediateLift"))
            assertFalse(f, s.contains("srDwellMs"))
        }
        val bar = source("ui/keyboard/CandidateBar.kt")
        assertFalse(bar.contains("srToolbarDwellMs"))
        assertFalse(bar.contains("minDwellMs = 200"))
        assertFalse(bar.contains("if (expanded) 300L"))
        assertTrue(bar.contains("清除全部也同逻辑"))
        val settings = source("ui/settings/InputExperienceSettings.kt")
        assertFalse(settings.contains("SrTierButtons(\"工具栏停留时间\""))
        val search = source("ui/settings/SettingsSearch.kt")
        assertFalse(search.contains("SettingsSearchEntry(\"工具栏停留时间\""))
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertTrue(sr.contains("wasActive && exitInside"))
        assertTrue(sr.split("SrHover.entered(hoverId)").size - 1 >= 3)
        assertTrue(source("ui/keyboard/PasswordKeyboardLayout.kt")
            .contains("DIGIT_LONG_PRESS_MS = 2000L"))
        val gradle = listOf(File("app/build.gradle.kts"), File("build.gradle.kts"))
            .first { it.exists() }.readText()
        assertTrue(gradle.contains("versionName = \"1.43.0\""))
        assertTrue(gradle.contains("versionCode = 20261651"))
        assertTrue(gradle.contains("\"SR_EDITION\", \"43\""))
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
