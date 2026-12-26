package com.kingzcheung.xime.ui.menubar

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import com.kingzcheung.xime.ui.common.CompactActionMenu
import com.kingzcheung.xime.ui.common.CompactActionMenuEntry
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.kingzcheung.xime.ui.settings.idleBorderAlpha
import com.kingzcheung.xime.ui.settings.isNearBlack
import com.kingzcheung.xime.ui.theme.liquidGlassEdge
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.compose.AsyncImage
import com.kingzcheung.xime.clipboard.*
import com.kingzcheung.xime.tts.AppSpeech
import com.kingzcheung.xime.tts.SpeechRequest
import com.kingzcheung.xime.tts.SpeechSource
import com.kingzcheung.xime.ui.keyboard.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 剪贴板面板内点击按钮、分类标签、记录与片段时的按键音与振动反馈（同表情面板与主键盘）。 */
internal val LocalClipboardFeedback = compositionLocalOf<(() -> Unit)?> { null }

private data class ClipboardMenuAnchor(val bounds: Rect = Rect.Zero, val occupied: List<Rect> = emptyList(),
    val preferSide: Boolean = true, val corner: Dp = 8.dp)

/** 记录行圆角；长按菜单高亮框用同一个，轮廓和行对齐。 */
internal val ClipboardRowCorner = 10.dp

/** 真列表定高行（第二十九版）：文字、图片都一行一条，摸索顺序就是记录顺序。100% 字号时 52dp。 */
internal val ClipboardRowHeight = 52.dp

/**
 * 记录行高随「剪贴板文字大小」档位同步放大（100/115/130/150 → 52/59.8/67.6/78dp）：
 * 字放大了行也跟着高，仍是同一档位每行同高、一行一条，不截字也不挤成两行。
 * 行内文字本身靠 RecordRow 的 LocalDensity fontScale 放大（16sp × 档位）。
 */
internal fun clipboardRowHeight(cardTextPercent: Int): Dp =
    ClipboardRowHeight * clipboardCardTextPercent(cardTextPercent) / 100f
private data class ClipboardItemMenuAnchor(val card: ClipboardCard, val position: ClipboardMenuAnchor)

