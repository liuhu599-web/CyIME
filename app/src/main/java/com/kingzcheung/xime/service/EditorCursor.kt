package com.kingzcheung.xime.service

import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import com.kingzcheung.xime.util.FileLogger
import kotlin.math.abs

/** 编辑器光标操作不经过 Rime，所有键盘布局使用相同的选择区语义。 */
internal class EditorCursor(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /**
     * 键盘自己的输入框（剪贴板编辑、新增固定等）按它自己的排版给出的视觉行位置，都是绝对偏移。
     * 这些框在没有窗口焦点的键盘窗口/悬浮窗里，发方向键会被系统直接丢掉（用户 11-08：剪贴板编辑栏上下键没反应），
     * 所以上下、行首行尾都按排版算好位置再设选区。排版还没出来时返回 null，退回按文本换行。
     */
    interface VisualLines {
        fun verticalTarget(offset: Int, direction: Int): Int?
        fun lineBoundary(offset: Int, toEnd: Boolean): Int?
    }

    private companion object {
        const val PENDING_TIMEOUT_MS = 1_000L
        /** 拖动中停顿超过这么久，下一格重新读一次输入框。 */
        const val DRAG_TEXT_TTL_MS = 1_500L
        const val DRAG_SELECTIONS_MAX = 4_096
        /** 结尾候选总长离选区末端不超过这么远时多探一个字核实，防片段窗口冒充全文。 */
        const val BOUNDARY_VERIFY_WINDOW = 8_192
        const val BOUNDARY_CHUNK_START = 8_192
        const val BOUNDARY_CHUNK_MAX = 4_194_304
        /** 编辑面板上下键补读逻辑行时单侧最多探这么多字；再长就按读不到整行处理，不猜。 */
        const val VERTICAL_PROBE_MAX = 1_048_576
    }
    private var connection: InputConnection? = null
    private var anchor: Int? = null
    private var active: Int? = null
    private var reportedStart: Int? = null
    private var reportedEnd: Int? = null
    // 活动端在锚点左边时交给宿主的行首/行尾/上下：宿主多半不收反向选区，Shift 会动错一端。
    // 改为先折叠到活动端、发不带 Shift 的键，等宿主报来新光标位置后再接回锚点。
    private var pendingAnchor: Int? = null
    private var pendingFrom: Int = 0
    private var pendingAt: Long = 0
    // 拖动移光标（[moveWithFeedback]）时读一次输入框文字，之后每格按这份文字算位置、只发 setSelection。
    // 原来每格都向宿主要一次全文（阻塞等宿主主线程），B 站放视频时一次约 130 ms，滑几格就落后半秒（用户 10-31）。
    // 拖动中文字不变；宿主报来的选区不是自己设的（打了字、宿主自己改了）、换了输入框、做了别的编辑操作或停顿过久就丢掉重读。
    private var dragging = false
    private var dragText: ExtractedText? = null
    private var dragTextAt = 0L
    private val dragSelections = HashSet<Long>()

    fun observeSelection(ic: InputConnection, start: Int, end: Int) {
        bind(ic)
        reportedStart = start.takeIf { it >= 0 }
        reportedEnd = end.takeIf { it >= 0 }
        if (dragText != null && selectionKey(minOf(start, end), maxOf(start, end)) !in dragSelections) dropDragText()
        val anchorBack = pendingAnchor ?: return
        if (System.currentTimeMillis() - pendingAt > PENDING_TIMEOUT_MS) { pendingAnchor = null; return }
        // 折叠本身的回报（还在原处）不算；宿主移动后的折叠光标才是新的活动端。
        if (start != end || start < 0 || start == pendingFrom) return
        pendingAnchor = null
        if (runCatching { ic.setSelection(minOf(start, anchorBack), maxOf(start, anchorBack)) }.getOrDefault(false)) {
            anchor = anchorBack; active = start
            reportedStart = minOf(start, anchorBack); reportedEnd = maxOf(start, anchorBack)
        }
    }

    fun beginSelection(ic: InputConnection) {
        bind(ic)
        resetSelection()
        snapshot(ic)?.let { syncSelection(it) }
    }

    /**
     * 编辑面板统计/朗读/撤销对比用的文字快照。[selectionStart]/[selectionEnd] 是相对
     * [text] 的本地偏移（第二十九版修正：旧实现存 startOffset 加过的绝对偏移，partial
     * 窗口时对窗口文本取子串全错位）；[windowStartOffset] 是 [text] 首字的绝对偏移，
     * 读不到为 -1。[headComplete]/[tailComplete] 表示是否读到文首/文末，[complete]
     * 为 false 时只是全文的一段，总长只能按至少多少字降级。
     */
    internal data class TextSnapshot(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val complete: Boolean,
        val headComplete: Boolean = complete,
        val tailComplete: Boolean = complete,
        val windowStartOffset: Int = -1,
    ) {
        /** 选区小端的绝对偏移；窗口起点读不到时退回本地偏移，只供撤销前后对比用。 */
        val absoluteSelectionStart: Int
            get() = if (windowStartOffset >= 0) {
                windowStartOffset + minOf(selectionStart, selectionEnd)
            } else {
                minOf(selectionStart, selectionEnd)
            }

        /** 选区大端的绝对偏移；口径同 [absoluteSelectionStart]。 */
        val absoluteSelectionEnd: Int
            get() = if (windowStartOffset >= 0) {
                windowStartOffset + maxOf(selectionStart, selectionEnd)
            } else {
                maxOf(selectionStart, selectionEnd)
            }
    }

    fun textSnapshot(ic: InputConnection): TextSnapshot? {
        bind(ic)
        val extracted = freshSnapshot(ic) ?: return null
        val text = extracted.text?.toString() ?: return null
        val window = extractedTextWindow(
            text = text,
            startOffset = extracted.startOffset,
            selectionStart = extracted.selectionStart,
            selectionEnd = extracted.selectionEnd,
            partialStartOffset = extracted.partialStartOffset,
            partialEndOffset = extracted.partialEndOffset,
        ) ?: return null
        return TextSnapshot(
            text = window.text,
            selectionStart = window.selectionStart,
            selectionEnd = window.selectionEnd,
            complete = window.complete,
            headComplete = window.headComplete,
            tailComplete = window.tailComplete,
            windowStartOffset = window.windowStartOffset,
        )
    }

    /** 宿主最近回报的选区（小、大顺序）；没回报过为 null。上下移动前后对比选区有没有动靠它兜底。 */
    fun reportedSelection(): Pair<Int, Int>? {
        val start = reportedStart ?: return null
        val end = reportedEnd ?: return null
        return minOf(start, end) to maxOf(start, end)
    }

    /** 选择模式的锚点与活动端；不在选择模式或还没记下时为 null。 */
    fun selectionAnchorActive(): Pair<Int?, Int?> = anchor to active

    /**
     * 编辑面板「开头/结尾」：跳整个编辑框的首尾（不是段首段尾）。
     *
     * 不设全文完整性门槛（第二十八版）：开头目标恒为 0，直接 setSelection；结尾先算总长——
     * ExtractedText 尾部完整（partialEndOffset < 0）时总长 = startOffset + text.length，
     * 否则用 getTextAfterCursor 分块探到文末。setSelection 后同步复探，确认没到边界
     * （或探不到）才发 Ctrl+Home/End 兜底（选择模式带 Shift），很多宿主不理 Ctrl+MOVE_HOME/END，
     * 所以它只能是兜底、不能是主路。返回值把每一步的结果都带回去，播报按意图和复探结果选文案，
     * 不再只看当前位置、更不静默。诊断日志只记动作和偏移量，不记文字内容。
     */
    fun moveToDocumentBoundary(
        ic: InputConnection,
        toEnd: Boolean,
        selecting: Boolean = false,
        keyFallback: Boolean = true,
    ): DocumentBoundaryResult {
        bind(ic)
        if (!selecting) resetSelection()
        val extracted = snapshot(ic)
        if (selecting && extracted != null) syncSelection(extracted)
        val fromStart = extracted?.let { it.startOffset + minOf(it.selectionStart, it.selectionEnd) }
            ?: reportedSelection()?.first
        val fromEnd = extracted?.let { it.startOffset + maxOf(it.selectionStart, it.selectionEnd) }
            ?: reportedSelection()?.second
        val anchorKnown = if (selecting) anchor else null
        val target = when {
            !toEnd -> 0
            extracted != null -> documentBoundaryTarget(
                toEnd = true,
                startOffset = extracted.startOffset,
                textLength = extracted.text.length,
                partialEndOffset = extracted.partialEndOffset,
            )?.let { candidate ->
                // 片段窗口（光标周围几千字）也会报尾部完整，候选总长离选区末端不远时
                // 多探一个字核实：后面还有字就改走分块探文末，免得停在窗口边缘。
                val base = fromEnd
                if (base == null || candidate - base > BOUNDARY_VERIFY_WINDOW) candidate
                else {
                    val probe = runCatching {
                        ic.getTextAfterCursor(candidate - base + 1, 0)
                    }.getOrNull()
                    when {
                        probe == null -> candidate
                        probe.length > candidate - base -> probeDocumentEnd(ic, base)
                        else -> base + probe.length
                    }
                }
            } ?: fromEnd?.let { probeDocumentEnd(ic, it) }
            else -> fromEnd?.let { probeDocumentEnd(ic, it) }
        }
        // 选择模式锚点未知时不能 setSelection（会把选区折叠掉），只走 Shift+Ctrl+Home/End 兜底。
        val setAccepted = if (target != null && (!selecting || anchorKnown != null)) {
            setSelection(ic, target, selecting)
        } else null
        val verified = probeAtDocumentBoundary(ic, toEnd, selecting)
        var fallbackSent = false
        if (verified != true && keyFallback) {
            fallbackSent = sendDocumentBoundaryKey(ic, toEnd, selecting)
            if (selecting && target != null) active = target
        }
        FileLogger.diagnostic(
            "EditPanel",
            "docBoundary toEnd=$toEnd selecting=$selecting from=$fromStart/$fromEnd " +
                "anchor=$anchorKnown target=$target setAccepted=$setAccepted " +
                "verified=$verified fallback=$fallbackSent",
        )
        return DocumentBoundaryResult(
            toEnd = toEnd,
            selecting = selecting,
            target = target,
            setSelectionAccepted = setAccepted,
            fallbackSent = fallbackSent,
            verifiedAtBoundary = verified,
        )
    }

    /** 分块探文末：请求量翻倍，直到返回比请求短（探到文末）或超过上限（总长未知，返回 null 走兜底键）。 */
    private fun probeDocumentEnd(ic: InputConnection, selectionEnd: Int): Int? {
        var requested = BOUNDARY_CHUNK_START
        while (requested <= BOUNDARY_CHUNK_MAX) {
            val after = runCatching { ic.getTextAfterCursor(requested, 0) }.getOrNull() ?: return null
            documentEndFromChunk(selectionEnd, requested, after.length)?.let { return it }
            requested *= 2
        }
        return null
    }

    /**
     * 现在是不是已经在文档开头/结尾：true 已到，false 确认没到，null 探不到。
     * 选择模式认活动端：选区一端贴着边界但那是锚点时不算到（活动端还停在中间）。
     */
    fun probeAtDocumentBoundary(ic: InputConnection, toEnd: Boolean, selecting: Boolean): Boolean? {
        bind(ic)
        val adjacent = runCatching {
            if (toEnd) ic.getTextAfterCursor(1, 0) else ic.getTextBeforeCursor(1, 0)
        }.getOrNull()
        // 边界外侧还有字：活动端不可能在边界上，任何模式都确认没到。
        if (adjacent != null && adjacent.isNotEmpty()) return false
        if (adjacent != null && adjacent.isEmpty() && !selecting) return true
        val extracted = freshSnapshot(ic) ?: return null
        val min = extracted.startOffset + minOf(extracted.selectionStart, extracted.selectionEnd)
        val max = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
        val activeAbs = when {
            selecting -> when (anchor) {
                min -> max
                max -> min
                else -> null
            }
            min == max -> min
            else -> null
        } ?: return null
        if (!toEnd) return activeAbs == 0
        val windowEnd = extracted.startOffset + extracted.text.length
        return when {
            activeAbs < windowEnd -> false
            // 活动端就是选区末端时，外侧为空即文末（外侧非空已在上面确认没到）。
            activeAbs == max && adjacent != null -> adjacent.isEmpty()
            // 外侧探不到时只信从文首给起的完整尾部；片段窗口的末尾冒充文末不算，探不到。
            extracted.partialEndOffset < 0 && extracted.startOffset == 0 -> activeAbs == windowEnd
            else -> null
        }
    }

    /**
     * Ctrl+Home/End 兜底：meta 带全 CTRL_ON 与 CTRL_LEFT_ON（选择模式再带 Shift 两位），
     * 并真发 Ctrl/Shift 的按下抬起——有的宿主只认修饰键本身的状态；时间戳用真实 uptime，
     * 0 时间戳的事件有的宿主直接丢。
     */
    private fun sendDocumentBoundaryKey(ic: InputConnection, toEnd: Boolean, selecting: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        val key = if (toEnd) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME
        val ctrlMeta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val meta = ctrlMeta or if (selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        var accepted = false
        accepted = ic.sendKeyEvent(
            KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT, 0, ctrlMeta),
        ) || accepted
        if (selecting) {
            accepted = ic.sendKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta),
            ) || accepted
        }
        accepted = ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, meta)) || accepted
        accepted = ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0, meta)) || accepted
        if (selecting) {
            accepted = ic.sendKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, ctrlMeta),
            ) || accepted
        }
        accepted = ic.sendKeyEvent(
            KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT, 0, 0),
        ) || accepted
        return accepted
    }

    /** 取消选择：光标收拢到选区末端（较大的那一端），不保留活动端。读不到选区返回 false，调用方退回 [endSelection]。 */
    fun collapseToSelectionEnd(ic: InputConnection): Boolean {
        bind(ic)
        val extracted = snapshot(ic) ?: return false
        val end = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
        val collapsed = runCatching { ic.setSelection(end, end) }.getOrDefault(false)
        if (collapsed) {
            reportedStart = end
            reportedEnd = end
            resetSelection()
        }
        return collapsed
    }

    fun resetSelection() { anchor = null; active = null; pendingAnchor = null }

    /** 取消选择保留活动端的位置，反向选择不能误折叠到较大的端点。 */
    fun endSelection(ic: InputConnection) {
        bind(ic)
        val extracted = snapshot(ic)
        extracted?.let { syncSelection(it) }
        val collapsed = active?.let { runCatching { ic.setSelection(it, it) }.getOrDefault(false) } == true
        if (!collapsed) {
            // WebView 等宿主可能没有 ExtractedText 或拒绝 setSelection。
            // 只有确认仍有选区时才交给宿主折叠，避免普通光标被多移动一格。
            val hasSelection = (extracted != null && extracted.selectionStart != extracted.selectionEnd) ||
                runCatching { !ic.getSelectedText(0).isNullOrEmpty() }.getOrDefault(false)
            if (hasSelection) {
                val key = if (active != null && anchor != null && active!! < anchor!!)
                    KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                runCatching { sendDirection(ic, key) }
            }
        }
        resetSelection()
    }

    // Some web editors omit ExtractedText but expose absolute selection updates and
    // surrounding text. Use those instead of sending DPAD focus-navigation events.
    private fun surroundingSnapshot(ic: InputConnection): ExtractedText? {
        ic.readSurroundingWindow(4096, 4096, 0)?.takeIf {
            it.startOffset >= 0 && it.selectionStart in 0..it.text.length && it.selectionEnd in 0..it.text.length
        }?.let { return it }
        val start = reportedStart ?: return null
        val end = reportedEnd ?: return null
        return runCatching {
            val before = ic.getTextBeforeCursor(4096, 0) ?: return null
            val after = ic.getTextAfterCursor(4096, 0) ?: return null
            val selected = if (start == end) "" else ic.getSelectedText(0)?.toString() ?: return null
            if (selected.length != abs(end - start) || before.length > minOf(start, end)) return null
            ExtractedText().apply {
                text = before.toString() + selected + after
                startOffset = minOf(start, end) - before.length
                selectionStart = start - startOffset
                selectionEnd = end - startOffset
            }
        }.getOrNull()
    }
    private fun snapshot(ic: InputConnection): ExtractedText? {
        if (dragging) return dragSnapshot(ic)
        dropDragText()
        return freshSnapshot(ic)
    }

    private fun freshSnapshot(ic: InputConnection): ExtractedText? =
        runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()?.takeIf {
            val length = it.text?.length ?: return@takeIf false
            it.startOffset >= 0 && it.selectionStart in 0..length && it.selectionEnd in 0..length
        } ?: surroundingSnapshot(ic)

    private fun dragSnapshot(ic: InputConnection): ExtractedText? {
        val now = clock()
        dragText?.takeIf { now - dragTextAt <= DRAG_TEXT_TTL_MS }?.let { dragTextAt = now; return it }
        dropDragText()
        val fresh = freshSnapshot(ic) ?: return null
        val copy = ExtractedText().apply {
            text = fresh.text.toString()
            startOffset = fresh.startOffset
            selectionStart = fresh.selectionStart
            selectionEnd = fresh.selectionEnd
        }
        dragText = copy
        dragTextAt = now
        val start = copy.startOffset + minOf(copy.selectionStart, copy.selectionEnd)
        val end = copy.startOffset + maxOf(copy.selectionStart, copy.selectionEnd)
        dragSelections += selectionKey(start, end)
        return copy
    }

    /** 自己刚设的选区记进缓存；超出缓存的文字范围就丢掉，下一格重读。 */
    private fun recordDragSelection(start: Int, end: Int) {
        val cached = dragText ?: return
        val length = cached.text?.length ?: return dropDragText()
        val localStart = start - cached.startOffset
        val localEnd = end - cached.startOffset
        if (localStart !in 0..length || localEnd !in 0..length || dragSelections.size >= DRAG_SELECTIONS_MAX) return dropDragText()
        cached.selectionStart = localStart
        cached.selectionEnd = localEnd
        dragSelections += selectionKey(start, end)
    }

    private fun dropDragText() {
        dragText = null
        dragSelections.clear()
    }

    private fun selectionKey(start: Int, end: Int): Long = (start.toLong() shl 32) or (end.toLong() and 0xffffffffL)

    private fun syncSelection(extracted: ExtractedText) {
        val start = extracted.startOffset + extracted.selectionStart
        val end = extracted.startOffset + extracted.selectionEnd
        // InputConnection 可将反向选区规范为 min/max，selectionEnd 不一定是活动端。
        active = when (anchor) {
            start -> end
            end -> start
            else -> { anchor = start; end }
        }
    }

    private fun setSelection(ic: InputConnection, target: Int, selecting: Boolean): Boolean {
        val start = if (selecting) anchor ?: target else target
        // 一律按小、大顺序设置：WebView 等宿主收到 start > end 会原样返回成功却不改选区，
        // 向左、向上、段首扩选因此失效。活动端由 anchor/active 记录，不依赖宿主保存方向。
        if (!runCatching { ic.setSelection(minOf(start, target), maxOf(start, target)) }.getOrDefault(false)) return false
        reportedStart = minOf(start, target)
        reportedEnd = maxOf(start, target)
        if (selecting) { anchor = start; active = target }
        recordDragSelection(minOf(start, target), maxOf(start, target))
        return true
    }

    private fun bind(ic: InputConnection) {
        if (connection !== ic) {
            connection = ic
            resetSelection()
            dropDragText()
            reportedStart = null
            reportedEnd = null
        }
    }

    /** 每一个成功的字符步长独立通知，边界和失败不产生额外触觉。 */
    fun moveWithFeedback(ic: InputConnection, steps: Int, selecting: Boolean = false, onStep: () -> Unit) {
        bind(ic)
        dragging = true
        try {
            repeat(abs(steps)) {
                if (!move(ic, steps.compareTo(0), selecting)) return
                onStep()
            }
        } finally {
            dragging = false
        }
    }

    fun move(ic: InputConnection, steps: Int, selecting: Boolean = false, allowKeyEventFallback: Boolean = true): Boolean {
        if (steps == 0) return false
        bind(ic)
        if (!selecting) resetSelection()
        val extracted = snapshot(ic)
        val text = extracted?.text
        if (text != null && extracted.selectionStart in 0..text.length && extracted.selectionEnd in 0..text.length) {
            val start = extracted.selectionStart
            val end = extracted.selectionEnd
            if (selecting) syncSelection(extracted)
            val collapsed = !selecting && start != end
            val from = if (collapsed) {
                if (steps < 0) minOf(start, end) else maxOf(start, end)
            } else if (selecting) active!! - extracted.startOffset else end
            val remaining = if (collapsed) steps - steps.compareTo(0) else steps
            val next = offsetByCharacters(text, from, remaining)
            val moved = Character.codePointCount(text, minOf(from, next), maxOf(from, next))
            // 片段边缘不一定是文档边缘：查询光标周围文本后计算绝对位置，
            // 在真实文首/文末截停，不能继续发 DPAD 让宿主把焦点移出输入框。
            // 片段外的字读不到（宿主给 null）时按读得到的走到头，不再退回方向键。
            val target = if (moved == abs(remaining)) extracted.startOffset + next
                else (extendedHorizontalTarget(ic, extracted, from, remaining) ?: (extracted.startOffset + next))
                    .also { dropDragText() }
            if (setSelection(ic, target, selecting))
                return target != extracted.startOffset + from || collapsed
            // 读得到文字、已经到头：宿主不收原地 setSelection 也停在这里，不交给方向键。有的应用读光标后面的字
            // 又给 null，方向键会把焦点移出输入框，键盘跟着收起（#403，小米笔记滑到句末）。
            if (!collapsed && target == extracted.startOffset + from) return false
        }
        // 下面交给宿主按方向键移动，缓存的文字和选区都不再可信；这一步也不用缓存。
        dropDragText()
        if (!allowKeyEventFallback) return false
        val wasDragging = dragging
        dragging = false
        try { return moveByKeys(ic, steps, selecting) } finally { dragging = wasDragging }
    }

    private fun moveByKeys(ic: InputConnection, steps: Int, selecting: Boolean): Boolean {
        val key = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        var moved = false
        repeat(abs(steps)) {
            val current = snapshot(ic)
            val hasSelection = current?.let { it.selectionStart != it.selectionEnd }
                ?: runCatching { !ic.getSelectedText(0).isNullOrEmpty() }.getOrDefault(false)
            // 有选区、不扩选时方向键只是折叠选区，宿主不会把焦点移走；其余情况到头了就停（#403）。
            if ((selecting || !hasSelection) && sideHasText(ic, steps < 0) { current } == false) return moved
            moved = sendDirection(ic, key, selecting) || moved
        }
        return moved
    }

    /**
     * 光标这一侧还有没有字：true 有，false 确定没有（到头了），null 读不出。
     * 键盘自己发方向键移光标之前都先问这一处：文首再发左、文末再发右，宿主会把焦点移到别的控件，键盘跟着收起
     * （#403 小米笔记滑到句末；1.15.107 只堵了「读得到文字、原地设光标被拒」一种，宿主不收设光标、目标又不在原地时
     * 照样退回方向键，1.16.11/1.16.12 用户又报）。先问宿主光标旁边那一个字；宿主给 null 时看读得到的文字，
     * 光标已在文字末尾（文首）就算到头。两样都读不出才是 null，由调用方决定（这时只能交给宿主）。
     */
    private fun sideHasText(ic: InputConnection, backwards: Boolean, extracted: () -> ExtractedText?): Boolean? {
        runCatching { if (backwards) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0) }
            .getOrNull()?.let { return it.isNotEmpty() }
        val current = extracted() ?: return null
        val text = current.text ?: return null
        return if (backwards) current.startOffset + minOf(current.selectionStart, current.selectionEnd) > 0
            else maxOf(current.selectionStart, current.selectionEnd) < text.length
    }

    /**
     * 实体方向键先在文字里自己移光标。宿主读不出文字或不收 setSelection 时（部分输入框，外接键盘用户 11-01：
     * 方向键按了没反应，微信输入法能用），把方向键交给宿主自己处理，和别的输入法一样；
     * 读得到光标那一侧已经没有字（文首按左/上、文末按右/下）时不交，免得焦点跳出输入框。
     */
    fun movePhysical(ic: InputConnection, keyCode: Int, selecting: Boolean = false,
        byWord: Boolean = false, toBoundary: Boolean = false, lines: VisualLines? = null, multiLine: Boolean = false): Boolean {
        val backwards = keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP
        val horizontal = keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        val direction = if (backwards) -1 else 1
        // 应用的多行输入框：上下键按屏幕上的视觉行走，只有宿主知道怎么折行，交给宿主（同编辑面板的 [moveLine]）。
        // 自己按 \n 算段落，一整段没换行的长文字里上键直接到 0、下键直接到末尾（#1058）。文首按上、文末按下不发，不让焦点跳走。
        if (!byWord && !toBoundary && !horizontal && lines == null && multiLine)
            return sendHostMove(ic, keyCode, selecting, guardEdge = true)
        if (!byWord && !toBoundary) {
            val moved = if (horizontal) move(ic, direction, selecting, allowKeyEventFallback = false)
                else moveVertical(ic, direction, selecting, lines)
            // 键盘自己的输入框收不到方向键，交过去只会丢掉。
            return moved || (lines == null && hostArrow(ic, keyCode, backwards, selecting))
        }
        bind(ic)
        if (!selecting) resetSelection()
        val extracted = snapshot(ic) ?: return false
        if (selecting) syncSelection(extracted)
        val position = if (selecting) active!! - extracted.startOffset else extracted.selectionEnd
        val target = if (horizontal && byWord && !toBoundary) {
            val words = java.text.BreakIterator.getWordInstance().apply { setText(extracted.text.toString()) }
            var next = if (backwards) words.preceding(position) else words.following(position)
            while (next != java.text.BreakIterator.DONE && next > 0 && next < extracted.text.length &&
                (if (backwards) extracted.text[next] else extracted.text[next - 1]).isWhitespace()) {
                next = if (backwards) words.preceding(next) else words.following(next)
            }
            if (next == java.text.BreakIterator.DONE) { if (backwards) 0 else extracted.text.length } else next
        } else paragraphBoundary(extracted.text, position, !backwards)
        return setSelection(ic, extracted.startOffset + target, selecting) && target != position
    }

    /** 自己没移动时交给宿主；光标这一侧确定没有字时不交（自己没动是因为到头了）。 */
    private fun hostArrow(ic: InputConnection, keyCode: Int, backwards: Boolean, selecting: Boolean): Boolean {
        if (sideHasText(ic, backwards) { snapshot(ic) } == false) return false
        dropDragText()
        return sendKeyPair(ic, keyCode, selecting)
    }

    private fun extendedHorizontalTarget(ic: InputConnection, extracted: ExtractedText, from: Int, steps: Int): Int? {
        // 每码点最多两个 UTF-16 单元；周围文本从选区外端开始，需接上选区内部到活动端的片段。
        val requested = (abs(steps.toLong()) * 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val surrounding = runCatching {
            if (steps < 0) ic.getTextBeforeCursor(requested, 0) else ic.getTextAfterCursor(requested, 0)
        }.getOrNull() ?: return null
        return if (steps < 0) {
            val endpoint = minOf(extracted.selectionStart, extracted.selectionEnd)
            val span = surrounding.toString() + extracted.text.subSequence(endpoint, from)
            extracted.startOffset + endpoint - surrounding.length + offsetByCharacters(span, span.length, steps)
        } else {
            val endpoint = maxOf(extracted.selectionStart, extracted.selectionEnd)
            val span = extracted.text.subSequence(from, endpoint).toString() + surrounding
            extracted.startOffset + from + offsetByCharacters(span, 0, steps)
        }
    }

    fun moveToParagraphBoundary(ic: InputConnection, toEnd: Boolean, selecting: Boolean = false) {
        bind(ic)
        if (!selecting) resetSelection()
        val extracted = snapshot(ic)
        var documentShortcut = false
        if (extracted != null) {
            if (selecting) syncSelection(extracted)
            val position = if (selecting) active!! - extracted.startOffset else extracted.selectionEnd
            val target = paragraphBoundary(extracted.text, position, toEnd)
            val knownBoundary = if (toEnd) target < extracted.text.length else target > 0 || extracted.startOffset == 0
            val paragraph = if (knownBoundary) TextBoundary(extracted.startOffset + target)
                else extendedParagraphBoundary(ic, extracted, toEnd)
            // 在段内仍按实际换行定位。已经在这一端时再点才跳全文，不设双击时限，也不靠按住连发。
            val wholeText = paragraph?.offset == extracted.startOffset + position &&
                (selecting || extracted.selectionStart == extracted.selectionEnd)
            val boundary = when {
                !wholeText -> paragraph
                !toEnd -> TextBoundary(0)
                else -> extendedParagraphBoundary(ic, extracted, true, wholeText = true)
            }
            if (boundary != null && setSelection(ic, boundary.offset, selecting)) {
                // 有的宿主只返回固定长度的窗口，即使请求更多也会提前截断。只有找不到换行时需要核实。
                if (!boundary.verifyTail) return
                val next = runCatching { ic.getTextAfterCursor(1, 0) }.getOrNull()?.firstOrNull() ?: return
                if (!wholeText && isParagraphSeparator(next)) return
                documentShortcut = true
            } else documentShortcut = wholeText
        }
        // 读不到任何文字时只发普通 Home/End。明确跳全文或确认尾部被截断时才用 Ctrl。
        sendDirection(ic, if (toEnd) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME, selecting,
            if (documentShortcut) KeyEvent.META_CTRL_ON else 0)
    }

    private data class TextBoundary(val offset: Int, val verifyTail: Boolean = false)

    private fun extendedParagraphBoundary(ic: InputConnection, extracted: ExtractedText, toEnd: Boolean,
        wholeText: Boolean = false): TextBoundary? {
        val endpoint = extracted.startOffset + if (toEnd) maxOf(extracted.selectionStart, extracted.selectionEnd)
            else minOf(extracted.selectionStart, extracted.selectionEnd)
        var requested = if (wholeText) 4096 else 256
        // 逐步查询，避免把 ExtractedText 的片段末尾或软换行当成段落末尾。
        while (requested <= 1_048_576) {
            val surrounding = runCatching {
                if (toEnd) ic.getTextAfterCursor(requested, 0) else ic.getTextBeforeCursor(requested, 0)
            }.getOrNull() ?: return null
            val index = if (wholeText) -1 else if (toEnd) surrounding.indexOfFirst(::isParagraphSeparator)
                else surrounding.indexOfLast(::isParagraphSeparator)
            if (index >= 0) return TextBoundary(if (toEnd) endpoint + index else endpoint - surrounding.length + index + 1)
            if (surrounding.length < requested) return if (toEnd)
                TextBoundary(maxOf(endpoint + surrounding.length, extracted.startOffset + extracted.text.length), verifyTail = true)
                else TextBoundary(0)
            requested *= 2
        }
        return null
    }

    /** 只修改当前编辑器选区；不能发送 DPAD_UP/DOWN，宿主可能将它解释为焦点导航。 */
    fun moveVertical(ic: InputConnection, rows: Int, selecting: Boolean = false, lines: VisualLines? = null): Boolean {
        if (rows == 0) return false
        bind(ic)
        if (!selecting) resetSelection()
        var moved = false
        repeat(abs(rows).coerceAtMost(1000)) {
            val extracted = snapshot(ic) ?: return moved
            if (selecting) syncSelection(extracted)
            val position = if (selecting) active!! - extracted.startOffset else extracted.selectionEnd
            val absolute = extracted.startOffset + position
            val target = lines?.verticalTarget(absolute, rows.compareTo(0))
                ?: (extracted.startOffset + verticalTextTarget(extracted.text, position, rows.compareTo(0)))
            if (target == absolute) return moved
            if (!setSelection(ic, target, selecting)) return moved
            moved = true
        }
        return moved
    }
    /**
     * 空格上下滑等手势的上下移动：外部多行框仍按宿主排版的视觉行走，单行框只在文本内移动。
     * 编辑面板上下键不走这里，见 [moveEditPanelVertical]（第三十二版改同步逻辑行）。
     * 文首按上、文末按下不发送，避免焦点跳出输入框。
     */
    fun moveLine(ic: InputConnection, direction: Int, selecting: Boolean = false, multiLine: Boolean = false,
        lines: VisualLines? = null): Boolean {
        if (direction == 0) return false
        if (lines != null || !multiLine) return moveVertical(ic, direction, selecting, lines)
        val key = if (direction < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        return sendHostMove(ic, key, selecting, guardEdge = true)
    }

    /** 编辑面板上下键读到的文字窗口；[tailComplete] 表示窗口末尾确认就是文末。 */
    private data class VerticalTextWindow(
        val text: String,
        val startOffset: Int,
        val tailComplete: Boolean,
    )

    /**
     * 编辑面板上下键（第三十二版）：外部框放弃 DPAD 复探补偿，同步按逻辑行（实际换行分行）
     * 算目标列并 setSelection，选择模式带锚点（活动端在锚点左边也一样，选区按小、大顺序设）；
     * 内部框（[lines] 非 null）按它自己的视觉行。非选择模式已有选区时先折叠到方向对应一端，
     * 与左右键一致，不直接跨行。文首按上、文末按下原地不动、不发 DPAD，结果带落点整行文本
     * 供播报（空行是空串，读不到整行是 null）。
     *
     * 只有读不到文字（或读到的片段不够算逻辑行、补探也补不齐）或 setSelection 被拒时，
     * 才发一次 DPAD 后备（真实时间戳，选择模式带 Shift）；内部框不发 DPAD（会被系统丢掉），
     * 直接报失败。片段窗口不够时先用光标前后文分块补读到相邻逻辑行边界，补不齐不猜目标。
     */
    fun moveEditPanelVertical(
        ic: InputConnection,
        direction: Int,
        selecting: Boolean = false,
        lines: VisualLines? = null,
    ): VerticalMoveResult {
        if (direction == 0) {
            val reported = reportedSelection()
            return VerticalMoveResult(reported, reported, false, VerticalRoute.FAILED, false, null, null, null)
        }
        bind(ic)
        if (!selecting) resetSelection()
        val dir = direction.compareTo(0)
        val extracted = snapshot(ic)
            ?: return unreadableVerticalResult(ic, dir, selecting, allowDpadFallback = lines == null)
        val startAbs = extracted.startOffset + minOf(extracted.selectionStart, extracted.selectionEnd)
        val endAbs = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
        val before = startAbs to endAbs
        if (selecting) syncSelection(extracted)
        val anchorAbs = when {
            selecting -> anchor!!
            startAbs != endAbs -> if (dir < 0) startAbs else endAbs
            else -> startAbs
        }
        val activeAbs = if (selecting) active!! else anchorAbs
        val collapseOnly = !selecting && startAbs != endAbs
        val visualTarget = if (collapseOnly) null else lines?.verticalTarget(activeAbs, dir)
        var window = VerticalTextWindow(
            text = extracted.text.toString(),
            startOffset = extracted.startOffset,
            tailComplete = extracted.partialEndOffset < 0 && extracted.startOffset == 0,
        )
        if (!collapseOnly && visualTarget == null && !verticalWindowSufficient(window, activeAbs, dir)) {
            window = expandVerticalWindow(ic, window, dir, startAbs, endAbs, activeAbs)
                ?: return verticalFallbackResult(
                    ic, dir, selecting, before,
                    allowDpadFallback = lines == null, lineText = null,
                    atDocumentStart = false, atDocumentEnd = false,
                )
        }
        val target = when {
            collapseOnly -> activeAbs
            visualTarget != null -> visualTarget
            else -> window.startOffset +
                verticalTextTarget(window.text, activeAbs - window.startOffset, dir)
        }
        val route = if (visualTarget != null || (collapseOnly && lines != null)) {
            VerticalRoute.VISUAL
        } else {
            VerticalRoute.LOGICAL
        }
        if (target == activeAbs && !collapseOnly) {
            val atStart = target == 0
            val atEnd = probeDocumentEnd(ic, window, target, endAbs)
            val edge = (dir < 0 && atStart) || (dir > 0 && atEnd == true)
            return VerticalMoveResult(
                before, before, changed = false,
                route = if (edge) VerticalRoute.EDGE else VerticalRoute.FAILED,
                accepted = false,
                lineText = landingLineText(ic, window, target, selecting, anchorAbs, endAbs),
                atDocumentStart = atStart, atDocumentEnd = atEnd,
            )
        }
        if (!setSelection(ic, target, selecting)) {
            val atStart = target == 0
            val atEnd = probeDocumentEnd(ic, window, target, endAbs)
            // 折叠选区的目标正好在文首/文末时不发 DPAD，免得焦点跳出输入框。
            if (collapseOnly && ((dir < 0 && atStart) || (dir > 0 && atEnd == true))) {
                return VerticalMoveResult(
                    before, before, changed = false, route = VerticalRoute.EDGE, accepted = false,
                    lineText = landingLineText(ic, window, target, selecting, anchorAbs, endAbs),
                    atDocumentStart = atStart, atDocumentEnd = atEnd,
                )
            }
            return verticalFallbackResult(
                ic, dir, selecting, before,
                allowDpadFallback = lines == null, lineText = null,
                atDocumentStart = atStart, atDocumentEnd = atEnd,
            )
        }
        val after = if (selecting) {
            minOf(anchorAbs, target) to maxOf(anchorAbs, target)
        } else {
            target to target
        }
        return VerticalMoveResult(
            before, after, changed = before != after, route = route, accepted = true,
            lineText = landingLineText(ic, window, target, selecting, anchorAbs, after.second),
            atDocumentStart = target == 0,
            atDocumentEnd = probeDocumentEnd(ic, window, target, after.second),
        )
    }

    /**
     * 当前落点整行（长按松手时 DPAD 后备/终端路线补念整行用）：读不到返回 null，
     * 整行边界确认不了时 lineText 为 null，调用方按上一行/下一行念，不静默。
     */
    fun currentVerticalLine(
        ic: InputConnection,
        direction: Int,
        selecting: Boolean = false,
    ): VerticalLineSnapshot? {
        bind(ic)
        val extracted = snapshot(ic) ?: return null
        val startAbs = extracted.startOffset + minOf(extracted.selectionStart, extracted.selectionEnd)
        val endAbs = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
        if (selecting) syncSelection(extracted)
        val anchorAbs = if (selecting) anchor!! else if (direction < 0) startAbs else endAbs
        val activeAbs = if (selecting) active!! else anchorAbs
        val window = VerticalTextWindow(
            text = extracted.text.toString(),
            startOffset = extracted.startOffset,
            tailComplete = extracted.partialEndOffset < 0 && extracted.startOffset == 0,
        )
        return VerticalLineSnapshot(
            lineText = landingLineText(ic, window, activeAbs, selecting, anchorAbs, endAbs),
            atDocumentStart = activeAbs == 0,
            atDocumentEnd = probeDocumentEnd(ic, window, activeAbs, endAbs),
        )
    }

    /** 窗口里的文字够不够算这一步逻辑行：当前行与相邻行的边界都要确认，不能把片段边缘当行首行尾。 */
    private fun verticalWindowSufficient(window: VerticalTextWindow, activeAbs: Int, direction: Int): Boolean {
        val local = activeAbs - window.startOffset
        if (local !in 0..window.text.length) return false
        return if (direction < 0) {
            val currentStart = paragraphBoundary(window.text, local, false)
            if (currentStart == 0) {
                window.startOffset == 0
            } else {
                var previousEnd = currentStart - 1
                if (previousEnd > 0 && window.text[previousEnd] == '\n' &&
                    window.text[previousEnd - 1] == '\r'
                ) previousEnd--
                val previousStart = paragraphBoundary(window.text, previousEnd, false)
                previousStart > 0 || window.startOffset == 0
            }
        } else {
            val currentEnd = paragraphBoundary(window.text, local, true)
            if (currentEnd == window.text.length) {
                window.tailComplete
            } else {
                var nextStart = currentEnd + 1
                if (window.text[currentEnd] == '\r' && nextStart < window.text.length &&
                    window.text[nextStart] == '\n'
                ) nextStart++
                val nextEnd = paragraphBoundary(window.text, nextStart, true)
                nextEnd < window.text.length || window.tailComplete
            }
        }
    }

    /**
     * 片段窗口不够算逻辑行时，用光标前后文分块补读：向上补到当前行之前两个换行（或文首），
     * 向下补到当前行之后两个换行（或文末），另一侧补到一个换行确认当前行边界。
     * 补不齐（宿主截断、选中文字读不到、行太长）返回 null，调用方走一次 DPAD 后备，不猜目标。
     */
    private fun expandVerticalWindow(
        ic: InputConnection,
        window: VerticalTextWindow,
        direction: Int,
        selectionStartAbs: Int,
        selectionEndAbs: Int,
        activeAbs: Int,
    ): VerticalTextWindow? {
        val selected = if (selectionStartAbs == selectionEndAbs) {
            ""
        } else {
            runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
                ?.takeIf { it.length == selectionEndAbs - selectionStartAbs }
                ?: return null
        }
        val snapshotBefore = if (selectionStartAbs in window.startOffset..window.startOffset + window.text.length) {
            window.text.substring(0, selectionStartAbs - window.startOffset)
        } else null
        val snapshotAfter = if (selectionEndAbs in window.startOffset..window.startOffset + window.text.length) {
            window.text.substring(selectionEndAbs - window.startOffset)
        } else null
        val beforeProbe = probeBeforeSeparators(ic, if (direction < 0) 2 else 1)
        val before = beforeProbe?.first ?: snapshotBefore ?: return null
        if (before.length > selectionStartAbs) return null
        // 探针说读到了文首、长度却对不上选区绝对位置：宿主把请求静默截短了，不当文首。
        if (beforeProbe?.second == true && before.length != selectionStartAbs &&
            countParagraphSeparators(before) < if (direction < 0) 2 else 1
        ) return null
        val afterProbe = if (direction > 0) probeAfterSeparators(ic, 2) else null
        val afterFromSnapshot = afterProbe == null
        val after = afterProbe?.first ?: snapshotAfter ?: return null
        val expanded = VerticalTextWindow(
            text = before + selected + after,
            startOffset = selectionStartAbs - before.length,
            tailComplete = afterProbe?.second == true || (afterFromSnapshot && window.tailComplete),
        )
        return expanded.takeIf { verticalWindowSufficient(it, activeAbs, direction) }
    }

    /** 分块探选区之前的文字，直到攒够 [minSeparators] 个换行或读到文首；返回文字与是否读到文首。 */
    private fun probeBeforeSeparators(ic: InputConnection, minSeparators: Int): Pair<String, Boolean>? {
        var size = 2_048
        while (true) {
            val text = runCatching { ic.getTextBeforeCursor(size + 1, 0)?.toString() }.getOrNull()
                ?: return null
            val reachedStart = text.length <= size
            if (reachedStart || countParagraphSeparators(text) >= minSeparators ||
                size >= VERTICAL_PROBE_MAX
            ) return text to reachedStart
            size = minOf(size * 4, VERTICAL_PROBE_MAX)
        }
    }

    /** 分块探选区之后的文字，直到攒够 [minSeparators] 个换行或读到文末；返回文字与是否读到文末。 */
    private fun probeAfterSeparators(ic: InputConnection, minSeparators: Int): Pair<String, Boolean>? {
        var size = 2_048
        while (true) {
            val text = runCatching { ic.getTextAfterCursor(size + 1, 0)?.toString() }.getOrNull()
                ?: return null
            val reachedEnd = text.length <= size
            if (reachedEnd || countParagraphSeparators(text) >= minSeparators ||
                size >= VERTICAL_PROBE_MAX
            ) return text to reachedEnd
            size = minOf(size * 4, VERTICAL_PROBE_MAX)
        }
    }

    private fun countParagraphSeparators(text: String): Int {
        var count = 0
        var index = 0
        while (index < text.length) {
            if (isParagraphSeparator(text[index])) {
                count++
                if (text[index] == '\r' && index + 1 < text.length && text[index + 1] == '\n') index++
            }
            index++
        }
        return count
    }

    /** 落点整行文本：窗口内边界确认得了直接取；确认不了再绕选区补探，仍确认不了返回 null 不念半行冒充整行。 */
    private fun landingLineText(
        ic: InputConnection,
        window: VerticalTextWindow,
        targetAbs: Int,
        selecting: Boolean,
        anchorAbs: Int,
        selectionEndAbs: Int,
    ): String? {
        val local = targetAbs - window.startOffset
        if (local in 0..window.text.length) {
            val lineStart = paragraphBoundary(window.text, local, false)
            val lineEnd = paragraphBoundary(window.text, local, true)
            val startKnown = lineStart > 0 || window.startOffset == 0
            val endKnown = lineEnd < window.text.length || window.tailComplete ||
                probeDocumentEnd(ic, window, targetAbs, selectionEndAbs) == true
            if (startKnown && endKnown) return window.text.substring(lineStart, lineEnd)
        }
        return probeWholeLineAroundSelection(ic, selecting, anchorAbs, targetAbs)
    }

    /** 绕当前选区拼活动端所在整行：选区前文 + 选中文字（按活动端方向取舍）+ 选区后文，两端边界都确认才返回。 */
    private fun probeWholeLineAroundSelection(
        ic: InputConnection,
        selecting: Boolean,
        anchorAbs: Int,
        targetAbs: Int,
    ): String? {
        val selectionStart = if (selecting) minOf(anchorAbs, targetAbs) else targetAbs
        val selectionEnd = if (selecting) maxOf(anchorAbs, targetAbs) else targetAbs
        val selected = if (selectionStart == selectionEnd) {
            ""
        } else {
            runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
                ?.takeIf { it.length == selectionEnd - selectionStart }
                ?: return null
        }
        val (beforeSelection, reachedStart) = probeBeforeSeparators(ic, 1) ?: return null
        if (beforeSelection.length > selectionStart) return null
        val beforeActive = beforeSelection +
            if (!selecting || targetAbs >= anchorAbs) selected else ""
        val (afterSelection, reachedEnd) = probeAfterSeparators(ic, 1) ?: return null
        val afterActive = (if (selecting && targetAbs < anchorAbs) selected else "") + afterSelection
        val startKnown = beforeActive.any(::isParagraphSeparator) ||
            (reachedStart && beforeSelection.length == selectionStart)
        val endKnown = afterActive.any(::isParagraphSeparator) || reachedEnd
        if (!startKnown || !endKnown) return null
        val lineStart = paragraphBoundary(beforeActive, beforeActive.length, false)
        val lineEnd = paragraphBoundary(afterActive, 0, true)
        return beforeActive.substring(lineStart) + afterActive.substring(0, lineEnd)
    }

    /** 目标是不是文末：窗口内还有字就不是；正好在窗口末尾且就是选区末端时问宿主后面还有没有字。 */
    private fun probeDocumentEnd(
        ic: InputConnection,
        window: VerticalTextWindow,
        targetAbs: Int,
        selectionEndAbs: Int,
    ): Boolean? {
        val windowEnd = window.startOffset + window.text.length
        if (targetAbs < windowEnd) return false
        if (targetAbs > windowEnd) return null
        if (selectionEndAbs != targetAbs) return false
        val adjacent = runCatching { ic.getTextAfterCursor(1, 0) }.getOrNull()
        if (adjacent != null) return adjacent.isEmpty()
        return if (window.tailComplete) true else null
    }

    /** 读不到任何文字：确认在文首/文末就不发 DPAD；其余发一次 DPAD 后备，播报按上一行/下一行不静默。 */
    private fun unreadableVerticalResult(
        ic: InputConnection,
        direction: Int,
        selecting: Boolean,
        allowDpadFallback: Boolean,
    ): VerticalMoveResult {
        val before = reportedSelection()
        val adjacent = runCatching {
            if (direction < 0) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0)
        }.getOrNull()
        val knownSelection = before != null && before.first != before.second
        // 选择模式选区一端贴边不等于活动端到头：活动端确认在文首/文末才拦，
        // 活动端还在中间时照常发一次 Shift+DPAD 后备扩选/缩选。
        val activeAtEdge = selecting && when {
            direction < 0 -> active == 0
            else -> active != null && before != null && active == before.second &&
                adjacent != null && adjacent.isEmpty()
        }
        if (adjacent != null && adjacent.isEmpty() && (!(selecting && knownSelection) || activeAtEdge)) {
            return VerticalMoveResult(
                before, before, changed = false, route = VerticalRoute.EDGE, accepted = false,
                lineText = null,
                atDocumentStart = direction < 0, atDocumentEnd = direction > 0,
            )
        }
        return verticalFallbackResult(
            ic, direction, selecting, before, allowDpadFallback,
            lineText = null, atDocumentStart = false, atDocumentEnd = false,
        )
    }

    /** 一次 DPAD 后备（真实时间戳见 [sendKeyPair]）；内部框不发，直接失败。落点未知，changed 记 null。 */
    private fun verticalFallbackResult(
        ic: InputConnection,
        direction: Int,
        selecting: Boolean,
        before: Pair<Int, Int>?,
        allowDpadFallback: Boolean,
        lineText: String?,
        atDocumentStart: Boolean?,
        atDocumentEnd: Boolean?,
    ): VerticalMoveResult {
        if (!allowDpadFallback) {
            return VerticalMoveResult(
                before, before, changed = false, route = VerticalRoute.FAILED, accepted = false,
                lineText = lineText,
                atDocumentStart = atDocumentStart, atDocumentEnd = atDocumentEnd,
            )
        }
        val key = if (direction < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        val accepted = sendKeyPair(ic, key, selecting)
        return VerticalMoveResult(
            before, after = null, changed = if (accepted) null else false,
            route = VerticalRoute.DPAD_FALLBACK, accepted = accepted, lineText = null,
            atDocumentStart = atDocumentStart, atDocumentEnd = atDocumentEnd,
        )
    }

    /** 行首/行尾按视觉行，由宿主处理 Home/End；选择时保持锚点。 */
    fun moveToLineBoundary(ic: InputConnection, toEnd: Boolean, selecting: Boolean = false, lines: VisualLines? = null): Boolean {
        if (lines == null) {
            return sendHostMove(ic, if (toEnd) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME, selecting, guardEdge = false)
        }
        bind(ic)
        if (!selecting) resetSelection()
        val extracted = snapshot(ic) ?: return false
        if (selecting) syncSelection(extracted)
        val start = extracted.startOffset + minOf(extracted.selectionStart, extracted.selectionEnd)
        val end = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
        val position = if (selecting) active!! else if (toEnd) end else start
        val target = lines.lineBoundary(position, toEnd)
            ?: (extracted.startOffset + paragraphBoundary(extracted.text, position - extracted.startOffset, toEnd))
        return setSelection(ic, target, selecting)
    }

    private fun sendHostMove(ic: InputConnection, key: Int, selecting: Boolean, guardEdge: Boolean): Boolean {
        bind(ic)
        if (!selecting) resetSelection()
        val backwards = key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_MOVE_HOME
        val extracted = snapshot(ic)
        if (extracted != null) {
            val start = extracted.startOffset + minOf(extracted.selectionStart, extracted.selectionEnd)
            val end = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
            if (!selecting && start != end && guardEdge) {
                // 与左右键一致：有选区时先折叠到对应一端；宿主的上下键在全选时会把焦点移走。
                return setSelection(ic, if (backwards) start else end, false)
            }
            if (selecting) syncSelection(extracted)
            val position = if (selecting) active!! else if (backwards) start else end
            if (guardEdge && atDocumentEdge(ic, position, start, end, backwards)) return false
            if (selecting && active!! < anchor!!) return moveLeftActiveEnd(ic, key, extracted)
        } else if (guardEdge) {
            val adjacent = runCatching {
                if (backwards) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0)
            }.getOrNull()
            if (adjacent.isNullOrEmpty()) return false
        }
        return sendKeyPair(ic, key, selecting)
    }

    /** 活动端在锚点左边：折叠到活动端，发不带 Shift 的键，宿主报来新位置时由 [observeSelection] 接回锚点。 */
    private fun moveLeftActiveEnd(ic: InputConnection, key: Int, extracted: ExtractedText): Boolean {
        val from = active!!
        val local = from - extracted.startOffset
        val text = extracted.text
        // 已在本行（按文本换行）的首/尾时宿主不会动，也就等不到新位置；直接不动，保留选区。
        if (key == KeyEvent.KEYCODE_MOVE_HOME && (local <= 0 || isParagraphSeparator(text[local - 1]))) return false
        if (key == KeyEvent.KEYCODE_MOVE_END && local < text.length && isParagraphSeparator(text[local])) return false
        val anchorBack = anchor!!
        if (!runCatching { ic.setSelection(from, from) }.getOrDefault(false)) return false
        pendingAnchor = anchorBack; pendingFrom = from; pendingAt = System.currentTimeMillis()
        anchor = anchorBack; active = from
        return sendKeyPair(ic, key, false)
    }

    private fun atDocumentEdge(ic: InputConnection, position: Int, start: Int, end: Int, backwards: Boolean): Boolean {
        if (backwards) return position <= 0
        if (position != end) return false
        return runCatching { ic.getTextAfterCursor(1, 0) }.getOrNull().isNullOrEmpty()
    }

    /**
     * 选择时先按住 Shift：EditText 只看 Shift 键本身设置的状态，不看方向键事件的 meta。
     * 时间戳用真实 uptime：0 时间戳的事件有的宿主直接丢；
     * 编辑面板上下键的一次 DPAD 后备与开头/结尾兜底键同一口径。
     */
    private fun sendKeyPair(ic: InputConnection, key: Int, selecting: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        val meta = if (selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        if (selecting) ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta))
        val downAccepted = ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, meta))
        val upAccepted = ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0, meta))
        if (selecting) ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        return downAccepted || upAccepted
    }

    fun sendDirection(ic: InputConnection, key: Int, selecting: Boolean = false, additionalMeta: Int = 0): Boolean {
        bind(ic)
        if (!selecting) resetSelection()
        else snapshot(ic)?.let {
            syncSelection(it)
            // 恢复方向后再交给宿主处理上下行，避免规范化选区改变 Shift 的活动端。
            runCatching { ic.setSelection(anchor!!, active!!) }
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            return moveVertical(ic, if (key == KeyEvent.KEYCODE_DPAD_UP) -1 else 1, selecting)
        }
        val meta = additionalMeta or if (selecting) KeyEvent.META_SHIFT_ON else 0
        val downAccepted = ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, key, 0, meta))
        val upAccepted = ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, key, 0, meta))
        return downAccepted || upAccepted
    }
}

