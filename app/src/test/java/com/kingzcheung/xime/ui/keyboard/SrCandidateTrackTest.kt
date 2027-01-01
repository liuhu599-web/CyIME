package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 候选单轨分区纯函数：候选 + 最右展开同一条连续轨道，无死区。
 * 坐标为根坐标像素；轨道 [0, 1000] x [0, 150]，候选各宽 100、格间缝隙 12，
 * 最后一个候选与展开之间有原 8dp 区 + tailPadding 空白（700..880），展开 [880, 1000]。
 */
class SrCandidateTrackTest {
    private fun cells(scrollOffset: Float = 0f): List<SrTrackCellSpan> = listOf(
        SrTrackCellSpan("cand:0", 0, 0f - scrollOffset, 100f - scrollOffset),
        SrTrackCellSpan("cand:1", 1, 112f - scrollOffset, 212f - scrollOffset),
        SrTrackCellSpan("cand:2", 2, 224f - scrollOffset, 324f - scrollOffset),
        SrTrackCellSpan("cand:3", 3, 600f - scrollOffset, 700f - scrollOffset),
        SrTrackCellSpan("expand", SrTrackCellSpan.EXPAND_ORDER, 880f, 1000f, isExpand = true),
    )

    private fun partition(scrollOffset: Float = 0f) =
        srTrackPartition(cells(scrollOffset), trackLeftPx = 0f, trackRightPx = 1000f)

    private fun at(x: Float, y: Float = 75f, scrollOffset: Float = 0f) =
        srTrackCellAt(partition(scrollOffset), x, y, trackTopPx = 0f, trackBottomPx = 150f)

    /** Exit 结算：轨道 [0,1000]x[0,139]（真机栏高 139px），带上滑趋势参数。 */
    private fun exitAt(
        x: Float, y: Float,
        msSinceLastMove: Long = Long.MAX_VALUE, moveDy: Float = 0f,
    ) = srTrackExitCellAt(
        partition(), x, y, trackTopPx = 0f, trackBottomPx = 139f,
        msSinceLastMove = msSinceLastMove, moveDy = moveDy,
    )

    @Test
    fun `分区连续无死区 每格首尾相接`() {
        val p = partition()
        assertEquals(5, p.size)
        assertEquals(0f, p.first().partStartPx)
        assertEquals(1000f, p.last().partEndPx)
        for (i in 0 until p.lastIndex) {
            assertEquals(p[i].partEndPx, p[i + 1].partStartPx)
            assertTrue(p[i].partEndPx > p[i].partStartPx)
        }
        // 整条轨道每个 x 恰属一格
        var x = 0f
        while (x <= 1000f) {
            assertTrue("x=$x 无格", at(x) != null)
            x += 7f
        }
    }

    @Test
    fun `格间缝隙归左侧格 滑过缝隙不落回首选`() {
        assertEquals("cand:0", at(50f)?.key)
        assertEquals("cand:0", at(106f)?.key) // 100..112 缝隙
        assertEquals("cand:1", at(112f)?.key) // 下一格左边缘换格
        assertEquals("cand:1", at(218f)?.key) // 212..224 缝隙
        assertEquals("cand:2", at(224f)?.key)
    }

    @Test
    fun `最后候选到展开之间空白不断触 展开左边缘换格`() {
        assertEquals("cand:3", at(650f)?.key)
        assertEquals("cand:3", at(760f)?.key) // tailPadding/原8dp区空白，仍是最后候选格
        assertEquals("cand:3", at(879f)?.key)
        assertEquals("expand", at(880f)?.key)
        assertEquals("expand", at(940f)?.key)
    }

    @Test
    fun `展开格右边缘抬手放行 越界不触发`() {
        assertEquals("expand", at(1000f)?.key)
        assertEquals("expand", at(1016f)?.key) // 擦出右界容差内
        assertNull(at(1017f))
        assertEquals("cand:0", at(-16f)?.key)
        assertNull(at(-17f))
    }

    @Test
    fun `上下滑出轨道不触发`() {
        assertNull(at(940f, y = -1f))
        assertNull(at(940f, y = 151f))
        assertEquals("expand", at(940f, y = 0f)?.key)
        assertEquals("expand", at(940f, y = 150f)?.key)
        assertNull(at(50f, y = 200f))
    }

