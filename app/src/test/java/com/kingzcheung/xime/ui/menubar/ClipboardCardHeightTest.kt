package com.kingzcheung.xime.ui.menubar

import android.content.Context
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 第二十九版真列表：每条记录定高一行（100% 字号 52dp），长文也一行截断加字数，不再按字长高；
 * 整行只有一个无障碍节点（标签就是内容，行内子文本清了语义不单独成节点），
 * 摸索顺序就是记录顺序。查节点走 contentDescription/testTag，不查子 Text。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipboardCardHeightTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun everyRecordIsOneFixedHeightRowAndOneAccessibilityNode() {
        KeyboardThemes.initFromConfig(ApplicationProvider.getApplicationContext<Context>())
        val short = ClipboardItem(1, "羡慕不用上班的富哥们", timestamp = 1000)
        val long = ClipboardItem(2, "很长的一段剪贴板文字，".repeat(12), timestamp = 999)
        rule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                ClipboardBoardView(listOf(short, long), emptyList(), false, false, emptySet(), false, null,
                    onBack = {}, onQuickSend = {}, onSelectText = { _, _ -> }, onSelectImage = {},
                    onSplit = { _, _ -> }, onAddQuick = {}, onPinsChange = {}, onRemove = {},
                    onPhotoAccess = {}, onPick = {}, onSystemPaste = {}, onShare = { _, _ -> },
                    onPullRemote = null,
                    modifier = Modifier.width(400.dp).height(600.dp))
            }
        }
        rule.waitForIdle()
        val card = rule.onNodeWithTag("clipboard-card:text:1").getUnclippedBoundsInRoot()
        val cardHeight = card.bottom - card.top
        assertEquals("一行记录高 $cardHeight", ClipboardRowHeight.value, cardHeight.value, .5f)
        // 整行一个节点：标签（内容描述）节点的边界就是整行边界，行内子文本不再单独成节点抢读屏。
        val labelled = rule.onNodeWithContentDescription(short.text).getUnclippedBoundsInRoot()
        assertEquals("标签节点不是整行", card.top.value, labelled.top.value, .5f)
        assertEquals("标签节点不是整行", card.bottom.value, labelled.bottom.value, .5f)
        rule.onNodeWithText(short.text, useUnmergedTree = true).assertDoesNotExist()

        val longCard = rule.onNodeWithTag("clipboard-card:text:2").getUnclippedBoundsInRoot()
        assertEquals("长文也定高一行", ClipboardRowHeight.value, (longCard.bottom - longCard.top).value, .5f)
        // 长文标签念开头一段加总字数（132 字），同样是整行一个节点。
        val longLabelled = rule.onNodeWithContentDescription("共 132 字", substring = true).getUnclippedBoundsInRoot()
        assertEquals("长文标签节点不是整行", longCard.top.value, longLabelled.top.value, .5f)
        assertEquals("长文标签节点不是整行", longCard.bottom.value, longLabelled.bottom.value, .5f)
    }
}
