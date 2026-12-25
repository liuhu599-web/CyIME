package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardTab
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.EmojiSymbols
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LastPage
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ui.theme.VisualStyles
import com.kingzcheung.xime.ui.theme.visualMaterial
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 编辑面板 20 键的可用状态（照天坦禁用规则），由服务层读编辑框/选区/剪贴板后推送：
 * 打开面板、每个动作之后、宿主回报选区变化时刷新。读不到编辑框时服务层给降级值（尽量可用）。
 * 默认值是「还没刷新」时的全可用，打开面板立刻请求刷新后以真实状态为准。
 */
data class EditPanelState(
    val hasSelection: Boolean = true,
    val clipboardHasContent: Boolean = true,
    val textEmpty: Boolean = false,
    val allSelected: Boolean = false,
    val canUndo: Boolean = true,
    val canRedo: Boolean = true,
)

private data class EditorKeyShadow(
    val enabled: Boolean = true,
    val elevation: Dp = 1.dp,
    val shapeRadius: Dp = 8.dp,
)

private val LocalEditorKeyShadow = staticCompositionLocalOf { EditorKeyShadow() }

/**
 * 编辑面板照天坦 20 键重做（第二十七版）：4 行 × 5 列等分网格，不再有扇区方向盘叠放。
 * 第1行 统计、复制、向上、粘贴、删除；第2行 开头、向左、选择、向右、结尾；
 * 第3行 朗读、全选、向下、剪切、回车；第4行 撤销、恢复、空格、符号、返回。
 *
 * 每键接 [screenReaderLift]：读屏模式摸到朗读中文名加震动音效、抬手执行，
 * 禁用键摸到念「键名，已停用」抬手不执行；非读屏模式正常点按，方向/删除长按连发。
 * 空格、回车、删除的动作名与主键盘一致，由调用方走主键盘既有逻辑；
 * 符号进符号键盘、返回回主键盘，走 [onSymbol]/[onBack]。
 */
