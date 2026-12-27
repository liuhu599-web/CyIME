package com.kingzcheung.xime.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.menubar.ClipboardBoardView
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 第40版长按菜单是全宽纵向列表覆盖剪贴板区（左侧不露记录），不管按的是靠上还是靠下的记录、
 * 手机还是平板宽度都一样；删除确认仍是半边锚定卡片（现状，未统一成全宽）。
 */
class ClipboardAnchoredMenuTest {
    @get:Rule val rule = createComposeRule()

    @Test fun phoneWidth() = check(360, 300, "phone")

    @Test fun tabletWidth() = check(800, 360, "tablet")

    private fun check(width: Int, height: Int, name: String) {
        val records = (1L..30L).map { ClipboardItem(it, "剪贴板记录 $it：Answer the following question", timestamp = 100 - it) }
        val size = mutableStateOf(width to height)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f),
                LocalKeyboardInputPreferences provides KeyboardInputPreferences()) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.requiredSize(size.value.first.dp, size.value.second.dp)) {
                        ClipboardBoardView(records, emptyList(), false, false, emptySet(), false, null,
                            onBack = {}, onQuickSend = {}, onSelectText = { _, _ -> }, onSelectImage = {}, onAddQuick = {}, onPinsChange = {}, onRemove = {}, onSystemPaste = {}, onShare = { _, _ -> },)
                    }
                }
            }
        }
        rule.waitForIdle()
        val board = bounds("clipboard-board")
        val cards = records.mapNotNull { item ->
            val tag = "clipboard-card:text:${item.id}"
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let { tag to it.boundsInRoot }
        }.filter { (_, r) -> r.top >= board.top && r.bottom <= board.bottom }
            .sortedBy { it.second.top }
        // 真列表一行一条：取首屏靠上和靠下两条记录各开一次菜单。
        val picks = listOf("top" to cards.first(), "bottom" to cards.last()).distinctBy { it.second.first }
        for ((label, card) in picks) {
            val (tag, record) = card
            rule.onNodeWithTag(tag).performTouchInput { longClick() }
            rule.waitForIdle()
            val menu = bounds("clipboard-item-menu")
            assertInside(board, menu, "$name $label menu stays inside the panel")
            // 全宽列表：左右各留 6 边距、贴面板顶，不锚定在记录旁边、左侧不露记录。
            assertTrue("$name $label menu is full width: menu=$menu board=$board record=$record",
                kotlin.math.abs(menu.left - (board.left + 6f)) <= 1f &&
                    kotlin.math.abs(menu.right - (board.right - 6f)) <= 1f &&
                    kotlin.math.abs(menu.top - (board.top + 6f)) <= 1f)
            // 普通记录菜单只剩收藏/删除/朗读（本夹具没传编辑回调）；分词/翻译/片段已删。
            for (item in listOf("收藏", "删除", "朗读")) rule.onNodeWithContentDescription(item).assertIsDisplayed()
            for (gone in listOf("分词", "翻译", "片段")) rule.onNodeWithContentDescription(gone).assertDoesNotExist()
            save("$name-$label")
            rule.onNodeWithTag("clipboard-item-menu-dismiss").performTouchInput { click(androidx.compose.ui.geometry.Offset(2f, height - 4f)) }
            rule.waitForIdle()
            rule.onNodeWithTag("clipboard-item-menu").assertDoesNotExist()
        }
        // 删除确认现状是半边锚定卡片（没传 fullWidth），不是全宽列表。
        val (tag, record) = picks.first().second
        rule.onNodeWithTag(tag).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("删除").performClick()
        rule.waitForIdle()
        val confirm = bounds("clipboard-delete-menu")
        assertInside(board, confirm, "$name confirmation stays inside the panel")
        val halfWidth = (board.width - 18f) * 0.5f
        assertTrue("$name confirmation is a half-width anchored card: confirm=$confirm board=$board",
            kotlin.math.abs(confirm.width - maxOf(halfWidth, minOf(148f, board.width - 12f))) <= 1f &&
                confirm.height >= 120f)
        assertTrue("$name confirmation docks to one side",
            kotlin.math.abs(confirm.left - (board.left + 6f)) <= 1f ||
                kotlin.math.abs(confirm.right - (board.right - 6f)) <= 1f)
        rule.onNodeWithTag("clipboard-confirm-delete").assertIsDisplayed()
        save("$name-confirm")
        assertTrue(record.width > 0f)
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun assertInside(outer: Rect, inner: Rect, message: String) = assertTrue("$message: $inner in $outer",
        inner.left >= outer.left - 1f && inner.top >= outer.top - 1f && inner.right <= outer.right + 1f && inner.bottom <= outer.bottom + 1f)

    private fun save(name: String) {
        val bitmap = rule.onNodeWithTag("clipboard-board").captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(checkNotNull(context.getExternalFilesDir(null)), "clipboard-anchored-menu").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