@Composable
internal fun ConnectedClipboardBoard(
    textItems: List<ClipboardItem>, initialImages: Boolean, expanded: Boolean,
    onBack: () -> Unit, onQuickSend: () -> Unit, onSelectText: (String, Long) -> Unit,
    onRemoveText: (List<Long>) -> Unit, onAddQuick: (Long) -> Unit, onSplit: (String, Long) -> Unit,
    onImageSelect: (ClipboardImage) -> Unit, onImageShare: (ClipboardImage, String?) -> Unit,
    onSystemPaste: () -> Unit, onPullRemote: (() -> Unit)?, modifier: Modifier = Modifier,
    onAddPinned: (() -> Unit)? = null, onEditText: ((Long, String, String) -> Unit)? = null,
    onRecognizeDocument: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    /** 长按菜单的「翻译」：打开输入法自带的独立翻译面板；null 时不显示这一项。 */
    onTranslateText: ((String) -> Unit)? = null,
    /** The search view above the keyboard hands its query on to the board when Enter is pressed. */
    keepQueryOnDispose: Boolean = false,
    /** The keyboard search field, typed live (composition included); null when the board is not searching from it. */
    liveQuery: ClipboardLiveQuery? = null,
    /** False in a short search results area (phone landscape): no category row, records only. */
    showControls: Boolean = true,
    /** True when opened from the toolbar 常用语 button (#874): opens on the first group without polluting ordinary clipboard position. */
    phrases: Boolean = false,
    /**
     * 长按菜单里点片段上屏（片段小块第二十九版收进菜单）：(那一段, 原来那条记录原文, 原记录 id)。
     * 按粘贴上屏，原记录按 id 置顶，收藏记录照旧不进学习。null 菜单里没有片段（剪贴板搜索结果）。
     */
    onSelectPart: ((String, String, Long) -> Unit)? = null,
    /** 点击面板内按钮、标签与记录时的按键音与振动反馈。 */
    onFeedback: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val store = remember(context) { ClipboardImages.getInstance(context) }
    val prefs = remember(context) { context.getSharedPreferences("clipboard_board", Context.MODE_PRIVATE) }
    // Image items and their source mode must reach Compose atomically.
    val imageBoard by store.boardSnapshot.collectAsState()
    val images = imageBoard.images
    val galleryPhotosEnabled = imageBoard.galleryPhotosEnabled
    val photoAccess = imageBoard.screenshotsEnabled
    val failure by store.pasteFailure.collectAsState()
    var storedPins by remember { mutableStateOf(prefs.getStringSet("pins", emptySet()).orEmpty().toSet()) }
    var pendingTextPins by remember { mutableStateOf(emptyMap<Long, Boolean>()) }
    var pendingPinJobs by remember { mutableStateOf(emptyMap<Long, Job>()) }
    val scope = rememberCoroutineScope()
    // 第二十九版：真列表一行一条、定高，纯按使用时间排，第一条就是刚用过的；
    // 收藏只作标记不压顶，片段收进长按菜单。
    var cardTextPercent by remember(prefs) { mutableIntStateOf(clipboardCardTextPercent(prefs.getInt(CLIPBOARD_CARD_TEXT_SIZE_KEY, 100))) }
    var closeAfterPaste by remember(prefs) { mutableStateOf(clipboardClosesAfterPaste(prefs)) }
    fun syncDisplayPrefs() {
        cardTextPercent = clipboardCardTextPercent(prefs.getInt(CLIPBOARD_CARD_TEXT_SIZE_KEY, 100))
        closeAfterPaste = clipboardClosesAfterPaste(prefs)
    }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                CLIPBOARD_CARD_TEXT_SIZE_KEY -> cardTextPercent = clipboardCardTextPercent(prefs.getInt(CLIPBOARD_CARD_TEXT_SIZE_KEY, 100))
                CLIPBOARD_CLOSE_AFTER_PASTE_KEY -> closeAfterPaste = clipboardClosesAfterPaste(prefs)
                null -> syncDisplayPrefs()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        store.refresh()
        syncDisplayPrefs()
    }
    LaunchedEffect(Unit) { store.refresh() }
    val manager = remember(context) { ClipboardManager.getInstance(context) }
    // 短信里点链接、电话「复制」时键盘可能一直没收起，监听又没读到：打开面板时补读那一条（用户 11-03）。
    LaunchedEffect(manager) { runCatching { manager.readMissedCopy(boardOpened = true) } }
    val groupStore = remember(context) { ClipboardGroupStore.getInstance(context) }
    val groups by groupStore.state.collectAsState()
    // Back from the add / edit form: the board opens on the tab it was closed from.
    val returnTab = remember(groupStore) { if (showControls) groupStore.takeReturnTab() else null }
    val unpinnedTotal by manager.unpinnedCount.collectAsState()
    val room by manager.room.collectAsState()
    // 手动开的无痕（不含密码框、剪贴板搜索自动生效的那种）：面板顶上说明新复制的为什么没进来。
    val incognito = com.kingzcheung.xime.ui.keyboard.rememberQuickToggleStates().incognito
    // A search submitted from the keyboard search bar shows only its matches (fixed records too).
    val boardQuery by manager.boardQuery.collectAsState()
    // 常用语入口第二十七版直接开「收藏」标签；表单返回和搜索都有明确的打开位置（#874）。
    val phrasesTab = if (phrases && showControls) ClipboardFilter.FAVORITES.name else null
    val targetTab = returnTab ?: phrasesTab
    val normalBoard = liveQuery == null && boardQuery.isBlank() && !initialImages && !incognito && !phrases
    val pendingCopy by manager.pendingBoardCopy.collectAsState()
    val resume = remember(manager, phrases) {
        manager.boardPosition?.takeIf { normalBoard && targetTab == null && clipboardTabs(groups).any { tab -> tab.key == it.tabKey } }
    }
    DisposableEffect(manager) {
        if (resume != null) manager.restoreHistoryWindow(resume.historySize)
        onDispose { manager.resetHistoryWindow() }
    }
    var searchResults by remember { mutableStateOf<List<ClipboardItem>?>(null) }
    LaunchedEffect(boardQuery, liveQuery, textItems) {
        if (liveQuery != null) {
            if (!liveQuery.isBlank) kotlinx.coroutines.delay(120) // Typing a word does not query per key.
            searchResults = if (liveQuery.isBlank) null else manager.search(liveQuery)
            return@LaunchedEffect
        }
        if (boardQuery.isNotBlank()) kotlinx.coroutines.delay(120) // Typing a word does not query per key.
        searchResults = if (boardQuery.isBlank()) null else manager.search(boardQuery)
    }
    DisposableEffect(manager) { onDispose { if (!keepQueryOnDispose) manager.boardQuery.value = "" } }
    val shownText = searchResults ?: textItems
    val pins = remember(shownText, storedPins, pendingTextPins) {
        clipboardPinnedKeys(shownText, storedPins, pendingTextPins)
    }
    LaunchedEffect(textItems, pendingPinJobs) {
        val inFlight = pendingTextPins.filterKeys { it in pendingPinJobs }
        val completed = pendingTextPins.filterKeys { it !in pendingPinJobs }
        pendingTextPins = inFlight + pendingClipboardTextPins(textItems, completed)
    }
    ClipboardBoardView(shownText, if (searchResults != null) emptyList() else images, initialImages, expanded, pins, photoAccess, failure,
        onBack, onQuickSend, onSelectText,
        // 图片双击粘贴：移到最前面，并按「上屏后自动关闭剪贴板」处理（和文字一样；搜索里 onBack 是空操作）。
        onSelectImage = { image ->
            store.moveToTop(image.uri)
            manager.clearBoardPosition()
            onImageSelect(image)
            if (clipboardClosesAfterPaste(prefs)) onBack()
        },
        onSplit = onSplit, onAddQuick = onAddQuick,
        onPinsChange = { updated ->
            val changedTextPins = ((pins - updated) + (updated - pins)).mapNotNull { key ->
                key.takeIf { it.startsWith("text:") }?.removePrefix("text:")?.toLongOrNull()
                    ?.let { id -> id to (key in updated) }
            }.toMap()
            pendingTextPins = pendingTextPins + changedTextPins
            storedPins = updated.filterTo(mutableSetOf()) { it.startsWith("image:") }
            synchronized(prefs) {
                val unmigratedTextPins = prefs.getStringSet("pins", emptySet()).orEmpty()
                    .filterTo(mutableSetOf()) { it.startsWith("text:") }
                prefs.edit().putStringSet("pins", storedPins + unmigratedTextPins).apply()
            }
            val manager = ClipboardManager.getInstance(context)
            changedTextPins.forEach { (id, pinned) ->
                val job = manager.setClipboardPinned(id, pinned)
                pendingPinJobs = pendingPinJobs + (id to job)
                scope.launch {
                    job.join()
                    if (pendingPinJobs[id] === job) {
                        if (job.isCancelled) {
                            pendingTextPins = pendingTextPins - id
                            Toast.makeText(context, "无法保存收藏状态，请重试", Toast.LENGTH_SHORT).show()
                        }
                        pendingPinJobs = pendingPinJobs - id
                    }
                }
            }
        },
        onRemove = { cards ->
            onRemoveText(cards.filterIsInstance<ClipboardCard.Text>().map { it.item.id })
            store.removeImages(cards.filterIsInstance<ClipboardCard.Image>().map { it.item.uri }.toSet())
        },
        // 「最近图片/启用最近截图」入口已删（固定关），不再传 onPhotoAccess，⋯ 菜单里没有这一项。
        onPick = { context.startActivity(Intent(context, ImageAccessActivity::class.java)
            .putExtra("pick_image", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        onSystemPaste = onSystemPaste, onShare = onImageShare, onPullRemote = null, modifier = modifier,
        onAddPinned = onAddPinned, onEditText = onEditText, onDismissFailure = store::clearPasteFailure,
        onRecognizeDocument = onRecognizeDocument, onTranslateText = onTranslateText,
        unpinnedTextTotal = unpinnedTotal, onLoadMore = { if (searchResults == null) manager.loadMoreHistory() },
        onClearUnpinned = { images ->
            // Clearing means all unfixed history in the database, not only the pages read so far.
            manager.clearAll()
            store.removeImages(images.filterIsInstance<ClipboardCard.Image>().map { it.item.uri }.toSet())
        },
        onClearCategory = { filter, records ->
            // 这一类的文字整个历史都删（没读进面板的页也算），图片只删这一类里没固定的。
            manager.clearCategory(filter)
            store.removeImages(records.filterIsInstance<ClipboardCard.Image>().map { it.item.uri }.toSet())
        },
        countCategory = { filter -> manager.countCategory(filter) }, cardTextPercent = cardTextPercent,
        onSelectPart = onSelectPart,
        searchQuery = (liveQuery?.display ?: boardQuery).takeIf { it.isNotBlank() },
        onClearSearch = { manager.boardQuery.value = "" }, searchChip = liveQuery == null,
        onOpenSearch = onOpenSearch, full = room.full, showControls = showControls,
        incognito = incognito && showControls,
        onIncognitoOff = { com.kingzcheung.xime.settings.SettingsPreferences.setIncognito(context, false) },
        screenshotAccess = false,
        closeAfterPaste = closeAfterPaste, onCloseAfterPasteChange = { value ->
            closeAfterPaste = value
            prefs.edit().putBoolean(CLIPBOARD_CLOSE_AFTER_PASTE_KEY, value).apply()
        },
        groups = groups, initialTabKey = targetTab,
        initialPosition = resume,
        newCopyAt = pendingCopy.takeIf { normalBoard && targetTab == null },
        onCopyLocated = manager::acknowledgeBoardCopy,
        onRememberPosition = if (normalBoard) manager::rememberBoardPosition else null,
        // Source changes must not reuse grid animation state from the text-only board.
        galleryPhotosEnabled = galleryPhotosEnabled,
        // 自建分组入口已删：不再传 onManageGroups（管理分组/放入分组菜单都不出现），
        // 原分组成员标记保留并算收藏；删除记录时仍走 onAssignGroup 清掉它自己的成员标记。
        onAssignGroup = { keys, groupId ->
            groupStore.assign(keys, groupId)
            // 取消收藏/移出分组立刻清 DB grouped 标记，星标和收藏页马上跟着变。
            manager.setGroupedMark(
                keys.mapNotNull { it.removePrefix("text:").takeIf { id -> id != it }?.toLongOrNull() },
                groupId != null)
        },
        onOpenSettings = {
            com.kingzcheung.xime.service.openSettingsFromKeyboard(context,
                com.kingzcheung.xime.ui.settings.SettingsRoutes.ClipboardPanel)
        },
        onFormOpen = { tab, adding ->
            groupStore.setReturnTab(tab.key)
            if (adding) groupStore.setAddTarget((tab as? ClipboardTab.Group)?.group?.id)
        },
        onFeedback = onFeedback)
}

/** Closes the keyboard this board is in (it runs inside the input method service). */
internal fun hideKeyboardFrom(context: Context) {
    generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<android.inputmethodservice.InputMethodService>().firstOrNull()?.requestHideSelf(0)
}

/** 点全选圈：没全选上就补齐当前标签全部记录，已全选就只取消这一批，手选的其他标签记录留着。 */
internal fun toggleClipboardSection(selected: Set<String>, section: Set<String>): Set<String> =
    if (section.isNotEmpty() && selected.containsAll(section)) selected - section else selected + section

/** 剪贴板卡片字号（#497，默认 100 = 和现在一样）：给老人看的放大几档，只放大卡片里的字。 */
internal const val CLIPBOARD_CARD_TEXT_SIZE_KEY = "card_text_percent"
internal val CLIPBOARD_CARD_TEXT_SIZE_CHOICES = listOf(100, 115, 130, 150)

internal fun clipboardCardTextPercent(stored: Int): Int = if (stored in CLIPBOARD_CARD_TEXT_SIZE_CHOICES) stored else 100

/**
 * Preference (board prefs): close the clipboard after a text record is put into the text. On by
 * default, as before; off keeps the clipboard (or the search's matches) open to paste several.
 */
internal const val CLIPBOARD_CLOSE_AFTER_PASTE_KEY = "close_after_paste"

/**
 * 卡片上只画得下几行，交给 Text 的只取开头一段。整段长文（几万字的复制）每次排版都要量完整段，
 * 主线程一量几秒，按键排队超时（#536 ColorOS 17 ANR，栈在剪贴板瀑布流测量文字）。点了照样用完整内容。
 */
internal fun clipboardPreviewText(text: String, limit: Int = CLIPBOARD_PREVIEW_CHARS): String {
    val start = firstNonBlankLineStart(text)
    if (text.length - start <= limit) return if (start == 0) text else text.substring(start)
    val maxEnd = start + limit
    val end = if (Character.isHighSurrogate(text[maxEnd - 1])) maxEnd - 1 else maxEnd
    return text.substring(start, end) + "…"
}

/** #941：跳过开头空白行（保留正文首行前导缩进与粘贴原文），O(前导空白行) 扫描零大串切分。 */
private fun firstNonBlankLineStart(text: String): Int {
    var lineStart = 0
    var lineHasNonSpace = false
    for (i in text.indices) {
        val c = text[i]
        if (c == '\n') {
            if (lineHasNonSpace) return lineStart
            lineStart = i + 1
            lineHasNonSpace = false
        } else if (c != '\r' && !c.isWhitespace()) {
            lineHasNonSpace = true
        }
    }
    return if (lineHasNonSpace) lineStart else 0
}

internal const val CLIPBOARD_PREVIEW_CHARS = 400

/**
 * 摸到一条记录时读屏念的内容（第二十七版规格）：整卡是一个可点节点，标签就是这条的内容。
 * 短的念全文；长的念开头一段加总字数（全文走长按菜单「朗读」），免得摸一条被念几千字困住。
 * 收藏的先念「已收藏」；敏感内容只念「敏感内容，共X字」，不念原文。
 */
internal fun clipboardCardAccessibilityLabel(card: ClipboardCard, favorite: Boolean, masked: Boolean): String {
    val prefix = if (favorite) "已收藏，" else ""
    return when (card) {
        is ClipboardCard.Text -> {
            val text = card.item.text
            val count = text.codePointCount(0, text.length)
            when {
                masked || card.item.sensitive && masked -> prefix + "敏感内容，共 $count 字"
                count <= CLIPBOARD_A11Y_LABEL_CHARS -> prefix + text.trim().ifEmpty { "空白记录，共 $count 字" }
                else -> prefix + clipboardPreviewText(text, CLIPBOARD_A11Y_LABEL_CHARS).trim() + "，共 $count 字"
            }
        }
        is ClipboardCard.Image -> prefix + "图片" +
            card.item.label.takeIf { it.isNotBlank() && it != "图片" && it != "截图" && it != "照片" }?.let { "，$it" }.orEmpty()
    }
}

internal const val CLIPBOARD_A11Y_LABEL_CHARS = 120

/**
 * 第一行（或空提示）的原生 View 焦点锚点，透明覆盖整行。
 *
 * 前两次修法都失败：对 createAccessibilityNodeInfo() 拿到的无障碍树副本节点
 * performAction(ACTION_ACCESSIBILITY_FOCUS)，读屏不认，焦点仍停工具栏图标，
 * 只剩 announce 朗读。真实 View 自己 performAccessibilityAction 才会置
 * accessibilityFocused 并发出 TYPE_VIEW_ACCESSIBILITY_FOCUSED 事件，
 * 天坦/TalkBack 据此把焦点移过来。锚点同时承接点击（粘贴）与长按（菜单），
 * 焦点、标签、点击是同一个真实节点，双击直接粘贴。
 */
internal class ClipboardFocusAnchorView(context: Context) : View(context) {
    var onActivate: (() -> Unit)? = null
    var onLongActivate: (() -> Unit)? = null
    private var requestedKey: String? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (onActivate != null) {
                    info.className = "android.widget.Button"
                    info.isClickable = true
                    info.isLongClickable = onLongActivate != null
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                    if (onLongActivate != null)
                        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
                }
            }
            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                when (action) {
                    AccessibilityNodeInfo.ACTION_CLICK -> onActivate?.let { it(); return true }
                    AccessibilityNodeInfo.ACTION_LONG_CLICK -> onLongActivate?.let { it(); return true }
                }
                return super.performAccessibilityAction(host, action, args)
            }
        }
        setOnClickListener { onActivate?.invoke() }
        setOnLongClickListener { onLongActivate?.let { it(); true } ?: false }
    }

    /** 标签/回调更新；key 变化（打开、切分类、第一行换人）才重新请求焦点，防重组反复抢焦。 */
    fun bind(key: String, label: String, activate: (() -> Unit)?, longActivate: (() -> Unit)?) {
        contentDescription = label
        onActivate = activate
        onLongActivate = longActivate
        isClickable = activate != null
        isLongClickable = longActivate != null
        if (requestedKey == key) return
        requestedKey = key
        com.kingzcheung.xime.util.FileLogger.diagnostic("ClipboardFocus",
            "event=anchor-bind key=$key clickable=${activate != null}")
        // 节点要先挂上窗口、量好尺寸读屏才认；0/100/300ms 重试，每步记日志（不含内容）。
        for ((attempt, waitMs) in longArrayOf(0L, 100L, 300L).withIndex()) {
            postDelayed({
                if (requestedKey != key) return@postDelayed
                if (isAccessibilityFocused) {
                    com.kingzcheung.xime.util.FileLogger.diagnostic("ClipboardFocus",
                        "attempt=$attempt alreadyFocused=true")
                    return@postDelayed
                }
                val inputFocus = runCatching { requestFocus() }.getOrDefault(false)
                val action = runCatching {
                    performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                }.getOrDefault(false)
                var eventSent = false
                if (!action) {
                    // 动作被拒时直发焦点事件兜底，读屏仍可能据事件移焦。
                    eventSent = runCatching {
                        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED); true
                    }.getOrDefault(false)
                }
                com.kingzcheung.xime.util.FileLogger.diagnostic("ClipboardFocus",
                    "attempt=$attempt waitMs=$waitMs shown=$isShown attached=$isAttachedToWindow " +
                    "size=${width}x$height inputFocus=$inputFocus a11yAction=$action " +
                    "eventFallback=$eventSent accessibilityFocused=$isAccessibilityFocused " +
                    "a11yEnabled=${(context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isEnabled} " +
                    "touchExploration=${(context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled}")
                if (attempt == 2 && !action && !eventSent) announceForAccessibility(label)
            }, waitMs)
        }
    }
}

