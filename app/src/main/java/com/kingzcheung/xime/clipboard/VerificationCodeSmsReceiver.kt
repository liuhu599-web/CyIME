package com.kingzcheung.xime.clipboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 短信广播兜底：主路已改通知读取（见 VerificationCodeNotificationListenerService），
 * 因为小米等系统的「验证码保护」会把验证码短信广播拦下、第三方应用收不到（never-received）。
 * 以前已授予接收短信权限的机器上广播照旧能到时，这条路继续工作，
 * 两路同一条码由 VerificationCodeIntake 去重。设置里不再申请短信权限。
 */
class VerificationCodeSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // 排查日志记原因（只记开关/权限/认没认出，不记短信和验证码内容）。
        com.kingzcheung.xime.util.FileLogger.init(context)
        val enabled = SettingsPreferences.isSmsCodeEnabled(context)
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (!enabled || !granted) {
            com.kingzcheung.xime.util.FileLogger.diagnostic("SmsCode",
                "source=sms received ignored enabled=$enabled permission=$granted")
            return
        }
        val arrivedAt = System.currentTimeMillis()
        // 个别系统发来的短信解析不了（格式坏、双卡字段不全），解析失败不能让整个接收崩掉。
        val body = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().joinToString("") { it?.messageBody.orEmpty() }
        }.onFailure { Log.w(TAG, "Could not read SMS", it) }.getOrNull().orEmpty()
        val code = VerificationCodeExtractor.extract(body)
        com.kingzcheung.xime.util.FileLogger.diagnostic("SmsCode",
            "source=sms received bodyChars=${body.length}")
        VerificationCodeIntake.deliver(context, code, arrivedAt, "sms")
    }

    companion object {
        const val CLIP_LABEL = "cyime_verification_code"
        private const val TAG = "VerificationCodeSms"
    }
}
