package com.kingzcheung.xime.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Devices
import androidx.compose.material.icons.twotone.Notifications
import androidx.compose.material.icons.twotone.Sms
import androidx.compose.material3.MaterialTheme
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kingzcheung.xime.clipboard.VerificationCodeNotificationAccess
import com.kingzcheung.xime.settings.SettingsPreferences

@Composable
/** [inSection] false：只画这几行，放进调用方自己的分组（剪贴板页的「隐私」）。 */
internal fun VerificationCodeSettings(inSection: Boolean = true) {
    val context = LocalContext.current
    val view = LocalView.current
    // 主路是通知读取；以前已授予接收短信权限的，短信广播兜底也算能用。
    fun notificationAccess() = VerificationCodeNotificationAccess.isGranted(context)
    fun smsGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
        PackageManager.PERMISSION_GRANTED
    var prefEnabled by remember { mutableStateOf(SettingsPreferences.isSmsCodeEnabled(context)) }
    var access by remember { mutableStateOf(notificationAccess()) }
    var sms by remember { mutableStateOf(smsGranted()) }
    val enabled = prefEnabled && (access || sms)
    var status by remember { mutableStateOf(com.kingzcheung.xime.clipboard.SmsCodeInbox.status(context)) }
    // 朗读提示行：开关/权限状态一变就写一句并以 liveRegion 念出来，读屏用户不用摸着找变化。
    var announcement by remember { mutableStateOf<String?>(null) }
    val deliveryStatus by com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.lastStatus.collectAsState()
    LaunchedEffect(context) { com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.status(context) }
    fun openNotificationAccess() {
        val guide = "正在打开系统通知读取设置，请找到 CyIME 验证码通知读取，打开允许读取通知的开关，再返回这里。"
        announcement = guide
        view.announceForAccessibility(guide)
        if (!VerificationCodeNotificationAccess.openSettings(context)) {
            val failed = "没能打开系统设置，请手动到系统设置里搜索通知读取，允许 CyIME 读取通知。"
            announcement = failed
            view.announceForAccessibility(failed)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        status = com.kingzcheung.xime.clipboard.SmsCodeInbox.status(context)
        com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.status(context)
        val wasAccess = access
        access = notificationAccess()
        sms = smsGranted()
        prefEnabled = SettingsPreferences.isSmsCodeEnabled(context)
        if (prefEnabled && access && !wasAccess) {
            announcement = "通知读取权限已开启，验证码自动获取已打开。收到验证码通知后会朗读提示已获取，点粘贴验证码按钮上屏。"
        }
    }
    // 「同步剪贴板」在上面的设备面板里开关，这里跟着变。
    fun syncOn() = SettingsPreferences.isClipboardSyncEnabled(context) &&
        SettingsPreferences.getClipboardSyncPluginId(context) == com.kingzcheung.xime.clipboard.sync.WindowsDevices.ID
    var syncEnabled by remember { mutableStateOf(syncOn()) }
    var sendToDevices by remember { mutableStateOf(SettingsPreferences.isSmsCodeSyncEnabled(context)) }
    DisposableEffect(context) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> syncEnabled = syncOn() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // 开关显示的是用户意愿（prefEnabled）：权限还没开时开关是开着的、下面有引导行，
    // 用户也能拨回去取消；真正生效与否看 enabled（意愿 + 通知读取/短信权限）。
    VerificationCodeSettingsCard(prefEnabled, notificationAccess = access,
        showGuide = prefEnabled && !access && !sms,
        announcement = announcement,
        receiveStatus = verificationCodeReceiveStatus(enabled, status), inSection = inSection,
        onToggle = { checked ->
            SettingsPreferences.setSmsCodeEnabled(context, checked)
            prefEnabled = checked
            when {
                !checked -> announcement = "验证码自动获取已关闭，不再读取通知里的验证码。"
                access || sms -> announcement = "验证码自动获取已开启。收到验证码通知后会朗读提示已获取，点粘贴验证码按钮上屏。"
                // 开关先记住，再引导去开通知读取；回来 ON_RESUME 会念已开启。
                else -> openNotificationAccess()
            }
        },
        onOpenNotificationAccess = ::openNotificationAccess,
        sendToDevices = sendToDevices, sendLock = verificationCodeSendLock(enabled, syncEnabled),
        sendStatus = verificationCodeSendStatus(enabled, sendToDevices, syncEnabled, deliveryStatus),
        onSendToDevices = {
            SettingsPreferences.setSmsCodeSyncEnabled(context, it)
            sendToDevices = it
        })
}

/**
 * 开着时告诉用户验证码到没到 CyIME（只看时间，不看内容）。主路改通知读取后，
 * 收不到多半是通知读取没允许、或短信应用的通知隐藏了敏感内容（只显示「验证码已隐藏」）。
 */
internal fun verificationCodeReceiveStatus(enabled: Boolean, status: com.kingzcheung.xime.clipboard.SmsCodeInbox.Status,
    format: (Long) -> String = { java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) }): List<String> {
    if (!enabled) return emptyList()
    if (status.lastSmsAt <= 0L) return listOf(CODE_NOT_RECEIVED, CODE_BLOCKED_HINT)
    val last = if (status.lastCodeAt == status.lastSmsAt) "最近收到验证码消息：${format(status.lastSmsAt)}，认出了验证码"
        else "最近收到验证码消息：${format(status.lastSmsAt)}，里面没认出验证码"
    return if (status.lastCodeAt > 0L && status.lastCodeAt != status.lastSmsAt) listOf(last, "最近认出验证码：${format(status.lastCodeAt)}")
        else listOf(last)
}

