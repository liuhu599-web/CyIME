package com.kingzcheung.xime.clipboard

import android.content.ClipData
import android.content.Context
import android.os.PersistableBundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/**
 * 验证码的两条来路（通知读取、短信广播兜底）共用的交付口：
 * 记收到情况 → 交 SmsCodeInbox → 写系统剪贴板一份 → 发给已配对设备 → 朗读提示。
 *
 * 同一条验证码常两路都到（通知和短信广播先后几秒），或同一条通知被系统更新重发：
 * [isDuplicate] 认出是同一条就只记状态，不重复复制、不重复发送、不重复朗读，
 * 也不刷新到达时间（免得通知反复更新把 10 分钟有效期越拖越长）。
 * 日志只记来源和认没认出，绝不记通知/短信内容和验证码本身。
 */
object VerificationCodeIntake {
    private const val TAG = "VerificationCodeIntake"

    /** 同一验证码在这个窗口内再到，算同一条的重复到达。 */
    const val DUPLICATE_WINDOW_MS = 60_000L

    internal fun isDuplicate(existing: SmsCodeInbox.Code?, code: String, arrivedAt: Long): Boolean =
        existing != null && existing.text == code &&
            arrivedAt - existing.arrivedAt <= DUPLICATE_WINDOW_MS

    /**
     * [code] 为 null 表示这条消息带验证码字样但没认出码（或短信里根本没有码）：
     * 只记收到情况，设置页和粘贴按钮据此告诉用户卡在哪一步。
     */
    @Synchronized
    fun deliver(context: Context, code: String?, arrivedAt: Long, source: String) {
        com.kingzcheung.xime.util.FileLogger.init(context)
        SmsCodeInbox.recordSms(context, arrivedAt, code != null)
        if (code == null) {
            com.kingzcheung.xime.util.FileLogger.diagnostic("SmsCode",
                "source=$source recognized=false")
            return
        }
        if (isDuplicate(SmsCodeInbox.latestCode(context), code, arrivedAt)) {
            com.kingzcheung.xime.util.FileLogger.diagnostic("SmsCode",
                "source=$source recognized=true duplicate=true")
            return
        }
        com.kingzcheung.xime.util.FileLogger.diagnostic("SmsCode",
            "source=$source recognized=true duplicate=false")
        // 先直接交给键盘（同一进程），候选栏和粘贴验证码按钮从这里拿，见 SmsCodeInbox。
        SmsCodeInbox.post(context, code, arrivedAt)
        // 系统剪贴板照旧写一份，给手动粘贴；后台写剪贴板被系统拦下也不影响候选栏。
        runCatching {
            val clip = ClipData.newPlainText(VerificationCodeSmsReceiver.CLIP_LABEL, code)
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(clip)
        }.onFailure { Log.w(TAG, "Could not copy verification code", it) }
        // 「验证码发到其他设备」开着才发，只发给已配对的设备，见 VerificationCodeRelay。
        com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.send(context, code, arrivedAt)
        announce(context)
    }

    /**
     * 朗读提示：只说已获取、不念数字（旁边有人时不泄露，数字点粘贴按钮直接上屏）。
     * 用无障碍公告事件交给正在运行的读屏（天坦/TalkBack）念；没开读屏就不出声，
     * 候选栏和剪贴板照旧有码。后台服务没有窗口，只能走 AccessibilityManager 这条路。
     */
    // TYPE_ANNOUNCEMENT 虽标了弃用，View.announceForAccessibility 内部走的还是它，后台没有窗口只能直发。
    @Suppress("DEPRECATION")
    private fun announce(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return
            if (!am.isEnabled) return
            val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT).apply {
                packageName = context.packageName
                className = javaClass.name
                text.add("已获取验证码，点粘贴验证码按钮上屏")
            }
            am.sendAccessibilityEvent(event)
        }.onFailure { Log.w(TAG, "Could not announce verification code", it) }
    }
}
