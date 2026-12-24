package com.kingzcheung.xime.speech

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.kingzcheung.xime.platform.AndroidPlatform

/** 这次录音实际（或打算）走的麦克风。UNKNOWN：没录成或系统报的不是蓝牙/内置，提示只能说通用的。 */
internal enum class MicRouteKind { BLUETOOTH, BUILTIN, UNKNOWN }

/**
 * 「用蓝牙耳机的麦克风」（#309，骑车、手不方便时戴着蓝牙耳机说话）。设置默认关，关着时这里什么都不做。
 *
 * 第30版口径：开关开着且连着带通话麦克风的蓝牙耳机才走耳机麦；没连、通话声道打不开、
 * 指定耳机麦也失败时，静默回退手机麦克风（不朗读、不弹窗，只记诊断日志）。
 * 每次按住说话不播报用哪支麦，只在设置里拨开关时念一次（见 [toggleAnnouncement]）。
 *
 * 开着且连着耳机时：录音前让系统打开耳机的通话声道（Android 12 起 setCommunicationDevice，
 * 之前 startBluetoothSco），录音指定用耳机的麦克风；这次录音结束就放开，音乐回到原来的声道。
 */
internal class BluetoothMicRoute(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    // 通话声道会话代次：快速连按时旧录音线程的收尾不许清掉新会话刚打开的声道。
    private val routeGate = RouteSessionGate()

    /** 蓝牙耳机的通话麦克风；没有连着时为 null。只放音乐的 A2DP 声道不算。 */
    fun input(): AudioDeviceInfo? = runCatching {
        audio?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull { isHeadsetMic(it.type) }
    }.getOrNull()

    /**
     * 手机内置麦克风；关开关/回退时显式指定它，确保走的是手机麦。找不到时 null（系统默认）。
     * 多支内置麦（底麦、顶麦、背麦）优先底麦——说话时离嘴最近、平时语音走的也是它；
     * 拿第一个可能指定到顶麦/背麦，收音明显变差。判断见 [pickBuiltinMic]。
     */
    fun builtinInput(): AudioDeviceInfo? = runCatching {
        val manager = audio ?: return@runCatching null
        val devices = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }.orEmpty()
        if (devices.size <= 1) return@runCatching devices.firstOrNull()
        // MicrophoneInfo 带位置（y 向上）和描述（常是 bottom/top/back），按设备 id 对上。
        val mics = runCatching { manager.microphones }.getOrDefault(emptyList())
        fun micOf(device: AudioDeviceInfo) = mics.firstOrNull { it.id == device.id }
        pickBuiltinMic(devices,
            label = { device ->
                listOfNotNull(device.address, device.productName?.toString(),
                    micOf(device)?.description).joinToString(" ")
            },
            positionY = { device ->
                // POSITION_UNKNOWN 的坐标是正无穷，isFinite 一并挡掉。
                micOf(device)?.position?.y?.takeIf { it.isFinite() }
            })
    }.getOrNull()

    /**
     * 打开耳机的通话声道，成功返回这次的会话代次（结束时原样传给 [end]），失败返回 null。
     * 失败不抛错：调用方还可以试 setPreferredDevice(耳机麦)，再不行静默回退手机麦，
     * 只记诊断日志。失败不碰已有会话状态：旧会话还开着的声道由旧会话自己收尾。
     */
    @Synchronized
    fun begin(mic: AudioDeviceInfo): Long? {
        val manager = audio ?: return null
        val ok = runCatching {
            if (AndroidPlatform.callAudioRoute) {
                val output = manager.availableCommunicationDevices.firstOrNull { it.type == mic.type }
                    ?: return@runCatching false
                manager.setCommunicationDevice(output)
            } else {
                @Suppress("DEPRECATION") manager.startBluetoothSco()
                @Suppress("DEPRECATION") manager.isBluetoothScoOn = true
                true
            }
        }.getOrDefault(false)
        return routeGate.begin(ok)
    }

    /**
     * 这次录音结束：放开通话声道。[generation] 不是当前代次（快速连按、新会话已经
     * 重新打开声道）就什么都不做——旧会话的收尾不许清掉新会话的通话声道。
     */
    @Synchronized
    fun end(generation: Long) {
        if (!routeGate.end(generation)) return
        val manager = audio ?: return
        runCatching {
            if (AndroidPlatform.callAudioRoute) manager.clearCommunicationDevice()
            else {
                @Suppress("DEPRECATION") manager.isBluetoothScoOn = false
                @Suppress("DEPRECATION") manager.stopBluetoothSco()
            }
        }
    }

    companion object {
        /**
         * 多支内置麦里挑底麦（纯函数）：先看地址/名字/描述含 bottom 的；
         * 没有再看位置——全部候选位置都已知时取 y 最小（最靠底部）者，
         * 有未知位置就不猜（已知的那支可能正是顶麦）；再没有退回第一个。
         */
        fun <T> pickBuiltinMic(candidates: List<T>, label: (T) -> String?,
            positionY: (T) -> Float?): T? {
            if (candidates.size <= 1) return candidates.firstOrNull()
            candidates.firstOrNull { label(it)?.contains("bottom", ignoreCase = true) == true }
                ?.let { return it }
            val positions = candidates.map { positionY(it)?.takeIf { y -> y.isFinite() } }
            if (positions.all { it != null }) {
                val lowest = positions.filterNotNull().min()
                // 并列最低（位置报得一样粗）分不出底麦，退回第一个不乱挑。
                if (positions.count { it == lowest } == 1)
                    return candidates[positions.indexOf(lowest)]
            }
            return candidates.first()
        }

        /** 蓝牙耳机的通话麦克风（经典蓝牙 SCO；LE Audio 耳机也算）。A2DP 只是放音乐，不算。 */
        fun isHeadsetMic(type: Int): Boolean =
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET

        /** 设置里拨开开关时探测：现在连着带通话麦克风的蓝牙耳机吗。 */
        fun hasHeadsetMic(context: Context): Boolean = runCatching {
            context.getSystemService(AudioManager::class.java)
                ?.getDevices(AudioManager.GET_DEVICES_INPUTS)
                ?.any { isHeadsetMic(it.type) } == true
        }.getOrDefault(false)

        /** 目标路由：开关开着且连着耳机才走耳机麦，其余一律手机麦（没连自动回退）。 */
        fun targetRoute(wanted: Boolean, headsetFound: Boolean): MicRouteKind =
            if (wanted && headsetFound) MicRouteKind.BLUETOOTH else MicRouteKind.BUILTIN

        /**
         * 设置里拨开关时朗读的那一句（每次按住说话不念，太吵）。
         * 拨开按探测结果二选一；拨关不看耳机连没连。
         */
        fun toggleAnnouncement(enabled: Boolean, headsetConnected: Boolean): String = when {
            !enabled -> "已关闭蓝牙耳机麦克风，将使用手机麦克风"
            headsetConnected -> "已连接蓝牙耳机，将使用蓝牙耳机麦克风"
            else -> "未连接蓝牙耳机，将使用手机麦克风"
        }

        /**
         * 没识别到文字的提示，按这次实际走的麦生成，不再只看开关：
         * 实际走了蓝牙才提耳机，走了手机麦就提手机麦，不知道就说通用的。
         */
        fun emptyRecognitionNotice(route: MicRouteKind): String = when (route) {
            MicRouteKind.BLUETOOTH ->
                "没有识别到文字。这次用的是蓝牙耳机麦克风，请靠近耳机麦克风再说一次；" +
                    "不想用耳机麦克风，可在语音转文本设置里关掉"
            MicRouteKind.BUILTIN -> "没有识别到文字，请靠近手机麦克风再说一次"
            MicRouteKind.UNKNOWN -> "没有识别到文字，请靠近麦克风再说一次"
        }

        /**
         * 实际路由：系统报的 routedDevice 类型为准（蓝牙通话麦/内置麦）；
         * 系统没报（null 或 TYPE_UNKNOWN）时退回打算走的那支（已指定成功或通话声道已打开）；
         * 系统报的是别的输入（有线、USB 等）就老实说 UNKNOWN，提示别瞎指。
         */
        fun actualRoute(routedType: Int?, intended: MicRouteKind?): MicRouteKind = when {
            routedType != null && isHeadsetMic(routedType) -> MicRouteKind.BLUETOOTH
            routedType == AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicRouteKind.BUILTIN
            routedType == null || routedType == AudioDeviceInfo.TYPE_UNKNOWN ->
                intended ?: MicRouteKind.UNKNOWN
            else -> MicRouteKind.UNKNOWN
        }
    }
}

/**
 * 通话声道会话代次门（纯逻辑，可单测）：每次成功打开声道发一个新代次，
 * 只有当前代次的结束才真的放开。快速连按时旧录音线程收尾晚于新会话打开，
 * 旧代次的 end 被挡下，不清新会话的声道；打开失败不发代次、也不动已有状态，
 * 旧会话仍能用自己的代次正常收尾。
 */
internal class RouteSessionGate {
    private var generation = 0L
    private var active = false

    @Synchronized
    fun begin(ok: Boolean): Long? {
        if (!ok) return null
        active = true
        return ++generation
    }

    /** 返回 true 表示这次结束该真的放开声道。 */
    @Synchronized
    fun end(generation: Long): Boolean {
        if (!active || generation != this.generation) return false
        active = false
        return true
    }
}
