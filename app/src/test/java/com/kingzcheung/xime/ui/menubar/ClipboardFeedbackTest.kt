package com.kingzcheung.xime.ui.menubar

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 剪贴板面板点击标签（只剩全部/收藏）、顶栏按钮与记录行时统一触发按键反馈（声音/振动）。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w420dp-h800dp-hdpi")
class ClipboardFeedbackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun tappingCategoryActionAndCardTriggersFeedback() {
        KeyboardThemes.initFromConfig(rule.activity)
        var feedbacks = 0
        var selectedText: String? = null
        val items = listOf(
            ClipboardItem(1L, "测试剪贴板反馈", timestamp = 1000L),
        )
        rule.setContent {
            XimeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalKeyboardInputPreferences provides KeyboardInputPreferences()) {
                    Box(Modifier.width(400.dp).height(300.dp)) {
                        ClipboardBoardView(
                            textItems = items,
                            images = emptyList(),
                            initialImages = false,
                            expanded = false,
                            pins = emptySet(),
                            photoAccess = false,
                            failure = null,
                            onBack = {},
                            onQuickSend = {},
                            onSelectText = { text, _ -> selectedText = text },
                            onSelectImage = {},
                            onAddQuick = {},
                            onPinsChange = {},
                            onRemove = {},
                            onSystemPaste = {},
                            onShare = { _, _ -> },
                            onFeedback = { feedbacks++ },
                        )
                    }
                }
            }
        }
        // 第二十七版只剩全部/收藏两个标签；这条没收藏，先去收藏页再回全部，记录还在。
        rule.onNodeWithTag("clipboard-filter:FAVORITES").performClick()
        assertEquals(1, feedbacks)
        rule.onNodeWithTag("clipboard-filter:ALL").performClick()
        assertEquals(2, feedbacks)
        rule.onNodeWithTag("clipboard-card:text:1").performClick()
        assertEquals(3, feedbacks)
        assertEquals("测试剪贴板反馈", selectedText)
        rule.onNodeWithTag("clipboard-select").performClick()
        assertEquals(4, feedbacks)
        // 第40版修：多选全选点击也要震动+音效。
        rule.onNodeWithTag("clipboard-select-all").performClick()
        assertEquals(5, feedbacks)
        rule.onNodeWithTag("clipboard-exit-selection").performClick()
        assertEquals(6, feedbacks)
        // 第40版修：长按菜单所有项点击也要震动+音效（第一项收藏）。
        rule.onNodeWithTag("clipboard-card:text:1").performTouchInput { longClick() }
        rule.onNodeWithTag("clipboard-item-favorite").performClick()
        assertEquals(7, feedbacks)
    }
}