private fun isParagraphSeparator(char: Char): Boolean =
    char == '\n' || char == '\r' || char == '\u2028' || char == '\u2029'

/** 段落按实际换行分隔，CRLF 是一个边界；视觉软换行不产生新段落。 */
internal fun paragraphBoundary(text: CharSequence, position: Int, toEnd: Boolean): Int {
    var cursor = position.coerceIn(0, text.length)
    if (cursor > 0 && cursor < text.length && text[cursor - 1] == '\r' && text[cursor] == '\n') cursor--
    if (toEnd) {
        while (cursor < text.length && !isParagraphSeparator(text[cursor])) cursor++
    } else {
        while (cursor > 0 && !isParagraphSeparator(text[cursor - 1])) cursor--
    }
    return cursor
}

/** UTF-16 下每步越过完整码点，避免把光标放进 emoji 的代理对中间。 */
internal fun offsetByCharacters(text: CharSequence, position: Int, steps: Int): Int {
    var cursor = position.coerceIn(0, text.length)
    repeat(abs(steps)) {
        if (steps < 0 && cursor > 0) {
            cursor -= Character.charCount(Character.codePointBefore(text, cursor))
        } else if (steps > 0 && cursor < text.length) {
            cursor += Character.charCount(Character.codePointAt(text, cursor))
        }
    }
    return cursor
}

