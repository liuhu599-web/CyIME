package com.kingzcheung.xime.ui.menubar

import com.kingzcheung.xime.ui.keyboard.keyboardPanelBackground
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Constraints
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.ui.common.compactMenuRowAccessibilityLabel
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import kotlin.math.max

@Composable
fun ClipboardView(
    clipboardItems: List<ClipboardItem>,
    quickSendItems: List<ClipboardItem>,
    selectedTab: Int,
    backgroundColor: Color,
    keyTextColor: Color,
    keyBgColor: Color,
    viewModel: KeyboardViewModel,
    /** 双击一条上屏（text, 记录 id）：粘贴后按 id 置顶。 */
    onSelectItem: (String, Long) -> Unit,
    onBack: (() -> Unit)? = null,
    onClipboardTabChange: ((Int) -> Unit)? = null,
    bottomPaddingDp: Int = 0,
    modifier: Modifier = Modifier,
    onQuickSendAddClick: (() -> Unit)? = null,
    onQuickSendEditItem: ((Long, String, String) -> Unit)? = null,
    onImageSelect: ((com.kingzcheung.xime.clipboard.ClipboardImage) -> Unit)? = null,
    onImageShare: ((com.kingzcheung.xime.clipboard.ClipboardImage, String?) -> Unit)? = null,
    onSystemImagePaste: (() -> Unit)? = null,
    imagesExpanded: Boolean = false,
    onExpandImages: (() -> Unit)? = null,
    onCollapseImages: (() -> Unit)? = null,
    phrases: Boolean = false,
    /** 按键音与振动反馈（与主键盘、表情面板一致）。 */
    onFeedback: (() -> Unit)? = null,
) {
    // Old tab 1 bookmarks now open the same pinned clipboard records.
    // 常用语（phrases = true）与剪贴板（phrases = false）直接互切时重新按各自入口初始化分组定位（#874）。
    androidx.compose.runtime.key(phrases) {
        ConnectedClipboardBoard(clipboardItems, selectedTab == 2, imagesExpanded,
            onBack = { onBack?.invoke() }, onQuickSend = {},
            onSelectText = onSelectItem, onRemoveText = viewModel::removeClipboardItems,
            onAddQuick = {},
            onImageSelect = { onImageSelect?.invoke(it) },
            onImageShare = { image, pkg -> onImageShare?.invoke(image, pkg) },
            onSystemPaste = { onSystemImagePaste?.invoke() },
            onAddPinned = onQuickSendAddClick,
            onEditText = onQuickSendEditItem,
            phrases = phrases,
            onFeedback = onFeedback,
            modifier = modifier.padding(bottom = bottomPaddingDp.dp))
    }
}

@Composable
internal 
internal typealias LongPressMenuEntry = com.kingzcheung.xime.ui.common.CompactActionMenuEntry

/**
 * Long-press actions anchored beside the pressed record, as in XIME and the earliest CyIME: the
 * rest of the board is dimmed, the record stays bright, and the card opens on whichever side of
 * the record has room. Delete confirmations reuse the same card in the same place.
 */
