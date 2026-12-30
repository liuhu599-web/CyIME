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
 *
 * 调用节奏照天坦原版：进全屏绑定、连上设一次穿透，尺寸变化（工具栏开/关
 * 手势层缩高）再设一次新区域，退出清一次并解绑。绝不周期重设：日志实锤
 * 每 500ms 重设 attempt1-11 才 effective，重设本身反复打断读屏触摸接管，
 * 双指上滑没反应、进设置触摸浏览回不来。只有绑定未就绪（连不上/绑定
 * 死亡/transact 失败）才重试绑定，连上后仍只设一次。
 */
internal class TatansPassthrough(private val context: Context, private val clearOnly: Boolean = false) {
    private var remote: IBinder? = null
    private var bound = false
    private var released = false
    private var width = 0
    private var height = 0
    // 已成功设过的区域：同尺寸重复 start 直接跳过，不重发 transact。
    private var appliedWidth = 0
    private var appliedHeight = 0
    private var applied = false
    // 是否成功发过 set 穿透：断开后 remote 为 null 时 release 无从清，
    // 靠这个标记改走绑定清残留，防半屏进设置上半屏被残留穿透盖住。
    private var everApplied = false
    // 身份 Binder 全进程共用一个：清残留的 cleaner 是新实例，若换身份，
    // 服务端可能按身份认领穿透区、清不掉旧实例设的区域（进设置仍被盖住）。
    private val identity: IBinder = sharedIdentity
    private val handler = Handler(Looper.getMainLooper())
    private var bindAttempts = 0
    // 原始触摸真到达过手势层 = 穿透真生效，只记日志确认，不再触发任何重设。
    @Volatile private var effective = false

    /** 手势层收到原始触摸时调用：穿透真生效，记一次日志。 */
    fun markEffective() {
        if (effective) return
        effective = true
        FileLogger.diagnostic(TAG, "event=tatans-passthrough effective")
    }

