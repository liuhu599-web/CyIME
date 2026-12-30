package com.kingzcheung.xime.ui.keyboard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import com.kingzcheung.xime.util.FileLogger

/**
 * 借天坦读屏通道（用户 2026-12-30 拍板，测试版）：全屏选字时绑定天坦读屏
 * com.android.tback 的 TatansImeService，请求把上半屏设为触摸探索穿透区，
 * 双指/单指原始触摸直达手势层；退出全屏显式清穿透区并解绑。
 *
 * 协议照天坦输入法 8.2.8 客户端 ITatansImeService$Stub$Proxy 实测：
 * 描述符 net.tatans.soundback.ITatansImeService；
 * onInputModeChanged(IBinder, boolean) 事务码 2；
 * setTouchExplorePassThrough(IBinder, int,int,int,int) 事务码 3；
 * Parcel 顺序 writeInterfaceToken、writeStrongBinder(identity)、其余参数。
 * 服务端 8.8.0 只查 identity 非空 + 读屏活跃，不查包名签名（已查证）。
 * identity 传本进程任意非空 Binder（照天坦客户端传自有 Binder 的做法）。
 * 未公开接口，天坦改版可能封堵；绑定失败只记日志降级，不崩、不影响打字。
 */
internal class TatansPassthrough(private val context: Context, private val clearOnly: Boolean = false) {
    private var remote: IBinder? = null
    private var bound = false
    private var released = false
    private var width = 0
    private var height = 0
    // 身份 Binder 全进程共用一个：清残留的 cleaner 是新实例，若换身份，
    // 服务端可能按身份认领穿透区、清不掉旧实例设的区域（进设置仍被盖住）。
    private val identity: IBinder = sharedIdentity
    // 开机后首次打开键盘：天坦读屏服务可能还没就绪/未活跃，绑定看似成功、
    // transact 也返回成功，但服务端因读屏未活跃静默不设穿透，手势全失效。
    // 全屏期间周期重发穿透自愈：读屏一就绪，下一轮就生效，不用用户切换。
    private val handler = Handler(Looper.getMainLooper())
    private var attemptCount = 0
    private var bindRequestedAtMs = 0L
    private var consecutiveTransactFails = 0
    // 是否成功发过 set 穿透：断开后 remote 为 null 时 release 无从清，
    // 靠这个标记改走绑定清残留，防半屏进设置上半屏被残留穿透盖住。
    private var everApplied = false
    // 原始触摸真到达过手势层 = 穿透真生效：停周期重发，免得每 500ms/1.5 秒
    // 重设模式把触摸探索反复打断（日志 attempt13-17 一直 applied ok 却只有 hover）。
    @Volatile private var effective = false

    /** 手势层收到原始触摸时调用：穿透真生效，停自愈重发。 */
    fun markEffective() {
        if (effective) return
        effective = true
        handler.removeCallbacks(retryRunnable)
        retryScheduled = false
        FileLogger.diagnostic(TAG, "event=tatans-passthrough effective")
    }
    private var retryScheduled = false
    private val retryRunnable = Runnable {
        retryScheduled = false
        retryOnce()
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service
            FileLogger.diagnostic(TAG, "event=tatans-bind connected=${service != null}")
            if (released || clearOnly) {
                // 全屏已退出/启动清残留才连上：立刻清穿透并解绑，不留残留区。
                clearAndUnbind()
            } else if (service != null) {
                consecutiveTransactFails = 0
                applyPassthrough()
                scheduleRetry()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            FileLogger.diagnostic(TAG, "event=tatans-bind disconnected")
            remote = null
            rebind()
        }

        override fun onBindingDied(name: ComponentName?) {
            FileLogger.diagnostic(TAG, "event=tatans-bind binding-died")
            remote = null
            rebind()
        }

        override fun onNullBinding(name: ComponentName?) {
            FileLogger.diagnostic(TAG, "event=tatans-bind null-binding")
            remote = null
            rebind()
        }
    }

    /** 绑定断开/死亡后自愈重绑（全屏未退出时）：解旧绑再重新 bind，连上重设穿透。 */
    private fun rebind() {
        if (released) return
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        remote = null
        FileLogger.diagnostic(TAG, "event=tatans-rebind attempt=$attemptCount")
        start(width, height)
    }