@Composable
internal fun LongPressMenuOverlay(
    anchor: androidx.compose.ui.geometry.Rect,
    @Suppress("UNUSED_PARAMETER") occupiedBounds: List<androidx.compose.ui.geometry.Rect>,
    onDismiss: () -> Unit,
    menuItems: List<LongPressMenuEntry>,
    title: String? = null,
    message: String? = null,
    tag: String = "clipboard-item-menu",
    surfaceTag: String = "clipboard-item-actions",
    /** Row highlighted for physical-keyboard navigation; null when navigating by touch. */
    focusedIndex: Int? = null,
    announceOpen: String? = null,
    focusFirst: Boolean = false,
    onScrimDismiss: (() -> Unit)? = null,
    /** Corner of the bright area left around [anchor]; the pressed card's own corner. */
    highlightCorner: androidx.compose.ui.unit.Dp = 8.dp,
    /** 第40版剪贴板长按菜单：全宽纵向列表覆盖剪贴板区，左侧不露记录内容。 */
    fullWidth: Boolean = false,
) {
    // It covers other records, so it stays opaque even on glass, like CompactActionMenu; a translucent
    // keycap fill let their text show through. Same card colors as every other keyboard confirmation.
    val cardColors = com.kingzcheung.xime.ui.keyboard.keyboardCardColors()
    val cardText = cardColors.text
    val cardColor = cardColors.card
    // 输入法窗口没有返回键分发器；无条件调用 BackHandler 会直接崩溃。
    if (androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current != null)
        androidx.activity.compose.BackHandler(onBack = { onScrimDismiss?.invoke() ?: onDismiss() })
    val density = LocalDensity.current
    val scrim = cardColors.scrim
    val enterProgress = remember { Animatable(0f) }
    val overlayView = LocalView.current
    val feedback = LocalClipboardFeedback.current
    LaunchedEffect(announceOpen) {
        announceOpen?.let { overlayView.announceForAccessibility(it) }
    }
    LaunchedEffect(Unit) {
        enterProgress.animateTo(1f, com.kingzcheung.xime.ui.theme.CyMotion.emphasizedEnter())
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Dim everything except the pressed record, which stays visible beside its actions.
        androidx.compose.foundation.Canvas(Modifier.matchParentSize().testTag("$tag-dismiss")
            .clickable(onClick = { onScrimDismiss?.invoke() ?: onDismiss() })) {
            if (fullWidth) {
                // 全宽列表：整块剪贴板区盖住，不留左侧记录内容。
                drawRect(cardColor)
            } else {
                val hole = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(anchor,
                        androidx.compose.ui.geometry.CornerRadius(highlightCorner.toPx())))
                }
                clipPath(hole, clipOp = androidx.compose.ui.graphics.ClipOp.Difference) {
                    drawRect(scrim.copy(alpha = scrim.alpha * enterProgress.value))
                }
            }
        }
        // Draws nothing; marks the bright area so tests can compare it with the pressed card.
        if (!fullWidth) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(anchor.left.toInt(), anchor.top.toInt()) }
            .size(with(density) { anchor.width.toDp() }, with(density) { anchor.height.toDp() })
            .testTag("$tag-highlight"))
        val margin = with(density) { 6.dp.toPx() }
        val gap = with(density) { 6.dp.toPx() }
        val minReadableWidth = with(density) { 148.dp.toPx() }
        val placeOnRight = (constraints.maxWidth - anchor.right) >= anchor.left
        androidx.compose.ui.layout.Layout(content = {
            Surface(
                Modifier.graphicsLayer {
                    val p = enterProgress.value
                    alpha = p
                    scaleX = 0.92f + 0.08f * p
                    scaleY = 0.84f + 0.16f * p
                    transformOrigin = TransformOrigin(if (placeOnRight) 0f else 1f, 0.12f)
                }.testTag(tag),
                shape = RoundedCornerShape(14.dp),
                color = cardColor,
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.testTag(surfaceTag).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                    title?.let {
                        Text(it, color = cardText, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                    }
                    message?.let {
                        Text(it, color = cardText.copy(alpha = .7f), fontSize = 13.sp, lineHeight = 18.sp,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
                    }
                    menuItems.forEachIndexed { index, entry ->
                        if (index > 0 || title != null) HorizontalDivider(Modifier.padding(horizontal = 12.dp),
                            color = cardText.copy(alpha = .10f))
                        // 禁用行明眼人看灰字、读屏听标签里的「已停用」（第三十一版审计）。
                        val tint = (entry.tint ?: cardText).let { if (entry.enabled) it else it.copy(alpha = it.alpha * .38f) }
                        Box {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .then(entry.tag?.let { Modifier.testTag(it) } ?: Modifier)
                            .background(if (index == focusedIndex) cardText.copy(alpha = .12f) else Color.Transparent)
                            // 整行一个无障碍节点：摸到念菜单名（如删除，禁用带「已停用」），双击执行；不和条目双击粘贴冲突。
                            // 只留 contentDescription 一份：不设同名 onClickLabel、子 Text 清语义，
                            // 否则合并后读屏把菜单名念两遍（带 onClickLabel 是三遍）。
                            .then(if (focusFirst && index == 0) Modifier.clearAndSetSemantics { }
                                else Modifier.semantics(mergeDescendants = true) {
                                    contentDescription = compactMenuRowAccessibilityLabel(entry.label, null, entry.enabled)
                                })
                            .clickable(enabled = entry.enabled, role = androidx.compose.ui.semantics.Role.Button) {
                                feedback?.invoke(); onDismiss(); entry.onClick()
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            entry.icon?.let {
                                Icon(it, null, tint = tint, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(entry.label, modifier = Modifier.clearAndSetSemantics { }, color = tint,
                                fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (focusFirst && index == 0 && entry.enabled) {
                            AndroidView(factory = { ClipboardFocusAnchorView(it) },
                                update = { anchorView ->
                                    anchorView.bind("$tag:first:${entry.label}",
                                        compactMenuRowAccessibilityLabel(entry.label, null, entry.enabled),
                                        activate = { feedback?.invoke(); onDismiss(); entry.onClick() },
                                        longActivate = null)
                                },
                                modifier = Modifier.matchParentSize().testTag("$tag-first-anchor"))
                        }
                        }
                    }
                }
            }
        }, modifier = Modifier.matchParentSize()) { measurables, constraints ->
            val boardWidth = constraints.maxWidth.toFloat()
            val boardHeight = constraints.maxHeight.toFloat()
            val cap = (boardWidth - 2 * margin).coerceAtLeast(1f)
            // 单侧操作列表直接占满半边面板宽度（与两列卡片列宽严丝合缝），极窄悬浮窗保底可读宽度。
            val halfWidth = ((boardWidth - 3 * margin) * 0.5f).coerceAtLeast(1f)
            val width = if (fullWidth) cap else maxOf(halfWidth, minOf(minReadableWidth, cap)).coerceAtMost(cap)
            val card = measurables.single().measure(Constraints(
                minWidth = width.toInt(), maxWidth = width.toInt(),
                maxHeight = (boardHeight - 2 * margin).toInt().coerceAtLeast(1)))
            val right = anchor.right + gap
            val left = anchor.left - gap - card.width
            // Beside the record on the side with room; on a single-column row, dock cleanly to the half side.
            val x = when {
                fullWidth -> margin
                right + card.width <= boardWidth - margin -> right
                left >= margin -> left
                boardWidth - anchor.right >= anchor.left -> boardWidth - margin - card.width
                else -> margin
            }.coerceIn(margin, (boardWidth - margin - card.width).coerceAtLeast(margin))
            val y = if (fullWidth) margin else anchor.top.coerceIn(margin, (boardHeight - margin - card.height).coerceAtLeast(margin))
            layout(constraints.maxWidth, constraints.maxHeight) { card.place(x.toInt(), y.toInt()) }
        }
    }
}
