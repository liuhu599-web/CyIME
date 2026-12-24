package com.kingzcheung.xime.service

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 第32版首开分级：后台初始化绑「首帧绘制完成」再启动，替代固定延迟（如旧的
 * 服务创建后 delay(600ms)）和进程起来就立即 launch——固定延迟在慢机上首帧还没
 * 画完就开抢 CPU，在快机上又白等；绑首帧则键盘/设置页先出，后台活随后跟上。
 *
 * 两道门：
 * - [app]：本进程任意界面（设置页 Activity 或键盘）第一帧画完放行。Application
 *   的后台初始化绑这道门：从设置页进就等设置页首帧，从键盘进就等键盘首帧。
 * - [keyboard]：键盘第一帧画完放行。只跟键盘有关的后台活（解释表/剪贴板/
 *   联想/语音初始化、Rime 部署、打字统计）绑这道门——先开设置页时这些活
 *   不必跟着跑，等键盘真弹出、首帧画完再启动，不与首帧组合绘制抢 CPU。
 *   键盘首帧同时放行 [app]（见 [releaseKeyboardFrame]）。
 *
 * 门只放行一次（进程级）：放行后登记的任务立即在登记线程执行，所以调用方
 * 登记的任务要么本身便宜（读缓存 prefs、注册回调），要么自己 launch 到
 * IO 线程做重活。放行前登记的任务按登记顺序（FIFO）在放行线程依次执行；
 * 单个任务抛异常不影响后面的任务（[onError] 记日志），防一个后台初始化
 * 崩掉拖垮整批。
 *
 * 没有固定超时兜底：界面从未画出（服务被系统预绑、键盘没弹出）时后台活
 * 就一直等着——那时本来也没有用户在等它；键盘/设置页一画出第一帧就放行。
 * Direct Boot 锁屏键盘不放行（它不走常规 Compose 视图），解锁后常规键盘
 * 首帧或设置页首帧放行。
 */
class FirstFrameGate(
    private val onError: (Throwable) -> Unit = {},
) {
    private val lock = Any()
    private val pending = mutableListOf<() -> Unit>()

    /** 已放行。放行后登记的任务立即执行，不再排队。 */
    @Volatile
    var isReleased: Boolean = false
        private set

    /** 放行原因（日志/诊断用），如 "keyboard-first-frame"；未放行时为 null。 */
    @Volatile
    var releaseReason: String? = null
        private set

    /**
     * 登记首帧后要做的事。已放行则立即在当前线程执行（异常同样隔离）；
     * 未放行则排队，放行时按登记顺序执行。
     */
    fun runAfterFirstFrame(task: () -> Unit) {
        val runNow = synchronized(lock) {
            if (isReleased) true else {
                pending.add(task)
                false
            }
        }
        if (runNow) runIsolated(task)
    }

    /**
     * 放行：执行全部排队任务（FIFO，异常隔离）。重复放行返回 false、什么都不做，
     * 保证每项任务至多执行一次。任务在锁外执行，任务里再登记新任务会因已放行
     * 立即执行，不会死锁也不会丢。
     */
    fun release(reason: String): Boolean {
        val tasks = synchronized(lock) {
            if (isReleased) return false
            isReleased = true
            releaseReason = reason
            pending.toList().also { pending.clear() }
        }
        tasks.forEach(::runIsolated)
        return true
    }

    /** 挂起等放行（已放行立即返回）。协程被取消时只是不再等，门本身不受影响。 */
    suspend fun awaitFirstFrame() {
        if (isReleased) return
        suspendCancellableCoroutine { cont ->
            runAfterFirstFrame { if (cont.isActive) cont.resume(Unit) }
        }
    }

    /** 还没执行的排队任务数（单测/诊断用）。 */
    internal fun pendingCount(): Int = synchronized(lock) { pending.size }

    private fun runIsolated(task: () -> Unit) {
        try {
            task()
        } catch (t: Throwable) {
            runCatching { onError(t) }
        }
    }

    companion object {
        /** Application 后台初始化的门：设置页或键盘任一首帧画完放行。 */
        val app = FirstFrameGate { t ->
            com.kingzcheung.xime.util.FileLogger.e("FirstFrameGate", "app first-frame task failed", t)
        }

        /** 键盘相关后台活的门：只等键盘首帧。 */
        val keyboard = FirstFrameGate { t ->
            com.kingzcheung.xime.util.FileLogger.e("FirstFrameGate", "keyboard first-frame task failed", t)
        }

        /** 键盘首帧画完：键盘门和 app 门一起放行（键盘出来了，Application 的活也不用再等）。 */
        fun releaseKeyboardFrame() {
            keyboard.release("keyboard-first-frame")
            app.release("keyboard-first-frame")
        }
    }
}
