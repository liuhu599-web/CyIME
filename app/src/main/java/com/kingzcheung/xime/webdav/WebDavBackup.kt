package com.kingzcheung.xime.webdav

import android.content.Context
import com.kingzcheung.xime.settings.PortableBackup
import com.kingzcheung.xime.settings.PortableBackupIO
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 第二十七版用户定：备份只留本地导出/导入，云备份/WebDAV 入口删；底层一并封死，
 * 旧页面残留调用、深链或自动同步都发不出请求。本地备份走 BackupManager，不受影响。 */
object WebDavBackup {
    const val DIR = "backups/"
    private const val PREFIX = "离线输入法-备份-"

    data class Entry(val name: String, val size: Long, val modifiedAt: Long)

    fun fileName(now: Date = Date()): String =
        PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.ROOT).format(now) + ".zip"

    /** 上传一份新备份，返回文件名。 */
    fun upload(context: Context, includePersonal: Boolean, includeClipboardHistory: Boolean): String {
        @Suppress("UNUSED_EXPRESSION") context; @Suppress("UNUSED_EXPRESSION") includePersonal; @Suppress("UNUSED_EXPRESSION") includeClipboardHistory
        throw DavException("云备份已停用，备份只留本地导出和导入")
    }

    internal fun portableName(now: Date = Date()): String =
        "离线输入法-Android-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.ROOT).format(now) + ".json"

    internal suspend fun uploadPortable(context: Context, includePersonal: Boolean): String {
        @Suppress("UNUSED_EXPRESSION") context; @Suppress("UNUSED_EXPRESSION") includePersonal
        throw DavException("云备份已停用，备份只留本地导出和导入")
    }

    internal fun uploadPortable(config: WebDav.Config, export: PortableBackupIO.Export): String {
        @Suppress("UNUSED_EXPRESSION") config; @Suppress("UNUSED_EXPRESSION") export
        throw DavException("云备份已停用，备份只留本地导出和导入")
    }

    internal fun downloadPortable(config: WebDav.Config, name: String): PortableBackup.Plan {
        @Suppress("UNUSED_EXPRESSION") config; @Suppress("UNUSED_EXPRESSION") name
        throw DavException("云备份已停用，备份只留本地导出和导入")
    }

    /** 远端的备份，新的在前。 */
    fun list(context: Context): List<Entry> { @Suppress("UNUSED_EXPRESSION") context; throw DavException("云备份已停用，备份只留本地导出和导入") }

    internal fun list(config: WebDav.Config): List<Entry> { @Suppress("UNUSED_EXPRESSION") config; throw DavException("云备份已停用，备份只留本地导出和导入") }

    /** 下载一份备份，已停用。 */
    fun download(context: Context, name: String): ByteArray {
        @Suppress("UNUSED_EXPRESSION") context; @Suppress("UNUSED_EXPRESSION") name
        throw DavException("云备份已停用，备份只留本地导出和导入")
    }

    fun delete(context: Context, name: String) {
        @Suppress("UNUSED_EXPRESSION") context; @Suppress("UNUSED_EXPRESSION") name
        throw DavException("云备份已停用，备份只留本地导出和导入")
    }
}
