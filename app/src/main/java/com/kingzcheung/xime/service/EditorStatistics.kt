package com.kingzcheung.xime.service

/**
 * 编辑面板「统计」播报的纯计算（第二十九版）：字数、逻辑行数、光标/选区位置。
 *
 * 输入是一段可能只是全文窗口的文字：[selectionStart]/[selectionEnd] 一律是相对
 * [text] 的本地偏移（UTF-16 单位），不是全文绝对偏移——partial 窗口带 startOffset 时
 * 旧实现把绝对选区直接对窗口文本取子串，位置全错位，这里在入口就对齐成窗口内偏移。
 * [headComplete] 表示 [text] 从文首读起，[tailComplete] 表示读到文末；任一不完整时
 * 总字数/总行数只能念「至少」，文首没读全时绝对行号读不全、不瞎报。
 * 字数按 codePoint 算（emoji 算 1 字，CRLF 是两个 codePoint 算 2 字、但只算一行）；
 * 逻辑行按实际换行符算（CRLF 一行、单独 \r/\n 一行、\u2028/\u2029 与上下移动的
 * 段落口径一致也算一行），末尾换行后算新的一行，软折行不算。
 */
internal data class EditorTextWindow(
    val text: String,
    /** 选区两端，相对 [text] 的本地偏移；方向不限，播报时按小、大规范化。 */
    val selectionStart: Int,
    val selectionEnd: Int,
    /** [text] 是否从文首读起。 */
    val headComplete: Boolean,
    /** [text] 是否读到文末。 */
    val tailComplete: Boolean,
    /** [text] 首字在全文中的绝对偏移；读不到（光标两侧拼接且文首被截断）为 -1。 */
    val windowStartOffset: Int = -1,
) {
    val complete: Boolean get() = headComplete && tailComplete
}

/**
 * 把宿主 ExtractedText 的字段对齐成窗口：ExtractedText 的 selectionStart/selectionEnd
 * 本来就是相对其 text 的偏移，startOffset 是窗口首字的绝对偏移，只用来判定文首是否
 * 读全和留作绝对位置参考，绝不能加到选区上再对窗口文本取子串。
 * 字段自相矛盾（startOffset 为负、选区落在窗口外）返回 null，调用方降级不瞎报。
 */
internal fun extractedTextWindow(
    text: String,
    startOffset: Int,
    selectionStart: Int,
    selectionEnd: Int,
    partialStartOffset: Int,
    partialEndOffset: Int,
): EditorTextWindow? {
    if (startOffset < 0) return null
    if (selectionStart !in 0..text.length || selectionEnd !in 0..text.length) return null
    return EditorTextWindow(
        text = text,
        selectionStart = selectionStart,
        selectionEnd = selectionEnd,
        headComplete = startOffset == 0 && partialStartOffset < 0,
        tailComplete = partialEndOffset < 0,
        windowStartOffset = startOffset,
    )
}

/**
 * 统计播报文案：
 * - 无选区「共X字，共Y行，光标在第N行第M个字」，M 是行内 1 起的插入点列号
 *   （光标在行首 M=1，在行尾最后一个字之后 M=该行字数+1），按 codePoint 数。
 * - 有选区「共X字，共Y行，已选取Z字，选区在第N行」，跨行「第N到第K行」；
 *   K 按选区最后一个字所在行算，选区只含某行内容加其换行符时仍算该行、不算下一行。
 * - 空文本（且读全）「内容为空，共0字」。
 * - 快照不完整：总数念「共至少X字，共至少Y行」；文首读全、只是文末被截断时
 *   光标/选区行列仍是准的照念，文首没读全时绝对行号读不全，念「位置读不全」
 *   （选区字数在窗口内是准的，照念）。选区偏移落在窗口外同样只念总数加位置读不全。
 * - 密码框只念「密码框，共X个字符」（不完整时「共至少X个字符」），不念行数、
 *   位置和选区；字数也读不到念「密码框，读不到编辑框内容」，不泄露任何内容。
 * - 窗口为 null（读不到）念「读不到编辑框内容」。
 */
