package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 编辑面板统计播报（第二十九版第 4 项）：行数、光标行列、选区行、partial 降级、密码框。 */
class EditorStatisticsTest {

    private fun window(
        text: String,
        selectionStart: Int,
        selectionEnd: Int = selectionStart,
        headComplete: Boolean = true,
        tailComplete: Boolean = true,
        windowStartOffset: Int = if (headComplete) 0 else -1,
    ) = EditorTextWindow(text, selectionStart, selectionEnd, headComplete, tailComplete, windowStartOffset)

    private fun announce(window: EditorTextWindow?, secret: Boolean = false) =
        editorStatisticsAnnouncement(window, secret)

    @Test fun `单行光标行列行首为第一个字`() {
        assertEquals("共5字，共1行，光标在第1行第3个字", announce(window("hello", 2)))
        assertEquals("共5字，共1行，光标在第1行第1个字", announce(window("hello", 0)))
        // 行尾最后一个字之后是该行字数+1 的插入点。
        assertEquals("共2字，共1行，光标在第1行第3个字", announce(window("ab", 2)))
    }

    @Test fun `多行CRLF算一行单独回车也算一行`() {
        val text = "ab\r\ncd\nef" // 9 个 codePoint（CRLF 算 2 字），3 行
        assertEquals("共9字，共3行，光标在第2行第1个字", announce(window(text, 4)))
        assertEquals("共9字，共3行，光标在第2行第2个字", announce(window(text, 5)))
        assertEquals("共9字，共3行，光标在第1行第3个字", announce(window(text, 2)))
        assertEquals("共9字，共3行，光标在第3行第3个字", announce(window(text, text.length)))
        assertEquals("共3字，共2行，光标在第2行第1个字", announce(window("a\rb", 2)))
        assertEquals("共3字，共2行，光标在第2行第2个字", announce(window("a\nb", 3)))
    }

    @Test fun `末尾换行算新行`() {
        assertEquals("共3字，共2行，光标在第2行第1个字", announce(window("ab\n", 3)))
        assertEquals("共4字，共3行，光标在第3行第1个字", announce(window("ab\n\n", 4)))
        assertEquals("共1字，共2行，光标在第1行第1个字", announce(window("\n", 0)))
        assertEquals("共2字，共2行，光标在第2行第1个字", announce(window("\r\n", 2)))
    }

    @Test fun `空文本`() {
        assertEquals("内容为空，共0字", announce(window("", 0)))
    }

    @Test fun `emoji按codePoint算字数和列号`() {
        val text = "a😀b" // UTF-16 长 4，codePoint 3 个
        assertEquals("共3字，共1行，光标在第1行第3个字", announce(window(text, 3)))
        assertEquals("共3字，共1行，光标在第1行第2个字", announce(window(text, 1)))
        assertEquals("共3字，共1行，已选取1字，选区在第1行", announce(window(text, 1, 3)))
        val multi = "😀😀\n😀"
        assertEquals("共4字，共2行，光标在第2行第2个字", announce(window(multi, multi.length)))
    }

    @Test fun `选区同行跨行和反向选区`() {
        val text = "ab\ncd\nef"
        assertEquals("共8字，共3行，已选取1字，选区在第2行", announce(window(text, 3, 4)))
        assertEquals("共8字，共3行，已选取4字，选区在第1到第2行", announce(window(text, 1, 5)))
        assertEquals("共8字，共3行，已选取8字，选区在第1到第3行", announce(window(text, 0, 8)))
        // 反向选区按小、大规范化，结果一样。
        assertEquals("共8字，共3行，已选取4字，选区在第1到第2行", announce(window(text, 5, 1)))
    }

    @Test fun `选区只含一行内容加换行符仍算该行`() {
        // 选 "a\n"：最后一个字是换行符，属于第 1 行，不报第 1 到第 2 行。
        assertEquals("共3字，共2行，已选取2字，选区在第1行", announce(window("a\nb", 0, 2)))
        assertEquals("共4字，共2行，已选取3字，选区在第1行", announce(window("a\r\nb", 0, 3)))
        // 只选换行符本身也算它结束的那一行。
        assertEquals("共3字，共2行，已选取1字，选区在第1行", announce(window("a\nb", 1, 2)))
    }