/**
 * 分类标签摸到时念的话（第三十一版审计）：当前分类念「全部，已选中」，只念一遍。
 * 只写进 contentDescription、不再同时设 selected 语义属性——两者都给时读屏把「已选中」念两遍；
 * 留标签这一份，天坦/TalkBack 都保证听得到已选中。
 */
internal fun clipboardCategoryAccessibilityLabel(label: String, isSelected: Boolean): String =
    if (isSelected) "$label，已选中" else label

/**
 * 双击粘贴后朗读的话（第二十七版规格）：短内容念内容，长内容念「已粘贴X字」，
 * 敏感内容只念「已粘贴敏感内容」，不念原文、不报字数。
 */
internal fun clipboardPasteAnnouncement(card: ClipboardCard, masked: Boolean): String = when (card) {
    is ClipboardCard.Image -> "已粘贴图片"
    is ClipboardCard.Text -> clipboardPasteAnnouncement(card.item.text, masked || card.item.sensitive)
}

internal fun clipboardPasteAnnouncement(text: String, sensitive: Boolean = false): String {
    if (sensitive) return "已粘贴敏感内容"
    val count = text.codePointCount(0, text.length)
    val shown = text.trim().replace(Regex("\\s+"), " ")
    return if (count <= 20 && shown.isNotEmpty()) "已粘贴：$shown" else "已粘贴 $count 字"
}

internal fun clipboardClosesAfterPaste(prefs: android.content.SharedPreferences): Boolean =
    prefs.getBoolean(CLIPBOARD_CLOSE_AFTER_PASTE_KEY, true)

internal fun clipboardClosesAfterPaste(context: Context): Boolean =
    clipboardClosesAfterPaste(context.getSharedPreferences("clipboard_board", Context.MODE_PRIVATE))

/**
 * 片段（网址、号码、邮箱、短语、英文词组）第二十九版不再在记录下排小块，
 * 收进长按菜单「片段：…」逐条点选上屏那一段，整行只剩一个无障碍节点。
 * 拆法见 [com.kingzcheung.xime.clipboard.ClipboardSnippets]。旧开关值不读。
 */
internal const val CLIPBOARD_SNIPPETS_KEY = "snippet_chips"

internal fun clipboardShowsSnippets(prefs: android.content.SharedPreferences): Boolean = true

/**
 * 「粘贴后移到最前」固定开（用户定）：双击粘贴某条后该条按 id 移到列表最前面，收藏条也动，
 * 下次打开第一条就是刚用过的。旧开关值不读。见 ClipboardManager.moveToTop。
 */
internal const val CLIPBOARD_PASTE_TO_TOP_KEY = "paste_to_top"