/** 保持码点列号，跨显式换行；未暴露视觉折行时停在当前段首/尾。 */
internal fun verticalTextTarget(text: CharSequence, position: Int, direction: Int): Int {
    val from = position.coerceIn(0, text.length)
    val start = paragraphBoundary(text, from, false)
    val end = paragraphBoundary(text, from, true)
    val column = Character.codePointCount(text, start, from)
    if (direction < 0) {
        if (start == 0) return 0
        var previousEnd = start - 1
        if (previousEnd > 0 && text[previousEnd] == '\n' && text[previousEnd - 1] == '\r') previousEnd--
        val previousStart = paragraphBoundary(text, previousEnd, false)
        return offsetByCharacters(text.subSequence(previousStart, previousEnd), 0, column) + previousStart
    }
    if (end == text.length) return text.length
    var nextStart = end + 1
    if (text[end] == '\r' && nextStart < text.length && text[nextStart] == '\n') nextStart++
    val nextEnd = paragraphBoundary(text, nextStart, true)
    return offsetByCharacters(text.subSequence(nextStart, nextEnd), 0, column) + nextStart
}

/** 「开头/结尾」一步的结果：播报层据此决定立刻念、延迟复探还是念未能跳到，不丢弃任何一步的成败。 */
internal data class DocumentBoundaryResult(
    val toEnd: Boolean,
    val selecting: Boolean,
    /** 算出的目标偏移；结尾总长探不到时为 null（只发了兜底键）。 */
    val target: Int?,
    /** setSelection 的返回；没尝试（目标未知或选择锚点未知）时为 null。 */
    val setSelectionAccepted: Boolean?,
    /** 是否发了 Ctrl+Home/End 兜底键。 */
    val fallbackSent: Boolean,
    /** setSelection 后同步复探：true 已到边界，false 确认没到，null 探不到。 */
    val verifiedAtBoundary: Boolean?,
)