    @Test fun `partial窗口选区与窗口文本对齐不带startOffset`() {
        val aligned = extractedTextWindow(
            text = "cd\nef",
            startOffset = 100,
            selectionStart = 3,
            selectionEnd = 4,
            partialStartOffset = -1,
            partialEndOffset = -1,
        )
        // 选区保持窗口内偏移 3..4，不变成 103..104 对窗口文本取子串。
        assertEquals(3, aligned?.selectionStart)
        assertEquals(4, aligned?.selectionEnd)
        assertEquals(100, aligned?.windowStartOffset)
        assertEquals(false, aligned?.headComplete)
        assertEquals(true, aligned?.tailComplete)
        // 文首没读全：总数念至少，选区字数准、行号读不全不瞎报。
        assertEquals("共至少5字，共至少2行，已选取1字，位置读不全", announce(aligned))
    }

    @Test fun `extracted字段矛盾时对齐失败返回null`() {
        assertNull(extractedTextWindow("abc", -1, 0, 0, -1, -1))
        assertNull(extractedTextWindow("abc", 0, 0, 4, -1, -1))
        assertNull(extractedTextWindow("abc", 10, -1, 0, -1, -1))
        // 起点为 0 但 partial 标记未读全，同样不算文首读全。
        val partial = extractedTextWindow("abc", 0, 1, 1, 0, 2)
        assertEquals(false, partial?.headComplete)
        assertEquals(false, partial?.tailComplete)
        assertEquals("共至少3字，共至少1行，位置读不全", announce(partial))
    }

    @Test fun `文末截断文首读全时行列照念总数念至少`() {
        val text = "ab\ncd"
        assertEquals(
            "共至少5字，共至少2行，光标在第2行第2个字",
            announce(window(text, 4, tailComplete = false)),
        )
        assertEquals(
            "共至少5字，共至少2行，已选取3字，选区在第1到第2行",
            announce(window(text, 1, 4, tailComplete = false)),
        )
    }

    @Test fun `文首没读全时位置读不全不瞎报行号`() {
        val text = "cd\nef"
        assertEquals(
            "共至少5字，共至少2行，位置读不全",
            announce(window(text, 4, headComplete = false, tailComplete = false)),
        )
        assertEquals(
            "共至少5字，共至少2行，已选取3字，位置读不全",
            announce(window(text, 1, 4, headComplete = false)),
        )
    }

    @Test fun `空窗口但没读全不能说内容为空`() {
        assertEquals(
            "内容读不全，位置读不全",
            announce(window("", 0, headComplete = false, tailComplete = false)),
        )
        assertEquals(
            "内容读不全，光标在第1行第1个字",
            announce(window("", 0, tailComplete = false)),
        )
    }

    @Test fun `选区落在窗口外只念总数和位置读不全`() {
        assertEquals("共3字，共1行，位置读不全", announce(window("abc", 0, 9)))
        assertEquals("共3字，共1行，位置读不全", announce(window("abc", -2, -1)))
    }

    @Test fun `密码框只念字符数不念位置和选区`() {
        assertEquals("密码框，共6个字符", announce(window("secret", 6), secret = true))
        assertEquals("密码框，共6个字符", announce(window("secret", 0, 6), secret = true))
        assertEquals("密码框，共0个字符", announce(window("", 0), secret = true))
        // emoji 密码按 codePoint 算，不算 2。
        assertEquals("密码框，共2个字符", announce(window("a😀", 3), secret = true))
    }

    @Test fun `密码框不完整和读不到时降级不泄露`() {
        assertEquals(
            "密码框，共至少6个字符",
            announce(window("secret", 6, headComplete = false), secret = true),
        )
        assertEquals(
            "密码框，字符数读不全",
            announce(window("", 0, headComplete = false, tailComplete = false), secret = true),
        )
        assertEquals("密码框，读不到编辑框内容", announce(null, secret = true))
    }

    @Test fun `读不到维持原播报`() {
        assertEquals("读不到编辑框内容", announce(null))
    }

    @Test fun `全屏双指统计只念字数加全文`() {
        assertEquals("共5字。你好，世界", fullscreenStatisticsAnnouncement(window("你好，世界", 5), secret = false))
        assertEquals("共0字", fullscreenStatisticsAnnouncement(window("", 0), secret = false))
        assertEquals("密码框，共6个字符",
            fullscreenStatisticsAnnouncement(window("secret", 6), secret = true))
        assertEquals("共至少3字，内容读不全。abc",
            fullscreenStatisticsAnnouncement(window("abc", 3, tailComplete = false), secret = false))
    }
}