internal fun clipboardMovesPastedToTop(context: Context): Boolean = true

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClipboardBoardView(
    textItems: List<ClipboardItem>, images: List<ClipboardImage>, initialImages: Boolean, expanded: Boolean,
    pins: Set<String>, photoAccess: Boolean, failure: ImagePasteFailure?,
    onBack: () -> Unit, onQuickSend: () -> Unit, onSelectText: (String, Long) -> Unit,
    onSelectImage: (ClipboardImage) -> Unit, onSplit: (String, Long) -> Unit, onAddQuick: (Long) -> Unit,
    onPinsChange: (Set<String>) -> Unit, onRemove: (List<ClipboardCard>) -> Unit,
    onPhotoAccess: (() -> Unit)? = null, onPick: () -> Unit, onSystemPaste: () -> Unit,
    onShare: (ClipboardImage, String?) -> Unit, onPullRemote: (() -> Unit)?, modifier: Modifier = Modifier,
    onAddPinned: (() -> Unit)? = null, onEditText: ((Long, String, String) -> Unit)? = null,
    onDismissFailure: () -> Unit = {},
    onRecognizeDocument: (() -> Unit)? = null,
    /** 长按菜单的「翻译」；null 不显示。密码记录没有这一项。 */
    onTranslateText: ((String) -> Unit)? = null,
    /** Unfixed text records in the whole history; -1 when only [textItems] is known. */
    unpinnedTextTotal: Int = -1,
    onLoadMore: () -> Unit = {},
    /** Clears all unfixed history; receives the unfixed images to remove. Null deletes [textItems] only. */
    onClearUnpinned: ((List<ClipboardCard>) -> Unit)? = null,
    /**
     * 「清空这一类」（12-13）：删掉这一类里没固定、没分组的记录，整个历史都算（没读进面板的页也删）；收到这一类
     * 没固定的图片另删。null 时只删面板里读到的 [textItems]。
     */
    onClearCategory: ((ClipboardFilter, List<ClipboardCard>) -> Unit)? = null,
    /** 这一类在整个历史里有几条没固定、没分组的文字记录，确认框用；null 时只数读到的。 */
    countCategory: (suspend (ClipboardFilter) -> Int)? = null,
    /** 长按菜单里点片段上屏：(那一段, 原文, 原记录 id)；null 菜单里没有片段。 */
    onSelectPart: ((String, String, Long) -> Unit)? = null,
    /** 记录行的字号，100 = 跟键盘一样（#497）。只放大行里的字，顶栏不变。 */
    cardTextPercent: Int = 100,
    /** The search shown in the board, or null; its chip clears it. */
    searchQuery: String? = null,
    onClearSearch: () -> Unit = {},
    onOpenSearch: (() -> Unit)? = null,
    /** False while the keyboard search field above shows the query: no second copy of it here. */
    searchChip: Boolean = true,
    /** History has reached its capacity: new copies are not being saved. */
    full: Boolean = false,
    /** The manual incognito switch is on: new copies are not being saved; existing records still work. */
    incognito: Boolean = false,
    onIncognitoOff: () -> Unit = {},
    /** 最近截图开着但没有相册权限：「全部」「图片」顶上一行「允许」。 */
    screenshotAccess: Boolean = false,
    onAllowScreenshots: () -> Unit = {},
    onHideScreenshots: () -> Unit = {},
    /** False hides the category / actions row (a short search results area). */
    showControls: Boolean = true,
    /** The "close after paste" switch shown in the more menu; null hides it. */
    closeAfterPaste: Boolean? = null,
    onCloseAfterPasteChange: (Boolean) -> Unit = {},
    /** The user's groups: tabs after the built-in categories, and what is in each. */
    groups: ClipboardGroupState = ClipboardGroupState(),
    /** Tab key to open on instead of 全部 / 图片 (back from the add / edit form). */
    initialTabKey: String? = null,
    /** 工具栏点「常用语」打开但用户尚未建任何分组时，在「全部」顶上给一行新建分组提示（#1135）。 */
    phrasesMissingGroup: Boolean = false,
    initialPosition: ClipboardBoardPosition? = null,
    newCopyAt: Long? = null,
    onCopyLocated: (Long) -> Unit = {},
    onRememberPosition: ((ClipboardBoardPosition) -> Unit)? = null,
    /** Puts records into a group (null: out of their group); they are not fixed. */
    onAssignGroup: (Set<String>, String?) -> Unit = { _, _ -> },
    /**
     * Opens the group settings (new, rename, delete); null hides those entries. The argument is the
     * record whose 分组 menu offered 新建分组 (the new group takes it); null from 管理分组.
     */
    onManageGroups: ((String?) -> Unit)? = null,
    /** Opens Settings › 剪贴板面板 (the switches of this menu and the board's other settings); null hides it. */
    onOpenSettings: (() -> Unit)? = null,
    /** The add (true) or edit form is about to open from this tab. */
    onFormOpen: (ClipboardTab, Boolean) -> Unit = { _, _ -> },
    /** Whether recent gallery photos are included in the screenshot feed. */
    galleryPhotosEnabled: Boolean = false,
    /** 点击面板内按钮、标签与记录时的按键音与振动反馈。 */
    onFeedback: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val appContext = LocalContext.current.applicationContext
    val speaker = remember(appContext) { AppSpeech.get(appContext) }
    // 正在朗读的剪贴板记录（它的 key）；别处的朗读或没在读为 null。
    var speakingKey by remember(speaker) { mutableStateOf(speaker.speaking?.takeIf { it.source == SpeechSource.CLIPBOARD }?.tag) }
    DisposableEffect(speaker) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val listening = speaker.listen {
            main.post { speakingKey = speaker.speaking?.takeIf { it.source == SpeechSource.CLIPBOARD }?.tag }
        }
        onDispose { listening.close() }
    }
    val tabs = remember(groups) { clipboardTabs(groups) }
    // 只剩全部/收藏：旧分类/分组的 tabKey 找不到就回全部；图片入口也开全部（图片都在全部里）。
    var chosenTab by remember(initialImages) { mutableStateOf<ClipboardTab>(
        tabs.firstOrNull { it.key == (initialTabKey ?: initialPosition?.tabKey) }
            ?: ClipboardTab.Category(ClipboardFilter.ALL)) }
    var manuallyChosen by remember(initialImages) { mutableStateOf(false) }
    fun chooseTab(item: ClipboardTab) {
        manuallyChosen = true
        chosenTab = item
    }
    // A renamed group keeps its tab; a deleted group or hidden category falls back to 全部.
    val tab = tabs.resolve(chosenTab)
    var menu by remember { mutableStateOf(false) }
    var moreAnchor by remember { mutableStateOf(ClipboardMenuAnchor()) }
    var deleteAnchor by remember { mutableStateOf(ClipboardMenuAnchor()) }
    val boardCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val recordsCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val moreBounds = remember { arrayOf(Rect.Zero) }
    val deleteBounds = remember { arrayOf(Rect.Zero) }
    // Each record's drawn bounds, so the long-press highlight is exactly the card (grid cell offsets
    // leave out the grid's content padding).
    val cardBounds = remember { mutableMapOf<String, Rect>() }
    // Deleted records leave at once. Unpinning them first would move a pin into recent history before
    // the delete lands, and the grid would scroll after it.
    var removing by remember { mutableStateOf(emptySet<String>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var selecting by remember { mutableStateOf(false) }
    // Kept passwords the user chose to see (#95); hidden again when the board closes.
    var revealed by remember { mutableStateOf(emptySet<String>()) }
    // 本次打开刚粘贴过的记录（key → 粘贴时刻）：列表立刻按这个时刻重排到最前，
    // 不等数据库回流；关面板时也不再存旧锚点，重开从头看第一条（刚粘贴的那条）。
    var pasteTimes by remember { mutableStateOf(emptyMap<String, Long>()) }
    // 用状态对象本身而不是委托值：粘贴后立刻关面板时可能还没重组，
    // onDispose 里直读 .value 才能拿到刚置的 true，不误存旧锚点。
    val pastedThisOpen = remember { mutableStateOf(false) }
    var itemMenu by remember { mutableStateOf<ClipboardItemMenuAnchor?>(null) }
    var menuReturnKey by remember { mutableStateOf<String?>(null) }
    var menuReturnNonce by remember { mutableStateOf(0) }
    // The 分组 choice opened from a record's menu, in the same place.
    var groupMenu by remember { mutableStateOf<ClipboardItemMenuAnchor?>(null) }
    // Physical-keyboard focus inside an open record menu or confirmation, and its entries.
    var menuFocus by remember { mutableStateOf(0) }
    val keyboardMenuEntries = remember { arrayOf<List<com.kingzcheung.xime.ui.common.CompactActionMenuEntry>>(emptyList()) }
    var deleting by remember { mutableStateOf<List<ClipboardCard>?>(null) }
    // True while the delete confirmation is the "clear all unfixed" one.
    var clearingAll by remember { mutableStateOf(false) }
    // The category whose unfixed records the delete confirmation clears (「清空「电话」」), or null.
    var clearingCategory by remember { mutableStateOf<ClipboardFilter?>(null) }
    // 确认框不管从哪条路关掉（返回键、实体键盘取消、面板收起），清空的范围都跟着作废；不然下一次删单条会按
    // 「清空未固定」「清空这一类」去删一大片。删单条、删多选的入口也各自先清掉。
    LaunchedEffect(deleting == null) { if (deleting == null) { clearingAll = false; clearingCategory = null } }
    val all = remember(textItems, images, removing, pasteTimes) {
        clipboardCardsWithPasteTimes(textItems, images, ClipboardFilter.ALL, pasteTimes)
            .filterNot { it.key in removing }
    }
    LaunchedEffect(textItems, images) {
        if (removing.isNotEmpty()) removing = removing.intersect(
            clipboardCards(textItems, images, ClipboardFilter.ALL).mapTo(mutableSetOf()) { it.key })
    }
    // 全部里所有记录都能找到：图片一张一行混在文字里按使用时间排，不限张数、不横排。
    val cards = remember(all, tab, groups, pins) {
        all.filter { clipboardMatches(it, tab, groups, pins) }
    }
    // 等数据库列表带回这次复制，再决定是否恢复旧分类。主动点选的分类和专用入口优先。
    val newCopy = remember(newCopyAt, textItems) {
        newCopyAt?.let { at -> textItems.firstOrNull { it.timestamp == at && !it.sensitive && !it.isKept } }
    }
    val latestKey = newCopy?.let { ClipboardCard.Text(it).key }
    LaunchedEffect(newCopy, tab.key) {
        val card = ClipboardCard.Text(newCopy ?: return@LaunchedEffect)
        if (!clipboardMatches(card, tab, groups)) {
            // 当前主动浏览别的分类时不抢位置，留到下次普通打开再定位。
            if (initialPosition == null || manuallyChosen || selecting) return@LaunchedEffect
            chosenTab = tabs.first() // 全部
        }
    }
    val keyboard = LocalClipboardKeyboardNavigation.current
    var focusedKey by remember(keyboard?.active, tab.key) { mutableStateOf<String?>(null) }
    // Switching categories or photo feeds must discard outgoing lazy item animations.
    // Keep the list alive for ordinary history updates (paste-to-top animates in place).
    val listState = key(tab.key, searchQuery, photoAccess, galleryPhotosEnabled) {
        rememberLazyListState()
    }
    // Near the end of what is loaded, read the next page of older history (again after each page
    // arrives, so a sparse category keeps filling until the whole history is read).
    val nearEnd by remember(listState) { derivedStateOf {
        val info = listState.layoutInfo
        info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 30
    } }
    LaunchedEffect(listState, nearEnd, textItems.size) { if (nearEnd) onLoadMore() }
    val scope = rememberCoroutineScope()
    fun menuPosition(anchorInRoot: Rect, preferSide: Boolean): ClipboardMenuAnchor {
        val boardOrigin = boardCoordinates[0]?.boundsInRoot()?.topLeft ?: Offset.Zero
        val records = recordsCoordinates[0]?.boundsInRoot() ?: Rect.Zero
        val visible = listState.layoutInfo.visibleItemsInfo.mapNotNull { cell ->
            if (all.none { it.key == cell.key }) return@mapNotNull null
            val rect = Rect(records.left, records.top + cell.offset,
                records.right, records.top + cell.offset + cell.size)
                .intersect(records)
            rect.takeIf { it.width > 0 && it.height > 0 }?.translate(-boardOrigin)
        }
        return ClipboardMenuAnchor(anchorInRoot.translate(-boardOrigin), visible, preferSide)
    }
    /**
     * 刚粘贴一条：立刻记下粘贴时刻让它重排到第一行（不等数据库回流），滚回列表头，
     * 并标记本次打开粘贴过——关面板时不再存旧锚点，重开从头看。文字/图片/片段都走这里。
     */
    fun notePasted(key: String) {
        pastedThisOpen.value = true
        pasteTimes = pasteTimes + (key to System.currentTimeMillis())
        scope.launch { runCatching { listState.scrollToItem(0) } }
    }
    fun pasteCard(card: ClipboardCard) {
        notePasted(card.key)
        when (card) {
            is ClipboardCard.Text -> onSelectText(card.item.text, card.item.id)
            is ClipboardCard.Image -> onSelectImage(card.item)
        }
    }
    LaunchedEffect(cards) {
        selected = selected.intersect(cards.mapTo(mutableSetOf()) { it.key })
    }
    LaunchedEffect(all, tab.key, failure) {
        // Anchors capture the visible grid at opening time. A background copy/update
        // can move a surviving record too; do not keep an obsolete source rectangle.
        menu = false; itemMenu = null; groupMenu = null; deleting = null
    }
    // A group keeps its records (never cleared or trimmed with history) without fixing them.
    fun assignGroup(keys: Set<String>, groupId: String?) = onAssignGroup(keys, groupId)
    val addPinned = onAddPinned?.let { add -> { onFormOpen(tab, true); add() } }
    val editText = onEditText?.let { edit -> { id: Long, text: String, code: String -> onFormOpen(tab, false); edit(id, text, code) } }
    DisposableEffect(keyboard) { onDispose { keyboard?.attach(null) } }
    CompositionLocalProvider(LocalClipboardFeedback provides onFeedback) {
    BoxWithConstraints(modifier.fillMaxSize().keyboardPanelBackground(colors.surface).testTag("clipboard-board")
        .onGloballyPositioned { boardCoordinates[0] = it }) {
        val menuDensity = LocalDensity.current
        LaunchedEffect(constraints.maxWidth, constraints.maxHeight, menuDensity.density, menuDensity.fontScale) {
            // The source rectangles are opening-time snapshots. Resizing must not reuse stale anchors.
            menu = false; itemMenu = null; groupMenu = null; deleting = null
        }
        val compactControls = maxWidth.value / LocalDensity.current.fontScale < 360f
        // 真列表：全部/收藏都是一行一条、纯按使用时间排，没有收藏分栏、没有图片横排。
        val visibleCards = cards
        fun visibleCell(key: String) = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        val focused = focusedKey?.takeIf { key -> visibleCards.any { it.key == key } }
            ?: visibleCards.firstOrNull()?.key
        val showScreenshotAccess = screenshotAccess && searchQuery == null &&
            (tab as? ClipboardTab.Category)?.filter == ClipboardFilter.ALL
        val listKeys = remember(cards, failure != null, full, incognito, showScreenshotAccess, selecting) {
            buildList {
                if (incognito) add("incognito")
                if (full) add("full")
                if (failure != null) add("failure")
                if (showScreenshotAccess) add("screenshot-access")
                if (selecting && cards.isNotEmpty()) add("select-all")
                addAll(cards.map { it.key })
            }
        }
        // 换分类本身就会新建 listState。只在第一次打开时按记录而非旧序号定位，避免新复制的内容顶走原位。
        var pending by remember { mutableStateOf(initialPosition) }
        LaunchedEffect(listState, listKeys, unpinnedTextTotal, textItems.size, keyboard?.active) {
            val saved = pending ?: return@LaunchedEffect
            if (saved.tabKey != tab.key || keyboard?.active == true || searchQuery != null || listState.isScrollInProgress) {
                pending = null
                return@LaunchedEffect
            }
            if (saved.anchor != null && saved.anchor !in listKeys &&
                textItems.count { !it.isPinned && !it.grouped } < minOf(saved.historySize, unpinnedTextTotal)) return@LaunchedEffect
            val index = saved.indexIn(listKeys)
            if (index >= 0 && (index > 0 || saved.offset > 0)) listState.scrollToItem(index, saved.offset)
            pending = null
        }
        // 位置恢复完成、卡片实际可见才算看过。停留在旧记录又收起时，下次仍能跳到新复制。
        val latestVisible by remember(listState, latestKey) { derivedStateOf {
            latestKey != null && listState.layoutInfo.visibleItemsInfo.any { it.key == latestKey }
        } }
        LaunchedEffect(pending, newCopy, latestVisible) {
            if (pending == null && latestVisible && newCopy != null) onCopyLocated(newCopy.timestamp)
        }
        // 新复制插到列表头时 LazyColumn 按 key 锚定旧首行，视口不会自己跟到新条目；
        // 没在恢复旧位置、用户没主动切分类/多选时，滚到新复制那一行定位给用户看。
        LaunchedEffect(pending, latestKey, tab.key) {
            if (pending != null || latestKey == null || manuallyChosen || selecting) return@LaunchedEffect
            if ((tab as? ClipboardTab.Category)?.filter != ClipboardFilter.ALL) return@LaunchedEffect
            val index = listKeys.indexOf(latestKey)
            if (index >= 0) runCatching { listState.scrollToItem(index) }
        }
        val savePosition by rememberUpdatedState(onRememberPosition)
        val currentItems by rememberUpdatedState(textItems)
        DisposableEffect(listState) {
            onDispose {
                val save = savePosition
                // 刚粘贴过：不存旧锚点（manager 那边也已清），重开从头第一行就是刚粘贴的。
                if (save != null && pending == null && !pastedThisOpen.value) {
                    val index = listState.firstVisibleItemIndex
                    val offset = listState.firstVisibleItemScrollOffset
                    val anchor = if (index == 0 && offset == 0) null else
                        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key as? String
                    save(ClipboardBoardPosition(tab.key, true, anchor, index, offset,
                        if (anchor == null) 0 else currentItems.count { !it.isPinned && !it.grouped }))
                }
            }
        }
        LaunchedEffect(focused, keyboard?.active, listKeys) {
            if (keyboard?.active == true) {
                val index = listKeys.indexOf(focused)
                val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == listKeys.getOrNull(index) }
                if (index >= 0 && (visible == null || visible.offset < listState.layoutInfo.viewportStartOffset ||
                    visible.offset + visible.size > listState.layoutInfo.viewportEndOffset)) listState.scrollToItem(index)
            }
        }
        fun openItemMenu(card: ClipboardCard) {
            val cell = visibleCell(card.key) ?: return
            val region = recordsCoordinates[0]?.boundsInRoot() ?: return
            val bounds = (cardBounds[card.key] ?: Rect(region.left, region.top + cell.offset,
                region.right, region.top + cell.offset + cell.size))
                .intersect(region)
            menuFocus = 0
            itemMenu = ClipboardItemMenuAnchor(card, menuPosition(bounds, true).copy(corner = ClipboardRowCorner))
        }
        SideEffect {
            keyboard?.attach { action ->
                val focusedCard = visibleCards.firstOrNull { it.key == (focusedKey?.takeIf { key -> key in listKeys } ?: focused) }
                // Physical keys: Space opens the record menu, arrows move inside it, Enter runs the
                // highlighted action, Delete asks to delete the record, Esc closes the menu first.
                val openMenu = itemMenu ?: groupMenu
                if (openMenu != null || deleting != null) {
                    val entries = keyboardMenuEntries[0]
                    when (action) {
                        ClipboardNavigation.UP, ClipboardNavigation.LEFT ->
                            menuFocus = (menuFocus - 1).coerceAtLeast(0)
                        ClipboardNavigation.DOWN, ClipboardNavigation.RIGHT ->
                            menuFocus = (menuFocus + 1).coerceAtMost((entries.size - 1).coerceAtLeast(0))
                        ClipboardNavigation.CONFIRM -> entries.getOrNull(menuFocus)?.takeIf { it.enabled }?.let { entry ->
                            itemMenu = null; groupMenu = null; deleting = null; menuFocus = 0; entry.onClick()
                        }
                        ClipboardNavigation.CANCEL -> { itemMenu = null; groupMenu = null; deleting = null }
                        else -> Unit
                    }
                    return@attach true
                }
                if (menu && action == ClipboardNavigation.CANCEL) { menu = false; return@attach true }
                if (!menu && !selecting && action == ClipboardNavigation.MENU) {
                    focusedCard?.let { card -> openItemMenu(card) }
                    return@attach true
                }
                if (!menu && !selecting && action == ClipboardNavigation.DELETE) {
                    focusedCard?.let { card ->
                        val cell = visibleCell(card.key)
                        val region = recordsCoordinates[0]?.boundsInRoot()
                        if (cell != null && region != null) {
                            deleteAnchor = menuPosition(Rect(region.left, region.top + cell.offset,
                                region.right, region.top + cell.offset + cell.size)
                                .intersect(region), true)
                            menuFocus = 0
                            clearingAll = false; clearingCategory = null; deleting = listOf(card)
                        }
                    }
                    return@attach true
                }
                if (!menu && !selecting && itemMenu == null && groupMenu == null && deleting == null) {
                    if (action == ClipboardNavigation.CONFIRM) {
                        visibleCards.firstOrNull { it.key == (focusedKey?.takeIf { key -> key in listKeys } ?: focused) }?.let { card ->
                            // 实体键盘确认同双击：带 id 粘贴置顶，播报由上屏反馈承担。
                            pasteCard(card)
                            keyboard.close()
                        }
                    } else {
                        focusedKey = nextClipboardKey(visibleCards.map { it.key }, focusedKey?.takeIf { it in listKeys } ?: focused, action, 1,
                            listState.layoutInfo.visibleItemsInfo.map { ClipboardCell(it.key.toString(),
                                0, it.offset, 100, it.size) })
                    }
                }
                false
            }
        }

        Column(Modifier.fillMaxSize()) {
            if (showControls) Row(Modifier.fillMaxWidth().clipboardPanelExpandGesture()
                .testTag("clipboard-controls").padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    CompactClipboardAction(Icons.Default.Close, "退出多选", {
                        selecting = false
                        selected = emptySet()
                    }, "clipboard-exit-selection")
                    // 全选圈在列表头一行（下面的 select-all），「已选」靠后放。
                    Spacer(Modifier.weight(1f))
                    Text("已选 ${selected.size}", color = colors.onSurface,
                        fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp)
                            .testTag("clipboard-selected-count"))
                    val unfavorite = selected.isNotEmpty() && selected.all { it in pins }
                    CompactClipboardAction(if (unfavorite) Icons.Default.StarBorder else Icons.Default.Star,
                        if (unfavorite) "取消收藏所选" else "收藏所选", {
                        onPinsChange(if (unfavorite) pins - selected else pins + selected)
                        if (unfavorite) {
                            val grouped = selected.filter { it in groups.members }.toSet()
                            if (grouped.isNotEmpty()) onAssignGroup(grouped, null)
                        }
                        selecting = false
                        selected = emptySet()
                    }, "clipboard-pin", enabled = selected.isNotEmpty(),
                        label = if (compactControls) null else if (unfavorite) "取消收藏" else "收藏")
                    CompactClipboardAction(Icons.Default.DeleteOutline, "删除所选",
                        { deleteAnchor = menuPosition(deleteBounds[0], false); clearingAll = false; clearingCategory = null; deleting = cards.filter { it.key in selected } }, "clipboard-delete",
                        enabled = selected.isNotEmpty(), label = if (compactControls) null else "删除",
                        modifier = Modifier.onGloballyPositioned { deleteBounds[0] = it.boundsInRoot() })
                } else {
                    // 保留深处的阅读位置，也能一步回到最新记录。
                    val latestIndex = remember(listKeys, latestKey) { latestKey?.let(listKeys::indexOf) ?: -1 }
                    if (latestIndex >= 0 && !latestVisible && pending == null && searchQuery == null) {
                        CompactClipboardAction(Icons.Default.VerticalAlignTop, "查看刚复制的内容", {
                            pending = null
                            scope.launch { listState.scrollToItem(latestIndex) }
                        }, "clipboard-latest", label = "最新")
                    }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        searchQuery?.takeIf { searchChip }?.let { query ->
                            CompactClipboardFilter("🔍 $query ✕", true, onClearSearch,
                                Modifier.testTag("clipboard-search-chip"))
                        }
                        tabs.forEach { item ->
                            CompactClipboardFilter(item.label, tab.key == item.key, { chooseTab(item) },
                                Modifier.testTag("clipboard-filter:${item.key}"))
                        }
                    }
                    onOpenSearch?.let {
                        CompactClipboardAction(Icons.Default.Search, "搜索剪贴板", it, "clipboard-search")
                    }
                    addPinned?.let {
                        CompactClipboardAction(Icons.Default.Add, "新增收藏内容", it, "clipboard-add-pinned")
                    }
                    CompactClipboardAction(Icons.Default.MoreHoriz, "更多操作", {
                        moreAnchor = menuPosition(moreBounds[0], false); menu = !menu
                    }, "clipboard-more", modifier = Modifier.onGloballyPositioned { moreBounds[0] = it.boundsInRoot() })
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().testTag("clipboard-records-region")
                .onGloballyPositioned { recordsCoordinates[0] = it }
                .clipboardPanelCollapseGesture(!selecting && !menu && itemMenu == null && groupMenu == null && deleting == null) {
                    !listState.canScrollBackward
                }
                .clipboardCategorySwipe(!selecting && !menu && itemMenu == null && groupMenu == null && deleting == null) { delta ->
                    chooseTab(tabs.afterSwipe(tab, delta))
                }) {
                val density = LocalDensity.current
                val screenReader = LocalScreenReaderTyping.current
                val firstCard = visibleCards.firstOrNull()
                @Composable
                fun RecordRow(card: ClipboardCard, modifier: Modifier) {
                    val chosen = card.key in selected
                    val rowDensity = if (cardTextPercent == 100) density
                        else androidx.compose.ui.unit.Density(density.density, density.fontScale * cardTextPercent / 100f)
                    androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides rowDensity) {
                    ClipboardRecordRow(card = card, chosen = chosen, rowHeight = clipboardRowHeight(cardTextPercent),
                        favorite = card.key in pins || card.key in groups.members ||
                            (card is ClipboardCard.Text && card.item.isKept),
                        masked = card is ClipboardCard.Text && card.item.sensitive && card.key !in revealed,
                        selecting = selecting, keyboardFocused = keyboard?.active == true && card.key == focused,
                        autoFocusKey = if (screenReader && !selecting && card.key == menuReturnKey) "return:$menuReturnNonce:${card.key}" else if (screenReader && !selecting && card.key == firstCard?.key) "${tab.key}:${card.key}" else null,
                        modifier = modifier.onGloballyPositioned { cardBounds[card.key] = it.boundsInRoot() },
                        onClick = {
                            focusedKey = card.key
                            if (selecting) selected = if (chosen) selected - card.key else selected + card.key
                            else pasteCard(card)
                        }, onLongClick = {
                            if (selecting) {
                                selected = if (chosen) selected - card.key else selected + card.key
                            } else openItemMenu(card)
                        })
                    }
                }
                // 打开剪贴板/切分类：第一行原生锚点自己请求读屏焦点（见 ClipboardFocusAnchorView），
                // 标签与功能按钮不抢初始焦点；空列表锚点落空提示。
                // A different category or photo feed must own a different lazy composition.
                // Merely clearing records does not immediately clear fade-out item layers.
                key(tab.key, searchQuery, photoAccess, galleryPhotosEnabled) {
                    LazyColumn(Modifier.fillMaxSize().testTag("clipboard-records"),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (incognito) item(key = "incognito") {
                        ClipboardIncognitoNotice(onIncognitoOff)
                    }
                    if (full) item(key = "full") {
                        Text("收藏的记录占满了剪贴板，新复制的内容存不下。删掉一些后恢复。",
                            Modifier.padding(horizontal = 4.dp, vertical = 6.dp).testTag("clipboard-full"),
                            color = colors.error, fontSize = 13.sp)
                    }
                    if (failure != null) item(key = "failure") {
                        ClipboardImageFailureNotice(failure, onSystemPaste, onShare, onDismissFailure)
                    }
                    if (showScreenshotAccess) item(key = "screenshot-access") {
                        ClipboardScreenshotAccessNotice(onAllowScreenshots, onHideScreenshots)
                    }
                    if (cards.isEmpty()) item(key = "empty") {
                      Box {
                        Text(if (searchQuery != null) "没有找到「$searchQuery」"
                            else if ((tab as? ClipboardTab.Category)?.filter == ClipboardFilter.FAVORITES)
                                "收藏里还没有内容。长按一条记录选「收藏」，或点 + 新增。"
                            else "暂无剪贴板记录，复制后会显示在这里。",
                            Modifier.padding(vertical = 24.dp)
                                .clearAndSetSemantics { }
                                .testTag("clipboard-empty"),
                            color = colors.onSurfaceVariant, fontSize = 14.sp)
                        if (screenReader && !selecting) {
                            val emptyLabel = if (searchQuery != null) "没有找到「$searchQuery」"
                                else if ((tab as? ClipboardTab.Category)?.filter == ClipboardFilter.FAVORITES)
                                    "收藏里还没有内容。长按一条记录选「收藏」，或点 + 新增。"
                                else "暂无剪贴板记录，复制后会显示在这里。"
                            AndroidView(factory = { ClipboardFocusAnchorView(it) },
                                update = { it.bind("${tab.key}:empty", emptyLabel, null, null) },
                                modifier = Modifier.matchParentSize().testTag("clipboard-empty-anchor"))
                        }
                      }
                    }
                    if (selecting && cards.isNotEmpty()) item(key = "select-all") {
                        val section = cards.mapTo(mutableSetOf()) { it.key }
                        val allChosen = selected.containsAll(section)
                        ClipboardSectionSelectAll(
                            label = "全选 ${section.size}",
                            all = allChosen, tag = "clipboard-select-all",
                            modifier = Modifier.animateItem(placementSpec = keyboardPanelMotion(true))) {
                            selected = toggleClipboardSection(selected, section)
                        }
                    }
                    items(cards, key = { it.key }) { card ->
                        RecordRow(card,
                            // 粘贴置顶/新复制时行滑到新位置；删除淡出。同一列表不换 composition。
                            // 第一行盖原生焦点锚点（见 ClipboardFocusAnchorView），
                            // 焦点、标签、点击同一真实 View，直接双击粘贴。
                            modifier = Modifier.animateItem(
                                fadeInSpec = keyboardPanelMotion(true),
                                placementSpec = keyboardPanelMotion(true),
                                fadeOutSpec = keyboardPanelMotion(false)))
                    }
                    }
                }
            }
            // 第33版读屏：剪贴板/常用语返回统一底行最右，宽 2/15=13.3%、高 52dp，键面朗读「返回」。
            if (LocalScreenReaderTyping.current) Row(Modifier.fillMaxWidth().height(52.dp)) {
                Spacer(Modifier.weight(13f))
                Box(Modifier.weight(2f).fillMaxHeight()
                    .background(colors.surfaceVariant)
                    .screenReaderLift("返回", { onFeedback?.invoke(); onBack() })
                    .clickable { onFeedback?.invoke(); onBack() }
                    .testTag("clipboard-back"),
                    contentAlignment = Alignment.Center) {
                    Text("返回", color = colors.onSurface, fontSize = 16.sp)
                }
            }
        }
        itemMenu?.let { anchor ->
            val card = anchor.card
            val boardView = LocalView.current
            // 片段收进长按菜单（第二十九版）：拆法只看前 1000 字、几毫秒，菜单打开时算一次记住。
            val snippets = remember(card) {
                (card as? ClipboardCard.Text)?.takeIf { !it.item.sensitive && onSelectPart != null }
                    ?.let { com.kingzcheung.xime.clipboard.ClipboardSnippets.of(it.item.text) }.orEmpty()
            }
            val favorite = card.key in pins || card.key in groups.members ||
                (card is ClipboardCard.Text && card.item.isKept)
            val actions = buildList {
                // 收藏只作标记：收藏/取消收藏不改变它在时间序里的位置（粘贴才置顶）。
                add(LongPressMenuEntry(if (favorite) Icons.Default.StarBorder else Icons.Default.Star,
                    if (favorite) "取消收藏" else "收藏", tag = "clipboard-item-favorite") {
                    if (favorite) {
                        onPinsChange(pins - card.key)
                        if (card.key in groups.members) onAssignGroup(setOf(card.key), null)
                    } else onPinsChange(pins + card.key)
                })
                // 删除放在第二个（#414：最常用，放最底下要滑才看得到；点了还有确认）。
                add(LongPressMenuEntry(Icons.Default.DeleteOutline, "删除", colors.error) {
                    deleteAnchor = anchor.position; clearingAll = false; clearingCategory = null; deleting = listOf(card)
                })
                if (onManageGroups != null) {
                    add(LongPressMenuEntry(Icons.Default.Folder, groups.groupOf(card.key)?.let { "分组：${it.name}" } ?: "分组",
                        tag = "clipboard-item-group") { menuFocus = 0; groupMenu = anchor })
                }
                if (card is ClipboardCard.Text && card.item.sensitive) {
                    // A kept password: no 分词/片段/朗读 (its pieces would be ordinary records), shown only on request.
                    val shown = card.key in revealed
                    add(LongPressMenuEntry(if (shown) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        if (shown) "隐藏" else "显示", tag = "clipboard-item-reveal") {
                        revealed = if (shown) revealed - card.key else revealed + card.key
                    })
                    // Ordinary text hidden by mistake (user 11-09): back to an ordinary record, kept past the hour.
                    add(LongPressMenuEntry(Icons.Default.NoEncryption, "不是密码", tag = "clipboard-item-not-password") {
                        revealed = revealed - card.key
                        ClipboardManager.getInstance(appContext).markNotSensitive(card.item.id, card.item.text)
                    })
                } else if (card is ClipboardCard.Text) {
                    // 朗读走全应用共用的系统 TTS 入口；正在读这一条时变成「停止朗读」。
                    val reading = speakingKey == card.key
                    add(LongPressMenuEntry(if (reading) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                        if (reading) "停止朗读" else "朗读", tag = "clipboard-item-speak") {
                        if (reading) speaker.stop(SpeechSource.CLIPBOARD)
                        else AppSpeech.speakForUser(appContext, SpeechRequest(card.item.text, SpeechSource.CLIPBOARD, tag = card.key))
                    })
                    editText?.let { edit -> add(LongPressMenuEntry(Icons.Default.Edit, "编辑") {
                        edit(card.item.id, card.item.text, card.item.code)
                    }) }
                    add(LongPressMenuEntry(Icons.Default.ContentCut, "分词") { onSplit(card.item.text, card.item.id) })
                    onTranslateText?.let { translate -> add(LongPressMenuEntry(Icons.Default.Translate, "翻译",
                        tag = "clipboard-item-translate") { translate(card.item.text) }) }
                    // 片段逐条列：点一条只上屏那一段，原记录按 id 置顶，播报同整条粘贴。
                    snippets.forEachIndexed { index, part ->
                        add(LongPressMenuEntry(Icons.Default.ContentPaste, "片段：$part",
                            tag = "clipboard-item-snippet:$index") {
                            boardView.announceForAccessibility(clipboardPasteAnnouncement(part))
                            notePasted(card.key)
                            onSelectPart?.invoke(part, card.item.text, card.item.id)
                        })
                    }
                }
                add(LongPressMenuEntry(Icons.Default.DoneAll, "多选") {
                    selecting = true; selected = setOf(card.key)
                })
            }
            keyboardMenuEntries[0] = actions
            val srMenu = LocalScreenReaderTyping.current
            LongPressMenuOverlay(anchor.position.bounds, anchor.position.occupied,
                onDismiss = { itemMenu = null }, menuItems = actions, highlightCorner = anchor.position.corner,
                announceOpen = if (srMenu) "菜单已打开，第一项：${actions.firstOrNull()?.label.orEmpty()}" else null,
                focusFirst = srMenu,
                onScrimDismiss = {
                    itemMenu = null
                    if (srMenu) {
                        boardView.announceForAccessibility("菜单已关闭")
                        menuReturnKey = card.key; menuReturnNonce++
                    }
                },
                focusedIndex = menuFocus.takeIf { keyboard?.active == true })
        }
        groupMenu?.let { anchor ->
            val boardView = LocalView.current
            val key = anchor.card.key
            val current = groups.groupOf(key)?.id
            val actions = buildList {
                groups.groups.forEach { group ->
                    add(LongPressMenuEntry(if (group.id == current) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        group.name, tag = "clipboard-group:${group.id}") { assignGroup(setOf(key), group.id) })
                }
                if (current != null) add(LongPressMenuEntry(Icons.Default.Close, "移出分组", tag = "clipboard-group-leave") {
                    assignGroup(setOf(key), null)
                })
                onManageGroups?.let { manage ->
                    // No group yet: the group made on the settings page takes this record (tablet 11-05).
                    val creating = groups.groups.isEmpty()
                    add(LongPressMenuEntry(if (creating) Icons.Default.Add else Icons.Default.Settings,
                        if (creating) "新建分组" else "管理分组", tag = "clipboard-group-manage") {
                        manage(key.takeIf { creating })
                    })
                }
            }
            keyboardMenuEntries[0] = actions
            val srGroupMenu = LocalScreenReaderTyping.current
            LongPressMenuOverlay(anchor.position.bounds, anchor.position.occupied,
                onDismiss = { groupMenu = null }, menuItems = actions, title = "放入分组",
                highlightCorner = anchor.position.corner, tag = "clipboard-group-menu",
                announceOpen = if (srGroupMenu) "菜单已打开，第一项：${actions.firstOrNull()?.label.orEmpty()}" else null,
                focusFirst = srGroupMenu,
                onScrimDismiss = {
                    groupMenu = null
                    if (srGroupMenu) {
                        boardView.announceForAccessibility("菜单已关闭")
                        menuReturnKey = key; menuReturnNonce++
                    }
                },
                focusedIndex = menuFocus.takeIf { keyboard?.active == true })
        }
        if (menu) {
            val actions = buildList {
                add(CompactActionMenuEntry(Icons.Default.DoneAll, "多选", enabled = cards.isNotEmpty(), tag = "clipboard-select") {
                    selecting = true; selected = emptySet()
                })
                // 「新增固定内容」顶栏已有 + 按钮，菜单里不再重复一条（12-07 菜单走查）。
                add(CompactActionMenuEntry(Icons.Default.Image, "添加图片", tag = "clipboard-pick", onClick = onPick))
                onPhotoAccess?.let { action -> add(CompactActionMenuEntry(Icons.Default.PhotoLibrary,
                    if (photoAccess) "关闭最近截图" else "启用最近截图", tag = "clipboard-photos", onClick = action)) }
                onPullRemote?.let { action -> add(CompactActionMenuEntry(Icons.Default.Sync, "同步", tag = "clipboard-sync", onClick = action)) }
                onManageGroups?.let { action -> add(CompactActionMenuEntry(Icons.Default.Folder, "管理分组",
                    tag = "clipboard-manage-groups") { action(null) }) }
                onOpenSettings?.let { action -> add(CompactActionMenuEntry(Icons.Default.Settings, "剪贴板设置",
                    tag = "clipboard-settings", onClick = action)) }
                closeAfterPaste?.let { on -> add(CompactActionMenuEntry(
                    if (on) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, "上屏后自动关闭剪贴板",
                    tag = "clipboard-close-after-paste") { onCloseAfterPasteChange(!on) }) }
                // Records in a group stay, like fixed ones.
                // 在「电话」「邮箱」这类分类里，清空只清这一类（群友 12-13：只想删「电话」下面的）；
                // 在「全部」「未分类」和自建分组里照旧是清空所有没固定的。
                val category = (tab as? ClipboardTab.Category)?.filter?.takeIf { it.clearable }
                val inFavorites = (tab as? ClipboardTab.Category)?.filter == ClipboardFilter.FAVORITES
                if (category != null) {
                    val unfixed = cards.filterNot { it.key in pins || it.key in groups.members }
                    // 历史分页读：读到的里面没有，没读到的页里可能还有。
                    val moreUnread = category != ClipboardFilter.IMAGE && unpinnedTextTotal >
                        textItems.count { !it.isPinned && !it.grouped }
                    add(CompactActionMenuEntry(Icons.Default.DeleteOutline, "清空「${category.label}」", colors.error,
                        enabled = unfixed.isNotEmpty() || moreUnread, tag = "clipboard-clear-category") {
                        deleteAnchor = moreAnchor; clearingAll = false; clearingCategory = category
                        deleting = unfixed
                    })
                } else if (!inFavorites) {
                    add(CompactActionMenuEntry(Icons.Default.DeleteOutline, "清空未收藏", colors.error,
                        enabled = all.any { it.key !in pins && it.key !in groups.members }, tag = "clipboard-clear") {
                        deleteAnchor = moreAnchor; clearingAll = onClearUnpinned != null; clearingCategory = null
                        deleting = all.filterNot { it.key in pins || it.key in groups.members }
                    })
                }
                add(CompactActionMenuEntry(Icons.Default.Close, "关闭菜单", tag = "clipboard-close-menu") {})
            }
            // 「…」菜单固定在按钮下方靠右（#414）：不再绕开当时看得到的记录找空位，记录一变位置就跟着变。
            CompactActionMenu(moreAnchor.bounds, actions, onDismiss = { menu = false },
                occupiedBounds = emptyList(), preferSide = false, minWidthFraction = 0.5f, tag = "clipboard-more-menu",
                surfaceTag = "clipboard-board-action-card")
        }
        deleting?.let { records ->
            val imageCount = records.count { it is ClipboardCard.Image }
            val category = clearingCategory
            val loadedText = records.size - imageCount
            // 清空一类：整个历史里这一类有几条（没读进面板的页也算），数出来之前先说读到的。
            val categoryText by produceState(loadedText, category, records) {
                if (category != null && countCategory != null) value = maxOf(loadedText, countCategory(category))
            }
            // Clearing all counts the whole unfixed history, including pages not read yet.
            val textCount = when {
                category != null -> categoryText
                clearingAll && unpinnedTextTotal >= 0 -> unpinnedTextTotal
                else -> loadedText
            }
            val where = category?.let { "「${it.label}」里" }.orEmpty()
            val title = when {
                imageCount == 0 -> "删除${where} $textCount 条文本记录？"
                textCount == 0 -> "删除${where} $imageCount 条图片记录？"
                else -> "删除${where} $textCount 条文本和 $imageCount 条图片记录？"
            }
            val actions = listOf(
                CompactActionMenuEntry(Icons.Default.DeleteOutline, "删除", colors.error, tag = "clipboard-confirm-delete") {
                    val clearAll = clearingAll && onClearUnpinned != null
                    val clearCategory = clearingCategory?.takeIf { onClearCategory != null }
                    clearingAll = false; clearingCategory = null
                    val keys = records.mapTo(mutableSetOf()) { it.key }
                    removing = removing + keys
                    when {
                        clearCategory != null -> onClearCategory?.invoke(clearCategory, records)
                        clearAll -> onClearUnpinned?.invoke(records)
                        else -> onRemove(records)
                    }
                    onPinsChange(pins - keys)
                    // A deleted record leaves its group.
                    keys.filter { it in groups.members }.takeIf { it.isNotEmpty() }?.let { onAssignGroup(it.toSet(), null) }
                    selected = emptySet(); selecting = false
                },
                CompactActionMenuEntry(Icons.Default.Close, "取消", tag = "clipboard-cancel-delete") {},
            )
            // Same anchored card as the record actions, in the same place, at full touch size.
            if (itemMenu == null) keyboardMenuEntries[0] = actions
            LongPressMenuOverlay(deleteAnchor.bounds, deleteAnchor.occupied,
                onDismiss = { deleting = null; clearingAll = false; clearingCategory = null },
                menuItems = actions, title = title, focusedIndex = menuFocus.takeIf { keyboard?.active == true },
                highlightCorner = deleteAnchor.corner,
                message = listOfNotNull(
                    "收藏的保留，删除后无法恢复。".takeIf { category != null },
                    "只移除剪贴板记录，保留原始图片。".takeIf { imageCount > 0 },
                ).joinToString("").ifEmpty { null },
                tag = "clipboard-delete-menu", surfaceTag = "clipboard-board-action-card")
        }
    }
    }
}

