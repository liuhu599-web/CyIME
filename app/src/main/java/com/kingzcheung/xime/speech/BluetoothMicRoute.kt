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
    private var routed = false

    /** 蓝牙耳机的通话麦克风；没有连着时为 null。只放音乐的 A2DP 声道不算。 */
    fun input(): AudioDeviceInfo? = runCatching {
        audio?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull { isHeadsetMic(it.type) }
    }.getOrNull()

    /** 手机内置麦克风；关开关/回退时显式指定它，确保走的是手机麦。找不到时 null（系统默认）。 */
    fun builtinInput(): AudioDeviceInfo? = runCatching {
        audio?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
    }.getOrNull()

    /**
     * 打开耳机的通话声道，成功返回 true。失败不抛错：调用方还可以试 setPreferredDevice(耳机麦)，
     * 再不行静默回退手机麦，只记诊断日志。
     */
    @Synchronized
    fun begin(mic: AudioDeviceInfo): Boolean {
        val manager = audio ?: return false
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
        routed = ok
        return ok
    }

    /** 这次录音结束：放开通话声道。没打开过就什么都不做。 */
    @Synchronized
    fun end() {
        if (!routed) return
        routed = false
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