/**
 * 开头/结尾目标：开头恒为 0，不看全文是否完整；结尾在 ExtractedText 尾部完整
 * （partialEndOffset < 0）时总长 = startOffset + textLength，否则返回 null，
 * 由调用方用 getTextAfterCursor 分块探文末（[documentEndFromChunk]）。
 */
internal fun documentBoundaryTarget(
    toEnd: Boolean,
    startOffset: Int,
    textLength: Int,
    partialEndOffset: Int,
): Int? = when {
    !toEnd -> 0
    partialEndOffset < 0 -> startOffset + textLength
    else -> null
}

/** 分块探文末的一块：返回比请求短说明探到文末，总长 = 选区末端 + 返回长度；返回满块还得继续探，返回 null。 */
internal fun documentEndFromChunk(selectionEnd: Int, requested: Int, returnedLength: Int): Int? =
    if (returnedLength < requested) selectionEnd + returnedLength else null

/**
 * 单个字念出名字：换行、空格、标点符号这类孤立播报时读屏可能不念的字给中文名，
 * 其余照字面。拖光标经过标点时解释库查不到会原样返回标点字符，
 * announceForAccessibility 发出孤立标点天坦有时念有时不念（真机实测），
 * 必须换成文字名称才稳定朗读。
 */
internal fun spokenCharName(text: String): String = when (text) {
    "\n", "\r" -> "换行"
    " " -> "空格"
    "\t" -> "制表符"
    "　" -> "全角空格"
    "\u00A0" -> "不换行空格"
    // 中文标点
    "，" -> "逗号"
    "。" -> "句号"
    "、" -> "顿号"
    "；" -> "分号"
    "：" -> "冒号"
    "？" -> "问号"
    "！" -> "感叹号"
    "“" -> "左双引号"
    "”" -> "右双引号"
    "‘" -> "左单引号"
    "’" -> "右单引号"
    "（" -> "左括号"
    "）" -> "右括号"
    "【" -> "左方括号"
    "】" -> "右方括号"
    "《" -> "左书名号"
    "》" -> "右书名号"
    "〈" -> "左单书名号"
    "〉" -> "右单书名号"
    "…" -> "省略号"
    "—" -> "破折号"
    "·", "・" -> "间隔号"
    "～", "~" -> "波浪号"
    "「" -> "左直角引号"
    "」" -> "右直角引号"
    "『" -> "左双直角引号"
    "』" -> "右双直角引号"
    "〔" -> "左六角括号"
    "〕" -> "右六角括号"
    // 全角符号（全角 ASCII 变体）：与半角同名，句点单独叫全角句点免与句号混。
    "．" -> "全角句点"
    "－" -> "减号"
    "／" -> "斜杠"
    "＋" -> "加号"
    "＝" -> "等号"
    "％" -> "百分号"
    "＆" -> "与号"
    "＠" -> "艾特"
    "＃" -> "井号"
    "＄" -> "美元号"
    "＊" -> "星号"
    "＜" -> "小于号"
    "＞" -> "大于号"
    "［" -> "左中括号"
    "］" -> "右中括号"
    "＼" -> "反斜杠"
    "＾" -> "脱字符"
    "＿" -> "下划线"
    "｀" -> "反引号"
    "｛" -> "左大括号"
    "｝" -> "右大括号"
    "｜" -> "竖线"
    "＂" -> "双引号"
    "＇" -> "单引号"
    // 英文标点与符号
    "," -> "英文逗号"
    "." -> "英文句点"
    ";" -> "英文分号"
    ":" -> "英文冒号"
    "?" -> "英文问号"
    "!" -> "英文感叹号"
    "'" -> "单引号"
    "\"" -> "双引号"
    "(" -> "左小括号"
    ")" -> "右小括号"
    "[" -> "左中括号"
    "]" -> "右中括号"
    "{" -> "左大括号"
    "}" -> "右大括号"
    "<" -> "小于号"
    ">" -> "大于号"
    "/" -> "斜杠"
    "\\" -> "反斜杠"
    "|" -> "竖线"
    "@" -> "艾特"
    "#" -> "井号"
    "$" -> "美元号"
    "%" -> "百分号"
    "^" -> "脱字符"
    "&" -> "与号"
    "*" -> "星号"
    "+" -> "加号"
    "-" -> "减号"
    "=" -> "等号"
    "_" -> "下划线"
    "`" -> "反引号"
    "¥", "￥" -> "人民币符号"
    "€" -> "欧元符号"
    "£" -> "英镑符号"
    "°" -> "度"
    "℃" -> "摄氏度"
    "×" -> "乘号"
    "÷" -> "除号"
    "≤" -> "小于等于"
    "≥" -> "大于等于"
    "≠" -> "不等于"
    "±" -> "正负号"
    "→" -> "右箭头"
    "←" -> "左箭头"
    "↑" -> "上箭头"
    "↓" -> "下箭头"
    "•" -> "圆点"
    else -> text
}

