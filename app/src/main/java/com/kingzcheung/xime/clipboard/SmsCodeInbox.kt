package com.kingzcheung.xime.clipboard

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 短信验证码直接交给键盘（同一个进程），不绕系统剪贴板。
 *
 * 以前只走剪贴板：短信到了写进系统剪贴板，键盘再从剪贴板读出来。这条路好几处会丢（用户 12-08「不太稳定」）：
 * - 系统短信应用自己也「自动复制验证码」，紧接着把我们写的那条盖掉：键盘读到的是别人的复制，候选栏不出验证码，
 *   验证码反而当普通复制进了剪贴板历史。
 * - 键盘收着时短信到了，弹出键盘只补读最新那一条；中间有别的复制、或系统那会儿不给读，就没了。
 * - 有的系统在后台写剪贴板会被拦或弹确认。
 * 现在验证码一到（主路通知读取、短信广播兜底，见 VerificationCodeIntake）先交到这里，
 * 候选栏从这里拿；系统剪贴板照旧写一份，只为手动粘贴。
 *
 * 只在内存里放验证码；收到短信、认出验证码的时间另记（不记内容），设置页据此告诉用户短信到没到 CyIME。
 */
object SmsCodeInbox {
    data class Code(val text: String, val arrivedAt: Long)

    private val _latest = MutableStateFlow<Code?>(null)
    val latest: StateFlow<Code?> = _latest.asStateFlow()

    fun post(code: String, arrivedAt: Long) {
        if (!VerificationCodeExtractor.isCode(code)) return
        _latest.value = Code(code, arrivedAt)
    }

    // 第二十四版：验证码同时存应用私有存储（10 分钟过期自动删）。
    // 以前只放内存，短信到时键盘进程被系统杀掉、再打开键盘内存里就没了，
    // 按钮只会说无验证码（用户开关权限都开了仍没有）。
    private const val KEY_CODE = "latest_code"
    private const val KEY_CODE_AT = "latest_code_at"
    const val CODE_TTL_MS = 10 * 60_000L

    fun post(context: Context, code: String, arrivedAt: Long) {
        post(code, arrivedAt)
        if (!VerificationCodeExtractor.isCode(code)) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CODE, com.kingzcheung.xime.plugin.SecureValueCipher.encrypt(code)).putLong(KEY_CODE_AT, arrivedAt).apply()
    }

    /** 10 分钟内的验证码；内存没有就读私有存储（进程被杀过也能粘贴），过期删掉。 */
    fun latestCode(context: Context): Code? {
        val now = System.currentTimeMillis()
        _latest.value?.takeIf { now - it.arrivedAt < CODE_TTL_MS }?.let { return it }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val code = prefs.getString(KEY_CODE, null)?.let { com.kingzcheung.xime.plugin.SecureValueCipher.decrypt(it) }
        val at = prefs.getLong(KEY_CODE_AT, 0L)
        if (code == null || at <= 0L) return null
        if (now - at >= CODE_TTL_MS || !VerificationCodeExtractor.isCode(code)) {
            prefs.edit().remove(KEY_CODE).remove(KEY_CODE_AT).apply()
            return null
        }
        return Code(code, at).also { _latest.value = it }
    }

    // —— 收到情况：只记时间，不记短信和验证码 ——

    private const val PREFS = "sms_code_status"
    private const val KEY_LAST_SMS = "last_sms_at"
    private const val KEY_LAST_CODE = "last_code_at"

    /** 收到一条带验证码字样的消息（通知或短信，开关开着时才会到这里）；[recognized]：认出了验证码。 */
    fun recordSms(context: Context, at: Long, recognized: Boolean) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_SMS, at)
        if (recognized) edit.putLong(KEY_LAST_CODE, at)
        edit.apply()
    }

    data class Status(val lastSmsAt: Long, val lastCodeAt: Long)

    fun status(context: Context): Status {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Status(prefs.getLong(KEY_LAST_SMS, 0L), prefs.getLong(KEY_LAST_CODE, 0L))
    }
}
