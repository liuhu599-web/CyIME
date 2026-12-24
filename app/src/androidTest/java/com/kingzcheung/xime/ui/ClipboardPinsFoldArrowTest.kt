package com.kingzcheung.xime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.menubar.ClipboardBoardView
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 第二十九版真列表：收藏不再折叠成一块压顶，也没有展开分隔线；
 * 刚复制的在第一行，旧收藏按使用时间排在后面，行首有星标。深浅色、玻璃开关都验一遍。
 */
class ClipboardPinsFoldArrowTest {
    @get:Rule val rule = createComposeRule()

    @Test fun favoritesAreMarkedRowsInUseTimeOrderWithoutAFoldDivider() {
        val records = (1L..10L).map { ClipboardItem(it, "收藏记录 $it", timestamp = 20 - it, isPinned = true) }
        val history = records + ClipboardItem(11L, "最近复制", timestamp = 100)
        var dark by mutableStateOf(true)
        var glass by mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f),
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(
                    frostedGlass = FrostedGlassConfig.defaults(dark, enabled = glass))) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Box(Modifier.requiredSize(360.dp, 300.dp)) {
                        ClipboardBoardView(history, emptyList(), false, false,
                            records.mapTo(mutableSetOf()) { "text:${it.id}" }, false, null,
                            onBack = {}, onQuickSend = {}, onSelectText = { _, _ -> }, onSelectImage = {},
                            onSplit = { _, _ -> }, onAddQuick = {}, onPinsChange = {}, onRemove = {},
                            onPhotoAccess = {}, onPick = {}, onSystemPaste = {}, onShare = { _, _ -> },
                            onPullRemote = null)
                    }
                }
            }
        }
        for (d in listOf(true, false)) for (g in listOf(false, true)) {
            rule.runOnIdle { dark = d; glass = g }
            rule.waitForIdle()
            rule.onNodeWithTag("clipboard-pins-divider").assertDoesNotExist()
            // 第一行是刚复制的，不是收藏块；收藏行首星标还在。
            val recent = rule.onNodeWithTag("clipboard-card:text:11").assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            val favorite = rule.onNodeWithTag("clipboard-card:text:1").assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            assertTrue("刚复制的应在收藏上面", recent.top < favorite.top)
            rule.onNodeWithTag("clipboard-pin:text:1", useUnmergedTree = true).assertExists()
            // 最旧的收藏滚得到，没有被折叠藏起来。
            rule.onNodeWithTag("clipboard-records")
                .performScrollToNode(hasTestTag("clipboard-card:text:10"))
            rule.onNodeWithTag("clipboard-card:text:10").assertIsDisplayed()
            rule.onNodeWithTag("clipboard-records")
                .performScrollToNode(hasTestTag("clipboard-card:text:11"))
        }
    }
}