internal fun firstCodePointOf(text: String): String =
    if (text.isEmpty()) "" else text.substring(0, Character.charCount(text.codePointAt(0)))

/**
 * 「开头/结尾」播报文案（按意图，不只看当前位置）：
 * 确认没到（[atBoundary] 为 false）念未能跳到；已到或延迟复探仍探不到（null）按意图念开头/结尾，
 * 探得到边界字时带上第一个/最后一个字；密码框和空文本只念开头/结尾。
 */
internal fun documentBoundaryAnnouncement(
    toEnd: Boolean,
    secret: Boolean,
    atBoundary: Boolean?,
    edgeChar: String?,
): String = when {
    atBoundary == false -> if (toEnd) "未能跳到结尾" else "未能跳到开头"
    // 探不到时只按意图念开头/结尾：这时探到的字可能来自中间位置，带上反而念错。
    atBoundary == null || secret || edgeChar.isNullOrEmpty() -> if (toEnd) "结尾" else "开头"
    toEnd -> "${spokenCharName(edgeChar)}，结尾"
    else -> "开头，${spokenCharName(edgeChar)}"
}

internal fun lastCodePointOf(text: String): String =
    if (text.isEmpty()) "" else text.substring(
        text.length - Character.charCount(Character.codePointBefore(text, text.length)))