@Composable
fun EditKeyboardLayout(
    onAction: (String) -> Unit,
    onBack: () -> Unit,
    backgroundColor: Color,
    textColor: Color,
    accentColor: Color,
    keyBgColor: Color,
    bottomPaddingDp: Int = 0,
    @Suppress("UNUSED_PARAMETER") showBackKey: Boolean = true,
    keyCornerRadius: Dp = 8.dp,
    shadowEnabled: Boolean = true,
    shadowElevation: Dp = 1.dp,
    shadowShapeRadius: Dp = 8.dp,
    modifier: Modifier = Modifier,
    /** 回车键动作名（换行、发送、搜索等），与主键盘同一来源，键面和朗读都用它。 */
    enterKeyText: String = "回车",
    /** 20 键禁用状态，服务层推送；没接时全可用。 */
    editorState: EditPanelState = EditPanelState(),
    /** 打开面板和每个动作后请求服务层重读编辑框状态。 */
    onRefreshEditorState: () -> Unit = {},
    /** 符号键：进符号键盘。 */
    onSymbol: () -> Unit = {},
) {
    KeyboardKeySpacingScope(modifier, columns = 5f, rows = 4f, horizontalInset = 4.dp, verticalInset = bottomPaddingDp.dp) { bodyModifier ->
        var selecting by remember { mutableStateOf(false) }
        val latestAction by rememberUpdatedState(onAction)
        val latestRefresh by rememberUpdatedState(onRefreshEditorState)
        val screenReaderTyping = LocalScreenReaderTyping.current
        val scope = rememberCoroutineScope()
        var refreshJob by remember { mutableStateOf<Job?>(null) }
        // 打开面板先刷新一次禁用状态；离开面板只清本地锚点，复制等操作后仍可保留宿主中的选区。
        LaunchedEffect(Unit) { latestRefresh() }
        DisposableEffect(Unit) { onDispose { latestAction("select_reset") } }
        // 动作后延迟一小会儿再刷新：删除/空格/回车走主键盘队列，等它落到编辑框再读状态。
        fun refreshAfterAction() {
            refreshJob?.cancel()
            refreshJob = scope.launch {
                delay(150L)
                latestRefresh()
            }
        }
        fun fire(action: String) {
            onAction(action)
            refreshAfterAction()
        }
        CompositionLocalProvider(
            LocalKeyCornerRadius provides keyCornerRadius,
            LocalEditorKeyShadow provides EditorKeyShadow(shadowEnabled, shadowElevation, shadowShapeRadius),
        ) {
            @Composable
            fun key(
                command: String,
                label: String,
                icon: ImageVector,
                enabled: Boolean,
                keyModifier: Modifier,
                repeatable: Boolean = false,
                background: Color = keyBgColor,
                foreground: Color = textColor,
                onPastePlain: (() -> Unit)? = null,
                tab: EditorTab? = null,
            ) {
                EditorActionKey(
                    icon = icon,
                    label = label,
                    onAction = {
                        when (command) {
                            "select" -> {
                                selecting = !selecting
                                fire(if (selecting) "select_begin" else "select_end")
                            }
                            "symbol" -> {
                                onSymbol()
                                refreshAfterAction()
                            }
                            "back" -> onBack()
                            // 上下键读屏抬手带来源后缀进日志（控制器解析后剥掉）；非读屏点按不带，旧路径不变。
                            "up", "down" ->
                                fire((if (selecting) "select_" else "") + "arrow_$command" +
                                    if (screenReaderTyping) "@lift" else "")
                            "left", "right" ->
                                fire((if (selecting) "select_" else "") + "arrow_$command")
                            "doc_start", "doc_end" ->
                                fire((if (selecting) "select_" else "") + command)
                            else -> fire(command)
                        }
                    },
                    background = if (command == "select" && selecting) accentColor else background,
                    foreground = foreground,
                    modifier = keyModifier,
                    repeatable = repeatable,
                    enabled = enabled,
                    // 删除连删间隔跟删除三档；上下左右拆开：上下首发 1000ms、连发
                    // 1300/1600/2000 默认1600（第36版放慢、用户确认1600正合适，整行朗读留听的时间）；
                    // 左右首发 600ms、连发 300/400/500 默认400。删除首发 600ms 不变。
                    // 第37版编辑面板全键零停稳：滑到上/下抬手立即移一行念整行，不等秒数；
                    // 按住满首发才连发，滑走停连发不补步，连发后原地抬手不额外多走。
                    srRepeatMs = when (command) {
                        "delete" -> LocalKeyboardInputPreferences.current.srDeleteRepeatMs.toLong()
                        "up", "down" ->
                            LocalKeyboardInputPreferences.current.srArrowVerticalRepeatMs.toLong()
                        "left", "right" ->
                            LocalKeyboardInputPreferences.current.srArrowRepeatMs.toLong()
                        else -> 200L
                    },
                    srLongPressInitialMs = if (command == "up" || command == "down")
                        SR_VERTICAL_LONG_PRESS_INITIAL_MS else SR_LONG_PRESS_INITIAL_MS,
                    // 四方向长按首发强震、连发每步轻震不加音效；删除键不带。
                    srRepeatFeedback = command in setOf("up", "down", "left", "right"),
                    // 上下键长按来源进动作串：首发 long_first、之后 repeat:次数，日志能分清；
                    // 中间步控制器只震动不念，松手 long_end:最后序号念最终落点整行。
                    onSrLongPressIndexed = if ((command == "up" || command == "down") && screenReaderTyping) {
                        { index: Int ->
                            fire((if (selecting) "select_" else "") + "arrow_$command" +
                                if (index == 0) "@long_first" else "@repeat:$index")
                        }
                    } else null,
                    onSrLongPressEnd = if ((command == "up" || command == "down") && screenReaderTyping) {
                        { index: Int ->
                            fire((if (selecting) "select_" else "") + "arrow_$command@long_end:$index")
                        }
                    } else null,
                    onPastePlain = onPastePlain?.let { plain -> { plain(); refreshAfterAction() } },
                    // 长按结尾打 Tab、长按开头打 Shift+Tab（沿用旧面板段尾/段首的长按，没有实体键盘也能打 Tab）。
                    // 选择模式里开头/结尾是扩选，不接长按；读屏模式开头/结尾只做跳首尾、不挂 Tab 长按
                    // （含无障碍长按语义），免得摸键确认或读屏长按误打 Tab、跳首尾被长按抢走。
                    tab = if (selecting || screenReaderTyping) null else tab,
                    onTab = { fire(it.action) },
                )
            }
            val enterColors = LocalEnterKeyColors.current
            val functionColors = LocalFunctionKeyColors.current
            Column(
                bodyModifier.fillMaxSize()
                    .keyboardPanelBackground(backgroundColor)
                    .padding(horizontal = 2.dp)
                    .testTag("editor-grid"),
            ) {
                // 第1行：统计、复制、向上、粘贴、删除
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    key("statistics", "统计", Icons.Default.BarChart, enabled = true, Modifier.weight(1f).fillMaxHeight())
                    key("copy", "复制", Icons.Default.ContentCopy, enabled = editorState.hasSelection, Modifier.weight(1f).fillMaxHeight())
                    key("up", "向上", Icons.Default.KeyboardArrowUp, enabled = !editorState.textEmpty, Modifier.weight(1f).fillMaxHeight(), repeatable = true)
                    key(
                        "paste", "粘贴", Icons.Default.ContentPaste, enabled = editorState.clipboardHasContent,
                        Modifier.weight(1f).fillMaxHeight(),
                        onPastePlain = { onAction("paste_plain") },
                    )
                    key(
                        "delete", "删除", Icons.AutoMirrored.Filled.Backspace, enabled = true,
                        Modifier.weight(1f).fillMaxHeight(), repeatable = true,
                        background = functionColors?.background ?: keyBgColor,
                        foreground = functionColors?.foreground ?: textColor,
                    )
                }
                // 第2行：开头、向左、选择、向右、结尾
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    key("doc_start", "开头", Icons.Default.FirstPage, enabled = true, Modifier.weight(1f).fillMaxHeight(), tab = EditorTab.BACKWARD)
                    key("left", "向左", Icons.Default.KeyboardArrowLeft, enabled = !editorState.textEmpty, Modifier.weight(1f).fillMaxHeight(), repeatable = true)
                    key(
                        "select", if (selecting) "取消选择" else "选择", Icons.Default.TextFields,
                        // 文本空时选择禁用；已在选择模式时取消选择始终可用。
                        enabled = !editorState.textEmpty || selecting, Modifier.weight(1f).fillMaxHeight(),
                    )
                    key("right", "向右", Icons.Default.KeyboardArrowRight, enabled = !editorState.textEmpty, Modifier.weight(1f).fillMaxHeight(), repeatable = true)
                    key("doc_end", "结尾", Icons.Default.LastPage, enabled = true, Modifier.weight(1f).fillMaxHeight(), tab = EditorTab.FORWARD)
                }
                // 第3行：朗读、全选、向下、剪切、回车
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    key("read_aloud", "朗读", Icons.Default.VolumeUp, enabled = !editorState.textEmpty, Modifier.weight(1f).fillMaxHeight())
                    key(
                        "select_all", "全选", Icons.Default.SelectAll,
                        enabled = !editorState.textEmpty && !editorState.allSelected, Modifier.weight(1f).fillMaxHeight(),
                    )
                    key("down", "向下", Icons.Default.KeyboardArrowDown, enabled = !editorState.textEmpty, Modifier.weight(1f).fillMaxHeight(), repeatable = true)
                    key("cut", "剪切", Icons.Default.ContentCut, enabled = editorState.hasSelection, Modifier.weight(1f).fillMaxHeight())
                    key(
                        "enter", enterKeyText, actionKeyIcon(enterKeyText), enabled = true,
                        Modifier.weight(1f).fillMaxHeight(),
                        background = enterColors?.background ?: keyBgColor,
                        foreground = enterColors?.foreground ?: textColor,
                    )
                }
                // 第4行：撤销、恢复、空格、符号、返回。读屏模式照天坦权重 2.5/2.5/4/4/2（总15），
                // 返回底右 13.3%（第33版全面板统一）；非读屏照旧五等分。
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    val sr = LocalScreenReaderTyping.current
                    key("undo", "撤销", Icons.AutoMirrored.Filled.Undo, enabled = editorState.canUndo, Modifier.weight(if (sr) 2.5f else 1f).fillMaxHeight())
                    key("redo", "恢复", Icons.AutoMirrored.Filled.Redo, enabled = editorState.canRedo, Modifier.weight(if (sr) 2.5f else 1f).fillMaxHeight())
                    key("space", "空格", Icons.Default.SpaceBar, enabled = true, Modifier.weight(if (sr) 4f else 1f).fillMaxHeight())
                    key("symbol", "符号", Icons.Default.EmojiSymbols, enabled = true, Modifier.weight(if (sr) 4f else 1f).fillMaxHeight())
                    key("back", "返回", Icons.Default.Keyboard, enabled = true, Modifier.weight(if (sr) 2f else 1f).fillMaxHeight())
                }
                Spacer(Modifier.height(bottomPaddingDp.dp))
            }
        }
    }
}

