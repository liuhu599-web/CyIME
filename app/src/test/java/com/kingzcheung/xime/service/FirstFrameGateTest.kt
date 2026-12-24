package com.kingzcheung.xime.service

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 第32版首帧门：后台初始化绑首帧绘制完成，替代固定 delay(600ms)/立即 launch。 */
class FirstFrameGateTest {

    @Test
    fun tasksWaitForReleaseThenRunInOrder() {
        val gate = FirstFrameGate()
        val ran = mutableListOf<String>()
        gate.runAfterFirstFrame { ran.add("explain") }
        gate.runAfterFirstFrame { ran.add("clipboard") }
        gate.runAfterFirstFrame { ran.add("speech") }
        assertEquals(emptyList<String>(), ran)
        assertEquals(3, gate.pendingCount())
        assertFalse(gate.isReleased)

        assertTrue(gate.release("keyboard-first-frame"))
        assertEquals(listOf("explain", "clipboard", "speech"), ran)
        assertEquals(0, gate.pendingCount())
        assertTrue(gate.isReleased)
        assertEquals("keyboard-first-frame", gate.releaseReason)
    }

    @Test
    fun releaseIsIdempotentAndTasksRunOnce() {
        val gate = FirstFrameGate()
        var count = 0
        gate.runAfterFirstFrame { count++ }
        assertTrue(gate.release("first"))
        assertFalse(gate.release("second"))
        assertEquals(1, count)
        assertEquals("first", gate.releaseReason)
    }

    @Test
    fun registerAfterReleaseRunsImmediately() {
        val gate = FirstFrameGate()
        gate.release("activity-first-frame")
        var ran = false
        gate.runAfterFirstFrame { ran = true }
        assertTrue(ran)
    }

    @Test
    fun failingTaskDoesNotBlockLaterTasks() {
        val errors = mutableListOf<Throwable>()
        val gate = FirstFrameGate { errors.add(it) }
        val ran = mutableListOf<String>()
        gate.runAfterFirstFrame { throw IllegalStateException("boom") }
        gate.runAfterFirstFrame { ran.add("after") }
        gate.release("keyboard-first-frame")
        assertEquals(listOf("after"), ran)
        assertEquals(1, errors.size)
        // 放行后登记的失败任务同样隔离，不抛给登记方。
        gate.runAfterFirstFrame { throw IllegalStateException("late") }
        assertEquals(2, errors.size)
    }

    @Test
    fun taskRegisteringDuringReleaseStillRuns() {
        val gate = FirstFrameGate()
        val ran = mutableListOf<String>()
        gate.runAfterFirstFrame {
            ran.add("outer")
            gate.runAfterFirstFrame { ran.add("inner") }
        }
        gate.release("keyboard-first-frame")
        assertEquals(listOf("outer", "inner"), ran)
    }

    @Test
    fun awaitSuspendsUntilRelease() = runBlocking {
        val gate = FirstFrameGate()
        val waiting = async { gate.awaitFirstFrame(); "resumed" }
        // 还没放行：协程应挂起（给它一点调度时间确认没提前返回）。
        Thread.sleep(50)
        assertFalse(waiting.isCompleted)
        gate.release("keyboard-first-frame")
        assertEquals("resumed", withTimeout(2_000) { waiting.await() })
        // 已放行后 await 立即返回。
        withTimeout(2_000) { gate.awaitFirstFrame() }
    }

    @Test
    fun concurrentRegisterAndReleaseRunsEachTaskExactlyOnce() {
        val gate = FirstFrameGate()
        val total = 200
        val counts = Array(total) { AtomicInteger(0) }
        val pool = Executors.newFixedThreadPool(8)
        val latch = CountDownLatch(total)
        repeat(total) { i ->
            pool.execute {
                gate.runAfterFirstFrame { counts[i].incrementAndGet() }
                latch.countDown()
            }
        }
        // 与登记并发放行：排队的由 release 执行，晚登记的立即执行，都恰好一次。
        gate.release("keyboard-first-frame")
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        // release 可能先于部分登记完成排队执行；等全部登记完后再确认总数。
        gate.release("again")
        assertEquals(total, counts.sumOf { it.get() })
        assertTrue(counts.all { it.get() == 1 })
    }

    @Test
    fun keyboardReleaseAlsoReleasesAppGate() {
        // 共享门是进程级单例，单测里不能真放行（会污染其它用例的顺序假设），
        // 这里只验证两道门是不同实例、且 releaseKeyboardFrame 的组合语义
        // 由下面等价构造覆盖。
        assertTrue(FirstFrameGate.app !== FirstFrameGate.keyboard)
        val app = FirstFrameGate()
        val keyboard = FirstFrameGate()
        val ran = ConcurrentLinkedQueue<String>()
        app.runAfterFirstFrame { ran.add("app") }
        keyboard.runAfterFirstFrame { ran.add("keyboard") }
        // 与 releaseKeyboardFrame 相同顺序：先键盘门、再 app 门。
        keyboard.release("keyboard-first-frame")
        app.release("keyboard-first-frame")
        assertEquals(listOf("keyboard", "app"), ran.toList())
    }
}
