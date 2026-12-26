package com.kingzcheung.xime.ui.menubar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 第40版长按全宽菜单；删一条不跳列表。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w800dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipboardLongPressTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    // Pins are old records; recent history is newer, so an unpinned pin would sort to the bottom.
    private val records = mutableStateOf(
        (1L..4L).map { ClipboardItem(it, "固定内容 $it", timestamp = 5 - it, isPinned = true) } +
            (11L..40L).map { ClipboardItem(it, "最近记录 $it", timestamp = 1000 - it) })
    private val pins = mutableStateOf((1L..4L).mapTo(mutableSetOf()) { "text:$it" } as Set<String>)

    private fun show(width: Int = 360, height: Int = 300) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f),
            LocalKeyboardInputPreferences provides KeyboardInputPreferences()) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.requiredSize(width.dp, height.dp)) {
                    ClipboardBoardView(records.value, emptyList(), false, false, pins.value, false, null,
                        onBack = {}, onQuickSend = {}, onSelectText = { _, _ -> }, onSelectImage = {},
                        onAddQuick = {}, onPinsChange = { pins.value = it },
                        // The database delete lands later, as on the device.
                        onRemove = {},
                        onSystemPaste = {}, onShare = { _, _ -> } )
                }
            }
        }
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun near(a: Rect, b: Rect) = listOf(a.left - b.left, a.top - b.top, a.right - b.right, a.bottom - b.bottom)
        .all { kotlin.math.abs(it) <= 1f }

    @Test fun longPressMenuIsFullWidthListWithFourItems() {
        show()
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-card:text:11").performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        // 第40版：全宽纵向列表覆盖剪贴板区，只留收藏/删除/朗读（测试未传编辑入口），无高亮洞。
        rule.onNodeWithTag("clipboard-item-favorite").assertIsDisplayed()
        rule.onNodeWithContentDescription("删除").assertIsDisplayed()
        rule.onNodeWithContentDescription("朗读").assertIsDisplayed()
        rule.onAllNodesWithTag("clipboard-item-menu-highlight").assertCountEquals(0)
        rule.onNodeWithTag("clipboard-select").assertExists()
        rule.onAllNodesWithTag("clipboard-more").assertCountEquals(0)
        rule.onAllNodesWithTag("clipboard-search").assertCountEquals(0)
        listOf("翻译", "分词").forEach { rule.onNodeWithContentDescription(it).assertDoesNotExist() }
        rule.onNodeWithTag("clipboard-item-menu-dismiss").performTouchInput { click(androidx.compose.ui.geometry.Offset(2f, 296f)) }
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-card:text:11").assertIsDisplayed()
    }

    @Test fun deletingARecordDoesNotScrollTheBoard() {
        show()
        rule.waitForIdle()
        val secondRecent = bounds("clipboard-card:text:12")
        rule.onNodeWithTag("clipboard-card:text:11").performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("删除").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("clipboard-confirm-delete").performClick()
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onAllNodesWithTag("clipboard-card:text:11").assertCountEquals(0)
        rule.onNodeWithTag("clipboard-card:text:12").assertIsDisplayed()
        assertTrue("next record takes the first row", bounds("clipboard-card:text:12").top < secondRecent.top)
    }
}