/**
 * 编辑面板单个按键：读屏模式接 [screenReaderLift]（摸到朗读、抬手执行，禁用念「键名，已停用」），
 * 非读屏模式正常点按；[repeatable] 长按连发（松手/移出/面板销毁取消重复，长按结束不再补一次点击）。
 * 长按粘贴纯文本、长按打 Tab 只在非读屏点按里接，读屏摸住不触发。
 */
@Composable
internal fun EditorActionKey(
    icon: ImageVector,
    label: String,
    onAction: () -> Unit,
    background: Color,
    foreground: Color,
    modifier: Modifier = Modifier,
    repeatable: Boolean = false,
    plain: Boolean = false,
    visualShape: Shape? = null,
    compact: Boolean = false,
    glowSize: DpSize? = null,
    contentOffsetX: DpOffset = DpOffset.Zero,
    onPastePlain: (() -> Unit)? = null,
    /** 长按打的 Tab（结尾）或 Shift+Tab（开头）；null 时这个键长按不打 Tab。 */
    tab: EditorTab? = null,
    onTab: (EditorTab) -> Unit = {},
    clickLabel: String? = null,
    enabled: Boolean = true,
    /** 读屏模式长按连发间隔（删除跟删除三档、上下 900/1200/1500、左右 300/400/500）。 */
    srRepeatMs: Long = 200L,
    /** 读屏长按首发：上下 1000ms、左右与删除 600ms（第34版）。 */
    srLongPressInitialMs: Long = SR_LONG_PRESS_INITIAL_MS,
    /** 读屏长按连发震动反馈：四方向首发强震、连发轻震无音效；删除键不带。 */
    srRepeatFeedback: Boolean = false,
    /** 读屏长按带序号回调（0 首发、1 起连发次数）；给了就代替普通长按连发，上下键用它带来源。 */
    onSrLongPressIndexed: ((Int) -> Unit)? = null,
    /** 读屏长按松手回调（参数最后一步序号）；上下键用它念最终落点整行。 */
    onSrLongPressEnd: ((Int) -> Unit)? = null,
) {
    val action by rememberUpdatedState(onAction)
    val tabAction by rememberUpdatedState(onTab)
    val screenReaderTyping = LocalScreenReaderTyping.current
    val fire = { if (enabled) action() }
    // 长按打 Tab 后键面短暂换成 Tab 图标和字样，明眼人一眼看得出刚才打了一个 Tab。
    var tabShown by remember { mutableStateOf(false) }
    LaunchedEffect(tabShown) {
        if (tabShown) {
            delay(900L)
            tabShown = false
        }
    }
    val longPress: (() -> Unit)? = when {
        !enabled -> null
        onPastePlain != null -> onPastePlain
        tab != null -> {
            {
                tabAction(tab)
                tabShown = true
            }
        }
        else -> null
    }
    val currentLongPress by rememberUpdatedState(longPress)
    val hasLongPress = longPress != null
    val longPressLabel = if (onPastePlain != null) "粘贴纯文本" else tab?.label
    val scope = rememberCoroutineScope()
    var keyDown by remember { mutableStateOf(false) }
    val pressed = enabled && LocalKeyboardInputPreferences.current.keyHighlightEnabled && keyDown
    val shadow = LocalEditorKeyShadow.current
    val density = LocalDensity.current
    val frostedGlass = LocalKeyboardInputPreferences.current.frostedGlass
    val shownBackground = if (enabled) background else background.copy(alpha = 0.45f)
    val shownForeground = if (enabled) foreground else foreground.copy(alpha = 0.38f)
    val shadowModifier = remember(shadow, density, shownBackground, plain, frostedGlass.enabled, enabled) {
        if (shadow.enabled && enabled && !plain && !frostedGlass.enabled) {
            val offsetPx = with(density) { shadow.elevation.toPx() }
            val cornerPx = with(density) { shadow.shapeRadius.toPx() }
            val color = crispShadowColor(shownBackground)
            Modifier.drawBehind {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, offsetPx),
                    size = size,
                    cornerRadius = CornerRadius(cornerPx),
                )
            }
        } else Modifier
    }
    BoxWithConstraints(
        modifier.fillMaxSize()
            // 读屏模式：摸到朗读中文名（禁用加「已停用」）加震动音效，抬手执行；方向/删除摸住连发。
            .screenReaderLift(
                label = if (enabled) label else "$label，已停用",
                action = fire,
                longPressAction = if (enabled && repeatable) fire else null,
                longPressRepeatMs = srRepeatMs,
                longPressActionIndexed = if (enabled && repeatable) onSrLongPressIndexed else null,
                longPressRepeatFeedback = enabled && repeatable && srRepeatFeedback,
                onLongPressEnd = if (enabled && repeatable) onSrLongPressEnd else null,
                repeatGateKey = when (label) { "向上" -> "up"; "向下" -> "down"; else -> null },
                longPressInitialMs = srLongPressInitialMs,
            )
            // 独立合并每个按键，避免被面板的点击屏障合并成一个无障碍节点。
            // 语义 onClick 读屏模式保留（双击确认走这里）；下面 detectTapGestures 的
            // 点按/长按连发只在非读屏模式挂——读屏模式抬手与长按已由 screenReaderLift
            // 一条路处理，再挂 detectTapGestures 会重复连发、多走行（第三十一版）。
            .semantics(mergeDescendants = true) {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
                onClick(clickLabel) { fire(); true }
                if (hasLongPress) onLongClick(longPressLabel) { currentLongPress?.invoke(); true }
            }
            .then(
                if (screenReaderTyping) Modifier
                else Modifier.pointerInput(repeatable, hasLongPress, enabled) {
                    detectTapGestures(
                        onLongPress = if (hasLongPress) ({ currentLongPress?.invoke() }) else null,
                        onTap = if (hasLongPress) ({ fire() }) else null,
                        onPress = {
                            keyDown = true
                            var repeated = false
                            val timer = if (repeatable && enabled) scope.launch {
                                delay(300L)
                                repeated = true
                                while (true) {
                                    fire()
                                    delay(70L)
                                }
                            } else null
                            try {
                                val released = tryAwaitRelease()
                                timer?.cancel()
                                if (released && !repeated && !hasLongPress) fire()
                            } finally {
                                timer?.cancel()
                                keyDown = false
                            }
                        },
                    )
                },
            )
            .padding(if (plain) PaddingValues(0.dp) else scaledKeyVisualPadding(PaddingValues(2.dp)))
            .then(shadowModifier)
            .clip(visualShape ?: RoundedCornerShape(LocalKeyCornerRadius.current))
            .background(
                frostedKeyColor(
                    shownBackground, shownForeground, frostedGlass,
                    legacyStateColor = if (pressed) shownForeground.copy(alpha = 0.18f) else shownBackground,
                    pressed = pressed,
                ),
            )
            .visualMaterial(VisualStyles.current, LocalKeyCornerRadius.current),
        contentAlignment = Alignment.Center,
    ) {
        val iconSize = when {
            compact -> 18.dp
            maxHeight >= 52.dp -> 22.dp
            else -> 19.dp
        }
        Column(
            Modifier.testTag(if (tabShown && tab != null) "editor-tab-feedback" else "editor-label-$label"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                if (tabShown && tab != null) Icons.AutoMirrored.Filled.KeyboardTab else icon,
                contentDescription = null,
                tint = shownForeground,
                modifier = Modifier.size(iconSize),
            )
            Text(
                if (tabShown && tab != null) tab.keyText else label,
                color = shownForeground,
                fontSize = 11.sp,
                maxLines = 1,
                lineHeight = 13.sp,
            )
        }
    }
}

/**
 * 编辑面板长按结尾、开头打的 Tab / Shift+Tab（沿用旧面板段尾/段首的长按）。
 * [action] 交给 ImeSchemaController.handleToolbarEditingAction。
 */
internal enum class EditorTab(val action: String, val keyText: String, val label: String) {
    FORWARD("tab", "Tab", "打 Tab"),
    BACKWARD("shift_tab", "⇧Tab", "打 Shift+Tab"),
}