@Composable
private fun CompactClipboardFilter(label: String, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalKeyboardInputPreferences.current.frostedGlass
    val feedback = LocalClipboardFeedback.current
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(isSelected) {
        if (isSelected) {
            // 重新打开时分类栏可能尚未测量，等首帧后再让靠右的当前分组露出来。
            withFrameNanos { }
            bringIntoView.bringIntoView()
        }
    }
    Box(modifier.bringIntoViewRequester(bringIntoView).heightIn(min = PanelCategoryHeight).clip(RoundedCornerShape(6.dp))
        .background(if (isSelected) frostedKeyColor(colors.secondaryContainer, colors.onSurface, glass) else Color.Transparent)
        // 摸到念标签名，当前选中念「已选中」；双击走同一节点的可点动作切换（天坦读屏无障碍动作）。
        // 只留 contentDescription 一份（见 clipboardCategoryAccessibilityLabel）：不设 selected 属性、
        // 不设含标签名的 onClickLabel、子 Text 清语义，防「已选中」和标签名念两遍。
        .semantics(mergeDescendants = true) {
            contentDescription = clipboardCategoryAccessibilityLabel(label, isSelected)
        }
        .clickable(role = Role.Tab) { feedback?.invoke(); onClick() }
        .padding(horizontal = 6.dp, vertical = PanelCategoryVerticalPadding), contentAlignment = Alignment.Center) {
        Text(label, modifier = Modifier.clearAndSetSemantics { },
            color = if (isSelected) colors.onSecondaryContainer else colors.onSurfaceVariant,
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1)
    }
}

