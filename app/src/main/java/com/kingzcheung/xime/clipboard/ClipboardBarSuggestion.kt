package com.kingzcheung.xime.clipboard

import android.content.Context

/**
 * 「退格不删建议条」第二十七版入口删，固定原行为（旧默认值关）：退格先收起候选栏上的建议条，
 * 验证码建议条时长照默认。旧值不再读，免得退格、候选、验证码条三处行为分不清状态。
 */
internal const val CLIPBOARD_BAR_KEEP_ON_DELETE_KEY = "keep_bar_on_delete"

internal fun clipboardBarKeepsOnDelete(context: Context): Boolean = false

/**
 * 「候选栏显示刚复制的内容」(用户 11-20 转来的反馈：最新复制的内容要能选不显示)。存在 clipboard_board 里，
 * 默认开 = 以前的样子。关掉后打开键盘不再在候选栏冒出刚复制的文字和图片；新短信验证码有自己的开关，照旧显示。
 */
internal const val CLIPBOARD_SHOW_IN_BAR_KEY = "show_in_candidate_bar"

/**
 * 第34版：读屏打字模式开时新复制内容不弹候选栏浮窗（盖工具栏、摸键易误触、还要点删除才消失），
 * 只进剪贴板，粘贴走剪贴板面板双击或编辑面板粘贴键；普通模式保留浮窗。
 * 判定只看读屏打字模式开关本身（关了天坦读屏、开关还开着也不弹），不看触摸探索是否开着。
 * 验证码胶囊不受影响（includeCopied 关时只剩验证码，见 [recentBarItems]）。
 */
internal fun clipboardShowsInCandidateBar(showInBar: Boolean, screenReaderTyping: Boolean): Boolean =
    showInBar && !screenReaderTyping

internal fun clipboardShowsInCandidateBar(context: Context): Boolean =
    clipboardShowsInCandidateBar(
        context.getSharedPreferences("clipboard_board", Context.MODE_PRIVATE)
            .getBoolean(CLIPBOARD_SHOW_IN_BAR_KEY, true),
        context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
            .getBoolean("screen_reader_typing", true),
    )

/** 候选栏要显示的剪贴板条目：验证码在前；[includeCopied] 关掉时只剩验证码。 */
internal fun recentBarItems(sms: ClipboardItem?, copied: List<ClipboardItem>, cutoff: Long,
    includeCopied: Boolean): List<ClipboardItem> =
    listOfNotNull(sms) + if (!includeCopied) emptyList()
    else copied.filter { !it.isKept && it.timestamp >= cutoff && !it.consumed && it.text != sms?.text }
