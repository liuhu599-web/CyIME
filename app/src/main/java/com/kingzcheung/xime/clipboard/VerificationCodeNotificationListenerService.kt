package com.kingzcheung.xime.clipboard

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 从通知里提取验证码（主路）：短信广播被系统「验证码保护」拦下时（never-received），
 * 短信应用的通知照旧弹出来，通知读取能看到完整内容。
 *
 * 隐私边界：开关关着时连通知文字都不读；开着也只在文字带验证码关键词时才提取，
 * 不保存、不上传通知内容，日志只记来源和认没认出。提取到的码交 [VerificationCodeIntake]，
 * 与短信广播兜底共用 SmsCodeInbox、剪贴板、发到其他设备和朗读提示。
 *
 * 需要用户在系统设置里允许「通知读取」（特殊权限，不能弹窗申请），设置页有引导行。
 */
class VerificationCodeNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        // 刚允许通知读取、或进程被杀后重连时，验证码通知可能还挂在通知栏里：
        // 扫一遍 10 分钟内的现存通知，把最新一条带码的补进来，用户不用再等下一条短信验证。
        if (!SettingsPreferences.isSmsCodeEnabled(this)) return
        val now = System.currentTimeMillis()
        val candidates = runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { usable(it) && now - it.postTime < SmsCodeInbox.CODE_TTL_MS }
            .sortedByDescending { it.postTime }
        for (sbn in candidates) {
            val texts = notificationTexts(sbn.notification)
            val code = VerificationCodeNotificationText.extract(texts) ?: continue
            VerificationCodeIntake.deliver(this, code, sbn.postTime.coerceAtMost(now), SOURCE)
            return
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!usable(sbn)) return
        // 开关关着就不读通知文字（用户关掉功能即等于不让看）。
        if (!SettingsPreferences.isSmsCodeEnabled(this)) return
        val now = System.currentTimeMillis()
        // 旧通知被更新重发时 postTime 还是原来那刻：超过有效期的码不复活。
        if (now - sbn.postTime >= SmsCodeInbox.CODE_TTL_MS) return
        val texts = notificationTexts(sbn.notification)
        // 普通通知（聊天、新闻……）不带验证码关键词：不提取、不记状态、不打扰。
        if (!VerificationCodeNotificationText.hasKeyword(texts)) return
        val code = VerificationCodeNotificationText.extract(texts)
        VerificationCodeIntake.deliver(this, code, sbn.postTime.coerceAtMost(now), SOURCE)
    }

    override fun onListenerDisconnected() {
        // 系统偶尔断开监听（更新、省电策略）：请求重绑，免得用户以为开着其实已停。
        runCatching {
            requestRebind(ComponentName(this, VerificationCodeNotificationListenerService::class.java))
        }
    }

    private fun usable(sbn: StatusBarNotification): Boolean =
        sbn.packageName != packageName &&
            // 分组汇总通知常带旧内容，子通知各自会来；常驻通知不是验证码。
            sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            !sbn.isOngoing

    /**
     * 一条通知里可能装着验证码的文字，按可信顺序排：展开正文、正文、
     * 对话式通知的最后一条消息（历史消息里有旧码，不看）、收件箱式第一行、
     * 副标题、状态栏滚动文字、标题。标题常是发件人，单独排最后，
     * 但「标题写验证码、正文只有数字」的通知靠拼接才认得出，见
     * [VerificationCodeNotificationText.extract]。
     */
    private fun notificationTexts(notification: Notification): List<String> {
        val extras = notification.extras
        fun text(key: String): String? = extras.getCharSequence(key)?.toString()
        val lastMessage = runCatching {
            @Suppress("DEPRECATION")
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
                ?.lastOrNull()?.text?.toString()
        }.getOrNull()
        val firstLine = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.firstOrNull()?.toString()
        return listOf(
            text(Notification.EXTRA_BIG_TEXT),
            text(Notification.EXTRA_TEXT),
            lastMessage,
            firstLine,
            text(Notification.EXTRA_SUB_TEXT),
            notification.tickerText?.toString(),
            text(Notification.EXTRA_TITLE),
        ).filterNotNull()
    }

    companion object {
        private const val SOURCE = "notification"
    }
}

/** 通知文字里提取验证码的纯逻辑（可单测）：先逐段试，最后整段拼起来试。 */
internal object VerificationCodeNotificationText {
    /** 通知文字再长也只看前面这一段，免得长邮件把提取拖慢或误认。 */
    private const val MAX_CHARS = 8_192

    private fun cleaned(texts: List<String>): List<String> =
        texts.map { it.trim().take(MAX_CHARS) }.filter { it.isNotEmpty() }.distinct()

    fun hasKeyword(texts: List<String>): Boolean =
        cleaned(texts).any { VerificationCodeExtractor.containsKeyword(it) }

    fun extract(texts: List<String>): String? {
        val parts = cleaned(texts)
        for (part in parts) VerificationCodeExtractor.extract(part)?.let { return it }
        // 关键词在标题、数字在正文（或反过来）：逐段都认不出时拼起来再试一次。
        if (parts.size > 1) return VerificationCodeExtractor.extract(parts.joinToString("\n"))
        return null
    }
}

/** 「通知读取」特殊权限：查是否已允许、打开系统设置引导用户允许。 */
object VerificationCodeNotificationAccess {
    fun isGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /**
     * 打开系统通知读取设置。Android 11 起能直达本应用那一页（只有一个允许开关），
     * 读屏用户不用在列表里找；个别系统不认这个页面时退回列表页，再不行退回应用信息页。
     * 返回是否成功打开了某个页面，调用方据此朗读下一步。
     */
    fun openSettings(context: Context): Boolean {
        val intents = buildList {
            if (com.kingzcheung.xime.platform.AndroidPlatform.notificationListenerDetail) {
                add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(context, VerificationCodeNotificationListenerService::class.java)
                        .flattenToString()))
            }
            add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", context.packageName, null)))
        }
        for (intent in intents) {
            val opened = runCatching {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (opened) return true
        }
        return false
    }
}
