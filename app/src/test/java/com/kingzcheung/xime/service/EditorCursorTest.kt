package com.kingzcheung.xime.service

import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mockConstruction
import org.mockito.kotlin.*

class EditorCursorTest {
    @Test fun `physical arrows clamp at all editor boundaries and never dispatch focus events`() {
        val ic = editor(0, text = "a😀b\nnext")
        val cursor = EditorCursor()
        repeat(20) { cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_LEFT) }
        verify(ic, atLeastOnce()).setSelection(0, 0)
        repeat(20) { cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_RIGHT) }
        verify(ic, atLeastOnce()).setSelection(9, 9)
        repeat(20) { cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_DOWN) }
        repeat(20) { cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_UP) }
        verify(ic, never()).sendKeyEvent(any())
        verify(ic, never()).setSelection(2, 2)
    }

    @Test fun `physical shift arrows preserve selection anchor and modifier navigation stays in editor`() {
        val ic = editor(6, text = "hello world", normalized = true)
        val cursor = EditorCursor()
        cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_RIGHT, selecting = true, byWord = true)
        verify(ic).setSelection(6, 11)
        cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_LEFT, selecting = true)
        verify(ic).setSelection(6, 10)
        cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_LEFT, toBoundary = true)
        verify(ic).setSelection(0, 0)
        verify(ic, never()).sendKeyEvent(any())
    }

    // 外接键盘用户 11-01：有的输入框读不出文字或不收 setSelection，方向键按了没反应（微信输入法能用）。
    // 自己移不动时把方向键交给宿主，和别的输入法一样。
    @Test fun `physical arrows go to the host when the text cannot be read or the selection is refused`() {
        for (ic in listOf(mock<InputConnection>(), editor(1))) {
            doReturn(false).whenever(ic).setSelection(any(), any())
            val cursor = EditorCursor()
            for (key in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)) {
                cursor.movePhysical(ic, key)
            }
            verify(ic, times(8)).sendKeyEvent(any())
        }
    }

    // #1058：应用多行框里一整段没换行的长文字，上下键要逐个视觉行走（宿主折行），不能跳到全文首尾。
    @Test fun `physical up and down in a multi-line host field go to the host except at the document edges`() {
        val text = "a long paragraph that the host wraps over several visual lines"
        val middle = editor(20, text = text)
        doReturn(true).whenever(middle).sendKeyEvent(any())
        val cursor = EditorCursor()
        assertEquals(true, cursor.movePhysical(middle, KeyEvent.KEYCODE_DPAD_UP, multiLine = true))
        assertEquals(true, cursor.movePhysical(middle, KeyEvent.KEYCODE_DPAD_DOWN, multiLine = true))
        verify(middle, times(4)).sendKeyEvent(any())
        verify(middle, never()).setSelection(0, 0)
        verify(middle, never()).setSelection(text.length, text.length)
        val start = editor(0, text = text)
        val end = editor(text.length, text = text)
        assertEquals(false, cursor.movePhysical(start, KeyEvent.KEYCODE_DPAD_UP, multiLine = true))
        assertEquals(false, cursor.movePhysical(end, KeyEvent.KEYCODE_DPAD_DOWN, multiLine = true))
        verify(start, never()).sendKeyEvent(any())
        verify(end, never()).sendKeyEvent(any())
    }

    @Test fun `physical arrows stay inside the editor at a known edge even when the selection is refused`() {
        val start = editor(0)
        val end = editor(4)
        val cursor = EditorCursor()
        for (ic in listOf(start, end)) doReturn(false).whenever(ic).setSelection(any(), any())
        assertEquals(false, cursor.movePhysical(start, KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(false, cursor.movePhysical(start, KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(false, cursor.movePhysical(end, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(false, cursor.movePhysical(end, KeyEvent.KEYCODE_DPAD_DOWN))
        verify(start, never()).sendKeyEvent(any())
        verify(end, never()).sendKeyEvent(any())
    }

    @Test fun `physical cursor uses surrounding text and reported absolute selection without extracted text`() {
        val ic = editor(3, text = "abc😀def")
        doReturn(null).whenever(ic).getExtractedText(any(), any())
        val cursor = EditorCursor()
        cursor.observeSelection(ic, 3, 3)
        cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_RIGHT)
        cursor.movePhysical(ic, KeyEvent.KEYCODE_DPAD_RIGHT)
        verify(ic).setSelection(5, 5)
        verify(ic).setSelection(6, 6)
        verify(ic, never()).sendKeyEvent(any())
    }

    // Android JVM stubs 不保存 KeyEvent 字段，直接核对真实构造参数和发送次数。
    private fun assertCancelKeyPair(ic: InputConnection, key: Int, cancel: () -> Unit) {
        val events = mutableListOf<List<Int>>()
        mockConstruction(KeyEvent::class.java) { _, construction ->
            val args = construction.arguments()
            events += listOf(args[2] as Int, args[3] as Int, args[5] as Int)
        }.use { cancel() }
        assertEquals(listOf(listOf(KeyEvent.ACTION_DOWN, key, 0), listOf(KeyEvent.ACTION_UP, key, 0)), events)
        verify(ic, times(2)).sendKeyEvent(any())
    }

    /** [ignoresReverse]：像部分 WebView，start > end 时返回成功但不改选区。 */
    private fun editor(start: Int, end: Int = start, offset: Int = 0, text: String = "abcd", normalized: Boolean = false,
        ignoresReverse: Boolean = false): InputConnection {
        val extracted = ExtractedText().apply {
            this.text = text
            startOffset = offset
            selectionStart = start
            selectionEnd = end
        }
        return mock<InputConnection> {
            on { getExtractedText(any(), any()) } doReturn extracted
            on { getTextBeforeCursor(any(), any()) } doAnswer {
                text.take(minOf(extracted.selectionStart, extracted.selectionEnd)).takeLast(it.getArgument(0))
            }
            on { getTextAfterCursor(any(), any()) } doAnswer {
                text.drop(maxOf(extracted.selectionStart, extracted.selectionEnd)).take(it.getArgument(0))
            }
            on { setSelection(any(), any()) } doAnswer {
                val anchor = it.getArgument<Int>(0) - offset
                val active = it.getArgument<Int>(1) - offset
                if (ignoresReverse && anchor > active) return@doAnswer true
                extracted.selectionStart = if (normalized) minOf(anchor, active) else anchor
                extracted.selectionEnd = if (normalized) maxOf(anchor, active) else active
                true
            }
        }
    }

    @Test fun `cursor feedback fires for each unicode character but stops at boundaries`() {
        val ic = editor(0, text = "a😀b")
        val cursor = EditorCursor()
        var ticks = 0
        cursor.moveWithFeedback(ic, 8) { ticks++ }
        assertEquals(3, ticks)
        cursor.moveWithFeedback(ic, 2) { ticks++ }
        assertEquals(3, ticks)
        cursor.moveWithFeedback(ic, -8) { ticks++ }
        assertEquals(6, ticks)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `space drag with shift extends from the anchor and collapses once shift is released`() {
        val ic = editor(2, text = "hello world")
        val cursor = EditorCursor()
        var ticks = 0
        cursor.moveWithFeedback(ic, 3, selecting = true) { ticks++ }
        verify(ic).setSelection(2, 3)
        verify(ic).setSelection(2, 5)
        cursor.moveWithFeedback(ic, -1, selecting = true) { ticks++ }
        verify(ic, times(2)).setSelection(2, 4)
        cursor.moveWithFeedback(ic, 1) { ticks++ }
        verify(ic).setSelection(4, 4)
        cursor.moveWithFeedback(ic, 2, selecting = true) { ticks++ }
        verify(ic).setSelection(4, 6)
        assertEquals(7, ticks)
    }

    // 用户 10-31：长按空格滑动延迟很大。每格都向宿主要一次全文，宿主主线程忙时一次约 130 ms，
    // 一格等一格越拖越远。拖动中只读一次文字，之后每格只发 setSelection，逐格照样走。
    @Test fun `space drag reads the editor text once and then moves one character per step`() {
        val ic = editor(0, text = "abcdefghij")
        val cursor = EditorCursor()
        var ticks = 0
        repeat(6) { step ->
            cursor.moveWithFeedback(ic, 1) { ticks++ }
            // 宿主报回的是自己刚设的位置：缓存继续用。
            cursor.observeSelection(ic, step + 1, step + 1)
        }
        cursor.moveWithFeedback(ic, -2) { ticks++ }
        verify(ic, times(1)).getExtractedText(any(), any())
        for (position in listOf(1, 2, 3, 6)) verify(ic).setSelection(position, position)
        verify(ic, times(2)).setSelection(5, 5)
        verify(ic, times(2)).setSelection(4, 4)
        assertEquals(8, ticks)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `space drag rereads the editor after a foreign selection, another edit or a long pause`() {
        var now = 0L
        val ic = editor(0, text = "abcdefghij")
        val cursor = EditorCursor { now }
        cursor.moveWithFeedback(ic, 2) {}
        verify(ic, times(1)).getExtractedText(any(), any())
        // 用户点了输入框别处（宿主报来不是自己设的选区）。
        cursor.observeSelection(ic, 7, 7)
        cursor.moveWithFeedback(ic, 1) {}
        verify(ic, times(2)).getExtractedText(any(), any())
        // 编辑面板等别的操作之后，拖动重新读。
        cursor.move(ic, 1)
        cursor.moveWithFeedback(ic, 1) {}
        verify(ic, times(4)).getExtractedText(any(), any())
        // 停顿超过 1.5 秒。
        now += 1_501
        cursor.moveWithFeedback(ic, 1) {}
        verify(ic, times(5)).getExtractedText(any(), any())
        cursor.moveWithFeedback(ic, 1) {}
        verify(ic, times(5)).getExtractedText(any(), any())
    }

    @Test fun `space drag with cached text still stops at the document edge without focus keys`() {
        val ic = editor(8, text = "abcdefghij")
        val cursor = EditorCursor()
        var ticks = 0
        cursor.moveWithFeedback(ic, 5) { ticks++ }
        assertEquals(2, ticks)
        verify(ic).setSelection(9, 9)
        verify(ic, atLeastOnce()).setSelection(10, 10)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `drag at the text end stops even when the host refuses the selection and hides the text after`() {
        // #403：小米笔记滑到句末收起键盘。宿主不收原地设光标、光标后面读出 null 时也不能发方向键。
        val ic = editor(4, text = "abcd")
        doReturn(false).whenever(ic).setSelection(any(), any())
        doReturn(null).whenever(ic).getTextAfterCursor(any(), any())
        var ticks = 0
        EditorCursor().moveWithFeedback(ic, 3) { ticks++ }
        assertEquals(0, ticks)
        verify(ic, never()).sendKeyEvent(any())
    }

    /**
     * #403 防回退：读得到文字、光标已在文末（文首）时，任何移光标的入口都不能再发方向键——宿主会把焦点移到别的控件，
     * 键盘跟着收起。1.15.107 只堵了「原地设光标被拒」一种，「宿主不收设光标、读到的位置和宿主实际差一格」照样退回方向键，
     * 1.16.11/1.16.12 又被报。这里把各种宿主（正常、不收设光标、光标后面读出 null、先读到旧位置、只给前后文）
     * 和每个入口（单步、拖动、扩选、实体方向键）交叉跑一遍。
     */
    @Test fun `no cursor entry sends an arrow past either end of the text whatever the host does`() {
        fun hosts(position: Int, forward: Boolean): List<Pair<String, () -> InputConnection>> = listOf(
            "ordinary" to { editor(position) },
            "refuses selection" to { editor(position).also { doReturn(false).whenever(it).setSelection(any(), any()) } },
            "refuses selection, hides the side text" to { editor(position).also {
                doReturn(false).whenever(it).setSelection(any(), any())
                if (forward) doReturn(null).whenever(it).getTextAfterCursor(any(), any())
                else doReturn(null).whenever(it).getTextBeforeCursor(any(), any())
            } },
            // 第一次读到的光标差一格（宿主还没报新位置），之后才是真位置；设光标被拒，旁边的字读出 null。
            "stale first read" to { staleEditor(position, forward) },
            // 没有 ExtractedText，只给光标前后的字（onUpdateSelection 报过位置）。
            "surrounding text only" to { editor(position).also { doReturn(null).whenever(it).getExtractedText(any(), any()) } },
        )
        for (forward in listOf(true, false)) {
            val position = if (forward) 4 else 0
            val steps = if (forward) 1 else -1
            val key = if (forward) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            val vertical = if (forward) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            val entries: List<Pair<String, (EditorCursor, InputConnection) -> Unit>> = listOf(
                "move" to { c, ic -> c.move(ic, steps) },
                "move selecting" to { c, ic -> c.move(ic, steps, selecting = true) },
                "drag" to { c, ic -> c.moveWithFeedback(ic, steps * 3) {} },
                "drag selecting" to { c, ic -> c.moveWithFeedback(ic, steps * 3, selecting = true) {} },
                "physical" to { c, ic -> c.movePhysical(ic, key) },
                "physical vertical" to { c, ic -> c.movePhysical(ic, vertical) },
            )
            for ((hostName, host) in hosts(position, forward)) for ((entryName, entry) in entries) {
                val ic = host()
                val cursor = EditorCursor()
                cursor.observeSelection(ic, position, position)
                entry(cursor, ic)
                verify(ic, never().description("$hostName / $entryName / ${if (forward) "end" else "start"}"))
                    .sendKeyEvent(any())
            }
        }
    }

    /** 读第一次时光标还在离边一格的地方（宿主没报新位置），之后读到真位置；不收设光标，旁边的字读出 null。 */
    private fun staleEditor(position: Int, forward: Boolean): InputConnection {
        val text = "abcd"
        var reads = 0
        return mock {
            on { getExtractedText(any(), any()) } doAnswer {
                val at = if (reads++ == 0) position + if (forward) -1 else 1 else position
                ExtractedText().apply { this.text = text; startOffset = 0; selectionStart = at; selectionEnd = at }
            }
            on { setSelection(any(), any()) } doReturn false
            on { getTextBeforeCursor(any(), any()) } doAnswer { if (forward) text.take(position) else null }
            on { getTextAfterCursor(any(), any()) } doAnswer { if (forward) null else text.drop(position) }
        }
    }

    @Test fun `rejected editor operations do not report cursor feedback`() {
        val ic = editor(1)
        doReturn(false).whenever(ic).setSelection(any(), any())
        var ticks = 0
        EditorCursor().moveWithFeedback(ic, 3) { ticks++ }
        assertEquals(0, ticks)
    }

    @Test fun `vertical arrows use selection without focus navigation events`() {
        val up = editor(6, text = "abcd\nefgh\nijkl")
        EditorCursor().moveVertical(up, -1)
        verify(up).setSelection(1, 1)
        verify(up, never()).sendKeyEvent(any())
        val down = editor(6, text = "abcd\nefgh\nijkl")
        EditorCursor().sendDirection(down, KeyEvent.KEYCODE_DPAD_DOWN)
        verify(down).setSelection(11, 11)
        verify(down, never()).sendKeyEvent(any())
    }

    @Test fun `single line middle cannot transfer focus up or down`() {
        val up = editor(2)
        val down = editor(2)
        EditorCursor().moveVertical(up, -20)
        EditorCursor().moveVertical(down, 20)
        verify(up).setSelection(0, 0)
        verify(down).setSelection(4, 4)
        verify(up, never()).sendKeyEvent(any())
        verify(down, never()).sendKeyEvent(any())
    }

    @Test fun `unsupported vertical movement stops rather than navigating to another element`() {
        val missing = mock<InputConnection>()
        EditorCursor().moveVertical(missing, 1)
        verify(missing, never()).sendKeyEvent(any())
        val rejected = editor(1, text = "abc\ndef")
        doReturn(false).whenever(rejected).setSelection(any(), any())
        EditorCursor().moveVertical(rejected, 1)
        verify(rejected, never()).sendKeyEvent(any())
    }

    @Test fun `vertical selection preserves anchor across CRLF and emoji`() {
        val ic = editor(3, text = "a😀b\r\nc😀d")
        EditorCursor().moveVertical(ic, 1, true)
        verify(ic).setSelection(3, 9)
        verify(ic, never()).sendKeyEvent(any())
    }
    @Test fun `vertical arrows never escape the text at either boundary`() {
        val first = editor(0)
        val last = editor(4)
        EditorCursor().moveVertical(first, -20)
        EditorCursor().moveVertical(last, 20)
        verify(first, never()).sendKeyEvent(any())
        verify(last, never()).sendKeyEvent(any())
    }

    @Test fun `selection uses absolute offset and preserves emoji`() {
        val ic = editor(1, offset = 200, text = "a😀b")
        EditorCursor().move(ic, 1)
        verify(ic).setSelection(203, 203)
    }

    @Test fun `left collapses selection before moving another character`() {
        val ic = editor(1, 3)
        EditorCursor().move(ic, -1)
        verify(ic).setSelection(1, 1)
    }

    @Test fun `repeated selection uses active endpoint and keeps anchor`() {
        val ic = editor(1)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, 1, true)
        cursor.move(ic, 1, true)
        cursor.move(ic, -1, true)
        verify(ic).setSelection(1, 3)
        verify(ic, times(2)).setSelection(1, 2)
    }

    @Test fun `unsupported selection falls back to paired key events`() {
        val ic = editor(1)
        doReturn(false).whenever(ic).setSelection(any(), any())
        EditorCursor().move(ic, 2)
        verify(ic, times(4)).sendKeyEvent(any())
    }

    @Test fun `new input connection cannot reuse selection anchor`() {
        val first = editor(1)
        val second = editor(2, offset = 100)
        val cursor = EditorCursor()
        cursor.beginSelection(first)
        cursor.move(second, 1, true)
        verify(second).setSelection(102, 103)
    }

    @Test fun `unicode movement clamps at edges without splitting surrogate pair`() {
        assertEquals(1, offsetByCharacters("a😀b", 3, -1))
        assertEquals(4, offsetByCharacters("a😀b", 0, 20))
        assertEquals(0, offsetByCharacters("a😀b", 4, -20))
    }

    @Test fun `normalized reverse selection expands beyond one character`() {
        val ic = editor(3, normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        repeat(3) { cursor.move(ic, -1, true) }
        inOrder(ic) {
            verify(ic).setSelection(2, 3)
            verify(ic).setSelection(1, 3)
            verify(ic).setSelection(0, 3)
        }
    }

    @Test fun `normalized selection can shrink cross anchor and expand the other way`() {
        val ic = editor(3, normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -2, true)
        repeat(3) { cursor.move(ic, 1, true) }
        inOrder(ic) {
            verify(ic).setSelection(1, 3)
            verify(ic).setSelection(2, 3)
            verify(ic).setSelection(3, 3)
            verify(ic).setSelection(3, 4)
        }
    }

    @Test fun `reverse selection keeps absolute anchor and whole unicode codepoints`() {
        val ic = editor(4, offset = 200, text = "a😀b", normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -1, true)
        cursor.move(ic, -1, true)
        verify(ic).setSelection(203, 204)
        verify(ic).setSelection(201, 204)
    }

    @Test fun `cancel reverse selection collapses to the active smaller endpoint`() {
        val ic = editor(3, normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -2, true)
        cursor.endSelection(ic)
        verify(ic).setSelection(1, 1)
        cursor.beginSelection(ic)
        cursor.move(ic, 1, true)
        verify(ic).setSelection(1, 2)
    }

    @Test fun `cancel forward selection collapses to the active larger endpoint`() {
        val ic = editor(1, normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, 2, true)
        cursor.endSelection(ic)
        verify(ic).setSelection(3, 3)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `cancel selection without extracted text uses selected text confirmation`() {
        val ic = mock<InputConnection>()
        whenever(ic.getSelectedText(0)).thenReturn("selected")
        assertCancelKeyPair(ic, KeyEvent.KEYCODE_DPAD_RIGHT) { EditorCursor().endSelection(ic) }
        verify(ic, never()).setSelection(any(), any())
    }

    @Test fun `cancel refused forward selection sends unshifted right pair`() {
        val ic = editor(1, 3)
        doReturn(false).whenever(ic).setSelection(any(), any())
        assertCancelKeyPair(ic, KeyEvent.KEYCODE_DPAD_RIGHT) { EditorCursor().endSelection(ic) }
        verify(ic).setSelection(3, 3)
    }

    @Test fun `cancel refused normalized reverse selection sends unshifted left pair`() {
        val ic = editor(3, normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -2, true)
        doReturn(false).whenever(ic).setSelection(any(), any())
        clearInvocations(ic)
        assertCancelKeyPair(ic, KeyEvent.KEYCODE_DPAD_LEFT) { cursor.endSelection(ic) }
        verify(ic).setSelection(1, 1)
    }

    @Test fun `cancel without known selection never sends a direction`() {
        val ic = mock<InputConnection>()
        EditorCursor().endSelection(ic)
        verify(ic, never()).setSelection(any(), any())
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `cancel rejected collapsed selection does not move the cursor`() {
        val ic = editor(2)
        doReturn(false).whenever(ic).setSelection(any(), any())
        whenever(ic.getSelectedText(0)).thenReturn("")
        EditorCursor().endSelection(ic)
        verify(ic).setSelection(2, 2)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `session reset clears direction without changing the editor selection`() {
        val ic = editor(3, normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -1, true)
        clearInvocations(ic)
        cursor.resetSelection()
        verify(ic, never()).setSelection(any(), any())
        cursor.move(ic, 1, true)
        verify(ic).setSelection(2, 4)
    }

    @Test fun `paragraph boundaries use newline rather than document endpoints`() {
        val ic = editor(6, text = "one\nabcd\nlast")
        val cursor = EditorCursor()
        cursor.moveToParagraphBoundary(ic, false)
        cursor.moveToParagraphBoundary(ic, true)
        verify(ic).setSelection(4, 4)
        verify(ic).setSelection(8, 8)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `selecting paragraph start and end keeps the same anchor`() {
        val ic = editor(6, text = "one\nabcd\nlast", normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.moveToParagraphBoundary(ic, false, true)
        cursor.moveToParagraphBoundary(ic, true, true)
        verify(ic).setSelection(4, 6)
        verify(ic).setSelection(6, 8)
    }

    @Test fun `paragraph keys reach document edges only after the paragraph edge`() {
        val text = "甲\r\n" + "很长的一段😀".repeat(3000) + "\n最后一段"
        val cursor = EditorCursor()
        for (toEnd in listOf(false, true)) {
            val ic = editor(1234, text = text)
            val paragraph = if (toEnd) text.lastIndexOf('\n') else 3
            val document = if (toEnd) text.length else 0
            cursor.moveToParagraphBoundary(ic, toEnd)
            verify(ic).setSelection(paragraph, paragraph)
            verify(ic, never()).setSelection(document, document)
            cursor.moveToParagraphBoundary(ic, toEnd)
            verify(ic).setSelection(document, document)
            verify(ic, never()).sendKeyEvent(any())
        }
    }

    @Test fun `second paragraph action extends either end of a normalized selection from its original anchor`() {
        val ic = editor(6, text = "one\nabcd\nlast", ignoresReverse = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        repeat(2) { cursor.moveToParagraphBoundary(ic, false, true) }
        verify(ic).setSelection(4, 6)
        verify(ic).setSelection(0, 6)
        cursor.endSelection(ic)
        verify(ic).setSelection(0, 0)
        val other = editor(6, text = "one\nabcd\nlast", normalized = true)
        cursor.beginSelection(other)
        repeat(2) { cursor.moveToParagraphBoundary(other, true, true) }
        verify(other).setSelection(6, 8)
        verify(other).setSelection(6, 13)
        cursor.endSelection(other)
        verify(other).setSelection(13, 13)
    }

    @Test fun `document end extends a clipped window and skips all remaining paragraphs`() {
        val full = "prefix\nword\n" + "后面的段落\n".repeat(1800) + "文末"
        val ic = editor(4, offset = 7, text = full.substring(7, 42))
        var position = 11
        whenever(ic.getTextAfterCursor(any(), any())).thenAnswer { full.substring(position).take(it.getArgument(0)) }
        doAnswer { position = it.getArgument(1); true }.whenever(ic).setSelection(any(), any())
        EditorCursor().moveToParagraphBoundary(ic, true)
        assertEquals(full.length, position)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `a hard host text limit uses ctrl end instead of stopping at the clipped edge`() {
        for (tail in listOf("\n后续", "很长的单段文字")) {
            val ic = editor(4, offset = 7, text = "word$tail")
            whenever(ic.getTextAfterCursor(any(), any())).thenAnswer { tail.take(it.getArgument(0)) }
            val events = keyEvents { EditorCursor().moveToParagraphBoundary(ic, true) }
            assertEquals(listOf(
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_END, KeyEvent.META_CTRL_ON),
                listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MOVE_END, KeyEvent.META_CTRL_ON)), events)
        }
    }

    @Test fun `a long single paragraph reaches the real text edges in one action`() {
        val text = "a😀b".repeat(3000)
        for (toEnd in listOf(false, true)) {
            val ic = editor(5000, text = text)
            val target = if (toEnd) text.length else 0
            EditorCursor().moveToParagraphBoundary(ic, toEnd)
            verify(ic).setSelection(target, target)
            verify(ic, never()).sendKeyEvent(any())
        }
    }

    @Test fun `final paragraph end is verified using editor text after cursor`() {
        val ic = editor(10, text = "one\nabcd\nlast")
        EditorCursor().moveToParagraphBoundary(ic, true)
        verify(ic).setSelection(13, 13)
    }

    @Test fun `clipped extracted text is extended to the real paragraph end`() {
        val full = "prefix\n" + "x".repeat(1000) + "\nlast"
        val ic = editor(100, offset = 407, text = full.substring(407, 807))
        whenever(ic.getTextAfterCursor(any(), any())).thenAnswer { full.substring(507).take(it.getArgument(0)) }
        EditorCursor().moveToParagraphBoundary(ic, true)
        verify(ic).getTextAfterCursor(256, 0)
        verify(ic).getTextAfterCursor(512, 0)
        verify(ic).setSelection(1007, 1007)
    }

    @Test fun `clipped extracted text is extended to the real paragraph start`() {
        val full = "prefix\n" + "x".repeat(1000) + "\nlast"
        val ic = editor(100, offset = 407, text = full.substring(407, 807))
        whenever(ic.getTextBeforeCursor(any(), any())).thenAnswer { full.substring(0, 507).takeLast(it.getArgument(0)) }
        EditorCursor().moveToParagraphBoundary(ic, false)
        verify(ic).setSelection(7, 7)
    }

    @Test fun `paragraph delimiters preserve CRLF unicode separators and empty paragraphs`() {
        val text = "a😀\r\nb\u2028\u2029c"
        assertEquals(0, paragraphBoundary(text, 2, false))
        assertEquals(3, paragraphBoundary(text, 2, true))
        assertEquals(3, paragraphBoundary(text, 4, true))
        assertEquals(5, paragraphBoundary(text, 5, false))
        assertEquals(6, paragraphBoundary(text, 5, true))
        assertEquals(7, paragraphBoundary(text, 7, false))
        assertEquals(7, paragraphBoundary(text, 7, true))
        assertEquals(8, paragraphBoundary(text, 9, false))
    }
    @Test fun `overshooting document edges clamps without emitting focus navigation`() {
        val ic = editor(2, text = "a😀b")
        val cursor = EditorCursor()
        cursor.move(ic, 20)
        repeat(3) { cursor.move(ic, 1) }
        cursor.move(ic, -20)
        repeat(3) { cursor.move(ic, -1) }
        verify(ic, times(4)).setSelection(4, 4)
        verify(ic, times(4)).setSelection(0, 0)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `empty document never emits horizontal focus keys`() {
        val ic = editor(0, text = "")
        val cursor = EditorCursor()
        cursor.move(ic, -1)
        cursor.move(ic, 1)
        verify(ic, times(2)).setSelection(0, 0)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `boundary guard still works if editor refuses setSelection`() {
        val ic = editor(4)
        doReturn(false).whenever(ic).setSelection(any(), any())
        EditorCursor().move(ic, 5)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `boundary guard works without extracted text`() {
        val ic = mock<InputConnection>()
        whenever(ic.getTextBeforeCursor(1, 0)).thenReturn("")
        whenever(ic.getTextAfterCursor(1, 0)).thenReturn("")
        EditorCursor().move(ic, -1)
        EditorCursor().move(ic, 1)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `clipped horizontal snapshot does not stop at fragment edge`() {
        val ic = editor(2, offset = 2, text = "cd")
        whenever(ic.getTextAfterCursor(any(), any())).thenReturn("😀xy")
        EditorCursor().move(ic, 2)
        verify(ic).setSelection(7, 7)
        verify(ic, never()).sendKeyEvent(any())
        val reverse = editor(0, offset = 4, text = "xy")
        whenever(reverse.getTextBeforeCursor(any(), any())).thenReturn("ab😀")
        EditorCursor().move(reverse, -2)
        verify(reverse).setSelection(1, 1)
        verify(reverse, never()).sendKeyEvent(any())
    }

    @Test fun `reverse selection overshoot stays anchored and clamps both ends`() {
        val ic = editor(2, text = "abcd", normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -20, true)
        cursor.move(ic, 20, true)
        verify(ic).setSelection(0, 2)
        verify(ic).setSelection(2, 4)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `selection expands left up and to paragraph start when host ignores reversed ranges`() {
        val ic = editor(6, text = "one\nabcd\nlast", ignoresReverse = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -1, true)
        cursor.move(ic, -1, true)
        cursor.moveVertical(ic, -1, true)
        cursor.move(ic, 1, true)
        cursor.moveToParagraphBoundary(ic, false, true)
        inOrder(ic) {
            verify(ic).setSelection(5, 6)
            verify(ic).setSelection(4, 6)
            verify(ic).setSelection(0, 6)
            verify(ic).setSelection(1, 6)
            verify(ic).setSelection(0, 6)
        }
        cursor.endSelection(ic)
        verify(ic).setSelection(0, 0)
    }

    private fun keyEvents(action: () -> Unit): List<List<Int>> {
        val events = mutableListOf<List<Int>>()
        mockConstruction(KeyEvent::class.java) { _, construction ->
            val args = construction.arguments()
            events += listOf(args[2] as Int, args[3] as Int, args[5] as Int)
        }.use { action() }
        return events
    }

    @Test fun `multi line arrows let the host move by visual line but never leave the text`() {
        val ic = editor(6, text = "one\nabcd\nlast")
        val cursor = EditorCursor()
        assertEquals(listOf(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 0), listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP, 0)),
            keyEvents { cursor.moveLine(ic, -1, multiLine = true) })
        val first = editor(0, text = "one\nabcd")
        val last = editor(8, text = "one\nabcd")
        assertEquals(emptyList<List<Int>>(), keyEvents {
            assertEquals(false, cursor.moveLine(first, -1, multiLine = true))
            assertEquals(false, cursor.moveLine(last, 1, multiLine = true))
            assertEquals(false, cursor.moveLine(first, -1, selecting = true, multiLine = true))
        })
        val missing = mock<InputConnection>()
        whenever(missing.getTextBeforeCursor(1, 0)).thenReturn("")
        assertEquals(false, cursor.moveLine(missing, -1, multiLine = true))
        verify(missing, never()).sendKeyEvent(any())
    }

    @Test fun `single line arrows keep the in-text movement`() {
        val ic = editor(2)
        EditorCursor().moveLine(ic, -1)
        verify(ic).setSelection(0, 0)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `plain arrow with a selection collapses instead of sending a focus key`() {
        val ic = editor(0, 4)
        EditorCursor().moveLine(ic, 1, multiLine = true)
        verify(ic).setSelection(4, 4)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `selecting by line with the active end on the left moves it without shift and keeps the anchor`() {
        // 用户 10-30：选择中 ← ← 再按行首，选区少了末尾两个字。宿主不收反向选区，Shift 动的是锚点那一端。
        val ic = editor(6, text = "one\nabcd\nlast", ignoresReverse = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -1, true)
        clearInvocations(ic)
        assertEquals(listOf(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 0), listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP, 0)),
            keyEvents { cursor.moveLine(ic, -1, selecting = true, multiLine = true) })
        verify(ic).setSelection(5, 5)
        // 宿主先回报折叠（还在 5，不算），再回报移到上一行的位置，此时接回锚点 6。
        cursor.observeSelection(ic, 5, 5)
        verify(ic, never()).setSelection(1, 6)
        cursor.observeSelection(ic, 1, 1)
        verify(ic).setSelection(1, 6)
    }

    @Test fun `line start after selecting leftwards keeps the original anchor`() {
        val ic = editor(7, text = "今天天气真好世", ignoresReverse = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, -1, true)
        cursor.move(ic, -1, true)
        verify(ic).setSelection(5, 7)
        clearInvocations(ic)
        assertEquals(listOf(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_HOME, 0), listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MOVE_HOME, 0)),
            keyEvents { cursor.moveToLineBoundary(ic, false, selecting = true) })
        verify(ic).setSelection(5, 5)
        cursor.observeSelection(ic, 5, 5)
        cursor.observeSelection(ic, 0, 0)
        verify(ic).setSelection(0, 7)
        // 已在行首：宿主不会动，不折叠选区。
        clearInvocations(ic)
        assertEquals(emptyList<List<Int>>(), keyEvents { assertEquals(false, cursor.moveToLineBoundary(ic, false, selecting = true)) })
        verify(ic, never()).setSelection(any(), any())
    }

    @Test fun `line end while selecting rightwards still holds shift`() {
        val ic = editor(2, text = "abcdef")
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, 1, true)
        clearInvocations(ic)
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_END, shift),
            keyEvents { cursor.moveToLineBoundary(ic, true, selecting = true) }[1])
        verify(ic, never()).setSelection(any(), any())
    }

    @Test fun `line start and end use the host visual line keys`() {
        val ic = editor(6, text = "one\nabcd\nlast")
        val cursor = EditorCursor()
        assertEquals(listOf(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_HOME, 0), listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MOVE_HOME, 0)),
            keyEvents { cursor.moveToLineBoundary(ic, false) })
        cursor.beginSelection(ic)
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_END, shift),
            keyEvents { cursor.moveToLineBoundary(ic, true, selecting = true) }[1])
        verify(ic, never()).setSelection(any(), any())
    }

    // 用户 11-08：剪贴板编辑栏（键盘自己的悬浮输入框）按上下键没反应。那里发方向键会被系统丢掉，
    // 必须按它自己的排版直接设选区。假排版：每 4 个字一行（"abcdefghij" → abcd / efgh / ij）。
    private val fourPerLine = object : EditorCursor.VisualLines {
        override fun verticalTarget(offset: Int, direction: Int): Int {
            val line = offset / 4 + direction
            return when {
                line < 0 -> 0
                line > 2 -> 10
                else -> minOf(line * 4 + offset % 4, 10)
            }
        }
        override fun lineBoundary(offset: Int, toEnd: Boolean): Int {
            val line = minOf(offset / 4, 2)
            return if (!toEnd) line * 4 else if (line == 2) 10 else line * 4 + 3
        }
    }

    @Test fun `internal editor up and down follow its own layout and never send keys`() {
        val ic = editor(6, text = "abcdefghij")
        val cursor = EditorCursor()
        assertEquals(true, cursor.moveLine(ic, -1, multiLine = true, lines = fourPerLine))
        verify(ic).setSelection(2, 2)
        assertEquals(true, cursor.moveLine(ic, -1, multiLine = true, lines = fourPerLine))
        verify(ic).setSelection(0, 0)
        assertEquals(false, cursor.moveLine(ic, -1, multiLine = true, lines = fourPerLine))
        cursor.moveLine(ic, 1, multiLine = true, lines = fourPerLine)
        verify(ic).setSelection(4, 4)
        cursor.moveLine(ic, 1, multiLine = true, lines = fourPerLine)
        verify(ic).setSelection(8, 8)
        cursor.moveLine(ic, 1, multiLine = true, lines = fourPerLine)
        verify(ic).setSelection(10, 10)
        assertEquals(false, cursor.moveLine(ic, 1, multiLine = true, lines = fourPerLine))
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `internal editor shift up and down keep the anchor`() {
        val ic = editor(6, text = "abcdefghij")
        val cursor = EditorCursor()
        cursor.moveLine(ic, 1, selecting = true, multiLine = true, lines = fourPerLine)
        verify(ic).setSelection(6, 10)
        cursor.moveLine(ic, -1, selecting = true, multiLine = true, lines = fourPerLine)
        cursor.moveLine(ic, -1, selecting = true, multiLine = true, lines = fourPerLine)
        verify(ic).setSelection(2, 6)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `internal editor line start and end use visual lines without keys`() {
        val ic = editor(6, text = "abcdefghij")
        val cursor = EditorCursor()
        assertEquals(true, cursor.moveToLineBoundary(ic, toEnd = true, lines = fourPerLine))
        verify(ic).setSelection(7, 7)
        cursor.moveToLineBoundary(ic, toEnd = false, selecting = true, lines = fourPerLine)
        verify(ic).setSelection(4, 7)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `internal editor hardware arrows never fall back to sending keys`() {
        val ic = editor(0, text = "abcdefghij")
        doReturn(false).whenever(ic).setSelection(any(), any())
        val cursor = EditorCursor()
        for (key in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)) {
            cursor.movePhysical(ic, key, lines = fourPerLine)
        }
        verify(ic, never()).sendKeyEvent(any())
    }

    // 第二十八版：开头/结尾不设全文完整性门槛。片段窗口里也要直接 setSelection 到 0/总长，
    // 不能退 Ctrl+MOVE_HOME/END 让不理它的宿主原地不动。
    /** 只给片段窗口的宿主：ExtractedText 是 [windowStart, windowEnd) 一段，前后文按绝对位置给。 */
    private fun partialEditor(
        fullText: String,
        position: Int,
        windowStart: Int,
        windowEnd: Int,
        partialEndOffset: Int,
    ): InputConnection {
        var selStart = position
        var selEnd = position
        return mock {
            on { getExtractedText(any(), any()) } doAnswer {
                ExtractedText().apply {
                    text = fullText.substring(windowStart, windowEnd)
                    startOffset = windowStart
                    selectionStart = selStart - windowStart
                    selectionEnd = selEnd - windowStart
                    this.partialEndOffset = partialEndOffset
                }
            }
            on { getTextBeforeCursor(any(), any()) } doAnswer {
                val end = minOf(selStart, selEnd)
                fullText.substring(maxOf(0, end - it.getArgument<Int>(0)), end)
            }
            on { getTextAfterCursor(any(), any()) } doAnswer {
                val start = maxOf(selStart, selEnd)
                fullText.substring(start, minOf(fullText.length, start + it.getArgument<Int>(0)))
            }
            on { setSelection(any(), any()) } doAnswer {
                selStart = it.getArgument(0)
                selEnd = it.getArgument(1)
                true
            }
        }
    }

    @Test fun `document start jumps to zero from a partial window without fallback keys`() {
        val ic = partialEditor("0123456789abcdef", position = 10, windowStart = 8, windowEnd = 14, partialEndOffset = 1)
        val result = EditorCursor().moveToDocumentBoundary(ic, toEnd = false)
        assertEquals(0, result.target)
        assertEquals(true, result.setSelectionAccepted)
        assertEquals(true, result.verifiedAtBoundary)
        assertEquals(false, result.fallbackSent)
        verify(ic).setSelection(0, 0)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `document end probes chunks to the real end when the tail is partial`() {
        val ic = partialEditor("0123456789abcdef", position = 10, windowStart = 8, windowEnd = 14, partialEndOffset = 1)
        val result = EditorCursor().moveToDocumentBoundary(ic, toEnd = true)
        assertEquals(16, result.target)
        assertEquals(true, result.verifiedAtBoundary)
        assertEquals(false, result.fallbackSent)
        verify(ic).setSelection(16, 16)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `document end does not stop at a clipped window that claims a complete tail`() {
        // 片段窗口报 partialEndOffset < 0 冒充全文：候选总长 14 后面还有字，必须继续探到真文末 16。
        val ic = partialEditor("0123456789abcdef", position = 10, windowStart = 8, windowEnd = 14, partialEndOffset = -1)
        val result = EditorCursor().moveToDocumentBoundary(ic, toEnd = true)
        assertEquals(16, result.target)
        verify(ic).setSelection(16, 16)
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun `refused document start falls back to ctrl home with full meta`() {
        val ic = editor(2)
        doReturn(false).whenever(ic).setSelection(any(), any())
        doReturn(true).whenever(ic).sendKeyEvent(any())
        lateinit var result: DocumentBoundaryResult
        val events = keyEvents { result = EditorCursor().moveToDocumentBoundary(ic, toEnd = false) }
        assertEquals(0, result.target)
        assertEquals(false, result.setSelectionAccepted)
        assertEquals(false, result.verifiedAtBoundary)
        assertEquals(true, result.fallbackSent)
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        assertEquals(
            listOf(
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT, ctrl),
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_HOME, ctrl),
                listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MOVE_HOME, ctrl),
                listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT, 0),
            ),
            events,
        )
    }

    @Test fun `selecting document start and end keep the anchor`() {
        val start = editor(6, text = "one\nabcd\nlast", normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(start)
        val toStart = cursor.moveToDocumentBoundary(start, toEnd = false, selecting = true)
        assertEquals(true, toStart.verifiedAtBoundary)
        verify(start).setSelection(0, 6)
        verify(start, never()).sendKeyEvent(any())

        val end = editor(6, text = "one\nabcd\nlast", normalized = true)
        cursor.beginSelection(end)
        val toEnd = cursor.moveToDocumentBoundary(end, toEnd = true, selecting = true)
        assertEquals(13, toEnd.target)
        assertEquals(true, toEnd.verifiedAtBoundary)
        verify(end).setSelection(6, 13)
        verify(end, never()).sendKeyEvent(any())
    }

    @Test fun `anchor at the boundary does not verify a selecting jump that never moved`() {
        // 锚点在 0、活动端在 3：选区贴着开头但活动端没到开头，不能误报已到。
        val ic = editor(0, text = "abcd", normalized = true)
        val cursor = EditorCursor()
        cursor.beginSelection(ic)
        cursor.move(ic, 3, selecting = true)
        doReturn(false).whenever(ic).setSelection(any(), any())
        doReturn(true).whenever(ic).sendKeyEvent(any())
        lateinit var result: DocumentBoundaryResult
        val events = keyEvents { result = cursor.moveToDocumentBoundary(ic, toEnd = false, selecting = true) }
        assertEquals(false, result.verifiedAtBoundary)
        assertEquals(true, result.fallbackSent)
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or
            KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_HOME, meta), events[2])
    }

    @Test fun `unreadable host still gets a document boundary attempt and unknown verification`() {
        val ic = mock<InputConnection>()
        val result = EditorCursor().moveToDocumentBoundary(ic, toEnd = false)
        assertEquals(0, result.target)
        assertEquals(false, result.setSelectionAccepted)
        assertEquals(null, result.verifiedAtBoundary)
        verify(ic).setSelection(0, 0)
        verify(ic, times(4)).sendKeyEvent(any())
    }

    @Test fun `document boundary target and chunk math`() {
        assertEquals(0, documentBoundaryTarget(toEnd = false, startOffset = 200, textLength = 4, partialEndOffset = 3))
        assertEquals(204, documentBoundaryTarget(toEnd = true, startOffset = 200, textLength = 4, partialEndOffset = -1))
        assertEquals(null, documentBoundaryTarget(toEnd = true, startOffset = 200, textLength = 4, partialEndOffset = 0))
        assertEquals(16, documentEndFromChunk(selectionEnd = 10, requested = 8192, returnedLength = 6))
        assertEquals(null, documentEndFromChunk(selectionEnd = 10, requested = 8192, returnedLength = 8192))
    }

    @Test fun `document boundary announcement follows intent and verification`() {
        assertEquals("开头，甲", documentBoundaryAnnouncement(false, secret = false, atBoundary = true, edgeChar = "甲"))
        assertEquals("乙，结尾", documentBoundaryAnnouncement(true, secret = false, atBoundary = true, edgeChar = "乙"))
        assertEquals("开头", documentBoundaryAnnouncement(false, secret = true, atBoundary = true, edgeChar = "甲"))
        assertEquals("结尾", documentBoundaryAnnouncement(true, secret = false, atBoundary = true, edgeChar = ""))
        // 探不到按意图念，不带可能来自中间位置的字；确认没到才念未能。
        assertEquals("开头", documentBoundaryAnnouncement(false, secret = false, atBoundary = null, edgeChar = "甲"))
        assertEquals("未能跳到结尾", documentBoundaryAnnouncement(true, secret = false, atBoundary = false, edgeChar = "乙"))
        assertEquals("未能跳到开头", documentBoundaryAnnouncement(false, secret = false, atBoundary = false, edgeChar = null))
    }

    @Test fun `spoken char name gives punctuation text names`() {
        // 拖光标经过标点：孤立标点播报读屏有时不念，必须念文字名称。
        assertEquals("逗号", spokenCharName("，"))
        assertEquals("句号", spokenCharName("。"))
        assertEquals("顿号", spokenCharName("、"))
        assertEquals("分号", spokenCharName("；"))
        assertEquals("冒号", spokenCharName("："))
        assertEquals("问号", spokenCharName("？"))
        assertEquals("感叹号", spokenCharName("！"))
        assertEquals("左双引号", spokenCharName("“"))
        assertEquals("右双引号", spokenCharName("”"))
        assertEquals("左括号", spokenCharName("（"))
        assertEquals("右括号", spokenCharName("）"))
        assertEquals("省略号", spokenCharName("…"))
        assertEquals("破折号", spokenCharName("—"))
        assertEquals("英文逗号", spokenCharName(","))
        assertEquals("英文句点", spokenCharName("."))
        assertEquals("艾特", spokenCharName("@"))
        assertEquals("百分号", spokenCharName("%"))
        assertEquals("换行", spokenCharName("\n"))
        assertEquals("空格", spokenCharName(" "))
        // 全角符号变体同样给文字名称，拖光标经过不静默。
        assertEquals("全角句点", spokenCharName("．"))
        assertEquals("减号", spokenCharName("－"))
        assertEquals("斜杠", spokenCharName("／"))
        assertEquals("加号", spokenCharName("＋"))
        assertEquals("等号", spokenCharName("＝"))
        assertEquals("百分号", spokenCharName("％"))
        assertEquals("与号", spokenCharName("＆"))
        assertEquals("艾特", spokenCharName("＠"))
        assertEquals("井号", spokenCharName("＃"))
        assertEquals("美元号", spokenCharName("＄"))
        assertEquals("星号", spokenCharName("＊"))
        assertEquals("小于号", spokenCharName("＜"))
        assertEquals("大于号", spokenCharName("＞"))
        assertEquals("左中括号", spokenCharName("［"))
        assertEquals("右中括号", spokenCharName("］"))
        assertEquals("反斜杠", spokenCharName("＼"))
        assertEquals("脱字符", spokenCharName("＾"))
        assertEquals("下划线", spokenCharName("＿"))
        assertEquals("反引号", spokenCharName("｀"))
        assertEquals("左大括号", spokenCharName("｛"))
        assertEquals("右大括号", spokenCharName("｝"))
        assertEquals("竖线", spokenCharName("｜"))
        assertEquals("双引号", spokenCharName("＂"))
        assertEquals("单引号", spokenCharName("＇"))
        // 汉字与字母照字面，不受影响。
        assertEquals("甲", spokenCharName("甲"))
        assertEquals("a", spokenCharName("a"))
        assertEquals("1", spokenCharName("1"))
    }

    @Test fun `fullscreen cursor explain announces boundary and left char`() {
        val explain: (String) -> String = { "解释$it" }
        // 中间位置解释光标左边的字；拖到开头念开头加第一个字，拖到结尾带结尾。
        assertEquals("解释乙", fullscreenCursorExplainAnnouncement("甲乙", "丙丁", 1, false, explain))
        assertEquals("解释乙", fullscreenCursorExplainAnnouncement("甲乙", "丙丁", -1, false, explain))
        assertEquals("开头，解释甲", fullscreenCursorExplainAnnouncement("", "甲乙", -1, false, explain))
        assertEquals("解释乙，结尾", fullscreenCursorExplainAnnouncement("甲乙", "", 1, false, explain))
        // 无候选只有编辑框文字、光标已在边界继续拖：开头/结尾照样念，不静默。
        assertEquals("开头，解释甲", fullscreenCursorExplainAnnouncement("", "甲", 1, false, explain))
        assertEquals("解释甲，结尾", fullscreenCursorExplainAnnouncement("甲", "", -1, false, explain))
        // 空文本按拖动方向念开头/结尾；读不到念读不到。
        assertEquals("开头", fullscreenCursorExplainAnnouncement("", "", -1, false, explain))
        assertEquals("结尾", fullscreenCursorExplainAnnouncement("", "", 1, false, explain))
        assertEquals("读不到编辑框内容", fullscreenCursorExplainAnnouncement(null, "甲", 1, false, explain))
        assertEquals("读不到编辑框内容", fullscreenCursorExplainAnnouncement("甲", null, -1, false, explain))
        // 密码框只念开头/结尾，中间位置不念内容。
        assertEquals("开头", fullscreenCursorExplainAnnouncement("", "甲乙", -1, true, explain))
        assertEquals("结尾", fullscreenCursorExplainAnnouncement("甲乙", "", 1, true, explain))
        assertEquals(null as String?, fullscreenCursorExplainAnnouncement("甲乙", "丙丁", 1, true, explain))
    }

    // 第三十二版编辑面板上下键：外部框同步逻辑行 setSelection、念落点整行，
    // 不再 DPAD 复探补偿；读不到文字或 setSelection 被拒才一次 DPAD 后备。
    @Test fun `edit panel vertical moves by logical line synchronously and returns whole landing line`() {
        val up = editor(6, text = "one\nabcd\nlast")
        val upResult = EditorCursor().moveEditPanelVertical(up, -1)
        assertEquals(6 to 6, upResult.before)
        assertEquals(2 to 2, upResult.after)
        assertEquals(true, upResult.changed)
        assertEquals(VerticalRoute.LOGICAL, upResult.route)
        assertEquals("one", upResult.lineText)
        verify(up).setSelection(2, 2)
        verify(up, never()).sendKeyEvent(any())

        val down = editor(6, text = "one\nabcd\nlast")
        val downResult = EditorCursor().moveEditPanelVertical(down, 1)
        assertEquals(11 to 11, downResult.after)
        assertEquals("last", downResult.lineText)
        assertEquals("last", verticalMoveAnnouncement(1, secret = false, downResult))
        verify(down).setSelection(11, 11)
        verify(down, never()).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical selecting keeps anchor in both directions`() {
        val forward = editor(6, text = "one\nabcd\nlast", normalized = true)
        val forwardCursor = EditorCursor()
        forwardCursor.beginSelection(forward)
        val downResult = forwardCursor.moveEditPanelVertical(forward, 1, selecting = true)
        assertEquals(6 to 11, downResult.after)
        assertEquals("last", downResult.lineText)
        assertEquals(6 to 11, forwardCursor.selectionAnchorActive())
        verify(forward).setSelection(6, 11)
        verify(forward, never()).sendKeyEvent(any())

        // 活动端在锚点左边也直接带锚点设选区，不折叠、不发 Shift+DPAD 等回报。
        val reverse = editor(6, text = "one\nabcd\nlast", ignoresReverse = true)
        val reverseCursor = EditorCursor()
        reverseCursor.beginSelection(reverse)
        reverseCursor.move(reverse, -1, selecting = true)
        clearInvocations(reverse)
        val upResult = reverseCursor.moveEditPanelVertical(reverse, -1, selecting = true)
        assertEquals(1 to 6, upResult.after)
        assertEquals("one", upResult.lineText)
        assertEquals(6 to 1, reverseCursor.selectionAnchorActive())
        verify(reverse).setSelection(1, 6)
        verify(reverse, never()).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical collapses an existing selection to the direction end first`() {
        val up = editor(4, 9, text = "one\nabcd\nlast")
        val upResult = EditorCursor().moveEditPanelVertical(up, -1)
        assertEquals(4 to 4, upResult.after)
        assertEquals(true, upResult.changed)
        assertEquals("abcd", upResult.lineText)
        verify(up).setSelection(4, 4)
        verify(up, never()).sendKeyEvent(any())

        val down = editor(4, 9, text = "one\nabcd\nlast")
        val downResult = EditorCursor().moveEditPanelVertical(down, 1)
        assertEquals(9 to 9, downResult.after)
        assertEquals("last", downResult.lineText)
        verify(down).setSelection(9, 9)
        verify(down, never()).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical announces empty line and document edges without dpad`() {
        val empty = editor(1, text = "one\n\nlast")
        val emptyResult = EditorCursor().moveEditPanelVertical(empty, 1)
        assertEquals(4 to 4, emptyResult.after)
        assertEquals("", emptyResult.lineText)
        assertEquals("空行", verticalMoveAnnouncement(1, secret = false, emptyResult))
        verify(empty, never()).sendKeyEvent(any())

        val first = editor(0, text = "one\nabcd\nlast")
        val firstResult = EditorCursor().moveEditPanelVertical(first, -1)
        assertEquals(false, firstResult.changed)
        assertEquals(VerticalRoute.EDGE, firstResult.route)
        assertEquals("已到文首，one", verticalMoveAnnouncement(-1, secret = false, firstResult))
        verify(first, never()).setSelection(any(), any())
        verify(first, never()).sendKeyEvent(any())

        val last = editor(13, text = "one\nabcd\nlast")
        val lastResult = EditorCursor().moveEditPanelVertical(last, 1)
        assertEquals(false, lastResult.changed)
        assertEquals(VerticalRoute.EDGE, lastResult.route)
        assertEquals("已到文末，last", verticalMoveAnnouncement(1, secret = false, lastResult))
        verify(last, never()).setSelection(any(), any())
        verify(last, never()).sendKeyEvent(any())

        // 第一行里按上到文首、最后一行里按下到文末，念明文首/文末加整行。
        val toStart = EditorCursor().moveEditPanelVertical(editor(2, text = "one\nabcd"), -1)
        assertEquals(0 to 0, toStart.after)
        assertEquals("文首，one", verticalMoveAnnouncement(-1, secret = false, toStart))
        val toEnd = EditorCursor().moveEditPanelVertical(editor(11, text = "one\nabcd\nlast"), 1)
        assertEquals(13 to 13, toEnd.after)
        assertEquals("文末，last", verticalMoveAnnouncement(1, secret = false, toEnd))
    }

    @Test fun `edit panel vertical expands a partial window before computing the logical line`() {
        val full = "0123\nabcdefghij\nlast"
        val up = partialEditor(full, position = 10, windowStart = 8, windowEnd = 13, partialEndOffset = 1)
        val upResult = EditorCursor().moveEditPanelVertical(up, -1)
        assertEquals(4 to 4, upResult.after)
        assertEquals("0123", upResult.lineText)
        verify(up).setSelection(4, 4)
        verify(up, never()).sendKeyEvent(any())

        val down = partialEditor(full, position = 10, windowStart = 8, windowEnd = 13, partialEndOffset = 1)
        val downResult = EditorCursor().moveEditPanelVertical(down, 1)
        assertEquals(20 to 20, downResult.after)
        assertEquals("last", downResult.lineText)
        assertEquals("文末，last", verticalMoveAnnouncement(1, secret = false, downResult))
        verify(down).setSelection(20, 20)
        verify(down, never()).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical internal editor follows visual lines and never sends dpad`() {
        val ic = editor(6, text = "abcdefghij")
        val cursor = EditorCursor()
        val upResult = cursor.moveEditPanelVertical(ic, -1, lines = fourPerLine)
        assertEquals(2 to 2, upResult.after)
        assertEquals(VerticalRoute.VISUAL, upResult.route)
        verify(ic).setSelection(2, 2)
        val downResult = cursor.moveEditPanelVertical(ic, 1, selecting = true, lines = fourPerLine)
        assertEquals(2 to 6, downResult.after)
        assertEquals(VerticalRoute.VISUAL, downResult.route)
        verify(ic, never()).sendKeyEvent(any())

        // 内部框 setSelection 被拒也不发 DPAD（会被系统丢掉），直接报失败。
        val refused = editor(6, text = "abcdefghij")
        doReturn(false).whenever(refused).setSelection(any(), any())
        val refusedResult = EditorCursor().moveEditPanelVertical(refused, -1, lines = fourPerLine)
        assertEquals(VerticalRoute.FAILED, refusedResult.route)
        assertEquals(false, refusedResult.changed)
        assertEquals("未能向上移动", verticalMoveAnnouncement(-1, secret = false, refusedResult))
        verify(refused, never()).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical unreadable text sends one dpad fallback with real timestamps`() {
        val ic = mock<InputConnection>()
        whenever(ic.getTextBeforeCursor(1, 0)).thenReturn("x")
        doReturn(true).whenever(ic).sendKeyEvent(any())
        val times = mutableListOf<Pair<Long, Long>>()
        lateinit var result: VerticalMoveResult
        org.mockito.Mockito.mockStatic(
            android.os.SystemClock::class.java,
            org.mockito.stubbing.Answer { call ->
                if (call.method.name == "uptimeMillis") 123_456L
                else org.mockito.Answers.RETURNS_DEFAULTS.answer(call)
            },
        ).use {
            mockConstruction(KeyEvent::class.java) { _, construction ->
                val args = construction.arguments()
                times += (args[0] as Long) to (args[1] as Long)
            }.use {
                result = EditorCursor().moveEditPanelVertical(ic, -1)
            }
        }
        assertEquals(VerticalRoute.DPAD_FALLBACK, result.route)
        assertEquals(null, result.changed)
        assertEquals(true, result.accepted)
        assertEquals(null, result.after)
        assertEquals("上一行", verticalMoveAnnouncement(-1, secret = false, result))
        // 只发一次按下/抬起，时间戳是真实 uptime 不是 0。
        verify(ic, times(2)).sendKeyEvent(any())
        assertEquals(listOf(123_456L to 123_456L, 123_456L to 123_456L), times)
    }

    @Test fun `edit panel vertical selecting fallback holds shift and refused fallback is not silent`() {
        val selecting = mock<InputConnection>()
        whenever(selecting.getTextAfterCursor(1, 0)).thenReturn("x")
        doReturn(true).whenever(selecting).sendKeyEvent(any())
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        assertEquals(
            listOf(
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, shift),
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, shift),
                listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN, shift),
                listOf(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0),
            ),
            keyEvents {
                val result = EditorCursor().moveEditPanelVertical(selecting, 1, selecting = true)
                assertEquals(VerticalRoute.DPAD_FALLBACK, result.route)
                assertEquals("下一行", verticalMoveAnnouncement(1, secret = false, result))
            },
        )
        verify(selecting, times(4)).sendKeyEvent(any())

        val refused = mock<InputConnection>()
        whenever(refused.getTextAfterCursor(1, 0)).thenReturn("x")
        val refusedResult = EditorCursor().moveEditPanelVertical(refused, 1)
        assertEquals(VerticalRoute.DPAD_FALLBACK, refusedResult.route)
        assertEquals(false, refusedResult.changed)
        assertEquals(false, refusedResult.accepted)
        assertEquals("未能向下移动", verticalMoveAnnouncement(1, secret = false, refusedResult))
        verify(refused, times(2)).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical refused setSelection sends exactly one dpad fallback`() {
        val ic = editor(6, text = "one\nabcd\nlast")
        doReturn(false).whenever(ic).setSelection(any(), any())
        doReturn(true).whenever(ic).sendKeyEvent(any())
        val result = EditorCursor().moveEditPanelVertical(ic, 1)
        assertEquals(VerticalRoute.DPAD_FALLBACK, result.route)
        assertEquals(null, result.changed)
        assertEquals("下一行", verticalMoveAnnouncement(1, secret = false, result))
        verify(ic).setSelection(11, 11)
        verify(ic, times(2)).sendKeyEvent(any())
    }

    @Test fun `edit panel vertical unreadable at document edge sends no dpad`() {
        val first = mock<InputConnection>()
        whenever(first.getTextBeforeCursor(1, 0)).thenReturn("")
        val firstResult = EditorCursor().moveEditPanelVertical(first, -1)
        assertEquals(VerticalRoute.EDGE, firstResult.route)
        assertEquals("已到文首", verticalMoveAnnouncement(-1, secret = false, firstResult))
        verify(first, never()).sendKeyEvent(any())

        val last = mock<InputConnection>()
        whenever(last.getTextAfterCursor(1, 0)).thenReturn("")
        val lastResult = EditorCursor().moveEditPanelVertical(last, 1)
        assertEquals(VerticalRoute.EDGE, lastResult.route)
        assertEquals("已到文末", verticalMoveAnnouncement(1, secret = false, lastResult))
        verify(last, never()).sendKeyEvent(any())
    }

    @Test fun `current vertical line returns the whole landing line for long press release`() {
        val ic = editor(6, text = "one\nabcd\nlast")
        val snapshot = EditorCursor().currentVerticalLine(ic, 1)
        assertEquals("abcd", snapshot?.lineText)
        assertEquals(false, snapshot?.atDocumentStart)
        assertEquals(false, snapshot?.atDocumentEnd)
        verify(ic, never()).sendKeyEvent(any())
    }

    private fun verticalResult(
        changed: Boolean? = true,
        accepted: Boolean = true,
        lineText: String? = "甲乙丙",
        atStart: Boolean? = false,
        atEnd: Boolean? = false,
        route: VerticalRoute = VerticalRoute.LOGICAL,
    ) = VerticalMoveResult(null, null, changed, route, accepted, lineText, atStart, atEnd)

    @Test fun `vertical announcement speaks whole line empty blank secret and failure`() {
        assertEquals("甲乙丙", verticalMoveAnnouncement(-1, secret = false, verticalResult()))
        assertEquals("空行", verticalMoveAnnouncement(1, secret = false, verticalResult(lineText = "")))
        assertEquals("空格，空格", verticalMoveAnnouncement(1, secret = false, verticalResult(lineText = "  ")))
        // 密码框不念整行，只念方向；文首文末仍念明。
        assertEquals("上一行", verticalMoveAnnouncement(-1, secret = true, verticalResult()))
        assertEquals(
            "已到文首",
            verticalMoveAnnouncement(
                -1, secret = true,
                verticalResult(changed = false, accepted = false, atStart = true, route = VerticalRoute.EDGE),
            ),
        )
        // DPAD 后备落点未知念上一行/下一行；确认没动念未能移动，带当前行也不静默。
        assertEquals(
            "下一行",
            verticalMoveAnnouncement(
                1, secret = false,
                verticalResult(changed = null, lineText = null, route = VerticalRoute.DPAD_FALLBACK),
            ),
        )
        assertEquals(
            "未能向下移动",
            verticalMoveAnnouncement(
                1, secret = false,
                verticalResult(changed = false, accepted = false, lineText = null, route = VerticalRoute.FAILED),
            ),
        )
        assertEquals(
            "未能向上移动，甲乙丙",
            verticalMoveAnnouncement(
                -1, secret = false,
                verticalResult(changed = false, accepted = false, route = VerticalRoute.FAILED),
            ),
        )
    }

    @Test fun `vertical action parsing strips source suffix and keeps base action`() {
        assertEquals(
            VerticalEditAction("arrow_up", -1, false, VerticalMoveSource.LIFT, 0),
            parseVerticalAction("arrow_up@lift"),
        )
        assertEquals(
            VerticalEditAction("select_arrow_down", 1, true, VerticalMoveSource.LONG_FIRST, 0),
            parseVerticalAction("select_arrow_down@long_first"),
        )
        assertEquals(
            VerticalEditAction("arrow_down", 1, false, VerticalMoveSource.REPEAT, 3),
            parseVerticalAction("arrow_down@repeat:3"),
        )
        // 长按松手带最后一步序号，控制器只念最终整行、不移动。
        assertEquals(
            VerticalEditAction("arrow_down", 1, false, VerticalMoveSource.LONG_END, 3),
            parseVerticalAction("arrow_down@long_end:3"),
        )
        assertEquals(
            VerticalEditAction("select_arrow_up", -1, true, VerticalMoveSource.LONG_END, 0),
            parseVerticalAction("select_arrow_up@long_end:0"),
        )
        // 没带来源的旧调用照常是上下动作，来源不明。
        assertEquals(
            VerticalEditAction("arrow_up", -1, false, VerticalMoveSource.UNKNOWN, 0),
            parseVerticalAction("arrow_up"),
        )
        // 后缀写坏不丢动作，只记来源不明。
        assertEquals(VerticalMoveSource.UNKNOWN, parseVerticalAction("arrow_up@repeat:x")?.source)
        assertEquals(VerticalMoveSource.UNKNOWN, parseVerticalAction("arrow_up@repeat:0")?.source)
        assertEquals(VerticalMoveSource.UNKNOWN, parseVerticalAction("arrow_up@long_end:x")?.source)
        // 不是上下动作不解析，左右键与删除不受影响。
        assertEquals(null, parseVerticalAction("arrow_left@lift"))
        assertEquals(null, parseVerticalAction("delete"))
        assertEquals(null, parseVerticalAction("select_all"))
    }

    @Test fun `screen reader long press first fire is unified at six hundred milliseconds`() {
        // 第三十二版删编辑上下键 400ms 特殊首发，四方向与删除统一 600ms。
        assertEquals(600L, com.kingzcheung.xime.ui.keyboard.SR_LONG_PRESS_INITIAL_MS)
    }

}