/**
 * 全屏单指拖光标解释播报文案（纯逻辑单测）：解释光标左边的字；
 * 拖到开头念「开头」加第一个字解释，拖到结尾念最后一个字解释加「结尾」，
 * 无候选、只有编辑框文字时同样念开头/结尾（用户定）。
 * 读不到两侧文字念读不到；空文本按拖动方向念开头/结尾；
 * 密码框只念开头/结尾、中间位置返回 null 不念内容。
 * [before]/[after] 是光标两侧各一小段（调用方探 2 字），null 表示读不到。
 */
internal fun fullscreenCursorExplainAnnouncement(
    before: String?,
    after: String?,
    direction: Int,
    secret: Boolean,
    explain: (String) -> String,
): String? = when {
    before == null || after == null -> "读不到编辑框内容"
    before.isEmpty() && after.isEmpty() -> if (direction < 0) "开头" else "结尾"
    secret -> when {
        before.isEmpty() -> "开头"
        after.isEmpty() -> "结尾"
        else -> null
    }
    before.isEmpty() -> "开头，${explain(firstCodePointOf(after))}"
    after.isEmpty() -> "${explain(lastCodePointOf(before))}，结尾"
    else -> explain(lastCodePointOf(before))
}

/** 编辑面板上下键一步实际走了哪条路，只进诊断日志的 route 字段。 */
internal enum class VerticalRoute(val logName: String) {
    /** 外部框同步逻辑行 setSelection。 */
    LOGICAL("logical"),
    /** 内部框按自己的排版视觉行 setSelection。 */
    VISUAL("visual"),
    /** 读不到文字或 setSelection 被拒时的一次 DPAD 后备。 */
    DPAD_FALLBACK("dpad_fallback"),
    /** 终端照旧发 DPAD（控制器终端分支）。 */
    TERMINAL_DPAD("terminal_dpad"),
    /** 已在文首/文末，原地不动且不发 DPAD。 */
    EDGE("edge"),
    /** 没移动也没发键（内部框被拒、目标原地等）。 */
    FAILED("failed"),
}

