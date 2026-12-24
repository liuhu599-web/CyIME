package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第32版 FirstShowTiming：装包首开样本两行日志的字段与未知值处理。 */
class FirstShowTimingTest {

    @Test
    fun frameLineCarriesAllStages() {
        val line = FirstShowTiming.frameLine(
            FirstShowTiming.Marks(
                procToAppMs = 320,
                appInitMs = 45,
                serviceCtorAgeMs = 900,
                serviceCreateMs = 60,
                createViewMs = 120,
                startViewMs = 30,
                setContentToFrameMs = 480,
                frameAgeMs = 1650,
                rimeReadyAgeMs = -1,
                processAgeMs = 1650,
            ),
        )
        // 旧字段名保持兼容，真机日志对照脚本不用改。
        assertTrue(line.startsWith("FirstShowTiming appInitMs=45"))
        assertTrue(line.contains("serviceCreateMs=60"))
        assertTrue(line.contains("createViewMs=120"))
        assertTrue(line.contains("startViewMs=30"))
        assertTrue(line.contains("setContentToFrameMs=480"))
        assertTrue(line.contains("processAgeMs=1650"))
        // 第32版新增：进程→Application、服务构造、首帧时刻、Rime 就绪时刻。
        assertTrue(line.contains("procToAppMs=320"))
        assertTrue(line.contains("serviceCtorAgeMs=900"))
        assertTrue(line.contains("frameAgeMs=1650"))
        assertTrue(line.contains("rimeReadyAgeMs=-1"))
    }

    @Test
    fun rimeReadyLineReportsUsableMomentAfterFrame() {
        val line = FirstShowTiming.rimeReadyLine(
            FirstShowTiming.Marks(
                procToAppMs = 320,
                serviceCtorAgeMs = 900,
                frameAgeMs = 1650,
                rimeReadyAgeMs = 2400,
                processAgeMs = 2400,
            ),
        )
        assertTrue(line.contains("rimeReadyAgeMs=2400"))
        assertTrue(line.contains("rimeReadyAfterFrameMs=750"))
        assertTrue(line.contains("frameAgeMs=1650"))
    }

    @Test
    fun rimeReadyBeforeFrameReportsMinusOneNotNegative() {
        // 常驻引擎先于首帧就绪：就绪行先记，距首帧无意义，报 -1 不报负数。
        val marks = FirstShowTiming.Marks(frameAgeMs = -1, rimeReadyAgeMs = 800)
        assertEquals(-1L, FirstShowTiming.afterFrameMs(marks))
        assertTrue(FirstShowTiming.rimeReadyLine(marks).contains("rimeReadyAfterFrameMs=-1"))
        // 首帧行随后记时带上就绪时刻。
        val frame = FirstShowTiming.frameLine(marks.copy(frameAgeMs = 1200))
        assertTrue(frame.contains("rimeReadyAgeMs=800"))
        assertTrue(frame.contains("frameAgeMs=1200"))
    }

    @Test
    fun unknownMarksStayMinusOne() {
        val line = FirstShowTiming.frameLine(FirstShowTiming.Marks())
        assertTrue(line.contains("procToAppMs=-1"))
        assertTrue(line.contains("appInitMs=-1"))
        assertTrue(line.contains("rimeReadyAgeMs=-1"))
    }

    @Test
    fun ageMsGuardsMissingOrReversedTimes() {
        assertEquals(500L, FirstShowTiming.ageMs(processStartMs = 1000, atMs = 1500))
        assertEquals(0L, FirstShowTiming.ageMs(processStartMs = 1000, atMs = 1000))
        assertEquals(-1L, FirstShowTiming.ageMs(processStartMs = -1, atMs = 1500))
        assertEquals(-1L, FirstShowTiming.ageMs(processStartMs = 1000, atMs = 900))
    }
}