    @Test
    fun `Exit底边容差与顶边对称12px 去大容差`() {
        // 停稳原地抬手下偏 12px 内触发（栏高139、y=151）
        assertEquals("cand:3", exitAt(782f, 151f)?.key)
        assertEquals("expand", exitAt(945f, 139f + 12f, msSinceLastMove = 1500L)?.key)
        // 旧 28px 大容差已去：下偏超过 12px 判滑出（y=158/167 不再触发）
        assertNull(exitAt(945f, 158f, msSinceLastMove = 1500L))
        assertNull(exitAt(945f, 139f + 13f))
        assertNull(exitAt(50f, 220f))
    }

    @Test
    fun `底边下滑趋势不上屏 滑进字母区拦截 真机日志复现`() {
        // 真机日志下滑误上屏原样：y=151~162、sinceMove 7~15ms、moveDy>0
        assertNull(exitAt(912f, 152f, msSinceLastMove = 15L, moveDy = 16f))
        assertNull(exitAt(970f, 153f, msSinceLastMove = 7L, moveDy = 2f))
        assertNull(exitAt(312f, 152f, msSinceLastMove = 8L, moveDy = 2f))
        assertNull(exitAt(495f, 162f, msSinceLastMove = 15L, moveDy = 7f))
        assertNull(exitAt(504f, 151f, msSinceLastMove = 7L, moveDy = 2f))
        // 落点还在轨内下部（下部15%，139-21=118 起）紧跟向下 Move 同样拦截
        assertNull(exitAt(366f, 130f, msSinceLastMove = 10L, moveDy = 8f))
        assertNull(exitAt(366f, 139f, msSinceLastMove = 80L, moveDy = 1f))
        // 底边容差不放行下滑：擦出底边 12px 内且向下趋势仍拦截
        assertNull(exitAt(945f, 145f, msSinceLastMove = 10L, moveDy = 6f))
        assertTrue(srTrackSlidingDownOut(152f, 0f, 139f, msSinceLastMove = 10L, moveDy = 8f))
    }

    @Test
    fun `底边停稳原地抬手上屏 不误杀`() {
        // 停稳在候选字底边、无紧跟向下 Move：y=139 照常触发
        assertEquals("cand:2", exitAt(366f, 139f)?.key)
        assertEquals("cand:2", exitAt(366f, 139f, msSinceLastMove = 1500L, moveDy = 8f)?.key)
        assertEquals("cand:2", exitAt(366f, 139f, msSinceLastMove = 81L, moveDy = 8f)?.key)
        // 中上部带一点下漂不拦截（落点不在下部15%）
        assertEquals("cand:1", exitAt(160f, 70f, msSinceLastMove = 10L, moveDy = 5f)?.key)
        assertEquals("cand:2", exitAt(366f, 110f, msSinceLastMove = 10L, moveDy = 8f)?.key)
        // 向上/无方向贴底边不拦截
        assertEquals("cand:2", exitAt(366f, 139f, msSinceLastMove = 10L, moveDy = -5f)?.key)
        assertEquals("cand:2", exitAt(366f, 139f, msSinceLastMove = 10L, moveDy = 0f)?.key)
        assertFalse(srTrackSlidingDownOut(139f, 0f, 139f, msSinceLastMove = 1500L, moveDy = 8f))
    }

    @Test
    fun `EnterMove严卡上下边界 容差只给Exit`() {
        // srTrackCellAt 默认零容差：Enter/Move 落点越界不进格、不换格
        assertNull(srTrackCellAt(partition(), 945f, 151f, 0f, 139f))
        assertNull(srTrackCellAt(partition(), 945f, 158f, 0f, 139f))
        assertNull(srTrackCellAt(partition(), 366f, -1f, 0f, 139f))
        assertEquals("expand", srTrackCellAt(partition(), 945f, 139f, 0f, 139f)?.key)
    }

    @Test
    fun `顶边y等于0向上趋势不上屏 滑进编辑框拦截`() {
        // 真机曾 settle order=3 x=366 y=0 committed=true（手不抬滑进编辑框）
        assertNull(exitAt(366f, 0f, msSinceLastMove = 10L, moveDy = -8f))
        assertNull(exitAt(366f, 0f, msSinceLastMove = 80L, moveDy = -1f))
        // 贴顶边（上部15%内，139*0.15≈21）紧跟向上 Move 同样拦截
        assertNull(exitAt(366f, 10f, msSinceLastMove = 10L, moveDy = -8f))
        assertNull(exitAt(366f, 20f, msSinceLastMove = 10L, moveDy = -8f))
        // 顶边容差不放行上滑：擦出顶边且向上趋势仍拦截
        assertNull(exitAt(366f, -5f, msSinceLastMove = 10L, moveDy = -8f))
        assertTrue(srTrackSlidingUpOut(0f, 0f, 139f, msSinceLastMove = 10L, moveDy = -8f))
    }