/**
 * 编辑面板上下键一步的同步结果：播报与一行 vertical 日志都只看它，不再延迟复探。
 * [before]/[after] 是选区绝对偏移（小、大顺序），读不到为 null；[changed] 确认动了 true、
 * 确认没动 false、DPAD 后备等宿主异步处理时 null。[lineText] 是落点整行全部文本
 * （空行是空串），读不到整行或落点未知为 null。
 */
internal data class VerticalMoveResult(
    val before: Pair<Int, Int>?,
    val after: Pair<Int, Int>?,
    val changed: Boolean?,
    val route: VerticalRoute,
    /** setSelection 成功或 DPAD 发出去了。 */
    val accepted: Boolean,
    val lineText: String?,
    /** 落点活动端在文首（偏移 0）；探不到为 null。 */
    val atDocumentStart: Boolean?,
    /** 落点活动端在文末；探不到为 null。 */
    val atDocumentEnd: Boolean?,
)

/** 当前落点整行快照（长按松手补念用）；[lineText] 口径同 [VerticalMoveResult.lineText]。 */
internal data class VerticalLineSnapshot(
    val lineText: String?,
    val atDocumentStart: Boolean?,
    val atDocumentEnd: Boolean?,
)

/** 整行念法：空行念空行，纯空白行逐个念空格/制表符（不然播报会被当空白吞掉），其余照全文。 */
internal fun spokenWholeLine(lineText: String?): String? = when {
    lineText == null -> null
    lineText.isEmpty() -> "空行"
    lineText.isBlank() -> lineText.map { char ->
        when (char) {
            ' ' -> "空格"
            '\t' -> "制表符"
            '　' -> "全角空格"
            '\u00A0' -> "不换行空格"
            else -> if (char.isWhitespace()) "空白" else char.toString()
        }
    }.joinToString("，")
    else -> lineText
}