    // 绑定看门狗：只管绑定未就绪时重试绑定，绝不重设穿透。
    private val bindWatchdog: Runnable = Runnable {
        if (released || remote != null) return@Runnable
        if (clearOnly) {
            // 清残留连不上就解绑放弃，不常驻绑定；下次启动/进设置再清。
            if (bound) runCatching { context.unbindService(connection) }
            bound = false
            FileLogger.diagnostic(TAG, "event=tatans-clear-stale-timeout")
            return@Runnable
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-bind-timeout attempt=$bindAttempts bound=$bound")
        rebind()
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service
            handler.removeCallbacks(bindWatchdog)
            FileLogger.diagnostic(TAG, "event=tatans-bind connected=${service != null}")
            if (clearOnly && active != null) {
                // 清残留连上时已有新全屏实例在设穿透：旧残留已被新区域覆盖，
                // 再清会把新穿透清掉（手势失效），跳过只解绑。
                FileLogger.diagnostic(TAG, "event=tatans-clear-stale-skipped-active")
                remote = null
                if (bound) runCatching { context.unbindService(connection) }
                bound = false
            } else if (released || clearOnly) {
                // 全屏已退出/启动清残留才连上：立刻清穿透并解绑，不留残留区。
                clearAndUnbind()
            } else if (service != null) {
                bindAttempts = 0
                applyPassthroughOnce()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            FileLogger.diagnostic(TAG, "event=tatans-bind disconnected")
            onBindingLost()
        }

        override fun onBindingDied(name: ComponentName?) {
            FileLogger.diagnostic(TAG, "event=tatans-bind binding-died")
            onBindingLost()
        }

        override fun onNullBinding(name: ComponentName?) {
            FileLogger.diagnostic(TAG, "event=tatans-bind null-binding")
            onBindingLost()
        }
    }

    /** 绑定断开/死亡：区域可能已被服务端清掉，标记未设并重试绑定，连上只设一次。 */
    private fun onBindingLost() {
        remote = null
        applied = false
        if (released) return
        if (clearOnly) {
            if (bound) runCatching { context.unbindService(connection) }
            bound = false
            return
        }
        rebind()
    }

    private fun rebind() {
        if (released || clearOnly) return
        handler.removeCallbacks(bindWatchdog)
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        remote = null
        applied = false
        if (++bindAttempts > MAX_BIND_ATTEMPTS) {
            FileLogger.diagnostic(TAG, "event=tatans-bind giveup attempts=$bindAttempts")
            return
        }
        FileLogger.diagnostic(TAG, "event=tatans-rebind attempt=$bindAttempts")
        bind()
    }

    private fun bind() {
        val intent = Intent(ACTION).setPackage(PACKAGE)
        bound = runCatching {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrElse {
            FileLogger.diagnostic(TAG, "event=tatans-bind failed error=${it.javaClass.simpleName}")
            false
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-bind requested ok=$bound attempt=$bindAttempts width=$width height=$height")
        handler.removeCallbacks(bindWatchdog)
        if (bound) handler.postDelayed(bindWatchdog, BIND_TIMEOUT_MS)
        else if (!clearOnly && !released) handler.postDelayed(bindWatchdog, BIND_TIMEOUT_MS)
    }

    /**
     * 全屏开启/尺寸变化：绑定并（连上后）设穿透区 [0,0,width,height] 一次。
     * 同尺寸重复调用直接跳过（校验循环/hover 都不许再重设打断接管）；
     * 尺寸真变了（工具栏开/关）才设一次新区域。
     */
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
        if (width == this.width && height == this.height && (applied || bound)) return
        this.width = width
        this.height = height
        if (remote != null) {
            applyPassthroughOnce()
        } else if (!bound) {
            bindAttempts = 0
            bind()
        }
        // bound 但 remote 还没来：看门狗超时重试绑定，连上后 onServiceConnected 设一次。
    }

    private fun bindForClear() {
        bind()
    }

    /** 设穿透一次：同区域已设过跳过；transact 失败判定绑定已死，重绑后连上再设。 */
    private fun applyPassthroughOnce() {
        if (released || clearOnly || remote == null) return
        if (applied && appliedWidth == width && appliedHeight == height) return
        val okMode = transact(TRANSACTION_ON_INPUT_MODE_CHANGED) { writeInt(1) }
        val okRegion = transact(TRANSACTION_SET_TOUCH_EXPLORE_PASS_THROUGH) {
            writeInt(0); writeInt(0); writeInt(width); writeInt(height)
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-passthrough set okMode=$okMode okRegion=$okRegion width=$width height=$height")
        if (okMode && okRegion) {
            applied = true
            appliedWidth = width
            appliedHeight = height
            everApplied = true
        } else {
            applied = false
            rebind()
        }
    }

    /** 全屏关闭/键盘收起/进设置：清穿透一次恢复触摸浏览并解绑。重复调用无操作。 */
    fun release() {
        if (active === this) active = null
        if (released) return
        released = true
        handler.removeCallbacks(bindWatchdog)
        if (!bound) {
            if (everApplied) clearStale(context, "release-unbound-applied")
            return
        }
        if (remote == null) {
            // 还在绑定途中：先解绑防迟到回调；穿透区此时尚未设置（未连上没发过 set），无残留。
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
        handler.removeCallbacks(bindWatchdog)
        // 退出顺序照天坦：先 onInputModeChanged(false) 恢复触摸浏览，再清穿透区域。
        val okMode = transact(TRANSACTION_ON_INPUT_MODE_CHANGED) { writeInt(0) }
        val okRegion = transact(TRANSACTION_SET_TOUCH_EXPLORE_PASS_THROUGH) {
            writeInt(-1); writeInt(0); writeInt(0); writeInt(0)
        }
        FileLogger.diagnostic(TAG,
            "event=tatans-passthrough clear okRegion=$okRegion okMode=$okMode")
        applied = false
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
         * 窗口隐藏、服务销毁、进设置。Compose dispose 可能不及时（退到桌面键盘
         * 窗口只是隐藏不销毁），服务层回调直接清当前活跃实例，不等界面销毁。
         */
        internal fun clearActive(reason: String) {
            val current = active
            FileLogger.diagnostic(TAG, "event=tatans-clear-active reason=$reason had=${current != null}")
            current?.release()
        }

        /**
         * 进程被杀残留/进设置兜底：绑定清一遍（模式关+清区域），
         * 恢复触摸浏览，不等用户关开触摸浏览/重启读屏。只清一次就解绑。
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
        // 绑定等待超时：只重试绑定，不重设穿透。连续重绑上限防服务端拒绝时死循环。
        private const val BIND_TIMEOUT_MS = 3000L
        private const val MAX_BIND_ATTEMPTS = 5
    }
}
