package com.kingzcheung.xime.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared appearance; each host retains its own focus, anchoring and gesture rules. */
internal object CompactMenuStyle {
    val CornerRadius = 12.dp
    val Shape = RoundedCornerShape(CornerRadius)
    val MinRowHeight = 36.dp
    val FontSize = 14.sp
    val LineHeight = 20.sp
    val IconSize = 18.dp
    val HorizontalPadding = 12.dp
    val VerticalPadding = 4.dp
    val ItemGap = 8.dp
    // Material DropdownMenu supplies this same vertical content inset.
    val SurfacePadding = 8.dp
    val Elevation = 6.dp
}

/**
 * 菜单行摸到时念的话（第三十一版审计）：禁用行标签带「已停用」——只靠 clickable(enabled=false)
 * 的灰色和 disabled 语义，天坦读屏不一定念得出停用；可见文字不变，明眼人看灰色、读屏听「已停用」。
 */
internal fun compactMenuRowAccessibilityLabel(label: String, supportingText: String?, enabled: Boolean): String {
    val base = if (supportingText.isNullOrBlank()) label else "$label，$supportingText"
    return if (enabled) base else "$base，已停用"
}

@Composable
internal fun CompactMenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
    supportingText: String? = null,
    tint: Color = Color.Unspecified,
) {
    val base = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint
    val foreground = base.copy(alpha = base.alpha * if (enabled) 1f else .38f)
    val interaction = if (selected == null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, enabled, role = Role.RadioButton, onClick = onClick)
    // 整行一个无障碍节点：摸到念菜单名（禁用带「已停用」，见 compactMenuRowAccessibilityLabel），
    // 双击同一节点执行（删除等操作靠这个，子文本不抢焦点）。
    // 只留 contentDescription 一份：子 Text 清语义，否则合并后读屏把菜单名念两遍。
    Row(modifier.fillMaxWidth().heightIn(min = CompactMenuStyle.MinRowHeight)
        .semantics(mergeDescendants = true) {
            contentDescription = compactMenuRowAccessibilityLabel(label, supportingText, enabled)
        }.then(interaction)
        .padding(horizontal = CompactMenuStyle.HorizontalPadding, vertical = CompactMenuStyle.VerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CompactMenuStyle.ItemGap)) {
        if (icon != null) Icon(icon, null, Modifier.size(CompactMenuStyle.IconSize), tint = foreground)
        Column(Modifier.weight(1f)) {
            Text(label, modifier = Modifier.clearAndSetSemantics { }, color = foreground,
                fontSize = CompactMenuStyle.FontSize, lineHeight = CompactMenuStyle.LineHeight)
            supportingText?.let {
                Text(it, modifier = Modifier.clearAndSetSemantics { },
                    color = foreground.copy(alpha = foreground.alpha * .72f), fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        if (selected != null) {
            if (selected) Icon(Icons.Default.Check, null, Modifier.size(CompactMenuStyle.IconSize), tint = foreground)
            else Spacer(Modifier.size(CompactMenuStyle.IconSize))
        }
    }
}

/** Settings menus keep Android's dropdown focus and positioning, sharing the IME menu rows. */
@Composable
internal fun CompactDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier,
        offset = offset, shape = CompactMenuStyle.Shape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp, shadowElevation = CompactMenuStyle.Elevation, content = content)
}