    private fun scheduleRetry(delayMs: Long =
        if (attemptCount < 10) 500L else RETRY_INTERVAL_MS) {
        if (released || retryScheduled) return
        retryScheduled = true
        handler.postDelayed(retryRunnable, delayMs)
    }

    /**
     * 周期自愈一轮：没连上且绑定等待超时就重绑；连上了就重发穿透
     * （开机读屏未活跃时服务端静默忽略，活跃后重发才真生效）；
     * transact 连败两次判定绑定已死，重绑。每轮结果都记日志。
     */
    private fun retryOnce() {
        if (released || effective) return
        attemptCount++
        val now = System.currentTimeMillis()
        when {
            remote == null && bound && now - bindRequestedAtMs > BIND_TIMEOUT_MS -> {
                FileLogger.diagnostic(TAG,
                    "event=tatans-retry attempt=$attemptCount state=bind-timeout waitedMs=${now - bindRequestedAtMs}")
                rebind()
            }
            remote == null -> {
                FileLogger.diagnostic(TAG,
                    "event=tatans-retry attempt=$attemptCount state=waiting bound=$bound")
                if (!bound) start(width, height)
            }
            else -> {
                val ok = applyPassthrough()
                FileLogger.diagnostic(TAG,
                    "event=tatans-retry attempt=$attemptCount state=applied ok=$ok")
                if (ok) consecutiveTransactFails = 0
                else if (++consecutiveTransactFails >= 2) {
                    consecutiveTransactFails = 0
                    rebind()
                }
            }
        }
        scheduleRetry()
    }