internal fun editorStatisticsAnnouncement(window: EditorTextWindow?, secret: Boolean): String {
    if (window == null) return if (secret) "密码框，读不到编辑框内容" else "读不到编辑框内容"
    val text = window.text
    val total = codePointCount(text, 0, text.length)
    if (secret) {
        return when {
            text.isEmpty() && !window.complete -> "密码框，字符数读不全"
            window.complete -> "密码框，共${total}个字符"
            else -> "密码框，共至少${total}个字符"
        }
    }
    if (text.isEmpty() && window.complete) return "内容为空，共0字"
    if (text.isEmpty()) {
        // 窗口是空的但全文没读全：不能说内容为空，字数也只能说读不全。
        return if (window.headComplete) "内容读不全，光标在第1行第1个字" else "内容读不全，位置读不全"
    }
    val totalLines = logicalLineCount(text)
    val totals = if (window.complete) {
        "共${total}字，共${totalLines}行"
    } else {
        "共至少${total}字，共至少${totalLines}行"
    }
    val start = minOf(window.selectionStart, window.selectionEnd)
    val end = maxOf(window.selectionStart, window.selectionEnd)
    if (start < 0 || end > text.length) return "$totals，位置读不全"
    if (start == end) {
        if (!window.headComplete) return "$totals，位置读不全"
        val (line, column) = lineAndColumn(text, start)
        return "$totals，光标在第${line}行第${column}个字"
    }
    val selected = codePointCount(text, start, end)
    if (!window.headComplete) return "$totals，已选取${selected}字，位置读不全"
    val startLine = lineAndColumn(text, start).first
    val endLine = lineOfChar(text, end - 1)
    val range = if (endLine > startLine) "第${startLine}到第${endLine}行" else "第${startLine}行"
    return "$totals，已选取${selected}字，选区在$range"
}

/**
 * 全屏双指轻点统计（用户口径）：先全文朗读一次，再念字数，如「你好。两个字符。」。
 * 不念行数光标位置；空框念零个字符；密码框只念字符数不念全文；读不全时说明。
 */
internal fun fullscreenStatisticsAnnouncement(window: EditorTextWindow?, secret: Boolean): String {
    if (window == null) return if (secret) "密码框，读不到编辑框内容" else "读不到编辑框内容"
    val text = window.text
    val total = codePointCount(text, 0, text.length)
    if (secret) {
        return when {
            text.isEmpty() && !window.complete -> "密码框，字符数读不全"
            window.complete -> "密码框，${chineseCount(total)}个字符"
            else -> "密码框，至少${chineseCount(total)}个字符"
        }
    }
    if (text.isEmpty()) return if (window.complete) "零个字符" else "内容读不全"
    val tail = if (window.complete) "${chineseCount(total)}个字符"
        else "至少${chineseCount(total)}个字符，内容读不全"
    return "$text。$tail。"
}

/** 字数中文读法（两千以内口语顺；大数退回阿拉伯数字由 TTS 念）。 */
internal fun chineseCount(n: Int): String {
    if (n == 2) return "两"
    if (n !in 0..9999) return n.toString()
    val digits = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
    if (n < 10) return digits[n]
    val units = arrayOf("", "十", "百", "千")
    val str = n.toString()
    val sb = StringBuilder()
    var zeroPending = false
    for (i in str.indices) {
        val d = str[i] - '0'
        val unit = units[str.length - 1 - i]
        if (d == 0) { zeroPending = true; continue }
        if (zeroPending && sb.isNotEmpty()) sb.append("零")
        zeroPending = false
        if (!(d == 1 && unit == "十" && sb.isEmpty())) sb.append(digits[d])
        sb.append(unit)
    }
    return sb.toString()
}

private fun codePointCount(text: String, from: Int, to: Int): Int =
    Character.codePointCount(text, from, to)

/** [index] 处换行符占的 UTF-16 长度：CRLF 算一个换行占 2，单独 \r/\n/\u2028/\u2029 占 1，其余 0。 */
private fun lineSeparatorLength(text: String, index: Int): Int = when (text[index]) {
    '\r' -> if (index + 1 < text.length && text[index + 1] == '\n') 2 else 1
    '\n', '\u2028', '\u2029' -> 1
    else -> 0
}

/** 逻辑行数 = 换行符个数 + 1（末尾换行后是新的一行；空串也是 1 行，播报层另有空文本口径）。 */
private fun logicalLineCount(text: String): Int {
    var lines = 1
    var i = 0
    while (i < text.length) {
        val separator = lineSeparatorLength(text, i)
        if (separator > 0) {
            lines++
            i += separator
        } else {
            i++
        }
    }
    return lines
}

/**
 * 插入点 [position]（0..text.length）所在行与行内列号：行号 = 完整落在插入点之前的
 * 换行符个数 + 1，列号 = 本行行首到插入点的 codePoint 数 + 1（行首为第 1 个字）。
 * 插入点卡在 CRLF 中间时换行还没走完，仍算上一行、\r 计入列号，宿主一般不把光标放那里。
 */
private fun lineAndColumn(text: String, position: Int): Pair<Int, Int> {
    var line = 1
    var lineStart = 0
    var i = 0
    while (i < position) {
        val separator = lineSeparatorLength(text, i)
        if (separator > 0 && i + separator <= position) {
            line++
            lineStart = i + separator
            i += separator
        } else {
            i++
        }
    }
    return line to codePointCount(text, lineStart, position) + 1
}

/** 第 [index] 个 UTF-16 单元所属字符所在行：换行符本身属于它结束的那一行。 */
private fun lineOfChar(text: String, index: Int): Int {
    var line = 1
    var i = 0
    while (i < index) {
        val separator = lineSeparatorLength(text, i)
        if (separator > 0 && i + separator <= index) {
            line++
            i += separator
        } else {
            i++
        }
    }
    return line
}
