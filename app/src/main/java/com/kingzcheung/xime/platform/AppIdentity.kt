package com.kingzcheung.xime.platform

import com.kingzcheung.xime.BuildConfig

/**
 * 第31版名字版本统一：本应用对外叫「离线输入法」，版本 1.31.0 第31版，基于上游 CyIME 1.16.13。
 *
 * 这里只放名字/版本/导出命名的常量与拼法，单测见 AppIdentityTest。
 * 注意：AndroidManifest 里的输入法服务与通知读取 label 必须写字面量（系统更新途中读不到资源时会退回类名），
 * 那两处与 [NAME]、[NOTIFICATION_LISTENER_LABEL] 一字不差，改名时三处一起改。
 * 包名、组件名、文件格式协议标识（备份/剪贴板 JSON 的 app 字段、format 串、同步码、WebDAV 文件夹等）
 * 不在这里、也不随改名动，仍是 CyIME 那一套，旧文件与电脑端照常互认。
 */
object AppIdentity {
    const val NAME = "离线输入法"
    const val ENGLISH_NAME = "OfflineIME"
    const val SETTINGS_TITLE = "离线输入法设置"
    const val ABOUT_TITLE = "关于离线输入法"
    const val NOTIFICATION_LISTENER_LABEL = "离线输入法验证码通知读取"
    const val CALL_CAPTION_LABEL = "离线输入法通话字幕"

    /** 导出文件统一前缀：剪贴板/备份/配置/词库/自学习词库/反馈都以它开头。 */
    const val EXPORT_PREFIX = "离线输入法-"

    const val SELF_LEARN_FILE_NAME = "离线输入法-自学习词库.txt"
    const val SELF_LEARN_HEADER = "# 离线输入法自学习词库"

    const val DIAGNOSTIC_LOG_PREFIX = "离线输入法-诊断日志-"

    /** 导出诊断日志文件名，如「离线输入法-诊断日志-2026-12-24.log」；[date] 为 yyyy-MM-dd。 */
    fun diagnosticLogFileName(date: String): String = "$DIAGNOSTIC_LOG_PREFIX$date.log"

    fun isDiagnosticLogFileName(name: String): Boolean =
        name.startsWith(DIAGNOSTIC_LOG_PREFIX) && name.endsWith(".log")

    /**
     * 日志头第一行：「离线输入法 1.31.0 第31版 (20261639) | 机型」。
     * 分享出去的日志一眼看出是哪一版、什么手机。
     */
    fun logHeaderLine(
        deviceLabel: String,
        versionName: String = BuildConfig.VERSION_NAME,
        edition: Int = BuildConfig.SR_EDITION,
        versionCode: Int = BuildConfig.VERSION_CODE,
    ): String = "$NAME $versionName 第${edition}版 ($versionCode) | $deviceLabel"

    /** 关于页第二行：「第31版·版本1.31.0 (20261639)」。 */
    fun aboutVersionLine(
        versionName: String = BuildConfig.VERSION_NAME,
        edition: Int = BuildConfig.SR_EDITION,
        versionCode: Int = BuildConfig.VERSION_CODE,
    ): String = "第${edition}版·版本$versionName ($versionCode)"

    /** 关于页第三行：「基于CyIME 1.16.13·构建<hash>」，上游署名保留。 */
    fun aboutUpstreamLine(
        gitHash: String,
        upstreamVersion: String = BuildConfig.UPSTREAM_VERSION,
    ): String = "基于CyIME $upstreamVersion·构建$gitHash"
}