    @Test
    fun `顶边停稳原地抬手上屏 不误杀`() {
        // 停稳在候选字顶边、无紧跟向上 Move：y=0 照常触发
        assertEquals("cand:2", exitAt(366f, 0f)?.key)
        assertEquals("cand:2", exitAt(366f, 0f, msSinceLastMove = 1500L, moveDy = -8f)?.key)
        assertEquals("cand:2", exitAt(366f, 0f, msSinceLastMove = 81L, moveDy = -8f)?.key)
        // 停稳抬手擦出顶边 12px 内触发，超出判滑出
        assertEquals("cand:2", exitAt(366f, -12f, msSinceLastMove = 1500L)?.key)
        assertNull(exitAt(366f, -13f, msSinceLastMove = 1500L))
        assertFalse(srTrackSlidingUpOut(0f, 0f, 139f, msSinceLastMove = 1500L, moveDy = -8f))
    }

    @Test
    fun `左右滑停住抬手与中下部上漂照常上屏`() {
        // 左右直线滑（moveDy=0）紧跟 Move 抬手立即触发
        assertEquals("cand:1", exitAt(160f, 70f, msSinceLastMove = 10L, moveDy = 0f)?.key)
        // 中部带一点上漂不拦截（落点不在上部15%）
        assertEquals("cand:1", exitAt(160f, 70f, msSinceLastMove = 10L, moveDy = -5f)?.key)
        assertEquals("cand:2", exitAt(366f, 30f, msSinceLastMove = 10L, moveDy = -8f)?.key)
        // 向下/无方向贴顶边不拦截
        assertEquals("cand:2", exitAt(366f, 0f, msSinceLastMove = 10L, moveDy = 5f)?.key)
        assertEquals("cand:2", exitAt(366f, 0f, msSinceLastMove = 10L, moveDy = 0f)?.key)
    }

    @Test
    fun `上下明显滑出Exit不触发`() {
        assertNull(exitAt(366f, -40f))
        assertNull(exitAt(366f, 139f + 60f))
        assertNull(exitAt(366f, -40f, msSinceLastMove = 10L, moveDy = -8f))
        assertNull(exitAt(366f, 139f + 60f, msSinceLastMove = 10L, moveDy = 8f))
    }

    @Test
    fun `滚动偏移按可见项实际位置分区`() {
        // 候选行左滚 112：cand:0 滑出、cand:1 到最左，其余依次左移
        val p = partition(scrollOffset = 112f)
        assertEquals(listOf("cand:1", "cand:2", "cand:3", "expand"), p.map { it.key })
        assertEquals("cand:1", at(10f, scrollOffset = 112f)?.key)
        assertEquals("cand:2", at(120f, scrollOffset = 112f)?.key)
        assertEquals("expand", at(900f, scrollOffset = 112f)?.key)
    }

    @Test
    fun `栏外预排候选不进分区 不抢展开格`() {
        val withPrefetch = cells() + SrTrackCellSpan("cand:4", 4, 900f, 1000f)
        val p = srTrackPartition(withPrefetch, 0f, 1000f)
        assertEquals(listOf("cand:0", "cand:1", "cand:2", "cand:3", "expand"), p.map { it.key })
        assertEquals("expand", srTrackCellAt(p, 940f, 75f, 0f, 150f)?.key)
    }

    @Test
    fun `没有展开或没有候选不成分区`() {
        assertTrue(srTrackPartition(cells().filter { !it.isExpand }, 0f, 1000f).isEmpty())
        assertTrue(srTrackPartition(cells().filter { it.isExpand }, 0f, 1000f).isEmpty())
        assertNull(srTrackCellAt(emptyList(), 10f, 10f, 0f, 150f))
    }

    @Test
    fun `去重闸同格150ms只放行一次 不同格互不影响`() {
        val controller = SrCandidateTrackController()
        assertTrue(controller.tryCommit("cand:1", nowMs = 1000L))
        assertFalse(controller.tryCommit("cand:1", nowMs = 1100L)) // 语义补发被拦
        assertTrue(controller.tryCommit("expand", nowMs = 1100L)) // 不同格放行
        assertTrue(controller.tryCommit("cand:1", nowMs = 1150L)) // 窗口过后放行
    }
}
