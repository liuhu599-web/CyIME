package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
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

    @Test fun singleFingerSlideStepsEvery40dpAndKeepsRemainder() {
        // 右滑下一个（+1）、左滑上一个（-1）；未满一步不选，余量保留连滑连续选。
        val t = FullscreenSlideTracker(stepPx = 40f)
        t.enter(200f)
        assertEquals(emptyList<Int>(), t.move(220f))
        assertEquals(listOf(1), t.move(250f))          // 右移 50，余 10
        assertEquals(emptyList<Int>(), t.move(275f))   // 再右移 25，累计余量 35
        assertEquals(listOf(1), t.move(285f))          // 满 40 再下一步
        assertEquals(listOf(-1), t.move(240f))         // 左滑回上一个
        assertEquals(listOf(1, 1), t.move(330f))       // 一次跨两步连选两个
        t.exit()
        assertEquals(emptyList<Int>(), t.move(0f))     // 抬手后移动不选，重新记锚点
    }

    @Test fun fastSwipeFinishOnLiftCompletesSteps() {
        // 快速滑动 move 稀疏：抬起坐标补判定，右滑补下一个、左滑补上一个。
        val t = FullscreenSlideTracker(stepPx = 40f)
        t.enter(100f)
        assertEquals(listOf(1), t.finish(150f))
        val u = FullscreenSlideTracker(stepPx = 40f)
        u.enter(200f)
        assertEquals(listOf(-1), u.finish(150f))
        assertEquals(emptyList<Int>(), u.finish(145f)) // 未满一步不补
    }

    @Test fun rawSlideIgnoresSynthesizedJumpButAllowsRealDrag() {
        // 合成点击：down 后 10ms 坐标跳变不步进；真实滑动连续小步可步进。
        assertFalse(rawSlideStepAllowed(elapsedMs = 10, jumpPx = 200f, stepPx = 40f))
        assertFalse(rawSlideStepAllowed(elapsedMs = 200, jumpPx = 200f, stepPx = 40f))
        assertTrue(rawSlideStepAllowed(elapsedMs = 200, jumpPx = 30f, stepPx = 40f))
    }

    @Test fun twoFingerTapOnlyWhenShortAndNoSlide() {
        // 双指轻点念统计；滑出步进、横移满一步或按太久都不算点击。
        assertTrue(fullscreenTwoFingerTap(durationMs = 150, displacementPx = 10f, stepPx = 40f, stepsEmitted = 0))
        assertFalse(fullscreenTwoFingerTap(durationMs = 150, displacementPx = 10f, stepPx = 40f, stepsEmitted = 1))
        assertFalse(fullscreenTwoFingerTap(durationMs = 150, displacementPx = 50f, stepPx = 40f, stepsEmitted = 0))
        assertFalse(fullscreenTwoFingerTap(durationMs = 900, displacementPx = 10f, stepPx = 40f, stepsEmitted = 0))
    }

    @Test fun singleSwipeLeftHidesAndDownExits() {
        assertEquals(-2, fullscreenSingleSwipe(dxPx = -100f, dyPx = 20f, thresholdPx = 80f))
        assertEquals(-3, fullscreenSingleSwipe(dxPx = 20f, dyPx = 100f, thresholdPx = 80f))
        assertEquals(0, fullscreenSingleSwipe(dxPx = -50f, dyPx = 0f, thresholdPx = 80f))
        assertEquals(0, fullscreenSingleSwipe(dxPx = -100f, dyPx = 90f, thresholdPx = 80f))
        assertEquals(0, fullscreenSingleSwipe(dxPx = 100f, dyPx = 0f, thresholdPx = 80f))
    }

    @Test fun clickRightAfterSlideDoesNotCommitButLaterDoubleTapDoes() {
        // 滑动选字后 400ms 内 click 不上屏；过窗后双击 click 正常上屏；重复到达去重。
        assertFalse(fullscreenClickAllowed(nowMs = 10_200, lastSlideAtMs = 10_000, lastCommitAtMs = 0))
        assertTrue(fullscreenClickAllowed(nowMs = 10_500, lastSlideAtMs = 10_000, lastCommitAtMs = 0))
        assertFalse(fullscreenClickAllowed(nowMs = 10_600, lastSlideAtMs = 10_000, lastCommitAtMs = 10_500))
        assertTrue(fullscreenClickAllowed(nowMs = 11_000, lastSlideAtMs = 10_000, lastCommitAtMs = 10_500))
    }
}