    /** 全屏开启：绑定并（连上后）设穿透区 [0,0,width,height]。重复调用校验重设穿透。 */
    fun start(width: Int, height: Int) {
        if (clearOnly) return
        // 释放后同一实例绝不复活：日志实锤键盘隐藏清穿透后，校验循环调 start
        // 又重新绑定设穿透盖住设置页/桌面（半屏进设置操作不了）。换输入框/
        // 重新全屏时界面层会新建实例，不靠旧实例复活。
        if (released) {
            FileLogger.diagnostic(TAG, "event=tatans-start-after-release-ignored")
            return
        }
        active = this
        this.width = width
        this.height = height
        if (!effective) scheduleRetry()
        if (bound) {
            if (remote != null && !effective) {
                // 穿透可能被读屏重启/进程结束清掉：每次 start 都重发一遍校验。
                if (!applyPassthrough()) rebind()
            }
            // bound 但 remote 还没来（开机绑定卡住）：retryOnce 超时重绑，不再干等。
            return
        }
        val intent = Intent(ACTION).setPackage(PACKAGE)
        bindRequestedAtMs = System.currentTimeMillis()
        bound = runCatching {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrElse {
            FileLogger.diagnostic(TAG, "event=tatans-bind failed error=${it.javaClass.simpleName}")
            false
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-bind requested ok=$bound attempt=$attemptCount width=$width height=$height")
    }

    private fun bindForClear() {
        bindRequestedAtMs = System.currentTimeMillis()
        val intent = Intent(ACTION).setPackage(PACKAGE)
        bound = runCatching {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrElse { false }
        FileLogger.diagnostic(TAG, "event=tatans-clear-stale-bind ok=$bound")
        // 连不上/超时就解绑放弃，不常驻绑定；下次启动再清。
        handler.postDelayed({
            if (remote == null && bound) {
                runCatching { context.unbindService(connection) }
                bound = false
                FileLogger.diagnostic(TAG, "event=tatans-clear-stale-timeout")
            }
        }, BIND_TIMEOUT_MS)
    }

    private fun applyPassthrough(): Boolean {
        val okMode = transact(TRANSACTION_ON_INPUT_MODE_CHANGED) { writeInt(1) }
        val okRegion = transact(TRANSACTION_SET_TOUCH_EXPLORE_PASS_THROUGH) {
            writeInt(0); writeInt(0); writeInt(width); writeInt(height)
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-passthrough set okMode=$okMode okRegion=$okRegion width=$width height=$height")
        if (okMode && okRegion) everApplied = true
        return okMode && okRegion
    }

    /** 全屏关闭/键盘收起：清穿透区（left=-1）、通知退出全屏、解绑。未连上则标记待连上后清。 */
    fun release() {
        if (active === this) active = null
        released = true
        handler.removeCallbacks(retryRunnable)
        retryScheduled = false
        if (!bound) {
            if (everApplied) clearStale(context, "release-unbound-applied")
            return
        }
        if (remote == null) {
            // 还在绑定途中：onServiceConnected 里会 clearAndUnbind；同时先解绑防迟到回调漏清，
            // 但解绑后回调可能不再来，穿透区此时尚未设置（未连上没发过 set），无残留。
            runCatching { context.unbindService(connection) }
            bound = false
            FileLogger.diagnostic(TAG, "event=tatans-passthrough release-before-connect")
            // 曾设过穿透又断开：服务端区域还在，重新绑定清一遍恢复触摸浏览。
            if (everApplied) clearStale(context, "release-no-remote-applied")
            return
        }
        clearAndUnbind()
    }

    private fun clearAndUnbind() {
        // 退出顺序照天坦：先 onInputModeChanged(false) 恢复触摸浏览，再清穿透区域。
        val okMode = transact(TRANSACTION_ON_INPUT_MODE_CHANGED) { writeInt(0) }
        val okRegion = transact(TRANSACTION_SET_TOUCH_EXPLORE_PASS_THROUGH) {
            writeInt(-1); writeInt(0); writeInt(0); writeInt(0)
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-passthrough clear okRegion=$okRegion okMode=$okMode")
        remote = null
        if (bound) {
            runCatching { context.unbindService(connection) }
            bound = false
        }
    }

    private fun transact(code: Int, writeArgs: Parcel.() -> Unit): Boolean {
        val binder = remote ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeStrongBinder(identity)
            data.writeArgs()
            val ok = binder.transact(code, data, reply, 0)
            if (ok) reply.readException()
            ok
        } catch (e: Exception) {
            FileLogger.diagnostic(TAG,
                "event=tatans-transact failed code=$code error=${e.javaClass.simpleName}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "FullscreenSelect"
        private val sharedIdentity: IBinder = Binder()
        @Volatile private var active: TatansPassthrough? = null

        /**
         * 所有退出路径统一清穿透恢复触摸浏览：退出全屏、收起键盘、离开输入框、
         * 窗口隐藏、服务销毁。Compose dispose 可能不及时（退到桌面键盘窗口只是
         * 隐藏不销毁），服务层回调直接清当前活跃实例，不等界面销毁。
         */
        internal fun clearActive(reason: String) {
            val current = active
            FileLogger.diagnostic(TAG, "event=tatans-clear-active reason=$reason had=${current != null}")
            current?.release()
        }

        /**
         * 进程被杀残留：下次服务启动先绑定清一遍（模式关+清区域），
         * 恢复桌面触摸浏览，不等用户关开触摸浏览/重启读屏。
         */
        internal fun clearStale(context: Context, reason: String) {
            FileLogger.diagnostic(TAG, "event=tatans-clear-stale reason=$reason")
            val cleaner = TatansPassthrough(context.applicationContext, clearOnly = true)
            cleaner.bindForClear()
        }
        private const val PACKAGE = "com.android.tback"
        private const val ACTION = "tatans.intent.action.IME_SERVICE"
        private const val DESCRIPTOR = "net.tatans.soundback.ITatansImeService"
        // 事务码照天坦输入法 8.2.8 客户端 Proxy 实测常量。
        private const val TRANSACTION_ON_INPUT_MODE_CHANGED = 2
        private const val TRANSACTION_SET_TOUCH_EXPLORE_PASS_THROUGH = 3
        // 自愈重发间隔与绑定等待超时：开机读屏就绪慢，1.5 秒一轮重发到真生效。
        private const val RETRY_INTERVAL_MS = 1500L
        private const val BIND_TIMEOUT_MS = 3000L
    }
}
