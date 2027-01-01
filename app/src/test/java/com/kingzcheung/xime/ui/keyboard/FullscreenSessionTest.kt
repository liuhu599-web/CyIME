package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenSessionTest {
    @Test fun fullscreenStatusLabelIsShort() {
        // 进全屏播报/手势层描述只报简短状态，完整手势说明在关于/帮助页。
        assertEquals("全屏，有候选", fullscreenStatusLabel(hasCandidates = true))
        assertEquals("全屏，无候选", fullscreenStatusLabel(hasCandidates = false))
    }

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

    @Test fun singleSwipeDownExitsLeftSelects() {
        // 单指下滑回半屏；左滑不再收键盘（左右滑都选字，步进判定覆盖）。
        assertTrue(fullscreenSingleSwipeDown(dxPx = 20f, dyPx = 100f, thresholdPx = 80f))
        assertFalse(fullscreenSingleSwipeDown(dxPx = -100f, dyPx = 20f, thresholdPx = 80f))
        assertFalse(fullscreenSingleSwipeDown(dxPx = 20f, dyPx = 50f, thresholdPx = 80f))
        assertFalse(fullscreenSingleSwipeDown(dxPx = 90f, dyPx = 100f, thresholdPx = 80f))
    }

    @Test fun swipeDownGuardIgnoresSyntheticJump() {
        // 按下 60ms 内合成坐标跳变不判定；单次纵跳超阈值 2.5 倍不判定；真下滑放行。
        assertFalse(fullscreenSwipeDownAllowed(elapsedMs = 30, jumpYPx = 300f, thresholdPx = 220f))
        assertFalse(fullscreenSwipeDownAllowed(elapsedMs = 200, jumpYPx = 600f, thresholdPx = 220f))
        assertTrue(fullscreenSwipeDownAllowed(elapsedMs = 200, jumpYPx = 100f, thresholdPx = 220f))
    }

    @Test fun stepThrottleOneCandidatePerInterval() {
        assertTrue(fullscreenStepAllowed(nowMs = 1000, lastStepAtMs = 0))
        assertFalse(fullscreenStepAllowed(nowMs = 1100, lastStepAtMs = 1000))
        // 审核测试版节流 280→120：间隔 120ms 即放行，不再吞正常快滑
        assertTrue(fullscreenStepAllowed(nowMs = 1120, lastStepAtMs = 1000))
        assertTrue(fullscreenStepAllowed(nowMs = 1280, lastStepAtMs = 1000))
    }

    @Test fun cursorStepPacerSpacesFastDragStepsWithoutDropping() {
        // 快滑步进间隔最短 24ms 会互相打断播报：第一步立即走，后续步排队按 50ms
        // 间隔依次发出，一步不丢（丢步光标会少走），顺序不乱。
        val pacer = FullscreenCursorStepPacer()
        val steps = listOf(
            FullscreenCursorStep(1, "event=single-cursor"),
            FullscreenCursorStep(1, "event=single-cursor"),
            FullscreenCursorStep(-1, "event=single-cursor src=up-finish"),
        )
        assertEquals(listOf(steps[0]), pacer.offer(steps, nowMs = 1000))
        assertEquals(2, pacer.pendingCount)
        assertEquals(26L, pacer.nextDelayMs(nowMs = 1024))
        assertEquals(emptyList<FullscreenCursorStep>(), pacer.drain(nowMs = 1049))
        assertEquals(listOf(steps[1]), pacer.drain(nowMs = 1050))
        // 间隔内新到的步继续排队，不插队、不丢弃。
        assertEquals(emptyList<FullscreenCursorStep>(),
            pacer.offer(listOf(FullscreenCursorStep(1, "event=single-cursor")), nowMs = 1074))
        assertEquals(listOf(steps[2]), pacer.drain(nowMs = 1100))
        assertEquals(1, pacer.pendingCount)
        assertEquals(listOf(FullscreenCursorStep(1, "event=single-cursor")),
            pacer.drain(nowMs = 1150))
        assertEquals(0, pacer.pendingCount)
        assertEquals(null, pacer.nextDelayMs(nowMs = 1200))
    }

    @Test fun cursorStepPacerClearDropsPendingButKeepsSpacing() {
        // 新一轮手势/上屏清掉排队步防串扰；上一句播报时刻保留，紧接着的新步
        // 仍隔满 50ms 才发，不被上一句打断。
        val pacer = FullscreenCursorStepPacer()
        val first = FullscreenCursorStep(1, "event=hover-cursor")
        assertEquals(listOf(first), pacer.offer(
            listOf(first, FullscreenCursorStep(1, "event=hover-cursor")), nowMs = 2000))
        pacer.clear()
        assertEquals(0, pacer.pendingCount)
        assertEquals(emptyList<FullscreenCursorStep>(), pacer.drain(nowMs = 2100))
        val next = FullscreenCursorStep(-1, "event=hover-cursor")
        assertEquals(emptyList<FullscreenCursorStep>(), pacer.offer(listOf(next), nowMs = 2024))
        assertEquals(listOf(next), pacer.drain(nowMs = 2050))
    }

    @Test fun twoFingerQuickVsDragClassification() {
        // 300ms 内抬起横移满 80dp：快速右滑收键盘、快速左滑删一字。
        assertEquals(TwoFingerGesture.QUICK_RIGHT_HIDE,
            classifyTwoFinger(180, 120f, 10f, stepPx = 40f, quickThresholdPx = 80f))
        assertEquals(TwoFingerGesture.QUICK_LEFT_DELETE,
            classifyTwoFinger(180, -120f, 10f, stepPx = 40f, quickThresholdPx = 80f))
        // 按住超过 300ms 即使横移大也是拖动（左连删/右移光标），不误收键盘。
        assertEquals(TwoFingerGesture.DRAG,
            classifyTwoFinger(600, 160f, 10f, stepPx = 40f, quickThresholdPx = 80f))
        assertEquals(TwoFingerGesture.DRAG,
            classifyTwoFinger(600, -160f, 10f, stepPx = 40f, quickThresholdPx = 80f))
        // 双指上滑开工具栏：快速上滑与按住上拖都算，纵向为主。
        assertEquals(TwoFingerGesture.SWIPE_UP_TOOLBAR,
            classifyTwoFinger(180, 10f, -120f, stepPx = 40f, quickThresholdPx = 80f))
        assertEquals(TwoFingerGesture.SWIPE_UP_TOOLBAR,
            classifyTwoFinger(600, 10f, -120f, stepPx = 40f, quickThresholdPx = 80f))
        assertTrue(fullscreenTwoFingerSwipeUp(dxPx = 10f, dyPx = -90f, thresholdPx = 80f))
        assertFalse(fullscreenTwoFingerSwipeUp(dxPx = 100f, dyPx = -90f, thresholdPx = 80f))
        assertFalse(fullscreenTwoFingerSwipeUp(dxPx = 10f, dyPx = -50f, thresholdPx = 80f))
        // 轻点念统计；横移一步到快速阈值之间抬起走拖动补一步；纵向为主不算快速滑。
        assertEquals(TwoFingerGesture.TAP,
            classifyTwoFinger(150, 10f, 5f, stepPx = 40f, quickThresholdPx = 80f))
        assertEquals(TwoFingerGesture.DRAG,
            classifyTwoFinger(180, 60f, 5f, stepPx = 40f, quickThresholdPx = 80f))
        assertEquals(TwoFingerGesture.DRAG,
            classifyTwoFinger(180, 120f, 100f, stepPx = 40f, quickThresholdPx = 80f))
    }

    @Test fun singleFingerQuickSelectVsHoldDragCursor() {
        // 300ms 内横移满一步横向为主：快速滑选候选（左右都选）。
        assertEquals(SingleFingerGesture.QUICK_SELECT,
            classifySingleFinger(180, 60f, 5f, stepPx = 40f))
        assertEquals(SingleFingerGesture.QUICK_SELECT,
            classifySingleFinger(180, -60f, 5f, stepPx = 40f))
        // 按住超过 300ms 是拖动移光标，即使横移大也不选字。
        assertEquals(SingleFingerGesture.DRAG_CURSOR,
            classifySingleFinger(600, 160f, 5f, stepPx = 40f))
        // 短按小移、纵向为主都不算快速滑。
        assertEquals(SingleFingerGesture.NONE,
            classifySingleFinger(150, 10f, 5f, stepPx = 40f))
        assertEquals(SingleFingerGesture.NONE,
            classifySingleFinger(180, 60f, 100f, stepPx = 40f))
    }

    @Test fun singleSwipeUpCommitsSelectedOnlyVerticalEnough() {
        // 单指上滑满阈值（60dp）纵向为主上屏所选字；横向为主/距离不够不触发，滑回不触发。
        // 斜度放宽到 1.2：拇指斜推 dx=70/dy=-100 算上滑，dx=100/dy=-100 不算。
        assertEquals(60f, FULLSCREEN_SWIPE_UP_THRESHOLD_DP, 0.01f)
        assertTrue(fullscreenSingleSwipeUpCommit(dxPx = 10f, dyPx = -100f, thresholdPx = 60f))
        assertTrue(fullscreenSingleSwipeUpCommit(dxPx = 70f, dyPx = -100f, thresholdPx = 60f))
        assertFalse(fullscreenSingleSwipeUpCommit(dxPx = 100f, dyPx = -100f, thresholdPx = 60f))
        assertFalse(fullscreenSingleSwipeUpCommit(dxPx = 10f, dyPx = -50f, thresholdPx = 80f))
        assertFalse(fullscreenSingleSwipeUpCommit(dxPx = 10f, dyPx = 100f, thresholdPx = 80f))
        assertFalse(fullscreenSingleSwipeUpCommit(dxPx = 10f, dyPx = -20f, thresholdPx = 80f))
    }

    @Test fun horizontalLockNeedsClearHorizontalMove() {
        // 横锁门槛抬高：斜上滑起步 dx=25/dy=-10 不锁（旧 0.5 步会锁误切字），
        // 明确横滑 dx=40/dy=5 锁；横移大但纵移也大 dx=40/dy=30 不锁。
        assertFalse(fullscreenHorizontalLock(dxPx = 25f, dyPx = -10f, stepPx = 40f))
        assertTrue(fullscreenHorizontalLock(dxPx = 40f, dyPx = 5f, stepPx = 40f))
        assertTrue(fullscreenHorizontalLock(dxPx = -40f, dyPx = 5f, stepPx = 40f))
        assertFalse(fullscreenHorizontalLock(dxPx = 40f, dyPx = 30f, stepPx = 40f))
    }

    @Test fun swipeDownThresholdIsHalfOverlayHeight() {
        // 下滑满上半屏一半才回半屏：1489px 高的手势层要滑 744.5px。
        assertEquals(744.5f, fullscreenSwipeDownThresholdPx(1489), 0.01f)
        assertFalse(fullscreenSingleSwipeDown(dxPx = 0f, dyPx = 700f,
            thresholdPx = fullscreenSwipeDownThresholdPx(1489)))
        assertTrue(fullscreenSingleSwipeDown(dxPx = 0f, dyPx = 800f,
            thresholdPx = fullscreenSwipeDownThresholdPx(1489)))
    }

    @Test fun twoFingerLeftMoveDeletesByDistanceOnly() {
        // 移动删：左移每满 40dp 一步，停下（不移动）不删，右移步进不恢复删除。
        val t = FullscreenSlideTracker(stepPx = 40f)
        t.enter(400f)
        assertEquals(emptyList<Int>(), t.move(400f))       // 停下不删
        assertEquals(listOf(-1), t.move(355f))             // 左移 45 删一步
        assertEquals(emptyList<Int>(), t.move(355f))       // 停住不连删
        assertEquals(listOf(-1, -1), t.move(270f))         // 再左移 85 删两步
        assertEquals(listOf(1), t.move(325f))              // 右移是移光标，不恢复
        assertEquals(listOf(-1), t.move(270f))             // 再左移重新删一步
    }

    @Test fun associationSlideAdvancesPastSecondFromLiveIndex() {
        // 新联想列表共 10 个：归零未落状态时按第 1 个算，落状态后连滑从实时索引
        // 一步步往后走（1→2→3…），不再反复从第 1 个算、永远只到第 2 个。
        assertEquals(0, fullscreenEffectiveIndex(currentIndex = 5, size = 10, resetPending = true))
        var index = fullscreenNextIndex(currentIndex = 0, delta = 1, size = 10, resetPending = true)
        assertEquals(1, index)
        index = fullscreenNextIndex(currentIndex = index, delta = 1, size = 10, resetPending = false)
        assertEquals(2, index)
        index = fullscreenNextIndex(currentIndex = index, delta = 1, size = 10, resetPending = false)
        assertEquals(3, index)
        // 到头停住不绕回；左滑回上一个；空列表不越界。
        assertEquals(9, fullscreenNextIndex(currentIndex = 9, delta = 1, size = 10, resetPending = false))
        assertEquals(0, fullscreenNextIndex(currentIndex = 0, delta = -1, size = 10, resetPending = false))
        assertEquals(0, fullscreenNextIndex(currentIndex = 3, delta = 1, size = 0, resetPending = false))
    }

    @Test fun noCandidateHorizontalSlideDragsCursorInsteadOfEmptySelect() {
        // 有候选横移锁定选字（快滑选字照旧，左右都选）。
        assertEquals(SingleHorizontalAction.SELECT_CANDIDATE,
            fullscreenSingleHorizontalAction(hasCandidates = true, dxPx = 40f, dyPx = 5f, stepPx = 40f))
        assertEquals(SingleHorizontalAction.SELECT_CANDIDATE,
            fullscreenSingleHorizontalAction(hasCandidates = true, dxPx = -40f, dyPx = 5f, stepPx = 40f))
        // 无候选（只有编辑框文字）同样横移直接进移光标，不等按住 300ms、不空选字。
        assertEquals(SingleHorizontalAction.DRAG_CURSOR,
            fullscreenSingleHorizontalAction(hasCandidates = false, dxPx = 40f, dyPx = 5f, stepPx = 40f))
        assertEquals(SingleHorizontalAction.DRAG_CURSOR,
            fullscreenSingleHorizontalAction(hasCandidates = false, dxPx = -40f, dyPx = 5f, stepPx = 40f))
        // 横移没明显为主（斜上滑/小移）不锁定，继续等上滑/下滑/按住判定，有无候选同口径。
        assertEquals(SingleHorizontalAction.NONE,
            fullscreenSingleHorizontalAction(hasCandidates = false, dxPx = 25f, dyPx = -10f, stepPx = 40f))
        assertEquals(SingleHorizontalAction.NONE,
            fullscreenSingleHorizontalAction(hasCandidates = false, dxPx = 40f, dyPx = 30f, stepPx = 40f))
        assertEquals(SingleHorizontalAction.NONE,
            fullscreenSingleHorizontalAction(hasCandidates = true, dxPx = 10f, dyPx = 5f, stepPx = 40f))
    }

    @Test fun clickRightAfterSlideDoesNotCommitButLaterDoubleTapDoes() {
        // 滑动选字后 400ms 内 click 不上屏；过窗后双击 click 正常上屏；重复到达去重。
        assertFalse(fullscreenClickAllowed(nowMs = 10_200, lastSlideAtMs = 10_000, lastCommitAtMs = 0))
        assertTrue(fullscreenClickAllowed(nowMs = 10_500, lastSlideAtMs = 10_000, lastCommitAtMs = 0))
        assertFalse(fullscreenClickAllowed(nowMs = 10_600, lastSlideAtMs = 10_000, lastCommitAtMs = 10_500))
        assertTrue(fullscreenClickAllowed(nowMs = 11_000, lastSlideAtMs = 10_000, lastCommitAtMs = 10_500))
    }
}
