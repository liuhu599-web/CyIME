package com.kingzcheung.xime.speech

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #309：只把蓝牙耳机的通话麦克风当耳机麦克风；手机自带、有线、只放音乐的蓝牙声道都不算。 */
class BluetoothMicRouteTest {
    @Test fun onlyHeadsetCallMicsCount() {
        assertTrue(BluetoothMicRoute.isHeadsetMic(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertTrue(BluetoothMicRoute.isHeadsetMic(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertFalse(BluetoothMicRoute.isHeadsetMic(AudioDeviceInfo.TYPE_BUILTIN_MIC))
        assertFalse(BluetoothMicRoute.isHeadsetMic(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertFalse(BluetoothMicRoute.isHeadsetMic(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
    }

    /** 第30版：拨开关时朗读三句——开+已连接、开+未连接、关（关时不看连没连）。 */
    @Test fun toggleAnnouncementThreeCases() {
        assertEquals("已连接蓝牙耳机，将使用蓝牙耳机麦克风",
            BluetoothMicRoute.toggleAnnouncement(enabled = true, headsetConnected = true))
        assertEquals("未连接蓝牙耳机，将使用手机麦克风",
            BluetoothMicRoute.toggleAnnouncement(enabled = true, headsetConnected = false))
        assertEquals("已关闭蓝牙耳机麦克风，将使用手机麦克风",
            BluetoothMicRoute.toggleAnnouncement(enabled = false, headsetConnected = true))
        assertEquals("已关闭蓝牙耳机麦克风，将使用手机麦克风",
            BluetoothMicRoute.toggleAnnouncement(enabled = false, headsetConnected = false))
    }

    /** 第30版：空结果提示按实际路由——走了蓝牙提耳机，走了手机麦提手机麦，不知道说通用的。 */
    @Test fun emptyNoticeFollowsActualRoute() {
        assertEquals(
            "没有识别到文字。这次用的是蓝牙耳机麦克风，请靠近耳机麦克风再说一次；" +
                "不想用耳机麦克风，可在语音转文本设置里关掉",
            BluetoothMicRoute.emptyRecognitionNotice(MicRouteKind.BLUETOOTH))
        assertEquals("没有识别到文字，请靠近手机麦克风再说一次",
            BluetoothMicRoute.emptyRecognitionNotice(MicRouteKind.BUILTIN))
        assertEquals("没有识别到文字，请靠近麦克风再说一次",
            BluetoothMicRoute.emptyRecognitionNotice(MicRouteKind.UNKNOWN))
    }

    /** 目标路由：开着且连着耳机才走蓝牙；关着、或开着没连，都回退手机麦。 */
    @Test fun targetRouteFallsBackToBuiltin() {
        assertEquals(MicRouteKind.BLUETOOTH,
            BluetoothMicRoute.targetRoute(wanted = true, headsetFound = true))
        assertEquals(MicRouteKind.BUILTIN,
            BluetoothMicRoute.targetRoute(wanted = true, headsetFound = false))
        assertEquals(MicRouteKind.BUILTIN,
            BluetoothMicRoute.targetRoute(wanted = false, headsetFound = true))
        assertEquals(MicRouteKind.BUILTIN,
            BluetoothMicRoute.targetRoute(wanted = false, headsetFound = false))
    }

    /** 实际路由以系统报的 routedDevice 为准；没报时退回打算走的那支；报的是别的输入就 UNKNOWN。 */
    @Test fun actualRoutePrefersRoutedDevice() {
        // 系统说走了蓝牙/内置，哪怕打算走的是另一支，也按系统报的算
        assertEquals(MicRouteKind.BLUETOOTH, BluetoothMicRoute.actualRoute(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, MicRouteKind.BUILTIN))
        assertEquals(MicRouteKind.BLUETOOTH, BluetoothMicRoute.actualRoute(
            AudioDeviceInfo.TYPE_BLE_HEADSET, null))
        assertEquals(MicRouteKind.BUILTIN, BluetoothMicRoute.actualRoute(
            AudioDeviceInfo.TYPE_BUILTIN_MIC, MicRouteKind.BLUETOOTH))
        // 系统没报（null / TYPE_UNKNOWN）：退回打算走的那支；打算也不知道就 UNKNOWN
        assertEquals(MicRouteKind.BLUETOOTH,
            BluetoothMicRoute.actualRoute(null, MicRouteKind.BLUETOOTH))
        assertEquals(MicRouteKind.BUILTIN, BluetoothMicRoute.actualRoute(
            AudioDeviceInfo.TYPE_UNKNOWN, MicRouteKind.BUILTIN))
        assertEquals(MicRouteKind.UNKNOWN, BluetoothMicRoute.actualRoute(null, null))
        // 系统报的是有线耳机等别的输入：不冒充蓝牙/手机麦，提示走通用句
        assertEquals(MicRouteKind.UNKNOWN, BluetoothMicRoute.actualRoute(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, MicRouteKind.BUILTIN))
    }

    /** 第31版：多支内置麦优先底麦——地址含 bottom 先选，其次位置 y 最小，全未知退第一个。 */
    @Test fun builtinMicPrefersBottom() {
        data class Mic(val label: String?, val y: Float?)
        fun pick(mics: List<Mic>) = BluetoothMicRoute.pickBuiltinMic(mics, { it.label }, { it.y })
        // 地址/描述含 bottom（不分大小写）优先，哪怕排在后面、位置也报得更高。
        assertEquals("Bottom", pick(listOf(
            Mic("top", 0.01f), Mic("Bottom", 0.14f), Mic("back", 0.07f)))?.label)
        // 没有 bottom 字样：全部位置已知时取 y 最小（最靠底部）。
        assertEquals("main", pick(listOf(
            Mic("top", 0.14f), Mic("main", 0.01f), Mic("back", 0.07f)))?.label)
        // 有位置未知就不猜（已知的可能正是顶麦），退回第一个。
        assertEquals("top", pick(listOf(Mic("top", 0.14f), Mic(null, null)))?.label)
        // 位置并列分不出底麦、单支、空列表都退回第一个/空。
        assertEquals("a", pick(listOf(Mic("a", 0.05f), Mic("b", 0.05f)))?.label)
        assertEquals("only", pick(listOf(Mic("only", null)))?.label)
        assertEquals(null, pick(emptyList()))
    }

    /** 第31版：通话声道会话代次——旧会话收尾不清新会话声道，打开失败不动已有状态。 */
    @Test fun routeSessionGateIsolatesQuickRepress() {
        val gate = RouteSessionGate()
        val first = gate.begin(ok = true)!!
        // 快速连按：新会话重新打开声道，旧会话随后收尾被挡下。
        val second = gate.begin(ok = true)!!
        assertFalse(gate.end(first))
        assertTrue(gate.end(second))
        // 已放开后再结束一次不重复放开。
        assertFalse(gate.end(second))
        // 打开失败不发代次，旧会话仍能用自己的代次收尾。
        val third = gate.begin(ok = true)!!
        assertEquals(null, gate.begin(ok = false))
        assertTrue(gate.end(third))
    }
}