internal const val CODE_NOT_RECEIVED = "开启后还没从通知或短信里读到过验证码。"
internal const val CODE_BLOCKED_HINT = "收到验证码后这里没有变化：请确认已允许 CyIME 读取通知，" +
    "并把短信应用的通知设为显示完整内容（不要隐藏敏感内容）；通知里只显示「验证码已隐藏」时提取不到。"

internal const val NOTIFICATION_ACCESS_GUIDE = "还差一步：点下面「通知读取权限」，在系统设置里找到" +
    "「CyIME 验证码通知读取」并打开允许开关。若开关是灰的，先到系统设置的应用信息里点右上角菜单，" +
    "选「允许受限设置」，再回来打开。"

/** 「验证码发到其他设备」要先有验证码、先连着设备同步；缺哪个就锁住并说明。 */
internal fun verificationCodeSendLock(smsCodeOn: Boolean, syncOn: Boolean): String? = when {
    !smsCodeOn -> "需先打开「验证码自动获取」"
    !syncOn -> "需先在「剪贴板同步」里打开同步"
    else -> null
}

internal fun verificationCodeSendStatus(
    smsCodeOn: Boolean,
    sendOn: Boolean,
    syncOn: Boolean,
    delivery: com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.DeliveryStatus,
    format: (Long) -> String = { java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) },
): List<String> {
    if (!smsCodeOn || !sendOn || !syncOn) return emptyList()
    if (delivery.at <= 0L) return listOf("开启后还没有发送过验证码（仅通过局域网直连发送，不经网盘）。")
    return if (delivery.delivered) listOf("最近发送验证码：${format(delivery.at)}，已发到其他设备")
    else listOf("最近发送验证码失败（${format(delivery.at)}）：${delivery.reason.ifBlank { "未能连上对端设备" }}")
}

@Composable
internal fun VerificationCodeSettingsCard(checked: Boolean, notificationAccess: Boolean = false,
    showGuide: Boolean = false, announcement: String? = null,
    receiveStatus: List<String> = emptyList(),
    sendToDevices: Boolean = false, sendLock: String? = null, sendStatus: List<String> = emptyList(),
    onSendToDevices: (Boolean) -> Unit = {},
    onOpenNotificationAccess: () -> Unit = {},
    inSection: Boolean = true,
    onToggle: (Boolean) -> Unit) {
    if (inSection) SettingsSection(title = "验证码", content = {
        VerificationCodeRows(checked, notificationAccess, showGuide, announcement, receiveStatus,
            sendToDevices, sendLock, sendStatus, onSendToDevices, onOpenNotificationAccess, onToggle)
    }) else VerificationCodeRows(checked, notificationAccess, showGuide, announcement, receiveStatus,
        sendToDevices, sendLock, sendStatus, onSendToDevices, onOpenNotificationAccess, onToggle)
}

@Composable
private fun VerificationCodeRows(checked: Boolean, notificationAccess: Boolean, showGuide: Boolean,
    announcement: String?, receiveStatus: List<String>, sendToDevices: Boolean, sendLock: String?,
    sendStatus: List<String>, onSendToDevices: (Boolean) -> Unit,
    onOpenNotificationAccess: () -> Unit, onToggle: (Boolean) -> Unit) {
        Column {
            SettingsToggleItem(Icons.TwoTone.Sms, "验证码自动获取",
                "从短信等通知里提取验证码，自动复制并可点粘贴验证码按钮上屏；不保存通知内容，10 分钟后删除",
                checked, onToggle)
            if (announcement != null) Text(announcement,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            for (line in receiveStatus) Text(line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (showGuide) Text(NOTIFICATION_ACCESS_GUIDE,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            SettingsItem(Icons.TwoTone.Notifications, "通知读取权限",
                if (notificationAccess) "已允许读取通知，只提取验证码，不保存通知内容；点这里可到系统设置里关闭"
                else "点这里打开系统设置，允许 CyIME 读取通知，才能从短信通知里提取验证码",
                onClick = onOpenNotificationAccess, showArrow = true,
                status = if (notificationAccess) "已开启" else "未开启",
                statusTone = if (notificationAccess) SettingsStatusTone.OK else SettingsStatusTone.WARNING)
            SettingsToggleItem(Icons.TwoTone.Devices, "验证码发到其他设备",
                "只发给已配对的设备，不进历史，3 分钟后清除",
                sendToDevices && sendLock == null, onSendToDevices, lockMessage = sendLock)
            for (line in sendStatus) Text(line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (line.contains("失败")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
}