/**
 * 编辑面板上下移动播报文案（第三十二版，任何情况不静默）：
 * 落点整行全部文本照念，空行念空行；落点在文首/文末带「文首，/文末，」，
 * 已在文首/文末没动念「已到文首，整行/已到文末，整行」；
 * 读不到整行或密码框念上一行/下一行（文首文末仍念明），确认没动又不在边上念未能移动。
 * [lineText] 可由控制器用内部框视觉行文本覆盖结果里的逻辑行文本。
 */
internal fun verticalMoveAnnouncement(
    direction: Int,
    secret: Boolean,
    result: VerticalMoveResult,
    lineText: String? = result.lineText,
): String {
    val up = direction < 0
    val line = if (secret) null else spokenWholeLine(lineText)
    val edge = when {
        up && result.atDocumentStart == true ->
            if (result.changed == false) "已到文首" else "文首"
        !up && result.atDocumentEnd == true ->
            if (result.changed == false) "已到文末" else "文末"
        else -> null
    }
    if (result.changed == false && edge == null) {
        val failure = if (up) "未能向上移动" else "未能向下移动"
        return if (line == null) failure else "$failure，$line"
    }
    if (line != null) return if (edge == null) line else "$edge，$line"
    if (edge != null) return edge
    return if (result.accepted || result.changed == true) {
        if (up) "上一行" else "下一行"
    } else {
        if (up) "未能向上移动" else "未能向下移动"
    }
}

/** 编辑面板上下键的触发来源，只进诊断日志（不记文字内容），用来分清抬手、长按首发、连发与松手。 */
internal enum class VerticalMoveSource(val logName: String) {
    /** 读屏摸键抬手（含无障碍语义点击确认）。 */
    LIFT("lift"),
    /** 读屏长按满 600ms 首发走的第一行。 */
    LONG_FIRST("long_first"),
    /** 长按首发之后的连发，次数见 [VerticalEditAction.repeatCount]。 */
    REPEAT("repeat"),
    /** 长按松手：不移动，只念最终落点整行，repeatCount 是最后一步的序号。 */
    LONG_END("long_end"),
    /** 没带来源的旧调用（非读屏点按、测试、其他入口）。 */
    UNKNOWN("unknown"),
}

/** 解析后的编辑面板上下动作：[repeatCount] 是连发序号（首发/抬手为 0，松手为最后一步序号）。 */
internal data class VerticalEditAction(
    val baseAction: String,
    val direction: Int,
    val selecting: Boolean,
    val source: VerticalMoveSource,
    val repeatCount: Int,
)

/**
 * 编辑面板上下键动作串：基础动作后可带来源后缀（`arrow_up@lift`、`select_arrow_down@long_first`、
 * `arrow_down@repeat:2`、`arrow_down@long_end:2`），由读屏抬手/长按路径写入，控制器解析后剥掉
 * 再走原有分发（终端等只认基础动作的路径不受影响；long_end 控制器单独处理、不发键）。
 * 不是上下动作返回 null；后缀写坏时按来源不明处理、动作照常执行，不因日志标记丢一次移动。
 */
internal fun parseVerticalAction(action: String): VerticalEditAction? {
    val base = action.substringBefore('@')
    val direction = when (base) {
        "arrow_up", "select_arrow_up" -> -1
        "arrow_down", "select_arrow_down" -> 1
        else -> return null
    }
    val suffix = if ('@' in action) action.substringAfter('@') else ""
    val (source, repeatCount) = when {
        suffix == "lift" -> VerticalMoveSource.LIFT to 0
        suffix == "long_first" -> VerticalMoveSource.LONG_FIRST to 0
        suffix.startsWith("repeat:") -> {
            val count = suffix.removePrefix("repeat:").toIntOrNull()
            if (count != null && count in 1..10_000) VerticalMoveSource.REPEAT to count
            else VerticalMoveSource.UNKNOWN to 0
        }
        suffix == "long_end" -> VerticalMoveSource.LONG_END to 0
        suffix.startsWith("long_end:") -> {
            val count = suffix.removePrefix("long_end:").toIntOrNull()
            if (count != null && count in 0..10_000) VerticalMoveSource.LONG_END to count
            else VerticalMoveSource.UNKNOWN to 0
        }
        else -> VerticalMoveSource.UNKNOWN to 0
    }
    return VerticalEditAction(
        baseAction = base,
        direction = direction,
        selecting = base.startsWith("select_"),
        source = source,
        repeatCount = repeatCount,
    )
}