/**
 * 真列表的一行（第二十九版）：按字号档定高（见 [clipboardRowHeight]），一行一条，整行一个无障碍节点。
 * 摸到念标签（已收藏先念/长文开头加共X字/敏感只念字数，见 [clipboardCardAccessibilityLabel]），
 * 双击粘贴，长按出菜单（收藏/删除/朗读/编辑/片段/多选）。
 * 行内文字、星标、缩略图都不单独成节点；右端「⋯」只给明眼人点开同一菜单，
 * 用手势接点击且清掉语义，不进读屏节点，读屏不会摸到一个没名字的按钮。
 * 明眼版面：收藏行首金色星标，图片行小缩略图加「图片」字样，长文右端标字数，⋯ 在最右。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipboardRecordRow(
    card: ClipboardCard, chosen: Boolean, selecting: Boolean,
    /** 收藏（固定/原分组/常用语）：行首星标，标签先念「已收藏」，位置仍按使用时间。 */
    favorite: Boolean,
    keyboardFocused: Boolean,
    /** A kept password not asked to be shown: dots instead of its text (#95). */
    masked: Boolean = false,
    /** 本档位字号下的行高；文字已由外层 LocalDensity 放大，行高跟着走。 */
    rowHeight: Dp = ClipboardRowHeight,
    onClick: () -> Unit, onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 打开/切分类自动落焦的第一行 key（分类:记录）；非空时整行盖原生焦点锚点。 */
    autoFocusKey: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalKeyboardInputPreferences.current.frostedGlass
    val feedback = LocalClipboardFeedback.current
    val view = LocalView.current
    val highlighted = chosen || keyboardFocused
    val shape = RoundedCornerShape(ClipboardRowCorner)
    val liquid = com.kingzcheung.xime.ui.theme.LiquidGlass.surfacesOn()
    Box(modifier) {
    Row(Modifier.fillMaxWidth().height(rowHeight)
        .clip(shape)
        .background(frostedKeyColor(if (highlighted) colors.secondaryContainer else clipboardCardColor(),
            colors.onSurface, glass))
        // 黑白主题深色是纯黑底：行不铺灰，靠描边看出边界；选中、键盘焦点 2dp 强调色描边。
        .then(if (!highlighted && liquid) Modifier.liquidGlassEdge(ClipboardRowCorner)
            else Modifier.border(if (highlighted) 2.dp else .5.dp,
                if (highlighted) colors.primary
                else colors.onSurface.copy(alpha = if (colors.surface.isNearBlack()) idleBorderAlpha(colors.surface) else .08f), shape))
        // 整行一个无障碍节点：摸到念内容（标签），双击同一节点直接粘贴上屏，不多一步确认。
        .then(if (autoFocusKey != null) Modifier.clearAndSetSemantics { }
            else Modifier.semantics(mergeDescendants = true) {
                contentDescription = clipboardCardAccessibilityLabel(card, favorite, masked)
                if (keyboardFocused) focused = true
                if (selecting) selected = chosen
            })
        .testTag("clipboard-card:${card.key}")
        .combinedClickable(role = if (selecting) Role.Checkbox else Role.Button,
            onClickLabel = if (selecting) "切换选择" else "粘贴上屏",
            onClick = {
                feedback?.invoke()
                // 先播报再上屏：上屏后按设置可能马上关面板，播报要在面板还在时发出去。
                if (!selecting) view.announceForAccessibility(clipboardPasteAnnouncement(card, masked))
                onClick()
            }, onLongClick = onLongClick,
            onLongClickLabel = if (selecting) "切换选择" else "更多操作")
        .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (selecting) {
            Icon(if (chosen) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                null, Modifier.size(20.dp).clearAndSetSemantics { }
                    .testTag("clipboard-selection:${card.key}"),
                tint = if (chosen) colors.primary else colors.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
        }
        if (favorite) {
            Icon(Icons.Default.Star, null,
                Modifier.size(16.dp).clearAndSetSemantics { }.testTag("clipboard-pin:${card.key}"),
                tint = colors.primary)
            Spacer(Modifier.width(6.dp))
        }
        when (card) {
            is ClipboardCard.Text -> {
                val text = card.item.text
                val count = text.codePointCount(0, text.length)
                Text(if (masked) com.kingzcheung.xime.clipboard.ClipboardLinkChoices.SENSITIVE_MASK
                    else clipboardPreviewText(text).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty(),
                    // 内容已在整行标签里念；子文本再单独成节点会抢读屏焦点、双击落空。
                    Modifier.weight(1f).clearAndSetSemantics { },
                    color = if (highlighted) colors.onSecondaryContainer else colors.onSurface,
                    fontSize = 16.sp, lineHeight = 23.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                if (count > 60) Text("共 $count 字",
                    Modifier.clearAndSetSemantics { }.padding(start = 8.dp),
                    color = colors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
            }
            is ClipboardCard.Image -> {
                AsyncImage(card.item.uri, null,
                    Modifier.size((rowHeight - 12.dp).coerceAtMost(56.dp)).clip(RoundedCornerShape(6.dp)).clearAndSetSemantics { },
                    contentScale = ContentScale.Crop)
                Text(card.item.label.ifBlank { "图片" },
                    Modifier.weight(1f).clearAndSetSemantics { }.padding(start = 10.dp),
                    color = if (highlighted) colors.onSecondaryContainer else colors.onSurface,
                    fontSize = 16.sp, lineHeight = 23.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (!selecting) {
            // 明眼人的「⋯」：点开和长按同一菜单。手势接点击、无语义节点，读屏摸不到它；
            // 长按整行是读屏的更多操作入口，两条路不冲突。
            Box(Modifier.size(36.dp, rowHeight)
                .clearAndSetSemantics { }
                .pointerInput(card.key) {
                    detectTapGestures(onTap = { feedback?.invoke(); onLongClick() })
                },
                contentAlignment = Alignment.Center) {
                Icon(Icons.Default.MoreVert, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
    if (autoFocusKey != null) {
        AndroidView(factory = { ClipboardFocusAnchorView(it) },
            update = { anchor ->
                anchor.bind(autoFocusKey, clipboardCardAccessibilityLabel(card, favorite, masked),
                    activate = {
                        feedback?.invoke()
                        view.announceForAccessibility(clipboardPasteAnnouncement(card, masked))
                        onClick()
                    },
                    longActivate = { onLongClick() })
            },
            modifier = Modifier.matchParentSize().testTag("clipboard-first-anchor"))
    }
    }
}

/** 面板顶栏小按钮：图标加可选文字，整块一个无障碍节点，摸到念动作名。 */
@Composable
private fun CompactClipboardAction(icon: ImageVector, description: String, onClick: () -> Unit, tag: String,
    enabled: Boolean = true, label: String? = null, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else .38f)
    val feedback = LocalClipboardFeedback.current
    Row(modifier.heightIn(min = PanelCategoryHeight).widthIn(min = 28.dp).clip(RoundedCornerShape(6.dp))
        // 只留 contentDescription 一份（用完整的 description，如「删除所选」而非可见短字「删除」）：
        // 图标不带描述、不设同名 onClickLabel、子 Text 清语义，否则合并后同一动作念两三遍。
        .semantics(mergeDescendants = true) { contentDescription = description }
        .testTag(tag).clickable(enabled = enabled, role = Role.Button) { feedback?.invoke(); onClick() }
        .padding(horizontal = 4.dp), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = color)
        if (label != null) Text(label, color = color, fontSize = 12.sp, lineHeight = 18.sp,
            maxLines = 1, modifier = Modifier.clearAndSetSemantics { }.padding(start = 2.dp))
    }
}

/** 多选时列表头一行的全选：圈 + 「全选 3」，整行可点，只选当前标签的记录。 */
@Composable
private fun ClipboardSectionSelectAll(label: String, all: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth().heightIn(min = 32.dp).clip(RoundedCornerShape(6.dp))
        // 只留 contentDescription 一份：不设「全选/取消全选」onClickLabel、子 Text 清语义，防念两遍；
        // 是否已全选由 selected 状态念出。
        .semantics(mergeDescendants = true) { contentDescription = label; selected = all }
        .clickable(role = Role.Checkbox, onClick = onClick)
        .testTag(tag).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (all) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp), tint = color)
        Text(label, color = color, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1,
            modifier = Modifier.clearAndSetSemantics { }.padding(start = 6.dp))
    }
}

/**
 * Cards sit just above the panel in the theme's own colors (dark panel → slightly lighter dark
 * card, light panel → slightly darker light card), instead of a fixed mid gray.
 */
@Composable
private fun clipboardCardColor(): Color {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    return androidx.compose.ui.graphics.lerp(colors.surface, colors.onSurface, if (dark) .10f else .06f)
        .copy(alpha = 1f)
}
